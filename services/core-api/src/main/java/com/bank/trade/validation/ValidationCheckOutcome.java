package com.bank.trade.validation;

import java.util.Map;

public record ValidationCheckOutcome(
        String ruleId,
        String checkCategory,
        boolean passed,
        boolean hardStop,
        Map<String, Object> discrepancyDetail
) {
    public static ValidationCheckOutcome pass(String ruleId, String checkCategory) {
        return new ValidationCheckOutcome(ruleId, checkCategory, true, false, Map.of());
    }

    public static ValidationCheckOutcome failHard(String ruleId, String checkCategory, Map<String, Object> detail) {
        return new ValidationCheckOutcome(ruleId, checkCategory, false, true, detail);
    }
}
