# Bespoke Trade Advice Matcher

> **Private Banking Back Office Trade Validation & Booking-Staging Platform** — combining air-gapped multimodal PDF/email extraction, deterministic Core Banking (Temenos T24) guards, Flowable BPMN 2.0 orchestration, strict 4-eyes control, and memory-driven continuous learning.

**Documentation:** [Requirements (PRD)](./REQUIREMENTS.md) | [System Architecture](./ARCHITECTURE.md) | [Data Architecture](./DATA_ARCHITECTURE.md) | [Sprint Plan](./SPRINT_PLAN.md) | [Implementation Plans](./plans/README.md) | [Code Architecture](./code-architecture/README.md) | [BDD Suite](./features/README.md)

- **Delivery Velocity (~7.7 Hours from Requirements to Full Runnable Code):** Built from initial requirements, architecture, BDD specs, and implementation planning (~3.7 hours) through 7-stage orchestrated implementation, integration, and live end-to-end verification (~3.8 hours) to a fully runnable polyglot stack (`core-api`, `flowable-engine`, `ai-workers`, `ops-workbench`, `eval-engine`, and local folder-watcher ingestion).

---

## 1. Domain Capabilities

In private banking back offices, bespoke instruments (**Structured Notes, OTC Derivatives, Private Placements, and External Asset Manager (EAM) Executions**) arrive as unstructured email threads, scanned PDFs, and heterogeneous broker term sheets.

