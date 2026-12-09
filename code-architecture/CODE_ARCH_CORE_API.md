# Code Architecture: Backend — Core Trade API (`core-api`)

> **Stack:** Java 21 LTS (Virtual Threads), Spring Boot 3.3+, Flowable 7.x (BPMN 2.0), Spring Data JPA, Flyway 10.x, Resilience4j 2.2.x, `Cucumber-JVM`  
> **Implementation Plan:** [IMPLEMENTATION_PLAN_BACKEND_CORE.md](../plans/IMPLEMENTATION_PLAN_BACKEND_CORE.md) | **System Arch:** [ARCHITECTURE.md](../ARCHITECTURE.md)

---

## 1. Architectural Pattern: Modular Monolith with Ports & Adapters

`trade-core-api` is structured as a **Spring Boot Modular Monolith** inside Zone A (Restricted VPC), embedding **Flowable BPMN 2.0** to manage all automated service tasks, External Worker tasks, and human Maker/Checker `UserTask` queues. Each business capability is an isolated package with explicit service interfaces—no cross-module direct repository access.

```mermaid
flowchart TB
    API["REST Controllers<br/>(/api/v1/* & /internal/v1/*)"] --> SEC["Spring Security (RS256 + @PreAuthorize)"]
    SEC --> HITL["hitl (Maker/Checker 4-Eyes)"]
    SEC --> TPL["template (Profiles & Tolerances)"]
    API --> ING["ingestion (Idempotency)"]
    ING --> VAL["validation (Deterministic Guards & Citations)"]
    VAL --> T24["temenos (Resilience4j + Virtual Threads)"]
    T24 --> RTE["routing (Auto-Stage / Exception / Quarantine)"]
    HITL & RTE & ING --> AUD["audit (Hash-Chained WORM + Memory Gate)"]
    AUD & HITL & TPL & VAL --> PG[("PostgreSQL 16 + Redis 7")]
```

---

## 2. Module Responsibilities & Design Patterns

| Package | Pattern Used | How It Is Used |
| :--- | :--- | :--- |
| **`ingestion/`** | **Idempotent Command** | Enforces `idempotency_key` (`SHA-256`) + Redis lock (`idemp:ingest:{sha256_key}`) before creating `trade_case` (`NFR-8.4`). |
| **`validation/`** | **Chain of Responsibility / Rule Registry** | Executes stateless, deterministic `GuardRule` implementations (`GUARD-MATH-001`, `GUARD-ISIN-001`, `GUARD-DATE-001`, `GUARD-TRANCHE-001`, product-specific rules) and `CitationConsistencyChecker` (`BAD_CITATION`). Every check emits a `validation_check_result` with its exact `rule_id`. |
| **`temenos/`** | **Anti-Corruption Layer + Circuit Breaker** | Wraps Temenos T24 REST/OMS calls in Resilience4j (`@CircuitBreaker`, `@Retry`) and runs Blotter, Cash/Collateral, Suitability, and SSI checks concurrently on **Java 21 Virtual Threads** (`4.0s` P95 budget). |
| **`routing/`** | **Policy / Strategy Pattern** | Evaluates per-field confidence thresholds (`issuer_template_profile`), hard-stop overrides (`FR-4.4`), T24 match status, and Redis rolling quarantine window (`quarantine:window:{id}`) to decide `AUTO_STAGE` vs `EXCEPTION_QUEUE`. |
| **`hitl/`** | **Flowable UserTask + 4-Eyes Guard** | Backs Flowable `OPS_MAKER` (`EXCEPTION_QUEUE` only) and `OPS_CHECKER` (`AUTO_STAGED` Agent-as-Maker + `MAKER_STAGED`) `UserTask` queues, enforces valid `trade_case.status` transitions, captures `hitl_correction_diff` + `dwell_time_ms` (rubber-stamping alert), and enforces `checker_id != maker_id` in service logic + PostgreSQL `chk_four_eyes_separation`. |
| **`template/`** | **Versioned Registry + Read-Through Cache** | Manages `DRAFT -> PUBLISHED -> ROLLED_BACK` `issuer_template_profile` versions with Redis `tpl:active:{id}` caching (`15m` TTL). |
| **`audit/`** | **Append-Only Hash Chain + Domain Event** | Computes `payload_hash` + `prev_event_hash` into monthly partitioned `audit_event` (`REVOKE UPDATE, DELETE, TRUNCATE`) and publishes Checker-released diffs to the 4-eyes Memory Gate. |

---

## 3. Key Guardrails: Neuro-Symbolic Boundary & Zero Autonomous Agency

`trade-core-api` **never** trusts LLM/VLM outputs blindly and **never** grants the LLM direct tool, SQL, T24, or SMTP access:
1. `ai-workers` sends passive canonical JSON + citations to `/internal/v1/cases/{id}/extracted`.
2. `validation/` re-runs arithmetic, ISIN Luhn, date, and `verbatim_text_span` checks in deterministic Java code.
3. Any guard failure sets `hard_stop = true` in `validation_check_result`, forcing `EXCEPTION_QUEUE` regardless of model confidence (`FR-5.6`).
4. All T24 booking releases, DB writes, and human-approved query emails execute in deterministic Java code behind `@PreAuthorize`, Resilience4j, and `max = 3` circuit breakers (`ARCHITECTURE.md` §7.3, §12.1).

---

## 4. How Testing Binds to the Architecture
* **Unit Tests (JUnit 5):** Test `validation/` rules, `routing/` thresholds, and `hitl/` state transitions in isolation without Spring context.
* **Integration Tests (Testcontainers):** Boot PostgreSQL 16 + Redis 7 + WireMock T24 to verify Flyway migrations, `chk_four_eyes_separation`, and WORM `audit_event` permissions.
* **BDD (`Cucumber-JVM`):** `src/test/java/com/bank/trade/bdd/` binds `@validation`, `@routing`, `@audit`, `@4eyes`, `@security`, and `@resilience` scenarios from `features/` (including `08_ai_security_and_owasp_safeguards.feature` and `09_production_rca_and_operational_resilience.feature`).
