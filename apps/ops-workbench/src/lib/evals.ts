import type { EvalRunMetric, EvalTelemetrySummary } from "./types";

/**
 * Normalizes either core-api's camelCase EvalTelemetrySummaryResponse
 * or snake_case EvalTelemetrySummary into a safe EvalTelemetrySummary.
 */
export function normalizeTelemetry(raw: Record<string, unknown>): EvalTelemetrySummary {
  if (Array.isArray(raw.metrics)) {
    return {
      metrics: raw.metrics as EvalRunMetric[],
      retry_token_ratio: typeof raw.retry_token_ratio === "number" ? raw.retry_token_ratio : 0,
      quarantined_templates: Array.isArray(raw.quarantined_templates)
        ? (raw.quarantined_templates as EvalTelemetrySummary["quarantined_templates"])
        : [],
    };
  }

  const runs = Array.isArray(raw.runs) ? (raw.runs as Array<Record<string, unknown>>) : [];
  const metrics: EvalRunMetric[] = runs.map((r) => ({
    id: String(r.id ?? ""),
    run_mode: (r.runMode ?? r.run_mode ?? "OFFLINE_CI") as EvalRunMetric["run_mode"],
    issuer_template_id: String(r.issuerTemplateId ?? r.issuer_template_id ?? "-"),
    model_id: String(r.modelId ?? r.model_id ?? "-"),
    model_version: String(r.modelVersion ?? r.model_version ?? "-"),
    critical_field_em: Number(r.criticalFieldEm ?? r.critical_field_em ?? 0),
    spatial_iou_pass_rate: Number(r.spatialIouPassRate ?? r.spatial_iou_pass_rate ?? 0),
    tasks_missing_citation: Number(r.tasksMissingCitation ?? r.tasks_missing_citation ?? 0),
    tasks_ignoring_citation: Number(r.tasksIgnoringCitation ?? r.tasks_ignoring_citation ?? 0),
    ece_score: r.eceScore != null ? Number(r.eceScore) : (r.ece_score != null ? Number(r.ece_score) : null),
    residual_pii_rate: Number(r.residualPiiRate ?? r.residual_pii_rate ?? 0),
    wilson_ci_low: r.wilsonCiLow != null ? Number(r.wilsonCiLow) : (r.wilson_ci_low != null ? Number(r.wilson_ci_low) : null),
    wilson_ci_high: r.wilsonCiHigh != null ? Number(r.wilsonCiHigh) : (r.wilson_ci_high != null ? Number(r.wilson_ci_high) : null),
    mcnemar_p_value: r.mcnemarPValue != null ? Number(r.mcnemarPValue) : (r.mcnemar_p_value != null ? Number(r.mcnemar_p_value) : null),
    created_at: String(r.createdAt ?? r.created_at ?? ""),
  }));

  return {
    metrics,
    retry_token_ratio: typeof raw.retry_token_ratio === "number" ? raw.retry_token_ratio : 0,
    quarantined_templates: Array.isArray(raw.quarantined_templates)
      ? (raw.quarantined_templates as EvalTelemetrySummary["quarantined_templates"])
      : [],
  };
}
