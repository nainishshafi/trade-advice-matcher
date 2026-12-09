package com.bank.trade.routing;

import com.bank.trade.ingestion.InstrumentType;
import com.bank.trade.temenos.TemenosCheckResult;
import com.bank.trade.temenos.TemenosReconciliationReport;
import com.bank.trade.template.QuarantineStatus;
import com.bank.trade.template.TemplateRegistryService;
import com.bank.trade.template.TemplateStatus;
import com.bank.trade.validation.CitationStatus;
import com.bank.trade.validation.ValidationSummary;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RiskBasedRouterAndQuarantineTest {

    private TemplateRegistryService templateRegistry;
    private StringRedisTemplate redisTemplate;
    private ListOperations<String, String> listOps;
    private RiskBasedRouter router;
    private QuarantineWindowService quarantineService;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        templateRegistry = mock(TemplateRegistryService.class);
        redisTemplate = mock(StringRedisTemplate.class);
        listOps = mock(ListOperations.class);
        when(redisTemplate.opsForList()).thenReturn(listOps);

        router = new RiskBasedRouter(templateRegistry);
        quarantineService = new QuarantineWindowService(redisTemplate, templateRegistry, 20, 3, 0.15, (short) 20);
    }

    @Test
    void routesCleanHighConfidenceTradeToAutoStage() {
        when(templateRegistry.getActiveProfile("UBS_AUTOCALL_V3"))
                .thenReturn(Optional.of(activeProfile(QuarantineStatus.ACTIVE, (short) 0)));

        var validation = new ValidationSummary(
                UUID.randomUUID(), true, false, true, List.of(),
                Map.of("isin", CitationStatus.VERIFIED),
                Map.of("isin", new BigDecimal("0.980")));
        var t24 = new TemenosReconciliationReport(true, false, null,
                List.of(new TemenosCheckResult("BLOTTER_RECON", "T24-BLOTTER", true, Map.of())));

        RoutingResult result = router.route("UBS_AUTOCALL_V3", validation, t24);
        assertThat(result.decision()).isEqualTo(RoutingDecision.AUTO_STAGE);
        assertThat(result.reasons()).isEmpty();
    }

    @Test
    void failsClosedToExceptionQueueWhenT24DegradedOrBadCitation() {
        when(templateRegistry.getActiveProfile("UBS_AUTOCALL_V3"))
                .thenReturn(Optional.of(activeProfile(QuarantineStatus.ACTIVE, (short) 0)));

        var validation = new ValidationSummary(
                UUID.randomUUID(), true, false, false, List.of(),
                Map.of("isin", CitationStatus.BAD_CITATION),
                Map.of("isin", new BigDecimal("0.980")));
        var t24Degraded = TemenosReconciliationReport.degradedReport("Circuit breaker open");

        RoutingResult result = router.route("UBS_AUTOCALL_V3", validation, t24Degraded);
        assertThat(result.decision()).isEqualTo(RoutingDecision.EXCEPTION_QUEUE);
        assertThat(result.reasons()).contains("BAD_CITATION", "TEMENOS_T24_DEGRADED_FAIL_CLOSED");
    }

    @Test
    void routesQuarantinedOrBurnInTemplateToExceptionQueue() {
        when(templateRegistry.getActiveProfile("UBS_AUTOCALL_V3"))
                .thenReturn(Optional.of(activeProfile(QuarantineStatus.BURN_IN, (short) 12)));

        var validation = new ValidationSummary(
                UUID.randomUUID(), true, false, true, List.of(),
                Map.of("isin", CitationStatus.VERIFIED),
                Map.of("isin", new BigDecimal("0.990")));
        var t24 = new TemenosReconciliationReport(true, false, null, List.of());

        RoutingResult result = router.route("UBS_AUTOCALL_V3", validation, t24);
        assertThat(result.decision()).isEqualTo(RoutingDecision.EXCEPTION_QUEUE);
        assertThat(result.reasons()).contains("TEMPLATE_BURN_IN_REQUIRED");
    }

    @Test
    void quarantineTriggersOnThreeConsecutiveFailuresOrOver15PercentErrorRate() {
        assertThat(quarantineService.shouldQuarantine(List.of("FAIL", "FAIL", "FAIL", "PASS"))).isTrue();
        assertThat(quarantineService.shouldQuarantine(List.of("FAIL", "PASS", "FAIL", "PASS", "FAIL", "PASS", "PASS", "PASS", "PASS", "PASS"))).isTrue();
        assertThat(quarantineService.shouldQuarantine(List.of("PASS", "PASS", "FAIL", "PASS", "PASS", "PASS", "PASS", "PASS", "PASS", "PASS"))).isFalse();
    }

    @Test
    void falseAutoStageImmediatelyQuarantinesTemplate() {
        QuarantineStatus status = quarantineService.recordOutcome("UBS_AUTOCALL_V3", false, true);
        assertThat(status).isEqualTo(QuarantineStatus.QUARANTINED);
        verify(templateRegistry).updateQuarantineState("UBS_AUTOCALL_V3", QuarantineStatus.QUARANTINED, (short) 0);
    }

    @Test
    void reEnableSets20TradeBurnIn() {
        quarantineService.reEnableWithBurnIn("UBS_AUTOCALL_V3");
        verify(redisTemplate).delete("quarantine:window:UBS_AUTOCALL_V3");
        verify(templateRegistry).updateQuarantineState("UBS_AUTOCALL_V3", QuarantineStatus.BURN_IN, (short) 20);
    }

    @Test
    void failsClosedWhenCitationsOrConfidencesAreEmpty() {
        when(templateRegistry.getActiveProfile("UBS_AUTOCALL_V3"))
                .thenReturn(Optional.of(activeProfile(QuarantineStatus.ACTIVE, (short) 0)));

        var emptyValidation = new ValidationSummary(
                UUID.randomUUID(), true, false, true, List.of(), Map.of(), Map.of());
        var t24 = new TemenosReconciliationReport(true, false, null, List.of());

        RoutingResult result = router.route("UBS_AUTOCALL_V3", emptyValidation, t24);
        assertThat(result.decision()).isEqualTo(RoutingDecision.EXCEPTION_QUEUE);
        assertThat(result.reasons()).contains("MISSING_CITATION");
    }

    @Test
    void quarantineRequiresMinimumSampleSizeForErrorRate() {
        assertThat(quarantineService.shouldQuarantine(List.of("FAIL", "PASS"))).isFalse();
    }

    private TemplateRegistryService.TemplateProfileDto activeProfile(QuarantineStatus qStatus, short burnIn) {
        return new TemplateRegistryService.TemplateProfileDto(
                UUID.randomUUID().toString(),
                "UBS_AUTOCALL_V3",
                1,
                InstrumentType.STRUCTURED_NOTE,
                "AUTOCALL_NOTE",
                TemplateStatus.PUBLISHED,
                qStatus,
                burnIn,
                Map.of("isin", new BigDecimal("0.920")),
                "ops_lead_1");
    }
}
