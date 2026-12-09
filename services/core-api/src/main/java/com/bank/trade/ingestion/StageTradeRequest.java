package com.bank.trade.ingestion;

import com.bank.trade.validation.CanonicalTradePayload;
import com.bank.trade.validation.FieldCitationInput;
import com.bank.trade.validation.ValidationContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.List;
import java.util.Map;

public record StageTradeRequest(
        @NotNull @Valid CanonicalTradePayload payload,
        List<FieldCitationInput> citations,
        @NotBlank String modelId,
        @NotBlank String modelVersion,
        Short attemptNo,
        Map<String, Object> tokenUsage,
        ValidationContext validationContext
) {
}
