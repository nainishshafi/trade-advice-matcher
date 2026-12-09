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
@Table(name = "validation_check_result")
public class ValidationCheckResultEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "trade_case_id", nullable = false)
    private UUID tradeCaseId;

    @Column(name = "payload_id")
    private UUID payloadId;

    @Column(name = "check_category", nullable = false, length = 32)
    private String checkCategory;

    @Column(name = "rule_id", nullable = false, length = 64)
    private String ruleId;

    @Column(name = "passed", nullable = false)
    private boolean passed;

    @Column(name = "hard_stop", nullable = false)
    private boolean hardStop;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "discrepancy_detail", columnDefinition = "jsonb")
    private String discrepancyDetail;

    @Column(name = "executed_at", nullable = false, updatable = false)
    private Instant executedAt = Instant.now();

    protected ValidationCheckResultEntity() {
    }

    public ValidationCheckResultEntity(
            UUID tradeCaseId,
            UUID payloadId,
            String checkCategory,
            String ruleId,
            boolean passed,
            boolean hardStop,
            String discrepancyDetail) {
        this.tradeCaseId = tradeCaseId;
        this.payloadId = payloadId;
        this.checkCategory = checkCategory;
        this.ruleId = ruleId;
        this.passed = passed;
        this.hardStop = hardStop;
        this.discrepancyDetail = discrepancyDetail;
    }

    public UUID getId() {
        return id;
    }

    public String getRuleId() {
        return ruleId;
    }

    public boolean isPassed() {
        return passed;
    }

    public boolean isHardStop() {
        return hardStop;
    }

    public String getCheckCategory() {
        return checkCategory;
    }

    public String getDiscrepancyDetail() {
        return discrepancyDetail;
    }
}
