# Architecture Document: Bespoke Security Order & Execution Advice Validation

_Generated: 2026-12-09 | Status: Draft v1.0 | Domain: Private Banking Back Office / Trade Operations_  
_Stack: Java 21+ (Spring Boot 3.3+) Core API + Flowable BPMN 2.0 + Python 3.12+ AI/Eval Workers + React 19 / Next.js 15 + PostgreSQL 16 (`pgvector`) + Redis 7 + Air-Gapped On-Prem LLMs_

---

## 1. System Overview & Architectural Decisions

### 1.1 Purpose & Scope
This document defines the production architecture for the **Bespoke Security Order & Execution Advice Validation** platform specified in [REQUIREMENTS.md](./REQUIREMENTS.md). The system automates ingestion, multimodal extraction, deterministic core-banking verification, and risk-based routing for non-standard private banking instruments (**Structured Notes, OTC Derivatives, Private Placements, and EAM Executions**) while enforcing **strict 4-eyes operational control**, **zero-egress air-gapped AI privacy**, and **<= 45s P95 end-to-end latency**.

### 1.2 Key Architectural Decisions (ADRs)

| Decision | Choice | Rationale & Trade-Off |
| :--- | :--- | :--- |
| **Polyglot Core + AI Boundary** | **Java 21+ (Spring Boot 3.3+)** for Core API, Flowable, T24 integration, 4-Eyes RBAC, & Audit; **Python 3.12+** for AI/VLM extraction, PII masking, & Evals | Banking core integrations, strict type-safe domain rules, Flowable BPMN tasks, and 4-eyes state machines leverage Spring Boot + Virtual Threads; multimodal PDF/OCR, local NER/SLM, and statistical evals (`Wilson CI`, `McNemar`) leverage Python's ML ecosystem. Clear boundary via Flowable External Worker / internal REST. |
| **Air-Gapped On-Prem AI** | **Zero External Egress** (On-Prem / Private VPC GPU cluster serving local VLMs & SLMs) | Eliminates third-party data residency risk while still enforcing the **Local Pre-LLM PII Masking + Visual Redaction Gate** internally so Counterparty Memory, Mistake Ledgers, and Golden Datasets never store raw client PII. |
| **Workflow Orchestration** | **Flowable** (BPMN 2.0 / Spring Boot Starter) backed by PostgreSQL — **no LangChain / LangGraph** | Unlike LLM-driven LangChain/LangGraph loops, Flowable provides deterministic, auditable BPMN control flow, native `OPS_MAKER`/`OPS_CHECKER` `UserTask` queues with SLA timers, Java/Spring Boot alignment, per-trade **Retry Circuit Breakers (max 3)**, dead-letter escalation, and weekly clustering timer jobs. |
| **Unified Persistence** | **PostgreSQL 16+** (`ACID` + `JSONB` + `pgvector`) + **Redis 7+** + **MinIO (S3)** | Single relational ACID store for trade state, immutable 7-year audit logs, and `pgvector` embeddings for Counterparty Memory—avoiding a separate vector DB operational silo. Redis serves as the ephemeral PII Token Vault (TTL) and distributed lock/cache. |
| **Frontend Workbench** | **React 19 + Next.js 15 (App Router)** | Server-authenticated BFF pattern keeps Keycloak OIDC tokens off the browser (`HttpOnly` cookies) while delivering a responsive Maker Exception Queue, PDF.js bounding-box highlighter, and Template Management UI. |
| **Zero Autonomous LLM Tool Use** | **Passive JSON Output Only** (No LLM Tool-Calling; Flowable + `core-api` execute all APIs) | Prevents out-of-control loops, indirect prompt injection, and unauthorized T24/SQL/SMTP actions. The VLM emits passive JSON only; Flowable BPMN + deterministic Java `core-api` delegates execute all T24, DB, and approved email calls behind `max = 3` circuit breakers and 4-eyes RBAC. |
| **Deterministic, Versioned Prompts** | **Versioned System Templates + `vLLM` Guided JSON + Grounded Memory Slots** | Ensures immutable Core Banking schema compliance (`FR-4.0`), defends against indirect prompt injection via strict data delimiters, and enables reproducible **McNemar ($p < 0.05$) & Wilson CI** CI/CD gating—while injecting only 4-eyes-verified `pgvector` Counterparty Memory and versioned `issuer_template_profile` instructions. |

---

## 2. System Architecture Topology

