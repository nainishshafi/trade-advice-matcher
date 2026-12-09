package com.bank.trade.ingestion;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface EmailThreadMessageRepository extends JpaRepository<EmailThreadMessageEntity, UUID> {
    List<EmailThreadMessageEntity> findByTradeCaseIdOrderByReceivedAtAsc(UUID tradeCaseId);
}
