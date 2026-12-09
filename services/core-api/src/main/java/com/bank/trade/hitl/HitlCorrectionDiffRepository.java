package com.bank.trade.hitl;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface HitlCorrectionDiffRepository extends JpaRepository<HitlCorrectionDiffEntity, UUID> {
    List<HitlCorrectionDiffEntity> findByTradeCaseId(UUID tradeCaseId);
}
