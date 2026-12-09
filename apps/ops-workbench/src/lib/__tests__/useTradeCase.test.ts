import { describe, expect, it } from "vitest";
import { normalizeTradeCaseDetail } from "@/hooks/useTradeCase";
import { groupCanonicalFieldsBySeverity } from "@/lib/triage";

describe("normalizeTradeCaseDetail + groupCanonicalFieldsBySeverity", () => {
  it("normalizes Core API camelCase TradeCaseDetailResponse without crashing", () => {
    const coreApiPayload = {
      id: "a11999d0-e7e0-4b7d-9793-9ec5354d2074",
      idempotencyKey: "k".repeat(64),
      threadId: "<eam-exec-101@eam.example.com>",
      clientPortfolioId: "PF-554433",
      rmOrderTicketRef: "RM-2026-0043",
      instrumentType: "EAM_EXECUTION",
      subProductType: null,
      issuerTemplateId: null,
      status: "EXCEPTION_QUEUE",
      routingDecision: "EXCEPTION_QUEUE",
      makerId: null,
      checkerId: null,
      t24BookingRef: null,
      flowableProcessId: "e90fd018-f3af-11f1-a63b-00155df2d609",
      createdAt: "2026-12-09T09:07:07.449Z",
      updatedAt: "2026-12-09T09:07:11.741Z",
      latestPayload: {
        payloadId: "p-1",
        attemptNo: 1,
        canonicalJson: JSON.stringify({
          tradeReferenceId: "TRD-A11999D0",
          instrumentType: "EAM_EXECUTION",
          isin: "XS2489102938",
          clientPortfolioId: "PF-554433",
          buySellDirection: "BUY",
          tradeDate: "2026-12-09",
          settlementDate: "2026-12-11",
          notional: { amount: 1000000, currency: "USD" },
          priceOrLevel: 100,
          settlementAmount: { amount: 1000000, currency: "USD" },
          counterpartySsi: {
            bic: "UBSWCHZH80A",
            depository: "EUROCLEAR",
            accountOrIban: "EC-998877",
          },
          productTerms: null,
        }),
        modelId: "qwen3.5:4b",
        modelVersion: "v1",
        createdAt: "2026-12-09T09:07:10.000Z",
      },
      citations: [
        {
          id: "c-1",
          fieldName: "isin",
          documentHash: "h".repeat(64),
          pageNumber: 1,
          bbox: [50, 60, 260, 75],
          verbatimTextSpan: "XS2489102938",
          footnoteSpans: "[]",
          ruleId: "EXTRACTION_V1",
          confidenceScore: 0.96,
          citationStatus: "VERIFIED",
        },
      ],
      checkResults: [
        {
          id: "chk-1",
          checkCategory: "DETERMINISTIC_GUARD",
          ruleId: "ISIN_LUHN",
          passed: true,
          hardStop: false,
          discrepancyDetail: null,
        },
      ],
      correctionDiffs: [],
      emailThread: [
        {
          id: "em-1",
          internetMessageId: "<eam-exec-101@eam.example.com>",
          senderAddress: "desk@eam.example.com",
          subjectNormalized: "eam execution advice - pf-554433",
          receivedAt: "2026-12-09T07:20:00Z",
          rawText: "From: desk@eam.example.com\n\nExternal Asset Manager execution advice.",
        },
      ],
      documents: [
        {
          id: "doc-1",
          sha256Hash: "h".repeat(64),
          filename: "eam_execution_notice.eml",
          mimeType: "message/rfc822",
          pageCount: 1,
          latestAmendment: true,
        },
      ],
    };

    const normalized = normalizeTradeCaseDetail(coreApiPayload);
    expect(normalized.trade_reference_id).toBe("TRD-A11999D0");
    expect(normalized.field_citations).toHaveLength(1);
    expect(normalized.field_citations[0].field_name).toBe("isin");
    expect(normalized.validation_check_results).toHaveLength(1);
    expect(normalized.canonical_json.notional.amount).toBe("1000000");
    expect(normalized.email_thread).toHaveLength(1);
    expect(normalized.email_thread?.[0].raw_text).toContain("External Asset Manager execution advice");

    const grouped = groupCanonicalFieldsBySeverity({
      canonical: normalized.canonical_json,
      citations: normalized.field_citations,
      checks: normalized.validation_check_results,
      warnings: normalized.maker_warnings,
    });
    expect(grouped.green.some((f) => f.fieldName === "isin")).toBe(true);
    expect(grouped.red.length + grouped.amber.length + grouped.green.length).toBeGreaterThan(0);
  });

  it("handles undefined citations and checks without throwing not-iterable", () => {
    const normalized = normalizeTradeCaseDetail({});
    const grouped = groupCanonicalFieldsBySeverity({
      canonical: normalized.canonical_json,
      citations: undefined,
      checks: undefined,
    });
    expect(grouped.red.length).toBeGreaterThan(0);
  });
});
