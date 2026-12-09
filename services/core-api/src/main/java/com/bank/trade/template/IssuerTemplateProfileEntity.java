package com.bank.trade.template;

import com.bank.trade.ingestion.InstrumentType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "issuer_template_profile")
public class IssuerTemplateProfileEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "issuer_template_id", nullable = false, length = 128)
    private String issuerTemplateId;

    @Column(name = "version", nullable = false)
    private int version;

    @Enumerated(EnumType.STRING)
    @Column(name = "instrument_type", nullable = false, length = 32)
    private InstrumentType instrumentType;

    @Column(name = "sub_product_type", length = 64)
    private String subProductType;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "mapping_rules", nullable = false, columnDefinition = "jsonb")
    private String mappingRules;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "tolerance_profile", nullable = false, columnDefinition = "jsonb")
    private String toleranceProfile;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 24)
    private TemplateStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "quarantine_status", nullable = false, length = 24)
    private QuarantineStatus quarantineStatus = QuarantineStatus.ACTIVE;

    @Column(name = "burn_in_remaining", nullable = false)
    private short burnInRemaining = 0;

    @Column(name = "approved_by", length = 64)
    private String approvedBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected IssuerTemplateProfileEntity() {
    }

    public IssuerTemplateProfileEntity(
            String issuerTemplateId,
            int version,
            InstrumentType instrumentType,
            String subProductType,
            String mappingRules,
            String toleranceProfile,
            TemplateStatus status,
            String approvedBy) {
        this.issuerTemplateId = issuerTemplateId;
        this.version = version;
        this.instrumentType = instrumentType;
        this.subProductType = subProductType;
        this.mappingRules = mappingRules;
        this.toleranceProfile = toleranceProfile;
        this.status = status;
        this.approvedBy = approvedBy;
    }

    public UUID getId() {
        return id;
    }

    public String getIssuerTemplateId() {
        return issuerTemplateId;
    }

    public int getVersion() {
        return version;
    }

    public InstrumentType getInstrumentType() {
        return instrumentType;
    }

    public String getSubProductType() {
        return subProductType;
    }

    public String getMappingRules() {
        return mappingRules;
    }

    public String getToleranceProfile() {
        return toleranceProfile;
    }

    public TemplateStatus getStatus() {
        return status;
    }

    public void setStatus(TemplateStatus status) {
        this.status = status;
    }

    public QuarantineStatus getQuarantineStatus() {
        return quarantineStatus;
    }

    public void setQuarantineStatus(QuarantineStatus quarantineStatus) {
        this.quarantineStatus = quarantineStatus;
    }

    public short getBurnInRemaining() {
        return burnInRemaining;
    }

    public void setBurnInRemaining(short burnInRemaining) {
        this.burnInRemaining = burnInRemaining;
    }

    public String getApprovedBy() {
        return approvedBy;
    }

    public void setApprovedBy(String approvedBy) {
        this.approvedBy = approvedBy;
    }
}
