package com.bank.trade.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HashChainAuditServiceTest {

    private AuditEventRepository repository;
    private HashChainAuditService service;

    @BeforeEach
    void setUp() {
        repository = mock(AuditEventRepository.class);
        service = new HashChainAuditService(repository, new ObjectMapper());
    }

    @Test
    void recordEventAcquiresAdvisoryLockAndCanonicalizesKeys() {
        UUID caseId = UUID.randomUUID();
        when(repository.findTopByTradeCaseIdOrderByIdDesc(caseId)).thenReturn(Optional.empty());
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("z_key", 2);
        payload.put("a_key", 1);

        AuditEventEntity saved = service.recordEvent(caseId, "CASE_INGESTED", "SYSTEM", payload);

        verify(repository).acquireAdvisoryLock(caseId.toString());
        assertThat(saved.getEventPayload()).isEqualTo("{\"a_key\":1,\"z_key\":2}");
        assertThat(saved.getPayloadHash()).isEqualTo(HashChainAuditService.sha256Hex("{\"a_key\":1,\"z_key\":2}"));
    }

    @Test
    void verifyChainSucceedsWhenPostgresJsonbReordersKeysAndAddsWhitespace() {
        UUID caseId = UUID.randomUUID();
        String canonical = "{\"a\":1,\"b\":{\"c\":3,\"d\":4}}";
        String payloadHash = HashChainAuditService.sha256Hex(canonical);

        // Simulate PostgreSQL JSONB returning reordered keys with whitespace
        String reorderedFromDb = "{\"b\": {\"d\": 4, \"c\": 3}, \"a\": 1}";
        AuditEventEntity stored = new AuditEventEntity(
                caseId,
                "CASE_INGESTED",
                "SYSTEM",
                reorderedFromDb,
                payloadHash,
                HashChainAuditService.GENESIS_HASH,
                Instant.now());

        when(repository.findByTradeCaseIdOrderByIdAsc(caseId)).thenReturn(List.of(stored));

        assertThat(service.verifyChain(caseId)).isTrue();
    }
}
