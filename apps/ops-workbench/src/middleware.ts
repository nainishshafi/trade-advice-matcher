import { NextRequest, NextResponse } from "next/server";
import type { AuthSessionPayload } from "@/lib/auth";
import { getAllowedRolesForPath, hasAnyRole } from "@/lib/rbac";
import { unsealSessionPayloadEdge } from "@/lib/session-crypto";

const SESSION_COOKIE_NAME = "ops_wb_session";

export async function middleware(request: NextRequest): Promise<NextResponse> {
  const { pathname, search } = request.nextUrl;
  const allowedRoles = getAllowedRolesForPath(pathname);
  if (!allowedRoles) {
    return NextResponse.next();
  }

  const rawSession = request.cookies.get(SESSION_COOKIE_NAME)?.value;
  const session = await unsealSessionPayloadEdge<AuthSessionPayload>(rawSession);

  if (!session || (Date.now() >= session.expiresAt && !session.refreshToken)) {
    const loginUrl = new URL("/api/auth/login", request.nextUrl.origin);
    loginUrl.searchParams.set("redirectTo", `${pathname}${search}`);
    return NextResponse.redirect(loginUrl);
  }

  if (!hasAnyRole(session.user, allowedRoles)) {
    return NextResponse.json(
      { error: "FORBIDDEN", detail: "Insufficient role permissions for this route." },
      { status: 403 },
    );
  }

  return NextResponse.next();
}

export const config = {
  matcher: [
    "/exception-queue/:path*",
    "/release-queue/:path*",
    "/templates/:path*",
    "/evals/:path*",
  ],
};
