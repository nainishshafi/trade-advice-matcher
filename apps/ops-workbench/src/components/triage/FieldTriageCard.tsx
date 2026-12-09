"use client";

import React, { useState } from "react";
import type {
  FieldCitation,
  MakerOverrideInput,
  NormalizedBbox,
  ReasonCode,
  TriagedField,
  TriageSeverity,
} from "@/lib/types";

const REASON_CODES: Array<{ value: ReasonCode; label: string }> = [
  { value: "OCR_ERROR", label: "OCR Error" },
  { value: "LAYOUT_MISINTERPRETATION", label: "Layout Misinterpretation" },
  { value: "BROKER_AMENDMENT", label: "Broker Amendment" },
  { value: "BLOTTER_STALE", label: "Blotter Stale" },
];

const SEVERITY_STYLES: Record<
  TriageSeverity,
  { bg: string; border: string; badgeBg: string; badgeText: string }
> = {
  RED: { bg: "#fef2f2", border: "#fca5a5", badgeBg: "#dc2626", badgeText: "#ffffff" },
  AMBER: { bg: "#fffbeb", border: "#fcd34d", badgeBg: "#d97706", badgeText: "#ffffff" },
  GREEN: { bg: "#f0fdf4", border: "#bbf7d0", badgeBg: "#16a34a", badgeText: "#ffffff" },
};

export interface FieldTriageCardProps {
  field: TriagedField;
  isSelected: boolean;
  pendingOverride?: MakerOverrideInput;
  drawnBbox?: NormalizedBbox | null;
  readOnly?: boolean;
  onSelectCitation: (citation: FieldCitation | null, fieldName: string) => void;
  onSaveOverride?: (override: MakerOverrideInput) => void;
}

/**
 * Displays a single canonical trade field with its Green/Amber/Red triage badge,
 * inline Checker-to-Maker historical warnings (FR-7.4), and Maker override editor (FR-6.3).
 */
