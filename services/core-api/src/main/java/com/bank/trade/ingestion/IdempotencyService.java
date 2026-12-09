package com.bank.trade.ingestion;

import com.bank.trade.audit.HashChainAuditService;
import com.bank.trade.workflow.TradeWorkflowGateway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Enforces SHA-256 idempotency (thread_id || document_sha256) backed by Redis lock
 * (idemp:ingest:{sha256_key}, 7d TTL) and PostgreSQL unique constraint.
 */
@Service
public class IdempotencyService {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyService.class);
    private static final Duration IDEMPOTENCY_TTL = Duration.ofDays(7);
    private static final String REDIS_KEY_PREFIX = "idemp:ingest:";

    private final TradeCaseRepository tradeCaseRepository;
    private final EmailThreadMessageRepository emailRepository;
    private final DocumentArtifactRepository documentRepository;
    private final StringRedisTemplate redisTemplate;
    private final HashChainAuditService auditService;
    private final TradeWorkflowGateway workflowGateway;

    public IdempotencyService(
            TradeCaseRepository tradeCaseRepository,
            EmailThreadMessageRepository emailRepository,
            DocumentArtifactRepository documentRepository,
            StringRedisTemplate redisTemplate,
            HashChainAuditService auditService) {
        this(tradeCaseRepository, emailRepository, documentRepository, redisTemplate, auditService, null);
    }

    @Autowired
    public IdempotencyService(
            TradeCaseRepository tradeCaseRepository,
            EmailThreadMessageRepository emailRepository,
            DocumentArtifactRepository documentRepository,
            StringRedisTemplate redisTemplate,
            HashChainAuditService auditService,
            TradeWorkflowGateway workflowGateway) {
        this.tradeCaseRepository = tradeCaseRepository;
        this.emailRepository = emailRepository;
        this.documentRepository = documentRepository;
        this.redisTemplate = redisTemplate;
        this.auditService = auditService;
        this.workflowGateway = workflowGateway;
    }

    @Transactional
    public IngestCaseResponse ingest(IngestCaseRequest request) {
        String idempotencyKey = computeIdempotencyKey(request.threadId(), request.documentSha256());
        String redisKey = REDIS_KEY_PREFIX + idempotencyKey;

        // Fast-path check in Redis (falls back to DB if Redis is unavailable in local dev)
        String cachedCaseId = safeRedisGet(redisKey);
        if (cachedCaseId != null) {
            Optional<TradeCaseEntity> existing = tradeCaseRepository.findById(UUID.fromString(cachedCaseId));
            if (existing.isPresent()) {
                TradeCaseEntity entity = existing.get();
                return new IngestCaseResponse(entity.getId(), idempotencyKey, entity.getStatus(), true);
            }
        }

        // Database fallback check
        Optional<TradeCaseEntity> existingByKey = tradeCaseRepository.findByIdempotencyKey(idempotencyKey);
        if (existingByKey.isPresent()) {
            TradeCaseEntity entity = existingByKey.get();
            safeRedisSetIfAbsent(redisKey, entity.getId().toString());
            return new IngestCaseResponse(entity.getId(), idempotencyKey, entity.getStatus(), true);
        }

        TradeCaseEntity tradeCase = new TradeCaseEntity(
                idempotencyKey,
                request.threadId(),
                request.clientPortfolioId(),
                request.rmOrderTicketRef(),
                request.instrumentType(),
                request.subProductType(),
                request.issuerTemplateId());
        try {
            tradeCase = tradeCaseRepository.save(tradeCase);

            String[] refs = request.referencesChain() == null
                    ? new String[0]
                    : request.referencesChain().toArray(String[]::new);

            emailRepository.save(new EmailThreadMessageEntity(
                    tradeCase.getId(),
                    request.internetMessageId(),
                    request.inReplyTo(),
                    refs,
                    request.senderAddress(),
                    request.subjectNormalized(),
                    request.rawEmlS3Uri(),
                    request.receivedAt()));

            documentRepository.save(new DocumentArtifactEntity(
                    tradeCase.getId(),
                    request.documentSha256().toLowerCase(),
                    request.filename(),
                    request.mimeType(),
                    request.pageCount(),
                    request.originalS3Uri()));
        } catch (DataIntegrityViolationException ex) {
            Optional<TradeCaseEntity> concurrent = tradeCaseRepository.findByIdempotencyKey(idempotencyKey);
            if (concurrent.isPresent()) {
                TradeCaseEntity existing = concurrent.get();
                return new IngestCaseResponse(existing.getId(), idempotencyKey, existing.getStatus(), true);
            }
            throw ex;
        }

        String persistedId = tradeCase.getId().toString();
        registerAfterCommit(() -> safeRedisSetIfAbsent(redisKey, persistedId));

        if (workflowGateway != null) {
            String processId = workflowGateway.startValidationProcess(
                    tradeCase.getId(),
                    request.instrumentType(),
                    request.issuerTemplateId(),
                    request.documentSha256().toLowerCase(),
                    request.originalS3Uri(),
                    request.clientPortfolioId(),
                    request.rmOrderTicketRef());
            tradeCase.setFlowableProcessId(processId);
            tradeCase = tradeCaseRepository.save(tradeCase);
        }

        auditService.recordEvent(
                tradeCase.getId(),
                "CASE_INGESTED",
                "SYSTEM",
                Map.of(
                        "idempotency_key", idempotencyKey,
                        "instrument_type", request.instrumentType().name(),
                        "document_sha256", request.documentSha256().toLowerCase()
                ));

        return new IngestCaseResponse(tradeCase.getId(), idempotencyKey, tradeCase.getStatus(), false);
    }

    private static void registerAfterCommit(Runnable action) {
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

    private String safeRedisGet(String key) {
        if (redisTemplate == null) {
            return null;
        }
        try {
            return redisTemplate.opsForValue().get(key);
        } catch (DataAccessException ex) {
            log.warn("Redis unavailable during idempotency lookup for key={}; falling back to DB: {}", key, ex.getMessage());
            return null;
        }
    }

    private void safeRedisSetIfAbsent(String key, String value) {
        if (redisTemplate == null) {
            return;
        }
        try {
            redisTemplate.opsForValue().setIfAbsent(key, value, IDEMPOTENCY_TTL);
        } catch (DataAccessException ex) {
            log.warn("Redis unavailable during idempotency cache write for key={}: {}", key, ex.getMessage());
        }
    }

    public static String computeIdempotencyKey(String threadId, String documentSha256) {
        return HashChainAuditService.sha256Hex(threadId.trim() + "||" + documentSha256.trim().toLowerCase());
    }
}
