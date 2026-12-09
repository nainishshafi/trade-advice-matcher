package com.bank.trade.validation;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface FieldCitationRepository extends JpaRepository<FieldCitationEntity, UUID> {
    List<FieldCitationEntity> findByPayloadId(UUID payloadId);
}
