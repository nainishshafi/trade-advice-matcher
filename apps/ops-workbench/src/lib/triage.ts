import { hasAnyRole } from "./rbac";
import type {
  CanonicalTradeJson,
  EmailDraft,
  FieldCitation,
  GroupedTriageFields,
  MakerWarning,
  NormalizedBbox,
  ToleranceProfile,
  TriagedField,
  TriageSeverity,
  ValidationCheckResult,
} from "./types";

export { hasAnyRole };

export const DEFAULT_CONFIDENCE_THRESHOLD = 0.9;

export interface ViewportRect {
  left: number;
  top: number;
  width: number;
  height: number;
}

export interface FourEyesCheckResult {
  allowed: boolean;
  reason: string | null;
}

export interface EmailPolicyValidationResult {
  valid: boolean;
  violations: string[];
}

function clamp01(value: number): number {
  if (!Number.isFinite(value)) return 0;
  return Math.min(1, Math.max(0, value));
}

function round4(value: number): number {
  return Math.round(value * 10_000) / 10_000;
}

/**
 * Converts a normalized [x1, y1, x2, y2] (0..1) bounding box into pixel coordinates
 * for rendering on a PDF.js canvas/SVG overlay.
 */
export function scaleBboxToViewport(
  bbox: NormalizedBbox,
  viewportWidth: number,
  viewportHeight: number,
): ViewportRect {
  if (viewportWidth <= 0 || viewportHeight <= 0) {
    return { left: 0, top: 0, width: 0, height: 0 };
  }

  const nx1 = clamp01(bbox[0]);
  const ny1 = clamp01(bbox[1]);
  const nx2 = clamp01(bbox[2]);
  const ny2 = clamp01(bbox[3]);

  const minX = Math.min(nx1, nx2);
  const maxX = Math.max(nx1, nx2);
  const minY = Math.min(ny1, ny2);
  const maxY = Math.max(ny1, ny2);

  return {
    left: round4(minX * viewportWidth),
    top: round4(minY * viewportHeight),
    width: round4((maxX - minX) * viewportWidth),
    height: round4((maxY - minY) * viewportHeight),
  };
}

/**
 * Converts a user-drawn pixel rectangle on the PDF overlay back into a normalized
 * [x1, y1, x2, y2] (0..1) bounding box for HITL diff persistence.
 */
export function normalizeViewportRectToBbox(
  rect: ViewportRect,
  viewportWidth: number,
  viewportHeight: number,
): NormalizedBbox {
  if (viewportWidth <= 0 || viewportHeight <= 0) {
    return [0, 0, 0, 0];
  }

  const x1 = clamp01(rect.left / viewportWidth);
  const y1 = clamp01(rect.top / viewportHeight);
  const x2 = clamp01((rect.left + Math.max(0, rect.width)) / viewportWidth);
  const y2 = clamp01((rect.top + Math.max(0, rect.height)) / viewportHeight);

  return [
    round4(Math.min(x1, x2)),
    round4(Math.min(y1, y2)),
    round4(Math.max(x1, x2)),
    round4(Math.max(y1, y2)),
  ];
}

/**
 * Enforces the 4-Eyes release guard in the UI:
 * `checker_id != maker_id && maker_id !== 'SYSTEM'`.
 * Note: For AUTO_STAGED (Agent-as-Maker) cases, `makerId` is `null`.
 */
export function evaluateFourEyesGuard(
  checkerId: string | null | undefined,
  makerId: string | null | undefined,
): FourEyesCheckResult {
  const normalizedChecker = checkerId?.trim() ?? "";
  if (!normalizedChecker) {
    return {
      allowed: false,
      reason: "Authenticated Checker identity is required for 4-eyes release.",
    };
  }
  if (normalizedChecker.toUpperCase() === "SYSTEM") {
    return {
      allowed: false,
      reason: "SYSTEM cannot act as a 4-eyes Checker.",
    };
  }
  if (makerId !== null && makerId !== undefined) {
    const normalizedMaker = makerId.trim();
    if (
      normalizedMaker !== "" &&
      normalizedMaker.toUpperCase() !== "SYSTEM" &&
      normalizedChecker.toUpperCase() === normalizedMaker.toUpperCase()
    ) {
      return {
        allowed: false,
        reason: `4-eyes violation: Checker (${normalizedChecker}) cannot approve their own Maker submission.`,
      };
    }
  }
  return { allowed: true, reason: null };
}

/**
 * Classifies a single field into RED, AMBER, or GREEN based on citation status,
 * deterministic/T24 check results, confidence threshold, and historical Maker warnings.
 */
