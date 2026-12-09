# Code Architecture: Backend — AI & Privacy Workers (`ai-workers`)

> **Stack:** Python 3.12+, Flowable External Worker Client, FastAPI 0.115.x, Pydantic v2, PyMuPDF (`fitz`), Redis 7, `pgvector`, `pytest-bdd`  
> **Implementation Plan:** [IMPLEMENTATION_PLAN_AI_WORKERS.md](../plans/IMPLEMENTATION_PLAN_AI_WORKERS.md) | **System Arch:** [ARCHITECTURE.md](../ARCHITECTURE.md)

---

## 1. Architectural Pattern: Durable Workflow + Zero-Egress Privacy Gate

`trade-ai-workers` separates **Flowable External Worker polling** (`workers/`), **stateless task activities** (`activities/`), **local privacy enforcement** (`privacy/`), and **immutable Core Banking schemas** (`schemas/`).

```mermaid
flowchart LR
    WF["Flowable BPMN Process<br/>(trade-validation-process)<br/>Max 3 Retries Circuit Breaker"] --> A1["ingestion_activity<br/>(MS Graph, SHA-256, Entity Link)"]
    A1 --> A2["pii_masking_activity<br/>(detectors + pdf_redactor + Redis Vault)"]
    A2 --> GATE{"fail_closed_verifier<br/>(Residual PII == 0?)"}
    GATE -->|"Fail / Timeout"| EXC["Abort VLM -> EXCEPTION_QUEUE"]
    GATE -->|"Verified Clean"| A3["extraction_activity<br/>(pgvector Hints + Air-Gapped vLLM)"]
    A3 -->|"Pydantic v2 Core Banking JSON"| A4["core_api_activity<br/>(Re-hydrate in VPC -> /internal/v1)"]
```

---

## 2. Package Responsibilities & How Each Is Used

| Package | Pattern / Responsibility | How It Is Used |
| :--- | :--- | :--- |
| **`workers/`** | **Flowable External Worker + Circuit Breaker** | `trade_task_handlers.py` polls Flowable External Worker topics, propagates OpenTelemetry `traceparent`, and respects Flowable's **`max = 3`** retry circuit breaker (`FR-7.8`). On exhaustion, Flowable routes the case to the `EXCEPTION_QUEUE` `UserTask`. |
| **`activities/`** | **Idempotent Activity Units** | Thin wrappers calling `privacy/`, `memory/`, MinIO, `vLLM`, and `trade-core-api` `/internal/v1/*`. Retries are bounded and safe to replay. |
| **`privacy/`** | **Pipeline + Fail-Closed Gate** | `detectors.py` (regex + directory + local NER/SLM) -> `token_vault.py` (stores encrypted `<CLIENT_NAME_1>` mappings in Redis `pii:vault:{trade_case_id}` with 24h TTL) -> `pdf_redactor.py` (PyMuPDF solid black-box PNGs) -> `fail_closed_verifier.py` (secondary scan; aborts LLM call on any error, timeout, or residual PII). |
| **`memory/`** | **RAG Retriever + Scrubbing Gate** | `counterparty_retriever.py` queries `counterparty_memory_hint` (`pgvector` HNSW cosine) for `ACTIVE` layout hints by `issuer_template_id`. `pii_scrubber.py` enforces `0.0%` residual PII before any 4-eyes-verified diff is indexed. |
| **`schemas/`** | **Strict Contract (`FR-4.0`)** | `core_banking.py` defines immutable Pydantic v2 models matching Temenos T24's exact field names, enums, decimal precision, and product-specific sub-schemas (`STRUCTURED_NOTE`, `OTC_DERIVATIVE`, `PRIVATE_PLACEMENT`, `EAM_EXECUTION`). |

---

## 3. How Privacy, Security & Extraction Interact

1. **No Raw PII Crosses to `vLLM`:** Even though `vLLM` runs on-prem/air-gapped, `extraction_activity.py` only ever receives **tokenized text** and **pixel-redacted PNGs** from `s3://redacted-pages/`.
2. **Zero Autonomous Tool Use & Guided JSON (`ARCHITECTURE.md` §7.3):** The VLM emits **passive JSON only** (no direct SQL, T24, or SMTP tool access) using versioned prompt templates with strict untrusted-data delimiters, `vLLM` guided JSON decoding, and Pydantic v2 validation.
3. **Memory & Instruction Injection:** `extraction_activity.py` assembles context from 4-eyes-verified `ACTIVE` `counterparty_memory_hint` rows (`pgvector`) and versioned `issuer_template_profile` extraction/footnote instructions, while routing lightweight email classification to the local SLM (`FR-5.5`).
4. **In-VPC Re-Hydration:** Only `core_api_activity.py` (running inside Zone A) reads `pii:vault:{trade_case_id}` from Redis to re-hydrate client/account fields immediately before calling `trade-core-api`.
5. **Multi-Span Citations & Email Policy Guardrails:** Extraction prompts + Pydantic validators require `[x1, y1, x2, y2]` + `verbatim_text_span` on every field, plus `footnote_spans` (`FR-4.8`). `email_draft_activity.py` enforces domain-constrained templates blocking off-policy language, unmasked PII, and external URLs/tracking images.

---

## 4. How Testing Binds to the Architecture
* **Unit Tests (`tests/unit/`):** Test `detectors.py`, `pdf_redactor.py`, `fail_closed_verifier.py` (simulated timeout/leakage), email policy checks, and `core_banking.py` Pydantic validation offline.
* **BDD (`pytest-bdd` in `tests/bdd/`):** Binds `@ingestion`, `@extraction`, `@citations`, `@privacy`, `@security`, `@guardrails`, and `@feedback-loop` scenarios from `features/` (including [08_ai_security_and_owasp_safeguards.feature](../features/08_ai_security_and_owasp_safeguards.feature)).