```mermaid
flowchart TD
    subgraph External["External & Core Banking Systems"]
        MB["Shared Mailbox (MS Graph / IMAP)"]
        T24["Core Banking / OMS (Temenos T24)"]
        IDP["Keycloak OIDC / Enterprise AD"]
    end

    subgraph VPC["Air-Gapped Private Banking VPC / On-Prem Kubernetes"]
        subgraph UI["Presentation Tier"]
            WEB["Next.js 15 Workbench (Maker / Checker / Template UI)"]
        end

        subgraph Core["Core Control Plane (Java 21 / Spring Boot 3.3+)"]
            API["Core Trade API & 4-Eyes State Machine"]
            GUARD["Online Deterministic Guards & Citation Gate"]
            T24AD["T24 Reconciliation & Pre-Settlement Adapter"]
            TPL["Template & Tolerance Registry"]
        end

        subgraph Orch["Durable Orchestration"]
            FLOW["Flowable BPMN Engine"]
        end

        subgraph AI["AI, Privacy & Eval Workers (Python 3.12+)"]
            ING["Ingestion & Thread Consolidation Worker"]
            PII["Local PII Masking + Pixel Redaction + Verifier Gate"]
            EXT["Multimodal Extraction & Footnote Agent"]
            EVAL["Offline Eval & Weekly Clustering Engine"]
        end

        subgraph Inference["On-Prem GPU Inference (Zero External Egress)"]
            GW["Internal Model Gateway"]
            VLM["Local VLM (vLLM / TGI)"]
            SLM["Local NER / SLM"]
        end

        subgraph Data["Data & State Tier"]
            PG[("PostgreSQL 16 + pgvector (ACID, Audit, Memory)")]
            RED[("Redis 7 (Ephemeral PII Vault & Cache)")]
            OBJ[("MinIO / S3 (AES-256 PDFs & Redacted Pages)")]
        end
    end

    MB -->|"Webhook / Poll"| ING
    ING -->|"SHA-256 Dedup & Store"| OBJ
    ING -->|"Start Process"| FLOW
    FLOW -->|"Mask & Redact"| PII
    PII <-->|"Tokenize / Store TTL"| RED
    PII -->|"OCR / NER"| SLM
    PII -->|"Fail-Closed Verified"| EXT
    EXT <-->|"Prompt + Redacted Page"| GW
    GW --> VLM
    EXT <-->|"Counterparty Hints"| PG
    EXT -->|"Canonical JSON + BBoxes"| GUARD
    GUARD -->|"Pass"| T24AD
    GUARD -->|"Fail / BAD_CITATION"| API
    T24AD <-->|"Read/Stage APIs"| T24
    T24AD -->|"Risk-Based Route"| API
    API <--> PG
    WEB <-->|"HTTPS / OIDC"| API
    WEB <-->|"Auth"| IDP
    API <-->|"Verify Token"| IDP
    EVAL <--> PG
    EVAL -->|"McNemar Gate"| TPL
```

---

## 3. Component Breakdown

### 3.1 Core Trade API (`trade-core-api` — Java 21 / Spring Boot 3.3+)
* **Responsibility:** System of record for trade lifecycle state (`INGESTED` -> `EXTRACTED` -> `VALIDATED` -> `AUTO_STAGED` / `EXCEPTION_QUEUE` -> `MAKER_STAGED` -> `CHECKER_RELEASED`), strict 4-eyes enforcement (`checker_id != maker_id`), Temenos T24 reconciliation & pre-settlement checks, Template Management & Tolerance Profiles, and immutable 7-year audit logging.
* **Key Modules (Modular Monolith):**
  * `ingestion`: Mailbox metadata registry, idempotency key enforcement (`sha256(message_id + attachment_hash)`).
  * `validation`: Online Deterministic Guards (`Notional * Price == Settlement Amount`, ISO 6166 ISIN Luhn checksum, date ordering, tranche sum, conditional product fields) and Citation-to-Value consistency verification.
  * `routing`: Risk-based router evaluating per-field confidence thresholds, hard-stop overrides, and template quarantine status.
  * `hitl`: Annotated Exception Queue API, Maker diff capture, pre-drafted email persistence, rubber-stamping dwell-time detector, and 4-eyes Checker release gate.
  * `temenos`: Resilience4j-wrapped T24/OMS adapter (circuit breaker, bounded retries, read-only blotter/SSI/suitability queries, staging payload submission).
* **Exposes:** REST `/api/v1/*` (OpenAPI 3.1), internal `/internal/v1/*` and Flowable External Worker endpoints for AI/Eval workers.

### 3.2 AI & Privacy Workers (`trade-ai-workers` — Python 3.12+ / Flowable External Workers)
* **Responsibility:** Heavyweight document processing, local PII protection, and multimodal LLM orchestration.
* **Key Workers:**
  * **Ingestion & Consolidation Worker:** Connects to MS Graph / IMAP, groups threads via `Message-ID` / `In-Reply-To` / `References`, deduplicates attachments by `SHA-256`, and links threads to Client Portfolio & RM Blotter candidates.
  * **Local Pre-LLM PII Masking Pipeline:**
    1. Deterministic regex/checksum + Core Banking Client/RM Master Directory lookup.
    2. Local On-Prem NER/SLM for unstructured PII (names, UBOs, addresses).
    3. Visual PDF Redaction: maps PII spans to PDF coordinates and solid black-boxes page images before VLM inference.
    4. Stores reversible format-preserving mappings (`<CLIENT_NAME_1>`) in **Redis Ephemeral Token Vault** (per-trade TTL).
    5. **Fail-Closed Gate:** Secondary local verifier scans outbound text and redacted images; aborts LLM call on any error, timeout, or residual PII detection.
  * **Multimodal Extraction & Normalization Agent:** Queries `pgvector` for Counterparty Memory hints (`issuer_template_id`), invokes the air-gapped VLM via the Internal Model Gateway, follows footnote/appendix cross-references (`FR-4.8`), and emits the **immutable Core Banking JSON schema** with `[x1, y1, x2, y2]` bounding boxes, `verbatim_text_span`, and calibrated confidence scores.
  * **Pre-Drafted Query Email Generator:** Drafts broker/RM discrepancy emails citing exact field mismatches and document sections.

