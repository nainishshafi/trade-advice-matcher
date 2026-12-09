package com.bank.trade.validation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Executes all deterministic GuardRules and CitationConsistencyChecker in Zone A Java code,
 * persisting extracted_trade_payload, field_citation, and validation_check_result.
 */
@Service
public class DeterministicValidationService {

    private static final String ZERO_HASH = "0".repeat(64);
    private static final float[] FALLBACK_BBOX = new float[]{0.0f, 0.0f, 0.0f, 0.0f};

    private final List<GuardRule> guardRules;
    private final CitationConsistencyChecker citationChecker;
    private final ExtractedTradePayloadRepository payloadRepository;
    private final FieldCitationRepository citationRepository;
    private final ValidationCheckResultRepository checkResultRepository;
    private final ObjectMapper objectMapper;

    public DeterministicValidationService(
            List<GuardRule> guardRules,
            CitationConsistencyChecker citationChecker,
            ExtractedTradePayloadRepository payloadRepository,
            FieldCitationRepository citationRepository,
            ValidationCheckResultRepository checkResultRepository,
            ObjectMapper objectMapper) {
        this.guardRules = guardRules;
        this.citationChecker = citationChecker;
        this.payloadRepository = payloadRepository;
        this.citationRepository = citationRepository;
        this.checkResultRepository = checkResultRepository;
        this.objectMapper = objectMapper;
    }

    /**
     * Persists extracted_trade_payload and sanitized field_citation rows without executing
     * validation or T24 checks (used by /internal/v1/trades/{id}/stage before Flowable continues).
     */
    @Transactional
    public ExtractedTradePayloadEntity persistExtractionOnly(
            UUID tradeCaseId,
            short attemptNo,
            CanonicalTradePayload payload,
            List<FieldCitationInput> citations,
            String modelId,
            String modelVersion,
            Map<String, Object> tokenUsage) {

        ExtractedTradePayloadEntity payloadEntity = payloadRepository.save(new ExtractedTradePayloadEntity(
                tradeCaseId,
                attemptNo,
                toJson(payload),
                modelId,
                modelVersion,
                toJson(tokenUsage == null ? Map.of() : tokenUsage)));

        persistCitations(payloadEntity.getId(), payload, citations);
        return payloadEntity;
    }

    /**
     * Runs deterministic guard rules and citation verification against an already-persisted
     * extracted_trade_payload (used by Flowable DeterministicValidationDelegate).
     */
    @Transactional
    public ValidationSummary validateExistingPayload(
            ExtractedTradePayloadEntity payloadEntity,
            CanonicalTradePayload payload,
            ValidationContext context) {

        List<ValidationCheckOutcome> outcomes = evaluateAndPersistGuards(
                payloadEntity.getTradeCaseId(), payloadEntity.getId(), payload, context);

        boolean allGuardsPassed = outcomes.stream().allMatch(ValidationCheckOutcome::passed);
        boolean anyHardStop = outcomes.stream().anyMatch(ValidationCheckOutcome::hardStop);

        List<FieldCitationEntity> persistedCitations = citationRepository.findByPayloadId(payloadEntity.getId());
        CitationEvaluationResult citationResult = evaluatePersistedCitations(
                payloadEntity.getId(), payload, persistedCitations);

        return new ValidationSummary(
                payloadEntity.getId(),
                allGuardsPassed,
                anyHardStop,
                citationResult.allCitationsVerified(),
                outcomes,
                citationResult.citationStatuses(),
                citationResult.fieldConfidences());
    }

    @Transactional
    public ValidationSummary validateAndPersist(
            UUID tradeCaseId,
            short attemptNo,
            CanonicalTradePayload payload,
            List<FieldCitationInput> citations,
            String modelId,
            String modelVersion,
            Map<String, Object> tokenUsage,
            ValidationContext context) {

        ExtractedTradePayloadEntity payloadEntity = persistExtractionOnly(
                tradeCaseId, attemptNo, payload, citations, modelId, modelVersion, tokenUsage);

        return validateExistingPayload(payloadEntity, payload, context);
    }

    private List<ValidationCheckOutcome> evaluateAndPersistGuards(
            UUID tradeCaseId,
            UUID payloadId,
            CanonicalTradePayload payload,
            ValidationContext context) {

        List<ValidationCheckOutcome> outcomes = new ArrayList<>();
        for (GuardRule rule : guardRules) {
            if (!rule.supports(payload)) {
                continue;
            }
            ValidationCheckOutcome outcome = rule.evaluate(payload, context);
            outcomes.add(outcome);

            checkResultRepository.save(new ValidationCheckResultEntity(
                    tradeCaseId,
                    payloadId,
                    outcome.checkCategory(),
                    outcome.ruleId(),
                    outcome.passed(),
                    outcome.hardStop(),
                    outcome.discrepancyDetail().isEmpty() ? null : toJson(outcome.discrepancyDetail())));
        }
        return outcomes;
    }

