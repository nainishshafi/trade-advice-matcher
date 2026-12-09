# Code Architecture Index — Trade Advice Matcher

Detailed code-level architecture guides explaining the design patterns, layer boundaries, runtime interactions, and test bindings for each workstream:

| Workstream | Stack | Code Architecture Doc | Implementation Plan |
| :--- | :--- | :--- | :--- |
| **Frontend (`ops-workbench`)** | Next.js 15 (BFF), React 19, TypeScript, PDF.js | [CODE_ARCH_FRONTEND.md](./CODE_ARCH_FRONTEND.md) | [IMPLEMENTATION_PLAN_FRONTEND.md](../plans/IMPLEMENTATION_PLAN_FRONTEND.md) |
| **Backend — Core Trade API (`core-api`)** | Java 21, Spring Boot 3.3+, Flowable 7.x, Flyway, Resilience4j, T24 | [CODE_ARCH_CORE_API.md](./CODE_ARCH_CORE_API.md) | [IMPLEMENTATION_PLAN_BACKEND_CORE.md](../plans/IMPLEMENTATION_PLAN_BACKEND_CORE.md) |
| **Backend — AI & Privacy Workers (`ai-workers`)** | Python 3.12+, Flowable External Worker, FastAPI, Pydantic v2, PyMuPDF | [CODE_ARCH_AI_WORKERS.md](./CODE_ARCH_AI_WORKERS.md) | [IMPLEMENTATION_PLAN_AI_WORKERS.md](../plans/IMPLEMENTATION_PLAN_AI_WORKERS.md) |
| **Evals & Continuous Learning (`eval-engine`)** | Python 3.12+, SciPy/Statsmodels, scikit-learn, Flowable Timer | [CODE_ARCH_EVALS.md](./CODE_ARCH_EVALS.md) | [IMPLEMENTATION_PLAN_EVALS.md](../plans/IMPLEMENTATION_PLAN_EVALS.md) |
| **Continuous Learning Loop (Cross-Cutting App Design)** | `core-api` + `ai-workers` + `eval-engine` + `ops-workbench` | [CODE_ARCH_CONTINUOUS_LEARNING.md](./CODE_ARCH_CONTINUOUS_LEARNING.md) | [REQUIREMENTS.md](../REQUIREMENTS.md#L259-L305) |
