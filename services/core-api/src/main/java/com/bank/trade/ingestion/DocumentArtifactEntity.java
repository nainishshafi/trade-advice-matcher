package com.bank.trade.ingestion;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "document_artifact")
public class DocumentArtifactEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "trade_case_id", nullable = false)
    private UUID tradeCaseId;

    @Column(name = "sha256_hash", nullable = false, length = 64)
    private String sha256Hash;

    @Column(name = "filename", nullable = false, length = 512)
    private String filename;

    @Column(name = "mime_type", nullable = false, length = 128)
    private String mimeType;

    @Column(name = "page_count", nullable = false)
    private int pageCount;

    @Column(name = "original_s3_uri", nullable = false)
    private String originalS3Uri;

    @Column(name = "redacted_s3_uri")
    private String redactedS3Uri;

    @Column(name = "is_latest_amendment", nullable = false)
    private boolean latestAmendment = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected DocumentArtifactEntity() {
    }

    public DocumentArtifactEntity(
            UUID tradeCaseId,
            String sha256Hash,
            String filename,
            String mimeType,
            int pageCount,
            String originalS3Uri) {
        this.tradeCaseId = tradeCaseId;
        this.sha256Hash = sha256Hash;
        this.filename = filename;
        this.mimeType = mimeType;
        this.pageCount = pageCount;
        this.originalS3Uri = originalS3Uri;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTradeCaseId() {
        return tradeCaseId;
    }

    public String getSha256Hash() {
        return sha256Hash;
    }

    public boolean isLatestAmendment() {
        return latestAmendment;
    }

    public void setLatestAmendment(boolean latestAmendment) {
        this.latestAmendment = latestAmendment;
    }

    public String getFilename() {
        return filename;
    }

    public String getMimeType() {
        return mimeType;
    }

    public int getPageCount() {
        return pageCount;
    }

    public String getOriginalS3Uri() {
        return originalS3Uri;
    }

    public String getRedactedS3Uri() {
        return redactedS3Uri;
    }
}
