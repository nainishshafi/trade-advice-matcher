package com.bank.trade.audit;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AuditEventRepository extends JpaRepository<AuditEventEntity, AuditEventId> {

    @Query(value = "SELECT pg_advisory_xact_lock(hashtext(:tradeCaseId))", nativeQuery = true)
    void acquireAdvisoryLock(@Param("tradeCaseId") String tradeCaseId);

    Optional<AuditEventEntity> findTopByTradeCaseIdOrderByIdDesc(UUID tradeCaseId);

    List<AuditEventEntity> findByTradeCaseIdOrderByIdAsc(UUID tradeCaseId);
}
