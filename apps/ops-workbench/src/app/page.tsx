import { cookies } from "next/headers";
import Link from "next/link";
import React from "react";
import {
  type AuthSessionPayload,
  SESSION_COOKIE_NAME,
  unsealSessionPayload,
} from "@/lib/auth";
import { hasAnyRole } from "@/lib/triage";

export default async function HomePage() {
  const cookieStore = await cookies();
  const session = unsealSessionPayload<AuthSessionPayload>(
    cookieStore.get(SESSION_COOKIE_NAME)?.value,
  );
  const user = session?.user ?? null;

  return (
    <div style={{ display: "flex", flexDirection: "column", gap: "20px" }}>
      <section
        style={{
          backgroundColor: "#ffffff",
          border: "1px solid #cbd5e1",
          borderRadius: "10px",
          padding: "20px",
        }}
      >
        <h1 style={{ margin: "0 0 8px 0", fontSize: "22px", fontWeight: 700 }}>
          Operations Workbench
        </h1>
        <p style={{ margin: 0, fontSize: "14px", color: "#475569" }}>
          Air-gapped Private Banking Trade Advice Validation &amp; 4-Eyes Control Plane.
          All OIDC tokens are managed server-side via HttpOnly, Secure, SameSite=Strict BFF cookies.
        </p>
      </section>

      {!user ? (
        <section
          style={{
            backgroundColor: "#ffffff",
            border: "1px solid #cbd5e1",
            borderRadius: "10px",
            padding: "20px",
          }}
        >
          <p style={{ margin: "0 0 12px 0", fontSize: "14px", color: "#334155" }}>
            Sign in with your Keycloak Enterprise AD credentials to access your role-permitted queues.
          </p>
          <a
            href="/api/auth/login"
            style={{
              display: "inline-block",
              padding: "8px 16px",
              borderRadius: "6px",
              backgroundColor: "#1d4ed8",
              color: "#ffffff",
              textDecoration: "none",
              fontWeight: 600,
              fontSize: "14px",
            }}
          >
            Sign in with Keycloak OIDC
          </a>
        </section>
      ) : (
        <div
          style={{
            display: "grid",
            gridTemplateColumns: "repeat(auto-fit, minmax(260px, 1fr))",
            gap: "16px",
          }}
        >
          {hasAnyRole(user, ["OPS_MAKER", "OPS_LEAD", "COMPLIANCE_AUDITOR"]) && (
            <Link
              href="/exception-queue"
              style={{
                backgroundColor: "#ffffff",
                border: "1px solid #cbd5e1",
                borderRadius: "10px",
                padding: "16px",
                textDecoration: "none",
                color: "inherit",
              }}
            >
              <h2 style={{ margin: "0 0 6px 0", fontSize: "16px", color: "#1d4ed8" }}>
                Annotated Exception Queue
              </h2>
              <p style={{ margin: 0, fontSize: "13px", color: "#475569" }}>
                Maker triage for low-confidence, BAD_CITATION, and T24 discrepancy trades.
              </p>
            </Link>
          )}

          {hasAnyRole(user, ["OPS_CHECKER", "OPS_LEAD", "COMPLIANCE_AUDITOR"]) && (
            <Link
              href="/release-queue"
              style={{
                backgroundColor: "#ffffff",
                border: "1px solid #cbd5e1",
                borderRadius: "10px",
                padding: "16px",
                textDecoration: "none",
                color: "inherit",
              }}
            >
              <h2 style={{ margin: "0 0 6px 0", fontSize: "16px", color: "#1d4ed8" }}>
                4-Eyes Release Queue
              </h2>
              <p style={{ margin: 0, fontSize: "13px", color: "#475569" }}>
                Independent Checker verification for Auto-Staged and Maker-Staged trades.
              </p>
            </Link>
          )}

          {hasAnyRole(user, ["OPS_LEAD", "PLATFORM_ENG"]) && (
            <Link
              href="/templates"
              style={{
                backgroundColor: "#ffffff",
                border: "1px solid #cbd5e1",
                borderRadius: "10px",
                padding: "16px",
                textDecoration: "none",
                color: "inherit",
              }}
            >
              <h2 style={{ margin: "0 0 6px 0", fontSize: "16px", color: "#1d4ed8" }}>
                Templates &amp; Tolerances
              </h2>
              <p style={{ margin: 0, fontSize: "13px", color: "#475569" }}>
                Configure broker source mappings, Golden Sample dry-runs, and 4-eyes publish.
              </p>
            </Link>
          )}

          {hasAnyRole(user, ["PLATFORM_ENG", "COMPLIANCE_AUDITOR", "OPS_LEAD"]) && (
            <Link
              href="/evals"
              style={{
                backgroundColor: "#ffffff",
                border: "1px solid #cbd5e1",
                borderRadius: "10px",
                padding: "16px",
                textDecoration: "none",
                color: "inherit",
              }}
            >
              <h2 style={{ margin: "0 0 6px 0", fontSize: "16px", color: "#1d4ed8" }}>
                Evals &amp; Telemetry
              </h2>
              <p style={{ margin: 0, fontSize: "13px", color: "#475569" }}>
                Citation usage, retry token ratios, ECE drift, and template quarantine status.
              </p>
            </Link>
          )}
        </div>
      )}
    </div>
  );
}
