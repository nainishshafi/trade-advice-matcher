"use client";

import Link from "next/link";
import { useParams } from "next/navigation";
import React, { useMemo, useState } from "react";
import { PdfBboxViewer } from "@/components/pdf/PdfBboxViewer";
import { EmailDraftEditor } from "@/components/triage/EmailDraftEditor";
import { EmailThreadViewer } from "@/components/triage/EmailThreadViewer";
import { FieldTriageCard } from "@/components/triage/FieldTriageCard";
import { T24ReconPanel } from "@/components/triage/T24ReconPanel";
import { useDwellTimer } from "@/hooks/useDwellTimer";
import { useTradeCase } from "@/hooks/useTradeCase";
import { groupCanonicalFieldsBySeverity } from "@/lib/triage";
import type { DrawnBboxEntry, FieldCitation, MakerOverrideInput, NormalizedBbox } from "@/lib/types";

export default function ExceptionCaseDetailPage() {
  const params = useParams<{ id: string }>();
  const caseId = params.id;

  const { tradeCase, loading, submitting, error, actionMessage, stageAsMaker, sendQueryEmail } =
    useTradeCase(caseId);
  const { caseDwellMs, setActiveField, getCaseDwellMs } = useDwellTimer(caseId);

  const [selectedFieldName, setSelectedFieldName] = useState<string | null>(null);
  const [selectedCitation, setSelectedCitation] = useState<FieldCitation | null>(null);
  const [overridesByField, setOverridesByField] = useState<Record<string, MakerOverrideInput>>({});
  const [drawnBboxByField, setDrawnBboxByField] = useState<Record<string, DrawnBboxEntry>>({});
  const [showGreen, setShowGreen] = useState(false);

  const grouped = useMemo(() => {
    if (!tradeCase) return null;
    return groupCanonicalFieldsBySeverity({
      canonical: tradeCase.canonical_json,
      citations: tradeCase.field_citations,
      checks: tradeCase.validation_check_results,
      warnings: tradeCase.maker_warnings,
    });
  }, [tradeCase]);

  const handleSelectCitation = (citation: FieldCitation | null, fieldName: string) => {
    setSelectedFieldName(fieldName);
    setSelectedCitation(citation);
    setActiveField(fieldName);
  };

  const handleSaveOverride = (override: MakerOverrideInput) => {
    setOverridesByField((prev) => ({
      ...prev,
      [override.field_name]: override,
    }));
  };

  const handleBboxDrawn = (bbox: NormalizedBbox, pageNumber: number) => {
    if (!selectedFieldName) return;
    setDrawnBboxByField((prev) => ({
      ...prev,
      [selectedFieldName]: { bbox, pageNumber },
    }));
    setOverridesByField((prev) => {
      const existing = prev[selectedFieldName];
      if (!existing) return prev;
      return {
        ...prev,
        [selectedFieldName]: {
          ...existing,
          user_corrected_bbox: bbox,
        },
      };
    });
  };

  const handleMakerStage = async () => {
    const mergedOverrides: Record<string, MakerOverrideInput> = { ...overridesByField };
    if (grouped) {
      const allFields = [...grouped.red, ...grouped.amber, ...grouped.green];
      const fieldMap = new Map(allFields.map((f) => [f.fieldName, f]));
      for (const [fieldName, entry] of Object.entries(drawnBboxByField)) {
        if (!mergedOverrides[fieldName]) {
          const field = fieldMap.get(fieldName);
          mergedOverrides[fieldName] = {
            field_name: fieldName,
            original_value: field?.displayValue ?? null,
            corrected_value: field?.displayValue ?? "",
            user_corrected_bbox: entry.bbox,
            reason_code: "LAYOUT_MISINTERPRETATION",
            amber_field: field?.severity === "AMBER",
          };
        }
      }
    }
    await stageAsMaker(Object.values(mergedOverrides), getCaseDwellMs());
  };

  if (loading) {
    return <div style={{ padding: "24px" }}>Loading trade case {caseId}...</div>;
  }

  if (!tradeCase || !grouped) {
    return (
      <div style={{ padding: "24px", color: "#991b1b" }}>
        {error ?? "Trade case not found."}
      </div>
    );
  }

  return (
    <div style={{ display: "flex", flexDirection: "column", gap: "16px" }}>
      <div
        style={{
          display: "flex",
          justifyContent: "space-between",
          alignItems: "center",
          backgroundColor: "#ffffff",
          border: "1px solid #cbd5e1",
          borderRadius: "8px",
          padding: "12px 16px",
          flexWrap: "wrap",
          gap: "12px",
        }}
      >
        <div>
          <Link href="/exception-queue" style={{ fontSize: "12px", color: "#1d4ed8", textDecoration: "none" }}>
            &larr; Back to Exception Queue
          </Link>
          <h1 style={{ margin: "4px 0 0 0", fontSize: "18px", fontWeight: 700 }}>
            {tradeCase.trade_reference_id} · {tradeCase.instrument_type}
          </h1>
          <div style={{ fontSize: "12px", color: "#475569" }}>
            Template: <code>{tradeCase.issuer_template_id ?? "-"}</code> · Status:{" "}
            <strong>{tradeCase.status}</strong> · Active Dwell:{" "}
            <span data-testid="dwell-timer-ms">{Math.round(caseDwellMs / 1000)}s</span>
          </div>
        </div>

        <button
          type="button"
          disabled={submitting}
          onClick={() => void handleMakerStage()}
          style={{
            padding: "8px 16px",
            borderRadius: "6px",
            border: "none",
            backgroundColor: submitting ? "#94a3b8" : "#15803d",
            color: "#ffffff",
            fontWeight: 700,
            fontSize: "13px",
            cursor: submitting ? "not-allowed" : "pointer",
          }}
        >
          {submitting
            ? "Staging..."
            : `Stage for 4-Eyes Checker (${Object.keys(overridesByField).length} overrides)`}
        </button>
      </div>

      {error && (
        <div role="alert" style={{ padding: "10px 14px", borderRadius: "6px", backgroundColor: "#fef2f2", border: "1px solid #fecaca", color: "#991b1b", fontSize: "13px" }}>
          {error}
        </div>
      )}
      {actionMessage && (
        <div role="status" style={{ padding: "10px 14px", borderRadius: "6px", backgroundColor: "#f0fdf4", border: "1px solid #bbf7d0", color: "#166534", fontSize: "13px" }}>
          {actionMessage}
        </div>
      )}

      <div
        style={{
          display: "grid",
          gridTemplateColumns: "minmax(420px, 1.1fr) minmax(380px, 1fr)",
          gap: "16px",
          alignItems: "start",
        }}
      >
        {tradeCase.has_pdf === false ? (
          <EmailThreadViewer emails={tradeCase.email_thread ?? []} />
        ) : (
          <PdfBboxViewer
            pdfUrl={
              tradeCase.pre_signed_pdf_url?.startsWith("/") || process.env.NEXT_PUBLIC_MINIO_ORIGIN
                ? tradeCase.pre_signed_pdf_url
                : `/api/proxy/cases/${encodeURIComponent(caseId)}/pdf`
            }
            pageCount={tradeCase.page_count}
            selectedCitation={selectedCitation}
            userDrawnBbox={selectedFieldName ? drawnBboxByField[selectedFieldName] ?? null : null}
            onBboxDrawn={selectedFieldName ? handleBboxDrawn : undefined}
          />
        )}

        <div style={{ display: "flex", flexDirection: "column", gap: "14px" }}>
          {/* RED group */}
          <section aria-label="Red Exception Fields" style={{ display: "flex", flexDirection: "column", gap: "8px" }}>
            <h2 style={{ margin: 0, fontSize: "14px", fontWeight: 700, color: "#991b1b" }}>
              Red — Guard / Citation / T24 Failures ({grouped.red.length})
            </h2>
            {grouped.red.map((field) => (
              <FieldTriageCard
                key={field.fieldName}
                field={field}
                isSelected={selectedFieldName === field.fieldName}
                pendingOverride={overridesByField[field.fieldName]}
                drawnBbox={drawnBboxByField[field.fieldName]?.bbox}
                onSelectCitation={handleSelectCitation}
                onSaveOverride={handleSaveOverride}
              />
            ))}
          </section>

          {/* AMBER group */}
          <section aria-label="Amber Low Confidence Fields" style={{ display: "flex", flexDirection: "column", gap: "8px" }}>
            <h2 style={{ margin: 0, fontSize: "14px", fontWeight: 700, color: "#92400e" }}>
              Amber — Low Confidence / Maker Warnings ({grouped.amber.length})
            </h2>
            {grouped.amber.map((field) => (
              <FieldTriageCard
                key={field.fieldName}
                field={field}
                isSelected={selectedFieldName === field.fieldName}
                pendingOverride={overridesByField[field.fieldName]}
                drawnBbox={drawnBboxByField[field.fieldName]?.bbox}
                onSelectCitation={handleSelectCitation}
                onSaveOverride={handleSaveOverride}
              />
            ))}
          </section>

          {/* GREEN group (collapsed by default per FR-6.1) */}
          <section aria-label="Green Verified Fields" style={{ display: "flex", flexDirection: "column", gap: "8px" }}>
            <button
              type="button"
              onClick={() => setShowGreen((prev) => !prev)}
              style={{
                display: "flex",
                justifyContent: "space-between",
                alignItems: "center",
                padding: "8px 12px",
                borderRadius: "6px",
                border: "1px solid #bbf7d0",
                backgroundColor: "#f0fdf4",
                color: "#166534",
                fontWeight: 700,
                fontSize: "13px",
                cursor: "pointer",
              }}
            >
              <span>Green — Verified High-Confidence Fields ({grouped.green.length})</span>
              <span>{showGreen ? "Hide" : "Show"}</span>
            </button>

            {showGreen &&
              grouped.green.map((field) => (
                <FieldTriageCard
                  key={field.fieldName}
                  field={field}
                  isSelected={selectedFieldName === field.fieldName}
                  pendingOverride={overridesByField[field.fieldName]}
                  drawnBbox={drawnBboxByField[field.fieldName]?.bbox}
                  onSelectCitation={handleSelectCitation}
                  onSaveOverride={handleSaveOverride}
                />
              ))}
          </section>

          <T24ReconPanel checks={tradeCase.validation_check_results} />

          {tradeCase.email_draft && (
            <EmailDraftEditor
              key={`${tradeCase.id}-${tradeCase.email_draft.subject}-${tradeCase.email_draft.body_markdown.length}`}
              initialDraft={tradeCase.email_draft}
              submitting={submitting}
              onSend={sendQueryEmail}
            />
          )}
        </div>
      </div>
    </div>
  );
}
