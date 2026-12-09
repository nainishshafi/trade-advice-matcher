package com.bank.trade.validation;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record ValidationSummary(
        UUID payloadId,
        boolean allGuardsPassed,
        boolean anyHardStop,
        boolean allCitationsVerified,
        List<ValidationCheckOutcome> guardOutcomes,
        Map<String, CitationStatus> citationStatuses,
        Map<String, BigDecimal> fieldConfidences
) {
}
