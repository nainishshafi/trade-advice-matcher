import crypto from "node:crypto";
import { createRemoteJWKSet, jwtVerify } from "jose";
import { hasAnyRole } from "./rbac";
import type { SessionUser, UserRole } from "./types";

export { hasAnyRole };

export const SESSION_COOKIE_NAME = "ops_wb_session";
export const PKCE_COOKIE_NAME = "ops_wb_pkce";

export interface AuthSessionPayload {
  accessToken: string;
  refreshToken: string;
  expiresAt: number; // epoch ms
  user: SessionUser;
}

export interface PkceStatePayload {
  codeVerifier: string;
  state: string;
  redirectTo: string;
}

export interface CookieOptions {
  httpOnly: true;
  secure: boolean;
  sameSite: "strict" | "lax";
  path: string;
  maxAge: number;
}

function getSessionSecretKey(): Buffer {
  const secret = process.env.WORKBENCH_SESSION_SECRET;
  if (!secret) {
    if (process.env.NODE_ENV === "production") {
      throw new Error("WORKBENCH_SESSION_SECRET must be set in production.");
    }
    return crypto.createHash("sha256").update("dev-ops-workbench-ephemeral-key").digest();
  }
  return crypto.createHash("sha256").update(secret).digest();
}

/**
 * Encrypts a JSON-serializable session payload with AES-256-GCM so tokens
 * stored in HttpOnly cookies are tamper-evident and confidential.
 */
export function sealSessionPayload<T>(payload: T): string {
  const key = getSessionSecretKey();
  const iv = crypto.randomBytes(12);
  const cipher = crypto.createCipheriv("aes-256-gcm", key, iv);
  const plaintext = Buffer.from(JSON.stringify(payload), "utf8");
  const encrypted = Buffer.concat([cipher.update(plaintext), cipher.final()]);
  const tag = cipher.getAuthTag();
  return Buffer.concat([iv, tag, encrypted]).toString("base64url");
}

/**
 * Decrypts and verifies an AES-256-GCM sealed cookie payload. Returns null on tampering or expiry.
 */
export function unsealSessionPayload<T>(sealed: string | undefined): T | null {
  if (!sealed) return null;
  try {
    const raw = Buffer.from(sealed, "base64url");
    if (raw.length < 28) return null;
    const iv = raw.subarray(0, 12);
    const tag = raw.subarray(12, 28);
    const ciphertext = raw.subarray(28);
    const key = getSessionSecretKey();
    const decipher = crypto.createDecipheriv("aes-256-gcm", key, iv);
    decipher.setAuthTag(tag);
    const decrypted = Buffer.concat([decipher.update(ciphertext), decipher.final()]);
    return JSON.parse(decrypted.toString("utf8")) as T;
  } catch {
    return null;
  }
}

export function buildCookieOptions(
  maxAgeSeconds: number,
  isProduction = process.env.NODE_ENV === "production",
  sameSite: "strict" | "lax" = "strict",
): CookieOptions {
  return {
    httpOnly: true,
    secure: isProduction,
    sameSite,
    path: "/",
    maxAge: maxAgeSeconds,
  };
}

export function formatSetCookieHeader(
  name: string,
  value: string,
  maxAgeSeconds: number,
  secure = true,
  sameSite: "Strict" | "Lax" = "Strict",
): string {
  const parts = [
    `${name}=${value}`,
    "Path=/",
    `Max-Age=${maxAgeSeconds}`,
    "HttpOnly",
    `SameSite=${sameSite}`,
  ];
  if (secure) {
    parts.push("Secure");
  }
  return parts.join("; ");
}

/**
 * Generates OAuth 2.1 PKCE (S256) verifier, challenge, and CSRF state.
 */
export function generatePkcePair(): {
  codeVerifier: string;
  codeChallenge: string;
  state: string;
} {
  const codeVerifier = crypto.randomBytes(32).toString("base64url");
  const codeChallenge = crypto
    .createHash("sha256")
    .update(codeVerifier)
    .digest("base64url");
  const state = crypto.randomBytes(16).toString("hex");
  return { codeVerifier, codeChallenge, state };
}

/**
 * Generates a W3C Trace Context `traceparent` header (`00-<traceId>-<spanId>-01`)
 * so browser -> BFF -> trade-core-api -> Flowable -> T24 share one end-to-end trace.
 */
export function generateTraceparent(): string {
  const traceId = crypto.randomBytes(16).toString("hex");
  const spanId = crypto.randomBytes(8).toString("hex");
  return `00-${traceId}-${spanId}-01`;
}

export interface OidcConfig {
  issuerUrl: string;
  publicIssuerUrl: string;
  clientId: string;
  clientSecret: string;
  redirectUri: string;
  authorizationEndpoint: string;
  tokenEndpoint: string;
  logoutEndpoint: string;
  jwksUri: string;
}

