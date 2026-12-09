package com.bank.trade.ingestion;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TradeCaseRepository extends JpaRepository<TradeCaseEntity, UUID> {

    Optional<TradeCaseEntity> findByIdempotencyKey(String idempotencyKey);

    List<TradeCaseEntity> findByStatusInOrderByCreatedAtAsc(Collection<TradeStatus> statuses);
}