export function FieldTriageCard({
  field,
  isSelected,
  pendingOverride,
  drawnBbox,
  readOnly = false,
  onSelectCitation,
  onSaveOverride,
}: FieldTriageCardProps) {
  const [editing, setEditing] = useState(false);
  const [correctedValue, setCorrectedValue] = useState(
    pendingOverride?.corrected_value ?? field.displayValue,
  );
  const [reasonCode, setReasonCode] = useState<ReasonCode>(
    pendingOverride?.reason_code ?? "OCR_ERROR",
  );

  const style = SEVERITY_STYLES[field.severity];

  const handleSave = (e: React.FormEvent) => {
    e.preventDefault();
    if (!onSaveOverride) return;
    onSaveOverride({
      field_name: field.fieldName,
      original_value: field.displayValue,
      corrected_value: correctedValue.trim(),
      user_corrected_bbox: drawnBbox ?? pendingOverride?.user_corrected_bbox ?? null,
      reason_code: reasonCode,
      amber_field: field.severity === "AMBER",
    });
    setEditing(false);
  };

  return (
    <div
      data-testid={`field-card-${field.fieldName}`}
      data-severity={field.severity}
      style={{
        padding: "10px 12px",
        borderRadius: "8px",
        border: isSelected ? "2px solid #2563eb" : `1px solid ${style.border}`,
        backgroundColor: style.bg,
        display: "flex",
        flexDirection: "column",
        gap: "6px",
      }}
    >
      <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", gap: "8px" }}>
        <button
          type="button"
          onClick={() => onSelectCitation(field.citation, field.fieldName)}
          style={{
            background: "none",
            border: "none",
            padding: 0,
            textAlign: "left",
            cursor: "pointer",
            fontWeight: 700,
            fontSize: "13px",
            color: "#0f172a",
          }}
        >
          {field.fieldName}
        </button>

        <div style={{ display: "flex", alignItems: "center", gap: "6px" }}>
          {field.citation && (
            <span style={{ fontSize: "11px", color: "#475569" }}>
              p.{field.citation.page_number} · {(field.citation.confidence_score * 100).toFixed(0)}%
            </span>
          )}
          <span
            style={{
              fontSize: "11px",
              fontWeight: 700,
              padding: "2px 8px",
              borderRadius: "9999px",
              backgroundColor: style.badgeBg,
              color: style.badgeText,
            }}
          >
            {field.severity}
          </span>
        </div>
      </div>

      <div style={{ fontSize: "13px", color: "#1e293b", fontFamily: "monospace" }}>
        {pendingOverride ? (
          <span>
            <s style={{ color: "#94a3b8", marginRight: "6px" }}>{field.displayValue}</s>
            <strong style={{ color: "#15803d" }}>{pendingOverride.corrected_value}</strong>{" "}
            <span style={{ fontSize: "11px", color: "#475569" }}>
              ({pendingOverride.reason_code})
            </span>
          </span>
        ) : (
          field.displayValue
        )}
      </div>

      {/* Inline Checker-to-Maker historical warnings (FR-7.4, SP5-03) */}
      {field.warnings.map((w, idx) => (
        <div
          key={`${w.field_name}-warn-${idx}`}
          role="note"
          style={{
            padding: "6px 8px",
            borderRadius: "6px",
            backgroundColor: "#fef3c7",
            border: "1px solid #f59e0b",
            color: "#92400e",
            fontSize: "12px",
          }}
        >
          <strong>Maker Warning ({w.error_count_7d}x in 7d):</strong> {w.guidance_text}{" "}
          <span style={{ opacity: 0.85 }}>[Last reject: {w.last_rejection_reason}]</span>
        </div>
      ))}

      {/* Guard / T24 discrepancy details */}
      {field.failedChecks.map((chk) => (
        <div
          key={chk.id}
          style={{
            fontSize: "12px",
            color: "#991b1b",
            backgroundColor: "#fee2e2",
            padding: "5px 8px",
            borderRadius: "4px",
          }}
        >
          <strong>{chk.rule_id}</strong> ({chk.check_category}):{" "}
          {chk.discrepancy_detail?.message ??
            `Expected ${chk.discrepancy_detail?.expected ?? "?"} vs Actual ${chk.discrepancy_detail?.actual ?? "?"}`}
        </div>
      ))}

      {!field.citation && (
        <div style={{ fontSize: "12px", color: "#991b1b" }}>
          Missing PDF citation (`MISSING`). Manual verification required.
        </div>
      )}

      {field.citation?.citation_status === "BAD_CITATION" && (
        <div style={{ fontSize: "12px", color: "#991b1b" }}>
          Citation verification failed (`BAD_CITATION`): extracted value does not match verbatim PDF span.
        </div>
      )}

      {!readOnly && onSaveOverride && (
        <div>
          {!editing ? (
            <button
              type="button"
              onClick={() => {
                onSelectCitation(field.citation, field.fieldName);
                setCorrectedValue(pendingOverride?.corrected_value ?? field.displayValue);
                setReasonCode(pendingOverride?.reason_code ?? "OCR_ERROR");
                setEditing(true);
              }}
              style={{
                fontSize: "12px",
                padding: "3px 8px",
                borderRadius: "4px",
                border: "1px solid #cbd5e1",
                backgroundColor: "#ffffff",
                cursor: "pointer",
              }}
            >
              {pendingOverride ? "Edit Override" : "Override Value"}
            </button>
          ) : (
            <form
              onSubmit={handleSave}
              style={{
                display: "flex",
                flexDirection: "column",
                gap: "6px",
                marginTop: "4px",
                padding: "8px",
                backgroundColor: "#ffffff",
                borderRadius: "6px",
                border: "1px solid #cbd5e1",
              }}
            >
              <label style={{ fontSize: "12px", fontWeight: 600 }}>
                Corrected Value
                <input
                  type="text"
                  value={correctedValue}
                  onChange={(e) => setCorrectedValue(e.target.value)}
                  required
                  style={{
                    width: "100%",
                    marginTop: "2px",
                    padding: "5px 8px",
                    border: "1px solid #94a3b8",
                    borderRadius: "4px",
                    fontSize: "13px",
                  }}
                />
              </label>

              <label style={{ fontSize: "12px", fontWeight: 600 }}>
                Reason Code
                <select
                  value={reasonCode}
                  onChange={(e) => setReasonCode(e.target.value as ReasonCode)}
                  style={{
                    width: "100%",
                    marginTop: "2px",
                    padding: "5px 8px",
                    border: "1px solid #94a3b8",
                    borderRadius: "4px",
                    fontSize: "13px",
                  }}
                >
                  {REASON_CODES.map((rc) => (
                    <option key={rc.value} value={rc.value}>
                      {rc.label}
                    </option>
                  ))}
                </select>
              </label>

              {drawnBbox && (
                <div style={{ fontSize: "11px", color: "#15803d" }}>
                  Attached user-drawn bbox: [{drawnBbox.join(", ")}]
                </div>
              )}

              <div style={{ display: "flex", gap: "8px" }}>
                <button
                  type="submit"
                  style={{
                    padding: "4px 10px",
                    borderRadius: "4px",
                    backgroundColor: "#1d4ed8",
                    color: "#ffffff",
                    border: "none",
                    fontSize: "12px",
                    fontWeight: 600,
                    cursor: "pointer",
                  }}
                >
                  Save Override
                </button>
                <button
                  type="button"
                  onClick={() => setEditing(false)}
                  style={{
                    padding: "4px 10px",
                    borderRadius: "4px",
                    backgroundColor: "#f1f5f9",
                    border: "1px solid #cbd5e1",
                    fontSize: "12px",
                    cursor: "pointer",
                  }}
                >
                  Cancel
                </button>
              </div>
            </form>
          )}
        </div>
      )}
    </div>
  );
}
