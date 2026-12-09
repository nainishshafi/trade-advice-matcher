# Application Design: Continuous Learning & Bidirectional Feedback Loop

> **Scope:** Runtime application architecture across `services/core-api`, `services/ai-workers`, `services/eval-engine`, and `apps/ops-workbench`  
> **Aligned Specs:** [REQUIREMENTS.md](../REQUIREMENTS.md) (Sections 5 & 7) | [DATA_ARCHITECTURE.md](../DATA_ARCHITECTURE.md) (Section 3.3) | [ARCHITECTURE.md](../ARCHITECTURE.md)

---

## 1. Purpose in the Application

The **Trade Advice Matcher** application learns continuously at runtime from two sources:
1. **AI Extraction Errors** caught by Operations Makers and confirmed by 4-Eyes Checkers (`AGENT_EXTRACTION_ERROR`).
2. **Human Evaluation Mistakes** made by Makers and caught by 4-Eyes Checkers or post-booking audits (`MAKER_EVALUATION_ERROR`, `POST_BOOKING_BREAK`).

All learning is **gated by 4-eyes approval, PII-scrubbed (`0.0%` residual PII), and statistically validated** before affecting live Auto-Stage routing.

### How the AI Agent Uses Learned Memory & Instructions at Runtime
At extraction time (`ai-workers`), the agent does not rely on static prompts alone—it dynamically assembles context from two learned sources:
1. **Counterparty Semantic Memory (`pgvector` `counterparty_memory_hint`):** Top-K 4-eyes-verified layout/field hints matching `issuer_template_id`.
2. **Per-Template Extraction Instructions (`issuer_template_profile`):** Versioned mapping rules, footnote-linking patterns, value normalization transforms, and Checker-promoted few-shot instructions.

Adherence is enforced and measured via **`tasks_ignoring_citation`** (`0%` allowed on Auto-Stage) and **`memory_lift_delta`** ablation evals (`FR-5.8`, `FR-5.11`).

---

## 2. End-to-End Runtime Learning Architecture

```mermaid
flowchart TD
    UI["ops-workbench<br/>(Maker Overrides + Dwell-Time)"] -->|"POST /maker-stage"| CORE["core-api<br/>(4-Eyes Gate: checker_id != maker_id)"]
    CHK["ops-workbench<br/>(Checker Release / Reject)"] -->|"POST /checker-release or /checker-reject"| CORE

    CORE -->|"Checker-Verified Diff"| SCRUB["ai-workers: pii_scrubber<br/>(0.0% Residual PII Gate)"]
    SCRUB -->|"Anonymized Hint + Embedding"| MEM[("pgvector: counterparty_memory_hint")]
    CORE -->|"MAKER_EVALUATION_ERROR"| LEDGER[("mistake_ledger_entry")]
    LEDGER -->|"Inline Warning + Threshold Tighten"| UI

    CORE -->|"Rolling 20-Trade Window"| QUAR{"Auto-Quarantine?<br/>(>=3 fails / >15% / False Auto-Stage)"}
    QUAR -->|"Yes"| QSTATE["Disable Auto-Stage<br/>(Require 20-Trade Burn-In)"]

    CRON["eval-engine: Flowable Weekly Timer"] -->|"Cluster 7-Day Mistakes"| LEDGER
    CRON -->|"STP-Opportunity Ranker"| PROM["Golden Set + McNemar Gate (p < 0.05)"]
    PROM -->|"Pass"| MEM
```

---

## 3. Application Components & Runtime Behavior

| Component | Module | Runtime Responsibility |
| :--- | :--- | :--- |
| **4-Eyes Memory Gate** | `core-api` (`hitl/`, `audit/`) | Blocks unverified Maker edits from entering memory (defending against indirect prompt injection). Only Checker-released diffs (`checker_id != maker_id`) are published to the scrubbing pipeline (`FR-7.3`). |
| **PII Scrubbing & Semantic Indexing** | `ai-workers` (`memory/`) | `pii_scrubber.py` strips all PII (`0.0%` tolerance) before writing `counterparty_memory_hint` (`vector(1024)`) and `mistake_ledger_entry` (`NFR-8.1d`). `counterparty_retriever.py` injects `ACTIVE` layout hints into VLM prompts (`FR-7.1`); low-lift or citation-ignored hints are set to `PAUSED` (`ARCHITECTURE.md` §12.1). |
| **Checker-to-Maker Loop-Back** | `core-api` + `ops-workbench` | On `MAKER_EVALUATION_ERROR`, logs diff + `dwell_time_ms`, emits rubber-stamping alerts, surfaces inline contextual warnings on future matching `(issuer_template_id, field_name)` trades, and tightens field confidence thresholds (`FR-7.4`, `FR-7.5`). |
| **Auto-Quarantine & Burn-In** | `core-api` (`routing/`) | Tracks last 20 trades per template in Redis (`quarantine:window:{id}`). Quarantines Auto-Stage on `>= 3` consecutive failures, `> 15%` error rate, or any `False Auto-Stage`. Requires Offline Golden Gate + `20` consecutive zero-error Maker-verified trades to re-enable (`FR-7.9`, `FR-7.11`). |
| **Weekly Clustering & Promotion** | `eval-engine` (`clustering/`, `evals/`) | Flowable weekly timer job triggers clustering of `mistake_ledger_entry` by `(issuer_template_id, field_name, root_cause_code)`, ranks by Auto-Stage unlock potential, promotes scrubbed hard-negatives to `s3://golden-dataset/`, and gates updates via `memory_lift_delta`, 95% Wilson CIs, and McNemar's test ($p < 0.05$) (`FR-7.6`, `FR-7.7`, `FR-5.10`–`FR-5.14`). |
| **Tiered Escalation Ladder** | `core-api` + `eval-engine` | Tier 1 (`TEMPLATE_DRIFT`): pause stale hints & queue clustering. Tier 2 (OCR/model gap): fallback to higher-tier VLM/OCR. Tier 3 (upstream break): auto-create incident ticket with anonymized hashes & token waste metrics (`FR-7.10`). |
