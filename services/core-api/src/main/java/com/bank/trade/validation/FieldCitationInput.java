package com.bank.trade.validation;

import java.math.BigDecimal;
import java.util.List;

public record FieldCitationInput(
        String fieldName,
        String documentHash,
        int pageNumber,
        float[] bbox,
        String verbatimTextSpan,
        List<FootnoteSpan> footnoteSpans,
        boolean footnoteRequired,
        String ruleId,
        BigDecimal confidenceScore
) {
    public record FootnoteSpan(int page, float[] bbox, String verbatimTextSpan) {
    }
}
