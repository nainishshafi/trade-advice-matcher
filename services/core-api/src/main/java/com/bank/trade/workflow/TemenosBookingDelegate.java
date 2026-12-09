package com.bank.trade.workflow;

import com.bank.trade.audit.HashChainAuditService;
import com.bank.trade.ingestion.TradeCaseEntity;
import com.bank.trade.ingestion.TradeCaseRepository;
import com.bank.trade.temenos.ResilientTemenosService;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.UUID;

/**
 * Handler for Temenos T24 final booking release after OPS_CHECKER approval.
 * Enforces 4-eyes separation and uses tradeCaseId as idempotency key via ResilientTemenosService.
 */
@Component("temenosBookingDelegate")
public class TemenosBookingDelegate implements WorkflowDelegateHandler {

    private final TradeCaseRepository tradeCaseRepository;
    private final ResilientTemenosService resilientTemenosService;
    private final HashChainAuditService auditService;

    public TemenosBookingDelegate(
            TradeCaseRepository tradeCaseRepository,
            ResilientTemenosService resilientTemenosService,
            HashChainAuditService auditService) {
        this.tradeCaseRepository = tradeCaseRepository;
        this.resilientTemenosService = resilientTemenosService;
        this.auditService = auditService;
    }

    @Override
    @Transactional
    public Map<String, Object> execute(Map<String, Object> variables, String activityId) {
        UUID tradeCaseId = UUID.fromString(String.valueOf(variables.get("tradeCaseId")));
        String checkerId = (String) variables.get("checkerId");

        TradeCaseEntity tradeCase = tradeCaseRepository.findById(tradeCaseId)
                .orElseThrow(() -> new IllegalStateException("Trade case not found: " + tradeCaseId));

        String bookingRef = tradeCase.getT24BookingRef();
        if (bookingRef == null || bookingRef.isBlank()) {
            bookingRef = resilientTemenosService.bookTrade(tradeCaseId, tradeCase.getMakerId(), checkerId);
            tradeCase.setT24BookingRef(bookingRef);
            tradeCaseRepository.save(tradeCase);

            auditService.recordEvent(
                    tradeCaseId,
                    "T24_BOOKING_RELEASED",
                    checkerId == null ? "SYSTEM" : checkerId,
                    Map.of("t24_booking_ref", bookingRef));
        }

        return Map.of("t24BookingRef", bookingRef);
    }
}