### 3.3 Evaluation & Continuous Learning Engine (`trade-eval-engine` — Python 3.12+)
* **Responsibility:** Offline CI/CD regression gating, weekly failure clustering, and feedback-loop governance.
* **Capabilities:**
  * **Offline Golden Dataset Suite:** Computes Critical-Field Normalized EM, Numeric Tolerance, Spatial IoU (`>= 0.5`), Footnote Recall, `tasks_missing_citation`, `tasks_ignoring_citation`, ECE calibration, and Residual PII Leakage (`0.0%` hard-block).
  * **Statistical Rigor:** Stratified by `issuer_template_id` with **95% Wilson Score / Bootstrap CIs** and **McNemar's paired test ($p < 0.05$)** for model/prompt promotion.
  * **Weekly Failure Clustering:** Flowable timer job clustering 7-day `AGENT_EXTRACTION_ERROR`, `MAKER_EVALUATION_ERROR`, and `POST_BOOKING_BREAK` records, ranking clusters by **Auto-Stage unlock potential**, and proposing candidate hints/rules.
  * **Auto-Quarantine & Burn-In Controller:** Monitors rolling error rates (`>= 3` consecutive failures, `> 15%` over last 20 trades, or any `False Auto-Stage`), quarantines templates, and enforces the **20-trade zero-error burn-in** before re-enablement.

### 3.4 Operations Workbench (`ops-workbench` — React 19 / Next.js 15)
* **Responsibility:** Unified UI for Operations Makers, 4-Eyes Checkers, and Platform Admins.
* **Views:**
  * **Annotated Exception Queue:** Green/Amber/Red field triage, side-by-side `PDF.js` viewer with interactive bounding-box highlights & user-drawn box correction, inline Checker-to-Maker historical warnings, and pre-drafted email editor.
  * **4-Eyes Release Queue:** Independent Checker review for both Auto-Staged and Maker-corrected trades (`checker_id != maker_id` enforced).
  * **Template Management UI:** Product Validation & Tolerance Profiles, Broker Source-Mapping Configurator (`draft -> Golden Sample dry-run -> 4-eyes admin approval -> versioned publish / rollback`).
  * **Eval & Telemetry Dashboard:** Live citation usage, token/cost per trade, ECE drift, and quarantine status.

---

## 4. End-to-End Sequence & PII-Safe Data Flow

```mermaid
sequenceDiagram
    autonumber
    participant MB as Shared Mailbox
    participant FLOW as Flowable BPMN Engine
    participant PII as Local PII Masker & Redactor
    participant RED as Redis Token Vault
    participant VLM as Air-Gapped VLM Gateway
    participant GRD as Java Guards & T24 Adapter
    participant UI as Next.js Maker/Checker UI
    participant MEM as 4-Eyes Memory & PG

    MB->>FLOW: Consolidated email thread + SHA-256 PDF
    FLOW->>PII: Extract text/images & detect PII
    PII->>RED: Store reversible tokens (TTL = 24h)
    PII->>PII: Pixel-redact PDF & run Fail-Closed Verifier
    alt Residual PII or Verifier Error
        PII-->>FLOW: Abort LLM -> Route to Human Exception Queue
    else Masking Verified
        PII->>VLM: Masked text + redacted page images + Counterparty Hints
        VLM-->>FLOW: Canonical JSON + BBoxes + Confidence + Citations
    end

    FLOW->>GRD: Re-hydrate PII inside VPC & run Deterministic Guards
    alt Guard / Citation Fail (Retry <= 3)
        GRD-->>FLOW: Retry extraction with error feedback (Circuit Breaker max 3)
    else Guards Pass
        GRD->>GRD: T24 Blotter Match + Cash/Suitability/SSI Checks
        alt High Confidence + Exact Match + Not Quarantined
            GRD->>UI: Route to Auto-Stage Queue (Pending Checker)
        else Discrepancy / Low Confidence
            GRD->>UI: Route to Annotated Exception Queue (Maker)
        end
    end

    UI->>GRD: Maker resolves & stages (Diff + Dwell-Time captured)
    UI->>GRD: Checker (checker_id != maker_id) releases to T24
    GRD->>MEM: 4-Eyes Memory Gate -> Index anonymized hint & audit log
```

### 4.1 Flowable BPMN 2.0 Orchestration Workflow (`trade-validation-process` & `weekly-failure-clustering`)

