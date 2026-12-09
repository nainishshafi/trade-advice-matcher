import { NextRequest } from "next/server";
import { afterEach, describe, expect, it, vi } from "vitest";
import { GET, POST } from "../../app/api/proxy/[...path]/route";
import { sealSessionPayload, SESSION_COOKIE_NAME } from "../auth";

function makeSessionCookie(): string {
  return sealSessionPayload({
    accessToken: "test-access-token",
    refreshToken: "test-refresh-token",
    expiresAt: Date.now() + 600_000,
    user: {
      id: "maker-1",
      username: "maker1",
      displayName: "Maker One",
      email: "maker1@bank.local",
      roles: ["OPS_MAKER"],
    },
  });
}

function makeRequest(
  path: string,
  init: { method?: string; headers?: Record<string, string>; body?: string; withSession?: boolean } = {},
): NextRequest {
  const headers = new Headers(init.headers);
  if (init.withSession !== false) {
    headers.set("cookie", `${SESSION_COOKIE_NAME}=${makeSessionCookie()}`);
  }
  return new NextRequest(`http://localhost:3000/api/proxy/${path}`, {
    method: init.method ?? "GET",
    headers,
    body: init.body,
  });
}

describe("/api/proxy/[...path] BFF route", () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("rejects path traversal and empty/slash segments with 400", async () => {
    const badSegments = [
      ["cases", "..", "admin"],
      ["cases", "."],
      ["cases", "foo/bar"],
      ["cases", "foo\\bar"],
      ["cases", ""],
    ];

    for (const segments of badSegments) {
      const res = await GET(makeRequest(segments.join("/")), {
        params: Promise.resolve({ path: segments }),
      });
      expect(res.status).toBe(400);
      expect(res.headers.get("Cache-Control")).toBe("no-store, private");
    }
  });

  it("enforces the BFF prefix allowlist (cases, templates, evals)", async () => {
    const res = await GET(makeRequest("admin/users"), {
      params: Promise.resolve({ path: ["admin", "users"] }),
    });
    expect(res.status).toBe(403);
    expect(res.headers.get("Cache-Control")).toBe("no-store, private");
  });

  it("rejects unauthenticated requests with 401 and no-store header", async () => {
    const res = await GET(makeRequest("cases", { withSession: false }), {
      params: Promise.resolve({ path: ["cases"] }),
    });
    expect(res.status).toBe(401);
    expect(res.headers.get("Cache-Control")).toBe("no-store, private");
  });

  it("rejects oversized request bodies with 413", async () => {
    const res = await POST(
      makeRequest("cases/123/maker-stage", {
        method: "POST",
        headers: {
          "content-type": "application/json",
          "content-length": String(3 * 1024 * 1024),
        },
        body: "{}",
      }),
      { params: Promise.resolve({ path: ["cases", "123", "maker-stage"] }) },
    );
    expect(res.status).toBe(413);
    expect(res.headers.get("Cache-Control")).toBe("no-store, private");
  });

  it("validates traceparent, injects Bearer + X-Actor-Id, and sets Cache-Control: no-store, private", async () => {
    const fetchSpy = vi.spyOn(globalThis, "fetch").mockResolvedValueOnce(
      new Response(JSON.stringify({ ok: true }), {
        status: 200,
        headers: { "Content-Type": "application/json" },
      }),
    );

    const res = await GET(
      makeRequest("cases/case-1", {
        headers: { traceparent: "invalid-traceparent" },
      }),
      { params: Promise.resolve({ path: ["cases", "case-1"] }) },
    );

    expect(res.status).toBe(200);
    expect(res.headers.get("Cache-Control")).toBe("no-store, private");
    const responseTp = res.headers.get("X-Traceparent");
    expect(responseTp).toMatch(/^00-[0-9a-f]{32}-[0-9a-f]{16}-01$/);

    expect(fetchSpy).toHaveBeenCalledTimes(1);
    const [targetUrl, init] = fetchSpy.mock.calls[0];
    expect(targetUrl).toBe("http://localhost:8080/api/v1/cases/case-1");
    const forwardedHeaders = init?.headers as Headers;
    expect(forwardedHeaders.get("Authorization")).toBe("Bearer test-access-token");
    expect(forwardedHeaders.get("X-Actor-Id")).toBe("maker-1");
    expect(forwardedHeaders.get("traceparent")).toBe(responseTp);
  });
});
