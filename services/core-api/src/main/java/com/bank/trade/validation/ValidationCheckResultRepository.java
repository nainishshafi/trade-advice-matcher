package com.bank.trade.validation;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface ValidationCheckResultRepository extends JpaRepository<ValidationCheckResultEntity, UUID> {
    List<ValidationCheckResultEntity> findByTradeCaseId(UUID tradeCaseId);

    List<ValidationCheckResultEntity> findByPayloadId(UUID payloadId);
}
