# Bespoke Trade Advice Matcher — Agentic Development & Skills Architecture Showcase

> **A specification-first, agentic software engineering demo** for Private Banking Back Office operations—demonstrating how specialized **Agent Skills** transform a single Product & Technical Requirements Document into a cohesive system architecture, trust-bounded data model, phased sprint plan, and executable BDD test suite.

---

## 1. What This Demo Showcases

In private banking back offices, bespoke instruments (**Structured Notes, OTC Derivatives, Private Placements, and External Asset Manager (EAM) Executions**) arrive as unstructured email threads, scanned PDFs, and heterogeneous broker term sheets.

Rather than jumping straight into ad-hoc code generation, this repository demonstrates **Agentic Development with Skills**: decomposing complex enterprise engineering into composable, domain-expert skills that enforce architectural rigor, security boundaries, and requirement traceability from day zero.

### Domain Capabilities Modeled
- **Idempotent Ingestion & Thread Consolidation:** Mailbox monitoring, `Message-ID`/`References` grouping, `SHA-256` attachment deduplication, and RM blotter/portfolio linking.
- **Zero-Egress Pre-LLM PII Masking:** Local NER/SLM + deterministic regex/directory masking, solid black-box PDF pixel redaction, ephemeral Redis Token Vault (`24h` TTL), and a **fail-closed verifier gate**.
- **Multimodal Extraction with Dual Citations:** Fixed Core Banking (Temenos T24) JSON contract with page/bounding-box citations (`[x1, y1, x2, y2]`), `verbatim_text_span` consistency, footnote-following, and `BAD_CITATION` blocking.
- **Deterministic Guards & Risk-Based Routing:** Code-enforced math/date/ISIN/tranche invariants, T24 pre-settlement checks, confidence-gated Auto-Stage, and an Annotated Exception Queue with **strict 4-eyes separation (`checker_id != maker_id`)**.
- **Memory- & Instruction-Driven AI (Core Feature — Continuous Learning):** At inference time, the AI Extraction Agent dynamically loads **4-eyes-verified Counterparty Memory** (`pgvector` `counterparty_memory_hint`) and **versioned per-template Extraction Instructions / Playbooks** (`issuer_template_profile` mapping rules, footnote patterns, and few-shot hints). Every learning update from `AGENT_EXTRACTION_ERROR`, `MAKER_EVALUATION_ERROR`, and `POST_BOOKING_BREAK` is PII-scrubbed (`0.0%` residual PII), gated by 4-eyes Checker approval, and promoted via Weekly Clustering + McNemar's test ($p < 0.05$), while `tasks_ignoring_citation` ensures the AI actually obeys retrieved hints and instructions.
- **Template Auto-Quarantine & Circuit Breakers:** Per-trade retry circuit breakers (`max = 3`), rolling 20-trade template auto-quarantine, 20-trade supervised burn-in, and CI/CD Golden Dataset gates (Wilson CI + McNemar's test).

---

## 2. Agentic Development with Skills Architecture

Traditional single-prompt AI coding struggles on regulated enterprise systems because one generic context cannot simultaneously hold distributed systems trade-offs, banking compliance rules, data-tier trust boundaries, and declarative BDD modeling standards.

This demo uses a **Modular Skills Architecture** where the primary agent dynamically loads specialized `SKILL.md` playbooks and knowledge modules for each engineering phase:

```mermaid
flowchart TD
    REQ["REQUIREMENTS.md<br/>(Product & Technical PRD)"] -->|"architectural-planning<br/>architecture-patterns"| ARCH["ARCHITECTURE.md<br/>(Polyglot Topology, ADRs, 4-Eyes Control)"]
    REQ -->|"Data & Trust Boundary<br/>Modeling"| DATA["DATA_ARCHITECTURE.md<br/>(Zone A Restricted vs Zone B Zero-PII)"]
    ARCH --> DATA
    REQ & ARCH & DATA -->|"Phased Delivery<br/>Decomposition"| SPRINT["SPRINT_PLAN.md<br/>(6 Sprints / 12 Weeks + Exit Gates)"]
    REQ -->|"bdd-gherkin-tester"| BDD["features/*.feature + README.md<br/>(Declarative Gherkin + Traceability Matrix)"]

    subgraph Next["Execution & Quality Gates (Implementation Phase)"]
        direction LR
        ORCH["agent-orchestrator /<br/>software-factory-agent"]
        LANG["java-developer / python-developer /<br/>react-developer"]
        REV["code-reviewer / api-security /<br/>scan-halucinated-tests"]
    end

    SPRINT & BDD --> ORCH --> LANG --> REV
```

### How Each Skill Contributes

| Engineering Phase | Skill(s) Applied | Architectural Responsibility & Guardrails Enforced | Artifact Produced |
| :--- | :--- | :--- | :--- |
| **1. Requirements Baseline** | Domain Product Framing | Defines `FR-1.x`–`FR-7.x`, `NFR-8.x`, immutable Core Banking input contract, eval metrics, and 3-phase KPIs. | [REQUIREMENTS.md](./REQUIREMENTS.md) |
| **2. System Architecture** | `architectural-planning`, `architecture-patterns` | Selects Modular Monolith (`Java 21 / Spring Boot 3.3+`) + `Flowable` BPMN orchestration + `Python 3.12+` AI/Eval workers + `Next.js 15` Workbench + air-gapped on-prem LLMs. | [ARCHITECTURE.md](./ARCHITECTURE.md) |
| **3. Data & Privacy Modeling** | Data & Security Architecture Patterns | Enforces **Zone A (Restricted VPC)** vs. **Zone B (Sanitized Zero-PII AI & Memory)** separation across `PostgreSQL 16 + pgvector`, `Redis 7`, and `MinIO` WORM storage. | [DATA_ARCHITECTURE.md](./DATA_ARCHITECTURE.md) |
| **4. Delivery Planning** | Agile & Traceability Decomposition | Breaks 3 phases into 6 two-week sprints (`SP1-01`+) with squad ownership, module paths, and concrete exit gates. | [SPRINT_PLAN.md](./SPRINT_PLAN.md) |
| **5. Executable Specifications** | `bdd-gherkin-tester` | Writes **declarative** Gherkin scenarios (zero UI selectors or sleeps) using `Rule:`, `Scenario Outline:`, and phase/gate `@tags`, mapped to `playwright-bdd`, `Cucumber-JVM`, and `pytest-bdd`. | [features/](./features/README.md) |
| **6. Implementation Plans** | Workstream Planning | Breaks delivery into separate, actionable implementation plans for Frontend, Core API, AI Workers, and Evals. | [plans/](./plans/README.md) |
| **7. Code Architecture** | `code-architecture` | Documents per-workstream design patterns, layer boundaries, runtime flows, test bindings, and the cross-cutting continuous learning loop. | [code-architecture/](./code-architecture/README.md) |

---

## 3. Key Design Principles Demonstrated

1. **Neuro-Symbolic Separation (AI + Deterministic Guards):**
   LLMs/VLMs are strictly scoped to unstructured multimodal parsing and draft query generation. Mathematical invariants (`Notional * Price == Settlement Amount`), ISO 6166 ISIN checksums, 4-eyes RBAC, and PII egress checks are **100% deterministic code**.
2. **Traceability by Construction:**
   Every sprint work item in [SPRINT_PLAN.md](./SPRINT_PLAN.md) and every `.feature` file in [features/](./features/README.md) traces directly back to `FR-*` and `NFR-*` IDs in [REQUIREMENTS.md](./REQUIREMENTS.md).
3. **Memory- & Instruction-Driven Continuous Learning (Without Memory Poisoning):**
   The AI Extraction Agent does not rely on static prompts—it dynamically retrieves **Counterparty Memory (`pgvector`)** and **per-template Extraction Instructions (`issuer_template_profile`)** at runtime, with `tasks_ignoring_citation` verifying adherence. Unverified Maker edits never enter memory or the Golden Dataset; only **4-eyes Checker-released** corrections are sanitized and promoted, while `MAKER_EVALUATION_ERROR` events trigger inline UI warnings, rubber-stamping alerts, and automatic template quarantine.
4. **Polyglot BDD Readiness:**
   The Gherkin suite is decoupled from UI/API mechanics so each service tier binds its own runner:
   - **UI / E2E Workbench (`Next.js 15`):** `playwright-bdd` (`@hitl`, `@4eyes`, `@templates`, `@smoke`)
   - **Core Trade API (`Java 21 / Spring Boot 3.3+`):** `Cucumber-JVM` (`@validation`, `@routing`, `@audit`, `@4eyes`)
   - **AI / Privacy / Eval Workers (`Python 3.12+`):** `pytest-bdd` (`@ingestion`, `@extraction`, `@citations`, `@privacy`, `@evals`, `@feedback-loop`)
5. **Deterministic BPMN Orchestration (No LangChain Overhead):**
   All automated tasks, retry circuit breakers (`max = 3`), human Maker/Checker `UserTask` queues, and weekly clustering timers are orchestrated by **Flowable BPMN 2.0**, paired with direct `vLLM` + Pydantic v2 structured outputs and `pgvector` SQL—keeping control flow auditable and air-gapped.

---

## 4. Repository Structure

```text
trade-advice-matcher/
├── README.md                                       # This overview & agentic skills showcase
├── REQUIREMENTS.md                                 # Product & Technical PRD (FR-1..7, NFR-8, KPIs)
├── ARCHITECTURE.md                                 # System topology, ADRs, component & security design
├── DATA_ARCHITECTURE.md                            # Trust zones, ER model, PostgreSQL/Redis/MinIO tiers
├── SPRINT_PLAN.md                                  # 6-Sprint / 12-Week delivery roadmap & exit gates
├── plans/                                          # Per-workstream implementation plans
│   ├── README.md                                   # Implementation plans index
│   ├── IMPLEMENTATION_PLAN_FRONTEND.md             # Next.js 15 BFF + PDF.js Workbench plan
│   ├── IMPLEMENTATION_PLAN_BACKEND_CORE.md         # Java 21 / Spring Boot + Flowable + T24 plan
│   ├── IMPLEMENTATION_PLAN_AI_WORKERS.md           # Python PII masking, VLM extraction & workers plan
│   └── IMPLEMENTATION_PLAN_EVALS.md                # Golden Set, Wilson CI, McNemar & clustering plan
├── code-architecture/                              # Per-workstream code architecture & runtime design
│   ├── README.md                                   # Code architecture index
│   ├── CODE_ARCH_FRONTEND.md                       # BFF + Functional Core / Imperative Shell
│   ├── CODE_ARCH_CORE_API.md                       # Modular Monolith, Guards, T24 & Flowable UserTasks
│   ├── CODE_ARCH_AI_WORKERS.md                     # Flowable External Workers & Zero-Egress PII Gate
│   ├── CODE_ARCH_EVALS.md                          # CI/CD Gatekeeper & Weekly Clustering architecture
│   └── CODE_ARCH_CONTINUOUS_LEARNING.md            # Cross-cutting closed-loop learning app design
└── features/                                       # Declarative Gherkin BDD suite
    ├── README.md                                   # Requirements-to-BDD traceability & runner guide
    ├── 01_ingestion_and_consolidation.feature      # Mailbox, thread grouping, SHA-256 dedup, idempotency
    ├── 02_multimodal_extraction_and_citations.feature  # Canonical schema, dual citations, footnotes
    ├── 03_deterministic_guards_and_t24_validation.feature # Math/ISIN guards & T24 pre-settlement checks
    ├── 04_risk_based_routing_and_hitl_4eyes.feature    # Auto-Stage, Exception Queue, 4-eyes separation
    ├── 05_feedback_loop_memory_and_escalation.feature  # Memory gate, circuit breaker, template quarantine
    ├── 06_template_management_and_evals.feature    # UI templates, CI/CD Golden Set & McNemar gate
    └── 07_privacy_pii_masking_and_audit.feature    # Pre-LLM PII masking, fail-closed gate, 7-yr audit
```

---

## 5. Next Steps: From Spec to Implementation

To continue building out this repository using the agentic skills workflow:
1. **Scaffold & Implement Sprint 1 (`SP1-01` – `SP1-05`):** Use `agent-orchestrator` / `software-factory-agent` to stand up `infra/` (PostgreSQL 16 + `pgvector`, Redis 7, MinIO, Flowable, Keycloak), Flyway migrations, and idempotent mailbox ingestion.
2. **Bind BDD Step Definitions:** Wire [features/](./features/README.md) to `Cucumber-JVM`, `pytest-bdd`, and `playwright-bdd` as each sprint's vertical slice lands.
3. **Enforce Quality Gates:** Run `code-reviewer`, `api-security`, `python-linter`, and `scan-halucinated-tests` before closing each sprint exit gate.
