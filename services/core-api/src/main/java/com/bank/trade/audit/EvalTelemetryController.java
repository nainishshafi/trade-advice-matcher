package com.bank.trade.audit;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Exposes evaluation run telemetry (eval_run_metric) for ops-workbench dashboards.
 */
@RestController
@RequestMapping("/api/v1/evals")
public class EvalTelemetryController {

    private static final Set<String> VALID_RUN_MODES = Set.of("OFFLINE_CI", "SHADOW", "ONLINE_DAILY");

    private final EvalRunMetricRepository metricRepository;

    public EvalTelemetryController(EvalRunMetricRepository metricRepository) {
        this.metricRepository = metricRepository;
    }

    @GetMapping("/telemetry")
    @PreAuthorize("hasAnyRole('OPS_MAKER','OPS_CHECKER','OPS_LEAD','COMPLIANCE_AUDITOR')")
    public ResponseEntity<EvalTelemetrySummaryResponse> getTelemetry(
            @RequestParam(required = false) String runMode,
            @RequestParam(required = false) String issuerTemplateId) {

        List<EvalRunMetricEntity> runs = queryRuns(runMode, issuerTemplateId);
        List<EvalMetricItem> items = runs.stream().map(EvalTelemetryController::toItem).toList();
        EvalMetricItem latest = items.isEmpty() ? null : items.get(0);

        BigDecimal avgCriticalEm = average(runs.stream().map(EvalRunMetricEntity::getCriticalFieldEm).toList());
        BigDecimal avgSpatialIou = average(runs.stream().map(EvalRunMetricEntity::getSpatialIouPassRate).toList());
        BigDecimal avgResidualPii = average(runs.stream().map(EvalRunMetricEntity::getResidualPiiRate).toList());
        int totalMissingCitations = runs.stream().mapToInt(EvalRunMetricEntity::getTasksMissingCitation).sum();
        int totalIgnoringCitations = runs.stream().mapToInt(EvalRunMetricEntity::getTasksIgnoringCitation).sum();

        return ResponseEntity.ok(new EvalTelemetrySummaryResponse(
                runs.size(),
                avgCriticalEm,
                avgSpatialIou,
                avgResidualPii,
                totalMissingCitations,
                totalIgnoringCitations,
                latest,
                items));
    }

    private List<EvalRunMetricEntity> queryRuns(String runMode, String issuerTemplateId) {
        boolean hasMode = runMode != null && !runMode.isBlank();
        boolean hasTemplate = issuerTemplateId != null && !issuerTemplateId.isBlank();

        String normalizedMode = null;
        if (hasMode) {
            normalizedMode = runMode.trim().toUpperCase();
            if (!VALID_RUN_MODES.contains(normalizedMode)) {
                throw new IllegalArgumentException(
                        "Invalid runMode: " + runMode + ". Expected one of " + VALID_RUN_MODES);
            }
        }

        if (hasMode && hasTemplate) {
            return metricRepository.findTop50ByRunModeAndIssuerTemplateIdOrderByCreatedAtDesc(
                    normalizedMode, issuerTemplateId.trim());
        }
        if (hasMode) {
            return metricRepository.findTop50ByRunModeOrderByCreatedAtDesc(normalizedMode);
        }
        if (hasTemplate) {
            return metricRepository.findTop50ByIssuerTemplateIdOrderByCreatedAtDesc(issuerTemplateId.trim());
        }
        return metricRepository.findTop50ByOrderByCreatedAtDesc();
    }

    private static BigDecimal average(List<BigDecimal> values) {
        if (values.isEmpty()) {
            return BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        }
        BigDecimal sum = values.stream()
                .filter(v -> v != null)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        long count = values.stream().filter(v -> v != null).count();
        if (count == 0) {
            return BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        }
        return sum.divide(BigDecimal.valueOf(count), 4, RoundingMode.HALF_UP);
    }

    private static EvalMetricItem toItem(EvalRunMetricEntity e) {
        return new EvalMetricItem(
                e.getId(),
                e.getRunMode(),
                e.getIssuerTemplateId(),
                e.getModelId(),
                e.getModelVersion(),
                e.getCriticalFieldEm(),
                e.getSpatialIouPassRate(),
                e.getTasksMissingCitation(),
                e.getTasksIgnoringCitation(),
                e.getEceScore(),
                e.getResidualPiiRate(),
                e.getWilsonCiLow(),
                e.getWilsonCiHigh(),
                e.getMcNemarPValue(),
                e.getCreatedAt());
    }

    public record EvalTelemetrySummaryResponse(
            int totalRuns,
            BigDecimal avgCriticalFieldEm,
            BigDecimal avgSpatialIouPassRate,
            BigDecimal avgResidualPiiRate,
            int totalTasksMissingCitation,
            int totalTasksIgnoringCitation,
            EvalMetricItem latestRun,
            List<EvalMetricItem> runs
    ) {
    }

    public record EvalMetricItem(
            UUID id,
            String runMode,
            String issuerTemplateId,
            String modelId,
            String modelVersion,
            BigDecimal criticalFieldEm,
            BigDecimal spatialIouPassRate,
            int tasksMissingCitation,
            int tasksIgnoringCitation,
            BigDecimal eceScore,
            BigDecimal residualPiiRate,
            BigDecimal wilsonCiLow,
            BigDecimal wilsonCiHigh,
            BigDecimal mcnemarPValue,
            Instant createdAt
    ) {
    }
}
