"use client";

import React from "react";
import type { EmailThreadMessage } from "@/lib/types";

export function EmailThreadViewer({ emails }: { emails: EmailThreadMessage[] }) {
  return (
    <div
      style={{
        display: "flex",
        flexDirection: "column",
        gap: "12px",
        padding: "16px",
        borderRadius: "8px",
        border: "1px solid #cbd5e1",
        background: "#f8fafc",
        color: "#1e293b",
      }}
    >
      <div style={{ fontSize: "14px" }}>
        <strong>Email-only case (no PDF attachment).</strong> Source email text:
      </div>

      {emails.length === 0 ? (
        <div style={{ fontSize: "13px", color: "#64748b" }}>No email messages recorded for this case.</div>
      ) : (
        emails.map((msg) => (
          <div
            key={msg.id || msg.internet_message_id}
            style={{
              padding: "12px",
              borderRadius: "6px",
              border: "1px solid #e2e8f0",
              background: "#ffffff",
              display: "flex",
              flexDirection: "column",
              gap: "6px",
            }}
          >
            <div style={{ fontSize: "12px", color: "#475569" }}>
              <div><strong>From:</strong> {msg.sender_address}</div>
              <div><strong>Subject:</strong> {msg.subject_normalized}</div>
              <div><strong>Received:</strong> {msg.received_at}</div>
            </div>
            {msg.raw_text ? (
              <pre
                style={{
                  margin: "6px 0 0",
                  padding: "10px",
                  borderRadius: "4px",
                  background: "#f1f5f9",
                  fontSize: "12px",
                  lineHeight: 1.5,
                  whiteSpace: "pre-wrap",
                  wordBreak: "break-word",
                  maxHeight: "480px",
                  overflowY: "auto",
                }}
              >
                {msg.raw_text}
              </pre>
            ) : (
              <div style={{ fontSize: "12px", color: "#64748b" }}>Email body unavailable.</div>
            )}
          </div>
        ))
      )}
    </div>
  );
}
