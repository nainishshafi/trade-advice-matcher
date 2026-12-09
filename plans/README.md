# Implementation Plans Index — Bespoke Trade Advice Matcher

Separate, workstream-scoped implementation plans derived from [REQUIREMENTS.md](../REQUIREMENTS.md), [ARCHITECTURE.md](../ARCHITECTURE.md), [DATA_ARCHITECTURE.md](../DATA_ARCHITECTURE.md), [SPRINT_PLAN.md](../SPRINT_PLAN.md), and the [BDD Feature Suite](../features/README.md).

| Workstream | Target Module(s) | Primary Stack | BDD Runner & Tags | Plan |
| :--- | :--- | :--- | :--- | :--- |
| **Frontend (Operations Workbench)** | `apps/ops-workbench` | React 19, Next.js 15 (BFF), TypeScript, PDF.js | `playwright-bdd` (`@hitl`, `@4eyes`, `@templates`, `@smoke`) | [IMPLEMENTATION_PLAN_FRONTEND.md](./IMPLEMENTATION_PLAN_FRONTEND.md) |
| **Backend — Core Trade API** | `services/core-api` | Java 21, Spring Boot 3.3+, Flowable 7.x, Flyway, Resilience4j, T24 | `Cucumber-JVM` (`@validation`, `@routing`, `@audit`, `@4eyes`, `@security`, `@resilience`) | [IMPLEMENTATION_PLAN_BACKEND_CORE.md](./IMPLEMENTATION_PLAN_BACKEND_CORE.md) |
| **Backend — AI & Privacy Workers** | `services/ai-workers` | Python 3.12+, Flowable External Worker, FastAPI, Pydantic v2, PyMuPDF | `pytest-bdd` (`@ingestion`, `@extraction`, `@citations`, `@privacy`, `@security`, `@guardrails`) | [IMPLEMENTATION_PLAN_AI_WORKERS.md](./IMPLEMENTATION_PLAN_AI_WORKERS.md) |
| **Evals & Continuous Learning** | `services/eval-engine` | Python 3.12+, SciPy/Statsmodels, scikit-learn, Flowable Timer | `pytest-bdd` (`@evals`, `@feedback-loop`, `@resilience`) | [IMPLEMENTATION_PLAN_EVALS.md](./IMPLEMENTATION_PLAN_EVALS.md) |