```mermaid
flowchart TD
    START(["Start Event: Consolidated Email + SHA-256 PDF"]) --> ING["External Worker (ai-workers):<br/>Entity Linking & Idempotency Check"]
    ING --> PII["External Worker (ai-workers):<br/>Local PII Masking, Pixel Redaction & Redis Vault"]
    PII --> VERIFY{"Fail-Closed PII<br/>Verifier Gate"}

    VERIFY -->|"Residual PII / Timeout"| MAKER_TASK
    VERIFY -->|"Verified Clean (0% PII)"| VLM["External Worker (ai-workers):<br/>pgvector Hints + Air-Gapped VLM Extraction"]

    VLM --> GUARD["JavaDelegate (core-api):<br/>In-VPC Re-Hydration, Deterministic Guards & Citation Gate"]
    GUARD --> GUARD_OK{"Guards & Citations<br/>Pass?"}

    GUARD_OK -->|"Fail / BAD_CITATION"| CB{"Circuit Breaker:<br/>retry_count <= 3?"}
    CB -->|"Yes (Increment)"| VLM
    CB -->|"No (Exhausted)"| MAKER_TASK

    GUARD_OK -->|"Pass"| T24["JavaDelegate (core-api):<br/>T24 Parallel Checks (Blotter, Cash, Suitability, SSI)"]
    T24 --> ROUTE{"Risk-Based Routing:<br/>High Conf + Exact Match + Not Quarantined?"}

    ROUTE -->|"Yes (AUTO_STAGED)"| CHECKER_TASK
    ROUTE -->|"No (EXCEPTION_QUEUE)"| MAKER_TASK["Flowable UserTask (OPS_MAKER):<br/>Annotated Exception Queue + Pre-Drafted Email"]

    MAKER_TASK -->|"Maker Stages (Diff + Dwell-Time)"| CHECKER_TASK["Flowable UserTask (OPS_CHECKER):<br/>4-Eyes Release Queue (checker_id != maker_id)"]

    CHECKER_TASK --> CHK_DEC{"Checker<br/>Decision?"}
    CHK_DEC -->|"Reject (MAKER_EVALUATION_ERROR)"| LOOPBACK["JavaDelegate (core-api):<br/>Log Mistake Ledger, Inline Warning & Quarantine Check"]
    LOOPBACK --> MAKER_TASK

    CHK_DEC -->|"Release (CHECKER_RELEASED)"| BOOK["JavaDelegate (core-api):<br/>Stage/Book in T24 + Hash-Chained Audit Log"]
    BOOK --> MEM["External Worker (ai-workers):<br/>4-Eyes Memory Gate -> PII Scrub -> pgvector Hint"]
    MEM --> END(["End Event: Trade Completed"])

    subgraph Weekly["Weekly Failure Clustering Process (Timer Start Event)"]
        TIMER(["7-Day Flowable Timer"]) --> CLUS["External Worker (eval-engine):<br/>Cluster Mistakes, Rank STP Unlock & Enrich Golden Set"]
        CLUS --> MCN["CI/CD Gate: Wilson CI + McNemar (p < 0.05)"]
    end
```

* **External Worker Tasks (`ai-workers`, `eval-engine`):** Long-running Python ML/document tasks (`Entity Linking`, `PII Masking`, `VLM Extraction`, `Memory Scrubbing`, and `Weekly Clustering`) poll Flowable topics without blocking Java threads.
* **JavaDelegates (`core-api`):** Fast, transactional Zone A tasks (`Deterministic Guards`, `Citation Gate`, `T24 Parallel Checks`, `Audit Log`, `Quarantine Check`) execute inside Spring Boot with Java 21 Virtual Threads.
* **Human `UserTask`s (`ops-workbench`):** On the **Auto-Stage** path, the Agent acts as Maker and routes directly to the `OPS_CHECKER` `UserTask` (`maker_id IS NULL`). `OPS_MAKER` `UserTask`s are created **only** for `EXCEPTION_QUEUE` trades so `OPS_CHECKER` never edits and approves their own manual fix (`checker_id != maker_id`). Both queues use native Flowable candidate groups and SLA timers.

---

## 5. Data Architecture & Schema Strategy

### 5.1 Core Entities (PostgreSQL 16 + `pgvector`)
* `trade_case`: Master aggregate (`id` UUID, `idempotency_key` UNIQUE, `thread_id`, `instrument_type`, `sub_product_type`, `issuer_template_id`, `status`, `routing_decision`, `maker_id`, `checker_id`, `t24_booking_ref`, `created_at`).
* `document_artifact`: Deduplicated attachments (`id`, `trade_case_id` FK, `sha256_hash` UNIQUE per thread, `original_s3_uri`, `redacted_s3_uri`, `page_count`).
* `extracted_trade_payload`: Versioned canonical Core Banking JSONB (`id`, `trade_case_id`, `attempt_no`, `canonical_json` JSONB, `model_id`, `model_version`, `token_usage` JSONB).
* `field_citation`: Verifiable dual citations (`id`, `payload_id`, `field_name`, `document_hash`, `page_number`, `bbox` `[x1,y1,x2,y2]`, `verbatim_text_span`, `rule_id`, `confidence_score`, `citation_status`).
* `hitl_correction_diff`: Structured Maker/Checker overrides (`id`, `trade_case_id`, `field_name`, `original_value`, `corrected_value`, `reason_code`, `actor_id`, `actor_role`, `dwell_time_ms`, `verified_by_checker_id`).
* `mistake_ledger_entry`: Append-only episodic ledger (`id`, `mistake_type` ENUM `AGENT_EXTRACTION_ERROR | MAKER_EVALUATION_ERROR | POST_BOOKING_BREAK`, `issuer_template_id`, `field_name`, `root_cause_code`, `anonymized_diff` JSONB, `created_at`).
* `counterparty_memory_hint`: 4-eyes verified semantic hints (`id`, `issuer_template_id`, `field_name`, `hint_text`, `embedding` `vector(1024)`, `status` `ACTIVE | PAUSED`, `lift_delta`).
* `issuer_template_profile`: UI-configured source-to-core-banking mappings (`id`, `issuer_template_id`, `version`, `mapping_rules` JSONB, `tolerance_profile` JSONB, `quarantine_status`, `burn_in_remaining`).
* `audit_event`: Immutable, hash-chained 7-year audit log (`id`, `trade_case_id`, `event_type`, `actor_id`, `payload_hash`, `prev_event_hash`, `created_at`) — partitioned by `created_at` (monthly) with `REVOKE UPDATE, DELETE` at DB role level.

