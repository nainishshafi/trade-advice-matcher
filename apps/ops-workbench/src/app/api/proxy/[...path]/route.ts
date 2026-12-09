import { NextRequest, NextResponse } from "next/server";
import {
  type AuthSessionPayload,
  buildCookieOptions,
  generateTraceparent,
  isSessionExpired,
  refreshOidcSession,
  sealSessionPayload,
  SESSION_COOKIE_NAME,
  unsealSessionPayload,
} from "@/lib/auth";
import { isTimeoutError } from "@/lib/rbac";

const ALLOWED_PATH_PREFIXES = new Set(["cases", "templates", "evals"]);
const ALLOWED_METHODS = new Set(["GET", "POST", "PUT", "DELETE"]);
const TRACEPARENT_PATTERN = /^00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}$/;
const MAX_BODY_BYTES = 2 * 1024 * 1024; // 2 MiB
const NO_STORE_HEADER = { "Cache-Control": "no-store, private" } as const;

function getCoreApiBaseUrl(): string {
  return (process.env.CORE_API_BASE_URL ?? "http://localhost:8080").replace(/\/+$/, "");
}

function resolveTraceparent(raw: string | null): string {
  if (raw && TRACEPARENT_PATTERN.test(raw.trim())) {
    return raw.trim();
  }
  return generateTraceparent();
}

function validatePathSegments(segments: string[] | undefined): string[] | null {
  if (!segments || segments.length === 0) {
    return null;
  }
  for (const segment of segments) {
    if (!segment || segment === "." || segment === ".." || segment.includes("/") || segment.includes("\\")) {
      return null;
    }
  }
  return segments;
}

async function handleProxy(
  request: NextRequest,
  context: { params: Promise<{ path: string[] }> },
): Promise<NextResponse> {
  if (!ALLOWED_METHODS.has(request.method)) {
    return NextResponse.json(
      { error: "METHOD_NOT_ALLOWED", detail: `Method ${request.method} is not permitted.` },
      { status: 405, headers: NO_STORE_HEADER },
    );
  }

  const { path } = await context.params;
  const validSegments = validatePathSegments(path);
  if (!validSegments) {
    return NextResponse.json(
      { error: "INVALID_PATH", detail: "Invalid proxy path segment." },
      { status: 400, headers: NO_STORE_HEADER },
    );
  }

  if (!ALLOWED_PATH_PREFIXES.has(validSegments[0])) {
    return NextResponse.json(
      { error: "FORBIDDEN_PATH", detail: `Proxy prefix '${validSegments[0]}' is not allowlisted.` },
      { status: 403, headers: NO_STORE_HEADER },
    );
  }

  const rawSession = request.cookies.get(SESSION_COOKIE_NAME)?.value;
  let session = unsealSessionPayload<AuthSessionPayload>(rawSession);
  if (!session) {
    return NextResponse.json(
      { error: "UNAUTHORIZED", detail: "Valid BFF session cookie required." },
      { status: 401, headers: NO_STORE_HEADER },
    );
  }

  let refreshedSession: AuthSessionPayload | null = null;
  if (isSessionExpired(session)) {
    refreshedSession = await refreshOidcSession(session);
    if (!refreshedSession) {
      const res = NextResponse.json(
        { error: "SESSION_EXPIRED", detail: "OIDC session expired; please re-authenticate." },
        { status: 401, headers: NO_STORE_HEADER },
      );
      res.cookies.delete(SESSION_COOKIE_NAME);
      return res;
    }
    session = refreshedSession;
  }

  const hasBody = request.method !== "GET" && request.method !== "HEAD";
  const contentLengthHeader = request.headers.get("content-length");
  if (hasBody && contentLengthHeader !== null) {
    const declaredLength = Number(contentLengthHeader);
    if (Number.isFinite(declaredLength) && declaredLength > MAX_BODY_BYTES) {
      return NextResponse.json(
        { error: "PAYLOAD_TOO_LARGE", detail: "Request body exceeds maximum allowed size." },
        { status: 413, headers: NO_STORE_HEADER },
      );
    }
  }

  const body = hasBody ? await request.arrayBuffer() : undefined;
  if (body && body.byteLength > MAX_BODY_BYTES) {
    return NextResponse.json(
      { error: "PAYLOAD_TOO_LARGE", detail: "Request body exceeds maximum allowed size." },
      { status: 413, headers: NO_STORE_HEADER },
    );
  }

  const sanitizedSegments = validSegments.map((segment) => encodeURIComponent(segment));
  const targetUrl = `${getCoreApiBaseUrl()}/api/v1/${sanitizedSegments.join("/")}${request.nextUrl.search}`;

  const traceparent = resolveTraceparent(request.headers.get("traceparent"));
  const forwardHeaders = new Headers();
  forwardHeaders.set("Authorization", `Bearer ${session.accessToken}`);
  forwardHeaders.set("traceparent", traceparent);
  forwardHeaders.set("X-Actor-Id", session.user.id);

  const contentType = request.headers.get("content-type");
  if (contentType) {
    forwardHeaders.set("Content-Type", contentType);
  }
  const accept = request.headers.get("accept");
  if (accept) {
    forwardHeaders.set("Accept", accept);
  }

  let upstream: Response;
  try {
    upstream = await fetch(targetUrl, {
      method: request.method,
      headers: forwardHeaders,
      body,
      cache: "no-store",
      signal: AbortSignal.timeout(10_000),
    });
  } catch (err) {
    if (isTimeoutError(err)) {
      return NextResponse.json(
        { error: "UPSTREAM_TIMEOUT", detail: "Core API request timed out." },
        { status: 504, headers: { ...NO_STORE_HEADER, "X-Traceparent": traceparent } },
      );
    }
    return NextResponse.json(
      { error: "UPSTREAM_UNAVAILABLE", detail: "Unable to reach Core API." },
      { status: 502, headers: { ...NO_STORE_HEADER, "X-Traceparent": traceparent } },
    );
  }

  const responseBody = await upstream.arrayBuffer();
  const response = new NextResponse(responseBody, {
    status: upstream.status,
    headers: {
      ...NO_STORE_HEADER,
      "Content-Type": upstream.headers.get("content-type") ?? "application/json",
      "X-Traceparent": traceparent,
    },
  });

  if (refreshedSession) {
    response.cookies.set(
      SESSION_COOKIE_NAME,
      sealSessionPayload(refreshedSession),
      buildCookieOptions(60 * 60 * 8),
    );
  }

  return response;
}

export const GET = handleProxy;
export const POST = handleProxy;
export const PUT = handleProxy;
export const DELETE = handleProxy;
