-- V003__init_hitl_memory_templates.sql
-- HITL Diffs, 4-Eyes Memory Hints, Mistake Ledger & Issuer Template Registry

CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE hitl_correction_diff (
    id                      UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    trade_case_id           UUID NOT NULL REFERENCES trade_case(id) ON DELETE RESTRICT,
    field_name              VARCHAR(128) NOT NULL,
    original_value          TEXT,
    corrected_value         TEXT,
    user_corrected_bbox     REAL[4],
    reason_code             VARCHAR(64) NOT NULL,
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
    anonymized_diff     JSONB NOT NULL,
    source_citation     JSONB NOT NULL,
    resolution_rule     TEXT,
    cluster_id          UUID,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_mistake_ledger_template_field
    ON mistake_ledger_entry (issuer_template_id, field_name, created_at DESC);

CREATE TABLE counterparty_memory_hint (
    id                      UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    issuer_template_id      VARCHAR(128) NOT NULL,
    field_name              VARCHAR(128) NOT NULL,
    hint_text               TEXT NOT NULL,
    embedding               vector(1024) NOT NULL,
    status                  VARCHAR(24) NOT NULL CHECK (status IN ('ACTIVE', 'PAUSED', 'RETIRED')),
    memory_lift_delta       NUMERIC(5,4),
    approved_by_checker_id  VARCHAR(64) NOT NULL,
    created_at              TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_memory_hint_embedding_hnsw
    ON counterparty_memory_hint USING hnsw (embedding vector_cosine_ops)
    WITH (m = 16, ef_construction = 64);

CREATE TABLE issuer_template_profile (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    issuer_template_id  VARCHAR(128) NOT NULL,
    version             INT NOT NULL,
    instrument_type     VARCHAR(32) NOT NULL,
    sub_product_type    VARCHAR(64),
    mapping_rules       JSONB NOT NULL,
    tolerance_profile   JSONB NOT NULL,
    status              VARCHAR(24) NOT NULL CHECK (status IN ('DRAFT', 'PUBLISHED', 'ROLLED_BACK')),
    quarantine_status   VARCHAR(24) NOT NULL DEFAULT 'ACTIVE' CHECK (quarantine_status IN ('ACTIVE', 'QUARANTINED', 'BURN_IN')),
    burn_in_remaining   SMALLINT NOT NULL DEFAULT 0,
    approved_by         VARCHAR(64),
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (issuer_template_id, version)
);
