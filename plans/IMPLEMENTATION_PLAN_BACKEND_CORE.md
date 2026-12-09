# Implementation Plan: Backend — Core Trade API (`core-api`)

> **Module:** `services/core-api`  
> **Stack:** Java 21 LTS, Spring Boot 3.3+, Flowable 7.x (BPMN 2.0), Spring Data JPA, Flyway 10.x, Spring Security OAuth2 (`RS256`), Resilience4j 2.2.x  
> **BDD Runner:** `Cucumber-JVM` (`@validation`, `@routing`, `@audit`, `@4eyes`, `@security`, `@resilience`)  
> **Aligned Specs:** [REQUIREMENTS.md](../REQUIREMENTS.md) | [ARCHITECTURE.md](../ARCHITECTURE.md) | [DATA_ARCHITECTURE.md](../DATA_ARCHITECTURE.md) | [SPRINT_PLAN.md](../SPRINT_PLAN.md)

---

## 1. Scope & Responsibilities
`trade-core-api` is the **Modular Monolith system of record** inside Zone A (Restricted VPC). It embeds **Flowable BPMN 2.0** to manage all automated service tasks, External Worker tasks (`ai-workers`), retry circuit breakers (`max = 3`), human Maker/Checker `UserTask` queues, and weekly clustering timer jobs—alongside Flyway PostgreSQL schemas, online deterministic guards, citation verification, Temenos T24 reconciliation, 4-eyes RBAC, and 7-year hash-chained audit logging.

---

## 2. Target Module Structure

```text
services/core-api/
├── pom.xml
├── src/main/resources/
│   ├── application.yml
│   ├── processes/                      # Flowable BPMN 2.0 (trade-validation-process.bpmn20.xml, weekly-clustering.bpmn20.xml)
│   └── db/migration/                   # Flyway SQL migrations (expand-and-contract)
│       ├── V001__init_core_tables.sql  # trade_case, email_thread_message, document_artifact
│       ├── V002__init_extraction_validation.sql # extracted_trade_payload, field_citation, validation_check_result
│       ├── V003__init_hitl_memory_templates.sql # hitl_correction_diff, mistake_ledger_entry, counterparty_memory_hint, issuer_template_profile
│       └── V004__init_audit_eval.sql   # audit_event (monthly partitioned + WORM role), eval_run_metric
├── src/main/java/com/bank/trade/
│   ├── config/                         # SecurityConfig (Keycloak RS256), Redis, VirtualThreads
│   ├── ingestion/                      # Idempotency registry (sha256), trade_case creation
│   ├── validation/                     # Online Deterministic Guards & Citation Verification Gate
│   ├── temenos/                        # T24/OMS adapter (Resilience4j circuit breaker + Virtual Threads)
│   ├── routing/                        # Risk-based router, Auto-Quarantine, 20-trade Burn-In
│   ├── hitl/                           # Exception/Release Queue API, 4-eyes gate, dwell-time & rubber-stamp alert
│   ├── template/                       # UI-configurable mapping & tolerance registry
│   └── audit/                          # Hash-chained WORM audit_event writer + 4-eyes memory gate publisher
└── src/test/java/com/bank/trade/
    ├── validation/                     # Unit tests for all math/date/ISIN/product invariants
    └── bdd/                            # Cucumber-JVM runner & step definitions
```

---

## 3. Core Domain Contracts & Invariants

### 3.1 Trade Lifecycle State Machine (`trade_case.status`)
Valid transitions enforced in domain service + DB constraints:
`INGESTED` -> `PII_MASKED` -> `EXTRACTED` -> `VALIDATED` -> (`AUTO_STAGED` | `EXCEPTION_QUEUE`) -> `MAKER_STAGED` -> (`CHECKER_RELEASED` | `CHECKER_REJECTED`), plus `FAILED_ABORTED` on circuit-breaker exhaustion (`retry_count <= 3`).