### 5.2 Entity Relationship Diagram

```mermaid
erDiagram
    TRADE_CASE ||--o{ DOCUMENT_ARTIFACT : "has attachments"
    TRADE_CASE ||--o{ EXTRACTED_TRADE_PAYLOAD : "produces attempts"
    EXTRACTED_TRADE_PAYLOAD ||--o{ FIELD_CITATION : "grounded by"
    TRADE_CASE ||--o{ HITL_CORRECTION_DIFF : "captures overrides"
    TRADE_CASE ||--o{ AUDIT_EVENT : "logs lineage"
    ISSUER_TEMPLATE_PROFILE ||--o{ TRADE_CASE : "governs thresholds"
    ISSUER_TEMPLATE_PROFILE ||--o{ COUNTERPARTY_MEMORY_HINT : "indexed by"
    ISSUER_TEMPLATE_PROFILE ||--o{ MISTAKE_LEDGER_ENTRY : "clusters errors"
```

---

## 6. API Design & Inter-Service Contracts

* **External / Workbench API:** RESTful JSON over HTTPS (`/api/v1`), OpenAPI 3.1, rate-limited per user session via Redis.
* **Internal Worker Contract:** Flowable External Worker Tasks + mTLS internal REST (`/internal/v1`) between `trade-core-api` and `trade-ai-workers`.

