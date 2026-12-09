package com.bank.trade.validation;

import com.bank.trade.ingestion.InstrumentType;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.Map;

/**
 * Product invariants for STRUCTURED_NOTE:
 * - initial_fixing_date <= trade_date <= settlement_date < maturity_date
 * - barrier (knock-in or knock-out) requires observation_frequency
 */
@Component
public class StructuredNoteGuardRule implements GuardRule {

    public static final String RULE_ID = "GUARD-PROD-SN-001";

    @Override
    public String ruleId() {
        return RULE_ID;
    }

    @Override
    public boolean supports(CanonicalTradePayload payload) {
        return payload.instrumentType() == InstrumentType.STRUCTURED_NOTE;
    }

    @Override
    public ValidationCheckOutcome evaluate(CanonicalTradePayload payload, ValidationContext context) {
        CanonicalTradePayload.ProductTerms terms = payload.productTerms();
        if (terms == null) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of("reason", "Missing product_terms for STRUCTURED_NOTE"));
        }

        LocalDate fixingDate = terms.initialFixingDate();
        LocalDate tradeDate = payload.tradeDate();
        LocalDate settlementDate = payload.settlementDate();
        LocalDate maturityDate = terms.maturityDate();

        if (fixingDate == null || tradeDate == null || settlementDate == null || maturityDate == null) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of("reason", "Missing required dates (initial_fixing_date, trade_date, settlement_date, maturity_date)"));
        }

        if (fixingDate.isAfter(tradeDate) || tradeDate.isAfter(settlementDate) || !settlementDate.isBefore(maturityDate)) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of(
                            "reason", "Date ordering violated: initial_fixing_date <= trade_date <= settlement_date < maturity_date",
                            "initialFixingDate", fixingDate.toString(),
                            "tradeDate", tradeDate.toString(),
                            "settlementDate", settlementDate.toString(),
                            "maturityDate", maturityDate.toString()
                    ));
        }

        boolean hasBarrier = terms.knockInBarrier() != null || terms.knockOutAutocallLevel() != null;
        if (hasBarrier && (terms.observationFrequency() == null || terms.observationFrequency().isBlank())) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of("reason", "Barrier structured note requires non-blank observation_frequency"));
        }

        return ValidationCheckOutcome.pass(RULE_ID, "DETERMINISTIC_GUARD");
    }
}
