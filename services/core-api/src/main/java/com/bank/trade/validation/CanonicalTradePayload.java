package com.bank.trade.validation;

import com.bank.trade.ingestion.InstrumentType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Strongly typed representation of the Core Banking JSONB contract (DATA_ARCHITECTURE.md §4).
 */
public record CanonicalTradePayload(
        String tradeReferenceId,
        InstrumentType instrumentType,
        String subProductType,
        String isin,
        String clientPortfolioId,
        String buySellDirection,
        LocalDate tradeDate,
        LocalDate settlementDate,
        MoneyAmount notional,
        BigDecimal priceOrLevel,
        Boolean priceQuoteIsPercentage,
        MoneyAmount settlementAmount,
        BigDecimal accruedAndFeesAmount,
        CounterpartySsi counterpartySsi,
        CommissionRetrocession commissionRetrocession,
        String issuerTemplateId,
        List<BigDecimal> trancheAllocations,
        ProductTerms productTerms,
        Map<String, String> fieldValuesForCitation
) {
    public record MoneyAmount(BigDecimal amount, String currency) {
    }

    public record CounterpartySsi(String bic, String depository, String accountOrIban) {
    }

    public record CommissionRetrocession(String type, BigDecimal bps, String payer) {
    }

    public record ProductTerms(
            // Structured Note
            String issuerName,
            List<String> underlyingBasket,
            LocalDate initialFixingDate,
            LocalDate maturityDate,
            BigDecimal strikeLevel,
            BigDecimal knockInBarrier,
            BigDecimal knockOutAutocallLevel,
            String observationFrequency,
            String couponRateOrFormula,
            Boolean memoryCouponFlag,
            BigDecimal capitalProtectionPct,
            String settlementType,
            // OTC Derivative
            String isdaMasterRef,
            BigDecimal leverageRatio,
            LocalDate premiumDate,
            // Private Placement
            BigDecimal calledAmount,
            BigDecimal commitmentAmount,
            Boolean accreditedInvestorFlag,
            // EAM Execution
            BigDecimal grossPrice,
            BigDecimal netPrice,
            BigDecimal brokerageCommission,
            BigDecimal retrocessionOrMarkupBps,
            String eamEntityId
    ) {
    }
}
