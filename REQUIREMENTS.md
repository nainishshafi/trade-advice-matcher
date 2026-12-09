# Product & Technical Requirements Document: Bespoke Security Order & Execution Advice Validation

**Document Status:** Draft v1.0  
**Date:** 2026-12-09  
**Domain:** Private Banking Back Office / Trade Operations  

---

## 1. Executive Summary

### 1.1 Problem Statement
In private banking back offices, bespoke and non-standard financial instruments—including **structured notes, OTC derivatives, private placements, and third-party External Asset Manager (EAM) executions**—arrive through unstructured channels (email threads, scanned PDFs, and heterogeneous broker term sheets). Unlike standard Straight-Through Processing (STP) equity trades, these instruments lack uniform messaging formats (e.g., FIX/SWIFT) and require manual interpretation and booking. A single extraction or booking error carries severe financial, operational, and regulatory risk.

### 1.2 Objectives
Build an **agentic validation and booking-staging pipeline** that combines multimodal document extraction, deterministic core-banking verification, automated evaluations (evals), Human-in-the-Loop (HITL) exception triage, and a closed feedback loop to:
1. Reduce manual review time per trade by **60–80%** while preserving strict **4-eyes operational control**.
2. Eliminate silent extraction regressions and arithmetic/schema hallucinations before booking.
3. Continuously increase Straight-Through Processing (STP) / Auto-Stage rates across bespoke issuer and broker formats without manual code rewrites.

### 1.3 Scope
* **In Scope:**
  * Shared mailbox monitoring, email thread consolidation, attachment deduplication, and linking to client portfolios and Relationship Manager (RM) blotters.
  * Multimodal parsing of PDFs (native and scanned), email bodies, and broker term sheets into a canonical trade schema with bounding-box citations and field-level confidence scores.
  * Deterministic validation against core banking / OMS APIs (e.g., Temenos T24).
  * Risk-based routing to either an Auto-Stage queue (4-eyes checker release) or an Annotated Exception Queue (maker review with pre-drafted broker/RM query emails).
  * Offline golden-dataset evals, online deterministic guards, HITL diff capture, counterparty-specific memory, and automated weekly failure clustering.
* **Out of Scope (Phase 1):**
  * Autonomous final trade release without 4-eyes checker sign-off.
  * Direct execution or order routing to external venues/brokers.
  * Automated sending of external emails to brokers without maker/checker approval.

### 1.4 Key Success Metrics (KPIs)
| Metric | Baseline (Manual) | Target (Phase 1) | Target (Phase 3) |
| :--- | :--- | :--- | :--- |
| Manual Review Time per Trade | 100% (Full re-keying) | -60% | -80% |
| Auto-Stage (Clean Match) Rate | 0% | >= 45% | >= 75% |
| Arithmetic / Schema Hallucination Leakage | N/A | 0% (100% caught by online guards) | 0% |
| Field-Level Extraction Accuracy (Golden Set) | N/A | >= 97.5% on critical fields | >= 99.0% on critical fields |
| Audit Trail Completeness | Partial | 100% (Source-to-Booking lineage) | 100% |

---

## 2. Stakeholders & User Personas

| Persona | Role & Responsibilities | Primary Interaction |
| :--- | :--- | :--- |
| **Operations Maker (`OPS_MAKER` — Exception Path Only)** | Invoked **only** when a trade fails Auto-Stage (`EXCEPTION_QUEUE`). Verifies low-confidence fields, resolves discrepancies with RMs/brokers, and stages trades so `OPS_CHECKER` never approves their own edits. (On `AUTO_STAGED` trades, the Agent acts as Maker.) | Annotated Exception Queue UI, Side-by-Side PDF Viewer, Pre-drafted Email Editor |
| **Operations Checker (4-Eyes)** | Performs independent second-level verification on staged trades (both Auto-Staged and Maker-corrected) before final booking release. | 4-Eyes Release Queue in Core Banking / Staging UI |
| **Relationship Manager (RM)** | Originates pre-trade order tickets in the RM blotter; responds to discrepancy queries regarding client instructions or spreads. | RM Blotter, Discrepancy Query Emails |
| **External Broker / EAM** | Sends execution advices, term sheets, and confirmations via email; receives discrepancy queries. | Email |
| **Platform / ML Engineer** | Maintains extraction agents, deterministic guards, golden datasets, and weekly failure-clustering pipelines. | Eval Dashboards, CI/CD, Prompt/Rule Registry |
| **Compliance & Audit** | Audits trade lineage, suitability checks, maker-checker separation, and historical corrections. | Immutable Audit Logs |

---

## 3. End-to-End Agentic Workflow

```mermaid
flowchart TD
    A["Shared Back-Office Mailbox"] --> B["1. Ingestion & Thread Consolidation Agent"]
    B --> C["2. Multimodal Extraction & Normalization Agent"]
    C --> D["Online Deterministic Guards"]
    D -->|"Schema / Math Violation"| G["Annotated Exception Queue (Maker)"]
    D -->|"Guards Passed"| E["3. Deterministic Validation & Enrichment Agent"]
    E -->|"Core Banking APIs (e.g., Temenos T24)"| F{"4. Risk-Based Routing"}
    F -->|"High Confidence + Exact Blotter Match + Pre-Settlement Pass"| H["Auto-Stage Queue (4-Eyes Checker Release)"]
    F -->|"Discrepancy or Low Confidence"| G
    G -->|"Maker Override + Diff Capture"| I["Closed Feedback Loop"]
    I -->|"Counterparty Memory & Weekly Clustering"| C
    G -->|"Resolved & Staged"| H
```

