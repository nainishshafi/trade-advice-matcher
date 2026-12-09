package com.bank.trade.validation;

import com.bank.trade.ingestion.InstrumentType;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

/**
 * GUARD-MATH-001: Notional * Price (+/- accrued/fees) == Settlement Amount within configured tolerance.
 */
@Component
public class MathSettlementGuardRule implements GuardRule {

    public static final String RULE_ID = "GUARD-MATH-001";
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    @Override
    public String ruleId() {
        return RULE_ID;
    }

    @Override
    public boolean supports(CanonicalTradePayload payload) {
        return true;
    }

    @Override
    public ValidationCheckOutcome evaluate(CanonicalTradePayload payload, ValidationContext context) {
        if (payload.notional() == null || payload.notional().amount() == null
                || payload.priceOrLevel() == null
                || payload.settlementAmount() == null || payload.settlementAmount().amount() == null) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of("reason", "Missing notional, priceOrLevel, or settlementAmount"));
        }

        if (payload.notional().amount().signum() <= 0
                || payload.priceOrLevel().signum() <= 0
                || payload.settlementAmount().amount().signum() <= 0) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of("reason", "notional, priceOrLevel, and settlementAmount must be positive"));
        }

        if (payload.notional().currency() != null && payload.settlementAmount().currency() != null
                && !payload.notional().currency().equalsIgnoreCase(payload.settlementAmount().currency())) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of(
                            "reason", "Currency mismatch between notional and settlementAmount",
                            "notionalCurrency", payload.notional().currency(),
                            "settlementCurrency", payload.settlementAmount().currency()
                    ));
        }

        boolean isPercentageQuote = payload.priceQuoteIsPercentage() != null
                ? payload.priceQuoteIsPercentage()
                : payload.instrumentType() == InstrumentType.STRUCTURED_NOTE;

        BigDecimal effectivePrice = isPercentageQuote
                ? payload.priceOrLevel().divide(HUNDRED, 10, RoundingMode.HALF_UP)
                : payload.priceOrLevel();

        BigDecimal principal = payload.notional().amount().multiply(effectivePrice);
        BigDecimal accruedAndFees = payload.accruedAndFeesAmount() != null
                ? payload.accruedAndFeesAmount()
                : BigDecimal.ZERO;

        BigDecimal expectedSettlement = principal.add(accruedAndFees).setScale(2, RoundingMode.HALF_UP);
        BigDecimal actualSettlement = payload.settlementAmount().amount().setScale(2, RoundingMode.HALF_UP);
        BigDecimal diff = expectedSettlement.subtract(actualSettlement).abs();

        BigDecimal tolerance = context.mathToleranceAbs() != null
                ? context.mathToleranceAbs()
                : new BigDecimal("0.05");

        if (diff.compareTo(tolerance) > 0) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of(
                            "reason", "Settlement amount arithmetic mismatch",
                            "expectedSettlement", expectedSettlement.toPlainString(),
                            "actualSettlement", actualSettlement.toPlainString(),
                            "delta", diff.toPlainString(),
                            "tolerance", tolerance.toPlainString()
                    ));
        }

        return ValidationCheckOutcome.pass(RULE_ID, "DETERMINISTIC_GUARD");
    }
}
