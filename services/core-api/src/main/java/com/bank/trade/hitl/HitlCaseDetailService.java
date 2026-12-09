package com.bank.trade.hitl;

import com.bank.trade.audit.HashChainAuditService;
import com.bank.trade.ingestion.DocumentArtifactRepository;
import com.bank.trade.ingestion.EmailThreadMessageRepository;
import com.bank.trade.ingestion.TradeCaseEntity;
import com.bank.trade.ingestion.TradeCaseRepository;
import com.bank.trade.validation.ExtractedTradePayloadEntity;
import com.bank.trade.validation.ExtractedTradePayloadRepository;
import com.bank.trade.validation.FieldCitationRepository;
import com.bank.trade.validation.ValidationCheckResultRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Provides full trade-case detail views (payload, citations, checks, diffs, emails, documents)
 * and outbound query-email logging for OPS_MAKER / OPS_CHECKER / OPS_LEAD.
 */
@Service
public class HitlCaseDetailService {

    private final TradeCaseRepository tradeCaseRepository;
    private final ExtractedTradePayloadRepository payloadRepository;
    private final FieldCitationRepository citationRepository;
    private final ValidationCheckResultRepository checkResultRepository;
    private final HitlCorrectionDiffRepository diffRepository;
    private final EmailThreadMessageRepository emailRepository;
    private final DocumentArtifactRepository documentRepository;
    private final HashChainAuditService auditService;