export function getOidcConfig(): OidcConfig {
  const issuerUrl = (
    process.env.KEYCLOAK_ISSUER_URL ?? "http://localhost:8180/realms/trade-matcher"
  ).replace(/\/+$/, "");
  const publicIssuerUrl = (
    process.env.KEYCLOAK_PUBLIC_ISSUER_URL ?? issuerUrl
  ).replace(/\/+$/, "");
  const baseUrl = (process.env.WORKBENCH_BASE_URL ?? "http://localhost:3000").replace(/\/+$/, "");
  return {
    issuerUrl,
    publicIssuerUrl,
    clientId: process.env.KEYCLOAK_CLIENT_ID ?? "ops-workbench",
    clientSecret: process.env.KEYCLOAK_CLIENT_SECRET ?? "",
    redirectUri: `${baseUrl}/api/auth/callback`,
    authorizationEndpoint: `${publicIssuerUrl}/protocol/openid-connect/auth`,
    tokenEndpoint: `${issuerUrl}/protocol/openid-connect/token`,
    logoutEndpoint: `${publicIssuerUrl}/protocol/openid-connect/logout`,
    jwksUri: `${issuerUrl}/protocol/openid-connect/certs`,
  };
}

const VALID_ROLES = new Set<UserRole>([
  "OPS_MAKER",
  "OPS_CHECKER",
  "RM_VIEWER",
  "OPS_LEAD",
  "PLATFORM_ENG",
  "COMPLIANCE_AUDITOR",
]);

function mapJwtClaimsToUser(payload: {
  sub?: string;
  preferred_username?: string;
  name?: string;
  email?: string;
  realm_access?: { roles?: string[] };
}): SessionUser | null {
  if (!payload.sub) return null;
  const roles = (payload.realm_access?.roles ?? []).filter((r): r is UserRole =>
    VALID_ROLES.has(r as UserRole),
  );
  return {
    id: payload.sub,
    username: payload.preferred_username ?? payload.sub,
    displayName: payload.name ?? payload.preferred_username ?? payload.sub,
    email: payload.email ?? "",
    roles,
  };
}

/**
 * Extracts SessionUser from a Keycloak OIDC JWT access token payload without verifying signature.
 * Only for unit tests or after signature verification.
 */
export function parseJwtUser(accessToken: string): SessionUser | null {
  try {
    const parts = accessToken.split(".");
    if (parts.length !== 3 || !parts[1]) return null;
    const payload = JSON.parse(Buffer.from(parts[1], "base64url").toString("utf8")) as {
      sub?: string;
      preferred_username?: string;
      name?: string;
      email?: string;
      realm_access?: { roles?: string[] };
    };
    return mapJwtClaimsToUser(payload);
  } catch {
    return null;
  }
}

const jwksCache = new Map<string, ReturnType<typeof createRemoteJWKSet>>();

function getJwks(jwksUri: string): ReturnType<typeof createRemoteJWKSet> {
  let cached = jwksCache.get(jwksUri);
  if (!cached) {
    cached = createRemoteJWKSet(new URL(jwksUri));
    jwksCache.set(jwksUri, cached);
  }
  return cached;
}

/**
 * Cryptographically verifies a Keycloak OIDC access token via JWKS (`jose`),
 * validating `issuer` and optional `audience`, then extracts SessionUser.
 */
export async function verifyAndParseJwtUser(accessToken: string): Promise<SessionUser | null> {
  if (process.env.NODE_ENV !== "production" && process.env.OIDC_SKIP_JWKS_VERIFY === "true") {
    return parseJwtUser(accessToken);
  }

  const cfg = getOidcConfig();
  const allowedIssuers = Array.from(new Set([cfg.issuerUrl, cfg.publicIssuerUrl]));
  const audience = process.env.KEYCLOAK_AUDIENCE?.trim() || undefined;

  try {
    const { payload } = await jwtVerify(accessToken, getJwks(cfg.jwksUri), {
      issuer: allowedIssuers,
      ...(audience ? { audience } : {}),
    });
    return mapJwtClaimsToUser(
      payload as {
        sub?: string;
        preferred_username?: string;
        name?: string;
        email?: string;
        realm_access?: { roles?: string[] };
      },
    );
  } catch {
    return null;
  }
}

export function isSessionExpired(session: AuthSessionPayload, skewMs = 30_000): boolean {
  return Date.now() + skewMs >= session.expiresAt;
}

export async function refreshOidcSession(
  session: AuthSessionPayload,
): Promise<AuthSessionPayload | null> {
  if (!session.refreshToken) return null;
  const cfg = getOidcConfig();
  const body = new URLSearchParams({
    grant_type: "refresh_token",
    client_id: cfg.clientId,
    refresh_token: session.refreshToken,
  });
  if (cfg.clientSecret) {
    body.set("client_secret", cfg.clientSecret);
  }

  try {
    const res = await fetch(cfg.tokenEndpoint, {
      method: "POST",
      headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: body.toString(),
      cache: "no-store",
      signal: AbortSignal.timeout(10_000),
    });
    if (!res.ok) return null;
    const tokenData = (await res.json()) as {
      access_token: string;
      refresh_token?: string;
      expires_in?: number;
    };
    const user = await verifyAndParseJwtUser(tokenData.access_token);
    if (!user) return null;
    return {
      accessToken: tokenData.access_token,
      refreshToken: tokenData.refresh_token ?? session.refreshToken,
      expiresAt: Date.now() + (tokenData.expires_in ?? 900) * 1000,
      user,
    };
  } catch {
    return null;
  }
}
