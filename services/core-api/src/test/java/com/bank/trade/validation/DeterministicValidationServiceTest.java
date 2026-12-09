package com.bank.trade.validation;

import com.bank.trade.ingestion.InstrumentType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DeterministicValidationServiceTest {

    private ExtractedTradePayloadRepository payloadRepository;
    private FieldCitationRepository citationRepository;
    private ValidationCheckResultRepository checkResultRepository;
    private DeterministicValidationService service;

    @BeforeEach
    void setUp() {
        payloadRepository = mock(ExtractedTradePayloadRepository.class);
        citationRepository = mock(FieldCitationRepository.class);
        checkResultRepository = mock(ValidationCheckResultRepository.class);

        when(payloadRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(citationRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(checkResultRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service = new DeterministicValidationService(
                List.of(),
                new CitationConsistencyChecker(),
                payloadRepository,
                citationRepository,
                checkResultRepository,
                new ObjectMapper().registerModule(new JavaTimeModule()));
    }

    @Test
    void emptyCitationsFailCitationGateAndMarkEmittedFieldsMissing() {
        UUID caseId = UUID.randomUUID();
        CanonicalTradePayload payload = payloadWithCitations(Map.of("isin", "US0378331005"));
        when(citationRepository.findByPayloadId(any())).thenReturn(List.of());

        ValidationSummary summary = service.validateAndPersist(
                caseId, (short) 1, payload, List.of(), "vlm", "1.0", Map.of(), ValidationContext.defaults());

        assertThat(summary.allCitationsVerified()).isFalse();
        assertThat(summary.citationStatuses()).containsEntry("isin", CitationStatus.MISSING);
    }

    @Test
    void missingRequiredCitationKeyMarksKeyMissingAndFailsGate() {
        UUID caseId = UUID.randomUUID();
        CanonicalTradePayload payload = payloadWithCitations(Map.of(
                "isin", "US0378331005",
                "notional.amount", "1000000.00"));

        FieldCitationEntity isinOnly = new FieldCitationEntity(
                null, "isin", "a".repeat(64), 1,
                new float[]{0.1f, 0.1f, 0.2f, 0.2f}, "US0378331005",
                null, null, new BigDecimal("0.980"), CitationStatus.VERIFIED);
        when(citationRepository.findByPayloadId(any())).thenReturn(List.of(isinOnly));

        ExtractedTradePayloadEntity existingPayload = new ExtractedTradePayloadEntity(
                caseId, (short) 1, "{}", "vlm", "1.0", "{}");

        ValidationSummary summary = service.validateExistingPayload(
                existingPayload, payload, ValidationContext.defaults());

        assertThat(summary.allCitationsVerified()).isFalse();
        assertThat(summary.citationStatuses())
                .containsEntry("isin", CitationStatus.VERIFIED)
                .containsEntry("notional.amount", CitationStatus.MISSING);
        verify(payloadRepository, never()).save(any());
    }

    private static CanonicalTradePayload payloadWithCitations(Map<String, String> fieldValues) {
        return new CanonicalTradePayload(
                "TRD-1", InstrumentType.STRUCTURED_NOTE, "AUTOCALL", "US0378331005", "PF-1", "BUY",
                LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 10),
                new CanonicalTradePayload.MoneyAmount(new BigDecimal("1000000.00"), "USD"),
                new BigDecimal("100.00"), true,
                new CanonicalTradePayload.MoneyAmount(new BigDecimal("1000000.00"), "USD"),
                BigDecimal.ZERO, null, null, "UBS_AUTOCALL_V3", List.of(), null, fieldValues);
    }
}
