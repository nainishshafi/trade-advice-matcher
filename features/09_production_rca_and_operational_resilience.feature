@resilience @evals @feedback-loop @phase3
Feature: Production Monitoring, Root-Cause Analysis (RCA) & Remediation
  As a Platform Engineer and Site Reliability Engineer
  I want automated detection, root-cause attribution, and remediation for quality drift, retrieval degradation, safety violations, latency, availability, token consumption, and cost
  So that production SLAs and banking safety guarantees hold continuously

  Rule: Quality drift and retrieval degradation must trigger automated containment and RCA

    @critical @evals
    Scenario: Detect localized template quality drift and trigger Auto-Quarantine and RCA
      Given issuer template "UBS_AUTOCALL_V3" breaches the rolling 20-trade error threshold or incurs a False Auto-Stage event
      When the monitoring and Flowable quarantine check evaluates live metrics
      Then Auto-Stage must be immediately quarantined for "UBS_AUTOCALL_V3"
      And the weekly clustering pipeline must stratify mistake_ledger_entry by issuer_template_id, field_name, and root_cause_code
      And re-enablement must be blocked until the Offline Golden Gate passes and 20 consecutive zero-error Maker trades complete

    @evals @feedback-loop
    Scenario: Remediate retrieval degradation when Counterparty Memory or SSI cache degrades
      Given tasks_ignoring_citation exceeds 0% on Auto-Stage or memory_lift_delta turns negative for a template hint
      When retrieval diagnostics inspect pgvector HNSW recall and Redis SSI cache freshness
      Then the low-lift counterparty_memory_hint must be set to "PAUSED"
      And stale Redis "t24:ssi:*" cache entries must be invalidated and affected trades routed to the Exception Queue

  Rule: Safety violations, latency breaches, and availability failures must fail closed

    @critical @security
    Scenario: Hard-block Auto-Stage and alert on safety violations or rubber-stamping
      Given an extraction emits tasks_missing_citation greater than 0 or a Maker approves Amber fields below minimum dwell-time followed by Checker rejection
      When the safety telemetry and audit checks execute
      Then Auto-Stage must be hard-blocked and confidence thresholds tightened for the affected field
      And an immediate rubber-stamping alert and inline Maker warning must be surfaced

    @resilience
    Scenario: Isolate latency bottlenecks via OpenTelemetry and fail closed on availability outages
      Given end-to-end processing exceeds the 45s P95 SLA or the Temenos T24 Resilience4j circuit breaker opens
      When W3C traceparent spans are inspected across ingestion, Flowable, ai-workers, core-api, and T24
      Then failed T24 or vLLM calls must use bounded retries with dead-letter queuing
      And affected trades must fail closed to the Annotated Exception Queue without losing partial state

  Rule: Token consumption spikes and cost SLA breaches must be bounded and optimized

    @evals @resilience
    Scenario: Contain token retry spikes and optimize model routing for cost SLA compliance
      Given retry_token_ratio exceeds 5.0% or USD cost per staged trade exceeds the Budget SLA
      When token_usage telemetry and model_pareto benchmarks are evaluated
      Then the Flowable per-trade retry circuit breaker must halt retries at max 3 attempts
      And lightweight email classification must route to the local SLM while reserving the VLM for complex scanned documents
