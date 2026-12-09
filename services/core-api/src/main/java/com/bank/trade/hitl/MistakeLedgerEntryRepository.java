package com.bank.trade.hitl;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface MistakeLedgerEntryRepository extends JpaRepository<MistakeLedgerEntryEntity, UUID> {
    List<MistakeLedgerEntryEntity> findTop10ByIssuerTemplateIdOrderByCreatedAtDesc(String issuerTemplateId);
}
