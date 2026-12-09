package com.bank.trade.validation;

import org.springframework.stereotype.Component;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;

/**
 * GUARD-DATE-001: trade_date <= settlement_date and settlement_date is a valid business day.
 */
@Component
public class DateBusinessDayGuardRule implements GuardRule {

    public static final String RULE_ID = "GUARD-DATE-001";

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
        LocalDate tradeDate = payload.tradeDate();
        LocalDate settlementDate = payload.settlementDate();

        if (tradeDate == null || settlementDate == null) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of("reason", "Missing trade_date or settlement_date"));
        }

        if (tradeDate.isAfter(settlementDate)) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of(
                            "reason", "trade_date is after settlement_date",
                            "tradeDate", tradeDate.toString(),
                            "settlementDate", settlementDate.toString()
                    ));
        }

        if (!isBusinessDay(settlementDate, context.holidays())) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of(
                            "reason", "settlement_date is not a valid business day",
                            "settlementDate", settlementDate.toString()
                    ));
        }

        return ValidationCheckOutcome.pass(RULE_ID, "DETERMINISTIC_GUARD");
    }

    public static boolean isBusinessDay(LocalDate date, Set<LocalDate> holidays) {
        DayOfWeek dow = date.getDayOfWeek();
        if (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY) {
            return false;
        }
        return holidays == null || !holidays.contains(date);
    }
}
