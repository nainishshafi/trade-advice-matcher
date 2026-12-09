"use client";

import Link from "next/link";
import { useParams } from "next/navigation";
import React, { useEffect, useMemo, useState } from "react";
import { PdfBboxViewer } from "@/components/pdf/PdfBboxViewer";
import { EmailThreadViewer } from "@/components/triage/EmailThreadViewer";
import { FieldTriageCard } from "@/components/triage/FieldTriageCard";
import { T24ReconPanel } from "@/components/triage/T24ReconPanel";
import { useTradeCase } from "@/hooks/useTradeCase";
import { evaluateFourEyesGuard, groupCanonicalFieldsBySeverity } from "@/lib/triage";
import type { FieldCitation, SessionUser } from "@/lib/types";

export default function ReleaseCaseDetailPage() {
  const params = useParams<{ id: string }>();
  const caseId = params.id;

  const { tradeCase, loading, submitting, error, actionMessage, releaseAsChecker, rejectAsChecker } =
    useTradeCase(caseId);

  const [sessionUser, setSessionUser] = useState<SessionUser | null>(null);
  const [selectedFieldName, setSelectedFieldName] = useState<string | null>(null);
  const [selectedCitation, setSelectedCitation] = useState<FieldCitation | null>(null);
  const [rejectionReason, setRejectionReason] = useState("");
  const [showRejectForm, setShowRejectForm] = useState(false);

  useEffect(() => {
    const controller = new AbortController();
    async function fetchSession() {
      try {
        const res = await fetch("/api/auth/session", {
          cache: "no-store",
          signal: controller.signal,
        });
        if (!res.ok) return;
        const data = (await res.json()) as { authenticated: boolean; user: SessionUser | null };
        if (!controller.signal.aborted && data.authenticated) {
          setSessionUser(data.user);
        }
      } catch {
        // Handled by 4-eyes guard (empty checker identity blocks release)
      }
    }
    void fetchSession();
    return () => {
      controller.abort();
    };
  }, []);

  const fourEyes = useMemo(() => {
    if (!tradeCase) return { allowed: false, reason: "Loading trade case..." };
    return evaluateFourEyesGuard(sessionUser?.id, tradeCase.maker_id);
  }, [sessionUser, tradeCase]);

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
  };

  const handleReject = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!rejectionReason.trim()) return;
    const ok = await rejectAsChecker([], rejectionReason.trim());
    if (ok) {
      setShowRejectForm(false);
      setRejectionReason("");
    }
  };

  if (loading) {
    return <div style={{ padding: "24px" }}>Loading 4-Eyes release case {caseId}...</div>;
  }

  if (!tradeCase || !grouped) {
    return <div style={{ padding: "24px", color: "#991b1b" }}>{error ?? "Trade case not found."}</div>;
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
          <Link href="/release-queue" style={{ fontSize: "12px", color: "#1d4ed8", textDecoration: "none" }}>
            &larr; Back to Release Queue
          </Link>
          <h1 style={{ margin: "4px 0 0 0", fontSize: "18px", fontWeight: 700 }}>
            4-Eyes Release: {tradeCase.trade_reference_id}
          </h1>
          <div style={{ fontSize: "12px", color: "#475569" }}>
            Maker: <code>{tradeCase.maker_id ?? "AGENT (AUTO_STAGED)"}</code> · Current Checker:{" "}
            <code>{sessionUser?.id ?? "UNAUTHENTICATED"}</code> · Status:{" "}
            <strong>{tradeCase.status}</strong>
          </div>
        </div>

        <div style={{ display: "flex", gap: "10px", alignItems: "center" }}>
          <button
            type="button"
            disabled={!fourEyes.allowed || submitting}
            onClick={() => setShowRejectForm((prev) => !prev)}
            style={{
              padding: "8px 14px",
              borderRadius: "6px",
              border: "1px solid #fca5a5",
              backgroundColor: !fourEyes.allowed || submitting ? "#f1f5f9" : "#fef2f2",
              color: !fourEyes.allowed || submitting ? "#94a3b8" : "#991b1b",
              fontWeight: 700,
              fontSize: "13px",
              cursor: !fourEyes.allowed || submitting ? "not-allowed" : "pointer",
            }}
          >
            Reject to Maker
          </button>

          <button
            type="button"
            data-testid="checker-release-btn"
            disabled={!fourEyes.allowed || submitting}
            onClick={() => void releaseAsChecker()}
            style={{
              padding: "8px 16px",
              borderRadius: "6px",
              border: "none",
              backgroundColor: !fourEyes.allowed || submitting ? "#94a3b8" : "#15803d",
              color: "#ffffff",
              fontWeight: 700,
              fontSize: "13px",
              cursor: !fourEyes.allowed || submitting ? "not-allowed" : "pointer",
            }}
          >
            {submitting ? "Releasing..." : "Approve & Release to T24"}
          </button>
        </div>
      </div>

      {!fourEyes.allowed && fourEyes.reason && (
        <div
          role="alert"
          data-testid="four-eyes-violation-banner"
          style={{
            padding: "10px 14px",
            borderRadius: "6px",
            backgroundColor: "#fef2f2",
            border: "1px solid #dc2626",
            color: "#991b1b",
            fontSize: "13px",
            fontWeight: 600,
          }}
        >
          {fourEyes.reason}
        </div>
      )}

      {showRejectForm && (
        <form
          onSubmit={handleReject}
          style={{
            padding: "12px 16px",
            borderRadius: "8px",
            backgroundColor: "#fffbeb",
            border: "1px solid #f59e0b",
            display: "flex",
            flexDirection: "column",
            gap: "8px",
          }}
        >
          <label style={{ fontSize: "13px", fontWeight: 700, color: "#92400e" }}>
            Rejection Reason (logs MAKER_EVALUATION_ERROR &amp; returns to Maker Exception Queue)
            <input
              type="text"
              required
              value={rejectionReason}
              onChange={(e) => setRejectionReason(e.target.value)}
              placeholder="e.g. Knock-in barrier misread from footnote 3"
              style={{
                width: "100%",
                marginTop: "4px",
                padding: "6px 10px",
                borderRadius: "4px",
                border: "1px solid #d97706",
                fontSize: "13px",
              }}
            />
          </label>
          <div style={{ display: "flex", gap: "8px" }}>
            <button
              type="submit"
              disabled={submitting}
              style={{
                padding: "6px 14px",
                borderRadius: "6px",
                border: "none",
                backgroundColor: "#b45309",
                color: "#ffffff",
                fontWeight: 700,
                fontSize: "12px",
                cursor: "pointer",
              }}
            >
              Confirm Reject
            </button>
            <button
              type="button"
              onClick={() => setShowRejectForm(false)}
              style={{
                padding: "6px 12px",
                borderRadius: "6px",
                border: "1px solid #cbd5e1",
                backgroundColor: "#ffffff",
                fontSize: "12px",
                cursor: "pointer",
              }}
            >
              Cancel
            </button>
          </div>
        </form>
      )}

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
          />
        )}

        <div style={{ display: "flex", flexDirection: "column", gap: "12px" }}>
          <T24ReconPanel checks={tradeCase.validation_check_results} />
          {[...grouped.red, ...grouped.amber, ...grouped.green].map((field) => (
            <FieldTriageCard
              key={field.fieldName}
              field={field}
              isSelected={selectedFieldName === field.fieldName}
              readOnly
              onSelectCitation={handleSelectCitation}
            />
          ))}
        </div>
      </div>
    </div>
  );
}
