package com.bank.trade.validation;

import com.bank.trade.ingestion.InstrumentType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class GuardRulesTest {

    private final MathSettlementGuardRule mathRule = new MathSettlementGuardRule();
    private final DateBusinessDayGuardRule dateRule = new DateBusinessDayGuardRule();
    private final IsinLuhnGuardRule isinRule = new IsinLuhnGuardRule();
    private final TrancheAllocationGuardRule trancheRule = new TrancheAllocationGuardRule();
    private final StructuredNoteGuardRule structuredNoteRule = new StructuredNoteGuardRule();
    private final OtcDerivativeGuardRule otcRule = new OtcDerivativeGuardRule();
    private final PrivatePlacementGuardRule privatePlacementRule = new PrivatePlacementGuardRule();
    private final EamExecutionGuardRule eamRule = new EamExecutionGuardRule();

    @Test
    void mathGuardPassesOnExactPercentageStructuredNoteSettlement() {
        var payload = baseStructuredNote(new BigDecimal("5000000.00"), new BigDecimal("99.5000"), new BigDecimal("4975000.00"));
        var outcome = mathRule.evaluate(payload, ValidationContext.defaults());
        assertThat(outcome.passed()).isTrue();
        assertThat(outcome.hardStop()).isFalse();
    }

    @Test
    void mathGuardFailsHardOnSettlementMismatch() {
        var payload = baseStructuredNote(new BigDecimal("5000000.00"), new BigDecimal("99.5000"), new BigDecimal("4970000.00"));
        var outcome = mathRule.evaluate(payload, ValidationContext.defaults());
        assertThat(outcome.passed()).isFalse();
        assertThat(outcome.hardStop()).isTrue();
        assertThat(outcome.ruleId()).isEqualTo("GUARD-MATH-001");
    }

    @Test
    void dateGuardRejectsWeekendAndHolidaySettlementDates() {
        var weekendPayload = new CanonicalTradePayload(
                "REF-1", InstrumentType.STRUCTURED_NOTE, "AUTOCALL", "US0378331005", "PF-1", "BUY",
                LocalDate.of(2026, 12, 11), LocalDate.of(2026, 12, 12), // Saturday
                new CanonicalTradePayload.MoneyAmount(new BigDecimal("1000"), "USD"),
                new BigDecimal("100"), true,
                new CanonicalTradePayload.MoneyAmount(new BigDecimal("1000"), "USD"),
                BigDecimal.ZERO, null, null, "TPL-1", null, null, Map.of());

        assertThat(dateRule.evaluate(weekendPayload, ValidationContext.defaults()).passed()).isFalse();

        var holiday = LocalDate.of(2026, 12, 25);
        var holidayPayload = new CanonicalTradePayload(
                "REF-2", InstrumentType.STRUCTURED_NOTE, "AUTOCALL", "US0378331005", "PF-1", "BUY",
                LocalDate.of(2026, 12, 23), holiday,
                new CanonicalTradePayload.MoneyAmount(new BigDecimal("1000"), "USD"),
                new BigDecimal("100"), true,
                new CanonicalTradePayload.MoneyAmount(new BigDecimal("1000"), "USD"),
                BigDecimal.ZERO, null, null, "TPL-1", null, null, Map.of());

        var ctx = new ValidationContext(new BigDecimal("0.05"), Set.of(holiday), Set.of(), Set.of());
        assertThat(dateRule.evaluate(holidayPayload, ctx).passed()).isFalse();
    }

    @Test
    void isinGuardValidatesIso6166AndLuhnChecksum() {
        assertThat(IsinLuhnGuardRule.isValidIsinLuhn("US0378331005")).isTrue();
        assertThat(IsinLuhnGuardRule.isValidIsinLuhn("US0378331006")).isFalse();

        var validPayload = baseStructuredNote(new BigDecimal("100000"), new BigDecimal("100"), new BigDecimal("100000"));
        assertThat(isinRule.evaluate(validPayload, ValidationContext.defaults()).passed()).isTrue();
    }

    @Test
    void trancheGuardReconcilesAllocationsToOrderNotional() {
        var payload = new CanonicalTradePayload(
                "REF-T", InstrumentType.STRUCTURED_NOTE, "AUTOCALL", "US0378331005", "PF-1", "BUY",
                LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 15),
                new CanonicalTradePayload.MoneyAmount(new BigDecimal("1000000.00"), "USD"),
                new BigDecimal("100"), true,
                new CanonicalTradePayload.MoneyAmount(new BigDecimal("1000000.00"), "USD"),
                BigDecimal.ZERO, null, null, "TPL-1",
                List.of(new BigDecimal("600000.00"), new BigDecimal("400000.00")),
                null, Map.of());
        assertThat(trancheRule.evaluate(payload, ValidationContext.defaults()).passed()).isTrue();

        var mismatch = new CanonicalTradePayload(
                "REF-T2", InstrumentType.STRUCTURED_NOTE, "AUTOCALL", "US0378331005", "PF-1", "BUY",
                LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 15),
                new CanonicalTradePayload.MoneyAmount(new BigDecimal("1000000.00"), "USD"),
                new BigDecimal("100"), true,
                new CanonicalTradePayload.MoneyAmount(new BigDecimal("1000000.00"), "USD"),
                BigDecimal.ZERO, null, null, "TPL-1",
                List.of(new BigDecimal("600000.00"), new BigDecimal("350000.00")),
                null, Map.of());
        assertThat(trancheRule.evaluate(mismatch, ValidationContext.defaults()).passed()).isFalse();
    }

    @Test
    void structuredNoteGuardEnforcesDatesAndBarrierObservationFrequency() {
        var valid = baseStructuredNote(new BigDecimal("100000"), new BigDecimal("100"), new BigDecimal("100000"));
        assertThat(structuredNoteRule.evaluate(valid, ValidationContext.defaults()).passed()).isTrue();

        var missingObsTerms = new CanonicalTradePayload.ProductTerms(
                "UBS AG", List.of("SPX"),
                LocalDate.of(2026, 12, 8), LocalDate.of(2028, 12, 15),
                new BigDecimal("100"), new BigDecimal("65"), new BigDecimal("100"),
                "", "8.5%", true, BigDecimal.ZERO, "CASH",
                null, null, null, null, null, null, null, null, null, null, null);
        var invalid = new CanonicalTradePayload(
                "REF-SN", InstrumentType.STRUCTURED_NOTE, "AUTOCALL", "US0378331005", "PF-1", "BUY",
                LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 15),
                new CanonicalTradePayload.MoneyAmount(new BigDecimal("100000"), "USD"),
                new BigDecimal("100"), true,
                new CanonicalTradePayload.MoneyAmount(new BigDecimal("100000"), "USD"),
                BigDecimal.ZERO, null, null, "TPL-1", null, missingObsTerms, Map.of());
        assertThat(structuredNoteRule.evaluate(invalid, ValidationContext.defaults()).passed()).isFalse();
    }

    @Test
    void otcDerivativeGuardValidatesIsdaLeverageAndPremiumDate() {
        var terms = new CanonicalTradePayload.ProductTerms(
                null, null, null, null, null, null, null, null, null, null, null, null,
                "ISDA-UBS-2024", new BigDecimal("2.5"), LocalDate.of(2026, 12, 15),
                null, null, null, null, null, null, null, null);
        var payload = new CanonicalTradePayload(
                "REF-OTC", InstrumentType.OTC_DERIVATIVE, "FX_ACCUMULATOR", null, "PF-1", "BUY",
                LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 15),
                new CanonicalTradePayload.MoneyAmount(new BigDecimal("1000000"), "USD"),
                new BigDecimal("1.0"), false,
                new CanonicalTradePayload.MoneyAmount(new BigDecimal("1000000"), "USD"),
                BigDecimal.ZERO, null, null, "TPL-OTC", null, terms, Map.of());

        var ctx = new ValidationContext(new BigDecimal("0.05"), Set.of(), Set.of("ISDA-UBS-2024"), Set.of());
        assertThat(otcRule.evaluate(payload, ctx).passed()).isTrue();
        assertThat(otcRule.evaluate(payload, ValidationContext.defaults()).passed()).isFalse();
    }

    @Test
    void privatePlacementGuardEnforcesAccreditedInvestorAndCommitmentCap() {
        var terms = new CanonicalTradePayload.ProductTerms(
                null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null,
                new BigDecimal("250000"), new BigDecimal("500000"), true,
                null, null, null, null, null);
        var payload = new CanonicalTradePayload(
                "REF-PP", InstrumentType.PRIVATE_PLACEMENT, "PE_FUND", null, "PF-1", "BUY",
                LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 15),
                new CanonicalTradePayload.MoneyAmount(new BigDecimal("250000"), "USD"),
                new BigDecimal("1.0"), false,
                new CanonicalTradePayload.MoneyAmount(new BigDecimal("250000"), "USD"),
                BigDecimal.ZERO, null, null, "TPL-PP", null, terms, Map.of());

        assertThat(privatePlacementRule.evaluate(payload, ValidationContext.defaults()).passed()).isTrue();
    }

    @Test
    void eamExecutionGuardReconcilesGrossNetDeltaAndPoa() {
        var terms = new CanonicalTradePayload.ProductTerms(
                null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null,
                new BigDecimal("100.00"), new BigDecimal("100.50"),
                new BigDecimal("0.25"), new BigDecimal("25.0"), "EAM-ZURICH-01");
        var payload = new CanonicalTradePayload(
                "REF-EAM", InstrumentType.EAM_EXECUTION, "EQUITY_BLOCK", null, "PF-1", "BUY",
                LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 15),
                new CanonicalTradePayload.MoneyAmount(new BigDecimal("100000"), "USD"),
                new BigDecimal("100.50"), false,
                new CanonicalTradePayload.MoneyAmount(new BigDecimal("10050000"), "USD"),
                BigDecimal.ZERO, null, null, "TPL-EAM", null, terms, Map.of());

        var ctx = new ValidationContext(new BigDecimal("0.05"), Set.of(), Set.of(), Set.of("EAM-ZURICH-01"));
        assertThat(eamRule.evaluate(payload, ctx).passed()).isTrue();
        assertThat(eamRule.evaluate(payload, ValidationContext.defaults()).passed()).isFalse();
    }

    private CanonicalTradePayload baseStructuredNote(BigDecimal notional, BigDecimal price, BigDecimal settlement) {
        var terms = new CanonicalTradePayload.ProductTerms(
                "UBS AG", List.of("SPX", "SX5E"),
                LocalDate.of(2026, 12, 8), LocalDate.of(2028, 12, 15),
                new BigDecimal("100.00"), new BigDecimal("65.00"), new BigDecimal("100.00"),
                "DISCRETE", "8.50% p.a.", true, BigDecimal.ZERO, "CASH",
                null, null, null, null, null, null, null, null, null, null, null);
        return new CanonicalTradePayload(
                "BRK-2026-99182", InstrumentType.STRUCTURED_NOTE, "AUTOCALL_NOTE",
                "US0378331005", "PF-884120", "BUY",
                LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 15),
                new CanonicalTradePayload.MoneyAmount(notional, "USD"),
                price, true,
                new CanonicalTradePayload.MoneyAmount(settlement, "USD"),
                BigDecimal.ZERO, null, null, "UBS_AUTOCALL_V3", null, terms, Map.of());
    }
}