### Stage 1: Ingestion & Thread Consolidation
* **FR-1.1 Mailbox Monitoring:** Continuously poll or subscribe via webhook to designated back-office shared mailboxes (e.g., Microsoft Graph / IMAP).
* **FR-1.2 Thread Grouping:** Group related email chains using `Message-ID`, `In-Reply-To`, `References`, subject normalization, and trade reference heuristics.
* **FR-1.3 Attachment Deduplication:** Hash attachments (SHA-256) to deduplicate identical PDFs/images across forwarded or replied messages while preserving the latest amended version.
* **FR-1.4 Entity Linking:** Match the consolidated thread to the corresponding **Client Portfolio** and **RM Pre-Trade Blotter** ticket using client account identifiers, ISIN/underlying, notional, or RM identifiers.

### Stage 2: Multimodal Extraction & Normalization
* **FR-2.1 Multimodal Parsing:** Extract structured data from native PDFs, scanned/OCR PDFs, embedded tables, and unstructured email body text.
* **FR-2.2 Canonical Trade Schema:** Normalize extracted values into the canonical JSON schema (see Section 4.1).
* **FR-2.3 Grounding & Citations:** Attach page number and normalized bounding-box coordinates (`[x1, y1, x2, y2]`) for every extracted field pointing back to the exact source document and region.
* **FR-2.4 Field-Level Confidence:** Emit a calibrated confidence score (`0.00`–`1.00`) per extracted field, alongside counterparty/issuer template identification.
* **FR-2.5 What the Agent Looks For (Private Banking Email & PDF Scope):**
  * **In the Email Thread (RM / Broker / EAM Chain):**
    1. *Blotter & Portfolio Linkage:* Client CIF / portfolio number, RM blotter order ticket ID, and EAM reference needed to link the thread to the pre-trade order.
    2. *Execution Confirmation & Commercials:* Executed trade details, agreed spread, commission/retrocession terms, and any RM-confirmed fee or settlement adjustments in the thread.
    3. *Attachment Lineage:* Latest broker execution advice or term sheet attachment in the chain (deduplicated via SHA-256).
  * **In the PDF (Broker Term Sheet / Execution Advice):**
    1. *Core Trade Economics:* `ISIN`, `Trade Date`, `Settlement Date`, `Notional`, `Price`, and `Settlement Amount` to reconcile against the RM's pre-trade blotter.
    2. *Bespoke Payoff Terms:* `Strike`, `Barrier` levels, `Observation Frequency`, and `Coupon` terms for accurate booking and product suitability checks.
    3. *Settlement & Fee Details:* `Counterparty SSI` (custodian, depository, BIC/account) and `Commission/Retrocession` to validate against master SSIs and fee schedules.

### Stage 3: Deterministic Validation & Enrichment (Deterministic Service Calls — Zero Autonomous LLM Tooling)
Before any human queue is touched, the deterministic validation service (orchestrated by Flowable BPMN, **never** by autonomous LLM tool-calling) must invoke core banking / OMS APIs (e.g., Temenos T24) via read-only/staging calls:
* **FR-3.1 Blotter vs. Advice Reconciliation:** Compare extracted execution advice fields against the RM's pre-trade order ticket (instrument, direction, notional, price/spread, trade date, settlement date, commission/retrocession).
* **FR-3.2 Pre-Settlement Checks:**
  * Verify **Cash / Collateral Sufficiency** in the client's settlement account.
  * Verify **Product Suitability & Eligibility Flags** (e.g., professional investor status, risk rating, restricted country/issuer).
  * Validate **Counterparty Standing Settlement Instructions (SSIs)** against the SSI master repository.

### Stage 4: Risk-Based Routing
* **FR-4.1 Auto-Stage Path:** Route to the core banking staging area for **4-eyes checker release** if and only if:
  1. All required canonical fields meet or exceed configured confidence thresholds.
  2. All online deterministic guards pass.
  3. Blotter vs. Advice reconciliation is an exact match (within configured tick/rounding tolerance).
  4. All pre-settlement checks (cash/collateral, suitability, SSI) pass.
* **FR-4.2 Annotated Exception Queue Path:** Route to an Operations Maker if any confidence score is below threshold, any deterministic guard fails, or any reconciliation/pre-settlement check flags a discrepancy.
  * Render side-by-side PDF highlights using the stored bounding-box citations.
  * Highlight exact field-level mismatches (e.g., unexpected broker spread, settlement date mismatch, missing barrier level).
  * Generate a **pre-drafted query email** to the broker or RM summarizing the specific discrepancy and citing the relevant document section.

---

## 4. Functional Requirements & Core Banking Input Contract

