"use client";

import React from "react";
import type { ValidationCheckResult } from "@/lib/types";

export interface T24ReconPanelProps {
  checks: ValidationCheckResult[];
}

/**
 * Renders Deterministic Guard and Temenos T24 Reconciliation results
 * (Blotter Recon, Cash/Collateral, Suitability, SSI Master).
 */
export function T24ReconPanel({ checks }: T24ReconPanelProps) {
  const passedCount = checks.filter((c) => c.passed).length;

  return (
    <section
      aria-label="T24 Reconciliation and Deterministic Guards"
      style={{
        border: "1px solid #cbd5e1",
        borderRadius: "8px",
        padding: "12px",
        backgroundColor: "#ffffff",
      }}
    >
      <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", marginBottom: "8px" }}>
        <h3 style={{ margin: 0, fontSize: "14px", fontWeight: 700, color: "#0f172a" }}>
          Deterministic Guards &amp; T24 Pre-Settlement Checks
        </h3>
        <span style={{ fontSize: "12px", color: "#475569" }}>
          {passedCount} / {checks.length} Passed
        </span>
      </div>

      {checks.length === 0 ? (
        <p style={{ margin: 0, fontSize: "12px", color: "#64748b" }}>No check results recorded.</p>
      ) : (
        <div style={{ display: "flex", flexDirection: "column", gap: "6px" }}>
          {checks.map((chk) => (
            <div
              key={chk.id}
              style={{
                display: "flex",
                justifyContent: "space-between",
                alignItems: "flex-start",
                padding: "8px",
                borderRadius: "6px",
                backgroundColor: chk.passed ? "#f0fdf4" : "#fef2f2",
                border: chk.passed ? "1px solid #bbf7d0" : "1px solid #fecaca",
                fontSize: "12px",
              }}
            >
              <div>
                <div style={{ fontWeight: 700, color: "#0f172a" }}>
                  {chk.rule_id}{" "}
                  <span style={{ fontWeight: 400, color: "#475569" }}>({chk.check_category})</span>
                </div>
                {!chk.passed && chk.discrepancy_detail && (
                  <div style={{ marginTop: "2px", color: "#991b1b" }}>
                    {chk.discrepancy_detail.message ??
                      `Field ${chk.discrepancy_detail.field_name ?? "-"}: expected ${chk.discrepancy_detail.expected ?? "?"}, got ${chk.discrepancy_detail.actual ?? "?"}`}
                  </div>
                )}
              </div>

              <span
                style={{
                  fontWeight: 700,
                  fontSize: "11px",
                  padding: "2px 8px",
                  borderRadius: "9999px",
                  backgroundColor: chk.passed ? "#16a34a" : "#dc2626",
                  color: "#ffffff",
                  whiteSpace: "nowrap",
                }}
              >
                {chk.passed ? "PASS" : chk.hard_stop ? "HARD STOP" : "FAIL"}
              </span>
            </div>
          ))}
        </div>
      )}
    </section>
  );
}
