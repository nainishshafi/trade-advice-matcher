package com.bank.trade.workflow;

import com.bank.trade.temenos.ResilientTemenosService;
import com.bank.trade.temenos.TemenosReconciliationReport;
import com.bank.trade.validation.CanonicalTradePayload;
import com.bank.trade.validation.ExtractedTradePayloadEntity;
import com.bank.trade.validation.ExtractedTradePayloadRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Handler invoking ResilientTemenosService (Virtual Threads + Resilience4j)
 * for parallel Blotter, Cash, Suitability, and SSI reconciliation.
 */
@Component("temenosReconciliationDelegate")
public class TemenosReconciliationDelegate implements WorkflowDelegateHandler {

    private final ResilientTemenosService resilientTemenosService;
    private final ExtractedTradePayloadRepository payloadRepository;
    private final ObjectMapper objectMapper;

    public TemenosReconciliationDelegate(
            ResilientTemenosService resilientTemenosService,
            ExtractedTradePayloadRepository payloadRepository,
            ObjectMapper objectMapper) {
        this.resilientTemenosService = resilientTemenosService;
        this.payloadRepository = payloadRepository;
        this.objectMapper = objectMapper;
    }

    @Override
    public Map<String, Object> execute(Map<String, Object> variables, String activityId) {
        UUID tradeCaseId = UUID.fromString(String.valueOf(variables.get("tradeCaseId")));

        ExtractedTradePayloadEntity payloadEntity = payloadRepository
                .findTopByTradeCaseIdOrderByAttemptNoDesc(tradeCaseId)
                .orElseThrow(() -> new IllegalStateException(
                        "No extracted_trade_payload found for tradeCaseId=" + tradeCaseId));

        CanonicalTradePayload payload = deserializePayload(payloadEntity.getCanonicalJson());
        TemenosReconciliationReport report = resilientTemenosService.reconcileParallel(
                tradeCaseId, payloadEntity.getId(), payload);

        Map<String, Object> output = new HashMap<>();
        output.put("temenosAllMatched", report.allMatched());
        output.put("temenosDegraded", report.degraded());
        output.put("temenosDegradationReason", report.degradationReason());
        return output;
    }

    private CanonicalTradePayload deserializePayload(String json) {
        try {
            return objectMapper.readValue(json, CanonicalTradePayload.class);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to deserialize CanonicalTradePayload", ex);
        }
    }
}
