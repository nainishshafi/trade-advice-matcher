# Sprint Plan & Delivery Roadmap: Bespoke Security Order & Execution Advice Validation

_Generated: 2026-12-09 | Cadence: 2-Week Sprints (6 Sprints / 12 Weeks) | Aligned to: [REQUIREMENTS.md](./REQUIREMENTS.md), [ARCHITECTURE.md](./ARCHITECTURE.md), [DATA_ARCHITECTURE.md](./DATA_ARCHITECTURE.md)_

---

## 1. Release & Sprint Roadmap

```mermaid
flowchart LR
    subgraph Phase1["Phase 1: Core Pipeline & Safety Guards (MVP)"]
        S1["Sprint 1: Foundation, Schema & Ingestion"]
        S2["Sprint 2: Local PII Masking & Multimodal Extraction"]
        S3["Sprint 3: Guards, T24 Recon & 4-Eyes Workbench"]
    end
    subgraph Phase2["Phase 2: Auto-Stage & Pre-Drafted Queries"]
        S4["Sprint 4: Confidence Routing, Auto-Stage & Email Drafts"]
    end
    subgraph Phase3["Phase 3: Closed Feedback Loop & Continuous Learning"]
        S5["Sprint 5: Counterparty Memory, Mistake Ledger & Quarantine"]
        S6["Sprint 6: Weekly Clustering, McNemar Gate & Production Hardening"]
    end

    S1 --> S2 --> S3 --> S4 --> S5 --> S6
```

### Delivery Assumptions
* **Sprint Length:** 2 weeks (10 working days).
* **Squad Composition:** 2 Java/Spring Boot Engineers (`core-api`), 2 Python/AI Engineers (`ai-workers`, `eval-engine`), 1 Frontend Engineer (`ops-workbench`), 1 Platform/DevSecOps Engineer (`infra`), plus Operations Maker/Checker SMEs for UAT.
* **Global Definition of Done (DoD):** Code reviewed, unit/integration tests passing (`>= 80%` coverage on deterministic guards & 4-eyes state transitions), Flyway migrations verified, OpenTelemetry spans emitted, and zero unmasked PII in logs/fixtures.

---

## 2. Phase 1 — Core Pipeline & Safety Guards (Sprints 1–3)

### Sprint 1: Foundation, Data Schema, Auth & Mailbox Ingestion
**Goal:** Stand up the local/staging infrastructure, core PostgreSQL/Redis/MinIO schemas, Keycloak 4-eyes RBAC, and idempotent email/PDF ingestion.

| ID | Work Item | Module | Req Trace |
| :--- | :--- | :--- | :--- |
| `SP1-01` | Provision Docker Compose & K8s base (PostgreSQL 16 + `pgvector`, Redis 7, MinIO AES-256, Flowable, Keycloak, OTel) | `infra/` | `NFR-8.1e`, `NFR-8.4` |
| `SP1-02` | Implement Flyway baseline migrations (`trade_case`, `email_thread_message`, `document_artifact`, `audit_event` monthly partitions + WORM role) | `services/core-api` | `NFR-8.2`, `FR-6.4` |
| `SP1-03` | Configure Keycloak OIDC realm, RBAC roles (`OPS_MAKER`, `OPS_CHECKER`, `OPS_LEAD`, `PLATFORM_ENG`, `COMPLIANCE_AUDITOR`), & Spring Security JWT validation | `services/core-api`, `apps/ops-workbench` | `NFR-8.1e` |
| `SP1-04` | Build Mailbox Ingestion & Thread Consolidation Worker (MS Graph/IMAP, `Message-ID`/`References` grouping, `SHA-256` attachment dedup, idempotency key) | `services/ai-workers` | `FR-1.1`–`FR-1.3`, `NFR-8.4` |
| `SP1-05` | Build Entity Linking service (match thread to Client Portfolio & RM Blotter ticket via CIF/ISIN/notional) | `services/ai-workers`, `services/core-api` | `FR-1.4` |

**Sprint 1 Exit Gate:** Duplicate emails/attachments produce exactly one `trade_case`; `audit_event` blocks `UPDATE`/`DELETE` at DB role level.

---

### Sprint 2: Local Pre-LLM PII Masking & Multimodal Extraction
**Goal:** Deliver zero-egress PII masking + visual pixel-redaction and multimodal extraction into the fixed Core Banking JSON schema with verifiable bounding-box citations.

