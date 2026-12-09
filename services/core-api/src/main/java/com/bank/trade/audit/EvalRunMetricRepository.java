package com.bank.trade.audit;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface EvalRunMetricRepository extends JpaRepository<EvalRunMetricEntity, UUID> {

    List<EvalRunMetricEntity> findTop50ByOrderByCreatedAtDesc();

    List<EvalRunMetricEntity> findTop50ByRunModeOrderByCreatedAtDesc(String runMode);

    List<EvalRunMetricEntity> findTop50ByIssuerTemplateIdOrderByCreatedAtDesc(String issuerTemplateId);

    List<EvalRunMetricEntity> findTop50ByRunModeAndIssuerTemplateIdOrderByCreatedAtDesc(
            String runMode, String issuerTemplateId);
}
