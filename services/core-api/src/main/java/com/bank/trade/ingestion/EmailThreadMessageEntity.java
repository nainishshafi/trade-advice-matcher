package com.bank.trade.ingestion;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "email_thread_message")
public class EmailThreadMessageEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "trade_case_id", nullable = false)
    private UUID tradeCaseId;

    @Column(name = "internet_message_id", nullable = false, unique = true, length = 512)
    private String internetMessageId;

    @Column(name = "in_reply_to", length = 512)
    private String inReplyTo;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "references_chain", columnDefinition = "text[]")
    private String[] referencesChain;

    @Column(name = "sender_address", nullable = false, length = 320)
    private String senderAddress;

    @Column(name = "subject_normalized", nullable = false)
    private String subjectNormalized;

    @Column(name = "raw_eml_s3_uri", nullable = false)
    private String rawEmlS3Uri;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    protected EmailThreadMessageEntity() {
    }

    public EmailThreadMessageEntity(
            UUID tradeCaseId,
            String internetMessageId,
            String inReplyTo,
            String[] referencesChain,
            String senderAddress,
            String subjectNormalized,
            String rawEmlS3Uri,
            Instant receivedAt) {
        this.tradeCaseId = tradeCaseId;
        this.internetMessageId = internetMessageId;
        this.inReplyTo = inReplyTo;
        this.referencesChain = referencesChain;
        this.senderAddress = senderAddress;
        this.subjectNormalized = subjectNormalized;
        this.rawEmlS3Uri = rawEmlS3Uri;
        this.receivedAt = receivedAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTradeCaseId() {
        return tradeCaseId;
    }

    public String getInternetMessageId() {
        return internetMessageId;
    }

    public String getSenderAddress() {
        return senderAddress;
    }

    public String getSubjectNormalized() {
        return subjectNormalized;
    }

    public String getRawEmlS3Uri() {
        return rawEmlS3Uri;
    }

    public Instant getReceivedAt() {
        return receivedAt;
    }
}
