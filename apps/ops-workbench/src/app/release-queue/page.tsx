"use client";

import Link from "next/link";
import React, { useCallback, useEffect, useState } from "react";
import type { TradeCaseSummary } from "@/lib/types";

export default function ReleaseQueuePage() {
  const [cases, setCases] = useState<TradeCaseSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const loadQueue = useCallback(async (signal?: AbortSignal) => {
    setLoading(true);
    setError(null);
    try {
      const res = await fetch("/api/proxy/cases?queue=AUTO_STAGE", {
        cache: "no-store",
        signal,
      });
      if (!res.ok) {
        throw new Error(`Failed to load release queue (${res.status})`);
      }
      const data = (await res.json()) as TradeCaseSummary[];
      if (signal?.aborted) return;
      setCases(data);
    } catch (err) {
      if (err instanceof Error && err.name === "AbortError") return;
      setError(err instanceof Error ? err.message : "Failed to load queue.");
    } finally {
      if (!signal?.aborted) {
        setLoading(false);
      }
    }
  }, []);

  useEffect(() => {
    const controller = new AbortController();
    void loadQueue(controller.signal);
    return () => {
      controller.abort();
    };
  }, [loadQueue]);

  return (
    <div style={{ display: "flex", flexDirection: "column", gap: "16px" }}>
      <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center" }}>
        <div>
          <h1 style={{ margin: 0, fontSize: "20px", fontWeight: 700 }}>
            4-Eyes Checker Release Queue (OPS_CHECKER)
          </h1>
          <p style={{ margin: "4px 0 0 0", fontSize: "13px", color: "#475569" }}>
            Independent verification for Auto-Staged (Agent-as-Maker) and Maker-Staged trades (`checker_id != maker_id`).
          </p>
        </div>
        <button
          type="button"
          onClick={() => void loadQueue()}
          style={{
            padding: "6px 12px",
            borderRadius: "6px",
            border: "1px solid #cbd5e1",
            backgroundColor: "#ffffff",
            fontSize: "13px",
            cursor: "pointer",
          }}
        >
          Refresh
        </button>
      </div>

      {error && (
        <div role="alert" style={{ padding: "10px 14px", borderRadius: "6px", backgroundColor: "#fef2f2", border: "1px solid #fecaca", color: "#991b1b", fontSize: "13px" }}>
          {error}
        </div>
      )}

      {loading ? (
        <div style={{ padding: "24px", backgroundColor: "#ffffff", borderRadius: "8px", border: "1px solid #cbd5e1" }}>
          Loading 4-eyes release queue...
        </div>
      ) : cases.length === 0 ? (
        <div style={{ padding: "24px", backgroundColor: "#ffffff", borderRadius: "8px", border: "1px solid #cbd5e1", color: "#475569" }}>
          No trades pending 4-Eyes Checker Release.
        </div>
      ) : (
        <div style={{ backgroundColor: "#ffffff", borderRadius: "8px", border: "1px solid #cbd5e1", overflow: "hidden" }}>
          <table style={{ width: "100%", borderCollapse: "collapse", fontSize: "13px" }}>
            <thead>
              <tr style={{ backgroundColor: "#f8fafc", textAlign: "left", borderBottom: "1px solid #e2e8f0" }}>
                <th style={{ padding: "10px 12px" }}>Trade Ref</th>
                <th style={{ padding: "10px 12px" }}>Instrument</th>
                <th style={{ padding: "10px 12px" }}>Path</th>
                <th style={{ padding: "10px 12px" }}>Maker ID</th>
                <th style={{ padding: "10px 12px" }}>Status</th>
                <th style={{ padding: "10px 12px" }}>Action</th>
              </tr>
            </thead>
            <tbody>
              {cases.map((tc) => (
                <tr key={tc.id} style={{ borderBottom: "1px solid #f1f5f9" }}>
                  <td style={{ padding: "10px 12px", fontFamily: "monospace", fontWeight: 600 }}>
                    {tc.trade_reference_id}
                  </td>
                  <td style={{ padding: "10px 12px" }}>{tc.instrument_type}</td>
                  <td style={{ padding: "10px 12px" }}>
                    <span
                      style={{
                        padding: "2px 8px",
                        borderRadius: "9999px",
                        fontSize: "11px",
                        fontWeight: 700,
                        backgroundColor: tc.status === "AUTO_STAGED" ? "#dbeafe" : "#e0e7ff",
                        color: "#1e40af",
                      }}
                    >
                      {tc.status === "AUTO_STAGED" ? "AGENT-AS-MAKER" : "MAKER-STAGED"}
                    </span>
                  </td>
                  <td style={{ padding: "10px 12px", fontFamily: "monospace" }}>
                    {tc.maker_id ?? "AGENT (null)"}
                  </td>
                  <td style={{ padding: "10px 12px" }}>{tc.status}</td>
                  <td style={{ padding: "10px 12px" }}>
                    <Link
                      href={`/release-queue/${encodeURIComponent(tc.id)}`}
                      style={{ color: "#1d4ed8", fontWeight: 600, textDecoration: "none" }}
                    >
                      Verify &amp; Release &rarr;
                    </Link>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
}