| Method | Path | Description | Auth / Role |
| :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/cases?queue=EXCEPTION\|AUTO_STAGE` | List prioritized trade cases for Maker or Checker | `MAKER`, `CHECKER` |
| `GET` | `/api/v1/cases/{id}` | Get canonical payload, citations, T24 checks, & PDF URL | `MAKER`, `CHECKER`, `AUDITOR` |
| `POST` | `/api/v1/cases/{id}/maker-stage` | Submit Maker overrides, reason codes, & stage trade | `MAKER` |
| `POST` | `/api/v1/cases/{id}/checker-release` | 4-Eyes release to Core Banking (`checker_id != maker_id`) | `CHECKER` |
| `POST` | `/api/v1/cases/{id}/checker-reject` | Reject Maker submission (`MAKER_EVALUATION_ERROR` loop) | `CHECKER` |
| `POST` | `/api/v1/cases/{id}/query-email` | Approve & send pre-drafted broker/RM discrepancy email | `MAKER` / `CHECKER` |
| `GET/PUT` | `/api/v1/templates/{issuerTemplateId}` | Manage source-mapping & tolerance profiles (draft/publish) | `OPS_LEAD`, `PLATFORM_ENG` |
| `GET` | `/api/v1/evals/telemetry` | Citation usage, token cost, drift, & quarantine metrics | `PLATFORM_ENG`, `AUDITOR` |

---

## 7. Security, Privacy & 4-Eyes Control Architecture

### 7.1 Authentication & RBAC
* **Identity Provider:** Self-hosted **Keycloak** (OIDC / OAuth 2.1 + PKCE) federated with the bank's Enterprise Active Directory.
* **Token Handling:** Next.js 15 BFF stores short-lived access tokens (15 min) and rotating refresh tokens in `HttpOnly`, `Secure`, `SameSite=Strict` cookies; `trade-core-api` validates JWT signatures (`RS256`) on every request.
* **Strict RBAC & 4-Eyes Enforcement:**
  * Roles: `OPS_MAKER`, `OPS_CHECKER`, `RM_VIEWER`, `OPS_LEAD`, `PLATFORM_ENG`, `COMPLIANCE_AUDITOR`.
  * Enforced at **both** Spring Security (`@PreAuthorize`) and PostgreSQL (`CHECK (checker_id IS NULL OR checker_id <> maker_id)`).

### 7.2 Zero-Egress PII Masking & Data Protection
* **In Transit & At Rest:** TLS 1.3 (including mTLS between internal services) and AES-256 encryption (PostgreSQL TDE/disk encryption, MinIO SSE-KMS, Redis TLS + encrypted values).
* **Ephemeral Token Vault:** Redis stores `pii:vault:{trade_case_id}:{token_id}` with a strict 24-hour TTL; PII is re-hydrated *only* inside `trade-core-api` for T24 API calls and authenticated Maker/Checker UI rendering.
* **Memory & Golden Set Hygiene:** `counterparty_memory_hint`, `mistake_ledger_entry`, and Golden Datasets undergo automated NER/regex scrubbing before persistence (`0.0%` residual PII tolerance).

### 7.3 AI Security & OWASP LLM Safeguards

| Threat Vector | Architectural Safeguards Enforced |
| :--- | :--- |
| **Prompt Injection** | No raw user chat prompt reaches the VLM; prompts use versioned system templates with strict data delimiters, `vLLM` guided JSON schema decoding, and strict Pydantic v2 validation (`FR-4.0`). |
| **Indirect Prompt Injection** | Email bodies, OCR text, and PDF pages are isolated as untrusted data; **4-Eyes Memory Gate (`FR-7.3`)** prevents unverified edits from poisoning `counterparty_memory_hint`; **Citation Verification Gate (`FR-4.6`, `FR-4.9`)** requires `verbatim_text_span` inside `[x1, y1, x2, y2]` to deterministically normalize to the emitted value (`BAD_CITATION` blocks Auto-Stage). |
| **Data Exfiltration** | **Air-gapped On-Prem GPU (`NFR-8.1c`)** + K8s zero-egress `NetworkPolicy` on `K8S_GPU` & `DataNet`; Pre-LLM PII masking + fail-closed verifier gate; no external URL/image rendering in `ops-workbench` or email drafts. |
| **Excessive Agency** | LLM **cannot** book trades or send external emails; Flowable BPMN enforces **4-Eyes Checker Release (`checker_id != maker_id`)** for T24 booking (`FR-6.4`), explicit human approval for query emails, and a **max 3 retry circuit breaker (`FR-7.8`)**. |
| **Insecure Tool Use** | The VLM has **zero direct tool, SQL, or T24 access**—it only emits passive JSON. All T24 calls, DB writes, and email sends execute in deterministic `core-api` Java code behind `@PreAuthorize` RBAC, Resilience4j, and parameterized queries. |
| **Harmful Content** | Pre-drafted broker/RM emails use domain-constrained discrepancy templates, pass PII/policy checks, require human Maker/Checker review before sending, and are scored by offline tone/quality evals (`>= 4.5 / 5.0`). |
| **Sensitive-Data Disclosure** | Zone A vs. Zone B isolation, solid black-box PDF pixel redaction, Redis Ephemeral Token Vault (`24h` TTL), `0.0%` residual PII gate on memory/logs/Golden Set (`NFR-8.1d`), TLS 1.3 + AES-256, and Next.js BFF `HttpOnly` cookies. |

---

## 8. Resilience, Latency Budget & Failure Management

### 8.1 Latency Budget (Target: `<= 45s P95` for 15-page PDF)
| Pipeline Stage | P95 Budget | Optimization Strategy |
| :--- | :--- | :--- |
| Ingestion, Dedup & Thread Link | `2.0 s` | Async webhook + SHA-256 lookup + Redis cache |
| Local PII Masking & Pixel Redaction | `5.0 s` | Parallel page rendering + batched local NER/SLM |
| Multimodal VLM Extraction | `26.0 s` | Parallel page-batch inference on local vLLM + prompt caching |
| Deterministic Guards & T24 Checks | `4.0 s` | Java Virtual Threads parallelizing T24 blotter/SSI/suitability calls |
| Risk Routing & Persistence | `1.5 s` | Single ACID transaction + pre-signed MinIO URL |
| **Total (with 6.5s headroom)** | **`38.5 s`** | **Well under 45.0s P95 SLA** |

### 8.2 Circuit Breakers, Quarantine & Escalation
* **Per-Trade Retry Circuit Breaker (`FR-7.8`):** Flowable BPMN retry counter caps extraction/schema-repair/citation-verification retries at **`max = 3`**. On exhaustion, preserves partial state and routes to the Annotated Exception Queue `UserTask`.
* **Template Auto-Quarantine (`FR-7.9`):** Rolling window check in `trade-core-api` automatically disables Auto-Stage for an `issuer_template_id` on `>= 3` consecutive failures, `> 15%` error rate over 20 trades, or any single `False Auto-Stage` event.
* **Supervised Re-Enablement (`FR-7.11`):** Requires passing the Offline Golden Dataset Gate + `20` consecutive zero-error Maker-verified trades.

---

## 9. Deployment Topology (Air-Gapped On-Prem / Private VPC)

```mermaid
graph TB
    subgraph OnPrem["Air-Gapped Private Banking Data Center / VPC"]
        subgraph Edge["DMZ / Internal Ingress"]
            LB["Internal Load Balancer / Envoy (TLS 1.3)"]
            KC["Keycloak OIDC"]
        end

        subgraph K8S_App["Kubernetes App Node Pool"]
            WEB["Next.js 15 Workbench (2+ replicas)"]
            JAVA["Spring Boot Core API (3+ replicas)"]
            FLOW["Flowable Engine (embedded in Core API)"]
            PY["Python AI & Eval Workers (Autoscale)"]
        end

        subgraph K8S_GPU["Kubernetes GPU Node Pool (No Egress)"]
            GW["Internal Model Gateway"]
            VLM["vLLM (Local VLM)"]
            SLM["Local NER / SLM"]
        end

        subgraph DataNet["Isolated Data Subnet"]
            PG[("PostgreSQL 16 HA + pgvector")]
            RED[("Redis 7 Sentinel")]
            MINIO[("MinIO Object Store (AES-256)")]
        end
    end

    Users["Ops Makers / Checkers / Admins"] -->|HTTPS| LB
    LB --> WEB
    WEB --> JAVA
    WEB --> KC
    JAVA <--> PG
    JAVA <--> RED
    TMP <--> PG
    PY <--> FLOW
    PY <--> GW
    GW --> VLM
    GW --> SLM
    PY <--> RED
    PY <--> MINIO
