import { describe, expect, it } from "vitest";
import {
  classifyFieldSeverity,
  evaluateFourEyesGuard,
  groupCanonicalFieldsBySeverity,
  normalizeViewportRectToBbox,
  scaleBboxToViewport,
  validateEmailDraftPolicy,
} from "../triage";
import type { CanonicalTradeJson, FieldCitation, ValidationCheckResult } from "../types";

const BASE_CANONICAL: CanonicalTradeJson = {
  trade_reference_id: "BRK-2026-99182",
  instrument_type: "STRUCTURED_NOTE",
  sub_product_type: "AUTOCALL_NOTE",
  isin: "XS2910482719",
  client_portfolio_id: "PF-884120",
  buy_sell_direction: "BUY",
  trade_date: "2026-12-08",
  settlement_date: "2026-12-15",
  notional: { amount: "5000000.00", currency: "USD" },
  price_or_level: "99.5000",
  settlement_amount: { amount: "4975000.00", currency: "USD" },
  counterparty_ssi: {
    bic: "UBSWCHZH80A",
    depository: "EUROCLEAR",
    account_or_iban: "EC-9910244",
  },
  issuer_template_id: "UBS_AUTOCALL_V3",
  product_terms: {
    issuer_name: "UBS AG",
    underlying_basket: ["SPX", "SX5E"],
    initial_fixing_date: "2026-12-08",
    maturity_date: "2028-12-15",
    knock_in_barrier: "65.00",
    settlement_type: "CASH",
  },
};

function makeCitation(fieldName: string, overrides: Partial<FieldCitation> = {}): FieldCitation {
  return {
    id: `cit-${fieldName}`,
    payload_id: "payload-1",
    field_name: fieldName,
    document_hash: "a".repeat(64),
    page_number: 1,
    bbox: [0.1, 0.2, 0.4, 0.25],
    verbatim_text_span: "sample text",
    confidence_score: 0.98,
    citation_status: "VERIFIED",
    ...overrides,
  };
}

describe("Green / Amber / Red triage classification", () => {
  it("classifies verified high-confidence fields with no warnings or failed checks as GREEN", () => {
    const severity = classifyFieldSeverity({
      citation: makeCitation("isin", { confidence_score: 0.95 }),
      failedChecks: [],
      warnings: [],
    });
    expect(severity).toBe("GREEN");
  });

  it("classifies low-confidence or warned fields as AMBER", () => {
    expect(
      classifyFieldSeverity({
        citation: makeCitation("price_or_level", { confidence_score: 0.78 }),
        failedChecks: [],
        warnings: [],
      }),
    ).toBe("AMBER");

    expect(
      classifyFieldSeverity({
        citation: makeCitation("product_terms.knock_in_barrier", { confidence_score: 0.97 }),
        failedChecks: [],
        warnings: [
          {
            issuer_template_id: "UBS_AUTOCALL_V3",
            field_name: "product_terms.knock_in_barrier",
            error_count_7d: 3,
            last_rejection_reason: "Check footnote 2",
            guidance_text: "Verify European vs American barrier in footnote.",
          },
        ],
      }),
    ).toBe("AMBER");
  });

  it("classifies BAD_CITATION, MISSING citation, or failed checks as RED", () => {
    expect(
      classifyFieldSeverity({
        citation: null,
        failedChecks: [],
        warnings: [],
      }),
    ).toBe("RED");

    expect(
      classifyFieldSeverity({
        citation: makeCitation("isin", { citation_status: "BAD_CITATION" }),
        failedChecks: [],
        warnings: [],
      }),
    ).toBe("RED");

    const failedCheck: ValidationCheckResult = {
      id: "chk-1",
      trade_case_id: "case-1",
      check_category: "DETERMINISTIC_GUARD",
      rule_id: "GUARD-MATH-001",
      passed: false,
      hard_stop: true,
      discrepancy_detail: { field_name: "settlement_amount.amount", expected: "4975000.00", actual: "4900000.00" },
      executed_at: "2026-12-09T00:00:00Z",
    };

    expect(
      classifyFieldSeverity({
        citation: makeCitation("settlement_amount.amount", { confidence_score: 0.99 }),
        failedChecks: [failedCheck],
        warnings: [],
      }),
    ).toBe("RED");
  });

  it("groups canonical fields into red, amber, and green buckets", () => {
    const citations: FieldCitation[] = [
      makeCitation("isin", { confidence_score: 0.99, citation_status: "VERIFIED" }),
      makeCitation("price_or_level", { confidence_score: 0.72, citation_status: "VERIFIED" }),
      makeCitation("trade_date", { confidence_score: 0.99, citation_status: "BAD_CITATION" }),
    ];

    const checks: ValidationCheckResult[] = [
      {
        id: "chk-blotter",
        trade_case_id: "case-1",
        check_category: "BLOTTER_RECON",
        rule_id: "T24-BLOTTER-01",
        passed: false,
        hard_stop: false,
        discrepancy_detail: { field_name: "isin", message: "ISIN mismatch with T24 blotter" },
        executed_at: "2026-12-09T00:00:00Z",
      },
    ];

    const grouped = groupCanonicalFieldsBySeverity({
      canonical: BASE_CANONICAL,
      citations,
      checks,
    });

    expect(grouped.red.some((f) => f.fieldName === "isin")).toBe(true);
    expect(grouped.red.some((f) => f.fieldName === "trade_date")).toBe(true);
    expect(grouped.amber.some((f) => f.fieldName === "price_or_level")).toBe(true);
    expect(grouped.green.length).toBe(0);

    // Now verify with verified citations for all fields and a passing check
    const allCitations = [
      ...citations.filter((c) => c.field_name !== "trade_date"),
      makeCitation("trade_date", { confidence_score: 0.99, citation_status: "VERIFIED" }),
      makeCitation("trade_reference_id"),
    ];
    const grouped2 = groupCanonicalFieldsBySeverity({
      canonical: BASE_CANONICAL,
      citations: allCitations,
      checks: [],
    });
    expect(grouped2.green.some((f) => f.fieldName === "isin")).toBe(true);
    expect(grouped2.green.some((f) => f.fieldName === "trade_date")).toBe(true);
  });
});

