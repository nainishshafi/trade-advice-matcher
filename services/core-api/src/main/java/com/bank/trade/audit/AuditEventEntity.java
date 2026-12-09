package com.bank.trade.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Append-only WORM audit event entity backed by monthly-partitioned audit_event table.
 */
@Entity
@Table(name = "audit_event")
@IdClass(AuditEventId.class)
public class AuditEventEntity {

    private static final AtomicLong ID_SEQUENCE = new AtomicLong(System.currentTimeMillis() * 1_000L);

    @Id
    private Long id;

    @Column(name = "trade_case_id", nullable = false, updatable = false)
    private UUID tradeCaseId;

    @Column(name = "event_type", nullable = false, updatable = false, length = 64)
    private String eventType;

    @Column(name = "actor_id", nullable = false, updatable = false, length = 64)
    private String actorId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "event_payload", nullable = false, updatable = false, columnDefinition = "jsonb")
    private String eventPayload;

    @Column(name = "payload_hash", nullable = false, updatable = false, length = 64)
    private String payloadHash;

    @Column(name = "prev_event_hash", nullable = false, updatable = false, length = 64)
    private String prevEventHash;

    @Id
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected AuditEventEntity() {
    }

    public AuditEventEntity(
            UUID tradeCaseId,
            String eventType,
            String actorId,
            String eventPayload,
            String payloadHash,
            String prevEventHash,
            Instant createdAt) {
        this.id = ID_SEQUENCE.incrementAndGet();
        this.tradeCaseId = tradeCaseId;
        this.eventType = eventType;
        this.actorId = actorId;
        this.eventPayload = eventPayload;
        this.payloadHash = payloadHash;
        this.prevEventHash = prevEventHash;
        this.createdAt = createdAt;
    }

    public Long getId() {
        return id;
    }

    public UUID getTradeCaseId() {
        return tradeCaseId;
    }

    public String getEventType() {
        return eventType;
    }

    public String getActorId() {
        return actorId;
    }

    public String getEventPayload() {
        return eventPayload;
    }

    public String getPayloadHash() {
        return payloadHash;
    }

    public String getPrevEventHash() {
        return prevEventHash;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
