package com.bank.trade.hitl;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.List;

public record MakerStageRequest(
        @Min(0) int dwellTimeMs,
        @NotNull @Valid List<FieldCorrection> corrections
) {
    public record FieldCorrection(
            @NotBlank String fieldName,
            String originalValue,
            String correctedValue,
            float[] userCorrectedBbox,
            @NotBlank String reasonCode,
            boolean amberField
    ) {
    }
}
