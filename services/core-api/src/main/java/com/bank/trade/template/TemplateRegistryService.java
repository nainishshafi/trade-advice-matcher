package com.bank.trade.template;

import com.bank.trade.ingestion.InstrumentType;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Versioned Issuer Template Profile registry with Redis read-through cache (tpl:active:{id}, 15m TTL).
 */
@Service
public class TemplateRegistryService {

    private static final Logger log = LoggerFactory.getLogger(TemplateRegistryService.class);
    private static final String CACHE_PREFIX = "tpl:active:";
    private static final Duration CACHE_TTL = Duration.ofMinutes(15);

    private final IssuerTemplateProfileRepository repository;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public TemplateRegistryService(
            IssuerTemplateProfileRepository repository,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper) {
        this.repository = repository;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public List<TemplateProfileDto> listLatestProfiles() {
        Map<String, TemplateProfileDto> latestByTemplateId = new LinkedHashMap<>();
        for (IssuerTemplateProfileEntity entity : repository.findAllByOrderByIssuerTemplateIdAscVersionDesc()) {
            latestByTemplateId.putIfAbsent(entity.getIssuerTemplateId(), toDto(entity));
        }
        return List.copyOf(latestByTemplateId.values());
    }

    public Optional<TemplateProfileDto> getActiveProfile(String issuerTemplateId) {
        if (issuerTemplateId == null || issuerTemplateId.isBlank()) {
            return Optional.empty();
        }
        String cacheKey = CACHE_PREFIX + issuerTemplateId;
        if (redisTemplate != null) {
            try {
                String cached = redisTemplate.opsForValue().get(cacheKey);
                if (cached != null) {
                    try {
                        return Optional.of(objectMapper.readValue(cached, TemplateProfileDto.class));
                    } catch (JsonProcessingException ex) {
                        log.warn("Failed to deserialize cached template profile for key={}; evicting", cacheKey, ex);
                        redisTemplate.delete(cacheKey);
                    }
                }
            } catch (DataAccessException ex) {
                log.warn("Redis unavailable during template lookup for {}; falling back to DB: {}", cacheKey, ex.getMessage());
            }
        }

        Optional<IssuerTemplateProfileEntity> dbEntity = repository
                .findTopByIssuerTemplateIdAndStatusOrderByVersionDesc(issuerTemplateId, TemplateStatus.PUBLISHED);
        if (dbEntity.isEmpty()) {
            return Optional.empty();
        }

        TemplateProfileDto dto = toDto(dbEntity.get());
        cacheProfile(cacheKey, dto);
        return Optional.of(dto);
    }

    @Transactional
    public TemplateProfileDto saveDraft(
            String issuerTemplateId,
            InstrumentType instrumentType,
            String subProductType,
            Map<String, Object> mappingRules,
            Map<String, BigDecimal> fieldConfidenceThresholds,
            String actor) {

        int nextVersion = nextVersionNumber(issuerTemplateId);
        IssuerTemplateProfileEntity entity = new IssuerTemplateProfileEntity(
                issuerTemplateId,
                nextVersion,
                instrumentType,
                subProductType,
                toJson(mappingRules),
                toJson(Map.of("confidenceThresholds", fieldConfidenceThresholds)),
                TemplateStatus.DRAFT,
                actor);
        entity = repository.save(entity);
        return toDto(entity);
    }

    public DryRunResult dryRun(
            String issuerTemplateId,
            Map<String, Object> mappingRules,
            Map<String, BigDecimal> fieldConfidenceThresholds) {

        List<String> warnings = new ArrayList<>();
        if (mappingRules == null || mappingRules.isEmpty()) {
            warnings.add("mappingRules is empty");
        }
        if (fieldConfidenceThresholds != null) {
            for (Map.Entry<String, BigDecimal> entry : fieldConfidenceThresholds.entrySet()) {
                BigDecimal val = entry.getValue();
                if (val == null || val.compareTo(BigDecimal.ZERO) < 0 || val.compareTo(BigDecimal.ONE) > 0) {
                    warnings.add("Invalid confidence threshold for " + entry.getKey() + ": " + val);
                }
            }
        }
        boolean valid = warnings.isEmpty();
        return new DryRunResult(
                issuerTemplateId,
                valid,
                mappingRules != null ? mappingRules.size() : 0,
                fieldConfidenceThresholds != null ? fieldConfidenceThresholds.size() : 0,
                List.copyOf(warnings));
    }

    @Transactional
    public TemplateProfileDto publishVersion(
            String issuerTemplateId,
            InstrumentType instrumentType,
            String subProductType,
            Map<String, Object> mappingRules,
            Map<String, BigDecimal> fieldConfidenceThresholds,
            String approvedBy) {

        markAllPublishedAsRolledBack(issuerTemplateId);

        int nextVersion = nextVersionNumber(issuerTemplateId);
        IssuerTemplateProfileEntity entity = new IssuerTemplateProfileEntity(
                issuerTemplateId,
                nextVersion,
                instrumentType,
                subProductType,
                toJson(mappingRules),
                toJson(Map.of("confidenceThresholds", fieldConfidenceThresholds)),
                TemplateStatus.PUBLISHED,
                approvedBy);
        entity = repository.save(entity);

        TemplateProfileDto dto = toDto(entity);
        runAfterCommit(() -> cacheProfile(CACHE_PREFIX + issuerTemplateId, dto));
        return dto;
    }

    @Transactional
    public TemplateProfileDto rollbackToVersion(String issuerTemplateId, int targetVersion, String approvedBy) {
        IssuerTemplateProfileEntity target = repository
                .findByIssuerTemplateIdAndVersion(issuerTemplateId, targetVersion)
                .orElseThrow(() -> new IllegalArgumentException("Version " + targetVersion + " not found"));

        markAllPublishedAsRolledBack(issuerTemplateId);

        target.setStatus(TemplateStatus.PUBLISHED);
        target.setApprovedBy(approvedBy);
        target = repository.save(target);

        TemplateProfileDto dto = toDto(target);
        runAfterCommit(() -> cacheProfile(CACHE_PREFIX + issuerTemplateId, dto));
        return dto;
    }

    @Transactional
    public TemplateProfileDto rollbackToPreviousPublished(String issuerTemplateId, String approvedBy) {
        IssuerTemplateProfileEntity current = repository
                .findTopByIssuerTemplateIdAndStatusOrderByVersionDesc(issuerTemplateId, TemplateStatus.PUBLISHED)
                .orElseThrow(() -> new IllegalArgumentException("No published template for " + issuerTemplateId));

        IssuerTemplateProfileEntity previous = repository
                .findByIssuerTemplateIdOrderByVersionDesc(issuerTemplateId)
                .stream()
                .filter(e -> e.getVersion() < current.getVersion() && e.getStatus() != TemplateStatus.DRAFT)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "No previous version available to rollback for " + issuerTemplateId));