| ID | Work Item | Module | Req Trace |
| :--- | :--- | :--- | :--- |
| `SP2-01` | Deploy air-gapped Model Gateway (`vLLM` + local NER/SLM) with K8s zero-egress NetworkPolicy | `infra/` | `NFR-8.1c` |
| `SP2-02` | Build Local PII Masking Pipeline (regex/directory + local NER/SLM + PyMuPDF solid black-box pixel redaction + Redis Ephemeral Token Vault 24h TTL) | `services/ai-workers` | `NFR-8.1a`, `NFR-8.1b` |
| `SP2-03` | Implement Fail-Closed Secondary Verifier Gate (aborts LLM inference on residual PII or timeout, routes to human review) | `services/ai-workers` | `NFR-8.1c` |
| `SP2-04` | Build Multimodal Extraction & Normalization Agent (fixed Core Banking Pydantic v2 schema, `[x1,y1,x2,y2]` bboxes, `verbatim_text_span`, footnote-following `FR-4.8`) | `services/ai-workers` | `FR-2.1`–`FR-2.5`, `FR-4.0`, `FR-4.5`–`FR-4.8` |
| `SP2-05` | Wire Flowable `trade-validation-process` BPMN with Per-Trade Retry Circuit Breaker (`max = 3`) & External Workers | `services/core-api`, `services/ai-workers` | `FR-7.8` |

**Sprint 2 Exit Gate:** Synthetic PII test suite achieves `>= 99.9%` masking recall and `0.0%` residual PII leakage; 15-page PDF extraction completes within P95 latency budget (`<= 26s` VLM stage).

---

### Sprint 3: Online Deterministic Guards, T24 Reconciliation & 4-Eyes Workbench (MVP)
**Goal:** Enforce 0% math/schema hallucination leakage, integrate Temenos T24 read/stage APIs, and launch the Maker Exception Queue + 4-Eyes Checker Release UI.

| ID | Work Item | Module | Req Trace |
| :--- | :--- | :--- | :--- |
| `SP3-01` | Implement Online Deterministic Guards (`Notional * Price == Settlement Amount`, ISO 6166 ISIN Luhn, date ordering, tranche sum, conditional product rules) | `services/core-api` | `FR-5.5`, `FR-5.6` |
| `SP3-02` | Implement Online Citation Verification Gate (`verbatim_text_span` consistency, `BAD_CITATION` downgrade + Auto-Stage block) | `services/core-api` | `FR-4.6`, `FR-4.9` |
| `SP3-03` | Build Temenos T24/OMS Adapter with Resilience4j (Blotter reconciliation, Cash/Collateral, Suitability, SSI Master) | `services/core-api` | `FR-3.1`, `FR-3.2`, `NFR-8.4` |
| `SP3-04` | Build Next.js 15 Annotated Exception Queue UI (Green/Amber/Red triage + `PDF.js` side-by-side bounding-box highlighter + Maker stage action) | `apps/ops-workbench` | `FR-6.1`, `FR-6.2` |
| `SP3-05` | Build 4-Eyes Checker Release Queue & DB/API separation (`checker_id != maker_id`) | `apps/ops-workbench`, `services/core-api` | `FR-6.4` |

**Phase 1 MVP Milestone Gate:** End-to-end flow operational in Staging; `100%` of synthetic math/ISIN/suitability/citation failures caught before T24 staging (`0%` leakage).

---

## 3. Phase 2 — Auto-Stage, Pre-Drafted Queries & Template UI (Sprint 4)

### Sprint 4: Risk-Based Auto-Stage, Pre-Drafted Query Emails & Template Configurator
**Goal:** Enable confidence-gated Auto-Stage for clean matches, automate discrepancy email drafting, and ship the UI-configurable Template Management Portal.

| ID | Work Item | Module | Req Trace |
| :--- | :--- | :--- | :--- |
| `SP4-01` | Implement Risk-Based Routing Engine (per-field confidence thresholds, hard-stop overrides, exact blotter match + pre-settlement pass -> Auto-Stage) | `services/core-api` | `FR-4.1`, `FR-4.3`, `FR-4.4` |
| `SP4-02` | Build Pre-Drafted Query Email Generator & Maker Email Editor (cites exact discrepancy & PDF section; requires Maker/Checker approval to send) | `services/ai-workers`, `apps/ops-workbench` | `FR-4.2` |
| `SP4-03` | Implement Structured Correction Capture & Dwell-Time Telemetry (`hitl_correction_diff`, user-drawn bbox, `reason_code`, rubber-stamping alert) | `services/core-api`, `apps/ops-workbench` | `FR-6.3`, `FR-7.4` |
| `SP4-04` | Build Template Management UI (Product Validation & Tolerance Profiles + Broker Source-Mapping Configurator with `draft -> dry-run -> 4-eyes publish/rollback`) | `apps/ops-workbench`, `services/core-api` | `FR-4.1`, `FR-4.2` |
| `SP4-05` | Curate initial PII-scrubbed Golden Dataset (`v1.0`) & run Phase 2 Offline Eval baseline (Critical-Field EM `>= 97.5%`, ECE `<= 0.03`) | `services/eval-engine` | `FR-5.1`, `FR-5.2` |

