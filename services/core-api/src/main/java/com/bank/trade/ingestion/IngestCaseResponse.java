package com.bank.trade.ingestion;

import java.util.UUID;

public record IngestCaseResponse(
        UUID tradeCaseId,
        String idempotencyKey,
        TradeStatus status,
        boolean duplicate
) {
}
