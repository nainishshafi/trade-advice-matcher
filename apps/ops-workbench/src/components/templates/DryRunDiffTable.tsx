"use client";

import React from "react";
import type { DryRunDiffRow } from "@/lib/types";

export interface DryRunDiffTableProps {
  rows: DryRunDiffRow[];
}

/**
 * Displays Golden Sample dry-run comparison before 4-eyes template publish (SP4-04).
 */
export function DryRunDiffTable({ rows }: DryRunDiffTableProps) {
  const regressions = rows.filter((r) => r.baseline_match && !r.candidate_match).length;
  const improvements = rows.filter((r) => !r.baseline_match && r.candidate_match).length;

  return (
    <section
      aria-label="Golden Sample Dry-Run Diff"
      style={{
        border: "1px solid #cbd5e1",
        borderRadius: "8px",
        padding: "12px",
        backgroundColor: "#ffffff",
      }}
    >
      <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", marginBottom: "8px" }}>
        <h3 style={{ margin: 0, fontSize: "14px", fontWeight: 700, color: "#0f172a" }}>
          Golden Sample Dry-Run Diff Preview
        </h3>
        <div style={{ display: "flex", gap: "12px", fontSize: "12px" }}>
          <span style={{ color: "#15803d", fontWeight: 600 }}>+{improvements} Improvements</span>
          <span style={{ color: regressions > 0 ? "#dc2626" : "#475569", fontWeight: 600 }}>
            {regressions} Regressions
          </span>
        </div>
      </div>

      {rows.length === 0 ? (
        <p style={{ margin: 0, fontSize: "12px", color: "#64748b" }}>
          Run a Golden Sample dry-run to preview extraction impact before 4-eyes publish.
        </p>
      ) : (
        <table style={{ width: "100%", borderCollapse: "collapse", fontSize: "12px" }}>
          <thead>
            <tr style={{ textAlign: "left", borderBottom: "1px solid #e2e8f0", color: "#475569" }}>
              <th style={{ padding: "6px" }}>Case ID</th>
              <th style={{ padding: "6px" }}>Field</th>
              <th style={{ padding: "6px" }}>Golden Expected</th>
              <th style={{ padding: "6px" }}>Baseline</th>
              <th style={{ padding: "6px" }}>Candidate</th>
              <th style={{ padding: "6px" }}>Delta</th>
            </tr>
          </thead>
          <tbody>
            {rows.map((row, idx) => {
              const isRegression = row.baseline_match && !row.candidate_match;
              const isImprovement = !row.baseline_match && row.candidate_match;
              return (
                <tr
                  key={`${row.case_id}-${row.field_name}-${idx}`}
                  style={{
                    borderBottom: "1px solid #f1f5f9",
                    backgroundColor: isRegression ? "#fef2f2" : isImprovement ? "#f0fdf4" : "transparent",
                  }}
                >
                  <td style={{ padding: "6px", fontFamily: "monospace" }}>{row.case_id}</td>
                  <td style={{ padding: "6px", fontWeight: 600 }}>{row.field_name}</td>
                  <td style={{ padding: "6px", fontFamily: "monospace" }}>{row.golden_expected}</td>
                  <td style={{ padding: "6px", fontFamily: "monospace" }}>{row.baseline_value}</td>
                  <td style={{ padding: "6px", fontFamily: "monospace" }}>{row.candidate_value}</td>
                  <td style={{ padding: "6px", fontWeight: 700 }}>
                    {isRegression ? (
                      <span style={{ color: "#dc2626" }}>REGRESSION</span>
                    ) : isImprovement ? (
                      <span style={{ color: "#15803d" }}>IMPROVED</span>
                    ) : row.candidate_match ? (
                      <span style={{ color: "#475569" }}>PASS</span>
                    ) : (
                      <span style={{ color: "#d97706" }}>MISMATCH</span>
                    )}
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      )}
    </section>
  );
}
