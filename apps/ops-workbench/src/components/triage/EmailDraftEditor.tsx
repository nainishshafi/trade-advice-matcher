"use client";

import React, { useMemo, useState } from "react";
import { validateEmailDraftPolicy } from "@/lib/triage";
import type { EmailDraft } from "@/lib/types";

export interface EmailDraftEditorProps {
  initialDraft: EmailDraft;
  submitting?: boolean;
  onSend: (draft: EmailDraft) => Promise<boolean>;
}

/**
 * Pre-drafted broker/RM discrepancy email editor (SP4-02).
 * Enforces OWASP data-exfiltration policy (blocks external URLs & tracking images)
 * and requires explicit human Maker/Checker approval before dispatch.
 */
export function EmailDraftEditor({ initialDraft, submitting = false, onSend }: EmailDraftEditorProps) {
  const [recipientsRaw, setRecipientsRaw] = useState(initialDraft.recipients.join(", "));
  const [subject, setSubject] = useState(initialDraft.subject);
  const [bodyMarkdown, setBodyMarkdown] = useState(initialDraft.body_markdown);
  const [confirmHumanReview, setConfirmHumanReview] = useState(false);

  const recipients = useMemo(
    () =>
      recipientsRaw
        .split(",")
        .map((r) => r.trim())
        .filter(Boolean),
    [recipientsRaw],
  );

  const policy = useMemo(
    () =>
      validateEmailDraftPolicy({
        recipients,
        subject,
        body_markdown: bodyMarkdown,
      }),
    [recipients, subject, bodyMarkdown],
  );

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!policy.valid || !confirmHumanReview) return;
    await onSend({
      recipients,
      subject,
      body_markdown: bodyMarkdown,
      cited_discrepancies: initialDraft.cited_discrepancies,
    });
  };

  return (
    <section
      aria-label="Pre-Drafted Discrepancy Email Editor"
      style={{
        border: "1px solid #cbd5e1",
        borderRadius: "8px",
        padding: "12px",
        backgroundColor: "#ffffff",
      }}
    >
      <h3 style={{ margin: "0 0 8px 0", fontSize: "14px", fontWeight: 700, color: "#0f172a" }}>
        Pre-Drafted Broker / RM Discrepancy Email
      </h3>

      {initialDraft.cited_discrepancies.length > 0 && (
        <div style={{ marginBottom: "8px", fontSize: "12px", color: "#475569" }}>
          <strong>Cited Discrepancies:</strong>{" "}
          {initialDraft.cited_discrepancies
            .map((d) => `${d.field_name} (p.${d.page_number})`)
            .join(", ")}
        </div>
      )}

      <form onSubmit={handleSubmit} style={{ display: "flex", flexDirection: "column", gap: "8px" }}>
        <label style={{ fontSize: "12px", fontWeight: 600 }}>
          Recipients (comma-separated)
          <input
            type="text"
            value={recipientsRaw}
            onChange={(e) => setRecipientsRaw(e.target.value)}
            style={{
              width: "100%",
              marginTop: "2px",
              padding: "6px 8px",
              borderRadius: "4px",
              border: "1px solid #94a3b8",
              fontSize: "13px",
            }}
          />
        </label>

        <label style={{ fontSize: "12px", fontWeight: 600 }}>
          Subject
          <input
            type="text"
            value={subject}
            onChange={(e) => setSubject(e.target.value)}
            style={{
              width: "100%",
              marginTop: "2px",
              padding: "6px 8px",
              borderRadius: "4px",
              border: "1px solid #94a3b8",
              fontSize: "13px",
            }}
          />
        </label>

        <label style={{ fontSize: "12px", fontWeight: 600 }}>
          Body (Plain text / Markdown — external URLs &amp; tracking images blocked)
          <textarea
            rows={6}
            value={bodyMarkdown}
            onChange={(e) => setBodyMarkdown(e.target.value)}
            style={{
              width: "100%",
              marginTop: "2px",
              padding: "6px 8px",
              borderRadius: "4px",
              border: "1px solid #94a3b8",
              fontSize: "13px",
              fontFamily: "inherit",
            }}
          />
        </label>

        {!policy.valid && (
          <div
            role="alert"
            data-testid="email-policy-errors"
            style={{
              padding: "8px",
              borderRadius: "6px",
              backgroundColor: "#fef2f2",
              border: "1px solid #fca5a5",
              color: "#991b1b",
              fontSize: "12px",
            }}
          >
            <strong>Email Policy Violation:</strong>
            <ul style={{ margin: "4px 0 0 18px", padding: 0 }}>
              {policy.violations.map((v) => (
                <li key={v}>{v}</li>
              ))}
            </ul>
          </div>
        )}

        <label style={{ display: "flex", alignItems: "center", gap: "8px", fontSize: "12px", color: "#1e293b" }}>
          <input
            type="checkbox"
            checked={confirmHumanReview}
            onChange={(e) => setConfirmHumanReview(e.target.checked)}
          />
          I have reviewed the cited discrepancies and approve sending this external query email.
        </label>

        <button
          type="submit"
          disabled={!policy.valid || !confirmHumanReview || submitting}
          style={{
            alignSelf: "flex-start",
            padding: "6px 14px",
            borderRadius: "6px",
            border: "none",
            backgroundColor: !policy.valid || !confirmHumanReview || submitting ? "#94a3b8" : "#1d4ed8",
            color: "#ffffff",
            fontSize: "13px",
            fontWeight: 600,
            cursor: !policy.valid || !confirmHumanReview || submitting ? "not-allowed" : "pointer",
          }}
        >
          {submitting ? "Sending..." : "Approve & Send Query Email"}
        </button>
      </form>
    </section>
  );
}
