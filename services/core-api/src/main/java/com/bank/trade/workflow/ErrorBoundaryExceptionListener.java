package com.bank.trade.workflow;

import com.bank.trade.audit.HashChainAuditService;
import com.bank.trade.ingestion.TradeCaseEntity;
import com.bank.trade.ingestion.TradeCaseRepository;
import com.bank.trade.ingestion.TradeStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.UUID;

/**
 * Transitions trade_case to EXCEPTION_QUEUE when an error boundary event
 * (e.g. FAIL_CLOSED_PII_ABORT, RETRY_EXHAUSTED) routes the process to opsMakerTask.
 */
@Component("errorBoundaryExceptionListener")
public class ErrorBoundaryExceptionListener implements WorkflowDelegateHandler {

    private final TradeCaseRepository tradeCaseRepository;
    private final HashChainAuditService auditService;

    public ErrorBoundaryExceptionListener(
            TradeCaseRepository tradeCaseRepository,
            HashChainAuditService auditService) {
        this.tradeCaseRepository = tradeCaseRepository;
        this.auditService = auditService;
    }

    @Override
    @Transactional
    public Map<String, Object> execute(Map<String, Object> variables, String activityId) {
        Object rawCaseId = variables.get("tradeCaseId");
        if (rawCaseId == null) {
            return Map.of();
        }
        UUID tradeCaseId = UUID.fromString(String.valueOf(rawCaseId));
        TradeCaseEntity tradeCase = tradeCaseRepository.findById(tradeCaseId).orElse(null);
        if (tradeCase == null) {
            return Map.of();
        }

        if (tradeCase.getStatus().canTransitionTo(TradeStatus.EXCEPTION_QUEUE)) {
            tradeCase.transitionTo(TradeStatus.EXCEPTION_QUEUE);
            tradeCase.setRoutingDecision("EXCEPTION_QUEUE");
            tradeCaseRepository.save(tradeCase);

            auditService.recordEvent(
                    tradeCaseId,
                    "WORKFLOW_ERROR_BOUNDARY_EXCEPTION",
                    "SYSTEM",
                    Map.of("flow_id", String.valueOf(activityId)));
        }
        return Map.of();
    }
}
