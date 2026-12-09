package com.bank.trade.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;

/**
 * Appends tamper-evident, hash-chained audit events into the WORM audit_event table.
 * Each event links to the previous event for the same trade_case via SHA-256(prev_payload_hash || prev_event_hash).
 */
@Service
public class HashChainAuditService {

    public static final String GENESIS_HASH = "0".repeat(64);

    private final AuditEventRepository repository;
    private final ObjectMapper canonicalMapper;
    private final boolean usePostgresAdvisoryLock;

    public HashChainAuditService(AuditEventRepository repository, ObjectMapper objectMapper) {
        this(repository, objectMapper, "jdbc:postgresql://");
    }

    @Autowired
    public HashChainAuditService(
            AuditEventRepository repository,
            ObjectMapper objectMapper,
            @Value("${spring.datasource.url:jdbc:postgresql://}") String datasourceUrl) {
        this.repository = repository;
        this.canonicalMapper = objectMapper.copy()
                .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
        this.usePostgresAdvisoryLock = datasourceUrl == null
                || datasourceUrl.isBlank()
                || datasourceUrl.startsWith("jdbc:postgresql:");
    }

    @Transactional
    public AuditEventEntity recordEvent(UUID tradeCaseId, String eventType, String actorId, Map<String, Object> payload) {
        String serializedPayload = serializeCanonicalPayload(payload);
        String payloadHash = sha256Hex(serializedPayload);

        // Serialize concurrent audit appends for the same trade_case_id to prevent hash-chain forks
        if (usePostgresAdvisoryLock) {
            repository.acquireAdvisoryLock(tradeCaseId.toString());
        }

        String prevEventHash = repository.findTopByTradeCaseIdOrderByIdDesc(tradeCaseId)
                .map(prev -> sha256Hex(prev.getPayloadHash() + ":" + prev.getPrevEventHash()))
                .orElse(GENESIS_HASH);

        AuditEventEntity entity = new AuditEventEntity(
                tradeCaseId,
                eventType,
                actorId,
                serializedPayload,
                payloadHash,
                prevEventHash,
                Instant.now());

        return repository.save(entity);
    }

    /**
     * Verifies the integrity of the hash chain for a given trade_case_id.
     */
    @Transactional(readOnly = true)
    public boolean verifyChain(UUID tradeCaseId) {
        var events = repository.findByTradeCaseIdOrderByIdAsc(tradeCaseId);
        String expectedPrevHash = GENESIS_HASH;
        for (AuditEventEntity event : events) {
            if (!expectedPrevHash.equals(event.getPrevEventHash())) {
                return false;
            }
            String canonicalPayload = canonicalizeJson(event.getEventPayload());
            if (!sha256Hex(canonicalPayload).equals(event.getPayloadHash())) {
                return false;
            }
            expectedPrevHash = sha256Hex(event.getPayloadHash() + ":" + event.getPrevEventHash());
        }
        return true;
    }

    private String serializeCanonicalPayload(Map<String, Object> payload) {
        try {
            JsonNode tree = canonicalMapper.valueToTree(payload == null ? Map.of() : payload);
            Object normalized = canonicalMapper.treeToValue(tree, Object.class);
            return canonicalMapper.writeValueAsString(normalized);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize audit payload", ex);
        }
    }

    String canonicalizeJson(String rawJson) {
        try {
            JsonNode tree = canonicalMapper.readTree(rawJson == null || rawJson.isBlank() ? "{}" : rawJson);
            Object normalized = canonicalMapper.treeToValue(tree, Object.class);
            return canonicalMapper.writeValueAsString(normalized);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to canonicalize stored audit payload", ex);
        }
    }

    public static String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }
}