### 4.1 Core Banking Fixed Input Template (Target Extraction Schema)
* **FR-4.0 Immutable Core Banking Target Contract:** The extraction agent's output schema is **strictly fixed** to match the Core Banking System's (e.g., Temenos T24) booking input template—exact field names, data types, allowed enums, decimal precision, and date formats. Every extracted payload must pass strict schema validation against this Core Banking input contract before staging or human review.

#### A. Common Core Banking Input Fields (Required Across All Products)
| Field Name | Type | Validation / Normalization Rule | Criticality |
| :--- | :--- | :--- | :--- |
| `trade_reference_id` | `string` | Unique broker/internal execution reference | Critical |
| `instrument_type` | `enum` | `STRUCTURED_NOTE`, `OTC_DERIVATIVE`, `PRIVATE_PLACEMENT`, `EAM_EXECUTION` | Critical |
| `sub_product_type` | `string` | Configurable sub-type (e.g., `AUTOCALL_NOTE`, `TARF`, `PE_FUND`, `EAM_BOND`) | High |
| `isin` | `string` | Valid 12-char ISO 6166 format + Luhn checksum (Mandatory for Notes/Listed; optional/N/A for OTC/PE) | Critical (Conditional) |
| `client_portfolio_id` | `string` | Linked core banking portfolio / account ID | Critical |
| `buy_sell_direction` | `enum` | `BUY`, `SELL`, `SUBSCRIPTION`, `REDEMPTION` | Critical |
| `trade_date` | `date (ISO-8601)` | `YYYY-MM-DD`; must be `<= settlement_date` | Critical |
| `settlement_date` | `date (ISO-8601)` | `YYYY-MM-DD`; must be `>= trade_date` and valid business day | Critical |
| `notional` | `decimal` | Positive decimal + ISO 4217 currency code | Critical |
| `price_or_level` | `decimal` | Clean/dirty price, % of par, or execution level | Critical |
| `settlement_amount` | `decimal` | Must satisfy `Notional * Price (+/- accrued/fees) == Settlement Amount` within tolerance | Critical |
| `counterparty_ssi` | `object` | BIC, account/IBAN, custodian, depository (Euroclear/Clearstream/DTC) | Critical |
| `commission_retrocession` | `object` | Fee type, bps or flat amount, payer/payee | High |
| `issuer_template_id` | `string` | Identified broker/issuer layout fingerprint for memory lookup | Metadata |

#### B. Product-Specific Fields
| Product Type | Required / Conditional Fields | Product-Specific Validation Rules |
| :--- | :--- | :--- |
| **Structured Notes** (`STRUCTURED_NOTE`) | `issuer_name`, `underlying_basket`, `initial_fixing_date`, `maturity_date`, `strike_level`, `knock_in_barrier`, `knock_out_autocall_level`, `observation_frequency` (`EUROPEAN`, `AMERICAN`, `DAILY`, `DISCRETE`), `coupon_rate_or_formula`, `memory_coupon_flag`, `capital_protection_pct`, `settlement_type` (`CASH` / `PHYSICAL`) | `initial_fixing_date <= trade_date <= settlement_date < maturity_date`; if barrier exists, `observation_frequency` is mandatory. |
| **OTC Derivatives** (`OTC_DERIVATIVE`) | `derivative_type` (`FX_ACCUMULATOR`, `TARF`, `IRS`, `EQUITY_OPTION`, `CDS`), `underlying_pair_or_rate`, `option_style`, `put_call`, `strike_rate`, `knock_out_barrier`, `fixing_schedule`, `leverage_ratio`, `day_count_convention` (`ACT/360`, `30/360`), `isda_master_ref`, `premium_amount`, `premium_date` | `isda_master_ref` must match counterparty master; `premium_date` valid business day; `leverage_ratio >= 1.0`. |
| **Private Placements** (`PRIVATE_PLACEMENT`) | `fund_or_spv_name`, `share_class_or_tranche`, `commitment_amount`, `called_amount`, `capital_call_schedule`, `subscription_date`, `closing_date`, `lockup_period_months`, `management_fee_pct`, `performance_fee_carry_pct`, `hurdle_rate_pct`, `subscription_agreement_ref`, `accredited_investor_flag` | `called_amount <= commitment_amount`; `accredited_investor_flag == true` required by suitability guard. |
| **EAM Executions** (`EAM_EXECUTION`) | `eam_entity_id`, `executing_broker`, `execution_venue`, `execution_timestamp`, `gross_price`, `net_price`, `brokerage_commission`, `retrocession_or_markup_bps`, `accrued_interest`, `fx_rate`, `rm_order_ticket_ref` | `net_price` vs `gross_price` delta must reconcile with `brokerage_commission` + `retrocession_or_markup_bps`; `eam_entity_id` must have active POA. |

### 4.2 UI-Configurable Source-to-Core-Banking Templates
While the **Core Banking target input schema is fixed**, Operations Leads and Platform Admins can configure how different products are validated and how different broker/issuer layouts map *into* that fixed Core Banking template from the **Template Management UI**:
* **FR-4.1 Product Validation & Tolerance Profile (UI):**
  * Bind each `(instrument_type, sub_product_type)` to its fixed Core Banking input template (e.g., *Autocallable Note* → Structured Product template; *FX TARF* → OTC Derivative template).
  * Configure per-field confidence thresholds, RM blotter matching tolerances (e.g., `±0.01` currency or `±0.5 bps`), and active deterministic guard rules without altering the Core Banking target contract.
