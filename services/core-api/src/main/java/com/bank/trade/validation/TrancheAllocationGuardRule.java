package com.bank.trade.validation;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Map;

/**
 * GUARD-TRANCHE-001: Sum of tranche/allocation notionals equals total order notional.
 */
@Component
public class TrancheAllocationGuardRule implements GuardRule {

    public static final String RULE_ID = "GUARD-TRANCHE-001";

    @Override
    public String ruleId() {
        return RULE_ID;
    }

    @Override
    public boolean supports(CanonicalTradePayload payload) {
        return payload.trancheAllocations() != null && !payload.trancheAllocations().isEmpty();
    }

    @Override
    public ValidationCheckOutcome evaluate(CanonicalTradePayload payload, ValidationContext context) {
        if (payload.notional() == null || payload.notional().amount() == null
                || payload.notional().amount().signum() <= 0) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of("reason", "Missing or non-positive total order notional for tranche reconciliation"));
        }

        BigDecimal trancheSum = BigDecimal.ZERO;
        for (BigDecimal alloc : payload.trancheAllocations()) {
            if (alloc == null || alloc.signum() <= 0) {
                return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                        Map.of("reason", "Tranche allocation amount must be non-null and positive"));
            }
            trancheSum = trancheSum.add(alloc);
        }

        BigDecimal diff = trancheSum.subtract(payload.notional().amount()).abs();
        BigDecimal tolerance = context.mathToleranceAbs() != null
                ? context.mathToleranceAbs()
                : new BigDecimal("0.05");

        if (diff.compareTo(tolerance) > 0) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of(
                            "reason", "Sum of tranche allocations does not equal total order notional",
                            "trancheSum", trancheSum.toPlainString(),
                            "orderNotional", payload.notional().amount().toPlainString(),
                            "delta", diff.toPlainString()
                    ));
        }

        return ValidationCheckOutcome.pass(RULE_ID, "DETERMINISTIC_GUARD");
    }
}
