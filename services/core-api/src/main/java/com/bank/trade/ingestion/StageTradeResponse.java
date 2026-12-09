package com.bank.trade.ingestion;

import com.bank.trade.routing.RoutingDecision;

import java.util.List;
import java.util.UUID;

public record StageTradeResponse(
        UUID tradeCaseId,
        UUID payloadId,
        TradeStatus status,
        RoutingDecision routingDecision,
        List<String> routingReasons,
        boolean allGuardsPassed,
        boolean allCitationsVerified,
        boolean temenosAllMatched,
        boolean temenosDegraded
) {
}