* **FR-4.2 Broker / Issuer Source-Mapping Template Configurator (UI):**
  * Create and manage `issuer_template_id` profiles that map heterogeneous broker PDFs/emails **into the fixed Core Banking input fields** (e.g., *"Broker A's `Net Consideration` → Core Banking `settlement_amount`"*).
  * Configure layout detection rules (header keywords, BIC/domain matchers), custom extraction hints (synced with Counterparty Memory), footnote-linking patterns, and value normalization transforms (e.g., *"Broker B quotes price in bps → multiply by 0.01 to match Core Banking % format"*).
  * Support **draft → Golden Sample dry-run test → 4-eyes admin approval → versioned publish** with one-click rollback.

### 4.3 Confidence Thresholds & Routing Policy
* **FR-4.3 Configurable Thresholds:** Thresholds must be configurable per `instrument_type` and `field_name` (e.g., `0.98` for `notional` and `isin`, `0.90` for `coupon` text).
* **FR-4.4 Hard-Stop Overrides:** Certain failures (e.g., invalid ISIN checksum, suitability flag failure, missing SSI) must unconditionally force Exception Queue routing regardless of model confidence.

### 4.4 Citation & Rule-Grounding Standards
Every extracted field and validation decision must be backed by verifiable citations—never "decorative" or approximate references:
* **FR-4.5 Mandatory Dual Citations:**
  * **Document Evidence Citation:** Every extracted field must attach `(document_hash, page_number, [x1, y1, x2, y2], verbatim_text_span)`.
  * **Rule & Policy Citation:** Every deterministic guard, reconciliation check, memory hint, and routing decision must cite the exact rule/policy ID that fired (e.g., `GUARD-MATH-001`, `SSI-MASTER-MATCH`, `SUITABILITY-FLAG-04`, `MEMORY-HINT-CPTY-X`).
* **FR-4.6 Citation-to-Value Consistency Rule:** The `verbatim_text_span` extracted from inside `[x1, y1, x2, y2]` must deterministically parse/normalize to the emitted canonical field value. If the cited box does not contain the supporting text, the citation is rejected.
* **FR-4.7 Spatial Tightness & Granularity Rule:** Bounding boxes must tightly enclose the target token, value, or table cell (penalizing oversized paragraph/page-level boxes).
* **FR-4.8 Footnote & Cross-Reference Inspection Rule:** When a primary table cell or term references a footnote, superscript, or appendix (e.g., *"See Footnote 2"* or *"Subject to Appendix B barrier schedule"*), the extraction agent must follow the reference and attach **multi-span citations** covering both the primary value and the modifying clause.
* **FR-4.9 Online Citation Verification Gate:** Any field whose citation points to an empty/invalid region, fails `verbatim_text_span` consistency, or misses a linked footnote must be automatically downgraded to **Red / Low Confidence**, flagged with `BAD_CITATION`, and blocked from Auto-Stage.

---

## 5. Automated AI Evaluation Framework (Offline & Online Evals)

To guarantee operational safety and prevent silent regressions, the platform must implement an automated evaluation framework spanning **response quality, retrieval accuracy, hallucination rates, agent routing accuracy, and guardrail effectiveness**.

### 5.1 Evaluation Dimensions & Target Metrics

