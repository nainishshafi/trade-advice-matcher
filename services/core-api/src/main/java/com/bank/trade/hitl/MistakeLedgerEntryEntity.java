package com.bank.trade.hitl;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "mistake_ledger_entry")
public class MistakeLedgerEntryEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "mistake_type", nullable = false, length = 32)
    private String mistakeType;

    @Column(name = "issuer_template_id", nullable = false, length = 128)
    private String issuerTemplateId;

    @Column(name = "field_name", nullable = false, length = 128)
    private String fieldName;

    @Column(name = "root_cause_code", nullable = false, length = 64)
    private String rootCauseCode;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "anonymized_diff", nullable = false, columnDefinition = "jsonb")
    private String anonymizedDiff;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "source_citation", nullable = false, columnDefinition = "jsonb")
    private String sourceCitation;

    @Column(name = "resolution_rule")
    private String resolutionRule;

    @Column(name = "cluster_id")
    private UUID clusterId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected MistakeLedgerEntryEntity() {
    }

    public MistakeLedgerEntryEntity(
            String mistakeType,
            String issuerTemplateId,
            String fieldName,
            String rootCauseCode,
            String anonymizedDiff,
            String sourceCitation,
            String resolutionRule) {
        this.mistakeType = mistakeType;
        this.issuerTemplateId = issuerTemplateId;
        this.fieldName = fieldName;
        this.rootCauseCode = rootCauseCode;
        this.anonymizedDiff = anonymizedDiff;
        this.sourceCitation = sourceCitation;
        this.resolutionRule = resolutionRule;
    }

    public UUID getId() {
        return id;
    }

    public String getMistakeType() {
        return mistakeType;
    }

    public String getFieldName() {
        return fieldName;
    }
}
