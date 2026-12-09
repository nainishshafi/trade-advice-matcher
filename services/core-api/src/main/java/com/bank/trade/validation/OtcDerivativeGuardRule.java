package com.bank.trade.validation;

import com.bank.trade.ingestion.InstrumentType;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Map;

/**
 * Product invariants for OTC_DERIVATIVE:
 * - isda_master_ref matches counterparty master
 * - leverage_ratio >= 1.0
 * - premium_date is a valid business day
 */
@Component
public class OtcDerivativeGuardRule implements GuardRule {

    public static final String RULE_ID = "GUARD-PROD-OTC-001";

    @Override
    public String ruleId() {
        return RULE_ID;
    }

    @Override
    public boolean supports(CanonicalTradePayload payload) {
        return payload.instrumentType() == InstrumentType.OTC_DERIVATIVE;
    }

    @Override
    public ValidationCheckOutcome evaluate(CanonicalTradePayload payload, ValidationContext context) {
        CanonicalTradePayload.ProductTerms terms = payload.productTerms();
        if (terms == null) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of("reason", "Missing product_terms for OTC_DERIVATIVE"));
        }

        if (terms.isdaMasterRef() == null || terms.isdaMasterRef().isBlank()) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of("reason", "Missing isda_master_ref"));
        }

        if (context.validIsdaMasterRefs() == null || !context.validIsdaMasterRefs().contains(terms.isdaMasterRef())) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of("reason", "isda_master_ref does not match counterparty master",
                           "isdaMasterRef", terms.isdaMasterRef()));
        }

        if (terms.leverageRatio() == null || terms.leverageRatio().compareTo(BigDecimal.ONE) < 0) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of("reason", "leverage_ratio must be >= 1.0",
                           "leverageRatio", String.valueOf(terms.leverageRatio())));
        }

        if (terms.premiumDate() == null || !DateBusinessDayGuardRule.isBusinessDay(terms.premiumDate(), context.holidays())) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of("reason", "premium_date must be a valid business day",
                           "premiumDate", String.valueOf(terms.premiumDate())));
        }

        return ValidationCheckOutcome.pass(RULE_ID, "DETERMINISTIC_GUARD");
    }
}
