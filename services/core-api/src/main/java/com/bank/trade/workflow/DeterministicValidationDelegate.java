package com.bank.trade.workflow;

import com.bank.trade.validation.CanonicalTradePayload;
import com.bank.trade.validation.CitationStatus;
import com.bank.trade.validation.DeterministicValidationService;
import com.bank.trade.validation.ExtractedTradePayloadEntity;
import com.bank.trade.validation.ExtractedTradePayloadRepository;
import com.bank.trade.validation.FieldCitationEntity;
import com.bank.trade.validation.FieldCitationRepository;
import com.bank.trade.validation.ValidationCheckResultEntity;
import com.bank.trade.validation.ValidationCheckResultRepository;
import com.bank.trade.validation.ValidationContext;
import com.bank.trade.validation.ValidationSummary;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Handler for deterministic validation & citation consistency gate.
 * Reads existing persisted validation results for the payload or evaluates the existing extracted payload.
 */
@Component("deterministicValidationDelegate")
public class DeterministicValidationDelegate implements WorkflowDelegateHandler {

    private final DeterministicValidationService validationService;
    private final ExtractedTradePayloadRepository payloadRepository;
    private final FieldCitationRepository citationRepository;
    private final ValidationCheckResultRepository checkResultRepository;
    private final ObjectMapper objectMapper;

    public DeterministicValidationDelegate(
            DeterministicValidationService validationService,
            ExtractedTradePayloadRepository payloadRepository,
            FieldCitationRepository citationRepository,
            ValidationCheckResultRepository checkResultRepository,
            ObjectMapper objectMapper) {
        this.validationService = validationService;
        this.payloadRepository = payloadRepository;
        this.citationRepository = citationRepository;
        this.checkResultRepository = checkResultRepository;
        this.objectMapper = objectMapper;
    }

    @Override
    public Map<String, Object> execute(Map<String, Object> variables, String activityId) {
        UUID tradeCaseId = UUID.fromString(String.valueOf(variables.get("tradeCaseId")));

        ExtractedTradePayloadEntity payloadEntity = payloadRepository
                .findTopByTradeCaseIdOrderByAttemptNoDesc(tradeCaseId)
                .orElseThrow(() -> new IllegalStateException(
                        "No extracted_trade_payload found for tradeCaseId=" + tradeCaseId));

        CanonicalTradePayload payload = deserializePayload(payloadEntity.getCanonicalJson());
        List<ValidationCheckResultEntity> existingChecks =
                checkResultRepository.findByPayloadId(payloadEntity.getId());

        boolean allGuardsPassed;
        boolean anyHardStop;
        boolean allCitationsVerified;

        if (!existingChecks.isEmpty()) {
            allGuardsPassed = existingChecks.stream().allMatch(ValidationCheckResultEntity::isPassed);
            anyHardStop = existingChecks.stream().anyMatch(ValidationCheckResultEntity::isHardStop);
            List<FieldCitationEntity> citations = citationRepository.findByPayloadId(payloadEntity.getId());
            allCitationsVerified = hasAllRequiredCitationsVerified(payload, citations);
        } else {
            ValidationSummary summary = validationService.validateExistingPayload(
                    payloadEntity, payload, ValidationContext.defaults());
            allGuardsPassed = summary.allGuardsPassed();
            anyHardStop = summary.anyHardStop();
            allCitationsVerified = summary.allCitationsVerified();
        }

        Map<String, Object> output = new HashMap<>();
        output.put("payloadId", payloadEntity.getId().toString());
        output.put("allGuardsPassed", allGuardsPassed);
        output.put("anyHardStop", anyHardStop);
        output.put("allCitationsVerified", allCitationsVerified);
        output.put("validationCompleted", true);
        return output;
    }

    private static boolean hasAllRequiredCitationsVerified(
            CanonicalTradePayload payload,
            List<FieldCitationEntity> citations) {
        if (citations == null || citations.isEmpty()) {
            return false;
        }
        Map<String, CitationStatus> statusByField = citations.stream()
                .collect(Collectors.toMap(
                        FieldCitationEntity::getFieldName,
                        FieldCitationEntity::getCitationStatus,
                        (first, second) -> second == CitationStatus.VERIFIED ? second : first));
        if (statusByField.values().stream().anyMatch(s -> s != CitationStatus.VERIFIED)) {
            return false;
        }
        Map<String, String> emittedValues = payload.fieldValuesForCitation();
        if (emittedValues != null) {
            for (String requiredField : emittedValues.keySet()) {
                if (statusByField.get(requiredField) != CitationStatus.VERIFIED) {
                    return false;
                }
            }
        }
        return true;
    }

    private CanonicalTradePayload deserializePayload(String json) {
        try {
            return objectMapper.readValue(json, CanonicalTradePayload.class);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to deserialize CanonicalTradePayload", ex);
        }
    }
}
