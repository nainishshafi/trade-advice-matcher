/**
 * Core TypeScript contracts for the Operations Workbench (`ops-workbench`).
 * Mirrors PostgreSQL JSONB/relational contracts in DATA_ARCHITECTURE.md and
 * REST contracts exposed by `trade-core-api` (/api/v1/*).
 */

export type UserRole =
  | "OPS_MAKER"
  | "OPS_CHECKER"
  | "RM_VIEWER"
  | "OPS_LEAD"
  | "PLATFORM_ENG"
  | "COMPLIANCE_AUDITOR";

export interface SessionUser {
  id: string;
  username: string;
  displayName: string;
  email: string;
  roles: UserRole[];
}

export type InstrumentType =
  | "STRUCTURED_NOTE"
  | "OTC_DERIVATIVE"
  | "PRIVATE_PLACEMENT"
  | "EAM_EXECUTION";

export type TradeCaseStatus =
  | "INGESTED"
  | "PII_MASKED"
  | "EXTRACTED"
  | "VALIDATED"
  | "AUTO_STAGED"
  | "EXCEPTION_QUEUE"
  | "MAKER_STAGED"
  | "CHECKER_RELEASED"
  | "CHECKER_REJECTED"
  | "FAILED_ABORTED";

export type RoutingDecision = "AUTO_STAGE" | "EXCEPTION_QUEUE";

/** Normalized [x1, y1, x2, y2] coordinates in the range 0..1 relative to page dimensions. */
export type NormalizedBbox = readonly [number, number, number, number];

export interface FootnoteSpan {
  page: number;
  bbox: NormalizedBbox;
  verbatim_text_span: string;
}

export type CitationStatus = "VERIFIED" | "BAD_CITATION" | "MISSING";

export interface FieldCitation {
  id: string;
  payload_id: string;
  field_name: string;
  document_hash: string;
  page_number: number;
  bbox: NormalizedBbox;
  verbatim_text_span: string;
  footnote_spans?: FootnoteSpan[] | null;
  rule_id?: string | null;
  confidence_score: number;
  citation_status: CitationStatus;
}

export type ValidationCheckCategory =
  | "DETERMINISTIC_GUARD"
  | "BLOTTER_RECON"
  | "CASH_COLLATERAL"
  | "SUITABILITY"
  | "SSI_MASTER";

export interface ValidationCheckResult {
  id: string;
  trade_case_id: string;
  payload_id?: string | null;
  check_category: ValidationCheckCategory;
  rule_id: string;
  passed: boolean;
  hard_stop: boolean;
  discrepancy_detail?: {
    field_name?: string;
    expected?: string;
    actual?: string;
    message?: string;
    [key: string]: unknown;
  } | null;
  executed_at: string;
}

export interface MoneyAmount {
  amount: string;
  currency: string;
}

export interface CounterpartySsi {
  bic: string;
  depository: string;
  account_or_iban: string;
}

export interface CommissionRetrocession {
  type: string;
  bps: string;
  payer: string;
}

export interface StructuredProductTerms {
  issuer_name: string;
  underlying_basket: string[];
  initial_fixing_date: string;
  maturity_date: string;
  strike_level?: string;
  knock_in_barrier?: string;
  knock_out_autocall_level?: string;
  observation_frequency?: string;
  coupon_rate_or_formula?: string;
  memory_coupon_flag?: boolean;
  capital_protection_pct?: string;
  settlement_type: string;
  [key: string]: unknown;
}

export interface CanonicalTradeJson {
  trade_reference_id: string;
  instrument_type: InstrumentType;
  sub_product_type: string;
  isin: string;
  client_portfolio_id: string;
  buy_sell_direction: "BUY" | "SELL";
  trade_date: string;
  settlement_date: string;
  notional: MoneyAmount;
  price_or_level: string;
  settlement_amount: MoneyAmount;
  counterparty_ssi: CounterpartySsi;
  commission_retrocession?: CommissionRetrocession | null;
  issuer_template_id: string;
  product_terms: StructuredProductTerms;
}

export type ReasonCode =
  | "OCR_ERROR"
  | "LAYOUT_MISINTERPRETATION"
  | "BROKER_AMENDMENT"
  | "BLOTTER_STALE";

export interface HitlCorrectionDiff {
  id?: string;
  trade_case_id?: string;
  field_name: string;
  original_value: string | null;
  corrected_value: string | null;
  user_corrected_bbox?: NormalizedBbox | null;
  reason_code: ReasonCode;
  actor_id?: string;
  actor_role?: "MAKER" | "CHECKER";
  dwell_time_ms: number;
  verified_by_checker_id?: string | null;
  created_at?: string;
}

