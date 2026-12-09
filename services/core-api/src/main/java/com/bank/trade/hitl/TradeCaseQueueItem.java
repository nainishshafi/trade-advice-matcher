package com.bank.trade.hitl;

import com.bank.trade.ingestion.InstrumentType;
import com.bank.trade.ingestion.TradeStatus;

import java.time.Instant;
import java.util.UUID;

public record TradeCaseQueueItem(
        UUID id,
        String threadId,
        InstrumentType instrumentType,
        String issuerTemplateId,
        TradeStatus status,
        String routingDecision,
        String makerId,
        String checkerId,
        String t24BookingRef,
        Instant createdAt,
        Instant updatedAt
) {
}
