-- V005__add_missing_indexes.sql
-- Performance indexes for high-frequency audit, validation, HITL, and eval telemetry queries

CREATE INDEX IF NOT EXISTS idx_audit_event_case_id_desc
    ON audit_event (trade_case_id, id DESC);

CREATE INDEX IF NOT EXISTS idx_field_citation_payload_id
    ON field_citation (payload_id);

CREATE INDEX IF NOT EXISTS idx_validation_check_trade_case_id
    ON validation_check_result (trade_case_id);

CREATE INDEX IF NOT EXISTS idx_validation_check_payload_id
    ON validation_check_result (payload_id);

CREATE INDEX IF NOT EXISTS idx_hitl_correction_diff_trade_case_id
    ON hitl_correction_diff (trade_case_id);

CREATE INDEX IF NOT EXISTS idx_eval_run_metric_created_at_desc
    ON eval_run_metric (created_at DESC);
