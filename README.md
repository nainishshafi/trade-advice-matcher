# Trade Advice Matcher (Reference Architecture PoC)

> **Proof of Concept (PoC):** A runnable multi-service architecture (`core-api`, `flowable-engine`, `ai-workers`, `ops-workbench`, `eval-engine`) for automated document extraction and validation. An AI worker extracts structured fields from PII-redacted PDFs and emails with source citations, deterministic rules and a Flowable BPMN 2.0 workflow enforce 4-eyes review, and `eval-engine` evaluates document extraction accuracy, citation grounding, routing calibration, and PII safety against a Golden Dataset.

**Documentation:** [Requirements (PRD)](./REQUIREMENTS.md) | [System Architecture](./ARCHITECTURE.md) | [Data Architecture](./DATA_ARCHITECTURE.md) | [Sprint Plan](./SPRINT_PLAN.md) | [Implementation Plans](./plans/README.md) | [Code Architecture](./code-architecture/README.md) | [BDD Suite](./features/README.md)

- **Build Time (~7.7 Hours):** ~3.7 hours for requirements, architecture, BDD specs, and plans; ~3.8 hours for implementation, integration, and end-to-end verification across all five services and the folder watcher.

---

## 1. Architecture Overview

The PoC separates probabilistic document parsing from deterministic business rules, workflow state, and persistence:

- **Ingestion & Deduplication:** Folder/mailbox watcher correlates threads via `Message-ID`/`References`, deduplicates attachments by `SHA-256`, and stages files in object storage.
- **Pre-LLM PII Redaction (Zone A -> Zone B):** Local regex/NER masking, black-box PDF pixel redaction, a 24h Redis token vault, and a fail-closed check run before any payload reaches `vLLM`.
- **Constrained Extraction & Citations:** `vLLM` uses guided JSON decoding against a Pydantic v2 schema, returning page bounding boxes (`[x1, y1, x2, y2]`) and `verbatim_text_span` values; missing or mismatched citations trigger `BAD_CITATION`.
- **Deterministic Rules & BPMN Orchestration:** Java 21 / Spring Boot (`core-api`) runs math, date, and ISIN checks behind Resilience4j circuit breakers, while **Flowable BPMN 2.0** (`flowable-engine`) manages `OPS_MAKER` / `OPS_CHECKER` queues and enforces `checker_id != maker_id`.
- **Agent Evaluation of Documents (`eval-engine`):** `eval-engine` scores the agent's document extractions offline against a PII-scrubbed Golden Dataset across field accuracy (`extraction_metrics.py`: Normalized EM & Tranche F1), spatial citation grounding (`citation_metrics.py`: bounding-box IoU `>= 0.5`, `tasks_missing_citation == 0`, `tasks_ignoring_citation`), email-thread judging (`email_judge.py`), routing calibration (`routing_calibration.py`: False Auto-Stage `< 0.1%`, `ECE <= 0.03`), and privacy (`privacy_audit.py`: `0.0%` residual PII). `evals/cli.py` gates model/prompt promotion using stratified 95% Wilson CIs (`wilson_ci.py`) and McNemar's test ($p < 0.05$, `mcnemar.py`), alongside `memory_ablation.py`, `model_pareto.py`, and `roc_threshold_sweep.py` ([CODE_ARCH_EVALS.md](./code-architecture/CODE_ARCH_EVALS.md)).
- **Memory & Playbook Retrieval:** `ai-workers` retrieves `pgvector` hints (`counterparty_memory_hint`) and template playbooks (`issuer_template_profile`) at inference time, with weekly clustering promoting checker-approved corrections back into the Golden Dataset.
- **Circuit Breakers & Quarantine:** Workflows cap retries at `3`, auto-quarantine templates over a rolling 20-item window, and require a 20-item burn-in before promotion.

---

## 2. Key Design Decisions

1. **Bounded LLM Scope:**
   The VLM only parses unstructured documents into passive JSON (`vLLM` guided decoding + Pydantic v2). Math invariants (`Notional * Price == Settlement Amount`), ISIN checksums, citation checks (`BAD_CITATION`), 4-eyes RBAC, and PII checks run in deterministic Java/Python code ([ARCHITECTURE.md](./ARCHITECTURE.md#L101-L106)).
2. **No Autonomous Tool Calling:**
   The model has no direct access to SQL, Temenos T24, MinIO, or SMTP. External calls execute in `core-api` behind `@PreAuthorize` RBAC, Resilience4j circuit breakers, and 4-eyes approval ([ARCHITECTURE.md](./ARCHITECTURE.md#L288-L298)).
3. **Zone A / Zone B Network Split:**
   Raw PII stays in Zone A (Redis token vault with 24h TTL + PDF redaction) before crossing to Zone B (`vLLM`). A secondary verifier aborts on residual PII or timeout, and the Next.js 15 BFF stores Keycloak OIDC tokens in `HttpOnly` cookies ([ARCHITECTURE.md](./ARCHITECTURE.md#L276-L286)).
4. **BPMN State Machine Instead of Agent Loops:**
   Flowable BPMN 2.0 handles retries (`max = 3`), SLA timers, and human review queues deterministically rather than relying on an LLM loop. Combined with versioned prompt templates and `pgvector` SQL, runs stay reproducible for McNemar ($p < 0.05$) and Wilson CI checks ([ARCHITECTURE.md](./ARCHITECTURE.md#L19-L24)).
5. **4-Eyes Separation & Append-Only Audit:**
   Auto-staged items (`>= 75%` target) route straight to `OPS_CHECKER` (`maker_id IS NULL`, `checker_id != 'SYSTEM'`). Exceptions go to `OPS_MAKER` first, with `checker_id != maker_id` enforced across UI, Spring Security, Flowable, and a PostgreSQL `CHECK` constraint. State transitions append to hash-chained, monthly-partitioned `audit_event` tables (`REVOKE UPDATE, DELETE, TRUNCATE`) ([DATA_ARCHITECTURE.md](./DATA_ARCHITECTURE.md#L259-L275)).
6. **Gated Memory Updates:**
   Unreviewed maker edits never enter `pgvector` or the Golden Dataset. Only checker-approved corrections are PII-scrubbed (`0.0%` residual PII) and promoted via weekly clustering + McNemar's test, with `tasks_ignoring_citation` tracking hint adherence ([CODE_ARCH_CONTINUOUS_LEARNING.md](./code-architecture/CODE_ARCH_CONTINUOUS_LEARNING.md)).
7. **Observability & Latency Budget:**
   W3C OpenTelemetry traces, Prometheus metrics (`tasks_missing_citation`, `retry_token_ratio <= 5%`), and a `<= 45s` P95 latency budget (26s VLM, 4s T24 Virtual Threads) cover quality drift, retrieval, safety, latency, and token cost ([ARCHITECTURE.md](./ARCHITECTURE.md#L431-L449)).
8. **Spec-to-Test Traceability:**
   Sprint items in [SPRINT_PLAN.md](./SPRINT_PLAN.md) and `.feature` files in [features/](./features/README.md) map to `FR-*` / `NFR-*` IDs and run via `playwright-bdd` (Next.js 15), `Cucumber-JVM` (Java 21), and `pytest-bdd` (Python 3.12+).
