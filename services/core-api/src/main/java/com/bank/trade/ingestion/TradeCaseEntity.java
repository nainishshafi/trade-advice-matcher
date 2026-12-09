package com.bank.trade.ingestion;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "trade_case")
public class TradeCaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "idempotency_key", nullable = false, unique = true, length = 64)
    private String idempotencyKey;

    @Column(name = "thread_id", nullable = false, length = 255)
    private String threadId;

    @Column(name = "client_portfolio_id", length = 64)
    private String clientPortfolioId;

    @Column(name = "rm_order_ticket_ref", length = 64)
    private String rmOrderTicketRef;

    @Enumerated(EnumType.STRING)
    @Column(name = "instrument_type", nullable = false, length = 32)
    private InstrumentType instrumentType;

    @Column(name = "sub_product_type", length = 64)
    private String subProductType;

    @Column(name = "issuer_template_id", length = 128)
    private String issuerTemplateId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private TradeStatus status;

    @Column(name = "routing_decision", length = 32)
    private String routingDecision;

    @Column(name = "retry_count", nullable = false)
    private short retryCount = 0;

    @Column(name = "maker_id", length = 64)
    private String makerId;

    @Column(name = "checker_id", length = 64)
    private String checkerId;

    @Column(name = "t24_booking_ref", length = 64)
    private String t24BookingRef;

    @Column(name = "flowable_process_id", unique = true, length = 64)
    private String flowableProcessId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    protected TradeCaseEntity() {
    }

    public TradeCaseEntity(
            String idempotencyKey,
            String threadId,
            String clientPortfolioId,
            String rmOrderTicketRef,
            InstrumentType instrumentType,
            String subProductType,
            String issuerTemplateId) {
        this.idempotencyKey = idempotencyKey;
        this.threadId = threadId;
        this.clientPortfolioId = clientPortfolioId;
        this.rmOrderTicketRef = rmOrderTicketRef;
        this.instrumentType = instrumentType;
        this.subProductType = subProductType;
        this.issuerTemplateId = issuerTemplateId;
        this.status = TradeStatus.INGESTED;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public void transitionTo(TradeStatus nextStatus) {
        if (!this.status.canTransitionTo(nextStatus)) {
            throw new IllegalStateException(
                    "Invalid trade_case status transition: " + this.status + " -> " + nextStatus);
        }
        this.status = nextStatus;
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getThreadId() {
        return threadId;
    }

    public String getClientPortfolioId() {
        return clientPortfolioId;
    }

    public String getRmOrderTicketRef() {
        return rmOrderTicketRef;
    }

    public InstrumentType getInstrumentType() {
        return instrumentType;
    }

    public String getSubProductType() {
        return subProductType;
    }

    public String getIssuerTemplateId() {
        return issuerTemplateId;
    }

    public void setIssuerTemplateId(String issuerTemplateId) {
        this.issuerTemplateId = issuerTemplateId;
    }

    public TradeStatus getStatus() {
        return status;
    }

    public String getRoutingDecision() {
        return routingDecision;
    }

    public void setRoutingDecision(String routingDecision) {
        this.routingDecision = routingDecision;
    }

    public short getRetryCount() {
        return retryCount;
    }

    public void incrementRetryCount() {
        if (this.retryCount >= 3) {
            throw new IllegalStateException("Retry count cannot exceed 3");
        }
        this.retryCount++;
    }

    public String getMakerId() {
        return makerId;
    }

    public void setMakerId(String makerId) {
        this.makerId = makerId;
    }

    public String getCheckerId() {
        return checkerId;
    }

    public void setCheckerId(String checkerId) {
        this.checkerId = checkerId;
    }

    public String getT24BookingRef() {
        return t24BookingRef;
    }

    public void setT24BookingRef(String t24BookingRef) {
        this.t24BookingRef = t24BookingRef;
    }

    public String getFlowableProcessId() {
        return flowableProcessId;
    }

    public void setFlowableProcessId(String flowableProcessId) {
        this.flowableProcessId = flowableProcessId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
