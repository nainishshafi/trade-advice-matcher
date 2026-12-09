package com.bank.trade.routing;

import com.bank.trade.temenos.TemenosReconciliationReport;
import com.bank.trade.template.QuarantineStatus;
import com.bank.trade.template.TemplateRegistryService;
import com.bank.trade.validation.CitationStatus;
import com.bank.trade.validation.ValidationSummary;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Risk-based router deciding AUTO_STAGE vs EXCEPTION_QUEUE.
 * Any hard-stop guard, BAD_CITATION/MISSING, T24 mismatch/degradation,
 * non-ACTIVE quarantine status, or sub-threshold confidence forces EXCEPTION_QUEUE.
 */
@Service
public class RiskBasedRouter {

    private static final BigDecimal DEFAULT_CONFIDENCE_THRESHOLD = new BigDecimal("0.920");

    private final TemplateRegistryService templateRegistry;

    public RiskBasedRouter(TemplateRegistryService templateRegistry) {
        this.templateRegistry = templateRegistry;
    }

    public RoutingResult route(
            String issuerTemplateId,
            ValidationSummary validationSummary,
            TemenosReconciliationReport temenosReport) {

        List<String> reasons = new ArrayList<>();

        if (validationSummary.anyHardStop() || !validationSummary.allGuardsPassed()) {
            reasons.add("DETERMINISTIC_GUARD_FAILURE");
        }

        if (validationSummary.fieldConfidences().isEmpty() || validationSummary.citationStatuses().isEmpty()) {
            reasons.add("MISSING_CITATION");
        } else if (!validationSummary.allCitationsVerified()) {
            boolean hasMissing = validationSummary.citationStatuses().values().stream()
                    .anyMatch(s -> s == CitationStatus.MISSING);
            reasons.add(hasMissing ? "MISSING_CITATION" : "BAD_CITATION");
        }

        if (temenosReport.degraded()) {
            reasons.add("TEMENOS_T24_DEGRADED_FAIL_CLOSED");
        } else if (!temenosReport.allMatched()) {
            reasons.add("TEMENOS_T24_MISMATCH");
        }

        var profileOpt = templateRegistry.getActiveProfile(issuerTemplateId);
        Map<String, BigDecimal> thresholds = Map.of();
        if (profileOpt.isPresent()) {
            var profile = profileOpt.get();
            thresholds = profile.confidenceThresholds() != null ? profile.confidenceThresholds() : Map.of();
            if (profile.quarantineStatus() == QuarantineStatus.QUARANTINED) {
                reasons.add("TEMPLATE_QUARANTINED");
            } else if (profile.quarantineStatus() == QuarantineStatus.BURN_IN) {
                reasons.add("TEMPLATE_BURN_IN_REQUIRED");
            }
        } else {
            reasons.add("NO_PUBLISHED_TEMPLATE_PROFILE");
        }

        for (Map.Entry<String, BigDecimal> entry : validationSummary.fieldConfidences().entrySet()) {
            BigDecimal threshold = thresholds.getOrDefault(entry.getKey(), DEFAULT_CONFIDENCE_THRESHOLD);
            if (entry.getValue() == null || entry.getValue().compareTo(threshold) < 0) {
                reasons.add("LOW_CONFIDENCE:" + entry.getKey());
            }
        }

        RoutingDecision decision = reasons.isEmpty()
                ? RoutingDecision.AUTO_STAGE
                : RoutingDecision.EXCEPTION_QUEUE;

        return new RoutingResult(decision, List.copyOf(reasons));
    }
}
