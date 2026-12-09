# Code Architecture: Evaluation & Continuous Learning (`eval-engine`)

> **Stack:** Python 3.12+, SciPy / Statsmodels, scikit-learn, Flowable Timer Trigger, `pytest-bdd`  
> **Implementation Plan:** [IMPLEMENTATION_PLAN_EVALS.md](../plans/IMPLEMENTATION_PLAN_EVALS.md) | **System Arch:** [ARCHITECTURE.md](../ARCHITECTURE.md)

---

## 1. Architectural Pattern: Batch Eval Pipeline + Statistical Gatekeeper

`trade-eval-engine` is decoupled from live trade-processing latency. It operates in two modes: **synchronous CI/CD CLI gating** (`evals/cli.py`) and **scheduled asynchronous learning loops** (`clustering/`).

```mermaid
flowchart TB
    CI["CI/CD Pipeline / Model Promotion"] --> CLI["evals/cli.py"]
    CLI --> RUN["suites/golden_runner.py<br/>(Golden Set + Hard-Negatives + Synthetic Guards)"]
    RUN --> MET["metrics/*<br/>(EM, IoU, ECE, Citation Usage, Residual PII)"]
    MET --> STAT["stats/*<br/>(95% Wilson CI + McNemar p < 0.05)"]
    STAT -->|"Pass / Fail Exit Code"| GATE["Block or Allow Deployment"]

    CRON["Flowable Weekly Timer Job"] --> CLUS["clustering/weekly_clustering_workflow.py"]
    CLUS --> RANK["stp_opportunity_ranker.py<br/>(Auto-Stage Unlock ROI)"]
    CLUS --> PROM["hard_negative_promoter.py<br/>(Scrubbed -> s3://golden-dataset)"]
```

---

## 2. Package Responsibilities & How Each Is Used

| Package | Pattern / Responsibility | How It Is Used |
| :--- | :--- | :--- |
| **`evals/dataset/`** | **Immutable Fixture Loader** | `golden_loader.py` fetches versioned, PII-scrubbed, compliance-signed fixtures from `s3://golden-dataset/` (`FR-5.1`). |
| **`evals/metrics/`** | **Pure Scoring Functions** | Stateless scorers for Critical-Field Normalized EM & Tranche F1 (`extraction_metrics.py`), Spatial IoU `>= 0.5` & `tasks_missing_citation` / `tasks_ignoring_citation` (`citation_metrics.py`), False Auto-Stage `< 0.1%` & ECE `<= 0.03` (`routing_calibration.py`), LLM-as-a-Judge email quality (`email_judge.py`), and `0.0%` residual PII (`privacy_audit.py`). |
| **`evals/stats/`** | **Statistical Rigor (`FR-5.4`)** | `wilson_ci.py` computes 95% Wilson Score CIs stratified by `issuer_template_id` (handling small per-broker sample sizes). `mcnemar.py` runs McNemar's paired test ($p < 0.05$) comparing candidate vs. production models on the same Golden Set. |
| **`evals/suites/`** | **Experiment Orchestrators** | `golden_runner.py` (CI gate), `model_pareto.py` (accuracy/cost/latency Pareto), `memory_ablation.py` (`memory_lift_delta` with/without Counterparty Memory), and `roc_threshold_sweep.py` (optimizes per-field confidence thresholds while holding `False Auto-Stage < 0.1%`). |
| **`clustering/`** | **Closed-Loop Learning (`FR-7.6`, `FR-7.7`)** | `weekly_clustering_workflow.py` (triggered by Flowable's 7-day timer) clusters `mistake_ledger_entry` rows; `stp_opportunity_ranker.py` prioritizes fixes by Auto-Stage unlock potential; `hard_negative_promoter.py` scrubs and promotes `MAKER_EVALUATION_ERROR` and `POST_BOOKING_BREAK` cases into the Golden Set. |

---

## 3. How the Gatekeeper Protects Production

1. **No Localized Drift:** A high global average cannot hide a broken broker layout because `wilson_ci.py` stratifies every metric by `issuer_template_id` (`FR-5.3`).
2. **Zero Tolerance Gates:** Any synthetic guardrail leak (`< 100%` catch), any `tasks_missing_citation > 0`, or any `residual_pii_rate > 0.0%` causes `evals/cli.py` to exit non-zero immediately.
3. **RCA & Cost/Retrieval Safeguards (`ARCHITECTURE.md` §12.1):** Negative `memory_lift_delta` or `tasks_ignoring_citation > 0%` pauses low-lift `counterparty_memory_hint` rows (`status = 'PAUSED'`), while `model_pareto.py` and `retry_token_ratio` (`<= 5.0%`) guide SLM-vs-VLM routing for cost SLA compliance.
4. **Telemetry Persistence:** Every CI, Shadow, and Daily Online run writes a row to `eval_run_metric` in PostgreSQL, powering the `ops-workbench` Eval & Telemetry Dashboard.

---

## 4. How Testing Binds to the Architecture
* **Unit Tests (`tests/unit/`):** Verify Wilson CI edge cases, McNemar exact $p$-value math, IoU geometry, and ECE binning.
* **BDD (`pytest-bdd` in `tests/bdd/`):** Binds `@evals`, `@feedback-loop`, and `@resilience` scenarios from [05_feedback_loop_memory_and_escalation.feature](../features/05_feedback_loop_memory_and_escalation.feature), [06_template_management_and_evals.feature](../features/06_template_management_and_evals.feature), and [09_production_rca_and_operational_resilience.feature](../features/09_production_rca_and_operational_resilience.feature).