        return rollbackToVersion(issuerTemplateId, previous.getVersion(), approvedBy);
    }

    @Transactional
    public void updateQuarantineState(String issuerTemplateId, QuarantineStatus status, short burnInRemaining) {
        repository.findTopByIssuerTemplateIdAndStatusOrderByVersionDesc(issuerTemplateId, TemplateStatus.PUBLISHED)
                .ifPresent(entity -> {
                    entity.setQuarantineStatus(status);
                    entity.setBurnInRemaining(burnInRemaining);
                    repository.save(entity);
                    runAfterCommit(() -> {
                        if (redisTemplate != null) {
                            try {
                                redisTemplate.delete(CACHE_PREFIX + issuerTemplateId);
                            } catch (DataAccessException ex) {
                                log.warn("Redis unavailable during template cache eviction for {}: {}", issuerTemplateId, ex.getMessage());
                            }
                        }
                    });
                });
    }

    private void markAllPublishedAsRolledBack(String issuerTemplateId) {
        List<IssuerTemplateProfileEntity> published = repository
                .findByIssuerTemplateIdAndStatus(issuerTemplateId, TemplateStatus.PUBLISHED);
        for (IssuerTemplateProfileEntity row : published) {
            row.setStatus(TemplateStatus.ROLLED_BACK);
            repository.save(row);
        }
    }

    private int nextVersionNumber(String issuerTemplateId) {
        return repository.findByIssuerTemplateIdOrderByVersionDesc(issuerTemplateId)
                .stream()
                .mapToInt(IssuerTemplateProfileEntity::getVersion)
                .max()
                .orElse(0) + 1;
    }

    private void cacheProfile(String cacheKey, TemplateProfileDto dto) {
        if (redisTemplate == null) {
            return;
        }
        try {
            redisTemplate.opsForValue().set(cacheKey, objectMapper.writeValueAsString(dto), CACHE_TTL);
        } catch (JsonProcessingException | DataAccessException ex) {
            log.warn("Failed to cache template profile for key={}: {}", cacheKey, ex.getMessage());
        }
    }

    private static void runAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    private TemplateProfileDto toDto(IssuerTemplateProfileEntity entity) {
        Map<String, BigDecimal> thresholds = parseThresholds(entity.getToleranceProfile());
        return new TemplateProfileDto(
                entity.getId().toString(),
                entity.getIssuerTemplateId(),
                entity.getVersion(),
                entity.getInstrumentType(),
                entity.getSubProductType(),
                entity.getStatus(),
                entity.getQuarantineStatus(),
                entity.getBurnInRemaining(),
                thresholds,
                entity.getApprovedBy());
    }

    private Map<String, BigDecimal> parseThresholds(String toleranceJson) {
        try {
            Map<String, Object> root = objectMapper.readValue(toleranceJson, new TypeReference<>() {});
            Object raw = root.get("confidenceThresholds");
            if (raw instanceof Map<?, ?> map) {
                return objectMapper.convertValue(map, new TypeReference<Map<String, BigDecimal>>() {});
            }
        } catch (Exception ex) {
            log.warn("Failed to parse toleranceProfile JSONB: {}", toleranceJson, ex);
        }
        return Map.of();
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize template JSONB", ex);
        }
    }

    public record TemplateProfileDto(
            String id,
            String issuerTemplateId,
            int version,
            InstrumentType instrumentType,
            String subProductType,
            TemplateStatus status,
            QuarantineStatus quarantineStatus,
            short burnInRemaining,
            Map<String, BigDecimal> confidenceThresholds,
            String approvedBy
    ) {
    }

    public record DryRunResult(
            String issuerTemplateId,
            boolean valid,
            int ruleCount,
            int fieldThresholdCount,
            List<String> warnings
    ) {
    }
}
