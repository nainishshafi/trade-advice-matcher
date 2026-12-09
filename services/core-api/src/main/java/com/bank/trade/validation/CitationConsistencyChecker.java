package com.bank.trade.validation;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Online Citation Verification Gate (FR-4.6, FR-4.9):
 * - Rejects empty or out-of-bounds [x1, y1, x2, y2] bounding boxes
 * - Verifies verbatim_text_span deterministically normalizes to the emitted field value
 * - Checks footnote presence when required or validates footnote bboxes when present
 */
@Component
public class CitationConsistencyChecker {

    private static final Pattern NON_ALPHANUMERIC = Pattern.compile("[^A-Z0-9.\\-]");
    private static final Pattern NUMERIC_CHARS = Pattern.compile("^-?[0-9]+(\\.[0-9]+)?$");
    private static final Pattern CURRENCY_AND_PERCENT = Pattern.compile(
            "(?i)\\b(USD|EUR|GBP|CHF|JPY|SGD|HKD|AUD|CAD)\\b|[$,€£¥%\\s]");

    public CitationStatus verify(FieldCitationInput citation, String emittedFieldValue) {
        if (citation == null) {
            return CitationStatus.MISSING;
        }
        if (citation.verbatimTextSpan() == null || citation.verbatimTextSpan().isBlank()) {
            return CitationStatus.MISSING;
        }
        if (citation.pageNumber() < 1 || !isValidBbox(citation.bbox())) {
            return CitationStatus.BAD_CITATION;
        }
        if (citation.footnoteRequired()
                && (citation.footnoteSpans() == null || citation.footnoteSpans().isEmpty())) {
            return CitationStatus.BAD_CITATION;
        }
        if (citation.footnoteSpans() != null) {
            for (FieldCitationInput.FootnoteSpan fn : citation.footnoteSpans()) {
                if (fn.page() < 1 || !isValidBbox(fn.bbox())
                        || fn.verbatimTextSpan() == null || fn.verbatimTextSpan().isBlank()) {
                    return CitationStatus.BAD_CITATION;
                }
            }
        }
        if (emittedFieldValue != null && !emittedFieldValue.isBlank()) {
            if (!normalizesToValue(citation.verbatimTextSpan(), emittedFieldValue)) {
                return CitationStatus.BAD_CITATION;
            }
        }
        return CitationStatus.VERIFIED;
    }

    public static boolean isValidBbox(float[] bbox) {
        if (bbox == null || bbox.length != 4) {
            return false;
        }
        float x1 = bbox[0];
        float y1 = bbox[1];
        float x2 = bbox[2];
        float y2 = bbox[3];
        return x1 >= 0.0f && y1 >= 0.0f && x2 <= 1.0f && y2 <= 1.0f && x1 < x2 && y1 < y2;
    }

    static boolean normalizesToValue(String verbatimSpan, String emittedValue) {
        String normSpan = normalizeToken(verbatimSpan);
        String normVal = normalizeToken(emittedValue);

        if (!normVal.isEmpty() && normSpan.equals(normVal)) {
            return true;
        }

        // Numeric equivalence (e.g. "5,000,000" vs "5000000.00" or "99.50%" vs "99.5000")
        String spanNumCandidate = stripCurrencyAndPercent(verbatimSpan);
        String valNumCandidate = stripCurrencyAndPercent(emittedValue);
        if (NUMERIC_CHARS.matcher(spanNumCandidate).matches()
                && NUMERIC_CHARS.matcher(valNumCandidate).matches()) {
            try {
                return new BigDecimal(spanNumCandidate).compareTo(new BigDecimal(valNumCandidate)) == 0;
            } catch (NumberFormatException ignored) {
                return false;
            }
        }

        return false;
    }

    private static String normalizeToken(String raw) {
        String upper = raw.toUpperCase(Locale.ROOT).replace(",", "").trim();
        return NON_ALPHANUMERIC.matcher(upper).replaceAll("");
    }

    private static String stripCurrencyAndPercent(String raw) {
        return CURRENCY_AND_PERCENT.matcher(raw).replaceAll("").trim();
    }
}
