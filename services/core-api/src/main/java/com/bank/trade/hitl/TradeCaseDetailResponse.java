package com.bank.trade.hitl;

import com.bank.trade.ingestion.InstrumentType;
import com.bank.trade.ingestion.TradeStatus;
import com.bank.trade.validation.CitationStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record TradeCaseDetailResponse(
        UUID id,
        String idempotencyKey,
        String threadId,
        String clientPortfolioId,
        String rmOrderTicketRef,
        InstrumentType instrumentType,
        String subProductType,
        String issuerTemplateId,
        TradeStatus status,
        String routingDecision,
        String makerId,
        String checkerId,
        String t24BookingRef,
        String flowableProcessId,
        Instant createdAt,
        Instant updatedAt,
        PayloadView latestPayload,
        List<CitationView> citations,
        List<CheckResultView> checkResults,
        List<CorrectionDiffView> correctionDiffs,
        List<EmailMessageView> emailThread,
        List<DocumentView> documents
) {
    public record PayloadView(
            UUID payloadId,
            short attemptNo,
            String canonicalJson,
            String modelId,
            String modelVersion,
            Instant createdAt
    ) {
    }

    public record CitationView(
            UUID id,
            String fieldName,
            String documentHash,
            int pageNumber,
            float[] bbox,
            String verbatimTextSpan,
            String footnoteSpans,
            String ruleId,
            BigDecimal confidenceScore,
            CitationStatus citationStatus
    ) {
    }

    public record CheckResultView(
            UUID id,
            String checkCategory,
            String ruleId,
            boolean passed,
            boolean hardStop,
            String discrepancyDetail
    ) {
    }

    public record CorrectionDiffView(
            UUID id,
            String fieldName,
            String originalValue,
            String correctedValue,
            String reasonCode,
            String actorId,
            String actorRole,
            int dwellTimeMs,
            String verifiedByCheckerId
    ) {
    }

    public record EmailMessageView(
            UUID id,
            String internetMessageId,
            String senderAddress,
            String subjectNormalized,
            Instant receivedAt,
            String rawText
    ) {
        public EmailMessageView(
                UUID id,
                String internetMessageId,
                String senderAddress,
                String subjectNormalized,
                Instant receivedAt) {
            this(id, internetMessageId, senderAddress, subjectNormalized, receivedAt, null);
        }
    }

    public record DocumentView(
            UUID id,
            String sha256Hash,
            String filename,
            String mimeType,
            int pageCount,
            boolean latestAmendment
    ) {
    }
}
