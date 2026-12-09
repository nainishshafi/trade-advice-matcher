# Data Architecture: Bespoke Security Order & Execution Advice Validation

_Generated: 2026-12-09 | Status: Draft v1.0 | Companion to: [REQUIREMENTS.md](./REQUIREMENTS.md) & [ARCHITECTURE.md](./ARCHITECTURE.md)_

---

## 1. Data Architecture Overview & Storage Tiers

The platform separates **sensitive PII/regulatory state**, **ephemeral tokenization state**, **immutable binary artifacts**, and **anonymized AI memory/eval datasets** across three air-gapped storage tiers inside the bank's VPC:

| Tier | Technology | Primary Purpose | Encryption & Retention |
| :--- | :--- | :--- | :--- |
| **Relational + Vector Store** | **PostgreSQL 16+** (`JSONB`, `pgvector 0.7+`, Native Partitioning) | System of record for `trade_case`, canonical Core Banking payloads, dual citations, 4-eyes HITL diffs, Counterparty Semantic Memory, Mistake Ledger, Eval metrics, and 7-year hash-chained audit logs. | AES-256 (TDE / encrypted volume), TLS 1.3; 7-year retention on audit/trade records. |
| **Ephemeral Vault & Cache** | **Redis 7.4+ Sentinel** | Reversible PII Token Vault (`24h` TTL), ingestion idempotency locks, API rate limiting, and read-through cache for `issuer_template_profile` & T24 SSI master data. | TLS 1.3 + encrypted vault values; strict TTL-based eviction (no PII persisted to disk). |
| **Object Storage** | **MinIO / S3-Compatible** (Content-Addressed) | Raw email threads (`.eml`), deduplicated source PDFs (`SHA-256`), pixel-redacted page images, scrubbed Golden Datasets, and cold-tiered audit archives. | SSE-KMS (AES-256); S3 Object Lock (WORM) for 7-year regulatory compliance. |

### 1.1 Data Classification & Trust Boundary Flow

```mermaid
flowchart LR
    subgraph ZoneA["Restricted VPC Zone (Raw PII Permitted)"]
        MB["Email & PDF Ingestion"]
        OBJ_RAW[("MinIO: source-pdfs & raw-emails (AES-256)")]
        RED_VAULT[("Redis: Ephemeral PII Vault (24h TTL)")]
        CORE_PG[("PostgreSQL: trade_case & audit_event")]
        T24["Temenos T24 Core Banking"]
    end

    subgraph ZoneB["Sanitized AI & Memory Zone (Zero Raw PII)"]
        OBJ_RED[("MinIO: redacted-pages & golden-dataset")]
        VLM["Air-Gapped VLM / SLM"]
        MEM_PG[("PostgreSQL: counterparty_memory_hint (pgvector) & mistake_ledger")]
    end

    MB -->|"SHA-256 Dedup"| OBJ_RAW
    MB -->|"Tokenize PII"| RED_VAULT
    MB -->|"Pixel-Redact + Scrub"| OBJ_RED
    OBJ_RED -->|"Masked Text + Redacted Images"| VLM
    VLM -->|"Canonical JSON + BBoxes"| CORE_PG
    RED_VAULT -->|"Re-hydrate in VPC Only"| CORE_PG
    CORE_PG -->|"Validated Staging Payload"| T24
    CORE_PG -->|"4-Eyes Gate + PII Scrub"| MEM_PG
    MEM_PG -->|"Anonymized Hints"| VLM
```

---

## 2. Logical Data Model & Entity Relationships

```mermaid
erDiagram
    TRADE_CASE ||--o{ EMAIL_THREAD_MESSAGE : "consolidates"
    TRADE_CASE ||--o{ DOCUMENT_ARTIFACT : "attaches"
    TRADE_CASE ||--o{ EXTRACTED_TRADE_PAYLOAD : "extracts"
    EXTRACTED_TRADE_PAYLOAD ||--o{ FIELD_CITATION : "cites"
    TRADE_CASE ||--o{ VALIDATION_CHECK_RESULT : "validates"
    TRADE_CASE ||--o{ HITL_CORRECTION_DIFF : "captures overrides"
    TRADE_CASE ||--o{ AUDIT_EVENT : "records lineage"
    ISSUER_TEMPLATE_PROFILE ||--o{ TRADE_CASE : "governs"
    ISSUER_TEMPLATE_PROFILE ||--o{ COUNTERPARTY_MEMORY_HINT : "indexes hints"
    ISSUER_TEMPLATE_PROFILE ||--o{ MISTAKE_LEDGER_ENTRY : "tracks errors"
    ISSUER_TEMPLATE_PROFILE ||--o{ EVAL_RUN_METRIC : "stratifies evals"
```

