"use client";

import React from "react";
import type { MappingRule } from "@/lib/types";

const CANONICAL_TARGET_FIELDS = [
  "trade_reference_id",
  "isin",
  "client_portfolio_id",
  "buy_sell_direction",
  "trade_date",
  "settlement_date",
  "notional.amount",
  "notional.currency",
  "price_or_level",
  "settlement_amount.amount",
  "counterparty_ssi.bic",
  "counterparty_ssi.depository",
  "counterparty_ssi.account_or_iban",
  "product_terms.knock_in_barrier",
  "product_terms.knock_out_autocall_level",
  "product_terms.coupon_rate_or_formula",
  "product_terms.maturity_date",
];

export interface MappingRuleBuilderProps {
  rules: MappingRule[];
  onChange: (rules: MappingRule[]) => void;
}

/**
 * Broker Source-Mapping Configurator (FR-4.1, SP4-04).
 * Maps broker-specific PDF labels to immutable Core Banking canonical fields.
 */
export function MappingRuleBuilder({ rules, onChange }: MappingRuleBuilderProps) {
  const handleAdd = () => {
    const next: MappingRule = {
      id: typeof crypto !== "undefined" && typeof crypto.randomUUID === "function"
        ? crypto.randomUUID()
        : `rule-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`,
      source_label: "",
      target_canonical_field: "isin",
      transform_expression: "trim()",
      required: true,
    };
    onChange([...rules, next]);
  };

  const handleUpdate = (id: string, patch: Partial<MappingRule>) => {
    onChange(rules.map((r) => (r.id === id ? { ...r, ...patch } : r)));
  };

  const handleRemove = (id: string) => {
    onChange(rules.filter((r) => r.id !== id));
  };

  return (
    <section
      aria-label="Broker Source-Mapping Rules"
      style={{
        border: "1px solid #cbd5e1",
        borderRadius: "8px",
        padding: "12px",
        backgroundColor: "#ffffff",
      }}
    >
      <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", marginBottom: "10px" }}>
        <h3 style={{ margin: 0, fontSize: "14px", fontWeight: 700, color: "#0f172a" }}>
          Broker Source-to-Core Banking Mapping Rules
        </h3>
        <button
          type="button"
          onClick={handleAdd}
          style={{
            padding: "5px 10px",
            borderRadius: "6px",
            border: "1px solid #2563eb",
            backgroundColor: "#eff6ff",
            color: "#1d4ed8",
            fontSize: "12px",
            fontWeight: 600,
            cursor: "pointer",
          }}
        >
          + Add Mapping Rule
        </button>
      </div>

      {rules.length === 0 ? (
        <p style={{ margin: 0, fontSize: "12px", color: "#64748b" }}>No mapping rules defined.</p>
      ) : (
        <table style={{ width: "100%", borderCollapse: "collapse", fontSize: "12px" }}>
          <thead>
            <tr style={{ textAlign: "left", borderBottom: "1px solid #e2e8f0", color: "#475569" }}>
              <th style={{ padding: "6px" }}>Broker Source Label</th>
              <th style={{ padding: "6px" }}>Core Banking Field</th>
              <th style={{ padding: "6px" }}>Transform</th>
              <th style={{ padding: "6px" }}>Required</th>
              <th style={{ padding: "6px" }}>Action</th>
            </tr>
          </thead>
          <tbody>
            {rules.map((rule) => (
              <tr key={rule.id} style={{ borderBottom: "1px solid #f1f5f9" }}>
                <td style={{ padding: "6px" }}>
                  <input
                    type="text"
                    value={rule.source_label}
                    placeholder="e.g. Knock-In Level (%)"
                    onChange={(e) => handleUpdate(rule.id, { source_label: e.target.value })}
                    style={{ width: "100%", padding: "4px 6px", border: "1px solid #cbd5e1", borderRadius: "4px" }}
                  />
                </td>
                <td style={{ padding: "6px" }}>
                  <select
                    value={rule.target_canonical_field}
                    onChange={(e) => handleUpdate(rule.id, { target_canonical_field: e.target.value })}
                    style={{ width: "100%", padding: "4px 6px", border: "1px solid #cbd5e1", borderRadius: "4px" }}
                  >
                    {CANONICAL_TARGET_FIELDS.map((f) => (
                      <option key={f} value={f}>
                        {f}
                      </option>
                    ))}
                  </select>
                </td>
                <td style={{ padding: "6px" }}>
                  <input
                    type="text"
                    value={rule.transform_expression}
                    onChange={(e) => handleUpdate(rule.id, { transform_expression: e.target.value })}
                    style={{ width: "100%", padding: "4px 6px", border: "1px solid #cbd5e1", borderRadius: "4px", fontFamily: "monospace" }}
                  />
                </td>
                <td style={{ padding: "6px" }}>
                  <input
                    type="checkbox"
                    checked={rule.required}
                    onChange={(e) => handleUpdate(rule.id, { required: e.target.checked })}
                  />
                </td>
                <td style={{ padding: "6px" }}>
                  <button
                    type="button"
                    onClick={() => handleRemove(rule.id)}
                    style={{
                      padding: "3px 8px",
                      borderRadius: "4px",
                      border: "1px solid #fecaca",
                      backgroundColor: "#fef2f2",
                      color: "#b91c1c",
                      cursor: "pointer",
                    }}
                  >
                    Remove
                  </button>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  );
}