```

### Environment Strategy
* **Development:** Docker Compose (Spring Boot + Flowable, Python Workers, Next.js, PostgreSQL+pgvector, Redis, Mock T24 + small quantized local VLM/SLM).
* **Staging / UAT:** On-Prem K8s namespace with anonymized Golden Dataset replay and Shadow-Mode Model Evaluation.
* **Production:** Multi-AZ On-Prem K8s cluster with strict NetworkPolicies blocking all external internet egress from `K8S_GPU` and `DataNet`.

---

## 10. Recommended Project Structure (Monorepo)

```text
trade-advice-matcher/
├── REQUIREMENTS.md
├── ARCHITECTURE.md
├── apps/
│   └── ops-workbench/                  # Next.js 15 + React 19 + PDF.js
│       ├── src/app/                    # App Router (exception-queue, release-queue, templates, evals)
│       ├── src/components/             # PdfBboxViewer, FieldTriageCard, EmailDraftEditor
│       └── package.json
├── services/
│   ├── core-api/                       # Java 21 + Spring Boot 3.3+ Modular Monolith
│   │   ├── src/main/java/com/bank/trade/
│   │   │   ├── ingestion/
│   │   │   ├── validation/             # Deterministic guards & citation consistency
│   │   │   ├── routing/                # Risk-based router & quarantine
│   │   │   ├── hitl/                   # 4-eyes Maker/Checker & diff capture
│   │   │   ├── temenos/                # T24/OMS adapter (Resilience4j)
│   │   │   ├── template/               # UI-configured mapping & tolerance registry
│   │   │   └── audit/                  # Immutable 7-year audit log
│   │   ├── src/main/resources/db/migration/  # Flyway SQL migrations
│   │   ├── src/main/resources/processes/     # Flowable BPMN 2.0 process definitions
│   │   └── pom.xml
│   ├── ai-workers/                     # Python 3.12+ Flowable External Workers & FastAPI sidecar
│   │   ├── app/
│   │   │   ├── workers/                # Flowable External Worker polling & task handlers
│   │   │   ├── activities/             # ingestion, pii_masking, vlm_extract, email_draft
│   │   │   ├── privacy/                # NER/SLM + PyMuPDF visual redaction + Redis vault
│   │   │   └── schemas/                # Fixed Core Banking Pydantic v2 contracts
│   │   └── pyproject.toml
│   └── eval-engine/                    # Offline Golden Set, McNemar, Weekly Clustering
│       ├── evals/                      # Wilson CI, IoU, ECE, Residual PII tests
│       ├── clustering/                 # Weekly failure clustering & STP-opportunity ranker
│       └── pyproject.toml
├── infra/
│   ├── k8s/                            # Helm charts & NetworkPolicies (Zero-Egress)
│   ├── keycloak/                       # Realm & RBAC role definitions
│   └── docker-compose.yml              # Local dev stack
└── .github/workflows/                  # CI/CD + Offline Golden Dataset Gate
```

---

## 11. Dependencies & Tooling Reference

| Layer | Technology / Library | Version | Purpose |
| :--- | :--- | :--- | :--- |
| **Core API** | Java / Spring Boot / Spring Data JPA / Flyway | `21 LTS` / `3.3.x` / `10.x` | Control plane, T24 adapter, ACID persistence, migrations |
| **Resilience & Auth** | Resilience4j / Spring Security OAuth2 / Keycloak | `2.2.x` / `6.3.x` / `26.x` | T24 circuit breakers, OIDC JWT validation, 4-eyes RBAC |
| **Workflow & AI Workers** | Flowable BPMN / Python / FastAPI / Pydantic | `7.x` / `3.12+` / `0.115.x` / `2.10.x` | Durable BPMN task orchestration, strict schema validation |
| **PDF & Vision** | PyMuPDF (`fitz`) / Pillow / vLLM | `1.24.x` / `11.x` / `0.6.x` | Bounding-box extraction, pixel redaction, air-gapped VLM |
| **Database & Cache** | PostgreSQL (`pgvector`) / Redis / MinIO | `16+` (`0.7.x`) / `7.4.x` / `RELEASE` | ACID + vector memory, ephemeral PII vault, AES-256 objects |
| **Frontend** | Next.js / React / TypeScript / PDF.js | `15.x` / `19.x` / `5.x` / `4.x` | BFF + Maker/Checker UI + interactive PDF highlights |
| **Observability** | OpenTelemetry + Prometheus + Grafana + Loki | `OTel 1.x` | Traces, citation/token metrics, structured JSON logs |

---

## 12. Observability, Telemetry & CI/CD Gates

* **OpenTelemetry (W3C Trace Context):** Propagated from `ingestion` -> `Flowable` -> `ai-workers` -> `core-api` -> `T24` so every trade has a single end-to-end trace.
* **AI & Citation Telemetry (`FR-5.8`, `FR-5.9`):** Exported to Prometheus/Grafana per `agent_stage`, `issuer_template_id`, and `field_name`:
  * `tasks_missing_citation` (Alert if `> 0`) and `tasks_ignoring_citation` (Hard-block on Auto-Stage).
  * `input_tokens`, `output_tokens`, `cached_tokens`, `retry_token_ratio` (Alert if `> 5.0%`), and P95 latency (`<= 45s`).
* **Offline CI/CD Gate (GitHub Actions / GitLab CI):** Every change to prompts, model versions, OCR engines, or deterministic rules runs `trade-eval-engine` against the anonymized Golden Dataset. Promotion is blocked if Critical-Field EM drops, any synthetic guardrail case leaks, `Residual PII > 0%`, or McNemar's test shows regression.

### 12.1 Production Monitoring, Root-Cause Analysis (RCA) & Remediation Playbook

| Dimension | Detection Signal & Alert Threshold | Root-Cause Analysis (RCA) Path | Automated & Lead Remediation |
| :--- | :--- | :--- | :--- |
| **Quality Drift** | Per-`issuer_template_id` EM drop, `ECE > 0.03`, `False Exception > 15%`, or any `False Auto-Stage` (`>= 0.1%`) | Stratify `eval_run_metric` + `mistake_ledger_entry` by `issuer_template_id`, `field_name`, and `root_cause_code`; inspect `hitl_correction_diff` & Wilson CIs. | **Auto-Quarantine** (`>= 3` fails / `> 15%` / `False Auto-Stage`), pause stale hints (`TEMPLATE_DRIFT`), run Weekly Clustering + ROC threshold sweep, require **20-trade burn-in** (`FR-7.9`, `FR-7.11`). |
| **Retrieval Degradation** | Template hit `< 95%`, Blotter `Precision@1 < 98%`, `tasks_ignoring_citation > 1%` (`> 0%` on Auto-Stage) | Check `pgvector` HNSW recall, `counterparty_memory_hint` `memory_lift_delta`, and `t24:ssi:*` Redis cache staleness. | Pause low-lift hints (`status = 'PAUSED'`), invalidate stale Redis SSI cache, re-run `memory_ablation.py`, and route affected cases to `EXCEPTION_QUEUE`. |
| **Safety Violations** | `tasks_missing_citation > 0`, `BAD_CITATION`, `Residual PII > 0.0%`, guard failure, or rubber-stamp alert | Inspect `field_citation` + `validation_check_result` (`rule_id`), fail-closed verifier logs in Loki, and `dwell_time_ms` in `hitl_correction_diff`. | **Hard-block Auto-Stage** (`FR-4.9`, `FR-5.6`), abort VLM egress on residual PII (`NFR-8.1c`), tighten confidence thresholds, and surface inline Maker warnings (`FR-7.4`). |
| **Latency** | End-to-end P95 `> 45s`, VLM stage `> 26s`, or T24 stage `> 4s` | Trace W3C `traceparent` in OpenTelemetry across `ingestion` -> `Flowable` -> `ai-workers` -> `core-api` -> `T24` to isolate slow stage or GPU queue depth. | Enable parallel page-batching & prefix caching on `vLLM`, scale `ai-workers` External Worker pods, verify Java Virtual Threads on T24 calls, and enforce `max = 3` retry cap. |
| **Availability** | `vLLM` / SLM 5xx, T24 Resilience4j circuit breaker `OPEN`, Flowable External Worker backlog, or mailbox lag | Check K8s pod health (`K8S_GPU`, `core-api`), Resilience4j state metrics, PostgreSQL/Redis Sentinel failover, and Flowable dead-letter jobs. | Bounded retries + dead-letter queue (`NFR-8.4`), fail-closed fallback to `EXCEPTION_QUEUE` (manual Maker review continues unaffected), and Tier 3 incident ticket creation (`FR-7.10`). |
| **Token Consumption** | `retry_token_ratio > 5.0%`, prompt-cache hit-rate drop, or per-trade token spike | Query `extracted_trade_payload.token_usage` (`cached_tokens`, `retry_tokens`) grouped by `issuer_template_id` and `attempt_no`. | Enforce **Per-Trade Retry Circuit Breaker (`max = 3`)** (`FR-7.8`), quarantine looping templates, fix `vLLM` prefix-cache alignment, and cap OCR page-resolution bloat. |
| **Cost** | USD cost per staged trade `> Budget SLA` or Pareto regression in `model_pareto.py` | Combine `token_usage` + `vLLM` GPU utilization by `model_id`/`model_version` and `sub_product_type` to find over-sized model routing. | Route simple email classification/extraction to lightweight SLM, reserve heavy VLM for complex scanned tables (`FR-5.5`), and raise Auto-Stage rate via STP-Opportunity Ranker (`FR-5.10`). |