---

## 3. Physical Schema Design (PostgreSQL 16+)

### 3.1 Core Trade & Ingestion Tables

#### `trade_case`
Master aggregate enforcing idempotency, lifecycle state, and **strict 4-eyes separation** at the database constraint level.
```sql
CREATE TABLE trade_case (
    id                      UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    idempotency_key         VARCHAR(64) NOT NULL UNIQUE, -- SHA-256(thread_root_msg_id || latest_doc_sha256)
    thread_id               VARCHAR(255) NOT NULL,
    client_portfolio_id     VARCHAR(64),
    rm_order_ticket_ref     VARCHAR(64),
    instrument_type         VARCHAR(32) NOT NULL CHECK (instrument_type IN (
                                'STRUCTURED_NOTE', 'OTC_DERIVATIVE', 'PRIVATE_PLACEMENT', 'EAM_EXECUTION'
                            )),
    sub_product_type        VARCHAR(64),
    issuer_template_id      VARCHAR(128),
    status                  VARCHAR(32) NOT NULL CHECK (status IN (
                                'INGESTED', 'PII_MASKED', 'EXTRACTED', 'VALIDATED',
                                'AUTO_STAGED', 'EXCEPTION_QUEUE', 'MAKER_STAGED',
                                'CHECKER_RELEASED', 'CHECKER_REJECTED', 'FAILED_ABORTED'
                            )),
    routing_decision        VARCHAR(32) CHECK (routing_decision IN ('AUTO_STAGE', 'EXCEPTION_QUEUE')),
    retry_count             SMALLINT NOT NULL DEFAULT 0 CHECK (retry_count <= 3),
    maker_id                VARCHAR(64),
    checker_id              VARCHAR(64),
    t24_booking_ref         VARCHAR(64),
    created_at              TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT chk_four_eyes_separation CHECK (
        checker_id IS NULL OR (maker_id IS NULL AND checker_id <> 'SYSTEM') OR checker_id <> maker_id
    )
);
```

#### `email_thread_message` & `document_artifact`
Supports `FR-1.2` (thread grouping) and `FR-1.3` (SHA-256 deduplication while preserving latest amended version).
```sql
CREATE TABLE email_thread_message (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    trade_case_id       UUID NOT NULL REFERENCES trade_case(id) ON DELETE RESTRICT,
    internet_message_id VARCHAR(512) NOT NULL UNIQUE,
    in_reply_to         VARCHAR(512),
    references_chain    TEXT[],
    sender_address      VARCHAR(320) NOT NULL,
    subject_normalized  TEXT NOT NULL,
    raw_eml_s3_uri      TEXT NOT NULL,
    received_at         TIMESTAMPTZ NOT NULL
);

CREATE TABLE document_artifact (
    id                   UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    trade_case_id        UUID NOT NULL REFERENCES trade_case(id) ON DELETE RESTRICT,
    sha256_hash          CHAR(64) NOT NULL,
    filename             VARCHAR(512) NOT NULL,
    mime_type            VARCHAR(128) NOT NULL,
    page_count           INT NOT NULL CHECK (page_count > 0),
    original_s3_uri      TEXT NOT NULL,
    redacted_s3_uri      TEXT,
    is_latest_amendment  BOOLEAN NOT NULL DEFAULT true,
    created_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (trade_case_id, sha256_hash)
);
```

### 3.2 Extraction, Citations & Validation Tables

#### `extracted_trade_payload`
Stores immutable versioned extraction attempts conforming to the fixed Core Banking JSON contract (`FR-4.0`).
```sql
CREATE TABLE extracted_trade_payload (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    trade_case_id   UUID NOT NULL REFERENCES trade_case(id) ON DELETE RESTRICT,
    attempt_no      SMALLINT NOT NULL CHECK (attempt_no BETWEEN 1 AND 3),
    canonical_json  JSONB NOT NULL,
    model_id        VARCHAR(128) NOT NULL,
    model_version   VARCHAR(64) NOT NULL,
    token_usage     JSONB NOT NULL, -- {input_tokens, output_tokens, cached_tokens, retry_tokens, latency_ms}
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (trade_case_id, attempt_no)
);
```

