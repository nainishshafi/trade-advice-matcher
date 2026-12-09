package com.bank.trade.validation;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "field_citation")
public class FieldCitationEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "payload_id", nullable = false)
    private UUID payloadId;

    @Column(name = "field_name", nullable = false, length = 128)
    private String fieldName;

    @Column(name = "document_hash", nullable = false, length = 64)
    private String documentHash;

    @Column(name = "page_number", nullable = false)
    private int pageNumber;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "bbox", nullable = false, columnDefinition = "real[4]")
    private float[] bbox;

    @Column(name = "verbatim_text_span", nullable = false)
    private String verbatimTextSpan;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "footnote_spans", columnDefinition = "jsonb")
    private String footnoteSpans;

    @Column(name = "rule_id", length = 64)
    private String ruleId;

    @Column(name = "confidence_score", nullable = false, precision = 4, scale = 3)
    private BigDecimal confidenceScore;

    @Enumerated(EnumType.STRING)
    @Column(name = "citation_status", nullable = false, length = 24)
    private CitationStatus citationStatus;

    protected FieldCitationEntity() {
    }

    public FieldCitationEntity(
            UUID payloadId,
            String fieldName,
            String documentHash,
            int pageNumber,
            float[] bbox,
            String verbatimTextSpan,
            String footnoteSpans,
            String ruleId,
            BigDecimal confidenceScore,
            CitationStatus citationStatus) {
        this.payloadId = payloadId;
        this.fieldName = fieldName;
        this.documentHash = documentHash;
        this.pageNumber = pageNumber;
        this.bbox = bbox;
        this.verbatimTextSpan = verbatimTextSpan;
        this.footnoteSpans = footnoteSpans;
        this.ruleId = ruleId;
        this.confidenceScore = confidenceScore;
        this.citationStatus = citationStatus;
    }

    public UUID getId() {
        return id;
    }

    public CitationStatus getCitationStatus() {
        return citationStatus;
    }

    public String getFieldName() {
        return fieldName;
    }

    public BigDecimal getConfidenceScore() {
        return confidenceScore;
    }

    public String getDocumentHash() {
        return documentHash;
    }

    public int getPageNumber() {
        return pageNumber;
    }

    public float[] getBbox() {
        return bbox;
    }

    public String getVerbatimTextSpan() {
        return verbatimTextSpan;
    }

    public String getFootnoteSpans() {
        return footnoteSpans;
    }

    public String getRuleId() {
        return ruleId;
    }
}