export function classifyFieldSeverity(params: {
  citation: FieldCitation | null;
  failedChecks: ValidationCheckResult[];
  warnings: MakerWarning[];
  confidenceThreshold?: number;
}): TriageSeverity {
  const { citation, failedChecks, warnings, confidenceThreshold = DEFAULT_CONFIDENCE_THRESHOLD } = params;

  if (failedChecks.length > 0) {
    return "RED";
  }
  if (!citation || citation.citation_status === "BAD_CITATION" || citation.citation_status === "MISSING") {
    return "RED";
  }
  if (citation.confidence_score < confidenceThreshold || warnings.length > 0) {
    return "AMBER";
  }
  return "GREEN";
}

/**
 * Flattens canonical Core Banking JSON into dot-path field entries for triage rendering.
 */
export function flattenCanonicalFields(canonical: CanonicalTradeJson): Array<{ fieldName: string; displayValue: string }> {
  const notional = canonical.notional ?? { amount: "", currency: "" };
  const settlementAmount = canonical.settlement_amount ?? { amount: "", currency: "" };
  const ssi = canonical.counterparty_ssi ?? { bic: "", depository: "", account_or_iban: "" };

  const entries: Array<{ fieldName: string; displayValue: string }> = [
    { fieldName: "trade_reference_id", displayValue: canonical.trade_reference_id ?? "" },
    { fieldName: "instrument_type", displayValue: canonical.instrument_type ?? "" },
    { fieldName: "sub_product_type", displayValue: canonical.sub_product_type ?? "" },
    { fieldName: "isin", displayValue: canonical.isin ?? "" },
    { fieldName: "client_portfolio_id", displayValue: canonical.client_portfolio_id ?? "" },
    { fieldName: "buy_sell_direction", displayValue: canonical.buy_sell_direction ?? "BUY" },
    { fieldName: "trade_date", displayValue: canonical.trade_date ?? "" },
    { fieldName: "settlement_date", displayValue: canonical.settlement_date ?? "" },
    { fieldName: "notional.amount", displayValue: `${notional.amount ?? ""} ${notional.currency ?? ""}`.trim() },
    { fieldName: "price_or_level", displayValue: canonical.price_or_level ?? "" },
    {
      fieldName: "settlement_amount.amount",
      displayValue: `${settlementAmount.amount ?? ""} ${settlementAmount.currency ?? ""}`.trim(),
    },
    { fieldName: "counterparty_ssi.bic", displayValue: ssi.bic ?? "" },
    { fieldName: "counterparty_ssi.depository", displayValue: ssi.depository ?? "" },
    { fieldName: "counterparty_ssi.account_or_iban", displayValue: ssi.account_or_iban ?? "" },
    { fieldName: "issuer_template_id", displayValue: canonical.issuer_template_id ?? "" },
  ];

  if (canonical.commission_retrocession) {
    entries.push({
      fieldName: "commission_retrocession.bps",
      displayValue: `${canonical.commission_retrocession.bps} bps (${canonical.commission_retrocession.type})`,
    });
  }

  for (const [key, value] of Object.entries(canonical.product_terms ?? {})) {
    if (value === undefined || value === null) continue;
    const formatted = Array.isArray(value) ? value.join(", ") : String(value);
    entries.push({
      fieldName: `product_terms.${key}`,
      displayValue: formatted,
    });
  }

  return entries;
}

/**
 * Groups all canonical fields into Red, Amber, and Green buckets so the UI
 * surfaces Red/Amber exceptions first and collapses Green fields by default (FR-6.1).
 */
