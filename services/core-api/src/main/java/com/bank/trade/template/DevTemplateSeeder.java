package com.bank.trade.template;

import com.bank.trade.ingestion.InstrumentType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Seeds default issuer_template_profile records in local dev (SQLite) mode
 * when the table is empty, mirroring infra/mockdata/mysql_seed.sql.
 */
@Component
@Profile("dev")
public class DevTemplateSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DevTemplateSeeder.class);

    private final IssuerTemplateProfileRepository repository;

    public DevTemplateSeeder(IssuerTemplateProfileRepository repository) {
        this.repository = repository;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (repository.count() > 0) {
            return;
        }

        IssuerTemplateProfileEntity ubs = new IssuerTemplateProfileEntity(
                "UBS_AUTOCALL_V3",
                3,
                InstrumentType.STRUCTURED_NOTE,
                "AUTOCALLABLE_BARRIER",
                "[{\"id\":\"rule-ubs-1\",\"source_label\":\"Coupon\",\"target_canonical_field\":\"product_terms.coupon_rate_or_formula\",\"transform_expression\":\"trim()\",\"required\":true}]",
                "{\"math_tolerance_bps\":1,\"confidence_thresholds\":{\"notional\":0.95,\"isin\":0.98,\"settlement_amount\":0.95}}",
                TemplateStatus.PUBLISHED,
                "ops-lead-2");

        IssuerTemplateProfileEntity jpm = new IssuerTemplateProfileEntity(
                "JPM_FX_TARF_V2",
                2,
                InstrumentType.OTC_DERIVATIVE,
                "FX_FORWARD",
                "[{\"id\":\"rule-jpm-1\",\"source_label\":\"Target Redemption\",\"target_canonical_field\":\"product_terms.knock_out_autocall_level\",\"transform_expression\":\"trim()\",\"required\":true}]",
                "{\"math_tolerance_bps\":2,\"confidence_thresholds\":{\"notional\":0.95,\"strike\":0.95}}",
                TemplateStatus.PUBLISHED,
                "ops-lead-2");

        IssuerTemplateProfileEntity gs = new IssuerTemplateProfileEntity(
                "GS_PE_FUND_V1",
                1,
                InstrumentType.PRIVATE_PLACEMENT,
                "PE_FUND_COMMITMENT",
                "[{\"id\":\"rule-gs-1\",\"source_label\":\"Capital Call\",\"target_canonical_field\":\"notional.amount\",\"transform_expression\":\"trim()\",\"required\":true}]",
                "{\"math_tolerance_bps\":0,\"confidence_thresholds\":{\"commitment_amount\":0.95}}",
                TemplateStatus.PUBLISHED,
                "ops-lead-2");

        IssuerTemplateProfileEntity eam = new IssuerTemplateProfileEntity(
                "EAM_EQUITY_V1",
                1,
                InstrumentType.EAM_EXECUTION,
                "EQUITY_EXECUTION",
                "[{\"id\":\"rule-eam-1\",\"source_label\":\"Retro\",\"target_canonical_field\":\"commission_retrocession.bps\",\"transform_expression\":\"trim()\",\"required\":true}]",
                "{\"math_tolerance_bps\":1,\"confidence_thresholds\":{\"net_price\":0.95,\"retrocession_or_markup_bps\":0.95}}",
                TemplateStatus.PUBLISHED,
                "ops-lead-2");
        eam.setQuarantineStatus(QuarantineStatus.QUARANTINED);
        eam.setBurnInRemaining((short) 20);

        repository.saveAll(List.of(ubs, jpm, gs, eam));
        log.info("Seeded 4 default issuer_template_profile records for dev profile.");
    }
}
