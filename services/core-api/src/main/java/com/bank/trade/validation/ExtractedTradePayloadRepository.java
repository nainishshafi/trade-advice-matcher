package com.bank.trade.validation;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface ExtractedTradePayloadRepository extends JpaRepository<ExtractedTradePayloadEntity, UUID> {
    Optional<ExtractedTradePayloadEntity> findTopByTradeCaseIdOrderByAttemptNoDesc(UUID tradeCaseId);
}
