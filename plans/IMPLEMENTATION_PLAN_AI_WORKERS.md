# Implementation Plan: Backend — AI & Privacy Workers (`ai-workers`)

> **Module:** `services/ai-workers`  
> **Stack:** Python 3.12+, Flowable External Worker Client, FastAPI 0.115.x (sidecar/webhooks), Pydantic v2 (`2.10.x`), PyMuPDF (`fitz 1.24.x`), Pillow 11.x, Redis 7, `pgvector`  
> **BDD Runner:** `pytest-bdd` (`@ingestion`, `@extraction`, `@citations`, `@privacy`, `@security`, `@guardrails`, `@feedback-loop`)  
> **Aligned Specs:** [REQUIREMENTS.md](../REQUIREMENTS.md) | [ARCHITECTURE.md](../ARCHITECTURE.md) | [DATA_ARCHITECTURE.md](../DATA_ARCHITECTURE.md) | [SPRINT_PLAN.md](../SPRINT_PLAN.md)

---

## 1. Scope & Responsibilities
`trade-ai-workers` handles **unstructured ingestion, zero-egress pre-LLM PII protection, multimodal VLM extraction, Flowable External Worker task execution, pre-drafted query email generation, and PII-scrubbed Counterparty Memory indexing**.

---

## 2. Target Package Structure

```text
services/ai-workers/
├── pyproject.toml
├── app/
│   ├── main.py                         # FastAPI webhook receiver + Flowable External Worker poller
│   ├── workers/
│   │   └── trade_task_handlers.py      # Flowable External Worker topic handlers (max 3 retry circuit breaker)
│   ├── activities/
│   │   ├── ingestion_activity.py       # MS Graph/IMAP, thread grouping, SHA-256 dedup, entity linking
│   │   ├── pii_masking_activity.py     # Regex/Directory + NER/SLM + PyMuPDF pixel redaction + Fail-Closed Gate
│   │   ├── extraction_activity.py      # pgvector hint lookup + air-gapped vLLM inference + footnote following
│   │   ├── core_api_activity.py        # Re-hydrate PII in VPC + submit to trade-core-api /internal/v1/*
│   │   └── email_draft_activity.py     # Pre-drafted broker/RM discrepancy email generator
│   ├── privacy/
│   │   ├── detectors.py                # Regex/checksum (IBAN, TIN) + Client/RM directory + local NER/SLM
│   │   ├── token_vault.py              # Redis ephemeral encrypted vault (pii:vault:{trade_case_id}, 24h TTL)
│   │   ├── pdf_redactor.py             # PyMuPDF solid black-box pixel redaction on page PNGs
│   │   └── fail_closed_verifier.py     # Secondary verifier gate (aborts LLM on residual PII or timeout)
│   ├── memory/
│   │   ├── pii_scrubber.py             # 0.0% residual PII scrubber before memory/ledger writes
│   │   └── counterparty_retriever.py   # pgvector HNSW cosine lookup by issuer_template_id
│   └── schemas/
│       └── core_banking.py             # Immutable Pydantic v2 Core Banking contract (FR-4.0)
└── tests/
    ├── unit/                           # PII recall, redaction, Pydantic schema & footnote tests
    └── bdd/                            # pytest-bdd steps for features/01, 02, 05, 07
```

---

## 3. Critical Pipelines & Guardrails

### 3.1 Idempotent Ingestion & Thread Consolidation (`SP1-04`, `SP1-05`)
* **Thread Grouping (`FR-1.2`):** Group emails by `Message-ID`, `In-Reply-To`, `References`, normalized subject, and trade reference heuristics.
* **Attachment Dedup (`FR-1.3`):** Compute `SHA-256` on every attachment; store in `s3://source-pdfs/{sha256[0:2]}/{sha256}.pdf` and mark `is_latest_amendment = true` on the newest amended document.
* **Idempotency (`NFR-8.4`):** Key `SHA-256(thread_root_msg_id || latest_doc_sha256)` checked against Redis `idemp:ingest:{sha256_key}` and `trade_case.idempotency_key`.
* **Entity Linking (`FR-1.4`):** Match thread to `client_portfolio_id` and `rm_order_ticket_ref` via CIF, ISIN, notional, and RM identifiers.

### 3.2 Zero-Egress Pre-LLM PII Masking & Fail-Closed Gate (`SP2-02`, `SP2-03`)
1. **Detection (`NFR-8.1a`):** Deterministic regex/checksum (IBAN, TIN/SSN, email, phone) + Core Banking Client/RM Master Directory lookup + on-prem NER/SLM for unstructured names, UBOs, and addresses.
2. **Tokenization (`NFR-8.1b`):** Replace with format-preserving placeholders (`<CLIENT_NAME_1>`, `<CLIENT_ACCOUNT_1>`, `<RM_EMAIL_1>`) stored encrypted in Redis (`pii:vault:{trade_case_id}`, `TTL = 24h`).
3. **Visual PDF Redaction:** Map PII spans to PDF coordinates via PyMuPDF and render solid black-boxed PNGs (`s3://redacted-pages/{trade_case_id}/{sha256}/page_{nnn}.png`).
4. **Fail-Closed Verifier (`NFR-8.1c`):** Secondary local verifier scans outbound text and redacted page images; if any residual PII is detected or the pipeline times out/errors, **abort VLM inference** and route to `EXCEPTION_QUEUE`.

