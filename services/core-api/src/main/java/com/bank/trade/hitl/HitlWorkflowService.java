package com.bank.trade.hitl;

import com.bank.trade.audit.FourEyesMemoryGatePublisher;
import com.bank.trade.audit.HashChainAuditService;
import com.bank.trade.ingestion.TradeCaseEntity;
import com.bank.trade.ingestion.TradeCaseRepository;
import com.bank.trade.ingestion.TradeStatus;
import com.bank.trade.routing.QuarantineWindowService;
import com.bank.trade.temenos.TemenosT24Client;
import com.bank.trade.workflow.TradeWorkflowGateway;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Implements Maker/Checker HITL queue operations, 4-eyes separation enforcement,
 * dwell-time rubber-stamping detection, Mistake Ledger logging, and 4-eyes Memory Gate publishing.
 */
@Service
public class HitlWorkflowService {

    private final TradeCaseRepository tradeCaseRepository;
    private final HitlCorrectionDiffRepository diffRepository;
    private final MistakeLedgerEntryRepository mistakeRepository;
    private final TemenosT24Client temenosClient;
    private final HashChainAuditService auditService;
    private final FourEyesMemoryGatePublisher memoryGatePublisher;
    private final QuarantineWindowService quarantineService;
    private final ObjectMapper objectMapper;
    private final int minDwellTimeMs;
    private final TradeWorkflowGateway workflowGateway;

    public HitlWorkflowService(
            TradeCaseRepository tradeCaseRepository,
            HitlCorrectionDiffRepository diffRepository,
            MistakeLedgerEntryRepository mistakeRepository,
            TemenosT24Client temenosClient,
            HashChainAuditService auditService,
            FourEyesMemoryGatePublisher memoryGatePublisher,
            QuarantineWindowService quarantineService,
            ObjectMapper objectMapper,
            int minDwellTimeMs) {
        this(tradeCaseRepository, diffRepository, mistakeRepository, temenosClient, auditService,
                memoryGatePublisher, quarantineService, objectMapper, minDwellTimeMs, null);
    }

    @Autowired
    public HitlWorkflowService(
            TradeCaseRepository tradeCaseRepository,
            HitlCorrectionDiffRepository diffRepository,
            MistakeLedgerEntryRepository mistakeRepository,
            TemenosT24Client temenosClient,
            HashChainAuditService auditService,
            FourEyesMemoryGatePublisher memoryGatePublisher,
            QuarantineWindowService quarantineService,
            ObjectMapper objectMapper,
            @Value("${trade.hitl.min-dwell-time-ms:5000}") int minDwellTimeMs,
            TradeWorkflowGateway workflowGateway) {
        this.tradeCaseRepository = tradeCaseRepository;
        this.diffRepository = diffRepository;
        this.mistakeRepository = mistakeRepository;
        this.temenosClient = temenosClient;
        this.auditService = auditService;
        this.memoryGatePublisher = memoryGatePublisher;
        this.quarantineService = quarantineService;
        this.objectMapper = objectMapper;
        this.minDwellTimeMs = minDwellTimeMs;
        this.workflowGateway = workflowGateway;
    }

    @Transactional(readOnly = true)
    public List<TradeCaseQueueItem> getQueue(List<TradeStatus> statuses) {
        List<TradeStatus> targetStatuses = (statuses == null || statuses.isEmpty())
                ? List.of(TradeStatus.EXCEPTION_QUEUE, TradeStatus.AUTO_STAGED, TradeStatus.MAKER_STAGED)
                : statuses;

        return tradeCaseRepository.findByStatusInOrderByCreatedAtAsc(targetStatuses)
                .stream()
                .map(tc -> new TradeCaseQueueItem(
                        tc.getId(),
                        tc.getThreadId(),
                        tc.getInstrumentType(),
                        tc.getIssuerTemplateId(),
                        tc.getStatus(),
                        tc.getRoutingDecision(),
                        tc.getMakerId(),
                        tc.getCheckerId(),
                        tc.getT24BookingRef(),
                        tc.getCreatedAt(),
                        tc.getUpdatedAt()))
                .toList();
    }

