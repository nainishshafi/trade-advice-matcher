import { NextRequest, NextResponse } from "next/server";
import {
  type AuthSessionPayload,
  buildCookieOptions,
  generatePkcePair,
  getOidcConfig,
  isSessionExpired,
  PKCE_COOKIE_NAME,
  type PkceStatePayload,
  refreshOidcSession,
  sealSessionPayload,
  SESSION_COOKIE_NAME,
  unsealSessionPayload,
  verifyAndParseJwtUser,
} from "@/lib/auth";
import { resolveDevPersona } from "@/lib/dev-personas";
import { isTimeoutError } from "@/lib/rbac";

function getAction(params: { nextauth?: string[] }): string {
  return params.nextauth?.[0] ?? "session";
}

function isDevAuthBypassEnabled(): boolean {
  return process.env.NODE_ENV !== "production" && process.env.WORKBENCH_DEV_AUTH_BYPASS === "true";
}

function buildDevSessionPayload(personaId?: string | null): AuthSessionPayload {
  const persona = resolveDevPersona(personaId);
  return {
    accessToken: "dev-local-access-token",
    refreshToken: "",
    expiresAt: Date.now() + 1000 * 60 * 60 * 8,
    user: {
      id: persona.id,
      username: persona.id,
      displayName: persona.displayName,
      email: persona.email,
      roles: persona.roles,
    },
  };
}

