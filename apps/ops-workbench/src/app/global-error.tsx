"use client";

import React, { useEffect } from "react";

export interface GlobalErrorProps {
  error: Error & { digest?: string };
  reset: () => void;
}

/**
 * Root-level React Error Boundary catching errors in the root layout.
 * Must render its own <html> and <body> elements per Next.js App Router contract.
 */
export default function GlobalError({ error, reset }: GlobalErrorProps) {
  useEffect(() => {
    console.error("Ops Workbench global error:", error);
  }, [error]);

  return (
    <html lang="en">
      <body
        style={{
          margin: 0,
          fontFamily:
            "system-ui, -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif",
          backgroundColor: "#f1f5f9",
          color: "#0f172a",
          padding: "24px",
        }}
      >
        <main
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
            Application Error
          </h1>
          <p style={{ margin: "0 0 16px 0", fontSize: "14px", color: "#334155", lineHeight: 1.5 }}>
            A critical error occurred while loading the Trade Advice Ops Workbench. You can retry
            loading the application or return to the home page.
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
        </main>
      </body>
    </html>
  );
}
