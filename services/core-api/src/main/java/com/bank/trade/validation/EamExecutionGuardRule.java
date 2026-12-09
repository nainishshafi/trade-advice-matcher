package com.bank.trade.validation;

import com.bank.trade.ingestion.InstrumentType;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

/**
 * Product invariants for EAM_EXECUTION:
 * - net_price vs gross_price delta reconciles with brokerage_commission + retrocession_or_markup_bps
 * - active POA for eam_entity_id
 */
@Component
public class EamExecutionGuardRule implements GuardRule {

    public static final String RULE_ID = "GUARD-PROD-EAM-001";
    private static final BigDecimal BPS_DIVISOR = new BigDecimal("10000");

    @Override
    public String ruleId() {
        return RULE_ID;
    }

    @Override
    public boolean supports(CanonicalTradePayload payload) {
        return payload.instrumentType() == InstrumentType.EAM_EXECUTION;
    }

    @Override
    public ValidationCheckOutcome evaluate(CanonicalTradePayload payload, ValidationContext context) {
        CanonicalTradePayload.ProductTerms terms = payload.productTerms();
        if (terms == null) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of("reason", "Missing product_terms for EAM_EXECUTION"));
        }

        if (terms.eamEntityId() == null || terms.eamEntityId().isBlank()
                || context.activeEamPoaEntityIds() == null
                || !context.activeEamPoaEntityIds().contains(terms.eamEntityId())) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of("reason", "No active Power of Attorney (POA) for eam_entity_id",
                           "eamEntityId", String.valueOf(terms.eamEntityId())));
        }

        if (terms.grossPrice() == null || terms.netPrice() == null) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of("reason", "Missing gross_price or net_price"));
        }

        if (terms.grossPrice().signum() <= 0 || terms.netPrice().signum() <= 0) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of("reason", "gross_price and net_price must be positive"));
        }

        BigDecimal commission = terms.brokerageCommission() != null ? terms.brokerageCommission() : BigDecimal.ZERO;
        BigDecimal retroBps = terms.retrocessionOrMarkupBps() != null ? terms.retrocessionOrMarkupBps() : BigDecimal.ZERO;
        if (commission.signum() < 0 || retroBps.signum() < 0) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of("reason", "brokerage_commission and retrocession_or_markup_bps must be non-negative"));
        }

        if ("BUY".equalsIgnoreCase(payload.buySellDirection()) && terms.netPrice().compareTo(terms.grossPrice()) < 0) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of("reason", "BUY EAM execution net_price cannot be less than gross_price"));
        }
        if ("SELL".equalsIgnoreCase(payload.buySellDirection()) && terms.netPrice().compareTo(terms.grossPrice()) > 0) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of("reason", "SELL EAM execution net_price cannot exceed gross_price"));
        }
        BigDecimal retroAmount = terms.grossPrice()
                .multiply(retroBps)
                .divide(BPS_DIVISOR, 6, RoundingMode.HALF_UP);

        BigDecimal expectedDelta = commission.add(retroAmount).abs();
        BigDecimal actualDelta = terms.netPrice().subtract(terms.grossPrice()).abs();

        BigDecimal tolerance = context.mathToleranceAbs() != null
                ? context.mathToleranceAbs()
                : new BigDecimal("0.05");

        if (expectedDelta.subtract(actualDelta).abs().compareTo(tolerance) > 0) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of(
                            "reason", "net_price vs gross_price delta does not reconcile with brokerage_commission + retrocession_or_markup_bps",
                            "expectedDelta", expectedDelta.toPlainString(),
                            "actualDelta", actualDelta.toPlainString()
                    ));
        }

        return ValidationCheckOutcome.pass(RULE_ID, "DETERMINISTIC_GUARD");
    }
}
