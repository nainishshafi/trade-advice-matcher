# Implementation Plan: Frontend (`ops-workbench`)

> **Module:** `apps/ops-workbench`  
> **Stack:** React 19, Next.js 15 (App Router + BFF), TypeScript 5.x, PDF.js 4.x  
> **BDD Runner:** `playwright-bdd` (`@hitl`, `@4eyes`, `@templates`, `@security`, `@smoke`)  
> **Aligned Specs:** [REQUIREMENTS.md](../REQUIREMENTS.md) | [ARCHITECTURE.md](../ARCHITECTURE.md) | [SPRINT_PLAN.md](../SPRINT_PLAN.md) | [features/README.md](../features/README.md)

---

## 1. Scope & Responsibilities
The **Operations Workbench** is the single-pane UI for Operations Makers, 4-Eyes Checkers, Operations Leads, Platform Engineers, and Compliance Auditors. It operates behind a Next.js 15 **Backend-for-Frontend (BFF)** so Keycloak OIDC tokens never touch browser `localStorage` or client JS.

### Core Capabilities
1. **OIDC BFF Authentication & RBAC (`SP1-03`):** Keycloak PKCE login flow, `HttpOnly` / `Secure` / `SameSite=Strict` session cookies, and role-gated navigation (`OPS_MAKER`, `OPS_CHECKER`, `RM_VIEWER`, `OPS_LEAD`, `PLATFORM_ENG`, `COMPLIANCE_AUDITOR`).
2. **Annotated Exception Queue (`SP3-04`):** `OPS_MAKER` exception-path-only queue with confidence-gated triage (Green / Amber / Red), side-by-side `PDF.js` viewer with interactive `[x1, y1, x2, y2]` bounding-box highlights, footnote multi-span jumping, and Maker staging.
3. **4-Eyes Checker Release Queue (`SP3-05`):** Independent verification view for both `AUTO_STAGED` (Agent-as-Maker) and `MAKER_STAGED` trades, enforcing `checker_id != maker_id` in UI state and handling `CHECKER_REJECT` (`MAKER_EVALUATION_ERROR`).
4. **Pre-Drafted Discrepancy Email Editor (`SP4-02`):** Editable broker/RM query email pre-populated with exact field mismatches and PDF section citations; blocks external URLs/tracking images and requires explicit Maker/Checker send approval.
5. **Structured Diff Capture & Dwell-Time Telemetry (`SP4-03`, `SP5-03`):** Captures `original_value`, `corrected_value`, user-drawn bounding boxes, `reason_code`, and field/case `dwell_time_ms`; renders inline Checker-to-Maker contextual warnings on high-error `(issuer_template_id, field_name)` pairs.
6. **Template Management Portal (`SP4-04`):** Product Validation & Tolerance Profiles + Broker Source-Mapping Configurator supporting `draft -> Golden Sample dry-run -> 4-eyes admin approval -> versioned publish / rollback`.
7. **Eval & Telemetry Dashboard (`SP6-04`):** Live citation usage (`tasks_missing_citation`, `tasks_ignoring_citation`), token/retry cost ratio, ECE drift, and template quarantine/burn-in status.

---

## 2. Target Directory Structure

```text
apps/ops-workbench/
├── package.json
├── next.config.ts
├── tsconfig.json
├── playwright.config.ts
├── src/
│   ├── app/
│   │   ├── api/auth/[...nextauth]/     # BFF OIDC callback, token refresh, logout
│   │   ├── api/proxy/[...path]/        # Authenticated BFF proxy -> trade-core-api (/api/v1/*)
│   │   ├── exception-queue/            # Maker triage queue & case detail ([id]/page.tsx)
│   │   ├── release-queue/              # 4-Eyes Checker release queue ([id]/page.tsx)
│   │   ├── templates/                  # Product tolerance & broker mapping configurator
│   │   └── evals/                      # Citation, token cost, drift & quarantine dashboard
│   ├── components/
│   │   ├── pdf/
│   │   │   ├── PdfBboxViewer.tsx       # PDF.js canvas + SVG bbox overlay + user-draw mode
│   │   │   └── FootnoteJumpList.tsx    # Multi-span footnote/appendix citation chips
│   │   ├── triage/
│   │   │   ├── FieldTriageCard.tsx     # Green/Amber/Red badge, inline warning, edit + reason_code
│   │   │   ├── T24ReconPanel.tsx       # Blotter diff, Cash, Suitability, SSI check results
│   │   │   └── EmailDraftEditor.tsx    # Pre-drafted broker/RM query email modal/panel
│   │   ├── templates/
│   │   │   ├── MappingRuleBuilder.tsx  # Broker label -> Core Banking field + transform rules
│   │   │   └── DryRunDiffTable.tsx     # Golden Sample dry-run preview before 4-eyes publish
│   │   └── layout/
│   │       └── RoleGuardNav.tsx
│   ├── hooks/
│   │   ├── useDwellTimer.ts            # Tracks active dwell_time_ms per case/field
│   │   └── useTradeCase.ts             # Data fetching & optimistic state for case actions
│   └── lib/
│       ├── auth.ts                     # Server-only OIDC session & cookie helpers
│       └── types.ts                    # TypeScript contracts matching Core Banking JSONB & API
└── tests/
    └── bdd/                            # playwright-bdd step definitions bound to features/04, 06
```

---

## 3. API & BFF Contracts

