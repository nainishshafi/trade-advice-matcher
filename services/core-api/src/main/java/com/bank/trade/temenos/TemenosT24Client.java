package com.bank.trade.temenos;

import com.bank.trade.validation.CanonicalTradePayload;

import java.util.UUID;

/**
 * Anti-Corruption Layer interface for Temenos T24 Core Banking / OMS checks and booking.
 */
public interface TemenosT24Client {

    TemenosCheckResult checkBlotter(UUID tradeCaseId, CanonicalTradePayload payload);

    TemenosCheckResult checkCashCollateral(UUID tradeCaseId, CanonicalTradePayload payload);

    TemenosCheckResult checkSuitability(UUID tradeCaseId, CanonicalTradePayload payload);

    TemenosCheckResult checkSsiMaster(UUID tradeCaseId, CanonicalTradePayload payload);

    String bookTrade(UUID tradeCaseId, String checkerId);
}
