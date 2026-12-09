-- V004__init_audit_eval.sql
-- Immutable 7-Year Hash-Chained Audit Log (Monthly Partitioned) & Eval Telemetry

CREATE TABLE audit_event (
    id              BIGINT GENERATED ALWAYS AS IDENTITY,
    trade_case_id   UUID NOT NULL,
    event_type      VARCHAR(64) NOT NULL,
    actor_id        VARCHAR(64) NOT NULL,
    event_payload   JSONB NOT NULL,
    payload_hash    VARCHAR(64) NOT NULL,
    prev_event_hash VARCHAR(64) NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (id, created_at)
) PARTITION BY RANGE (created_at);

-- Initial monthly partitions + default partition
CREATE TABLE audit_event_2026_12 PARTITION OF audit_event
    FOR VALUES FROM ('2026-12-01 00:00:00+00') TO ('2027-01-01 00:00:00+00');

CREATE TABLE audit_event_2027_01 PARTITION OF audit_event
    FOR VALUES FROM ('2027-01-01 00:00:00+00') TO ('2027-02-01 00:00:00+00');

CREATE TABLE audit_event_default PARTITION OF audit_event DEFAULT;

-- Enforce WORM immutability if app_service_role exists
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'app_service_role') THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON audit_event FROM app_service_role;
    END IF;
END
$$;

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