### Core Capabilities Modeled
- **Idempotent Ingestion & Thread Consolidation:** Mailbox monitoring, `Message-ID`/`References` grouping, `SHA-256` attachment deduplication, and RM blotter/portfolio linking.
- **Zero-Egress Pre-LLM PII Masking:** Local NER/SLM + deterministic regex/directory masking, solid black-box PDF pixel redaction, ephemeral Redis Token Vault (`24h` TTL), and a **fail-closed verifier gate**.
- **Multimodal Extraction with Dual Citations:** Fixed Core Banking (Temenos T24) JSON contract with page/bounding-box citations (`[x1, y1, x2, y2]`), `verbatim_text_span` consistency, footnote-following, and `BAD_CITATION` blocking.
- **Deterministic Guards & Risk-Based Routing:** Code-enforced math/date/ISIN/tranche invariants, T24 pre-settlement checks, confidence-gated Auto-Stage, and an Annotated Exception Queue with **strict 4-eyes separation (`checker_id != maker_id`)**.
- **Memory- & Instruction-Driven AI (Core Feature — Continuous Learning):** At inference time, the AI Extraction Agent dynamically loads **4-eyes-verified Counterparty Memory** (`pgvector` `counterparty_memory_hint`) and **versioned per-template Extraction Instructions / Playbooks** (`issuer_template_profile` mapping rules, footnote patterns, and few-shot hints). Every learning update from `AGENT_EXTRACTION_ERROR`, `MAKER_EVALUATION_ERROR`, and `POST_BOOKING_BREAK` is PII-scrubbed (`0.0%` residual PII), gated by 4-eyes Checker approval, and promoted via Weekly Clustering + McNemar's test ($p < 0.05$), while `tasks_ignoring_citation` ensures the AI actually obeys retrieved hints and instructions.
- **Template Auto-Quarantine & Circuit Breakers:** Per-trade retry circuit breakers (`max = 3`), rolling 20-trade template auto-quarantine, 20-trade supervised burn-in, and CI/CD Golden Dataset gates (Wilson CI + McNemar's test).

---

## 2. Key Design Principles Demonstrated

1. **Neuro-Symbolic Separation (AI + Deterministic Guards):**
   LLMs/VLMs are strictly scoped to unstructured multimodal parsing and draft query generation. Mathematical invariants (`Notional * Price == Settlement Amount`), ISO 6166 ISIN checksums, citation consistency (`BAD_CITATION`), 4-eyes RBAC, and PII egress checks are **100% deterministic Java/Python code** ([ARCHITECTURE.md](./ARCHITECTURE.md#L101-L106)).
2. **Zero Autonomous LLM Tool Use & OWASP LLM Safeguards:**
   The VLM emits **passive JSON only** (`vLLM` guided decoding + Pydantic v2) and has **zero direct access** to SQL, Temenos T24, MinIO, or email/SMTP. All external APIs run in `core-api` behind `@PreAuthorize` RBAC, Resilience4j circuit breakers, and 4-eyes approval—blocking prompt injection, excessive agency, data exfiltration, and insecure tool use ([ARCHITECTURE.md](./ARCHITECTURE.md#L288-L298)).
3. **Air-Gapped Zero-Egress Privacy (Zone A vs. Zone B):**
   Raw client PII stays in **Zone A (Restricted VPC)**, tokenized into an ephemeral Redis Vault (`24h` TTL) and pixel-redacted on PDFs before reaching **Zone B (On-Prem GPU / `vLLM`)**. A secondary **fail-closed verifier** aborts inference on any residual PII or timeout, and Next.js 15 BFF keeps Keycloak OIDC tokens in `HttpOnly` cookies ([ARCHITECTURE.md](./ARCHITECTURE.md#L276-L286)).
4. **Deterministic BPMN Orchestration & Versioned Prompts (Flowable — No LangChain/LangGraph):**
   Unlike LLM-driven agent loops, **Flowable BPMN 2.0** in `core-api` provides deterministic, auditable control flow, native `OPS_MAKER`/`OPS_CHECKER` `UserTask` queues with SLA timers, `max = 3` retry circuit breakers, and weekly clustering timers. Paired with **deterministic, versioned prompt templates** + `vLLM` guided JSON decoding + Pydantic v2 + `pgvector` SQL, this guarantees Core Banking schema compliance (`FR-4.0`), defends against indirect prompt injection, and enables reproducible McNemar ($p < 0.05$) & Wilson CI gating ([ARCHITECTURE.md](./ARCHITECTURE.md#L19-L24)).
5. **Strict 4-Eyes Control (Agent-as-Maker on Auto-Stage; `OPS_MAKER` for Exceptions) & 7-Year Audit:**
   On the **Auto-Stage** happy path (`>= 75%` target), the AI Extraction Agent acts as the Maker—skipping `OPS_MAKER` and routing straight to `OPS_CHECKER` (`maker_id IS NULL`, `checker_id != 'SYSTEM'`). `OPS_MAKER` is invoked **only** for `EXCEPTION_QUEUE` trades so `OPS_CHECKER` never edits and approves their own manual fix (`checker_id != maker_id` enforced across Next.js UI, Spring Security, Flowable `UserTask`s, and PostgreSQL `CHECK` constraint). Every state transition is hash-chained into monthly-partitioned `audit_event` tables (`REVOKE UPDATE, DELETE, TRUNCATE`) ([DATA_ARCHITECTURE.md](./DATA_ARCHITECTURE.md#L259-L275)).
6. **Memory- & Instruction-Driven Continuous Learning (Without Memory Poisoning):**
   The AI Extraction Agent dynamically retrieves **Counterparty Memory (`pgvector`)** and **per-template Extraction Instructions (`issuer_template_profile`)** at runtime, with `tasks_ignoring_citation` verifying adherence. Unverified Maker edits never enter memory or the Golden Dataset; only **4-eyes Checker-released** corrections are PII-scrubbed and promoted via Weekly Clustering + McNemar's test ($p < 0.05$), while `MAKER_EVALUATION_ERROR` events trigger inline UI warnings, rubber-stamping alerts, and automatic template quarantine ([CODE_ARCH_CONTINUOUS_LEARNING.md](./code-architecture/CODE_ARCH_CONTINUOUS_LEARNING.md)).
7. **Production Observability, SLA Budgeting & RCA Playbook:**
   W3C OpenTelemetry traces, Prometheus citation/token metrics (`tasks_missing_citation`, `retry_token_ratio <= 5%`), and a `<= 45s` P95 latency budget (26s VLM, 4s T24 Virtual Threads) power automated root-cause attribution and remediation across quality drift, retrieval degradation, safety violations, latency, availability, token consumption, and cost ([ARCHITECTURE.md](./ARCHITECTURE.md#L431-L449)).
8. **Traceability by Construction & Polyglot BDD Readiness:**
   Every sprint work item in [SPRINT_PLAN.md](./SPRINT_PLAN.md) and every declarative `.feature` file in [features/](./features/README.md) traces directly to `FR-*` / `NFR-*` IDs and binds to tier-native runners: `playwright-bdd` (Next.js 15), `Cucumber-JVM` (Java 21), and `pytest-bdd` (Python 3.12+).