| Dimension | Metric | Definition & Measurement Method | Target / Gate |
| :--- | :--- | :--- | :--- |
| **Response Quality** | **Critical-Field Normalized Exact Match (EM)** | Exact match after canonical normalization (dates, currencies, `10MM` → `10000000.00`) across `ISIN`, `Notional`, `Trade Date`, `Settlement Date`, `SSI`. | `>= 97.5%` (Phase 1)<br>`>= 99.0%` (Phase 3) |
| **Response Quality** | **Numeric Tolerance & Tranche F1** | `Price`, `Settlement Amount`, and `Commission` within `±0.01` / `±0.1 bps`; Precision/Recall/F1 on multi-leg/tranche allocations. | `>= 98.5%` Numeric<br>`>= 96.0%` F1 |
| **Response Quality** | **Pre-Drafted Query Email Quality** | LLM-as-a-Judge + Maker edit-distance score measuring clarity, cited discrepancy accuracy, and tone of pre-drafted broker/RM emails. | `>= 4.5 / 5.0` rubric<br>`<= 20%` Maker rewrite |
| **Retrieval Accuracy** | **Blotter & Portfolio Linking Accuracy** | `Precision@1` and `Recall@3` for linking incoming email threads to the correct RM pre-trade order ticket and client portfolio. | `>= 98.0%` Precision@1 |
| **Retrieval Accuracy** | **Counterparty Memory & SSI Retrieval** | Hit rate and relevance (`MRR`) of retrieving the matching `issuer_template_id` hints and master SSI records. | `>= 95.0%` Template Hit |
| **Hallucination Rate** | **Ungrounded / Fabricated Value Rate** | `%` of extracted fields whose value cannot be verified in the source document or whose bounding-box citation fails IoU (`>= 0.5`) / text containment. | `<= 0.5%` (Offline)<br>`0%` leaked to staging |
| **Citation Fidelity** | **Citation-to-Value Consistency** | `%` of citations whose `verbatim_text_span` inside `[x1, y1, x2, y2]` deterministically normalizes to the emitted field value (catches lazy/wrong-page citations). | `>= 99.0%` |
| **Citation Fidelity** | **Spatial Precision & Footnote Recall** | Bounding-box `IoU >= 0.5` against ground truth (no oversized boxes) and Recall on linked footnotes / cross-referenced appendices. | `>= 95.0%` Spatial IoU<br>`>= 92.0%` Footnote Recall |
| **Citation Usage** | **Uncited Task / Field Count & Rate** | Exact count & `%` of extraction fields or routing/validation tasks where the agent emitted an output **without** any document or rule citation (`tasks_missing_citation`). | `0` (`0.0%`) |
| **Citation Usage** | **Ignored / Unused Citation Rate** | Count & `%` of tasks where a citation or Counterparty Memory hint was retrieved/attached, **but** the agent's output ignored or contradicted it (`tasks_ignoring_citation`). | `<= 1.0%` (Offline)<br>`0%` on Auto-Stage |
| **Agent Routing Accuracy** | **False Auto-Stage Rate (Risk Metric)** | `%` of trades routed to Auto-Stage that a 4-eyes Checker subsequently rejects or corrects. | `< 0.1%` |
| **Agent Routing Accuracy** | **False Exception Rate (Efficiency Metric)** | `%` of trades routed to the Exception Queue where the Maker approves all fields with zero edits. | `<= 15.0%` |
| **Agent Routing Accuracy** | **Confidence Calibration (ECE)** | Expected Calibration Error comparing emitted field-level confidence scores against empirical accuracy. | `ECE <= 0.03` |
| **Guardrail Effectiveness** | **Deterministic Guard Catch Rate** | `%` of injected/synthetic math, date, ISIN checksum, and suitability violations caught before Core Banking staging. | `100%` |
| **Token & Cost Efficiency** | **Tokens & Cost per Trade** | `input_tokens`, `output_tokens`, `cached_tokens`, and `vision_page_tokens` per trade, plus total USD cost per staged / Auto-Staged trade. | Tracked P50/P95<br>`<= Budget SLA` |
| **Token & Cost Efficiency** | **Retry & Repair Token Overhead** | `%` of total tokens consumed by schema-repair loops, validation retries, or failed extractions (`retry_token_ratio`). | `<= 5.0%` |
| **Model Evaluation** | **Model Pareto Score (Accuracy / Cost / Latency)** | Comparative benchmark across candidate models (`model_id`, `model_version`) on Critical-Field EM, Hallucination Rate, P95 Latency, and Cost/Trade. | Non-inferiority or Pareto improvement |
| **Privacy & Leakage** | **Pre-LLM PII Masking Recall** | `%` of seeded/synthetic text & visual PII (client names, UBOs, account/IBANs, RMs) caught by the local masking gate before LLM egress. | `>= 99.9%` |
| **Privacy & Leakage** | **Residual PII Leakage Rate** | `%` of outbound LLM payloads, redacted PDF images, Counterparty Memory entries, or Golden Dataset rows containing unmasked PII. | `0.0%` (Hard-block) |

### 5.2 Offline Evals (Golden Dataset Regression & Statistical Rigor)
* **FR-5.1 Golden Dataset:** Maintain a versioned, anonymized dataset of historical structured note term sheets, OTC confirmations, private placement memos, and EAM advices with human-verified ground truth, bounding boxes, and linked RM blotter fixtures.
* **FR-5.2 Pre-Deployment CI/CD Gate:** Any change to prompts, model versions, OCR engines, retrieval indexes, or post-processing rules must run against the Golden Dataset. Deployment is blocked if:
  * Critical-field normalized EM or bounding-box citation recall drops below baseline.
  * Any synthetic guardrail test case (adversarial math/ISIN/suitability failure) leaks past deterministic guards.
  * End-to-end latency P95 exceeds SLA (`<= 45s`).
* **FR-5.3 Template Drift Detection:** Stratify all eval metrics by `issuer_template_id` / broker so a high global average cannot mask a localized regression when a broker alters a PDF layout.
* **FR-5.4 Statistical Significance & Confidence Intervals:**
  * Report **95% Wilson Score or Bootstrap Confidence Intervals** on all per-template slices (critical for small issuer sample sizes).
  * Use **McNemar's paired test** ($p < 0.05$) when comparing candidate vs. production models on the same golden set to ensure improvements are statistically significant.
* **FR-5.5 Multi-Model Benchmarking & Shadow Evaluation:**
  * Evaluate candidate models (`model_id`, `model_version`, reasoning effort) on the Golden Dataset to select the optimal model per stage (e.g., VLM for complex PDF tables vs. lightweight model for email classification).
  * Run shadow-mode evaluation on live traffic before promoting a new model version to compare accuracy, ECE calibration, token consumption, and latency against production.