**Phase 2 Milestone Gate:** Auto-Stage rate `>= 45%` on Golden/UAT set with `False Auto-Stage Rate < 0.1%` and `<= 45s` P95 end-to-end latency.

---

## 4. Phase 3 — Closed Feedback Loop & Continuous Learning (Sprints 5–6)

### Sprint 5: 4-Eyes Memory Gate, Counterparty Memory & Auto-Quarantine
**Goal:** Close the bidirectional human-AI feedback loop safely without memory poisoning, and protect production via automated template quarantine.

| ID | Work Item | Module | Req Trace |
| :--- | :--- | :--- | :--- |
| `SP5-01` | Implement 4-Eyes Memory Gate & PII Scrubbing Pipeline (only Checker-verified diffs eligible for `counterparty_memory_hint` & `mistake_ledger_entry`) | `services/core-api`, `services/ai-workers` | `FR-7.1`–`FR-7.3`, `NFR-8.1d` |
| `SP5-02` | Integrate `pgvector` Counterparty Memory retrieval into Extraction Agent + track `tasks_ignoring_citation` | `services/ai-workers` | `FR-7.1`, `FR-5.8` |
| `SP5-03` | Implement Checker-to-Maker inline contextual warnings & dynamic confidence escalation on recurring `MAKER_EVALUATION_ERROR` | `services/core-api`, `apps/ops-workbench` | `FR-7.4`, `FR-7.5` |
| `SP5-04` | Build Template Auto-Quarantine (`>= 3` consecutive fails / `> 15%` over 20 trades / `False Auto-Stage`) & 20-trade Supervised Burn-In Gate | `services/core-api` | `FR-7.9`, `FR-7.11` |

**Sprint 5 Exit Gate:** Unverified Maker edits never appear in `counterparty_memory_hint`; simulated template drift triggers Auto-Quarantine within 3 trades.

---

### Sprint 6: Weekly Failure Clustering, McNemar CI/CD Gate & Production Hardening
**Goal:** Automate weekly error clustering & Golden Set enrichment, enforce statistical CI/CD gating, and complete production observability/DR verification.

| ID | Work Item | Module | Req Trace |
| :--- | :--- | :--- | :--- |
| `SP6-01` | Build Weekly Failure Clustering Flowable Timer Job (`AGENT_EXTRACTION_ERROR`, `MAKER_EVALUATION_ERROR`, `POST_BOOKING_BREAK`) + STP-Opportunity Ranker | `services/eval-engine`, `services/core-api` | `FR-7.6`, `FR-5.10` |
| `SP6-02` | Implement Adversarial Golden Set Enrichment, ROC Threshold Sweep, & Memory Ablation Eval (`memory_lift_delta`) | `services/eval-engine` | `FR-5.11`–`FR-5.14`, `FR-7.7` |
| `SP6-03` | Enforce CI/CD Pre-Deployment Gate (95% Wilson CI per template, McNemar's paired test $p < 0.05$, `0%` residual PII, P95 `<= 45s`) | `services/eval-engine`, `.github/workflows/` | `FR-5.2`–`FR-5.4` |
| `SP6-04` | Build Eval & Telemetry Dashboard (Citation usage, token/retry cost ratio `<= 5%`, template drift alerts) + Tiered Escalation Incident integration | `apps/ops-workbench`, `infra/` | `FR-5.7`–`FR-5.9`, `FR-7.10` |
| `SP6-05` | Production Readiness Review: Load test (15-page PDF P95 `<= 45s`), failover/DR drill, & Compliance 7-year audit sign-off | `infra/`, All | `NFR-8.2`–`NFR-8.4` |

**Phase 3 Production Gate:** Target `>= 75%` Auto-Stage rate, `>= 99.0%` Critical-Field EM, `0%` hallucination/PII leakage, and full Compliance sign-off.

---

## 5. Key Delivery Risks & Mitigations

| Risk | Impact | Mitigation |
| :--- | :--- | :--- |
| **Temenos T24 Sandbox Delay** | Blocks Sprint 3 integration testing | Build OpenAPI-faithful T24 WireMock stub in Sprint 1; swap to live T24 UAT endpoint in Sprint 3. |
| **Air-Gapped GPU Latency > 26s** | Breaches `<= 45s` P95 SLA on 15-page PDFs | Parallelize page-batch inference in `vLLM`, enable prefix/prompt caching, and benchmark quantized VLM variants in Sprint 2. |
| **Insufficient Golden Set Coverage** | Weak statistical power on rare OTC/PE layouts | Start PII-scrubbed historical collection in Sprint 1; use **95% Wilson Score CIs** (`FR-5.4`) for small per-template sample sizes. |
