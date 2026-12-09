package com.bank.trade.workflow;

import com.bank.trade.audit.HashChainAuditService;
import com.bank.trade.ingestion.TradeCaseEntity;
import com.bank.trade.ingestion.TradeCaseRepository;
import com.bank.trade.ingestion.TradeStatus;
import com.bank.trade.routing.RiskBasedRouter;
import com.bank.trade.routing.RoutingDecision;
import com.bank.trade.routing.RoutingResult;
import com.bank.trade.temenos.TemenosReconciliationReport;
import com.bank.trade.validation.CitationStatus;
import com.bank.trade.validation.ExtractedTradePayloadEntity;
import com.bank.trade.validation.ExtractedTradePayloadRepository;
import com.bank.trade.validation.FieldCitationEntity;
import com.bank.trade.validation.FieldCitationRepository;
import com.bank.trade.validation.ValidationCheckOutcome;
import com.bank.trade.validation.ValidationCheckResultEntity;
import com.bank.trade.validation.ValidationCheckResultRepository;
import com.bank.trade.validation.ValidationSummary;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Handler executing RiskBasedRouter and setting the BPMN routingDecision variable
 * (AUTO_STAGE vs EXCEPTION_QUEUE) while updating trade_case status.
 */
@Component("riskRoutingDelegate")
public class RiskRoutingDelegate implements WorkflowDelegateHandler {

    private final TradeCaseRepository tradeCaseRepository;
    private final ExtractedTradePayloadRepository payloadRepository;
    private final FieldCitationRepository citationRepository;
    private final ValidationCheckResultRepository checkResultRepository;
    private final RiskBasedRouter riskBasedRouter;
    private final HashChainAuditService auditService;

    public RiskRoutingDelegate(
            TradeCaseRepository tradeCaseRepository,
            ExtractedTradePayloadRepository payloadRepository,
            FieldCitationRepository citationRepository,
            ValidationCheckResultRepository checkResultRepository,
            RiskBasedRouter riskBasedRouter,
            HashChainAuditService auditService) {
        this.tradeCaseRepository = tradeCaseRepository;
        this.payloadRepository = payloadRepository;
        this.citationRepository = citationRepository;
        this.checkResultRepository = checkResultRepository;
        this.riskBasedRouter = riskBasedRouter;
        this.auditService = auditService;
    }

    @Override
    @Transactional
    public Map<String, Object> execute(Map<String, Object> variables, String activityId) {
        UUID tradeCaseId = UUID.fromString(String.valueOf(variables.get("tradeCaseId")));

        TradeCaseEntity tradeCase = tradeCaseRepository.findById(tradeCaseId)
                .orElseThrow(() -> new IllegalStateException("Trade case not found: " + tradeCaseId));

        ExtractedTradePayloadEntity payloadEntity = payloadRepository
                .findTopByTradeCaseIdOrderByAttemptNoDesc(tradeCaseId)
                .orElseThrow(() -> new IllegalStateException(
                        "No extracted_trade_payload found for tradeCaseId=" + tradeCaseId));

        List<ValidationCheckResultEntity> checks = checkResultRepository.findByPayloadId(payloadEntity.getId());
        List<FieldCitationEntity> citations = citationRepository.findByPayloadId(payloadEntity.getId());

        ValidationSummary validationSummary = buildValidationSummary(payloadEntity.getId(), checks, citations);

        boolean temenosAllMatched = Boolean.TRUE.equals(variables.get("temenosAllMatched"));
        boolean temenosDegraded = Boolean.TRUE.equals(variables.get("temenosDegraded"));
        String degradationReason = (String) variables.get("temenosDegradationReason");
        TemenosReconciliationReport temenosReport = temenosDegraded
                ? TemenosReconciliationReport.degradedReport(degradationReason)
                : new TemenosReconciliationReport(temenosAllMatched, false, null, List.of());

        RoutingResult routingResult = riskBasedRouter.route(
                tradeCase.getIssuerTemplateId(), validationSummary, temenosReport);

        tradeCase.setRoutingDecision(routingResult.decision().name());
        TradeStatus targetStatus = routingResult.decision() == RoutingDecision.AUTO_STAGE
                ? TradeStatus.AUTO_STAGED
                : TradeStatus.EXCEPTION_QUEUE;
        advanceStatus(tradeCase, targetStatus);
        tradeCaseRepository.save(tradeCase);

        auditService.recordEvent(
                tradeCaseId,
                "RISK_ROUTING_COMPLETED",
                "SYSTEM",
                Map.of(
                        "routing_decision", routingResult.decision().name(),
                        "reasons", routingResult.reasons()
                ));

        Map<String, Object> output = new HashMap<>();
        output.put("routingDecision", routingResult.decision().name());
        output.put("routingReasons", routingResult.reasons());
        return output;
    }

    private static ValidationSummary buildValidationSummary(
            UUID payloadId,
            List<ValidationCheckResultEntity> checks,
            List<FieldCitationEntity> citations) {
        boolean allGuardsPassed = checks.stream().allMatch(ValidationCheckResultEntity::isPassed);
        boolean anyHardStop = checks.stream().anyMatch(ValidationCheckResultEntity::isHardStop);
        boolean allCitationsVerified = !citations.isEmpty()
                && citations.stream().allMatch(c -> c.getCitationStatus() == CitationStatus.VERIFIED);

        Map<String, CitationStatus> citationStatuses = new LinkedHashMap<>();
        Map<String, BigDecimal> fieldConfidences = new LinkedHashMap<>();
        for (FieldCitationEntity citation : citations) {
            citationStatuses.put(citation.getFieldName(), citation.getCitationStatus());
            fieldConfidences.put(citation.getFieldName(), citation.getConfidenceScore());
        }

        List<ValidationCheckOutcome> outcomes = checks.stream()
                .map(c -> new ValidationCheckOutcome(
                        c.getRuleId(),
                        c.getCheckCategory(),
                        c.isPassed(),
                        c.isHardStop(),
                        Map.of()))
                .toList();

        return new ValidationSummary(
                payloadId,
                allGuardsPassed,
                anyHardStop,
                allCitationsVerified,
                outcomes,
                citationStatuses,
                fieldConfidences);
    }

    private static void advanceStatus(TradeCaseEntity tradeCase, TradeStatus targetStatus) {
        if (tradeCase.getStatus() == TradeStatus.INGESTED) {
            tradeCase.transitionTo(TradeStatus.PII_MASKED);
        }
        if (tradeCase.getStatus() == TradeStatus.PII_MASKED) {
            tradeCase.transitionTo(TradeStatus.EXTRACTED);
        }
        if (tradeCase.getStatus() == TradeStatus.EXTRACTED) {
            tradeCase.transitionTo(TradeStatus.VALIDATED);
        }
        if (tradeCase.getStatus() == TradeStatus.VALIDATED && tradeCase.getStatus().canTransitionTo(targetStatus)) {
            tradeCase.transitionTo(targetStatus);
        }
    }
}