#### `field_citation`
Enforces `FR-4.5`–`FR-4.9` (mandatory dual citations, normalized `[x1, y1, x2, y2]` bounding boxes, multi-span footnote references, and online citation verification status).
```sql
CREATE TABLE field_citation (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    payload_id          UUID NOT NULL REFERENCES extracted_trade_payload(id) ON DELETE RESTRICT,
    field_name          VARCHAR(128) NOT NULL,
    document_hash       CHAR(64) NOT NULL,
    page_number         INT NOT NULL CHECK (page_number >= 1),
    bbox                REAL[4] NOT NULL CHECK (array_length(bbox, 1) = 4), -- [x1, y1, x2, y2] normalized 0..1
    verbatim_text_span  TEXT NOT NULL,
    footnote_spans      JSONB, -- Optional array of secondary {page, bbox, verbatim_text_span}
    rule_id             VARCHAR(64), -- Policy/guard/memory rule ID if applicable
    confidence_score    NUMERIC(4,3) NOT NULL CHECK (confidence_score BETWEEN 0.000 AND 1.000),
    citation_status     VARCHAR(24) NOT NULL CHECK (citation_status IN ('VERIFIED', 'BAD_CITATION', 'MISSING'))
);
```

#### `validation_check_result`
Records every deterministic guard (`GUARD-MATH-001`, `ISIN-LUHN`) and Temenos T24 check (`T24-BLOTTER`, `T24-CASH`, `T24-SUITABILITY`, `T24-SSI`).
```sql
CREATE TABLE validation_check_result (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    trade_case_id       UUID NOT NULL REFERENCES trade_case(id) ON DELETE RESTRICT,
    payload_id          UUID REFERENCES extracted_trade_payload(id),
    check_category      VARCHAR(32) NOT NULL CHECK (check_category IN (
                            'DETERMINISTIC_GUARD', 'BLOTTER_RECON', 'CASH_COLLATERAL', 'SUITABILITY', 'SSI_MASTER'
                        )),
    rule_id             VARCHAR(64) NOT NULL,
    passed              BOOLEAN NOT NULL,
    hard_stop           BOOLEAN NOT NULL DEFAULT false,
    discrepancy_detail  JSONB,
    executed_at         TIMESTAMPTZ NOT NULL DEFAULT now()
);
```

### 3.3 HITL, 4-Eyes Memory & Continuous Learning Tables

#### `hitl_correction_diff` & `mistake_ledger_entry`
Captures Maker overrides (`FR-6.3`), Checker rejections (`FR-7.4`), and anonymized episodic mistakes (`FR-7.2`).
```sql
CREATE TABLE hitl_correction_diff (
    id                      UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    trade_case_id           UUID NOT NULL REFERENCES trade_case(id) ON DELETE RESTRICT,
    field_name              VARCHAR(128) NOT NULL,
    original_value          TEXT,
    corrected_value         TEXT,
    user_corrected_bbox     REAL[4],
    reason_code             VARCHAR(64) NOT NULL, -- OCR_ERROR, LAYOUT_MISINTERPRETATION, BROKER_AMENDMENT, BLOTTER_STALE
    actor_id                VARCHAR(64) NOT NULL,
    actor_role              VARCHAR(24) NOT NULL CHECK (actor_role IN ('MAKER', 'CHECKER')),
    dwell_time_ms           INT NOT NULL CHECK (dwell_time_ms >= 0),
    verified_by_checker_id  VARCHAR(64),
    created_at              TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE mistake_ledger_entry (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    mistake_type        VARCHAR(32) NOT NULL CHECK (mistake_type IN (
                            'AGENT_EXTRACTION_ERROR', 'MAKER_EVALUATION_ERROR', 'POST_BOOKING_BREAK'
                        )),
    issuer_template_id  VARCHAR(128) NOT NULL,
    field_name          VARCHAR(128) NOT NULL,
    root_cause_code     VARCHAR(64) NOT NULL,
    anonymized_diff     JSONB NOT NULL, -- PII-scrubbed pattern only (NFR-8.1d)
    source_citation     JSONB NOT NULL, -- {document_hash, page, bbox}
    resolution_rule     TEXT,
    cluster_id          UUID,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);
```

