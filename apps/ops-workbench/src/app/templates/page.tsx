"use client";

import React, { useCallback, useEffect, useRef, useState } from "react";
import { DryRunDiffTable } from "@/components/templates/DryRunDiffTable";
import { MappingRuleBuilder } from "@/components/templates/MappingRuleBuilder";
import { DEFAULT_TOLERANCE, normalizeTemplateProfile } from "@/lib/templates";
import type { DryRunDiffRow, IssuerTemplateProfile, MappingRule, ToleranceProfile } from "@/lib/types";

function clampConfidence(value: number): number {
  if (!Number.isFinite(value)) return DEFAULT_TOLERANCE.default_confidence_threshold;
  return Math.min(1, Math.max(0, value));
}

function clampBps(value: number): number {
  if (!Number.isFinite(value)) return 0;
  return Math.max(0, Math.round(value));
}

function buildPublishPayload(
  template: IssuerTemplateProfile,
  rules: MappingRule[],
  tolerance: ToleranceProfile,
) {
  const mappingRules: Record<string, unknown> = {};
  for (const rule of rules) {
    const key = rule.source_label.trim() || rule.id;
    mappingRules[key] = {
      target_canonical_field: rule.target_canonical_field,
      transform_expression: rule.transform_expression,
      required: rule.required,
    };
  }

  const confidenceThresholds: Record<string, number> = {
    default: clampConfidence(tolerance.default_confidence_threshold),
  };
  for (const [field, threshold] of Object.entries(tolerance.per_field_confidence_thresholds)) {
    confidenceThresholds[field] = clampConfidence(threshold);
  }

  return {
    instrumentType: template.instrument_type,
    subProductType: template.sub_product_type,
    mappingRules,
    confidenceThresholds,
  };
}