### 3.3 Multimodal Extraction, OWASP Safeguards & Dual Citations (`SP2-04`, `SP2-05`)
* **Zero Autonomous LLM Tool Use (`ARCHITECTURE.md` §7.3):** The VLM emits **passive JSON only** and has zero direct access to SQL, Temenos T24 APIs, or SMTP email sending. All external actions are executed by Flowable BPMN + deterministic `core-api` Java delegates behind `max = 3` circuit breakers and 4-eyes RBAC.
* **Versioned Prompts & Guided JSON (`FR-4.0`):** Prompts use versioned system templates with strict untrusted-data delimiters (isolating email bodies, OCR text, and PDF pages against prompt injection), `vLLM` guided JSON schema decoding, and `app/schemas/core_banking.py` Pydantic v2 validation (`STRUCTURED_NOTE`, `OTC_DERIVATIVE`, `PRIVATE_PLACEMENT`, `EAM_EXECUTION`).
* **Memory & Instruction Injection:** At extraction time, `extraction_activity.py` injects only 4-eyes-verified `ACTIVE` `counterparty_memory_hint` rows (`pgvector` HNSW) and versioned `issuer_template_profile` extraction/footnote instructions.
* **Dual Citations & Footnotes (`FR-4.5`–`FR-4.8`):** Every field emits `(document_hash, page_number, [x1, y1, x2, y2], verbatim_text_span)`, plus `footnote_spans` whenever a table cell references a footnote or appendix.
* **Latency, Cost & SLM Routing (`NFR-8.3`, `FR-5.5`):** Route lightweight email classification to the local SLM while reserving the VLM for complex scanned PDFs; parallelize page-batch inference against `vLLM` (`<= 26s` P95 budget) with prefix/prompt caching and emit `token_usage` (`cached_tokens`, `retry_tokens`) telemetry.
* **Circuit Breaker & Fail-Closed Resilience (`FR-7.8`, `NFR-8.4`):** Flowable BPMN retry counter + `trade_task_handlers.py` cap schema-repair / citation-verification retries at **`max = 3`**; on exhaustion or `vLLM` 5xx outages, preserve partial extractions and route to `EXCEPTION_QUEUE`.

---

## 4. Phased Implementation Tasks

### Phase 1: Ingestion, Privacy Gate & Extraction (Sprints 1 & 2)
1. **Ingestion & Entity Linking (`SP1-04`, `SP1-05`):** Implement MS Graph/IMAP poller + webhook endpoint, `SHA-256` MinIO storage, and RM blotter/portfolio candidate matching.
2. **PII Masking & Pixel Redaction (`SP2-02`):** Implement `detectors.py`, `token_vault.py` (Redis 24h TTL), and `pdf_redactor.py` (PyMuPDF solid black-box).
3. **Fail-Closed Verifier (`SP2-03`):** Implement secondary scan + hard-abort path to `EXCEPTION_QUEUE`.
4. **Multimodal Extraction Agent (`SP2-04`):** Implement `core_banking.py` Pydantic v2 schema, `vLLM` client, tight `[x1, y1, x2, y2]` bbox extraction, and multi-span footnote following.
5. **Flowable External Worker Integration (`SP2-05`):** Wire `trade_task_handlers.py` to Flowable BPMN topics with OpenTelemetry trace propagation and `max = 3` retry circuit breaker.

### Phase 2: Pre-Drafted Discrepancy Emails (Sprint 4)
6. **Email Draft Activity (`SP4-02`):** Generate structured broker/RM discrepancy emails using domain-constrained templates citing exact field mismatches and PDF page/section references (`FR-4.2`); run PII and policy checks to block off-policy language, unmasked PII, and external URLs or tracking images; never auto-send without Maker/Checker approval.

### Phase 3: Counterparty Memory & Scrubbing (Sprint 5)
7. **4-Eyes Memory Scrubber & Indexer (`SP5-01`):** Subscribe to Checker-verified diffs from `core-api`, run `pii_scrubber.py` (`0.0%` residual PII), generate 1024-dim embeddings, and insert into `counterparty_memory_hint`.
8. **Memory Retrieval & Citation Telemetry (`SP5-02`):** Query `pgvector` HNSW index for `ACTIVE` hints matching `issuer_template_id`, combine with versioned `issuer_template_profile` instructions in VLM prompt context, and emit `tasks_ignoring_citation` telemetry (`FR-5.8`).

---

## 5. Testing & Verification Strategy
* **PII & Redaction Gate Tests:** Synthetic PII test suite verifying `>= 99.9%` masking recall, `0.0%` residual PII leakage, and fail-closed abort on simulated NER timeout.
* **Schema & Circuit Breaker Tests:** Verify Pydantic v2 rejects invalid Core Banking types/enums and Flowable halts after exactly 3 failed attempts.
* **BDD Suite (`pytest-bdd`):** Bind [01_ingestion_and_consolidation.feature](../features/01_ingestion_and_consolidation.feature), [02_multimodal_extraction_and_citations.feature](../features/02_multimodal_extraction_and_citations.feature), [07_privacy_pii_masking_and_audit.feature](../features/07_privacy_pii_masking_and_audit.feature), and [08_ai_security_and_owasp_safeguards.feature](../features/08_ai_security_and_owasp_safeguards.feature) (`@ingestion`, `@extraction`, `@citations`, `@privacy`, `@security`, `@guardrails`).
