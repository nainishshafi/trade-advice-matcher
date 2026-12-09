"use client";

import React, { useEffect, useState } from "react";
import Link from "next/link";
import { usePathname } from "next/navigation";
import { DEV_PERSONAS, resolveDevPersona, resolvePersonaRedirect } from "@/lib/dev-personas";
import { hasAnyRole, ROUTE_ROLES } from "@/lib/rbac";
import type { SessionUser } from "@/lib/types";

const LABELS_BY_PREFIX: Record<string, string> = {
  "/exception-queue": "Exception Queue (Maker)",
  "/release-queue": "4-Eyes Release Queue (Checker)",
  "/templates": "Templates & Tolerances",
  "/evals": "Evals & Telemetry",
};

const NAV_ITEMS = ROUTE_ROLES.map((entry) => ({
  href: entry.prefix,
  label: LABELS_BY_PREFIX[entry.prefix] ?? entry.prefix,
  allowedRoles: entry.allowedRoles,
}));

export interface RoleGuardNavProps {
  user: SessionUser | null;
}

/**
 * Role-gated top navigation bar (SP1-03). Renders only routes permitted for the
 * authenticated user's Keycloak RBAC roles.
 */
export function RoleGuardNav({ user }: RoleGuardNavProps) {
  const pathname = usePathname();
  const [devAuthBypass, setDevAuthBypass] = useState(false);

  useEffect(() => {
    let active = true;
    fetch("/api/auth/session", { cache: "no-store" })
      .then((res) => (res.ok ? res.json() : null))
      .then((data: { devAuthBypass?: boolean } | null) => {
        if (active && data?.devAuthBypass) {
          setDevAuthBypass(true);
        }
      })
      .catch(() => {});
    return () => {
      active = false;
    };
  }, []);

  const visibleItems = user
    ? NAV_ITEMS.filter((item) => hasAnyRole(user, item.allowedRoles))
    : [];

  return (
    <header
      style={{
        display: "flex",
        alignItems: "center",
        justifyContent: "space-between",
        padding: "12px 24px",
        backgroundColor: "#0f172a",
        color: "#f8fafc",
        borderBottom: "1px solid #1e293b",
      }}
    >
      <div style={{ display: "flex", alignItems: "center", gap: "24px" }}>
        <Link
          href="/"
          style={{
            fontWeight: 700,
            fontSize: "16px",
            color: "#f8fafc",
            textDecoration: "none",
            letterSpacing: "0.02em",
          }}
        >
          Trade Advice Ops Workbench
        </Link>

        <nav aria-label="Primary navigation" style={{ display: "flex", gap: "12px" }}>
          {visibleItems.map((item) => {
            const active = pathname === item.href || pathname.startsWith(`${item.href}/`);
            return (
              <Link
                key={item.href}
                href={item.href}
                style={{
                  padding: "6px 12px",
                  borderRadius: "6px",
                  fontSize: "13px",
                  fontWeight: 500,
                  textDecoration: "none",
                  backgroundColor: active ? "#1d4ed8" : "transparent",
                  color: active ? "#ffffff" : "#cbd5e1",
                }}
              >
                {item.label}
              </Link>
            );
          })}
        </nav>
      </div>

      <div style={{ display: "flex", alignItems: "center", gap: "12px", fontSize: "13px" }}>
        {user ? (
          <>
            {devAuthBypass ? (
              <select
                aria-label="Impersonate Dev User"
                value={DEV_PERSONAS.some((p) => p.id === user.id) ? user.id : "dev-ops-lead"}
                onChange={(e) => {
                  const persona = resolveDevPersona(e.target.value);
                  const redirectTo = resolvePersonaRedirect(persona, pathname);
                  window.location.assign(
                    `/api/auth/login?devUser=${encodeURIComponent(persona.id)}&redirectTo=${encodeURIComponent(redirectTo)}`,
                  );
                }}
                style={{
                  padding: "4px 8px",
                  borderRadius: "4px",
                  border: "1px solid #475569",
                  backgroundColor: "#1e293b",
                  color: "#f8fafc",
                  fontSize: "12px",
                  cursor: "pointer",
                }}
              >
                {DEV_PERSONAS.map((p) => (
                  <option key={p.id} value={p.id}>
                    {p.displayName} ({p.roles.join(", ")})
                  </option>
                ))}
              </select>
            ) : (
              <span style={{ color: "#94a3b8" }}>
                {user.displayName} ({user.roles.join(", ") || "NO_ROLE"})
              </span>
            )}
            <form method="POST" action="/api/auth/logout" style={{ margin: 0 }}>
              <button
                type="submit"
                style={{
                  padding: "4px 10px",
                  borderRadius: "4px",
                  border: "1px solid #475569",
                  backgroundColor: "transparent",
                  color: "#e2e8f0",
                  fontSize: "13px",
                  cursor: "pointer",
                }}
              >
                Sign out
              </button>
            </form>
          </>
        ) : (
          <a
            href="/api/auth/login"
            style={{
              padding: "6px 12px",
              borderRadius: "6px",
              backgroundColor: "#2563eb",
              color: "#ffffff",
              textDecoration: "none",
              fontWeight: 500,
            }}
          >
            Sign in (Keycloak OIDC)
          </a>
        )}
      </div>
    </header>
  );
}