export default function TemplatesPage() {
  const [templates, setTemplates] = useState<IssuerTemplateProfile[]>([]);
  const [selectedId, setSelectedId] = useState<string>("");
  const [mappingRules, setMappingRules] = useState<MappingRule[]>([]);
  const [tolerance, setTolerance] = useState<ToleranceProfile>(DEFAULT_TOLERANCE);
  const [dryRunRows, setDryRunRows] = useState<DryRunDiffRow[]>([]);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const selectedIdRef = useRef<string>("");
  selectedIdRef.current = selectedId;

  const selectedTemplate = templates.find((t) => t.id === selectedId) ?? null;

  const syncEditorFromTemplate = useCallback((tpl: IssuerTemplateProfile) => {
    setSelectedId(tpl.id);
    setMappingRules(tpl.mapping_rules);
    setTolerance(tpl.tolerance_profile);
  }, []);

  const loadTemplates = useCallback(
    async (signal?: AbortSignal, syncSelected = false) => {
      setLoading(true);
      setError(null);
      try {
        const res = await fetch("/api/proxy/templates", {
          cache: "no-store",
          signal,
        });
        if (!res.ok) throw new Error(`Failed to load templates (${res.status})`);
        const rawList = await res.json();
        if (signal?.aborted) return;
        const list = Array.isArray(rawList) ? rawList.map(normalizeTemplateProfile) : [];
        setTemplates(list);

        const currentSelected = selectedIdRef.current
          ? list.find((t) => t.id === selectedIdRef.current)
          : undefined;
        const target = currentSelected ?? list[0];
        if (target && (!selectedIdRef.current || syncSelected)) {
          syncEditorFromTemplate(target);
        }
      } catch (err) {
        if (err instanceof Error && err.name === "AbortError") return;
        setError(err instanceof Error ? err.message : "Failed to load templates.");
      } finally {
        if (!signal?.aborted) {
          setLoading(false);
        }
      }
    },
    [syncEditorFromTemplate],
  );

  useEffect(() => {
    const controller = new AbortController();
    void loadTemplates(controller.signal);
    return () => {
      controller.abort();
    };
  }, [loadTemplates]);

  const handleSelectTemplate = (id: string) => {
    setSelectedId(id);
    const tpl = templates.find((t) => t.id === id);
    if (tpl) {
      setMappingRules(tpl.mapping_rules);
      setTolerance(tpl.tolerance_profile);
      setDryRunRows([]);
    }
  };

  const runTemplateAction = async (
    endpoint: string,
    method: "PUT" | "POST",
    body: unknown,
    successText: string,
  ) => {
    if (!selectedTemplate) return;
    setBusy(true);
    setError(null);
    setMessage(null);
    try {
      const res = await fetch(
        `/api/proxy/templates/${encodeURIComponent(selectedTemplate.issuer_template_id)}${endpoint}`,
        {
          method,
          headers: { "Content-Type": "application/json" },
          body: body ? JSON.stringify(body) : undefined,
        },
      );
      if (!res.ok) throw new Error(`Template action failed (${res.status})`);
      if (endpoint === "/dry-run") {
        const raw = (await res.json()) as DryRunDiffRow[] | { valid?: boolean; ruleCount?: number; fieldThresholdCount?: number; warnings?: string[] };
        if (Array.isArray(raw)) {
          setDryRunRows(raw);
          setMessage(successText);
        } else {
          setDryRunRows([]);
          const warnText = raw.warnings?.length ? ` Warnings: ${raw.warnings.join("; ")}` : "";
          setMessage(`${successText} (valid=${String(raw.valid ?? true)}, rules=${raw.ruleCount ?? 0}, thresholds=${raw.fieldThresholdCount ?? 0}${warnText})`);
        }
      } else {
        await loadTemplates(undefined, true);
        setMessage(successText);
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : "Template operation failed.");
    } finally {
      setBusy(false);
    }
  };

  return (
    <div style={{ display: "flex", flexDirection: "column", gap: "16px" }}>
      <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", flexWrap: "wrap", gap: "12px" }}>
        <div>
          <h1 style={{ margin: 0, fontSize: "20px", fontWeight: 700 }}>
            Template &amp; Tolerance Management
          </h1>
          <p style={{ margin: "4px 0 0 0", fontSize: "13px", color: "#475569" }}>
            Workflow: Draft &rarr; Golden Sample Dry-Run &rarr; 4-Eyes Admin Publish / Versioned Rollback.
          </p>
        </div>

        <select
          aria-label="Select Issuer Template"
          value={selectedId}
          onChange={(e) => handleSelectTemplate(e.target.value)}
          style={{ padding: "7px 12px", borderRadius: "6px", border: "1px solid #cbd5e1", fontSize: "13px" }}
        >
          {templates.map((tpl) => (
            <option key={tpl.id} value={tpl.id}>
              {tpl.issuer_template_id} (v{tpl.version} · {tpl.status} · {tpl.quarantine_status})
            </option>
          ))}
        </select>
      </div>

      {error && (
        <div role="alert" style={{ padding: "10px 14px", borderRadius: "6px", backgroundColor: "#fef2f2", border: "1px solid #fecaca", color: "#991b1b", fontSize: "13px" }}>
          {error}
        </div>
      )}
      {message && (
        <div role="status" style={{ padding: "10px 14px", borderRadius: "6px", backgroundColor: "#f0fdf4", border: "1px solid #bbf7d0", color: "#166534", fontSize: "13px" }}>
          {message}
        </div>
      )}

      {loading ? (
        <div style={{ padding: "24px", backgroundColor: "#ffffff", borderRadius: "8px", border: "1px solid #cbd5e1" }}>
          Loading template profiles...
        </div>
      ) : (
        <>
          {selectedTemplate && (
            <section
              style={{
                backgroundColor: "#ffffff",
                border: "1px solid #cbd5e1",
                borderRadius: "8px",
                padding: "12px 16px",
                display: "flex",
                justifyContent: "space-between",
                alignItems: "center",
                flexWrap: "wrap",
                gap: "12px",
              }}
            >
              <div style={{ fontSize: "13px" }}>
                <strong>{selectedTemplate.issuer_template_id}</strong> · Version{" "}
                <code>v{selectedTemplate.version}</code> · Quarantine:{" "}
                <strong
                  style={{
                    color:
                      selectedTemplate.quarantine_status === "ACTIVE"
                        ? "#15803d"
                        : selectedTemplate.quarantine_status === "BURN_IN"
                          ? "#d97706"
                          : "#dc2626",
                  }}
                >
                  {selectedTemplate.quarantine_status}
                </strong>
                {selectedTemplate.burn_in_remaining > 0 &&
                  ` (${selectedTemplate.burn_in_remaining} burn-in trades remaining)`}
              </div>

              <div style={{ display: "flex", gap: "8px", flexWrap: "wrap" }}>
                <button
                  type="button"
                  disabled={busy}
                  onClick={() =>
                    void runTemplateAction(
                      "",
                      "PUT",
                      buildPublishPayload(selectedTemplate, mappingRules, tolerance),
                      "Draft saved.",
                    )
                  }
                  style={{ padding: "6px 12px", borderRadius: "6px", border: "1px solid #cbd5e1", backgroundColor: "#ffffff", fontSize: "12px", fontWeight: 600, cursor: "pointer" }}
                >
                  Save Draft
                </button>
                <button
                  type="button"
                  disabled={busy}
                  onClick={() => {
                    const payload = buildPublishPayload(selectedTemplate, mappingRules, tolerance);
                    void runTemplateAction(
                      "/dry-run",
                      "POST",
                      {
                        mappingRules: payload.mappingRules,
                        confidenceThresholds: payload.confidenceThresholds,
                      },
                      "Golden Sample dry-run completed.",
                    );
                  }}
                  style={{ padding: "6px 12px", borderRadius: "6px", border: "1px solid #2563eb", backgroundColor: "#eff6ff", color: "#1d4ed8", fontSize: "12px", fontWeight: 600, cursor: "pointer" }}
                >
                  Run Golden Sample Dry-Run
                </button>
                <button
                  type="button"
                  disabled={busy}
                  onClick={() =>
                    void runTemplateAction(
                      "/publish",
                      "POST",
                      buildPublishPayload(selectedTemplate, mappingRules, tolerance),
                      "Template published via 4-Eyes approval.",
                    )
                  }
                  style={{ padding: "6px 12px", borderRadius: "6px", border: "none", backgroundColor: "#15803d", color: "#ffffff", fontSize: "12px", fontWeight: 600, cursor: "pointer" }}
                >
                  4-Eyes Publish
                </button>
                <button
                  type="button"
                  disabled={busy}
                  onClick={() =>
                    void runTemplateAction(
                      `/rollback/${selectedTemplate.version}`,
                      "POST",
                      {},
                      "Template rolled back to previous version.",
                    )
                  }
                  style={{ padding: "6px 12px", borderRadius: "6px", border: "1px solid #fca5a5", backgroundColor: "#fef2f2", color: "#991b1b", fontSize: "12px", fontWeight: 600, cursor: "pointer" }}
                >
                  Rollback
                </button>
              </div>
            </section>
          )}

          <section
            aria-label="Product Tolerance Profile"
            style={{
              backgroundColor: "#ffffff",
              border: "1px solid #cbd5e1",
              borderRadius: "8px",
              padding: "12px 16px",
              display: "grid",
              gridTemplateColumns: "repeat(auto-fit, minmax(220px, 1fr))",
              gap: "12px",
            }}
          >
            <label style={{ fontSize: "12px", fontWeight: 600 }}>
              Default Confidence Threshold (0..1)
              <input
                type="number"
                step="0.01"
                min="0"
                max="1"
                value={tolerance.default_confidence_threshold}
                onChange={(e) =>
                  setTolerance({
                    ...tolerance,
                    default_confidence_threshold: clampConfidence(Number(e.target.value)),
                  })
                }
                style={{ width: "100%", marginTop: "4px", padding: "5px 8px", border: "1px solid #cbd5e1", borderRadius: "4px" }}
              />
            </label>

            <label style={{ fontSize: "12px", fontWeight: 600 }}>
              Numeric Tolerance (bps)
              <input
                type="number"
                min="0"
                value={tolerance.numeric_tolerance_bps}
                onChange={(e) =>
                  setTolerance({
                    ...tolerance,
                    numeric_tolerance_bps: clampBps(Number(e.target.value)),
                  })
                }
                style={{ width: "100%", marginTop: "4px", padding: "5px 8px", border: "1px solid #cbd5e1", borderRadius: "4px" }}
              />
            </label>

            <label style={{ display: "flex", alignItems: "center", gap: "8px", fontSize: "12px", fontWeight: 600, marginTop: "18px" }}>
              <input
                type="checkbox"
                checked={tolerance.allow_auto_stage}
                onChange={(e) => setTolerance({ ...tolerance, allow_auto_stage: e.target.checked })}
              />
              Allow Auto-Stage (when not quarantined)
            </label>
          </section>

          <MappingRuleBuilder rules={mappingRules} onChange={setMappingRules} />
          <DryRunDiffTable rows={dryRunRows} />
        </>
      )}
    </div>
  );
}
