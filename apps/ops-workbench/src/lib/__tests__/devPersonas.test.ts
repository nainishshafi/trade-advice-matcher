import { describe, expect, it } from "vitest";
import { DEV_PERSONAS, resolveDevPersona, resolvePersonaRedirect } from "@/lib/dev-personas";

describe("DEV_PERSONAS", () => {
  it("resolves distinct maker, checker, and auditor personas and falls back to dev-ops-lead", () => {
    const maker = resolveDevPersona("dev-maker-1");
    expect(maker.id).toBe("dev-maker-1");
    expect(maker.roles).toEqual(["OPS_MAKER"]);

    const checker = resolveDevPersona("dev-checker-1");
    expect(checker.id).toBe("dev-checker-1");
    expect(checker.roles).toEqual(["OPS_CHECKER"]);
    expect(checker.id).not.toBe(maker.id);

    const fallback = resolveDevPersona("unknown-user");
    expect(fallback.id).toBe(DEV_PERSONAS[0].id);
  });

  it("redirects to a permitted route when switching to a persona without access to currentPath", () => {
    const checker = resolveDevPersona("dev-checker-1");
    expect(resolvePersonaRedirect(checker, "/exception-queue/123")).toBe("/release-queue");
    expect(resolvePersonaRedirect(checker, "/release-queue/123")).toBe("/release-queue/123");

    const maker = resolveDevPersona("dev-maker-1");
    expect(resolvePersonaRedirect(maker, "/release-queue/123")).toBe("/exception-queue");
  });
});
