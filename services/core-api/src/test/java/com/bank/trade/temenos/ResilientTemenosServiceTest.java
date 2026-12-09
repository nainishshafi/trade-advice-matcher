package com.bank.trade.temenos;

import com.bank.trade.ingestion.InstrumentType;
import com.bank.trade.validation.CanonicalTradePayload;
import com.bank.trade.validation.ValidationCheckResultEntity;
import com.bank.trade.validation.ValidationCheckResultRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ResilientTemenosServiceTest {

    private TemenosT24Client client;
    private ValidationCheckResultRepository checkResultRepository;
    private StringRedisTemplate redisTemplate;
    private ResilientTemenosService service;

    @BeforeEach
    void setUp() {
        client = mock(TemenosT24Client.class);
        checkResultRepository = mock(ValidationCheckResultRepository.class);
        redisTemplate = mock(StringRedisTemplate.class);
        service = new ResilientTemenosService(
                client,
                checkResultRepository,
                redisTemplate,
                new ObjectMapper(),
                500L);
    }

    @Test
    void reconcilesAllFourChecksInParallelAndPersistsResults() {
        UUID caseId = UUID.randomUUID();
        UUID payloadId = UUID.randomUUID();
        CanonicalTradePayload payload = samplePayload();

        when(client.checkBlotter(caseId, payload))
                .thenReturn(new TemenosCheckResult("BLOTTER_RECON", "T24-BLOTTER", true, Map.of("ok", true)));
        when(client.checkCashCollateral(caseId, payload))
                .thenReturn(new TemenosCheckResult("CASH_COLLATERAL", "T24-CASH", true, Map.of("ok", true)));
        when(client.checkSuitability(caseId, payload))
                .thenReturn(new TemenosCheckResult("SUITABILITY", "T24-SUITABILITY", true, Map.of("ok", true)));
        when(client.checkSsiMaster(caseId, payload))
                .thenReturn(new TemenosCheckResult("SSI_MASTER", "T24-SSI", true, Map.of("ok", true)));

        TemenosReconciliationReport report = service.reconcileParallel(caseId, payloadId, payload);

        assertThat(report.allMatched()).isTrue();
        assertThat(report.degraded()).isFalse();
        assertThat(report.results()).hasSize(4);
        verify(checkResultRepository, times(4)).save(any(ValidationCheckResultEntity.class));
    }

    @Test
    void returnsUnmatchedReportWhenAnyCheckFails() {
        UUID caseId = UUID.randomUUID();
        UUID payloadId = UUID.randomUUID();
        CanonicalTradePayload payload = samplePayload();

        when(client.checkBlotter(caseId, payload))
                .thenReturn(new TemenosCheckResult("BLOTTER_RECON", "T24-BLOTTER", true, Map.of()));
        when(client.checkCashCollateral(caseId, payload))
                .thenReturn(new TemenosCheckResult("CASH_COLLATERAL", "T24-CASH", true, Map.of()));
        when(client.checkSuitability(caseId, payload))
                .thenReturn(new TemenosCheckResult("SUITABILITY", "T24-SUITABILITY", false, Map.of("reason", "RISK_MISMATCH")));
        when(client.checkSsiMaster(caseId, payload))
                .thenReturn(new TemenosCheckResult("SSI_MASTER", "T24-SSI", true, Map.of()));

        TemenosReconciliationReport report = service.reconcileParallel(caseId, payloadId, payload);

        assertThat(report.allMatched()).isFalse();
        assertThat(report.degraded()).isFalse();
        assertThat(report.results()).hasSize(4);
    }

    @Test
    void throwsOnTimeoutSoResilience4jFallbackCanFailClosed() {
        ResilientTemenosService shortTimeoutService = new ResilientTemenosService(
                client, checkResultRepository, redisTemplate, new ObjectMapper(), 40L);
        UUID caseId = UUID.randomUUID();
        UUID payloadId = UUID.randomUUID();
        CanonicalTradePayload payload = samplePayload();

        when(client.checkBlotter(caseId, payload)).thenAnswer(inv -> {
            Thread.sleep(2000);
            return new TemenosCheckResult("BLOTTER_RECON", "T24-BLOTTER", true, Map.of());
        });
        when(client.checkCashCollateral(caseId, payload))
                .thenReturn(new TemenosCheckResult("CASH_COLLATERAL", "T24-CASH", true, Map.of()));
        when(client.checkSuitability(caseId, payload))
                .thenReturn(new TemenosCheckResult("SUITABILITY", "T24-SUITABILITY", true, Map.of()));
        when(client.checkSsiMaster(caseId, payload))
                .thenReturn(new TemenosCheckResult("SSI_MASTER", "T24-SSI", true, Map.of()));

        long startMs = System.currentTimeMillis();
        assertThatThrownBy(() -> shortTimeoutService.reconcileParallel(caseId, payloadId, payload))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Temenos T24 parallel reconciliation failed");
        long elapsedMs = System.currentTimeMillis() - startMs;
        assertThat(elapsedMs).isLessThan(1000L);
    }

    @Test
    void reconcileFallbackReturnsFailClosedDegradedReport() {
        TemenosReconciliationReport fallback = service.reconcileFallback(
                UUID.randomUUID(),
                UUID.randomUUID(),
                samplePayload(),
                new RuntimeException("CircuitBreaker 'temenosT24' is OPEN"));

        assertThat(fallback.allMatched()).isFalse();
        assertThat(fallback.degraded()).isTrue();
        assertThat(fallback.degradationReason()).contains("CircuitBreaker 'temenosT24' is OPEN");
        assertThat(fallback.results()).isEmpty();
    }

    @Test
    void invalidateSsiCacheDeletesNormalizedRedisKey() {
        service.invalidateSsiCache("  ubswchzhxxx ");
        verify(redisTemplate).delete("t24:ssi:UBSWCHZHXXX");
    }

    private static CanonicalTradePayload samplePayload() {
        return new CanonicalTradePayload(
                "TRD-001",
                InstrumentType.STRUCTURED_NOTE,
                "AUTOCALL",
                "US0378331005",
                "PF-1001",
                "BUY",
                LocalDate.of(2026, 12, 8),
                LocalDate.of(2026, 12, 10),
                new CanonicalTradePayload.MoneyAmount(new BigDecimal("1000000.00"), "USD"),
                new BigDecimal("100.00"),
                true,
                new CanonicalTradePayload.MoneyAmount(new BigDecimal("1000000.00"), "USD"),
                BigDecimal.ZERO,
                new CanonicalTradePayload.CounterpartySsi("UBSWCHZHXXX", "EUROCLEAR", "EC-12345"),
                null,
                "UBS_AUTOCALL_V3",
                List.of(),
                null,
                Map.of());
    }
}
