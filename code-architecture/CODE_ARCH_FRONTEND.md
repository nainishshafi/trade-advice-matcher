# Code Architecture: Frontend (`ops-workbench`)

> **Stack:** React 19, Next.js 15 (App Router + BFF), TypeScript 5.x, PDF.js 4.x, `playwright-bdd`  
> **Implementation Plan:** [IMPLEMENTATION_PLAN_FRONTEND.md](../plans/IMPLEMENTATION_PLAN_FRONTEND.md) | **System Arch:** [ARCHITECTURE.md](../ARCHITECTURE.md)

---

## 1. Architectural Pattern: BFF + Feature-Sliced Pure UI

The frontend uses a **Backend-for-Frontend (BFF) + Functional Core / Imperative Shell** architecture:

```mermaid
flowchart LR
    Browser["React 19 Client Components<br/>(PdfBboxViewer, FieldTriageCard)"] -->|"Same-origin fetch<br/>(HttpOnly Cookie)"| BFF["Next.js 15 Route Handlers<br/>(/api/auth/*, /api/proxy/*)"]
    BFF -->|"Attaches RS256 JWT<br/>+ OTel Trace"| CoreAPI["trade-core-api<br/>(/api/v1/*)"]
    CoreAPI -->|"Pre-signed URL"| MinIO["MinIO PDFs"]
```

* **Zero Token Exposure:** Browser JS never sees Keycloak access/refresh tokens; the Next.js server layer manages `HttpOnly`, `Secure`, `SameSite=Strict` cookies and forwards `Authorization: Bearer <jwt>` to `trade-core-api`.
* **Pure Rendering (`UI = f(state)`):** Domain triage logic (Green/Amber/Red classification, `checker_id != maker_id` self-approval guard, normalized `[x1, y1, x2, y2]` bbox scaling) lives in pure TypeScript functions under `src/lib/` so it is unit-testable without DOM or network dependencies.

---

## 2. Layer Responsibilities & Dependency Direction

`app/ (Routes & BFF)` ──▶ `components/ (UI)` ──▶ `hooks/ (State & Effects)` ──▶ `lib/ (Pure Types & Helpers)`

| Layer | Purpose | Key Design Rules |
| :--- | :--- | :--- |
| **`src/app/api/auth/`** | Keycloak OIDC PKCE login, token refresh, logout | Server-only; never expose tokens in props or client responses. |
| **`src/app/api/proxy/`** | Authenticated reverse proxy to `trade-core-api` | Reads session cookie, refreshes if expired, propagates W3C `traceparent`. |
| **`src/app/*` (Pages)** | `exception-queue`, `release-queue`, `templates`, `evals` | Server Components fetch initial role/session; interactive workstreams mount Client Components. |
| **`src/components/pdf/`** | `PdfBboxViewer.tsx`, `FootnoteJumpList.tsx` | Renders PDF.js canvas + SVG overlay; converts normalized `0..1` `[x1, y1, x2, y2]` to viewport pixels; supports user-drawn box capture. |
| **`src/components/triage/`** | `FieldTriageCard.tsx`, `T24ReconPanel.tsx`, `EmailDraftEditor.tsx` | Collapses Green fields by default (`FR-6.1`), highlights Amber/Red fields, displays Checker-to-Maker warnings (`FR-7.4`), blocks external URLs/tracking images, and requires explicit approval before sending query emails. |
| **`src/hooks/`** | `useDwellTimer.ts`, `useTradeCase.ts` | Encapsulates active tab/case dwell-time tracking (`dwell_time_ms`) and optimistic mutation/error handling. |
| **`src/lib/`** | `auth.ts`, `types.ts`, pure triage & bbox math | Mirrors `canonical_json`, `field_citation`, and `validation_check_result` contracts from `DATA_ARCHITECTURE.md`. |

---

## 3. How Key Flows Use This Architecture

### 3.1 Side-by-Side Citation Jump & User-Drawn Box (`FR-6.2`, `FR-6.3`)
1. Clicking a field in `FieldTriageCard` updates the active `selectedCitation` state in `exception-queue/[id]`.
2. `PdfBboxViewer` scrolls to `selectedCitation.page_number` and renders the primary `[x1, y1, x2, y2]` rectangle plus any `footnote_spans` chips.
3. If the Maker overrides the value and draws a corrected box, `PdfBboxViewer` normalizes the drag coordinates back to `[0..1]` and passes `user_corrected_bbox` + `reason_code` + `useDwellTimer` `dwell_time_ms` to `POST /api/proxy/cases/{id}/maker-stage`.

### 3.2 4-Eyes UI Guard & Exception-Path Role Split (`FR-6.4`)
* `exception-queue` is reserved for `OPS_MAKER` when Auto-Stage fails; `AUTO_STAGED` trades (Agent-as-Maker) route straight to `release-queue` (`OPS_CHECKER`).
* `release-queue/[id]` compares `session.user.id` against `tradeCase.maker_id`. If equal, the **Release** button is disabled with an inline 4-eyes violation notice (defense-in-depth alongside the Java API and PostgreSQL `CHECK` constraint).

---

## 4. How Testing Binds to the Architecture
* **Pure Logic & Components:** Vitest + React Testing Library + MSW v2 intercept `/api/proxy/*` to test Green/Amber/Red triage, dwell-time recording, and bbox math.
* **BDD (`playwright-bdd`):** Step definitions in `tests/bdd/` drive real browser flows against [04_risk_based_routing_and_hitl_4eyes.feature](../features/04_risk_based_routing_and_hitl_4eyes.feature), [06_template_management_and_evals.feature](../features/06_template_management_and_evals.feature), and [08_ai_security_and_owasp_safeguards.feature](../features/08_ai_security_and_owasp_safeguards.feature) (`@hitl`, `@4eyes`, `@templates`, `@security`, `@smoke`).