    @Transactional
    public TradeCaseEntity makerStage(UUID tradeCaseId, String makerId, MakerStageRequest request) {
        String normalizedMakerId = makerId != null ? makerId.trim() : null;
        if (normalizedMakerId == null || normalizedMakerId.isBlank() || "SYSTEM".equalsIgnoreCase(normalizedMakerId)) {
            throw new IllegalArgumentException("OPS_MAKER must be a valid human user");
        }

        TradeCaseEntity tradeCase = tradeCaseRepository.findById(tradeCaseId)
                .orElseThrow(() -> new IllegalArgumentException("Trade case not found: " + tradeCaseId));

        tradeCase.transitionTo(TradeStatus.MAKER_STAGED);
        tradeCase.setMakerId(normalizedMakerId);
        tradeCase.setCheckerId(null);
        tradeCase = tradeCaseRepository.save(tradeCase);

        boolean amberRubberStampRisk = false;
        for (MakerStageRequest.FieldCorrection c : request.corrections()) {
            diffRepository.save(new HitlCorrectionDiffEntity(
                    tradeCaseId,
                    c.fieldName(),
                    c.originalValue(),
                    c.correctedValue(),
                    c.userCorrectedBbox(),
                    c.reasonCode(),
                    normalizedMakerId,
                    "MAKER",
                    request.dwellTimeMs()));

            if (c.amberField() && request.dwellTimeMs() < minDwellTimeMs) {
                amberRubberStampRisk = true;
            }
        }

        if (amberRubberStampRisk) {
            auditService.recordEvent(tradeCaseId, "RUBBER_STAMP_WARNING", normalizedMakerId,
                    Map.of("dwell_time_ms", request.dwellTimeMs(), "min_dwell_time_ms", minDwellTimeMs));
        }

        auditService.recordEvent(tradeCaseId, "MAKER_STAGED", normalizedMakerId,
                Map.of("correction_count", request.corrections().size(), "dwell_time_ms", request.dwellTimeMs()));

        if (workflowGateway != null) {
            workflowGateway.completeMakerTask(tradeCaseId, normalizedMakerId,
                    Map.of("correctionCount", request.corrections().size()));
        }

        return tradeCase;
    }

    @Transactional
    public TradeCaseEntity checkerRelease(UUID tradeCaseId, String checkerId, CheckerReleaseRequest request) {
        TradeCaseEntity tradeCase = tradeCaseRepository.findById(tradeCaseId)
                .orElseThrow(() -> new IllegalArgumentException("Trade case not found: " + tradeCaseId));

        enforceFourEyes(checkerId, tradeCase.getMakerId());
        String normalizedCheckerId = checkerId.trim();

        tradeCase.transitionTo(TradeStatus.CHECKER_RELEASED);
        tradeCase.setCheckerId(normalizedCheckerId);

        String bookingRef;
        if (workflowGateway == null) {
            bookingRef = temenosClient.bookTrade(tradeCaseId, normalizedCheckerId);
            tradeCase.setT24BookingRef(bookingRef);
            tradeCase = tradeCaseRepository.save(tradeCase);
        } else {
            tradeCase = tradeCaseRepository.save(tradeCase);
            workflowGateway.completeCheckerTask(tradeCaseId, normalizedCheckerId, "RELEASED", Map.of());
            tradeCase = tradeCaseRepository.findById(tradeCaseId).orElse(tradeCase);
            bookingRef = tradeCase.getT24BookingRef();
        }

        List<HitlCorrectionDiffEntity> diffs = diffRepository.findByTradeCaseId(tradeCaseId);
        for (HitlCorrectionDiffEntity diff : diffs) {
            diff.setVerifiedByCheckerId(normalizedCheckerId);
            diffRepository.save(diff);
        }

        String issuerTemplateId = tradeCase.getIssuerTemplateId();
        runAfterCommit(() -> {
            for (HitlCorrectionDiffEntity diff : diffs) {
                memoryGatePublisher.publishVerifiedDiff(
                        tradeCaseId,
                        issuerTemplateId,
                        diff.getFieldName(),
                        diff.getReasonCode(),
                        normalizedCheckerId);
            }
            quarantineService.recordOutcome(issuerTemplateId, true, false);
        });

        auditService.recordEvent(tradeCaseId, "CHECKER_RELEASED", normalizedCheckerId,
                Map.of(
                        "t24_booking_ref", bookingRef == null ? "" : bookingRef,
                        "dwell_time_ms", request.dwellTimeMs(),
                        "maker_id", String.valueOf(tradeCase.getMakerId())
                ));

        return tradeCase;
    }