    public HitlCaseDetailService(
            TradeCaseRepository tradeCaseRepository,
            ExtractedTradePayloadRepository payloadRepository,
            FieldCitationRepository citationRepository,
            ValidationCheckResultRepository checkResultRepository,
            HitlCorrectionDiffRepository diffRepository,
            EmailThreadMessageRepository emailRepository,
            DocumentArtifactRepository documentRepository,
            HashChainAuditService auditService) {
        this.tradeCaseRepository = tradeCaseRepository;
        this.payloadRepository = payloadRepository;
        this.citationRepository = citationRepository;
        this.checkResultRepository = checkResultRepository;
        this.diffRepository = diffRepository;
        this.emailRepository = emailRepository;
        this.documentRepository = documentRepository;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public TradeCaseDetailResponse getCaseDetail(UUID tradeCaseId) {
        TradeCaseEntity tc = tradeCaseRepository.findById(tradeCaseId)
                .orElseThrow(() -> new IllegalArgumentException("Trade case not found: " + tradeCaseId));

        ExtractedTradePayloadEntity latestPayload = payloadRepository
                .findTopByTradeCaseIdOrderByAttemptNoDesc(tradeCaseId)
                .orElse(null);

        TradeCaseDetailResponse.PayloadView payloadView = latestPayload == null ? null
                : new TradeCaseDetailResponse.PayloadView(
                        latestPayload.getId(),
                        latestPayload.getAttemptNo(),
                        latestPayload.getCanonicalJson(),
                        latestPayload.getModelId(),
                        latestPayload.getModelVersion(),
                        latestPayload.getCreatedAt());

        List<TradeCaseDetailResponse.CitationView> citations = latestPayload == null ? List.of()
                : citationRepository.findByPayloadId(latestPayload.getId()).stream()
                        .map(c -> new TradeCaseDetailResponse.CitationView(
                                c.getId(),
                                c.getFieldName(),
                                c.getDocumentHash(),
                                c.getPageNumber(),
                                c.getBbox(),
                                c.getVerbatimTextSpan(),
                                c.getFootnoteSpans(),
                                c.getRuleId(),
                                c.getConfidenceScore(),
                                c.getCitationStatus()))
                        .toList();

        List<TradeCaseDetailResponse.CheckResultView> checks = checkResultRepository.findByTradeCaseId(tradeCaseId)
                .stream()
                .map(r -> new TradeCaseDetailResponse.CheckResultView(
                        r.getId(),
                        r.getCheckCategory(),
                        r.getRuleId(),
                        r.isPassed(),
                        r.isHardStop(),
                        r.getDiscrepancyDetail()))
                .toList();

        List<TradeCaseDetailResponse.CorrectionDiffView> diffs = diffRepository.findByTradeCaseId(tradeCaseId)
                .stream()
                .map(d -> new TradeCaseDetailResponse.CorrectionDiffView(
                        d.getId(),
                        d.getFieldName(),
                        d.getOriginalValue(),
                        d.getCorrectedValue(),
                        d.getReasonCode(),
                        d.getActorId(),
                        d.getActorRole(),
                        d.getDwellTimeMs(),
                        d.getVerifiedByCheckerId()))
                .toList();

        List<TradeCaseDetailResponse.EmailMessageView> emails = emailRepository
                .findByTradeCaseIdOrderByReceivedAtAsc(tradeCaseId)
                .stream()
                .map(e -> new TradeCaseDetailResponse.EmailMessageView(
                        e.getId(),
                        e.getInternetMessageId(),
                        e.getSenderAddress(),
                        e.getSubjectNormalized(),
                        e.getReceivedAt(),
                        loadLocalText(e.getRawEmlS3Uri())))
                .toList();

        List<TradeCaseDetailResponse.DocumentView> documents = documentRepository.findByTradeCaseId(tradeCaseId)
                .stream()
                .map(doc -> new TradeCaseDetailResponse.DocumentView(
                        doc.getId(),
                        doc.getSha256Hash(),
                        doc.getFilename(),
                        doc.getMimeType(),
                        doc.getPageCount(),
                        doc.isLatestAmendment()))
                .toList();

        return new TradeCaseDetailResponse(
                tc.getId(),
                tc.getIdempotencyKey(),
                tc.getThreadId(),
                tc.getClientPortfolioId(),
                tc.getRmOrderTicketRef(),
                tc.getInstrumentType(),
                tc.getSubProductType(),
                tc.getIssuerTemplateId(),
                tc.getStatus(),
                tc.getRoutingDecision(),
                tc.getMakerId(),
                tc.getCheckerId(),
                tc.getT24BookingRef(),
                tc.getFlowableProcessId(),
                tc.getCreatedAt(),
                tc.getUpdatedAt(),
                payloadView,
                citations,
                checks,
                diffs,
                emails,
                documents);
    }

    @Transactional
    public QueryEmailResponse sendQueryEmail(UUID tradeCaseId, String actorId, QueryEmailRequest request) {
        if (!tradeCaseRepository.existsById(tradeCaseId)) {
            throw new IllegalArgumentException("Trade case not found: " + tradeCaseId);
        }

        Instant sentAt = Instant.now();
        auditService.recordEvent(
                tradeCaseId,
                "QUERY_EMAIL_SENT",
                actorId,
                Map.of(
                        "recipient_address", request.recipientAddress(),
                        "subject", request.subject(),
                        "body_length", request.body().length(),
                        "sent_at", sentAt.toString()
                ));

        return new QueryEmailResponse(
                tradeCaseId,
                request.recipientAddress(),
                request.subject(),
                actorId,
                sentAt,
                "SENT");
    }

    /**
     * Loads PDF bytes for local file:// document artifacts (checking processed/ fallback if moved).
     */
    @Transactional(readOnly = true)
    public byte[] loadCasePdfBytes(UUID tradeCaseId) {
        var docs = documentRepository.findByTradeCaseId(tradeCaseId);
        var target = docs.stream()
                .filter(d -> d.isLatestAmendment())
                .findFirst()
                .orElse(docs.isEmpty() ? null : docs.get(0));
        if (target == null || target.getOriginalS3Uri() == null) {
            return null;
        }
        Path path = resolveLocalFilePath(target.getOriginalS3Uri());
        if (path == null) {
            return null;
        }
        try {
            byte[] bytes = Files.readAllBytes(path);
            if (bytes.length >= 4 && bytes[0] == '%' && bytes[1] == 'P' && bytes[2] == 'D' && bytes[3] == 'F') {
                return bytes;
            }
            return null;
        } catch (IOException ex) {
            return null;
        }
    }

    private static Path resolveLocalFilePath(String uri) {
        if (uri == null || !uri.startsWith("file:")) {
            return null;
        }
        try {
            Path path = Path.of(URI.create(uri));
            if (!Files.isRegularFile(path) && path.getParent() != null) {
                Path processed = path.getParent().resolve("processed").resolve(path.getFileName());
                if (Files.isRegularFile(processed)) {
                    path = processed;
                }
            }
            return Files.isRegularFile(path) ? path : null;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static String loadLocalText(String uri) {
        Path path = resolveLocalFilePath(uri);
        if (path == null || !path.getFileName().toString().toLowerCase().endsWith(".eml")) {
            return null;
        }
        try {
            return Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            return null;
        }
    }
}
