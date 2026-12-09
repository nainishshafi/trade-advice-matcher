import type { Metadata } from "next";
import { cookies } from "next/headers";
import React from "react";
import { RoleGuardNav } from "@/components/layout/RoleGuardNav";
import {
  type AuthSessionPayload,
  SESSION_COOKIE_NAME,
  unsealSessionPayload,
} from "@/lib/auth";

export const metadata: Metadata = {
  title: "Trade Advice Ops Workbench",
  description: "Bespoke Security Order & Execution Advice Validation Workbench",
};

export default async function RootLayout({
  children,
}: Readonly<{
  children: React.ReactNode;
}>) {
  const cookieStore = await cookies();
  const rawSession = cookieStore.get(SESSION_COOKIE_NAME)?.value;
  const session = unsealSessionPayload<AuthSessionPayload>(rawSession);

  return (
    <html lang="en">
      <body
        style={{
          margin: 0,
          fontFamily: "system-ui, -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif",
          backgroundColor: "#f1f5f9",
          color: "#0f172a",
        }}
      >
        <RoleGuardNav user={session?.user ?? null} />
        <main style={{ maxWidth: "1440px", margin: "0 auto", padding: "20px 24px" }}>
          {children}
        </main>
      </body>
    </html>
  );
}