### 5.3 Online Deterministic Guards & Live Telemetry
* **FR-5.5 Mathematical & Schema Invariants:** Execute deterministic code-based checks on every extracted payload prior to Core Banking API calls:
  * `Notional * Price == Settlement Amount` (accounting for clean/dirty price and accrued interest rules).
  * `Settlement Date >= Trade Date`.
  * Valid ISO 6166 ISIN checksum.
  * Sum of tranche/allocation notionals equals total order notional.
  * Required conditional fields present (e.g., if `instrument_type == STRUCTURED_NOTE` and barrier exists, `observation_frequency` must be populated).
* **FR-5.6 Zero Hallucination Leakage & Hard-Stop Enforcement:** Any guard failure immediately flags the field, attaches the deterministic error message, and blocks Auto-Stage regardless of LLM confidence.
* **FR-5.7 Live Routing & Feedback Telemetry:** Continuously log Maker override rates, Checker rejection rates, and repeat-error rates per `issuer_template_id` to trigger alerts when live performance drifts from offline baselines.
* **FR-5.8 Citation Usage & Non-Usage Telemetry:** Track and expose exact task-level counts and percentages in the eval dashboard and audit logs:
  * `total_agent_tasks` vs. `tasks_with_valid_citations`
  * `tasks_missing_citation` (agent did not attach a document bounding box or rule ID)
  * `tasks_ignoring_citation` (agent attached a citation or retrieved a Counterparty Memory hint, but the output contradicted or failed to use it)
  * Breakdown by `agent_stage` (Ingestion, Extraction, Validation, Routing), `issuer_template_id`, and `field_name`.
* **FR-5.9 Token Usage & Model Telemetry:** Log per-trade and per-stage `model_id`, `model_version`, `input_tokens`, `output_tokens`, `cached_tokens`, `retry_tokens`, `latency_ms`, and `estimated_usd_cost`. Trigger automated alerts on token spikes (e.g., runaway retry loops or oversized multi-page OCR payloads) and prompt-cache hit-rate drops.

### 5.4 Improvement & Continuous Learning Evals
While Section 5.2 prevents regressions, **Improvement Evals** quantify *where* the pipeline can improve next and verify that the closed feedback loop is delivering measurable week-over-week lift:
* **FR-5.10 Error Attribution & STP-Opportunity Ranking:** Automatically rank `(issuer_template_id, field_name, root_cause_code)` failure clusters by their **Auto-Stage unlock potential** (e.g., *"Resolving `observation_frequency` on Issuer Y unlocks +8.4% Auto-Stage rate and saves ~14 Maker hours/week"*), prioritizing high-ROI prompt, memory, or rule updates.
* **FR-5.11 Memory & Few-Shot Ablation Lift (`memory_lift_delta`):** Run paired before/after evals comparing extraction accuracy, citation fidelity, and token overhead **with vs. without** Counterparty Memory hints and newly promoted few-shot examples to confirm positive lift without cross-template interference.
* **FR-5.12 Improvement Velocity & Repeat-Error Decay:** Track week-over-week trends for:
  * **Repeat-Error Rate:** `%` of HITL overrides belonging to a previously clustered failure mode (must trend downward after remediation).
  * **Maker Override Rate & False Exception Rate:** Tracked per `issuer_template_id` to verify that feedback-loop updates reduce manual touchpoints over time.
* **FR-5.13 Adversarial & Hard-Negative Progression:** Maintain a dedicated **Hard-Negative Eval Slice** composed of historical `MAKER_EVALUATION_ERROR`, `POST_BOOKING_BREAK`, and `BAD_CITATION` cases, measuring pass-rate progression separately from the general Golden Dataset.
* **FR-5.14 Confidence Threshold Sweep (ROC / Operating-Point Optimization):** Periodically run offline threshold sweeps across calibrated field confidence scores to identify the optimal threshold per `(instrument_type, field_name)` that maximizes Auto-Stage rate while holding `False Auto-Stage Rate < 0.1%`.

---

## 6. Human-in-the-Loop (HITL) & 4-Eyes Control

* **FR-6.1 Confidence-Gated Triage:** The Maker UI must visually distinguish:
  * **Green (Verified):** High confidence + exact blotter match + guards passed (collapsed or read-only by default to save time).
  * **Amber (Low Confidence):** Below confidence threshold; Maker must confirm or edit.
  * **Red (Discrepancy / Guard Failure):** Reconciliation mismatch or invariant failure; Maker must resolve or initiate broker/RM query.
* **FR-6.2 Side-by-Side PDF Highlighting:** Clicking any field in the UI must scroll the embedded PDF viewer to the exact page and highlight the bounding box citation.
* **FR-6.3 Structured Correction Capture:** Whenever a Maker overrides a field (e.g., changing `observation_frequency` from `DAILY` to `AT_MATURITY`), the system must record:
  * `original_extracted_value`
  * `corrected_value`
  * `source_document_hash`, `page`, and `bounding_box` (including user-drawn bounding box if corrected)
  * `correction_reason_code` (e.g., `OCR_ERROR`, `LAYOUT_MISINTERPRETATION`, `BROKER_AMENDMENT`, `BLOTTER_STALE`)
  * `maker_id` and `timestamp`
* **FR-6.4 Strict 4-Eyes Separation:** The system must enforce that `checker_id != maker_id` for all staged trades. Auto-Staged trades still require explicit Checker release (`checker_id != SYSTEM`).

