"use client";

import React, { useEffect } from "react";

export interface ErrorPageProps {
  error: Error & { digest?: string };
  reset: () => void;
}

/**
 * Route-level React Error Boundary for the Ops Workbench.
 * Displays a safe, non-sensitive error message and allows retrying the failed segment.
 */
export default function ErrorPage({ error, reset }: ErrorPageProps) {
  useEffect(() => {
    console.error("Ops Workbench route error:", error);
  }, [error]);

  return (
    <section
      role="alert"
      aria-live="assertive"
      style={{
        maxWidth: "560px",
        margin: "48px auto",
        padding: "24px",
        backgroundColor: "#ffffff",
        border: "1px solid #fecaca",
        borderRadius: "8px",
        boxShadow: "0 1px 3px rgba(15, 23, 42, 0.08)",
      }}
    >
      <h1 style={{ margin: "0 0 8px 0", fontSize: "18px", fontWeight: 700, color: "#991b1b" }}>
        Something went wrong
      </h1>
      <p style={{ margin: "0 0 16px 0", fontSize: "14px", color: "#334155", lineHeight: 1.5 }}>
        An unexpected error occurred while rendering this view. Please try again, or return to the
        workbench home if the issue persists.
      </p>
      {error.digest && (
        <p style={{ margin: "0 0 16px 0", fontSize: "12px", color: "#64748b" }}>
          Reference ID: <code>{error.digest}</code>
        </p>
      )}
      <div style={{ display: "flex", gap: "10px", alignItems: "center" }}>
        <button
          type="button"
          onClick={() => reset()}
          style={{
            padding: "8px 16px",
            borderRadius: "6px",
            border: "none",
            backgroundColor: "#1d4ed8",
            color: "#ffffff",
            fontSize: "13px",
            fontWeight: 600,
            cursor: "pointer",
          }}
        >
          Try again
        </button>
        <a
          href="/"
          style={{
            padding: "8px 14px",
            borderRadius: "6px",
            border: "1px solid #cbd5e1",
            backgroundColor: "#f8fafc",
            color: "#334155",
            fontSize: "13px",
            fontWeight: 600,
            textDecoration: "none",
          }}
        >
          Back to Workbench
        </a>
      </div>
    </section>
  );
}
