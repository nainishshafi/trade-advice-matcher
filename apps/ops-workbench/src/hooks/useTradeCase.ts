"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import type {
  CanonicalTradeJson,
  EmailDraft,
  EmailThreadMessage,
  FieldCitation,
  HitlCorrectionDiff,
  InstrumentType,
  MakerOverrideInput,
  MakerWarning,
  NormalizedBbox,
  RoutingDecision,
  StructuredProductTerms,
  TradeCaseDetail,
  TradeCaseStatus,
  ValidationCheckCategory,
  ValidationCheckResult,
} from "@/lib/types";

function parseJsonObject<T>(val: unknown, fallback: T): T {
  if (typeof val === "string" && val.trim().length > 0) {
    try {
      return JSON.parse(val) as T;
    } catch {
      return fallback;
    }
  }
  if (val && typeof val === "object") {
    return val as T;
  }
  return fallback;
}

function normalizeCanonical(raw: unknown, fallbackInstrument: InstrumentType): CanonicalTradeJson {
  const src = parseJsonObject<Record<string, unknown>>(raw, {});
  const notionalRaw = (src.notional ?? {}) as Record<string, unknown>;
  const settleRaw = (src.settlement_amount ?? src.settlementAmount ?? {}) as Record<string, unknown>;
  const ssiRaw = (src.counterparty_ssi ?? src.counterpartySsi ?? {}) as Record<string, unknown>;
  const commRaw = (src.commission_retrocession ?? src.commissionRetrocession) as Record<string, unknown> | null | undefined;
  const termsRaw = (src.product_terms ?? src.productTerms ?? {}) as Record<string, unknown>;

  return {
    trade_reference_id: String(src.trade_reference_id ?? src.tradeReferenceId ?? ""),
    instrument_type: (src.instrument_type ?? src.instrumentType ?? fallbackInstrument) as InstrumentType,
    sub_product_type: String(src.sub_product_type ?? src.subProductType ?? ""),
    isin: String(src.isin ?? ""),
    client_portfolio_id: String(src.client_portfolio_id ?? src.clientPortfolioId ?? ""),
    buy_sell_direction: (src.buy_sell_direction ?? src.buySellDirection ?? "BUY") as "BUY" | "SELL",
    trade_date: String(src.trade_date ?? src.tradeDate ?? ""),
    settlement_date: String(src.settlement_date ?? src.settlementDate ?? ""),
    notional: {
      amount: String(notionalRaw.amount ?? ""),
      currency: String(notionalRaw.currency ?? ""),
    },
    price_or_level: String(src.price_or_level ?? src.priceOrLevel ?? ""),
    settlement_amount: {
      amount: String(settleRaw.amount ?? ""),
      currency: String(settleRaw.currency ?? ""),
    },
    counterparty_ssi: {
      bic: String(ssiRaw.bic ?? ""),
      depository: String(ssiRaw.depository ?? ""),
      account_or_iban: String(ssiRaw.account_or_iban ?? ssiRaw.accountOrIban ?? ""),
    },
    commission_retrocession: commRaw
      ? {
          type: String(commRaw.type ?? ""),
          bps: String(commRaw.bps ?? ""),
          payer: String(commRaw.payer ?? ""),
        }
      : null,
    issuer_template_id: String(src.issuer_template_id ?? src.issuerTemplateId ?? ""),
    product_terms: termsRaw as StructuredProductTerms,
  };
}

/**
 * Normalizes both snake_case frontend fixtures and camelCase Core API
 * TradeCaseDetailResponse payloads into TradeCaseDetail.
 */
