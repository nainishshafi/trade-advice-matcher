# BDD Feature Suite — Trade Advice Matcher

Declarative Gherkin `.feature` specifications derived from [REQUIREMENTS.md](../REQUIREMENTS.md).

## Feature Inventory & Traceability Matrix

| Feature File | Requirements Covered | Primary Tags |
| :--- | :--- | :--- |
| [01_ingestion_and_consolidation.feature](./01_ingestion_and_consolidation.feature) | `FR-1.1` – `FR-1.4`, `NFR-8.4` | `@ingestion`, `@idempotency`, `@phase1` |
| [02_multimodal_extraction_and_citations.feature](./02_multimodal_extraction_and_citations.feature) | `FR-2.1` – `FR-2.5`, `FR-4.0`, `FR-4.5` – `FR-4.9` | `@extraction`, `@citations`, `@phase1` |
| [03_deterministic_guards_and_t24_validation.feature](./03_deterministic_guards_and_t24_validation.feature) | `FR-3.1`, `FR-3.2`, `FR-4.4`, `FR-5.5`, `FR-5.6` | `@validation`, `@guardrails`, `@phase1` |
| [04_risk_based_routing_and_hitl_4eyes.feature](./04_risk_based_routing_and_hitl_4eyes.feature) | `FR-4.1`, `FR-4.2`, `FR-4.3`, `FR-6.1` – `FR-6.4` | `@routing`, `@hitl`, `@4eyes`, `@phase1`, `@phase2` |
| [05_feedback_loop_memory_and_escalation.feature](./05_feedback_loop_memory_and_escalation.feature) | `FR-7.1` – `FR-7.11` | `@feedback-loop`, `@memory`, `@escalation`, `@phase3` |
| [06_template_management_and_evals.feature](./06_template_management_and_evals.feature) | `FR-4.1`, `FR-4.2`, `FR-5.1` – `FR-5.14` | `@templates`, `@evals`, `@phase2`, `@phase3` |
| [07_privacy_pii_masking_and_audit.feature](./07_privacy_pii_masking_and_audit.feature) | `NFR-8.1a` – `NFR-8.1e`, `NFR-8.2` | `@privacy`, `@security`, `@audit`, `@phase1` |
| [08_ai_security_and_owasp_safeguards.feature](./08_ai_security_and_owasp_safeguards.feature) | `FR-4.0`, `FR-4.2`, `FR-4.6`, `FR-4.9`, `FR-6.4`, `FR-7.3`, `NFR-8.1c`–`NFR-8.1e` | `@security`, `@guardrails`, `@privacy`, `@phase1` |
| [09_production_rca_and_operational_resilience.feature](./09_production_rca_and_operational_resilience.feature) | `FR-5.8`–`FR-5.14`, `FR-7.4`–`FR-7.11`, `NFR-8.3`, `NFR-8.4` | `@resilience`, `@evals`, `@feedback-loop`, `@phase3` |

## Tag Conventions
- **Release Phase:** `@phase1`, `@phase2`, `@phase3`
- **CI Gates:** `@smoke`, `@critical`, `@guardrails`, `@security`
- **Domain:** `@ingestion`, `@extraction`, `@citations`, `@validation`, `@routing`, `@hitl`, `@4eyes`, `@feedback-loop`, `@templates`, `@evals`, `@privacy`, `@audit`, `@resilience`

## Recommended Runner Mapping (per `ARCHITECTURE.md`)
- **UI / E2E Workbench (`Next.js 15`):** `playwright-bdd` (`@hitl`, `@4eyes`, `@templates`, `@smoke`)
- **Core API (`Java 21 / Spring Boot 3.3+`):** `Cucumber-JVM` (`@validation`, `@routing`, `@audit`, `@4eyes`)
- **AI / Privacy / Eval Workers (`Python 3.12+`):** `pytest-bdd` (`@ingestion`, `@extraction`, `@citations`, `@privacy`, `@evals`, `@feedback-loop`)
