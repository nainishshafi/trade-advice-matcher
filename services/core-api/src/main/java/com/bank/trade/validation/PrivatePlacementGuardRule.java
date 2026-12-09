package com.bank.trade.validation;

import com.bank.trade.ingestion.InstrumentType;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Product invariants for PRIVATE_PLACEMENT:
 * - called_amount <= commitment_amount
 * - accredited_investor_flag == true
 */
@Component
public class PrivatePlacementGuardRule implements GuardRule {

    public static final String RULE_ID = "GUARD-PROD-PP-001";

    @Override
    public String ruleId() {
        return RULE_ID;
    }

    @Override
    public boolean supports(CanonicalTradePayload payload) {
        return payload.instrumentType() == InstrumentType.PRIVATE_PLACEMENT;
    }

    @Override
    public ValidationCheckOutcome evaluate(CanonicalTradePayload payload, ValidationContext context) {
        CanonicalTradePayload.ProductTerms terms = payload.productTerms();
        if (terms == null) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of("reason", "Missing product_terms for PRIVATE_PLACEMENT"));
        }

        if (!Boolean.TRUE.equals(terms.accreditedInvestorFlag())) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of("reason", "accredited_investor_flag must be true for PRIVATE_PLACEMENT"));
        }

        if (terms.calledAmount() == null || terms.commitmentAmount() == null) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of("reason", "Missing called_amount or commitment_amount"));
        }

        if (terms.calledAmount().signum() < 0 || terms.commitmentAmount().signum() <= 0) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of("reason", "called_amount must be non-negative and commitment_amount must be positive"));
        }

        if (terms.calledAmount().compareTo(terms.commitmentAmount()) > 0) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of(
                            "reason", "called_amount exceeds commitment_amount",
                            "calledAmount", terms.calledAmount().toPlainString(),
                            "commitmentAmount", terms.commitmentAmount().toPlainString()
                    ));
        }

        return ValidationCheckOutcome.pass(RULE_ID, "DETERMINISTIC_GUARD");
    }
}
