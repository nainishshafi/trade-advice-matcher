package com.bank.trade.ingestion;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Trade lifecycle state machine enforced in domain services and PostgreSQL CHECK constraints.
 */
public enum TradeStatus {
    INGESTED,
    PII_MASKED,
    EXTRACTED,
    VALIDATED,
    AUTO_STAGED,
    EXCEPTION_QUEUE,
    MAKER_STAGED,
    CHECKER_RELEASED,
    CHECKER_REJECTED,
    FAILED_ABORTED;

    private static final Map<TradeStatus, Set<TradeStatus>> ALLOWED_TRANSITIONS = Map.of(
            INGESTED, EnumSet.of(PII_MASKED, EXCEPTION_QUEUE, FAILED_ABORTED),
            PII_MASKED, EnumSet.of(EXTRACTED, EXCEPTION_QUEUE, FAILED_ABORTED),
            EXTRACTED, EnumSet.of(VALIDATED, EXCEPTION_QUEUE, FAILED_ABORTED),
            VALIDATED, EnumSet.of(AUTO_STAGED, EXCEPTION_QUEUE, FAILED_ABORTED),
            AUTO_STAGED, EnumSet.of(CHECKER_RELEASED, CHECKER_REJECTED),
            EXCEPTION_QUEUE, EnumSet.of(MAKER_STAGED, FAILED_ABORTED),
            MAKER_STAGED, EnumSet.of(CHECKER_RELEASED, CHECKER_REJECTED),
            CHECKER_RELEASED, EnumSet.noneOf(TradeStatus.class),
            CHECKER_REJECTED, EnumSet.of(MAKER_STAGED),
            FAILED_ABORTED, EnumSet.noneOf(TradeStatus.class)
    );

    public boolean canTransitionTo(TradeStatus next) {
        return ALLOWED_TRANSITIONS.getOrDefault(this, EnumSet.noneOf(TradeStatus.class)).contains(next);
    }
}
