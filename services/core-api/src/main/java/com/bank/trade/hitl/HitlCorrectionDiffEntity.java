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
@Table(name = "hitl_correction_diff")
public class HitlCorrectionDiffEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "trade_case_id", nullable = false)
    private UUID tradeCaseId;

    @Column(name = "field_name", nullable = false, length = 128)
    private String fieldName;

    @Column(name = "original_value")
    private String originalValue;

    @Column(name = "corrected_value")
    private String correctedValue;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "user_corrected_bbox", columnDefinition = "real[4]")
    private float[] userCorrectedBbox;

    @Column(name = "reason_code", nullable = false, length = 64)
    private String reasonCode;

    @Column(name = "actor_id", nullable = false, length = 64)
    private String actorId;

    @Column(name = "actor_role", nullable = false, length = 24)
    private String actorRole;

    @Column(name = "dwell_time_ms", nullable = false)
    private int dwellTimeMs;

    @Column(name = "verified_by_checker_id", length = 64)
    private String verifiedByCheckerId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected HitlCorrectionDiffEntity() {
    }

    public HitlCorrectionDiffEntity(
            UUID tradeCaseId,
            String fieldName,
            String originalValue,
            String correctedValue,
            float[] userCorrectedBbox,
            String reasonCode,
            String actorId,
            String actorRole,
            int dwellTimeMs) {
        this.tradeCaseId = tradeCaseId;
        this.fieldName = fieldName;
        this.originalValue = originalValue;
        this.correctedValue = correctedValue;
        this.userCorrectedBbox = userCorrectedBbox;
        this.reasonCode = reasonCode;
        this.actorId = actorId;
        this.actorRole = actorRole;
        this.dwellTimeMs = dwellTimeMs;
    }

    public UUID getId() {
        return id;
    }

    public String getFieldName() {
        return fieldName;
    }

    public String getReasonCode() {
        return reasonCode;
    }

    public int getDwellTimeMs() {
        return dwellTimeMs;
    }

    public String getVerifiedByCheckerId() {
        return verifiedByCheckerId;
    }

    public void setVerifiedByCheckerId(String verifiedByCheckerId) {
        this.verifiedByCheckerId = verifiedByCheckerId;
    }

    public String getOriginalValue() {
        return originalValue;
    }

    public String getCorrectedValue() {
        return correctedValue;
    }

    public String getActorId() {
        return actorId;
    }

    public String getActorRole() {
        return actorRole;
    }
}
