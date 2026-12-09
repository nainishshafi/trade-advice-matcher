"use client";

import React, { useCallback, useEffect, useState } from "react";
import { normalizeTelemetry } from "@/lib/evals";
import type { EvalTelemetrySummary } from "@/lib/types";

export default function EvalsTelemetryPage() {
  const [telemetry, setTelemetry] = useState<EvalTelemetrySummary | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const loadTelemetry = useCallback(async (signal?: AbortSignal) => {
    setLoading(true);
    setError(null);
    try {
      const res = await fetch("/api/proxy/evals/telemetry", {
        cache: "no-store",
        signal,
      });
      if (!res.ok) throw new Error(`Failed to load eval telemetry (${res.status})`);
      const raw = (await res.json()) as Record<string, unknown>;
      if (signal?.aborted) return;
      setTelemetry(normalizeTelemetry(raw));
    } catch (err) {
      if (err instanceof Error && err.name === "AbortError") return;
      setError(err instanceof Error ? err.message : "Failed to load eval telemetry.");
    } finally {
      if (!signal?.aborted) {
        setLoading(false);
      }
    }
  }, []);

  useEffect(() => {
    const controller = new AbortController();
    void loadTelemetry(controller.signal);
    return () => {
      controller.abort();
    };
  }, [loadTelemetry]);

  const totalMissingCitations =
    telemetry?.metrics.reduce((sum, m) => sum + m.tasks_missing_citation, 0) ?? 0;
  const totalIgnoringCitations =
    telemetry?.metrics.reduce((sum, m) => sum + m.tasks_ignoring_citation, 0) ?? 0;
  const maxResidualPii =
    telemetry?.metrics.reduce((max, m) => Math.max(max, m.residual_pii_rate), 0) ?? 0;

  return (
    <div style={{ display: "flex", flexDirection: "column", gap: "16px" }}>
      <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center" }}>
        <div>
          <h1 style={{ margin: 0, fontSize: "20px", fontWeight: 700 }}>
            Eval &amp; Telemetry Dashboard
          </h1>
          <p style={{ margin: "4px 0 0 0", fontSize: "13px", color: "#475569" }}>
            Citation grounding, retry token ratio, ECE drift, Wilson CIs, McNemar gating, and template quarantine status.
          </p>
        </div>
        <button
          type="button"
          onClick={() => void loadTelemetry()}
          style={{ padding: "6px 12px", borderRadius: "6px", border: "1px solid #cbd5e1", backgroundColor: "#ffffff", fontSize: "13px", cursor: "pointer" }}
        >
          Refresh
        </button>
      </div>

      {error && (
        <div role="alert" style={{ padding: "10px 14px", borderRadius: "6px", backgroundColor: "#fef2f2", border: "1px solid #fecaca", color: "#991b1b", fontSize: "13px" }}>
          {error}
        </div>
      )}

      {loading || !telemetry ? (
        <div style={{ padding: "24px", backgroundColor: "#ffffff", borderRadius: "8px", border: "1px solid #cbd5e1" }}>
          Loading eval telemetry...
        </div>
      ) : (
        <>
          <div style={{ display: "grid", gridTemplateColumns: "repeat(auto-fit, minmax(220px, 1fr))", gap: "12px" }}>
            <div style={{ padding: "14px", borderRadius: "8px", backgroundColor: "#ffffff", border: "1px solid #cbd5e1" }}>
              <div style={{ fontSize: "12px", color: "#64748b" }}>tasks_missing_citation</div>
              <div style={{ fontSize: "24px", fontWeight: 700, color: totalMissingCitations > 0 ? "#dc2626" : "#15803d" }}>
                {totalMissingCitations}
              </div>
            </div>

            <div style={{ padding: "14px", borderRadius: "8px", backgroundColor: "#ffffff", border: "1px solid #cbd5e1" }}>
              <div style={{ fontSize: "12px", color: "#64748b" }}>tasks_ignoring_citation</div>
              <div style={{ fontSize: "24px", fontWeight: 700, color: totalIgnoringCitations > 0 ? "#dc2626" : "#15803d" }}>
                {totalIgnoringCitations}
              </div>
            </div>

            <div style={{ padding: "14px", borderRadius: "8px", backgroundColor: "#ffffff", border: "1px solid #cbd5e1" }}>
              <div style={{ fontSize: "12px", color: "#64748b" }}>retry_token_ratio</div>
              <div style={{ fontSize: "24px", fontWeight: 700, color: telemetry.retry_token_ratio > 0.05 ? "#d97706" : "#15803d" }}>
                {(telemetry.retry_token_ratio * 100).toFixed(2)}%
              </div>
            </div>

            <div style={{ padding: "14px", borderRadius: "8px", backgroundColor: "#ffffff", border: "1px solid #cbd5e1" }}>
              <div style={{ fontSize: "12px", color: "#64748b" }}>Residual PII Rate (Hard Gate 0.0%)</div>
              <div style={{ fontSize: "24px", fontWeight: 700, color: maxResidualPii > 0 ? "#dc2626" : "#15803d" }}>
                {(maxResidualPii * 100).toFixed(2)}%
              </div>
            </div>
          </div>

          <section style={{ backgroundColor: "#ffffff", border: "1px solid #cbd5e1", borderRadius: "8px", padding: "14px" }}>
            <h2 style={{ margin: "0 0 10px 0", fontSize: "15px", fontWeight: 700 }}>
              Template Quarantine &amp; 20-Trade Burn-In Status
            </h2>
            {telemetry.quarantined_templates.length === 0 ? (
              <p style={{ margin: 0, fontSize: "13px", color: "#475569" }}>All templates active with zero quarantine flags.</p>
            ) : (
              <table style={{ width: "100%", borderCollapse: "collapse", fontSize: "13px" }}>
                <thead>
                  <tr style={{ textAlign: "left", borderBottom: "1px solid #e2e8f0", color: "#475569" }}>
                    <th style={{ padding: "6px" }}>Issuer Template</th>
                    <th style={{ padding: "6px" }}>Status</th>
                    <th style={{ padding: "6px" }}>Burn-In Remaining</th>
                    <th style={{ padding: "6px" }}>Rolling Error Rate (20 trades)</th>
                  </tr>
                </thead>
                <tbody>
                  {telemetry.quarantined_templates.map((qt) => (
                    <tr key={qt.issuer_template_id} style={{ borderBottom: "1px solid #f1f5f9" }}>
                      <td style={{ padding: "6px", fontFamily: "monospace", fontWeight: 600 }}>{qt.issuer_template_id}</td>
                      <td style={{ padding: "6px", fontWeight: 700, color: qt.quarantine_status === "QUARANTINED" ? "#dc2626" : "#d97706" }}>
                        {qt.quarantine_status}
                      </td>
                      <td style={{ padding: "6px" }}>{qt.burn_in_remaining} / 20</td>
                      <td style={{ padding: "6px" }}>{(qt.rolling_error_rate * 100).toFixed(1)}%</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
          </section>

          <section style={{ backgroundColor: "#ffffff", border: "1px solid #cbd5e1", borderRadius: "8px", padding: "14px" }}>
            <h2 style={{ margin: "0 0 10px 0", fontSize: "15px", fontWeight: 700 }}>
              Stratified Eval Run Metrics (Wilson CI &amp; McNemar)
            </h2>
            <table style={{ width: "100%", borderCollapse: "collapse", fontSize: "12px" }}>
              <thead>
                <tr style={{ textAlign: "left", borderBottom: "1px solid #e2e8f0", color: "#475569" }}>
                  <th style={{ padding: "6px" }}>Template</th>
                  <th style={{ padding: "6px" }}>Mode</th>
                  <th style={{ padding: "6px" }}>Model</th>
                  <th style={{ padding: "6px" }}>Critical EM</th>
                  <th style={{ padding: "6px" }}>95% Wilson CI</th>
                  <th style={{ padding: "6px" }}>Spatial IoU</th>
                  <th style={{ padding: "6px" }}>ECE</th>
                  <th style={{ padding: "6px" }}>McNemar p</th>
                </tr>
              </thead>
              <tbody>
                {telemetry.metrics.map((m) => (
                  <tr key={m.id} style={{ borderBottom: "1px solid #f1f5f9" }}>
                    <td style={{ padding: "6px", fontFamily: "monospace" }}>{m.issuer_template_id}</td>
                    <td style={{ padding: "6px" }}>{m.run_mode}</td>
                    <td style={{ padding: "6px" }}>{m.model_id} ({m.model_version})</td>
                    <td style={{ padding: "6px", fontWeight: 700 }}>{(m.critical_field_em * 100).toFixed(1)}%</td>
                    <td style={{ padding: "6px", fontFamily: "monospace" }}>
                      {m.wilson_ci_low !== null && m.wilson_ci_high !== null
                        ? `[${(m.wilson_ci_low * 100).toFixed(1)}%, ${(m.wilson_ci_high * 100).toFixed(1)}%]`
                        : "-"}
                    </td>
                    <td style={{ padding: "6px" }}>{(m.spatial_iou_pass_rate * 100).toFixed(1)}%</td>
                    <td style={{ padding: "6px", color: (m.ece_score ?? 0) > 0.03 ? "#dc2626" : "#15803d" }}>
                      {m.ece_score !== null ? m.ece_score.toFixed(4) : "-"}
                    </td>
                    <td style={{ padding: "6px" }}>
                      {m.mcnemar_p_value !== null ? m.mcnemar_p_value.toFixed(4) : "-"}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </section>
        </>
      )}
    </div>
  );
}
