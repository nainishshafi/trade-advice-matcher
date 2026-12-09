package com.bank.trade.hitl;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

public record CheckerRejectRequest(
        @Min(0) int dwellTimeMs,
        @NotBlank String fieldName,
        @NotBlank String rootCauseCode,
        @NotBlank String rejectionReason,
        boolean falseAutoStage
) {
}