---

## 7. Learnings, Memory & Bidirectional Human-Evaluation Feedback Loop

The feedback loop must learn from **both** AI extraction errors caught by humans **and** mistakes made *during* human evaluation (Maker errors caught by 4-Eyes Checkers or post-trade audits), ensuring human mistakes never poison agent memory and are systematically fed back into guardrails and reviewer workflows.

### 7.1 Structured Memory Architecture
* **FR-7.1 Counterparty & Template Memory (Semantic Memory):**
  * Index **4-eyes verified** human overrides by `counterparty_id` / `issuer_template_id`.
  * Store structured extraction hints (e.g., *"Counterparty X puts clean price in Section 4, dirty price in header"* or *"Issuer Y expresses barrier as % of initial fixing in Table 2"*).
  * Inject relevant counterparty hints dynamically into the extraction agent's context when a matching template is detected.
* **FR-7.2 Episodic Mistake Ledger (Agent & Human Errors):**
  * Maintain an append-only **Mistake & Learning Ledger** capturing every discrepancy across the lifecycle:
    * `AGENT_EXTRACTION_ERROR`: Agent output overridden by Maker and confirmed by Checker.
    * `MAKER_EVALUATION_ERROR`: Maker approval or manual edit rejected/corrected by the 4-Eyes Checker.
    * `POST_BOOKING_BREAK`: Settlement break or client/broker dispute discovered after Checker release.
  * Each entry records `mistake_type`, `issuer_template_id`, `field_name`, `expected_vs_actual`, `root_cause_code`, `source_citation`, and `resolution_rule`.

### 7.2 Looping Back on Human Evaluation Mistakes
* **FR-7.3 Memory Poisoning Prevention (4-Eyes Memory Gate):**
  * Unverified Maker overrides must **never** be promoted directly into Counterparty Memory or the Golden Dataset.
  * Only corrections that pass **4-Eyes Checker Release** (with `checker_id != maker_id`) are eligible for memory indexing, preventing human evaluation errors from corrupting future agent extractions.
* **FR-7.4 Checker-to-Maker Mistake Loop-Back:**
  * When a Checker rejects a Maker's decision (`MAKER_EVALUATION_ERROR`), the system must:
    1. Log the exact diff between the Maker's submission and the Checker's correction alongside the original source bounding box.
    2. Surface **inline contextual warnings** in the Maker UI on future trades matching that `(issuer_template_id, field_name)` pattern (e.g., *"High human-error rate on Issuer Y's barrier observation frequency—verify Table 2 footnotes before approving"*).
    3. Trigger an immediate **rubber-stamping alert** if a Maker approves low-confidence (Amber) fields below a minimum dwell-time threshold and subsequently incurs a Checker rejection.
* **FR-7.5 Dynamic Risk & Threshold Escalation:**
  * Fields or templates with recurring human evaluation mistakes must automatically tighten confidence thresholds and disable Auto-Stage until error rates stabilize, forcing explicit side-by-side verification.

### 7.3 Automated Failure Clustering & Safe Promotion
* **FR-7.6 Weekly Failure Clustering:**
  * Run a scheduled weekly evaluation job over all `AGENT_EXTRACTION_ERROR`, `MAKER_EVALUATION_ERROR`, and `POST_BOOKING_BREAK` records from the preceding 7 days.
  * Cluster recurring errors by `issuer_template_id`, `field_name`, and `root_cause_code`.
  * Generate candidate updates: new few-shot examples, prompt refinements, deterministic post-processing rules, or Maker UI checklist prompts.
