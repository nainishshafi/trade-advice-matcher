package com.bank.trade.validation;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Set;

public record ValidationContext(
        BigDecimal mathToleranceAbs,
        Set<LocalDate> holidays,
        Set<String> validIsdaMasterRefs,
        Set<String> activeEamPoaEntityIds
) {
    public static ValidationContext defaults() {
        return new ValidationContext(
                new BigDecimal("0.05"),
                Set.of(),
                Set.of(),
                Set.of());
    }
}