    private void persistCitations(
            UUID payloadId,
            CanonicalTradePayload payload,
            List<FieldCitationInput> citations) {

        Map<String, String> emittedValues = payload.fieldValuesForCitation() != null
                ? payload.fieldValuesForCitation()
                : Map.of();

        Map<String, CitationStatus> seenStatuses = new LinkedHashMap<>();

        if (citations != null) {
            for (FieldCitationInput citation : citations) {
                if (citation == null || citation.fieldName() == null || citation.fieldName().isBlank()) {
                    continue;
                }
                String emittedValue = emittedValues.get(citation.fieldName());
                CitationStatus status = citationChecker.verify(citation, emittedValue);
                seenStatuses.put(citation.fieldName(), status);

                String footnoteJson = (citation.footnoteSpans() == null || citation.footnoteSpans().isEmpty())
                        ? null
                        : toJson(citation.footnoteSpans());

                citationRepository.save(new FieldCitationEntity(
                        payloadId,
                        citation.fieldName(),
                        sanitizeDocumentHash(citation.documentHash()),
                        sanitizePageNumber(citation.pageNumber()),
                        sanitizeBbox(citation.bbox()),
                        sanitizeVerbatimSpan(citation.verbatimTextSpan()),
                        footnoteJson,
                        citation.ruleId(),
                        sanitizeConfidence(citation.confidenceScore()),
                        status));
            }
        }

        // Persist MISSING rows for any required emitted field not covered by citations
        for (String requiredField : emittedValues.keySet()) {
            if (!seenStatuses.containsKey(requiredField)) {
                citationRepository.save(new FieldCitationEntity(
                        payloadId,
                        requiredField,
                        ZERO_HASH,
                        1,
                        FALLBACK_BBOX.clone(),
                        "",
                        null,
                        null,
                        BigDecimal.ZERO,
                        CitationStatus.MISSING));
            }
        }
    }

    private CitationEvaluationResult evaluatePersistedCitations(
            UUID payloadId,
            CanonicalTradePayload payload,
            List<FieldCitationEntity> persistedCitations) {

        Map<String, CitationStatus> citationStatuses = new LinkedHashMap<>();
        Map<String, BigDecimal> fieldConfidences = new LinkedHashMap<>();
        boolean allCitationsVerified = persistedCitations != null && !persistedCitations.isEmpty();

        if (persistedCitations != null) {
            for (FieldCitationEntity citation : persistedCitations) {
                citationStatuses.put(citation.getFieldName(), citation.getCitationStatus());
                fieldConfidences.put(citation.getFieldName(), citation.getConfidenceScore());
                if (citation.getCitationStatus() != CitationStatus.VERIFIED) {
                    allCitationsVerified = false;
                }
            }
        }

        Map<String, String> emittedValues = payload.fieldValuesForCitation() != null
                ? payload.fieldValuesForCitation()
                : Map.of();

        for (String requiredField : emittedValues.keySet()) {
            CitationStatus status = citationStatuses.get(requiredField);
            if (status == null) {
                citationStatuses.put(requiredField, CitationStatus.MISSING);
                fieldConfidences.putIfAbsent(requiredField, BigDecimal.ZERO);
                citationRepository.save(new FieldCitationEntity(
                        payloadId,
                        requiredField,
                        ZERO_HASH,
                        1,
                        FALLBACK_BBOX.clone(),
                        "",
                        null,
                        null,
                        BigDecimal.ZERO,
                        CitationStatus.MISSING));
                allCitationsVerified = false;
            } else if (status != CitationStatus.VERIFIED) {
                allCitationsVerified = false;
            }
        }

        return new CitationEvaluationResult(allCitationsVerified, citationStatuses, fieldConfidences);
    }

    private static int sanitizePageNumber(int pageNumber) {
        return Math.max(1, pageNumber);
    }

    private static float[] sanitizeBbox(float[] bbox) {
        if (bbox != null && bbox.length == 4) {
            return bbox;
        }
        return FALLBACK_BBOX.clone();
    }

    private static String sanitizeVerbatimSpan(String span) {
        return span != null ? span : "";
    }

    private static String sanitizeDocumentHash(String documentHash) {
        if (documentHash != null && documentHash.length() == 64) {
            return documentHash;
        }
        return ZERO_HASH;
    }

    private static BigDecimal sanitizeConfidence(BigDecimal score) {
        if (score == null || score.compareTo(BigDecimal.ZERO) < 0) {
            return BigDecimal.ZERO;
        }
        if (score.compareTo(BigDecimal.ONE) > 0) {
            return BigDecimal.ONE;
        }
        return score;
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize JSONB payload", ex);
        }
    }

    private record CitationEvaluationResult(
            boolean allCitationsVerified,
            Map<String, CitationStatus> citationStatuses,
            Map<String, BigDecimal> fieldConfidences
    ) {
    }
}
