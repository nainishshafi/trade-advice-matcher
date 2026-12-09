package com.bank.trade.validation;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CitationConsistencyCheckerTest {

    private final CitationConsistencyChecker checker = new CitationConsistencyChecker();

    @Test
    void verifiesValidBboxAndNormalizedNumericSpan() {
        var citation = new FieldCitationInput(
                "notional.amount",
                "a".repeat(64),
                1,
                new float[]{0.10f, 0.20f, 0.45f, 0.25f},
                "USD 5,000,000",
                List.of(),
                false,
                null,
                new BigDecimal("0.985"));

        assertThat(checker.verify(citation, "5000000.00")).isEqualTo(CitationStatus.VERIFIED);
    }

    @Test
    void marksOutOfBoundsBboxAsBadCitation() {
        var citation = new FieldCitationInput(
                "isin",
                "a".repeat(64),
                1,
                new float[]{0.10f, 0.20f, 1.25f, 0.25f},
                "US0378331005",
                List.of(),
                false,
                null,
                new BigDecimal("0.990"));

        assertThat(checker.verify(citation, "US0378331005")).isEqualTo(CitationStatus.BAD_CITATION);
    }

    @Test
    void marksMismatchedVerbatimSpanAsBadCitation() {
        var citation = new FieldCitationInput(
                "price_or_level",
                "a".repeat(64),
                1,
                new float[]{0.10f, 0.20f, 0.45f, 0.25f},
                "98.00%",
                List.of(),
                false,
                null,
                new BigDecimal("0.950"));

        assertThat(checker.verify(citation, "99.5000")).isEqualTo(CitationStatus.BAD_CITATION);
    }

    @Test
    void marksMissingRequiredFootnoteAsBadCitation() {
        var citation = new FieldCitationInput(
                "knock_in_barrier",
                "a".repeat(64),
                2,
                new float[]{0.10f, 0.20f, 0.45f, 0.25f},
                "65.00%",
                List.of(),
                true,
                null,
                new BigDecimal("0.950"));

        assertThat(checker.verify(citation, "65.00")).isEqualTo(CitationStatus.BAD_CITATION);
    }

    @Test
    void marksBlankVerbatimSpanAsMissing() {
        var citation = new FieldCitationInput(
                "isin",
                "a".repeat(64),
                1,
                new float[]{0.10f, 0.20f, 0.45f, 0.25f},
                "   ",
                List.of(),
                false,
                null,
                new BigDecimal("0.990"));

        assertThat(checker.verify(citation, "US0378331005")).isEqualTo(CitationStatus.MISSING);
    }

    @Test
    void rejectsSubstringFalsePositiveAndVerifiesCurrencyWords() {
        var substringCitation = new FieldCitationInput(
                "notional.amount",
                "a".repeat(64),
                1,
                new float[]{0.10f, 0.20f, 0.45f, 0.25f},
                "5000000",
                List.of(),
                false,
                null,
                new BigDecimal("0.990"));
        assertThat(checker.verify(substringCitation, "5")).isEqualTo(CitationStatus.BAD_CITATION);

        var chfCitation = new FieldCitationInput(
                "notional.amount",
                "a".repeat(64),
                1,
                new float[]{0.10f, 0.20f, 0.45f, 0.25f},
                "CHF 1,250,000",
                List.of(),
                false,
                null,
                new BigDecimal("0.990"));
        assertThat(checker.verify(chfCitation, "1250000.00")).isEqualTo(CitationStatus.VERIFIED);
    }
}
