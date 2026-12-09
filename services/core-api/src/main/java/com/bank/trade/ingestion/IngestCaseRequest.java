package com.bank.trade.ingestion;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.time.Instant;
import java.util.List;

public record IngestCaseRequest(
        @NotBlank String threadId,
        @NotBlank String internetMessageId,
        String inReplyTo,
        List<String> referencesChain,
        @NotBlank String senderAddress,
        @NotBlank String subjectNormalized,
        @NotBlank String rawEmlS3Uri,
        @NotNull Instant receivedAt,
        String clientPortfolioId,
        String rmOrderTicketRef,
        @NotNull InstrumentType instrumentType,
        String subProductType,
        String issuerTemplateId,
        @NotBlank @Pattern(regexp = "^[a-fA-F0-9]{64}$") String documentSha256,
        @NotBlank String filename,
        @NotBlank String mimeType,
        @Min(1) int pageCount,
        @NotBlank String originalS3Uri
) {
}
