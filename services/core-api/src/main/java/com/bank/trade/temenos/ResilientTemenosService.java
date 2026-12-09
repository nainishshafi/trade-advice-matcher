package com.bank.trade.temenos;

import com.bank.trade.hitl.HitlWorkflowService;
import com.bank.trade.validation.CanonicalTradePayload;
import com.bank.trade.validation.ValidationCheckResultEntity;
import com.bank.trade.validation.ValidationCheckResultRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Executes the 4 Temenos T24 checks concurrently on Java 21 Virtual Threads
 * behind a Resilience4j CircuitBreaker and Retry policy.
 * On circuit-breaker open or timeout, fails closed (degraded=true) so routing sends to EXCEPTION_QUEUE.
 */
@Service
public class ResilientTemenosService {

    private static final Logger log = LoggerFactory.getLogger(ResilientTemenosService.class);
    private static final String SSI_CACHE_PREFIX = "t24:ssi:";

    private final TemenosT24Client client;
    private final ValidationCheckResultRepository checkResultRepository;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final long timeoutMs;

    public ResilientTemenosService(
            TemenosT24Client client,
            ValidationCheckResultRepository checkResultRepository,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            @Value("${trade.temenos.timeout-ms:3500}") long timeoutMs) {
        this.client = client;
        this.checkResultRepository = checkResultRepository;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.timeoutMs = timeoutMs;
    }

    @CircuitBreaker(name = "temenosT24", fallbackMethod = "reconcileFallback")
    @Retry(name = "temenosT24")
    public TemenosReconciliationReport reconcileParallel(UUID tradeCaseId, UUID payloadId, CanonicalTradePayload payload) {
        ExecutorService vte = Executors.newVirtualThreadPerTaskExecutor();
        CompletableFuture<TemenosCheckResult> blotter =
                CompletableFuture.supplyAsync(() -> client.checkBlotter(tradeCaseId, payload), vte);
        CompletableFuture<TemenosCheckResult> cash =
                CompletableFuture.supplyAsync(() -> client.checkCashCollateral(tradeCaseId, payload), vte);
        CompletableFuture<TemenosCheckResult> suitability =
                CompletableFuture.supplyAsync(() -> client.checkSuitability(tradeCaseId, payload), vte);
        CompletableFuture<TemenosCheckResult> ssi =
                CompletableFuture.supplyAsync(() -> client.checkSsiMaster(tradeCaseId, payload), vte);

        try {
            CompletableFuture.allOf(blotter, cash, suitability, ssi)
                    .get(timeoutMs, TimeUnit.MILLISECONDS);

            List<TemenosCheckResult> results = List.of(
                    blotter.join(), cash.join(), suitability.join(), ssi.join());

            boolean allMatched = results.stream().allMatch(TemenosCheckResult::matched);
            for (TemenosCheckResult result : results) {
                checkResultRepository.save(new ValidationCheckResultEntity(
                        tradeCaseId,
                        payloadId,
                        result.checkCategory(),
                        result.ruleId(),
                        result.matched(),
                        !result.matched(),
                        result.detail() == null || result.detail().isEmpty() ? null : serialize(result.detail())));
            }

            return new TemenosReconciliationReport(allMatched, false, null, results);
        } catch (InterruptedException ex) {
            cancelAll(blotter, cash, suitability, ssi);
            vte.shutdownNow();
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Temenos T24 parallel reconciliation interrupted", ex);
        } catch (TimeoutException ex) {
            cancelAll(blotter, cash, suitability, ssi);
            vte.shutdownNow();
            throw new IllegalStateException("Temenos T24 parallel reconciliation failed: timed out after " + timeoutMs + "ms", ex);
        } catch (Exception ex) {
            cancelAll(blotter, cash, suitability, ssi);
            vte.shutdownNow();
            throw new IllegalStateException("Temenos T24 parallel reconciliation failed", ex);
        } finally {
            vte.shutdown();
        }
    }

    /**
     * Books a validated trade into Temenos T24 with 4-eyes enforcement and tradeCaseId idempotency key.
     */
    @CircuitBreaker(name = "temenosT24")
    @Retry(name = "temenosT24")
    public String bookTrade(UUID tradeCaseId, String makerId, String checkerId) {
        HitlWorkflowService.enforceFourEyes(checkerId, makerId);
        return client.bookTrade(tradeCaseId, checkerId.trim());
    }

    private static void cancelAll(CompletableFuture<?>... futures) {
        for (CompletableFuture<?> future : futures) {
            future.cancel(true);
        }
    }

    public TemenosReconciliationReport reconcileFallback(
            UUID tradeCaseId, UUID payloadId, CanonicalTradePayload payload, Throwable cause) {
        return TemenosReconciliationReport.degradedReport(
                "T24 circuit-breaker/timeout fallback: " + cause.getMessage());
    }

    /**
     * Invalidates stale T24 SSI master cache on master data update or RCA remediation.
     */
    public void invalidateSsiCache(String counterpartyBic) {
        if (redisTemplate != null && counterpartyBic != null && !counterpartyBic.isBlank()) {
            try {
                redisTemplate.delete(SSI_CACHE_PREFIX + counterpartyBic.trim().toUpperCase());
            } catch (DataAccessException ex) {
                log.warn("Redis unavailable during SSI cache invalidation for {}: {}", counterpartyBic, ex.getMessage());
            }
        }
    }

    private String serialize(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (JsonProcessingException ex) {
            return "{}";
        }
    }
}
