import { describe, expect, it } from "vitest";
import {
  buildCookieOptions,
  formatSetCookieHeader,
  generatePkcePair,
  generateTraceparent,
  sealSessionPayload,
  unsealSessionPayload,
} from "../auth";

describe("BFF Auth & Cookie Security Helpers", () => {
  it("seals and unseals session payloads with AES-256-GCM and rejects tampered values", () => {
    const payload = {
      accessToken: "jwt-secret-token",
      refreshToken: "refresh-token",
      expiresAt: Date.now() + 60_000,
      user: {
        id: "user-1",
        username: "alice",
        displayName: "Alice Checker",
        email: "alice@bank.local",
        roles: ["OPS_CHECKER"],
      },
    };

    const sealed = sealSessionPayload(payload);
    expect(sealed).not.toContain("jwt-secret-token");
    expect(unsealSessionPayload(sealed)).toEqual(payload);

    const lastChar = sealed.at(-1);
    const flippedChar = lastChar === "A" ? "B" : "A";
    const tampered = `${sealed.slice(0, -1)}${flippedChar}`;
    expect(unsealSessionPayload(tampered)).toBeNull();
  });

  it("enforces HttpOnly, Secure, SameSite=Strict for sessions and SameSite=Lax for PKCE cookies", () => {
    const opts = buildCookieOptions(3600, true);
    expect(opts).toEqual({
      httpOnly: true,
      secure: true,
      sameSite: "strict",
      path: "/",
      maxAge: 3600,
    });

    const pkceOpts = buildCookieOptions(300, true, "lax");
    expect(pkceOpts).toEqual({
      httpOnly: true,
      secure: true,
      sameSite: "lax",
      path: "/",
      maxAge: 300,
    });

    const header = formatSetCookieHeader("ops_wb_session", "sealed-value", 3600, true);
    expect(header).toContain("HttpOnly");
    expect(header).toContain("Secure");
    expect(header).toContain("SameSite=Strict");
  });

  it("generates valid W3C traceparent headers", () => {
    const tp = generateTraceparent();
    expect(tp).toMatch(/^00-[0-9a-f]{32}-[0-9a-f]{16}-01$/);
  });

  it("generates PKCE S256 verifier, challenge, and state", () => {
    const pkce = generatePkcePair();
    expect(pkce.codeVerifier.length).toBeGreaterThanOrEqual(32);
    expect(pkce.codeChallenge).not.toBe(pkce.codeVerifier);
    expect(pkce.state).toMatch(/^[0-9a-f]{32}$/);
  });
});
