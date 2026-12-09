package com.bank.trade.validation;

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
@Table(name = "extracted_trade_payload")
public class ExtractedTradePayloadEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "trade_case_id", nullable = false)
    private UUID tradeCaseId;

    @Column(name = "attempt_no", nullable = false)
    private short attemptNo;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "canonical_json", nullable = false, columnDefinition = "jsonb")
    private String canonicalJson;

    @Column(name = "model_id", nullable = false, length = 128)
    private String modelId;

    @Column(name = "model_version", nullable = false, length = 64)
    private String modelVersion;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "token_usage", nullable = false, columnDefinition = "jsonb")
    private String tokenUsage;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected ExtractedTradePayloadEntity() {
    }

    public ExtractedTradePayloadEntity(
            UUID tradeCaseId,
            short attemptNo,
            String canonicalJson,
            String modelId,
            String modelVersion,
            String tokenUsage) {
        this.tradeCaseId = tradeCaseId;
        this.attemptNo = attemptNo;
        this.canonicalJson = canonicalJson;
        this.modelId = modelId;
        this.modelVersion = modelVersion;
        this.tokenUsage = tokenUsage;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTradeCaseId() {
        return tradeCaseId;
    }

    public short getAttemptNo() {
        return attemptNo;
    }

    public String getCanonicalJson() {
        return canonicalJson;
    }

    public String getModelId() {
        return modelId;
    }

    public String getModelVersion() {
        return modelVersion;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
