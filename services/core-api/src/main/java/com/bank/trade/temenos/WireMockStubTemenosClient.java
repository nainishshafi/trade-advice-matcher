package com.bank.trade.temenos;

import com.bank.trade.validation.CanonicalTradePayload;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;

/**
 * Default T24 adapter stub for local/dev environments when live T24 UAT is not bound.
 */
@Component
public class WireMockStubTemenosClient implements TemenosT24Client {

    @Override
    public TemenosCheckResult checkBlotter(UUID tradeCaseId, CanonicalTradePayload payload) {
        return new TemenosCheckResult("BLOTTER_RECON", "T24-BLOTTER", true, Map.of("source", "stub"));
    }

    @Override
    public TemenosCheckResult checkCashCollateral(UUID tradeCaseId, CanonicalTradePayload payload) {
        return new TemenosCheckResult("CASH_COLLATERAL", "T24-CASH", true, Map.of("source", "stub"));
    }

    @Override
    public TemenosCheckResult checkSuitability(UUID tradeCaseId, CanonicalTradePayload payload) {
        return new TemenosCheckResult("SUITABILITY", "T24-SUITABILITY", true, Map.of("source", "stub"));
    }

    @Override
    public TemenosCheckResult checkSsiMaster(UUID tradeCaseId, CanonicalTradePayload payload) {
        return new TemenosCheckResult("SSI_MASTER", "T24-SSI", true, Map.of("source", "stub"));
    }

    @Override
    public String bookTrade(UUID tradeCaseId, String checkerId) {
        return "T24-BK-" + tradeCaseId.toString().substring(0, 8).toUpperCase();
    }
}