    @Transactional
    public TradeCaseEntity checkerReject(UUID tradeCaseId, String checkerId, CheckerRejectRequest request) {
        TradeCaseEntity tradeCase = tradeCaseRepository.findById(tradeCaseId)
                .orElseThrow(() -> new IllegalArgumentException("Trade case not found: " + tradeCaseId));

        enforceFourEyes(checkerId, tradeCase.getMakerId());

        tradeCase.transitionTo(TradeStatus.CHECKER_REJECTED);
        tradeCase.setCheckerId(checkerId);
        tradeCase = tradeCaseRepository.save(tradeCase);

        List<HitlCorrectionDiffEntity> priorDiffs = diffRepository.findByTradeCaseId(tradeCaseId);
        boolean priorMakerLowDwell = priorDiffs.stream().anyMatch(d -> d.getDwellTimeMs() < minDwellTimeMs);

        if (priorMakerLowDwell) {
            auditService.recordEvent(tradeCaseId, "RUBBER_STAMP_ALERT", checkerId,
                    Map.of("reason", "Low-dwell Maker approval rejected by Checker",
                           "field_name", request.fieldName()));
        }

        mistakeRepository.save(new MistakeLedgerEntryEntity(
                "MAKER_EVALUATION_ERROR",
                tradeCase.getIssuerTemplateId() == null ? "UNKNOWN" : tradeCase.getIssuerTemplateId(),
                request.fieldName(),
                request.rootCauseCode(),
                toJson(Map.of("rejection_reason", request.rejectionReason(), "false_auto_stage", request.falseAutoStage())),
                toJson(Map.of("trade_case_id", tradeCaseId.toString())),
                null));

        quarantineService.recordOutcome(tradeCase.getIssuerTemplateId(), false, request.falseAutoStage());

        auditService.recordEvent(tradeCaseId, "CHECKER_REJECTED", checkerId,
                Map.of(
                        "field_name", request.fieldName(),
                        "root_cause_code", request.rootCauseCode(),
                        "false_auto_stage", request.falseAutoStage()
                ));

        if (workflowGateway != null) {
            workflowGateway.completeCheckerTask(tradeCaseId, checkerId, "REJECTED",
                    Map.of("rejectionReason", request.rejectionReason(), "rootCauseCode", request.rootCauseCode()));
        }

        return tradeCase;
    }

    /**
     * Enforces 4-eyes separation of duties: checker_id != maker_id && checker_id != "SYSTEM".
     */
    public static void enforceFourEyes(String checkerId, String makerId) {
        if (checkerId == null || checkerId.isBlank()) {
            throw new FourEyesViolationException("Checker ID must not be blank");
        }
        String normalizedChecker = checkerId.trim();
        if ("SYSTEM".equalsIgnoreCase(normalizedChecker)) {
            throw new FourEyesViolationException("SYSTEM cannot act as OPS_CHECKER (4-eyes violation)");
        }
        if (makerId != null && makerId.trim().equalsIgnoreCase(normalizedChecker)) {
            throw new FourEyesViolationException(
                    "4-eyes violation: checker_id (" + normalizedChecker + ") cannot equal maker_id (" + makerId.trim() + ")");
        }
    }

    private static void runAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (JsonProcessingException ex) {
            return "{}";
        }
    }
}