### 3.2 Online Deterministic Guards (`validation/` — `FR-5.5`, `FR-5.6`)
1. **Common Invariants:**
   * `GUARD-MATH-001`: `Notional * Price (+/- accrued/fees) == Settlement Amount` within configured tolerance.
   * `GUARD-DATE-001`: `trade_date <= settlement_date` and `settlement_date` is a valid business day.
   * `GUARD-ISIN-001`: 12-char ISO 6166 format + Luhn checksum (mandatory for Structured Notes / Listed).
   * `GUARD-TRANCHE-001`: Sum of tranche/allocation notionals equals total order notional.
2. **Product-Specific Invariants (`FR-4.0` Section 4.1B):**
   * `STRUCTURED_NOTE`: `initial_fixing_date <= trade_date <= settlement_date < maturity_date`; barrier requires `observation_frequency`.
   * `OTC_DERIVATIVE`: `isda_master_ref` matches counterparty master; `leverage_ratio >= 1.0`; `premium_date` valid business day.
   * `PRIVATE_PLACEMENT`: `called_amount <= commitment_amount`; `accredited_investor_flag == true`.
   * `EAM_EXECUTION`: `net_price` vs `gross_price` delta reconciles with `brokerage_commission` + `retrocession_or_markup_bps`; active POA for `eam_entity_id`.
3. **Online Citation Verification Gate (`FR-4.6`, `FR-4.9`):**
   * Reject empty/out-of-bounds `[x1, y1, x2, y2]`, verify `verbatim_text_span` deterministically normalizes to the emitted field value, and check footnote presence. Failures mark `citation_status = 'BAD_CITATION'` and block Auto-Stage.

### 3.3 4-Eyes Enforcement & Zero Autonomous LLM Agency (`hitl/` — `FR-6.4`, `NFR-8.1e`, `ARCHITECTURE.md` §7.3)
* **Agent-as-Maker vs. Exception Maker:** On `AUTO_STAGED` trades, the Agent acts as Maker (`maker_id = "SYSTEM"`), routing directly to `OPS_CHECKER`. `OPS_MAKER` is invoked **only** when a trade fails Auto-Stage (`EXCEPTION_QUEUE`).
* **Zero Autonomous Tool Use:** The VLM never executes SQL, Temenos T24, or SMTP calls; all external writes and booking releases execute in deterministic Java delegates behind `@PreAuthorize`, Resilience4j, and parameterized queries.
* **Controller/Service:** `@PreAuthorize("hasRole('OPS_CHECKER')")` + explicit check `actorId != tradeCase.makerId` (and `actorId != "SYSTEM"`).
* **Database:** `CHECK (checker_id IS NULL OR (maker_id IS NULL AND checker_id <> 'SYSTEM') OR checker_id <> maker_id)`.

---

## 4. Phased Implementation Tasks

### Phase 1: Foundation, Guards, T24 & 4-Eyes (Sprints 1 & 3)
1. **Flyway Migrations & WORM Audit (`SP1-02`):** Author `V001`–`V004` matching `DATA_ARCHITECTURE.md` (including `pgvector` extension, `audit_event` monthly range partitions, and `REVOKE UPDATE, DELETE, TRUNCATE` on `app_service_role`).
2. **Keycloak JWT & RBAC (`SP1-03`):** Configure Spring Security OAuth2 Resource Server (`RS256`), role mapping (`OPS_MAKER`, `OPS_CHECKER`, `RM_VIEWER`, `OPS_LEAD`, `PLATFORM_ENG`, `COMPLIANCE_AUDITOR`), and internal mTLS `/internal/v1/*` filter.
3. **Ingestion & Entity Linking API (`SP1-04`, `SP1-05`):** Expose `/internal/v1/cases/ingest` enforcing `idempotency_key` (`SHA-256`) and Redis lock (`idemp:ingest:{sha256_key}`).
4. **Deterministic Guards & Citation Gate (`SP3-01`, `SP3-02`):** Implement all common & product-specific guards + `BAD_CITATION` detector; persist `validation_check_result` with exact `rule_id`.
5. **Temenos T24 Adapter (`SP3-03`):** Implement Resilience4j circuit breaker + bounded retries + Java 21 Virtual Threads to parallelize Blotter Reconciliation, Cash/Collateral, Suitability, and SSI Master lookups (backed by WireMock T24 stub in Sprint 1–2, live T24 UAT in Sprint 3).
6. **HITL & 4-Eyes Endpoints (`SP3-05`):** Implement `/api/v1/cases` queue queries, `/maker-stage`, `/checker-release`, and hash-chained `audit_event` emission on every transition.

