import type {
  InstrumentType,
  IssuerTemplateProfile,
  MappingRule,
  QuarantineStatus,
  TemplateProfileStatus,
  ToleranceProfile,
} from "@/lib/types";

export const DEFAULT_TOLERANCE: ToleranceProfile = {
  default_confidence_threshold: 0.9,
  per_field_confidence_thresholds: {},
  numeric_tolerance_bps: 1,
  allow_auto_stage: true,
};

function normalizeTolerance(raw: Record<string, unknown>): ToleranceProfile {
  const src = (raw.tolerance_profile ?? raw.toleranceProfile) as Record<string, unknown> | undefined;
  const thresholds = (raw.confidenceThresholds ??
    src?.per_field_confidence_thresholds ??
    {}) as Record<string, unknown>;

  const perField: Record<string, number> = {};
  for (const [k, v] of Object.entries(thresholds)) {
    if (k !== "default" && typeof v === "number" && Number.isFinite(v)) {
      perField[k] = v;
    }
  }

  const defaultThresh =
    typeof src?.default_confidence_threshold === "number"
      ? src.default_confidence_threshold
      : typeof thresholds.default === "number"
        ? thresholds.default
        : DEFAULT_TOLERANCE.default_confidence_threshold;

  return {
    default_confidence_threshold: defaultThresh,
    per_field_confidence_thresholds: perField,
    numeric_tolerance_bps:
      typeof src?.numeric_tolerance_bps === "number"
        ? src.numeric_tolerance_bps
        : DEFAULT_TOLERANCE.numeric_tolerance_bps,
    allow_auto_stage:
      typeof src?.allow_auto_stage === "boolean"
        ? src.allow_auto_stage
        : DEFAULT_TOLERANCE.allow_auto_stage,
  };
}

function normalizeMappingRules(raw: Record<string, unknown>): MappingRule[] {
  const candidate = raw.mapping_rules ?? raw.mappingRules;
  if (Array.isArray(candidate)) {
    return candidate.map((r: Record<string, unknown>, idx) => ({
      id: String(r.id ?? `rule-${idx + 1}`),
      source_label: String(r.source_label ?? r.sourceLabel ?? ""),
      target_canonical_field: String(r.target_canonical_field ?? r.targetCanonicalField ?? ""),
      transform_expression: String(r.transform_expression ?? r.transformExpression ?? "trim()"),
      required: Boolean(r.required ?? true),
    }));
  }
  if (candidate && typeof candidate === "object") {
    return Object.entries(candidate as Record<string, Record<string, unknown>>).map(([label, r], idx) => ({
      id: String(r?.id ?? `rule-${idx + 1}`),
      source_label: label,
      target_canonical_field: String(r?.target_canonical_field ?? r?.targetCanonicalField ?? ""),
      transform_expression: String(r?.transform_expression ?? r?.transformExpression ?? "trim()"),
      required: Boolean(r?.required ?? true),
    }));
  }
  return [];
}

/**
 * Normalizes both camelCase Core API TemplateProfileDto and snake_case IssuerTemplateProfile.
 */
export function normalizeTemplateProfile(raw: unknown): IssuerTemplateProfile {
  const obj = (raw && typeof raw === "object" ? raw : {}) as Record<string, unknown>;
  return {
    id: String(obj.id ?? ""),
    issuer_template_id: String(obj.issuer_template_id ?? obj.issuerTemplateId ?? ""),
    version: Number(obj.version ?? 1),
    instrument_type: (obj.instrument_type ?? obj.instrumentType ?? "STRUCTURED_NOTE") as InstrumentType,
    sub_product_type: (obj.sub_product_type ?? obj.subProductType ?? null) as string | null,
    mapping_rules: normalizeMappingRules(obj),
    tolerance_profile: normalizeTolerance(obj),
    status: (obj.status ?? "PUBLISHED") as TemplateProfileStatus,
    quarantine_status: (obj.quarantine_status ?? obj.quarantineStatus ?? "ACTIVE") as QuarantineStatus,
    burn_in_remaining: Number(obj.burn_in_remaining ?? obj.burnInRemaining ?? 0),
    approved_by: (obj.approved_by ?? obj.approvedBy ?? null) as string | null,
    created_at: String(obj.created_at ?? obj.createdAt ?? ""),
  };
}