export function normalizeTradeCaseDetail(raw: unknown): TradeCaseDetail {
  const obj = (raw && typeof raw === "object" ? raw : {}) as Record<string, unknown>;
  const latestPayload = (obj.latestPayload ?? null) as Record<string, unknown> | null;
  const instrumentType = (obj.instrument_type ?? obj.instrumentType ?? "STRUCTURED_NOTE") as InstrumentType;
  const canonicalSource = obj.canonical_json ?? latestPayload?.canonicalJson ?? {};
  const canonical_json = normalizeCanonical(canonicalSource, instrumentType);

  const rawCitations = Array.isArray(obj.field_citations)
    ? obj.field_citations
    : Array.isArray(obj.citations)
      ? obj.citations
      : [];
  const field_citations: FieldCitation[] = rawCitations.map((c: Record<string, unknown>) => ({
    id: String(c.id ?? ""),
    payload_id: String(c.payload_id ?? latestPayload?.payloadId ?? ""),
    field_name: String(c.field_name ?? c.fieldName ?? ""),
    document_hash: String(c.document_hash ?? c.documentHash ?? ""),
    page_number: Number(c.page_number ?? c.pageNumber ?? 1),
    bbox: (Array.isArray(c.bbox) ? c.bbox : [0, 0, 0, 0]) as NormalizedBbox,
    verbatim_text_span: String(c.verbatim_text_span ?? c.verbatimTextSpan ?? ""),
    footnote_spans: parseJsonObject(c.footnote_spans ?? c.footnoteSpans, null),
    rule_id: (c.rule_id ?? c.ruleId ?? null) as string | null,
    confidence_score: Number(c.confidence_score ?? c.confidenceScore ?? 0),
    citation_status: (c.citation_status ?? c.citationStatus ?? "MISSING") as FieldCitation["citation_status"],
  }));

  const rawChecks = Array.isArray(obj.validation_check_results)
    ? obj.validation_check_results
    : Array.isArray(obj.checkResults)
      ? obj.checkResults
      : [];
  const validation_check_results: ValidationCheckResult[] = rawChecks.map((chk: Record<string, unknown>) => ({
    id: String(chk.id ?? ""),
    trade_case_id: String(chk.trade_case_id ?? obj.id ?? ""),
    payload_id: (chk.payload_id ?? latestPayload?.payloadId ?? null) as string | null,
    check_category: (chk.check_category ?? chk.checkCategory ?? "DETERMINISTIC_GUARD") as ValidationCheckCategory,
    rule_id: String(chk.rule_id ?? chk.ruleId ?? ""),
    passed: Boolean(chk.passed),
    hard_stop: Boolean(chk.hard_stop ?? chk.hardStop),
    discrepancy_detail: parseJsonObject(chk.discrepancy_detail ?? chk.discrepancyDetail, null),
    executed_at: String(chk.executed_at ?? obj.updatedAt ?? obj.updated_at ?? ""),
  }));

  const rawDiffs = Array.isArray(obj.prior_diffs)
    ? obj.prior_diffs
    : Array.isArray(obj.correctionDiffs)
      ? obj.correctionDiffs
      : [];
  const prior_diffs: HitlCorrectionDiff[] = rawDiffs.map((d: Record<string, unknown>) => ({
    id: d.id ? String(d.id) : undefined,
    field_name: String(d.field_name ?? d.fieldName ?? ""),
    original_value: (d.original_value ?? d.originalValue ?? null) as string | null,
    corrected_value: (d.corrected_value ?? d.correctedValue ?? null) as string | null,
    reason_code: (d.reason_code ?? d.reasonCode ?? "OCR_ERROR") as HitlCorrectionDiff["reason_code"],
    actor_id: d.actor_id ? String(d.actor_id) : d.actorId ? String(d.actorId) : undefined,
    actor_role: (d.actor_role ?? d.actorRole) as "MAKER" | "CHECKER" | undefined,
    dwell_time_ms: Number(d.dwell_time_ms ?? d.dwellTimeMs ?? 0),
    verified_by_checker_id: (d.verified_by_checker_id ?? d.verifiedByCheckerId ?? null) as string | null,
  }));

  const rawEmails = Array.isArray(obj.email_thread)
    ? obj.email_thread
    : Array.isArray(obj.emailThread)
      ? obj.emailThread
      : [];
  const email_thread: EmailThreadMessage[] = rawEmails.map((m: Record<string, unknown>) => ({
    id: String(m.id ?? ""),
    internet_message_id: String(m.internet_message_id ?? m.internetMessageId ?? ""),
    sender_address: String(m.sender_address ?? m.senderAddress ?? ""),
    subject_normalized: String(m.subject_normalized ?? m.subjectNormalized ?? ""),
    received_at: String(m.received_at ?? m.receivedAt ?? ""),
    raw_text: (m.raw_text ?? m.rawText ?? null) as string | null,
  }));

  const docs = Array.isArray(obj.documents) ? (obj.documents as Array<Record<string, unknown>>) : [];
  const firstDoc = docs[0];
  const has_pdf =
    docs.length > 0
      ? docs.some((d) => String(d.mimeType ?? "").toLowerCase().includes("pdf"))
      : true;

  return {
    id: String(obj.id ?? ""),
    trade_reference_id: String(obj.trade_reference_id ?? canonical_json.trade_reference_id ?? ""),
    instrument_type: instrumentType,
    sub_product_type: (obj.sub_product_type ?? obj.subProductType ?? null) as string | null,
    issuer_template_id: (obj.issuer_template_id ?? obj.issuerTemplateId ?? null) as string | null,
    status: (obj.status ?? "EXCEPTION_QUEUE") as TradeCaseStatus,
    routing_decision: (obj.routing_decision ?? obj.routingDecision ?? null) as RoutingDecision | null,
    maker_id: (obj.maker_id ?? obj.makerId ?? null) as string | null,
    checker_id: (obj.checker_id ?? obj.checkerId ?? null) as string | null,
    client_portfolio_id: (obj.client_portfolio_id ?? obj.clientPortfolioId ?? null) as string | null,
    created_at: String(obj.created_at ?? obj.createdAt ?? ""),
    updated_at: String(obj.updated_at ?? obj.updatedAt ?? ""),
    canonical_json,
    field_citations,
    validation_check_results,
    maker_warnings: Array.isArray(obj.maker_warnings) ? (obj.maker_warnings as MakerWarning[]) : [],
    pre_signed_pdf_url: String(obj.pre_signed_pdf_url ?? ""),
    page_count: Number(obj.page_count ?? firstDoc?.pageCount ?? 1),
    has_pdf,
    email_draft: (obj.email_draft ?? null) as EmailDraft | null,
    email_thread,
    prior_diffs,
  };
}

