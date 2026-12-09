package com.bank.trade.routing;

import com.bank.trade.template.QuarantineStatus;
import com.bank.trade.template.TemplateRegistryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;

/**
 * Tracks rolling 20-trade pass/fail window in Redis (quarantine:window:{issuer_template_id}).
 * Auto-quarantines when:
 *  - >= 3 consecutive failures, OR
 *  - > 15% error rate in the rolling window (with minimum sample size), OR
 *  - any False Auto-Stage occurs.
 * Enforces a 20-trade burn-in (BURN_IN) on re-enablement.
 */
@Service
public class QuarantineWindowService {

    private static final Logger log = LoggerFactory.getLogger(QuarantineWindowService.class);
    private static final String WINDOW_KEY_PREFIX = "quarantine:window:";
    private static final Duration WINDOW_TTL = Duration.ofDays(30);
    private static final int MIN_SAMPLE_SIZE_FOR_RATE = 5;
    private static final int MIN_FAIL_COUNT_FOR_RATE = 2;

    @SuppressWarnings("rawtypes")
    private static final DefaultRedisScript<List> RECORD_AND_READ_WINDOW_SCRIPT = createWindowScript();

    private final StringRedisTemplate redisTemplate;
    private final TemplateRegistryService templateRegistry;
    private final int windowSize;
    private final int consecutiveFailureThreshold;
    private final double errorRateThreshold;
    private final short burnInTradeCount;

    public QuarantineWindowService(
            StringRedisTemplate redisTemplate,
            TemplateRegistryService templateRegistry,
            @Value("${trade.routing.quarantine-window-size:20}") int windowSize,
            @Value("${trade.routing.consecutive-failure-threshold:3}") int consecutiveFailureThreshold,
            @Value("${trade.routing.error-rate-threshold:0.15}") double errorRateThreshold,
            @Value("${trade.routing.burn-in-trade-count:20}") short burnInTradeCount) {
        this.redisTemplate = redisTemplate;
        this.templateRegistry = templateRegistry;
        this.windowSize = windowSize;
        this.consecutiveFailureThreshold = consecutiveFailureThreshold;
        this.errorRateThreshold = errorRateThreshold;
        this.burnInTradeCount = burnInTradeCount;
    }

    public QuarantineStatus recordOutcome(String issuerTemplateId, boolean passed, boolean falseAutoStage) {
        if (issuerTemplateId == null || issuerTemplateId.isBlank()) {
            return QuarantineStatus.ACTIVE;
        }

        if (falseAutoStage) {
            templateRegistry.updateQuarantineState(issuerTemplateId, QuarantineStatus.QUARANTINED, (short) 0);
            return QuarantineStatus.QUARANTINED;
        }

        String key = WINDOW_KEY_PREFIX + issuerTemplateId;
        String token = passed ? "PASS" : "FAIL";
        List<String> window = pushAndReadWindowAtomic(key, token);

        if (shouldQuarantine(window)) {
            templateRegistry.updateQuarantineState(issuerTemplateId, QuarantineStatus.QUARANTINED, (short) 0);
            return QuarantineStatus.QUARANTINED;
        }

        // Decrement burn-in counter if template is currently in BURN_IN and this trade passed
        var profileOpt = templateRegistry.getActiveProfile(issuerTemplateId);
        if (profileOpt.isPresent()) {
            QuarantineStatus currentStatus = profileOpt.get().quarantineStatus();
            if (currentStatus == QuarantineStatus.QUARANTINED) {
                return QuarantineStatus.QUARANTINED;
            }
            if (currentStatus == QuarantineStatus.BURN_IN) {
                short remaining = profileOpt.get().burnInRemaining();
                if (passed) {
                    short nextRemaining = (short) Math.max(0, remaining - 1);
                    QuarantineStatus nextStatus = nextRemaining == 0 ? QuarantineStatus.ACTIVE : QuarantineStatus.BURN_IN;
                    templateRegistry.updateQuarantineState(issuerTemplateId, nextStatus, nextRemaining);
                    return nextStatus;
                }
                return QuarantineStatus.BURN_IN;
            }
            return currentStatus;
        }

        return QuarantineStatus.ACTIVE;
    }

    public void reEnableWithBurnIn(String issuerTemplateId) {
        if (redisTemplate != null) {
            try {
                redisTemplate.delete(WINDOW_KEY_PREFIX + issuerTemplateId);
            } catch (DataAccessException ex) {
                log.warn("Redis unavailable during reEnableWithBurnIn for {}: {}", issuerTemplateId, ex.getMessage());
            }
        }
        templateRegistry.updateQuarantineState(issuerTemplateId, QuarantineStatus.BURN_IN, burnInTradeCount);
    }

    boolean shouldQuarantine(List<String> recentOutcomesMostRecentFirst) {
        if (recentOutcomesMostRecentFirst == null || recentOutcomesMostRecentFirst.isEmpty()) {
            return false;
        }

        int consecutiveFailures = 0;
        for (String outcome : recentOutcomesMostRecentFirst) {
            if ("FAIL".equals(outcome)) {
                consecutiveFailures++;
                if (consecutiveFailures >= consecutiveFailureThreshold) {
                    return true;
                }
            } else {
                break;
            }
        }

        long failCount = recentOutcomesMostRecentFirst.stream().filter("FAIL"::equals).count();
        if (recentOutcomesMostRecentFirst.size() < MIN_SAMPLE_SIZE_FOR_RATE || failCount < MIN_FAIL_COUNT_FOR_RATE) {
            return false;
        }
        double errorRate = (double) failCount / recentOutcomesMostRecentFirst.size();
        return errorRate > errorRateThreshold;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private List<String> pushAndReadWindowAtomic(String key, String token) {
        if (redisTemplate == null) {
            return List.of(token);
        }
        try {
            List rawResult = redisTemplate.execute(
                    RECORD_AND_READ_WINDOW_SCRIPT,
                    List.of(key),
                    token,
                    String.valueOf(windowSize - 1L),
                    String.valueOf(WINDOW_TTL.toSeconds()));
            if (rawResult != null) {
                return rawResult.stream().map(String::valueOf).toList();
            }
            // Fallback for unit tests with mocked StringRedisTemplate
            redisTemplate.opsForList().leftPush(key, token);
            redisTemplate.opsForList().trim(key, 0, windowSize - 1L);
            redisTemplate.expire(key, WINDOW_TTL);
            List<String> range = redisTemplate.opsForList().range(key, 0, windowSize - 1L);
            return range != null ? range : List.of(token);
        } catch (DataAccessException ex) {
            log.warn("Redis unavailable for quarantine window key={}; using single-outcome fallback: {}", key, ex.getMessage());
            return List.of(token);
        }
    }

    @SuppressWarnings("rawtypes")
    private static DefaultRedisScript<List> createWindowScript() {
        DefaultRedisScript<List> script = new DefaultRedisScript<>();
        script.setResultType(List.class);
        script.setScriptText("""
                redis.call('LPUSH', KEYS[1], ARGV[1])
                redis.call('LTRIM', KEYS[1], 0, tonumber(ARGV[2]))
                redis.call('EXPIRE', KEYS[1], tonumber(ARGV[3]))
                return redis.call('LRANGE', KEYS[1], 0, tonumber(ARGV[2]))
                """);
        return script;
    }
}
