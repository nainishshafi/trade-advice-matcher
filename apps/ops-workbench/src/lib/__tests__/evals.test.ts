import { describe, expect, it } from "vitest";
import { normalizeTelemetry } from "../evals";

describe("normalizeTelemetry", () => {
  it("normalizes core-api camelCase EvalTelemetrySummaryResponse with runs", () => {
    const result = normalizeTelemetry({
      totalRuns: 1,
      avgCriticalFieldEm: 0.985,
      avgSpatialIouPassRate: 0.99,
      avgResidualPiiRate: 0,
      totalTasksMissingCitation: 2,
      totalTasksIgnoringCitation: 1,
      runs: [
        {
          id: "run-1",
          runMode: "SHADOW",
          issuerTemplateId: "UBS_AUTOCALL_V3",
          modelId: "qwen3.5",
          modelVersion: "4b",
          criticalFieldEm: 0.985,
          spatialIouPassRate: 0.99,
          tasksMissingCitation: 2,
          tasksIgnoringCitation: 1,
          eceScore: 0.012,
          residualPiiRate: 0,
          wilsonCiLow: 0.95,
          wilsonCiHigh: 0.995,
          mcnemarPValue: 0.31,
          createdAt: "2026-12-09T07:00:00Z",
        },
      ],
    });

    expect(result.metrics).toHaveLength(1);
    expect(result.metrics[0]).toMatchObject({
      id: "run-1",
      run_mode: "SHADOW",
      issuer_template_id: "UBS_AUTOCALL_V3",
      model_id: "qwen3.5",
      model_version: "4b",
      critical_field_em: 0.985,
      spatial_iou_pass_rate: 0.99,
      tasks_missing_citation: 2,
      tasks_ignoring_citation: 1,
      ece_score: 0.012,
      residual_pii_rate: 0,
      wilson_ci_low: 0.95,
      wilson_ci_high: 0.995,
      mcnemar_p_value: 0.31,
    });
    expect(result.retry_token_ratio).toBe(0);
    expect(result.quarantined_templates).toEqual([]);
  });

  it("handles empty core-api response without undefined metrics", () => {
    const result = normalizeTelemetry({
      totalRuns: 0,
      runs: [],
    });

    expect(result.metrics).toEqual([]);
    expect(result.metrics.reduce((sum, m) => sum + m.tasks_missing_citation, 0)).toBe(0);
    expect(result.quarantined_templates).toEqual([]);
  });

  it("preserves already snake_case EvalTelemetrySummary payload", () => {
    const result = normalizeTelemetry({
      metrics: [
        {
          id: "run-2",
          run_mode: "OFFLINE_CI",
          issuer_template_id: "GS_SWAP_V1",
          model_id: "qwen3.5",
          model_version: "4b",
          critical_field_em: 1,
          spatial_iou_pass_rate: 1,
          tasks_missing_citation: 0,
          tasks_ignoring_citation: 0,
          ece_score: null,
          residual_pii_rate: 0,
          wilson_ci_low: null,
          wilson_ci_high: null,
          mcnemar_p_value: null,
          created_at: "2026-12-09T07:00:00Z",
        },
      ],
      retry_token_ratio: 0.02,
      quarantined_templates: [],
    });

    expect(result.metrics).toHaveLength(1);
    expect(result.retry_token_ratio).toBe(0.02);
  });
});