export interface DrawnBboxEntry {
  bbox: NormalizedBbox;
  pageNumber: number;
}

export interface MakerOverrideInput {
  field_name: string;
  original_value: string | null;
  corrected_value: string;
  user_corrected_bbox?: NormalizedBbox | null;
  reason_code: ReasonCode;
  amber_field?: boolean;
}

export interface MakerWarning {
  issuer_template_id: string;
  field_name: string;
  error_count_7d: number;
  last_rejection_reason: string;
  guidance_text: string;
}

export interface EmailDraft {
  recipients: string[];
  subject: string;
  body_markdown: string;
  cited_discrepancies: Array<{
    field_name: string;
    page_number: number;
    verbatim_text_span: string;
  }>;
}

export interface TradeCaseSummary {
  id: string;
  trade_reference_id: string;
  instrument_type: InstrumentType;
  sub_product_type: string | null;
  issuer_template_id: string | null;
  status: TradeCaseStatus;
  routing_decision: RoutingDecision | null;
  maker_id: string | null;
  checker_id: string | null;
  client_portfolio_id: string | null;
  created_at: string;
  updated_at: string;
}

export interface EmailThreadMessage {
  id: string;
  internet_message_id: string;
  sender_address: string;
  subject_normalized: string;
  received_at: string;
  raw_text?: string | null;
}

export interface TradeCaseDetail extends TradeCaseSummary {
  canonical_json: CanonicalTradeJson;
  field_citations: FieldCitation[];
  validation_check_results: ValidationCheckResult[];
  maker_warnings: MakerWarning[];
  pre_signed_pdf_url: string;
  page_count: number;
  has_pdf?: boolean;
  email_draft?: EmailDraft | null;
  email_thread?: EmailThreadMessage[];
  prior_diffs?: HitlCorrectionDiff[];
}

export type TriageSeverity = "GREEN" | "AMBER" | "RED";

export interface TriagedField {
  fieldName: string;
  displayValue: string;
  severity: TriageSeverity;
  citation: FieldCitation | null;
  failedChecks: ValidationCheckResult[];
  warnings: MakerWarning[];
  confidenceThreshold: number;
}

export interface GroupedTriageFields {
  red: TriagedField[];
  amber: TriagedField[];
  green: TriagedField[];
}

export interface MappingRule {
  id: string;
  source_label: string;
  target_canonical_field: string;
  transform_expression: string;
  required: boolean;
}

export interface ToleranceProfile {
  default_confidence_threshold: number;
  per_field_confidence_thresholds: Record<string, number>;
  numeric_tolerance_bps: number;
  allow_auto_stage: boolean;
}

export type TemplateProfileStatus = "DRAFT" | "PUBLISHED" | "ROLLED_BACK";
export type QuarantineStatus = "ACTIVE" | "QUARANTINED" | "BURN_IN";

export interface IssuerTemplateProfile {
  id: string;
  issuer_template_id: string;
  version: number;
  instrument_type: InstrumentType;
  sub_product_type: string | null;
  mapping_rules: MappingRule[];
  tolerance_profile: ToleranceProfile;
  status: TemplateProfileStatus;
  quarantine_status: QuarantineStatus;
  burn_in_remaining: number;
  approved_by: string | null;
  created_at: string;
}

export interface DryRunDiffRow {
  case_id: string;
  field_name: string;
  baseline_value: string;
  candidate_value: string;
  golden_expected: string;
  baseline_match: boolean;
  candidate_match: boolean;
}

export type EvalRunMode = "OFFLINE_CI" | "SHADOW" | "ONLINE_DAILY";

export interface EvalRunMetric {
  id: string;
  run_mode: EvalRunMode;
  issuer_template_id: string;
  model_id: string;
  model_version: string;
  critical_field_em: number;
  spatial_iou_pass_rate: number;
  tasks_missing_citation: number;
  tasks_ignoring_citation: number;
  ece_score: number | null;
  residual_pii_rate: number;
  wilson_ci_low: number | null;
  wilson_ci_high: number | null;
  mcnemar_p_value: number | null;
  created_at: string;
}

export interface EvalTelemetrySummary {
  metrics: EvalRunMetric[];
  retry_token_ratio: number;
  quarantined_templates: Array<{
    issuer_template_id: string;
    quarantine_status: QuarantineStatus;
    burn_in_remaining: number;
    rolling_error_rate: number;
  }>;
}