#### `counterparty_memory_hint` & `issuer_template_profile`
Stores 4-eyes verified semantic hints (`FR-7.1`, `FR-7.3`) and UI-configured template/quarantine state (`FR-4.1`, `FR-4.2`, `FR-7.9`).
```sql
CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE counterparty_memory_hint (
    id                      UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    issuer_template_id      VARCHAR(128) NOT NULL,
    field_name              VARCHAR(128) NOT NULL,
    hint_text               TEXT NOT NULL, -- Strictly anonymized structural/layout hint
    embedding               vector(1024) NOT NULL,
    status                  VARCHAR(24) NOT NULL CHECK (status IN ('ACTIVE', 'PAUSED', 'RETIRED')),
    memory_lift_delta       NUMERIC(5,4),
    approved_by_checker_id  VARCHAR(64) NOT NULL,
    created_at              TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE issuer_template_profile (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    issuer_template_id  VARCHAR(128) NOT NULL,
    version             INT NOT NULL,
    instrument_type     VARCHAR(32) NOT NULL,
    sub_product_type    VARCHAR(64),
    mapping_rules       JSONB NOT NULL,     -- Broker field -> Fixed Core Banking field + transforms
    tolerance_profile   JSONB NOT NULL,     -- Per-field confidence thresholds & numeric tolerances
    status              VARCHAR(24) NOT NULL CHECK (status IN ('DRAFT', 'PUBLISHED', 'ROLLED_BACK')),
    quarantine_status   VARCHAR(24) NOT NULL DEFAULT 'ACTIVE' CHECK (quarantine_status IN ('ACTIVE', 'QUARANTINED', 'BURN_IN')),
    burn_in_remaining   SMALLINT NOT NULL DEFAULT 0,
    approved_by         VARCHAR(64),
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (issuer_template_id, version)
);
```

### 3.4 Immutable 7-Year Audit Log & Eval Telemetry

#### `audit_event` (Monthly Partitioned, Hash-Chained WORM)
```sql
CREATE TABLE audit_event (
    id              BIGINT GENERATED ALWAYS AS IDENTITY,
    trade_case_id   UUID NOT NULL,
    event_type      VARCHAR(64) NOT NULL,
    actor_id        VARCHAR(64) NOT NULL,
    event_payload   JSONB NOT NULL,
    payload_hash    CHAR(64) NOT NULL,
    prev_event_hash CHAR(64) NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (id, created_at)
) PARTITION BY RANGE (created_at);

-- Enforce immutability at DB role level:
-- REVOKE UPDATE, DELETE, TRUNCATE ON audit_event FROM app_service_role;
```

#### `eval_run_metric`
```sql
CREATE TABLE eval_run_metric (
    id                      UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    run_mode                VARCHAR(16) NOT NULL CHECK (run_mode IN ('OFFLINE_CI', 'SHADOW', 'ONLINE_DAILY')),
    issuer_template_id      VARCHAR(128) NOT NULL DEFAULT 'GLOBAL',
    model_id                VARCHAR(128) NOT NULL,
    model_version           VARCHAR(64) NOT NULL,
    critical_field_em       NUMERIC(5,4) NOT NULL,
    spatial_iou_pass_rate   NUMERIC(5,4) NOT NULL,
    tasks_missing_citation  INT NOT NULL DEFAULT 0,
    tasks_ignoring_citation INT NOT NULL DEFAULT 0,
    ece_score               NUMERIC(5,4),
    residual_pii_rate       NUMERIC(5,4) NOT NULL DEFAULT 0.0000,
    wilson_ci_low           NUMERIC(5,4),
    wilson_ci_high          NUMERIC(5,4),
    mcnemar_p_value         NUMERIC(6,5),
    created_at              TIMESTAMPTZ NOT NULL DEFAULT now()
);
```

---

## 4. Canonical Core Banking JSONB Contract (`FR-4.0`)

`extracted_trade_payload.canonical_json` is strictly validated against a fixed Pydantic v2 / JSON Schema contract before deterministic guards execute:

```json
{
  "trade_reference_id": "BRK-2026-99182",
  "instrument_type": "STRUCTURED_NOTE",
  "sub_product_type": "AUTOCALL_NOTE",
  "isin": "XS2910482719",
  "client_portfolio_id": "PF-884120",
  "buy_sell_direction": "BUY",
  "trade_date": "2026-12-08",
  "settlement_date": "2026-12-15",
  "notional": { "amount": "5000000.00", "currency": "USD" },
  "price_or_level": "99.5000",
  "settlement_amount": { "amount": "4975000.00", "currency": "USD" },
  "counterparty_ssi": {
    "bic": "UBSWCHZH80A",
    "depository": "EUROCLEAR",
    "account_or_iban": "EC-9910244"
  },
  "commission_retrocession": { "type": "RETROCESSION", "bps": "25.0", "payer": "ISSUER" },
  "issuer_template_id": "UBS_AUTOCALL_V3",
  "product_terms": {
    "issuer_name": "UBS AG",
    "underlying_basket": ["SPX", "SX5E"],
    "initial_fixing_date": "2026-12-08",
    "maturity_date": "2028-12-15",
    "strike_level": "100.00",
    "knock_in_barrier": "65.00",
    "knock_out_autocall_level": "100.00",
    "observation_frequency": "DISCRETE",
    "coupon_rate_or_formula": "8.50% p.a.",
    "memory_coupon_flag": true,
    "capital_protection_pct": "0.00",
    "settlement_type": "CASH"
  }
}
```

---

## 5. Indexing, Partitioning & Archival Strategy

| Table | Index / Partition | Type | Purpose |
| :--- | :--- | :--- | :--- |
| `trade_case` | `(status, created_at)` WHERE `status IN ('EXCEPTION_QUEUE', 'AUTO_STAGED', 'MAKER_STAGED')` | Partial B-Tree | Sub-10ms Maker/Checker queue queries |
| `extracted_trade_payload` | `canonical_json` | GIN (`jsonb_path_ops`) | Fast lookup by ISIN, underlying, or product attributes |
| `counterparty_memory_hint` | `embedding` (`vector_cosine_ops`) | HNSW (`m=16, ef_construction=64`) | Top-K layout/counterparty hint retrieval |
| `mistake_ledger_entry` | `(issuer_template_id, field_name, created_at DESC)` | B-Tree | Weekly failure clustering & Maker inline warnings |
| `audit_event` | `RANGE (created_at)` (1-month partitions) | Native Partitioning | Partitioned 7-year retention; partitions `> 12 months` exported to MinIO Parquet (WORM) and detached |

---

## 6. Redis 7+ Keyspace & Ephemeral PII Vault

| Key Pattern | Data Structure | TTL | Purpose |
| :--- | :--- | :--- | :--- |
| `pii:vault:{trade_case_id}` | `HASH` (`<CLIENT_NAME_1>` -> encrypted PII) | `24 hours` | Reversible tokenization; purged automatically after staging |
| `idemp:ingest:{sha256_key}` | `STRING` (`trade_case_id`) | `7 days` | Prevents duplicate workflows on mailbox webhook retries |
| `tpl:active:{issuer_template_id}` | `STRING` (JSON) | `15 min` | Read-through cache for published mapping & tolerance profiles |
| `t24:ssi:{counterparty_bic}` | `STRING` (JSON) | `1 hour` | Cache for T24 SSI master lookups (invalidated on master update) |
| `quarantine:window:{issuer_template_id}` | `LIST` (last 20 pass/fail flags) | `30 days` | Fast rolling error-rate check for `FR-7.9` Auto-Quarantine |

---

## 7. MinIO / S3 Object Storage Layout

* **`s3://raw-emails/{yyyy}/{mm}/{thread_id}/{message_id}.eml`**: Original email MIME (AES-256 SSE-KMS, 7-year Object Lock).
* **`s3://source-pdfs/{sha256[0:2]}/{sha256}.pdf`**: Content-addressed deduplicated PDFs (`FR-1.3`).
* **`s3://redacted-pages/{trade_case_id}/{sha256}/page_{nnn}.png`**: Pixel-redacted PNGs verified by the Fail-Closed Gate (`NFR-8.1a`).
* **`s3://golden-dataset/{version}/{instrument_type}/{case_id}/`**: PII-scrubbed, compliance-signed evaluation fixtures (`FR-5.1`).
* **`s3://audit-archive/{yyyy}/{mm}/audit_event.parquet`**: Cold-tiered monthly `audit_event` partitions under S3 Object Lock (`COMPLIANCE` mode, 7-year retention).

---

## 8. Data Governance & Zero-Downtime Migrations

* **PII Scrubbing Gate:** Automated NER + regex scanner blocks any write to `counterparty_memory_hint`, `mistake_ledger_entry`, or `s3://golden-dataset/` if residual PII is detected (`0.0%` tolerance).
* **Schema Evolution:** Managed by **Flyway** (`services/core-api/src/main/resources/db/migration/`) using the **expand-and-contract** pattern (additive nullable columns/indexes first, dual-write/backfill, then drop deprecated columns in a subsequent release) to guarantee zero-downtime rolling upgrades.
