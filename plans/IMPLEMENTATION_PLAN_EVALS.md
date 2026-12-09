# Implementation Plan: Evaluation & Continuous Learning (`eval-engine`)

> **Module:** `services/eval-engine`  
> **Stack:** Python 3.12+, SciPy / Statsmodels (Wilson Score CI, McNemar's test), scikit-learn (ECE calibration, ROC sweeps), Flowable Timer Trigger, `pytest-bdd`  
> **BDD Runner:** `pytest-bdd` (`@evals`, `@feedback-loop`, `@resilience`)  
> **Aligned Specs:** [REQUIREMENTS.md](../REQUIREMENTS.md) | [ARCHITECTURE.md](../ARCHITECTURE.md) | [DATA_ARCHITECTURE.md](../DATA_ARCHITECTURE.md) | [SPRINT_PLAN.md](../SPRINT_PLAN.md)

---

## 1. Scope & Responsibilities
`trade-eval-engine` prevents silent extraction/guardrail regressions and drives continuous STP improvement. It executes **offline Golden Dataset CI/CD gates**, **multi-model Pareto & shadow evaluations**, **weekly failure clustering**, **adversarial hard-negative enrichment**, and **ROC confidence threshold sweeps**.

---

## 2. Target Package Structure

```text
services/eval-engine/
├── pyproject.toml
├── evals/
│   ├── cli.py                          # CI/CD entrypoint: `eval-gate --dataset v1.0 --candidate ...`
│   ├── metrics/
│   │   ├── extraction_metrics.py       # Critical-Field Normalized EM, Numeric Tolerance, Tranche F1
│   │   ├── citation_metrics.py         # Spatial IoU (>= 0.5), Citation-to-Value, Footnote Recall, missing/ignored rates
│   │   ├── routing_calibration.py      # False Auto-Stage (< 0.1%), False Exception (<= 15%), ECE (<= 0.03)
│   │   ├── email_judge.py              # LLM-as-a-Judge rubric (>= 4.5/5.0) + Maker edit-distance (<= 20%)
│   │   └── privacy_audit.py            # Residual PII Leakage check (0.0% hard-block)
│   ├── stats/
│   │   ├── wilson_ci.py                # 95% Wilson Score & Bootstrap CIs stratified by issuer_template_id
│   │   └── mcnemar.py                  # McNemar's paired test (p < 0.05) candidate vs. production
│   ├── suites/
│   │   ├── golden_runner.py            # Runs Golden Dataset + Hard-Negative Slice + Synthetic Guardrail cases
│   │   ├── model_pareto.py             # Multi-model benchmarking (accuracy / cost / P95 latency)
│   │   ├── memory_ablation.py          # Paired with/without Counterparty Memory eval (memory_lift_delta)
│   │   └── roc_threshold_sweep.py      # Optimizes per-(instrument_type, field_name) confidence thresholds
│   └── dataset/
│       └── golden_loader.py            # Loads PII-scrubbed fixtures from s3://golden-dataset/
├── clustering/
│   ├── weekly_clustering_workflow.py   # Flowable 7-day timer handler over mistake_ledger_entry
│   ├── stp_opportunity_ranker.py       # Ranks (issuer_template_id, field_name, root_cause_code) by Auto-Stage unlock
│   └── hard_negative_promoter.py       # Scrubs & promotes MAKER_EVALUATION_ERROR / POST_BOOKING_BREAK to Golden Set
└── tests/
    ├── unit/                           # Statistical tests (Wilson CI, McNemar, IoU, ECE)
    └── bdd/                            # pytest-bdd steps for features/05, 06
```

---

## 3. Evaluation Gates & Mathematical Standards

### 3.1 CI/CD Pre-Deployment Gate (`FR-5.2`–`FR-5.4`, `SP6-03`)
Triggered on any change to prompts, model versions, OCR engines, retrieval indexes, or deterministic rules. **Deployment is blocked** if any condition fails:
1. **Critical-Field Normalized EM:** `< 97.5%` (Phase 1) / `< 99.0%` (Phase 3) or drops below baseline.
2. **Citation Fidelity:** Citation-to-Value `< 99.0%`, Spatial IoU (`>= 0.5`) `< 95.0%`, Footnote Recall `< 92.0%`, or `tasks_missing_citation > 0`.
3. **Guardrail Catch Rate:** `< 100%` on synthetic adversarial math/date/ISIN/suitability cases.
4. **Residual PII Leakage:** `> 0.0%` anywhere in outbound payloads, redacted images, or memory entries.
5. **Latency & Token Overhead:** P95 `> 45s` or `retry_token_ratio > 5.0%`.
6. **Per-Template Stratification & Significance:** Report 95% Wilson Score CIs per `issuer_template_id`; require McNemar's paired test ($p < 0.05$) for candidate promotion without localized template regression.

### 3.2 Continuous Learning & Improvement Evals (`FR-5.10`–`FR-5.14`, `FR-7.6`, `FR-7.7`)
* **Weekly Failure Clustering (`SP6-01`):** Flowable timer job triggers `eval-engine` to aggregate 7-day `AGENT_EXTRACTION_ERROR`, `MAKER_EVALUATION_ERROR`, and `POST_BOOKING_BREAK` records from `mistake_ledger_entry`.
* **STP-Opportunity Ranking:** Ranks failure clusters by projected Auto-Stage rate lift and Maker hours saved/week.
* **Memory Ablation & Retrieval RCA (`memory_lift_delta`):** Paired before/after eval comparing accuracy, citation fidelity, and token overhead with vs. without `counterparty_memory_hint` (`SP6-02`); auto-pause low-lift hints (`status = 'PAUSED'`) when `memory_lift_delta` turns negative or `tasks_ignoring_citation > 0%` on Auto-Stage (`ARCHITECTURE.md` §12.1).
* **Token & Cost SLA Optimization (`model_pareto.py`):** Track `retry_token_ratio` (`<= 5.0%`) and USD cost per staged trade; route lightweight email classification to the local SLM while reserving the VLM for complex scanned documents (`FR-5.5`).
* **ROC Operating-Point Sweep:** Sweeps calibrated confidence thresholds per `(instrument_type, field_name)` to maximize Auto-Stage rate while holding `False Auto-Stage Rate < 0.1%`.
* **Hard-Negative Progression:** Tracks pass rate separately on historical `MAKER_EVALUATION_ERROR`, `POST_BOOKING_BREAK`, and `BAD_CITATION` cases.

---

## 4. Phased Implementation Tasks

### Phase 2: Golden Dataset & Baseline Evals (Sprint 4)
1. **Golden Dataset Loader & Scrubber (`SP4-05`):** Build `golden_loader.py` for `s3://golden-dataset/` with mandatory `0.0%` PII verification (`NFR-8.1d`).
2. **Core Metrics & Statistical Engine (`SP4-05`):** Implement `extraction_metrics.py`, `citation_metrics.py` (IoU `>= 0.5`), `routing_calibration.py` (ECE `<= 0.03`), `wilson_ci.py`, and `mcnemar.py`.
3. **Phase 2 Baseline Run (`SP4-05`):** Run baseline against Golden Dataset `v1.0` and persist results to `eval_run_metric` (`OFFLINE_CI`).

### Phase 3: Clustering, Ablation & CI/CD Gate (Sprint 6)
4. **Weekly Failure Clustering & STP Ranker (`SP6-01`):** Implement Flowable timer-triggered `weekly_clustering_workflow.py` and `stp_opportunity_ranker.py` (`FR-7.6`, `FR-5.10`).
5. **Hard-Negative Promoter, Ablation & ROC Sweep (`SP6-02`):** Implement `hard_negative_promoter.py`, `memory_ablation.py` (`memory_lift_delta`), `roc_threshold_sweep.py`, and `email_judge.py` (`FR-5.11`–`FR-5.14`, `FR-7.7`).
6. **CI/CD Gate CLI & Telemetry Export (`SP6-03`):** Wire `evals/cli.py` into `.github/workflows/` to enforce non-regression and write `eval_run_metric` rows for the `ops-workbench` Eval Dashboard (`FR-5.2`–`FR-5.4`).

---

## 5. Testing & Verification Strategy
* **Statistical Unit Tests:** Verify Wilson Score CI edge cases (small $N$ per template), McNemar exact binomial $p$-value calculation, IoU bounding-box math, and ECE binning.
* **Synthetic Regression Gate Test:** Inject intentional math error (`Notional * Price != Settlement Amount`) and unmasked IBAN to confirm `evals/cli.py` exits non-zero and blocks deployment.
* **BDD Suite (`pytest-bdd`):** Bind [05_feedback_loop_memory_and_escalation.feature](../features/05_feedback_loop_memory_and_escalation.feature), [06_template_management_and_evals.feature](../features/06_template_management_and_evals.feature), and [09_production_rca_and_operational_resilience.feature](../features/09_production_rca_and_operational_resilience.feature) (`@evals`, `@feedback-loop`, `@resilience`).
