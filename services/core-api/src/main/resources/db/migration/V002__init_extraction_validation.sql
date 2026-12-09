-- V002__init_extraction_validation.sql
-- Extraction, Dual Citations & Deterministic Validation Tables

CREATE TABLE extracted_trade_payload (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    trade_case_id   UUID NOT NULL REFERENCES trade_case(id) ON DELETE RESTRICT,
    attempt_no      SMALLINT NOT NULL CHECK (attempt_no BETWEEN 1 AND 3),
    canonical_json  JSONB NOT NULL,
    model_id        VARCHAR(128) NOT NULL,
    model_version   VARCHAR(64) NOT NULL,
    token_usage     JSONB NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (trade_case_id, attempt_no)
);

CREATE INDEX idx_extracted_payload_json_gin
    ON extracted_trade_payload USING GIN (canonical_json jsonb_path_ops);

CREATE TABLE field_citation (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    payload_id          UUID NOT NULL REFERENCES extracted_trade_payload(id) ON DELETE RESTRICT,
    field_name          VARCHAR(128) NOT NULL,
    document_hash       VARCHAR(64) NOT NULL,
    page_number         INT NOT NULL CHECK (page_number >= 1),
    bbox                REAL[4] NOT NULL CHECK (array_length(bbox, 1) = 4),
    verbatim_text_span  TEXT NOT NULL,
    footnote_spans      JSONB,
    rule_id             VARCHAR(64),
    confidence_score    NUMERIC(4,3) NOT NULL CHECK (confidence_score BETWEEN 0.000 AND 1.000),
    citation_status     VARCHAR(24) NOT NULL CHECK (citation_status IN ('VERIFIED', 'BAD_CITATION', 'MISSING'))
);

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
