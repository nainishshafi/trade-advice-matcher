package com.bank.trade.template;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface IssuerTemplateProfileRepository extends JpaRepository<IssuerTemplateProfileEntity, UUID> {

    Optional<IssuerTemplateProfileEntity> findTopByIssuerTemplateIdAndStatusOrderByVersionDesc(
            String issuerTemplateId, TemplateStatus status);

    List<IssuerTemplateProfileEntity> findByIssuerTemplateIdAndStatus(
            String issuerTemplateId, TemplateStatus status);

    Optional<IssuerTemplateProfileEntity> findByIssuerTemplateIdAndVersion(String issuerTemplateId, int version);

    List<IssuerTemplateProfileEntity> findByIssuerTemplateIdOrderByVersionDesc(String issuerTemplateId);

    List<IssuerTemplateProfileEntity> findAllByOrderByIssuerTemplateIdAscVersionDesc();
}