export function groupCanonicalFieldsBySeverity(params: {
  canonical: CanonicalTradeJson;
  citations?: FieldCitation[] | null;
  checks?: ValidationCheckResult[] | null;
  warnings?: MakerWarning[] | null;
  toleranceProfile?: ToleranceProfile | null;
}): GroupedTriageFields {
  const { canonical, toleranceProfile } = params;
  const citations = Array.isArray(params.citations) ? params.citations : [];
  const checks = Array.isArray(params.checks) ? params.checks : [];
  const warnings = Array.isArray(params.warnings) ? params.warnings : [];

  const citationByField = new Map<string, FieldCitation>();
  for (const c of citations) {
    citationByField.set(c.field_name, c);
  }

  const failedChecksByField = new Map<string, ValidationCheckResult[]>();
  for (const chk of checks) {
    if (chk.passed) continue;
    const targetField = chk.discrepancy_detail?.field_name;
    if (typeof targetField === "string" && targetField.length > 0) {
      const list = failedChecksByField.get(targetField) ?? [];
      list.push(chk);
      failedChecksByField.set(targetField, list);
    }
  }

  const warningsByField = new Map<string, MakerWarning[]>();
  for (const w of warnings) {
    const list = warningsByField.get(w.field_name) ?? [];
    list.push(w);
    warningsByField.set(w.field_name, list);
  }

  const grouped: GroupedTriageFields = { red: [], amber: [], green: [] };
  const defaultThresh = toleranceProfile?.default_confidence_threshold ?? DEFAULT_CONFIDENCE_THRESHOLD;

  for (const { fieldName, displayValue } of flattenCanonicalFields(canonical)) {
    const citation = citationByField.get(fieldName) ?? null;
    const failedChecks = failedChecksByField.get(fieldName) ?? [];
    const fieldWarnings = warningsByField.get(fieldName) ?? [];
    const confidenceThreshold =
      toleranceProfile?.per_field_confidence_thresholds[fieldName] ?? defaultThresh;

    const severity = classifyFieldSeverity({
      citation,
      failedChecks,
      warnings: fieldWarnings,
      confidenceThreshold,
    });

    const item: TriagedField = {
      fieldName,
      displayValue,
      severity,
      citation,
      failedChecks,
      warnings: fieldWarnings,
      confidenceThreshold,
    };

    if (severity === "RED") grouped.red.push(item);
    else if (severity === "AMBER") grouped.amber.push(item);
    else grouped.green.push(item);
  }

  return grouped;
}

const EXTERNAL_URL_PATTERN = /(?:https?:\/\/|ftp:\/\/|\/\/[a-z0-9.-]+\.[a-z]{2,})/i;
const MARKDOWN_IMAGE_PATTERN = /!\[[^\]]*\]\([^)]+\)/i;
const HTML_IMG_TAG_PATTERN = /<img\b[^>]*>/i;
const TRACKING_URI_PATTERN = /(?:data:image\/|cid:|javascript:|vbscript:)/i;
const DANGEROUS_HTML_PATTERN = /<(?:script|iframe|object|embed|svg)\b/i;
const ARBITRARY_HTML_TAG_PATTERN = /<\/?[a-z][a-z0-9-]*\b[^>]*>/i;
const EMAIL_ADDRESS_PATTERN = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

/**
 * Validates pre-drafted broker/RM discrepancy emails against OWASP data-exfiltration
 * safeguards (ARCHITECTURE.md §7.3): blocks all external URLs, tracking images, and HTML tags.
 */
export function validateEmailDraftPolicy(draft: Pick<EmailDraft, "recipients" | "subject" | "body_markdown">): EmailPolicyValidationResult {
  const violations: string[] = [];

  const nonEmptyRecipients = (draft.recipients ?? []).map((r) => r.trim()).filter(Boolean);
  if (nonEmptyRecipients.length === 0) {
    violations.push("At least one recipient email address is required.");
  } else if (nonEmptyRecipients.some((r) => !EMAIL_ADDRESS_PATTERN.test(r))) {
    violations.push("All recipient entries must be valid email addresses.");
  }
  if (!draft.subject || draft.subject.trim() === "") {
    violations.push("Email subject must not be empty.");
  }
  if (!draft.body_markdown || draft.body_markdown.trim() === "") {
    violations.push("Email body must not be empty.");
  }

  const combined = `${draft.subject}\n${draft.body_markdown}`;

  if (EXTERNAL_URL_PATTERN.test(combined)) {
    violations.push("External URLs (http/https/ftp/protocol-relative) are blocked in query emails.");
  }
  if (MARKDOWN_IMAGE_PATTERN.test(combined) || HTML_IMG_TAG_PATTERN.test(combined)) {
    violations.push("Embedded or tracking images are blocked in query emails.");
  }
  if (TRACKING_URI_PATTERN.test(combined)) {
    violations.push("Unsafe URI schemes (data:image, cid:, javascript:) are blocked.");
  }
  if (DANGEROUS_HTML_PATTERN.test(combined)) {
    violations.push("Active HTML tags (<script>, <iframe>, <svg>) are blocked.");
  } else if (ARBITRARY_HTML_TAG_PATTERN.test(combined) && !HTML_IMG_TAG_PATTERN.test(combined)) {
    violations.push("Raw HTML tags are blocked in query emails; use plain text or Markdown.");
  }

  return {
    valid: violations.length === 0,
    violations,
  };
}
