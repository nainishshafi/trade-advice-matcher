import type { SessionUser, UserRole } from "./types";

export const ROUTE_ROLES: ReadonlyArray<{ prefix: string; allowedRoles: readonly UserRole[] }> = [
  {
    prefix: "/exception-queue",
    allowedRoles: ["OPS_MAKER", "OPS_LEAD", "COMPLIANCE_AUDITOR"],
  },
  {
    prefix: "/release-queue",
    allowedRoles: ["OPS_CHECKER", "OPS_LEAD", "COMPLIANCE_AUDITOR"],
  },
  {
    prefix: "/templates",
    allowedRoles: ["OPS_LEAD", "PLATFORM_ENG"],
  },
  {
    prefix: "/evals",
    allowedRoles: ["PLATFORM_ENG", "COMPLIANCE_AUDITOR", "OPS_LEAD"],
  },
];

export function hasAnyRole(user: SessionUser | null | undefined, allowed: readonly UserRole[]): boolean {
  if (!user) return false;
  return user.roles.some((role) => allowed.includes(role));
}

export function getAllowedRolesForPath(pathname: string): readonly UserRole[] | null {
  const match = ROUTE_ROLES.find(
    (entry) => pathname === entry.prefix || pathname.startsWith(`${entry.prefix}/`),
  );
  return match ? match.allowedRoles : null;
}

export function isTimeoutError(err: unknown): boolean {
  return err instanceof Error && (err.name === "TimeoutError" || err.name === "AbortError");
}
