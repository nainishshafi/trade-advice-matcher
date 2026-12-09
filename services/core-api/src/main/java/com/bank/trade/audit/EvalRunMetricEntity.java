package com.bank.trade.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "eval_run_metric")
public class EvalRunMetricEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "run_mode", nullable = false, length = 16)
    private String runMode;

    @Column(name = "issuer_template_id", nullable = false, length = 128)
    private String issuerTemplateId;

    @Column(name = "model_id", nullable = false, length = 128)
    private String modelId;

    @Column(name = "model_version", nullable = false, length = 64)
    private String modelVersion;

    @Column(name = "critical_field_em", nullable = false, precision = 5, scale = 4)
    private BigDecimal criticalFieldEm;

    @Column(name = "spatial_iou_pass_rate", nullable = false, precision = 5, scale = 4)
    private BigDecimal spatialIouPassRate;

    @Column(name = "tasks_missing_citation", nullable = false)
    private int tasksMissingCitation;

    @Column(name = "tasks_ignoring_citation", nullable = false)
    private int tasksIgnoringCitation;

    @Column(name = "ece_score", precision = 5, scale = 4)
    private BigDecimal eceScore;

    @Column(name = "residual_pii_rate", nullable = false, precision = 5, scale = 4)
    private BigDecimal residualPiiRate;

    @Column(name = "wilson_ci_low", precision = 5, scale = 4)
    private BigDecimal wilsonCiLow;

    @Column(name = "wilson_ci_high", precision = 5, scale = 4)
    private BigDecimal wilsonCiHigh;

    @Column(name = "mcnemar_p_value", precision = 6, scale = 5)
    private BigDecimal mcnemarPValue;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected EvalRunMetricEntity() {
    }

    public UUID getId() {
        return id;
    }

    public String getRunMode() {
        return runMode;
    }

    public String getIssuerTemplateId() {
        return issuerTemplateId;
    }

    public String getModelId() {
        return modelId;
    }

    public String getModelVersion() {
        return modelVersion;
    }

    public BigDecimal getCriticalFieldEm() {
        return criticalFieldEm;
    }

    public BigDecimal getSpatialIouPassRate() {
        return spatialIouPassRate;
    }

    public int getTasksMissingCitation() {
        return tasksMissingCitation;
    }

    public int getTasksIgnoringCitation() {
        return tasksIgnoringCitation;
    }

    public BigDecimal getEceScore() {
        return eceScore;
    }

    public BigDecimal getResidualPiiRate() {
        return residualPiiRate;
    }

    public BigDecimal getWilsonCiLow() {
        return wilsonCiLow;
    }

    public BigDecimal getWilsonCiHigh() {
        return wilsonCiHigh;
    }

    public BigDecimal getMcNemarPValue() {
        return mcnemarPValue;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