* **FR-7.7 Adversarial Golden Set Enrichment & Promotion Gate:**
  * Automatically promote sanitized, Checker-verified `MAKER_EVALUATION_ERROR` and `POST_BOOKING_BREAK` cases into the **Golden Dataset** as high-priority regression tests.
  * Candidate prompt, memory, or rule updates must pass the **Offline Automated Evaluation Suite** (Section 5.2, including McNemar's significance test) and receive engineering/ops sign-off before promotion to production.

### 7.4 Continuous Failure Management & Escalation Protocol
When failures recur—whether on a single trade or across an entire broker template—the system must prevent infinite retry loops, contain operational risk, and escalate systematically:
* **FR-7.8 Per-Trade Retry Circuit Breaker:** Cap automated extraction/schema-repair/citation-verification retries per trade (e.g., max `3` attempts). On exhaustion, immediately halt agent retries, preserve partial extractions and error traces, and route to the Annotated Exception Queue to prevent token burn and latency SLA breaches.
* **FR-7.9 Template-Level Auto-Quarantine:** Monitor rolling failure rates per `issuer_template_id` and `field_name`. If a template breaches a configurable threshold (e.g., `>= 3` consecutive failures, `> 15%` error rate over the last 20 trades, or any single `False Auto-Stage` event), automatically **quarantine Auto-Stage** for that template, force all matching trades to human review, and alert Platform Engineering & Ops.
* **FR-7.10 Tiered Remediation & Escalation Ladder:** Route persistent failures through a structured escalation path instead of repeating the same failing step:
  1. **Tier 1 (Template/Layout Drift):** Flag `TEMPLATE_DRIFT`, pause stale Counterparty Memory hints, and queue for weekly clustering / prompt-rule update.
  2. **Tier 2 (OCR / Model Capability Gap):** Fallback to a higher-tier VLM or alternate OCR engine for the affected document class and log comparative accuracy/cost.
  3. **Tier 3 (Engineering / Upstream Break):** Auto-create an engineering/ops incident ticket pre-populated with anonymized failing document hashes, clustered diffs, `root_cause_code`, and token waste metrics.
* **FR-7.11 Supervised Re-Enablement Gate:** A quarantined template or remediated rule cannot return to Auto-Stage automatically; it must pass the **Offline Golden Dataset Gate** (Section 5.2) and complete a supervised burn-in period (e.g., `20` consecutive zero-error Maker-verified trades) before Auto-Stage is re-enabled.

---

## 8. Non-Functional Requirements (NFRs)

### 8.1 Data Privacy, PII Masking & Zero-Leakage Architecture
* **NFR-8.1a Local Pre-LLM Masking Pipeline (On-Prem / VPC):** Before any text or page image leaves the bank's secure boundary (if using external enterprise LLMs), it must pass through a **local, zero-egress masking pipeline**:
  1. **Deterministic & Directory Matching:** Regex/checksum rules (IBAN, TIN/SSN, email, phone, account numbers) combined with exact/fuzzy lookup against the Core Banking Client & RM Master Directory.
  2. **Local NER / Small Language Model (SLM):** An on-prem NER/SLM running inside the bank's VPC detects unstructured PII (person names, UBOs, addresses, free-text client references) in email bodies and OCR text.
  3. **Visual PDF Redaction:** Detected PII spans are mapped to PDF bounding boxes and **pixel-redacted (solid black-boxed)** on page images *before* multimodal VLM inference.
* **NFR-8.1b Reversible Format-Preserving Tokenization:** Replace detected PII with typed, deterministic placeholders (e.g., `<CLIENT_NAME_1>`, `<CLIENT_ACCOUNT_1>`, `<RM_EMAIL_1>`) mapped in an **encrypted, ephemeral local token vault** (per-trade TTL). Downstream deterministic services re-hydrate values *only* inside the secure VPC for Core Banking API calls and Maker UI rendering.
* **NFR-8.1c Fail-Closed Strictness & Deployment Modes:**
  * **Strict Fail-Closed Gate:** A secondary local verifier scans outbound payloads and redacted images prior to LLM egress. If the masking pipeline errors, times out, or detects residual PII, external LLM calls are **aborted** and routed to local-only processing or human review.
  * **Deployment Options:** Support both **Air-Gapped On-Prem/VPC Models** (zero external egress) and **Zero-Data-Retention (ZDR) Enterprise Cloud Models** with mandatory pre-LLM masking.
* **NFR-8.1d Memory, Log & Golden Dataset Leakage Prevention:**
  * **Counterparty Memory (`FR-7.1`)** and the **Episodic Mistake Ledger (`FR-7.2`)** must store only structural/layout hints and anonymized patterns—never client names, account numbers, or client-attributable trade details.
  * Golden datasets (`FR-5.1`) must undergo automated PII scrubbing and compliance sign-off before storage.
* **NFR-8.1e Encryption & RBAC:** Client PII, account numbers, and trade details must be encrypted at rest (AES-256) and in transit (TLS 1.3), with strict RBAC separating Operations Makers, Checkers, RMs, and Engineers.
* **NFR-8.2 Auditability & Regulatory Retention:**
  * Maintain an immutable, append-only audit log linking: raw email + attachment hashes -> extracted JSON + citations -> API check responses -> Maker overrides -> Checker release -> final Core Banking booking ID.
  * Retain audit records for a minimum of **7 years** (or per applicable jurisdiction).
* **NFR-8.3 Performance & Latency:**
  * End-to-end processing (Ingestion -> Extraction -> Deterministic Validation -> Routing) should complete within **<= 45 seconds (P95)** for a standard 15-page PDF term sheet.
* **NFR-8.4 Idempotency & Resilience:**
  * Re-processing the same email/attachment must be idempotent and must never create duplicate staged trades in Core Banking.
  * Core Banking API timeouts or transient failures must use bounded retries with dead-letter queuing and alerting.

---

## 9. Release Milestones & Acceptance Criteria

### Phase 1: Core Pipeline & Safety Guards (MVP)
* Email ingestion, thread consolidation, and deduplication operational.
* Multimodal extraction into Canonical Trade Schema with bounding-box citations.
* Online deterministic guards active (0% math/ISIN checksum leakage).
* Read-only Core Banking reconciliation + Annotated Exception Queue UI with 4-eyes Checker release.

### Phase 2: Auto-Stage & Pre-Drafted Queries
* Confidence-gated Auto-Stage enabled for high-confidence, exact-match trades.
* Pre-drafted broker/RM discrepancy email generation in Maker UI.
* Structured correction capture logging all Maker diffs.

### Phase 3: Closed Feedback Loop & Continuous Learning
* Counterparty-specific memory store integrated into extraction context.
* Weekly automated failure clustering pipeline with Golden Dataset regression gating.
* Target >= 75% Auto-Stage rate and 60–80% reduction in manual review time achieved.