export interface UseTradeCaseResult {
  tradeCase: TradeCaseDetail | null;
  loading: boolean;
  refreshing: boolean;
  submitting: boolean;
  error: string | null;
  actionMessage: string | null;
  reload: (signal?: AbortSignal) => Promise<void>;
  stageAsMaker: (overrides: MakerOverrideInput[], dwellTimeMs: number) => Promise<boolean>;
  releaseAsChecker: () => Promise<boolean>;
  rejectAsChecker: (corrections: MakerOverrideInput[], rejectionReason: string) => Promise<boolean>;
  sendQueryEmail: (draft: EmailDraft) => Promise<boolean>;
}

async function parseErrorMessage(res: Response): Promise<string> {
  try {
    const body = (await res.json()) as { detail?: string; message?: string; error?: string };
    return body.detail ?? body.message ?? body.error ?? `Request failed (${res.status})`;
  } catch {
    return `Request failed (${res.status})`;
  }
}

function mapCorrections(overrides: MakerOverrideInput[]) {
  return overrides.map((o) => ({
    fieldName: o.field_name,
    originalValue: o.original_value,
    correctedValue: o.corrected_value,
    userCorrectedBbox: o.user_corrected_bbox ? [...o.user_corrected_bbox] : null,
    reasonCode: o.reason_code,
    amberField: Boolean(o.amber_field),
  }));
}

/**
 * Data-fetching and mutation hook for a single trade case via the BFF proxy (`/api/proxy/cases/{id}`).
 * Never handles raw OIDC tokens; relies on same-origin HttpOnly session cookies.
 */
