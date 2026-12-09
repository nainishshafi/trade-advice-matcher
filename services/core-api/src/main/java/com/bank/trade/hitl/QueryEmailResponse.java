package com.bank.trade.hitl;

import java.time.Instant;
import java.util.UUID;

public record QueryEmailResponse(
        UUID tradeCaseId,
        String recipientAddress,
        String subject,
        String sentBy,
        Instant sentAt,
        String status
) {
}
