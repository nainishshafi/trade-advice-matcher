-- V001__init_core_tables.sql
-- Core Trade & Ingestion Tables (Zone A Restricted VPC)

CREATE TABLE trade_case (
    id                      UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    idempotency_key         VARCHAR(64) NOT NULL UNIQUE,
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
    flowable_process_id     VARCHAR(64) UNIQUE,
    created_at              TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT chk_four_eyes_separation CHECK (
        checker_id IS NULL OR (
            UPPER(BTRIM(checker_id)) <> 'SYSTEM'
            AND (maker_id IS NULL OR UPPER(BTRIM(checker_id)) <> UPPER(BTRIM(maker_id)))
        )
    )
);

CREATE INDEX idx_trade_case_active_queue
    ON trade_case (status, created_at)
    WHERE status IN ('EXCEPTION_QUEUE', 'AUTO_STAGED', 'MAKER_STAGED', 'CHECKER_REJECTED');

CREATE INDEX idx_trade_case_template
    ON trade_case (issuer_template_id);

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

CREATE INDEX idx_email_thread_case ON email_thread_message (trade_case_id);

CREATE TABLE document_artifact (
    id                   UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    trade_case_id        UUID NOT NULL REFERENCES trade_case(id) ON DELETE RESTRICT,
    sha256_hash          VARCHAR(64) NOT NULL,
    filename             VARCHAR(512) NOT NULL,
    mime_type            VARCHAR(128) NOT NULL,
    page_count           INT NOT NULL CHECK (page_count > 0),
    original_s3_uri      TEXT NOT NULL,
    redacted_s3_uri      TEXT,
    is_latest_amendment  BOOLEAN NOT NULL DEFAULT true,
    created_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (trade_case_id, sha256_hash)
);