describe("4-Eyes UI Guard (checker_id != maker_id && checker_id !== 'SYSTEM')", () => {
  it("allows independent human checker to approve a human maker's staged trade", () => {
    const res = evaluateFourEyesGuard("checker-alice", "maker-bob");
    expect(res.allowed).toBe(true);
    expect(res.reason).toBeNull();
  });

  it("allows independent human checker to approve an AUTO_STAGED trade (maker_id = null or SYSTEM)", () => {
    expect(evaluateFourEyesGuard("checker-alice", null).allowed).toBe(true);
    expect(evaluateFourEyesGuard("checker-alice", "SYSTEM").allowed).toBe(true);
  });

  it("blocks self-approval when checker_id equals maker_id", () => {
    const res = evaluateFourEyesGuard("ops-user-1", "ops-user-1");
    expect(res.allowed).toBe(false);
    expect(res.reason).toContain("4-eyes violation");
  });

  it("blocks release when checker_id is 'SYSTEM' or empty", () => {
    expect(evaluateFourEyesGuard("SYSTEM", "maker-bob").allowed).toBe(false);
    expect(evaluateFourEyesGuard("", "maker-bob").allowed).toBe(false);
    expect(evaluateFourEyesGuard(null, null).allowed).toBe(false);
  });
});

describe("Normalized 0..1 [x1, y1, x2, y2] bbox scaling", () => {
  it("scales normalized coordinates to viewport pixels", () => {
    const rect = scaleBboxToViewport([0.1, 0.2, 0.5, 0.6], 800, 1000);
    expect(rect).toEqual({
      left: 80,
      top: 200,
      width: 320,
      height: 400,
    });
  });

  it("clamps out-of-bounds and inverted coordinates safely", () => {
    const rect = scaleBboxToViewport([1.5, 0.8, -0.2, 0.3], 500, 1000);
    expect(rect).toEqual({
      left: 0,
      top: 300,
      width: 500,
      height: 500,
    });
  });

  it("returns zero rect for non-positive viewport dimensions", () => {
    expect(scaleBboxToViewport([0.1, 0.2, 0.3, 0.4], 0, 1000)).toEqual({
      left: 0,
      top: 0,
      width: 0,
      height: 0,
    });
  });

  it("round-trips pixel drag rectangles back to normalized 0..1 bbox", () => {
    const original = [0.125, 0.25, 0.625, 0.75] as const;
    const viewport = scaleBboxToViewport(original, 800, 1200);
    const roundTripped = normalizeViewportRectToBbox(viewport, 800, 1200);
    expect(roundTripped).toEqual([0.125, 0.25, 0.625, 0.75]);
  });
});

describe("Email draft policy validation (external URL & tracking image blocking)", () => {
  it("allows clean discrepancy query emails with no external URLs or images", () => {
    const res = validateEmailDraftPolicy({
      recipients: ["broker-desk@ubs.example"],
      subject: "Discrepancy Query: BRK-2026-99182 (XS2910482719)",
      body_markdown:
        "Dear Desk,\n\nPlease confirm the settlement amount on Page 1 (Section 2): Advice shows 4,975,000.00 USD.\n\nRegards,\nTrade Ops",
    });
    expect(res.valid).toBe(true);
    expect(res.violations).toHaveLength(0);
  });

  it("blocks external http/https/ftp and protocol-relative URLs", () => {
    const resHttps = validateEmailDraftPolicy({
      recipients: ["broker@ubs.example"],
      subject: "Query",
      body_markdown: "Please check https://evil-exfil.example/steal?isin=XS2910482719",
    });
    expect(resHttps.valid).toBe(false);
    expect(resHttps.violations.some((v) => v.includes("External URLs"))).toBe(true);

    const resProtoRel = validateEmailDraftPolicy({
      recipients: ["broker@ubs.example"],
      subject: "Query",
      body_markdown: "Link: //evil-exfil.example/leak",
    });
    expect(resProtoRel.valid).toBe(false);
  });

  it("blocks markdown tracking images, HTML img tags, data/cid URIs, and script tags", () => {
    const mdImg = validateEmailDraftPolicy({
      recipients: ["broker@ubs.example"],
      subject: "Query",
      body_markdown: "Hello ![pixel](https://tracker.example/1x1.png)",
    });
    expect(mdImg.valid).toBe(false);
    expect(mdImg.violations.some((v) => v.includes("tracking images"))).toBe(true);

    const htmlImg = validateEmailDraftPolicy({
      recipients: ["broker@ubs.example"],
      subject: "Query",
      body_markdown: 'Hello <img src="cid:track1" width="1" height="1" />',
    });
    expect(htmlImg.valid).toBe(false);
    expect(htmlImg.violations.some((v) => v.includes("tracking images"))).toBe(true);

    const scriptTag = validateEmailDraftPolicy({
      recipients: ["broker@ubs.example"],
      subject: "Query",
      body_markdown: "<script>alert(1)</script>",
    });
    expect(scriptTag.valid).toBe(false);
    expect(scriptTag.violations.some((v) => v.includes("Active HTML"))).toBe(true);
  });
});
