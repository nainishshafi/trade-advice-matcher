package com.bank.trade.hitl;

import jakarta.validation.constraints.Min;

public record CheckerReleaseRequest(
        @Min(0) int dwellTimeMs,
        String releaseComment
) {
}
