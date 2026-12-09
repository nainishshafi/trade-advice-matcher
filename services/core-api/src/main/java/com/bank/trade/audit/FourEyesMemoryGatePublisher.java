package com.bank.trade.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Publishes Checker-verified HITL diffs to the 4-eyes Memory Gate channel
 * so Zone B can scrub PII and index anonymized counterparty_memory_hint entries.
 * Never publishes unverified Maker edits.
 */
@Service
public class FourEyesMemoryGatePublisher {

    private static final Logger log = LoggerFactory.getLogger(FourEyesMemoryGatePublisher.class);
    public static final String MEMORY_GATE_STREAM_KEY = "memory:gate:verified-diffs";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public FourEyesMemoryGatePublisher(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    public void publishVerifiedDiff(
            UUID tradeCaseId,
            String issuerTemplateId,
            String fieldName,
            String reasonCode,
            String verifiedByCheckerId) {

        if (verifiedByCheckerId == null || verifiedByCheckerId.isBlank() || "SYSTEM".equals(verifiedByCheckerId)) {
            throw new IllegalArgumentException("4-eyes memory gate requires a human OPS_CHECKER ID");
        }

        Map<String, Object> event = Map.of(
                "trade_case_id", tradeCaseId.toString(),
                "issuer_template_id", issuerTemplateId == null ? "UNKNOWN" : issuerTemplateId,
                "field_name", fieldName,
                "reason_code", reasonCode,
                "verified_by_checker_id", verifiedByCheckerId,
                "published_at", Instant.now().toString()
        );

        try {
            String json = objectMapper.writeValueAsString(event);
            if (redisTemplate != null) {
                redisTemplate.opsForList().rightPush(MEMORY_GATE_STREAM_KEY, json);
            }
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize memory gate event", ex);
        } catch (DataAccessException ex) {
            log.warn("Redis unavailable during 4-eyes memory gate publish for tradeCaseId={}: {}", tradeCaseId, ex.getMessage());
        }
    }
}
