package com.bank.trade.ingestion;

import com.bank.trade.audit.HashChainAuditService;
import com.bank.trade.validation.DeterministicValidationService;
import com.bank.trade.validation.ExtractedTradePayloadEntity;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Internal staging endpoint invoked by Zone B ai-workers after VLM extraction.
 * Persists extracted_trade_payload + field_citation and transitions to EXTRACTED,
 * letting Flowable's DeterministicValidationDelegate -> TemenosReconciliationDelegate -> RiskRoutingDelegate
 * execute validation, T24 reconciliation, and routing.
 */
@RestController
@RequestMapping("/internal/v1/trades")
public class InternalStageController {

    private final TradeCaseRepository tradeCaseRepository;
    private final DeterministicValidationService validationService;
    private final HashChainAuditService auditService;

    public InternalStageController(
            TradeCaseRepository tradeCaseRepository,
            DeterministicValidationService validationService,
            HashChainAuditService auditService) {
        this.tradeCaseRepository = tradeCaseRepository;
        this.validationService = validationService;
        this.auditService = auditService;
    }

    @PostMapping("/{tradeCaseId}/stage")
    @Transactional
    public ResponseEntity<StageTradeResponse> stageTrade(
            @PathVariable UUID tradeCaseId,
            @Valid @RequestBody StageTradeRequest request) {

        TradeCaseEntity tradeCase = tradeCaseRepository.findById(tradeCaseId)
                .orElseThrow(() -> new IllegalArgumentException("Trade case not found: " + tradeCaseId));

        short attemptNo = request.attemptNo() != null ? request.attemptNo() : (short) 1;

        ExtractedTradePayloadEntity payloadEntity = validationService.persistExtractionOnly(
                tradeCaseId,
                attemptNo,
                request.payload(),
                request.citations() != null ? request.citations() : List.of(),
                request.modelId(),
                request.modelVersion(),
                request.tokenUsage());

        String templateId = request.payload().issuerTemplateId() != null
                ? request.payload().issuerTemplateId()
                : tradeCase.getIssuerTemplateId();
        if (templateId != null && !templateId.isBlank()) {
            tradeCase.setIssuerTemplateId(templateId);
        }

        if (tradeCase.getStatus() == TradeStatus.INGESTED) {
            tradeCase.transitionTo(TradeStatus.PII_MASKED);
        }
        if (tradeCase.getStatus() == TradeStatus.PII_MASKED) {
            tradeCase.transitionTo(TradeStatus.EXTRACTED);
        }
        tradeCaseRepository.save(tradeCase);

        auditService.recordEvent(
                tradeCaseId,
                "TRADE_EXTRACTED_STAGED",
                "SYSTEM",
                Map.of(
                        "payload_id", payloadEntity.getId().toString(),
                        "attempt_no", attemptNo
                ));

        return ResponseEntity.ok(new StageTradeResponse(
                tradeCaseId,
                payloadEntity.getId(),
                tradeCase.getStatus(),
                null,
                List.of(),
                false,
                false,
                false,
                false));
    }
}