export async function GET(
  request: NextRequest,
  context: { params: Promise<{ nextauth?: string[] }> },
): Promise<NextResponse> {
  const { nextauth } = await context.params;
  const action = getAction({ nextauth });
  const cfg = getOidcConfig();

  if (action === "login") {
    const redirectTo = request.nextUrl.searchParams.get("redirectTo") ?? "/";
    const safeRedirect =
      redirectTo.startsWith("/") && !redirectTo.startsWith("//") && !redirectTo.startsWith("/\\")
        ? redirectTo
        : "/";

    if (isDevAuthBypassEnabled()) {
      const devUser = request.nextUrl.searchParams.get("devUser");
      const targetUrl = new URL(safeRedirect, request.nextUrl.origin);
      const response = NextResponse.redirect(targetUrl);
      response.cookies.set(
        SESSION_COOKIE_NAME,
        sealSessionPayload(buildDevSessionPayload(devUser)),
        buildCookieOptions(60 * 60 * 8),
      );
      return response;
    }

    const { codeVerifier, codeChallenge, state } = generatePkcePair();

    const authUrl = new URL(cfg.authorizationEndpoint);
    authUrl.searchParams.set("client_id", cfg.clientId);
    authUrl.searchParams.set("response_type", "code");
    authUrl.searchParams.set("scope", "openid profile email");
    authUrl.searchParams.set("redirect_uri", cfg.redirectUri);
    authUrl.searchParams.set("state", state);
    authUrl.searchParams.set("code_challenge", codeChallenge);
    authUrl.searchParams.set("code_challenge_method", "S256");

    const sealedPkce = sealSessionPayload<PkceStatePayload>({
      codeVerifier,
      state,
      redirectTo: safeRedirect,
    });

    const response = NextResponse.redirect(authUrl.toString());
    response.cookies.set(PKCE_COOKIE_NAME, sealedPkce, buildCookieOptions(300, undefined, "lax"));
    return response;
  }

  if (action === "callback") {
    const code = request.nextUrl.searchParams.get("code");
    const state = request.nextUrl.searchParams.get("state");
    const pkceCookie = request.cookies.get(PKCE_COOKIE_NAME)?.value;
    const pkceState = unsealSessionPayload<PkceStatePayload>(pkceCookie);

    if (!code || !state || !pkceState || pkceState.state !== state) {
      return NextResponse.json({ error: "Invalid OIDC PKCE state or authorization code." }, { status: 400 });
    }

    const body = new URLSearchParams({
      grant_type: "authorization_code",
      client_id: cfg.clientId,
      redirect_uri: cfg.redirectUri,
      code,
      code_verifier: pkceState.codeVerifier,
    });
    if (cfg.clientSecret) {
      body.set("client_secret", cfg.clientSecret);
    }

    let tokenRes: Response;
    try {
      tokenRes = await fetch(cfg.tokenEndpoint, {
        method: "POST",
        headers: { "Content-Type": "application/x-www-form-urlencoded" },
        body: body.toString(),
        cache: "no-store",
        signal: AbortSignal.timeout(10_000),
      });
    } catch (err) {
      if (isTimeoutError(err)) {
        return NextResponse.json(
          { error: "OIDC_TIMEOUT", detail: "Identity provider token exchange timed out." },
          { status: 504 },
        );
      }
      return NextResponse.json(
        { error: "OIDC_UNAVAILABLE", detail: "Unable to reach identity provider." },
        { status: 502 },
      );
    }

    if (!tokenRes.ok) {
      return NextResponse.json({ error: "Keycloak token exchange failed." }, { status: 401 });
    }

    const tokenData = (await tokenRes.json()) as {
      access_token: string;
      refresh_token?: string;
      expires_in?: number;
    };

    const user = await verifyAndParseJwtUser(tokenData.access_token);
    if (!user) {
      return NextResponse.json({ error: "Invalid OIDC access token claims." }, { status: 401 });
    }

    const sessionPayload: AuthSessionPayload = {
      accessToken: tokenData.access_token,
      refreshToken: tokenData.refresh_token ?? "",
      expiresAt: Date.now() + (tokenData.expires_in ?? 900) * 1000,
      user,
    };

    const targetUrl = new URL(pkceState.redirectTo, request.nextUrl.origin);
    const response = NextResponse.redirect(targetUrl);
    response.cookies.set(
      SESSION_COOKIE_NAME,
      sealSessionPayload(sessionPayload),
      buildCookieOptions(60 * 60 * 8),
    );
    response.cookies.delete(PKCE_COOKIE_NAME);
    return response;
  }

  if (action === "logout") {
    return NextResponse.json(
      { error: "Method not allowed. Use POST /api/auth/logout." },
      { status: 405, headers: { Allow: "POST" } },
    );
  }

  // Default: return current authenticated user profile (never tokens).
  const devBypass = isDevAuthBypassEnabled();
  const rawCookie = request.cookies.get(SESSION_COOKIE_NAME)?.value;
  let session = unsealSessionPayload<AuthSessionPayload>(rawCookie);
  if (!session) {
    if (devBypass) {
      const devSession = buildDevSessionPayload();
      const okRes = NextResponse.json({ authenticated: true, devAuthBypass: true, user: devSession.user });
      okRes.cookies.set(SESSION_COOKIE_NAME, sealSessionPayload(devSession), buildCookieOptions(60 * 60 * 8));
      return okRes;
    }
    return NextResponse.json({ authenticated: false, user: null }, { status: 401 });
  }

  if (isSessionExpired(session)) {
    const refreshed = await refreshOidcSession(session);
    if (!refreshed) {
      const expiredRes = NextResponse.json({ authenticated: false, user: null }, { status: 401 });
      expiredRes.cookies.delete(SESSION_COOKIE_NAME);
      return expiredRes;
    }
    session = refreshed;
    const okRes = NextResponse.json({ authenticated: true, devAuthBypass: devBypass, user: session.user });
    okRes.cookies.set(SESSION_COOKIE_NAME, sealSessionPayload(session), buildCookieOptions(60 * 60 * 8));
    return okRes;
  }

  return NextResponse.json({ authenticated: true, devAuthBypass: devBypass, user: session.user });
}

export async function POST(
  request: NextRequest,
  context: { params: Promise<{ nextauth?: string[] }> },
): Promise<NextResponse> {
  const { nextauth } = await context.params;
  const action = getAction({ nextauth });
  if (action === "logout") {
    if (isDevAuthBypassEnabled()) {
      const response = NextResponse.redirect(request.nextUrl.origin, { status: 303 });
      response.cookies.delete(SESSION_COOKIE_NAME);
      response.cookies.delete(PKCE_COOKIE_NAME);
      return response;
    }

    const cfg = getOidcConfig();
    const logoutUrl = new URL(cfg.logoutEndpoint);
    logoutUrl.searchParams.set("client_id", cfg.clientId);
    logoutUrl.searchParams.set("post_logout_redirect_uri", request.nextUrl.origin);

    const response = NextResponse.redirect(logoutUrl.toString(), { status: 303 });
    response.cookies.delete(SESSION_COOKIE_NAME);
    response.cookies.delete(PKCE_COOKIE_NAME);
    return response;
  }
  return NextResponse.json({ error: "Method not allowed" }, { status: 405 });
}