All browser requests hit Next.js Route Handlers (`/api/proxy/*`), which attach the server-side `RS256` JWT from the `HttpOnly` session cookie before forwarding to `trade-core-api`:

| UI Action | BFF / Core API Endpoint | Payload / Notes |
| :--- | :--- | :--- |
| Load Queue | `GET /api/v1/cases?queue=EXCEPTION\|AUTO_STAGE` | Filtered by role (`OPS_MAKER` vs `OPS_CHECKER`) |
| Load Case Detail | `GET /api/v1/cases/{id}` | Returns `canonical_json`, `field_citation[]`, `validation_check_result[]`, pre-signed MinIO PDF URL, and historical Maker warnings |
| Maker Stage | `POST /api/v1/cases/{id}/maker-stage` | `{ overrides: [{ field_name, corrected_value, user_corrected_bbox, reason_code }], dwell_time_ms }` |
| Checker Release | `POST /api/v1/cases/{id}/checker-release` | Enforces `checker_id != maker_id` |
| Checker Reject | `POST /api/v1/cases/{id}/checker-reject` | `{ corrections[], rejection_reason }` -> triggers `MAKER_EVALUATION_ERROR` |
| Send Query Email | `POST /api/v1/cases/{id}/query-email` | `{ recipients, subject, body_markdown }` |
| Manage Templates | `GET/PUT /api/v1/templates/{issuerTemplateId}` | Draft, Golden Sample dry-run, 4-eyes publish, rollback |
| Eval Telemetry | `GET /api/v1/evals/telemetry` | Citation rates, token/retry ratios, quarantine & burn-in state |

---

## 4. Phased Implementation Tasks

### Phase 1: MVP Workbench (Sprints 1 & 3)
1. **Scaffold & Auth (`SP1-03`):** Initialize Next.js 15 App Router + TypeScript strict mode; implement Keycloak OIDC BFF login, refresh rotation, and RBAC route middleware (`NFR-8.1e`).
2. **PDF.js Bounding-Box Viewer (`SP3-04`):** Build `PdfBboxViewer.tsx` to render pre-signed MinIO PDFs, normalize `[x1, y1, x2, y2]` coordinates (`0..1`) to canvas viewport, auto-scroll on field click, and render `footnote_spans` (`FR-6.2`, `FR-4.8`).
3. **Annotated Exception Queue (`SP3-04`):** Build queue list + detail split view; group fields into **Green** (collapsed by default), **Amber** (low confidence), and **Red** (guard/`BAD_CITATION`/T24 failure) (`FR-6.1`).
4. **4-Eyes Checker Release Queue (`SP3-05`):** Build independent Checker view showing Auto-Staged and Maker-Staged trades; disable/block self-approval if current user matches `maker_id` (`FR-6.4`).

### Phase 2: Email Drafts, Diff Capture & Templates (Sprint 4)
5. **Pre-Drafted Email Editor (`SP4-02`):** Integrate `EmailDraftEditor.tsx` with cited discrepancy snippets and explicit send confirmation (`FR-4.2`, Out-of-Scope automated sending guard).
6. **Structured Diff & Dwell-Time Capture (`SP4-03`):** Add interactive bounding-box drawing mode in `PdfBboxViewer.tsx`, mandatory `reason_code` selector (`OCR_ERROR`, `LAYOUT_MISINTERPRETATION`, `BROKER_AMENDMENT`, `BLOTTER_STALE`), and `useDwellTimer.ts` (`FR-6.3`, `FR-7.4`).
7. **Template Management UI (`SP4-04`):** Build Product Validation & Tolerance Profile editor and Broker Source-Mapping Configurator with Golden Sample dry-run diff preview and 4-eyes publish/rollback (`FR-4.1`, `FR-4.2`).

### Phase 3: Feedback Warnings & Telemetry Dashboard (Sprints 5 & 6)
8. **Inline Checker-to-Maker Warnings (`SP5-03`):** Display contextual warning banners on fields with recurring `MAKER_EVALUATION_ERROR` history (`FR-7.4`, `FR-7.5`).
9. **Eval & Telemetry Dashboard (`SP6-04`):** Build charts/tables for `tasks_missing_citation`, `tasks_ignoring_citation`, `retry_token_ratio`, per-template quarantine status, and 20-trade burn-in countdown (`FR-5.7`–`FR-5.9`, `FR-7.9`).

---

## 5. Testing & Verification Strategy
* **Unit / Component Tests:** Vitest + React Testing Library + MSW v2 mocking `/api/proxy/*` (test Green/Amber/Red grouping, dwell-time capture, `checker_id != maker_id` UI guard, and bbox coordinate scaling).
* **BDD E2E Tests (`playwright-bdd`):** Bind scenarios in [04_risk_based_routing_and_hitl_4eyes.feature](../features/04_risk_based_routing_and_hitl_4eyes.feature), [06_template_management_and_evals.feature](../features/06_template_management_and_evals.feature), and [08_ai_security_and_owasp_safeguards.feature](../features/08_ai_security_and_owasp_safeguards.feature) using tags `@hitl`, `@4eyes`, `@templates`, `@security`, `@smoke`.
* **Security Check:** Verify zero Keycloak tokens in browser storage (`HttpOnly`, `Secure`, `SameSite=Strict` cookies only), zero external URL/image rendering in `EmailDraftEditor`, and zero raw PII leaked in client-side telemetry.