export function useTradeCase(caseId: string): UseTradeCaseResult {
  const [tradeCase, setTradeCase] = useState<TradeCaseDetail | null>(null);
  const [loading, setLoading] = useState(true);
  const [refreshing, setRefreshing] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [actionMessage, setActionMessage] = useState<string | null>(null);
  const hasLoadedRef = useRef(false);

  useEffect(() => {
    hasLoadedRef.current = false;
    setTradeCase(null);
  }, [caseId]);

  const reload = useCallback(
    async (signal?: AbortSignal) => {
      const isInitial = !hasLoadedRef.current;
      if (isInitial) {
        setLoading(true);
      } else {
        setRefreshing(true);
      }
      setError(null);
      try {
        const res = await fetch(`/api/proxy/cases/${encodeURIComponent(caseId)}`, {
          cache: "no-store",
          signal,
        });
        if (!res.ok) {
          throw new Error(await parseErrorMessage(res));
        }
        const raw = await res.json();
        if (signal?.aborted) return;
        hasLoadedRef.current = true;
        setTradeCase(normalizeTradeCaseDetail(raw));
      } catch (err) {
        if (err instanceof Error && err.name === "AbortError") {
          return;
        }
        setError(err instanceof Error ? err.message : "Failed to load trade case.");
      } finally {
        if (!signal?.aborted) {
          setLoading(false);
          setRefreshing(false);
        }
      }
    },
    [caseId],
  );

  useEffect(() => {
    const controller = new AbortController();
    void reload(controller.signal);
    return () => {
      controller.abort();
    };
  }, [reload]);

  const executeMutation = useCallback(
    async (path: string, payload: unknown, successText: string): Promise<boolean> => {
      setSubmitting(true);
      setError(null);
      setActionMessage(null);
      try {
        const res = await fetch(`/api/proxy/cases/${encodeURIComponent(caseId)}/${path}`, {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify(payload),
        });
        if (!res.ok) {
          throw new Error(await parseErrorMessage(res));
        }
        setActionMessage(successText);
        await reload();
        return true;
      } catch (err) {
        setError(err instanceof Error ? err.message : "Operation failed.");
        return false;
      } finally {
        setSubmitting(false);
      }
    },
    [caseId, reload],
  );

  const stageAsMaker = useCallback(
    (overrides: MakerOverrideInput[], dwellTimeMs: number) =>
      executeMutation(
        "maker-stage",
        {
          dwellTimeMs: Math.max(0, Math.round(dwellTimeMs)),
          corrections: mapCorrections(overrides),
        },
        "Trade staged for 4-Eyes Checker Release.",
      ),
    [executeMutation],
  );

  const releaseAsChecker = useCallback(
    () => executeMutation("checker-release", {}, "Trade released to Temenos T24."),
    [executeMutation],
  );

  const rejectAsChecker = useCallback(
    (corrections: MakerOverrideInput[], rejectionReason: string) =>
      executeMutation(
        "checker-reject",
        {
          rejectionReason,
          corrections: mapCorrections(corrections),
          dwellTimeMs: 0,
          fieldName: corrections[0]?.field_name ?? "GENERAL",
          rootCauseCode: corrections[0]?.reason_code ?? "CHECKER_REJECTION",
          falseAutoStage: false,
        },
        "Trade rejected back to Maker Exception Queue (MAKER_EVALUATION_ERROR logged).",
      ),
    [executeMutation],
  );

  const sendQueryEmail = useCallback(
    (draft: EmailDraft) =>
      executeMutation(
        "query-email",
        {
          recipientAddress: draft.recipients[0] ?? "",
          subject: draft.subject,
          body: draft.body_markdown,
        },
        "Discrepancy query email approved and queued for dispatch.",
      ),
    [executeMutation],
  );

  return {
    tradeCase,
    loading,
    refreshing,
    submitting,
    error,
    actionMessage,
    reload,
    stageAsMaker,
    releaseAsChecker,
    rejectAsChecker,
    sendQueryEmail,
  };
}