### Phase 2: Risk Routing, Diff Capture & Templates (Sprint 4)
7. **Risk-Based Routing Engine (`SP4-01`):** Evaluate per-field confidence thresholds from `issuer_template_profile`, hard-stop overrides (`FR-4.4`), T24 exact match, and quarantine status to route `AUTO_STAGE` vs `EXCEPTION_QUEUE`.
8. **Diff Capture & Dwell-Time (`SP4-03`):** Persist `hitl_correction_diff` (`reason_code`, `user_corrected_bbox`, `dwell_time_ms`) and emit rubber-stamping alerts when Amber fields are approved below minimum dwell-time and later rejected.
9. **Template Registry API (`SP4-04`):** Implement `/api/v1/templates/{issuerTemplateId}` with Redis read-through cache (`tpl:active:{id}`), `DRAFT -> PUBLISHED -> ROLLED_BACK` versioning, and 4-eyes admin approval.

### Phase 3: 4-Eyes Memory Gate, Warnings & Auto-Quarantine (Sprint 5)
10. **4-Eyes Memory Gate & Checker Reject (`SP5-01`, `SP5-03`):** On `/checker-release`, publish Checker-verified diffs to the PII-scrubbing pipeline for `counterparty_memory_hint`; on `/checker-reject`, log `MAKER_EVALUATION_ERROR` and expose inline warning metadata for future trades.
11. **Auto-Quarantine, Burn-In & RCA Remediation (`SP5-04`):** Track rolling 20-trade pass/fail window in Redis (`quarantine:window:{id}`); transition `quarantine_status` to `QUARANTINED` on `>= 3` consecutive failures, `> 15%` error rate, or any `False Auto-Stage`, and enforce `burn_in_remaining = 20` on re-enablement (`FR-7.9`, `FR-7.11`). Support stale Redis `t24:ssi:*` cache invalidation and fail-closed fallback to `EXCEPTION_QUEUE` on T24 circuit-breaker open or retrieval degradation (`ARCHITECTURE.md` §12.1).

---

## 5. Testing & Verification Strategy
* **Unit Tests (JUnit 5 + AssertJ):** `>= 80%` coverage on `validation/`, `routing/`, and `hitl/` 4-eyes rules, including boundary tests for `Notional * Price == Settlement Amount`, ISIN Luhn checksums, and all 4 product types.
* **Integration Tests (Testcontainers):** PostgreSQL 16 + `pgvector`, Redis 7, and WireMock T24 to verify Flyway migrations, `chk_four_eyes_separation`, and `audit_event` immutability.
* **BDD Suite (`Cucumber-JVM`):** Bind [03_deterministic_guards_and_t24_validation.feature](../features/03_deterministic_guards_and_t24_validation.feature), [04_risk_based_routing_and_hitl_4eyes.feature](../features/04_risk_based_routing_and_hitl_4eyes.feature), [07_privacy_pii_masking_and_audit.feature](../features/07_privacy_pii_masking_and_audit.feature), [08_ai_security_and_owasp_safeguards.feature](../features/08_ai_security_and_owasp_safeguards.feature), and [09_production_rca_and_operational_resilience.feature](../features/09_production_rca_and_operational_resilience.feature) (`@validation`, `@routing`, `@audit`, `@4eyes`, `@security`, `@resilience`).
