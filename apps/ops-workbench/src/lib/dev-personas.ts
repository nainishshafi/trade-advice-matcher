import { getAllowedRolesForPath, ROUTE_ROLES } from "@/lib/rbac";
import type { AppRole } from "@/lib/types";

export interface DevPersona {
  id: string;
  displayName: string;
  email: string;
  roles: AppRole[];
}

export const DEV_PERSONAS: DevPersona[] = [
  {
    id: "dev-ops-lead",
    displayName: "Local Dev Ops Lead",
    email: "dev@localhost",
    roles: ["OPS_MAKER", "OPS_CHECKER", "OPS_LEAD", "COMPLIANCE_AUDITOR", "PLATFORM_ENG"],
  },
  {
    id: "dev-maker-1",
    displayName: "Dev Maker 1",
    email: "maker1@localhost",
    roles: ["OPS_MAKER"],
  },
  {
    id: "dev-maker-2",
    displayName: "Dev Maker 2",
    email: "maker2@localhost",
    roles: ["OPS_MAKER"],
  },
  {
    id: "dev-checker-1",
    displayName: "Dev Checker 1",
    email: "checker1@localhost",
    roles: ["OPS_CHECKER"],
  },
  {
    id: "dev-checker-2",
    displayName: "Dev Checker 2",
    email: "checker2@localhost",
    roles: ["OPS_CHECKER"],
  },
  {
    id: "dev-auditor-1",
    displayName: "Dev Auditor",
    email: "auditor1@localhost",
    roles: ["COMPLIANCE_AUDITOR"],
  },
];

export function resolveDevPersona(personaId?: string | null): DevPersona {
  if (!personaId) return DEV_PERSONAS[0];
  return DEV_PERSONAS.find((p) => p.id === personaId) ?? DEV_PERSONAS[0];
}

export function resolvePersonaRedirect(persona: DevPersona, currentPath: string): string {
  const allowed = getAllowedRolesForPath(currentPath);
  if (!allowed || persona.roles.some((r) => allowed.includes(r))) {
    return currentPath;
  }
  const firstPermitted = ROUTE_ROLES.find((entry) =>
    persona.roles.some((r) => entry.allowedRoles.includes(r)),
  );
  return firstPermitted ? firstPermitted.prefix : "/";
}
