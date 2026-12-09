"""Unit tests for Core Banking Pydantic v2 schema (FR-4.0, FR-4.5-FR-4.8)."""

from datetime import date, datetime, timezone
from decimal import Decimal

import pytest
from pydantic import ValidationError

from app.schemas.core_banking import (
    BuySellDirection,
    CitationStatus,
    CommissionRetrocession,
    CoreBankingTradePayload,
    CounterpartySSI,
    DayCountConvention,
    DerivativeType,
    EAMExecutionDetails,
    FieldCitation,
    FootnoteSpan,
    InstrumentType,
    ObservationFrequency,
    OTCDerivativeDetails,
    OptionStyle,
    PrivatePlacementDetails,
    PutCall,
    SettlementType,
    StructuredNoteDetails,
    TokenUsage,
    validate_isin_luhn,
)

DOC_HASH = "a" * 64


def _base_ssi() -> CounterpartySSI:
    return CounterpartySSI(
        bic="UBSWCHZH80A",
        account_or_iban="CH9300762011623852957",
        custodian="UBS Switzerland AG",
        depository="Euroclear",
    )


def _sample_citation(with_footnote: bool = False) -> FieldCitation:
    footnotes = (
        [
            FootnoteSpan(
                page_number=2,
                bbox=[0.1, 0.8, 0.9, 0.88],
                verbatim_text_span="Footnote 2: Knock-in barrier observed daily at close.",
            )
        ]
        if with_footnote
        else []
    )
    return FieldCitation(
        document_hash=DOC_HASH,
        page_number=1,
        bbox=[0.12, 0.25, 0.45, 0.30],
        verbatim_text_span="1,000,000.00 USD",
        footnote_spans=footnotes,
        rule_id="GUARD-MATH-001",
        confidence_score=0.99,
        citation_status=CitationStatus.VERIFIED,
    )


def test_isin_luhn_validation() -> None:
    assert validate_isin_luhn("US0378331005") is True
    assert validate_isin_luhn("CH0244767585") is True
    assert validate_isin_luhn("US0378331006") is False  # bad check digit
    assert validate_isin_luhn("INVALID") is False


def test_valid_structured_note_payload_is_immutable() -> None:
    payload = CoreBankingTradePayload(
        trade_reference_id="TRD-2026-001",
        instrument_type=InstrumentType.STRUCTURED_NOTE,
        sub_product_type="AUTOCALL_NOTE",
        isin="US0378331005",
        client_portfolio_id="PF-10023",
        buy_sell_direction=BuySellDirection.BUY,
        trade_date=date(2026, 3, 10),
        settlement_date=date(2026, 3, 12),
        notional=Decimal("1000000.00"),
        currency="USD",
        price_or_level=Decimal("100.00"),
        settlement_amount=Decimal("1000000.00"),
        counterparty_ssi=_base_ssi(),
        commission_retrocession=CommissionRetrocession(
            fee_type="RETROCESSION",
            amount_or_bps=Decimal("50"),
            is_bps=True,
            payer="ISSUER",
            payee="BANK",
        ),
        issuer_template_id="UBS_AUTOCALL_V1",
        structured_note=StructuredNoteDetails(
            issuer_name="UBS AG",
            underlying_basket=["AAPL UW", "MSFT UW"],
            initial_fixing_date=date(2026, 3, 10),
            maturity_date=date(2027, 3, 10),
            strike_level=Decimal("100.0"),
            knock_in_barrier=Decimal("65.0"),
            knock_out_autocall_level=Decimal("100.0"),
            observation_frequency=ObservationFrequency.DISCRETE,
            coupon_rate_or_formula="8.50% p.a.",
            memory_coupon_flag=True,
            capital_protection_pct=Decimal("0"),
            settlement_type=SettlementType.CASH,
        ),
        citations={"notional": _sample_citation(with_footnote=True)},
        token_usage=TokenUsage(
            input_tokens=1200,
            output_tokens=340,
            cached_tokens=800,
            retry_tokens=0,
            latency_ms=1450,
        ),
    )

    assert payload.currency == "USD"
    assert len(payload.citations["notional"].footnote_spans) == 1
    with pytest.raises(ValidationError):
        payload.notional = Decimal("2000000.00")  # type: ignore[misc]


def test_rejects_extra_fields_and_invalid_bbox() -> None:
    with pytest.raises(ValidationError):
        FieldCitation(
            document_hash=DOC_HASH,
            page_number=1,
            bbox=[0.5, 0.2, 0.4, 0.8],  # x1 >= x2 invalid
            verbatim_text_span="bad box",
            confidence_score=0.95,
        )

    with pytest.raises(ValidationError):
        FieldCitation(
            document_hash=DOC_HASH,
            page_number=1,
            bbox=[0.1, 0.2, 1.2, 0.8],  # > 1.0 invalid
            verbatim_text_span="out of range",
            confidence_score=0.95,
        )

    with pytest.raises(ValidationError):
        TokenUsage(
            input_tokens=10,
            output_tokens=5,
            unexpected_field=123,  # type: ignore[call-arg]
        )


def test_rejects_mismatched_product_sub_schema_and_bad_dates() -> None:
    with pytest.raises(ValidationError):
        CoreBankingTradePayload(
            trade_reference_id="TRD-2026-002",
            instrument_type=InstrumentType.OTC_DERIVATIVE,
            sub_product_type="TARF",
            client_portfolio_id="PF-10024",
            buy_sell_direction=BuySellDirection.BUY,
            trade_date=date(2026, 3, 15),
            settlement_date=date(2026, 3, 12),  # settlement < trade_date
            notional=Decimal("500000"),
            currency="EUR",
            price_or_level=Decimal("1.0850"),
            settlement_amount=Decimal("500000"),
            counterparty_ssi=_base_ssi(),
            otc_derivative=OTCDerivativeDetails(
                derivative_type=DerivativeType.TARF,
                underlying_pair_or_rate="EUR/USD",
                option_style=OptionStyle.EUROPEAN,
                put_call=PutCall.CALL,
                strike_rate=Decimal("1.0900"),
                fixing_schedule="Monthly",
                leverage_ratio=Decimal("2.0"),
                day_count_convention=DayCountConvention.ACT_360,
                isda_master_ref="ISDA-2024-99",
                premium_amount=Decimal("0"),
                premium_date=date(2026, 3, 12),
            ),
        )


def test_private_placement_and_eam_sub_schemas() -> None:
    pp = CoreBankingTradePayload(
        trade_reference_id="TRD-PP-01",
        instrument_type=InstrumentType.PRIVATE_PLACEMENT,
        sub_product_type="PE_FUND",
        client_portfolio_id="PF-200",
        buy_sell_direction=BuySellDirection.SUBSCRIPTION,
        trade_date=date(2026, 4, 1),
        settlement_date=date(2026, 4, 5),
        notional=Decimal("250000"),
        currency="USD",
        price_or_level=Decimal("1.0"),
        settlement_amount=Decimal("250000"),
        counterparty_ssi=_base_ssi(),
        private_placement=PrivatePlacementDetails(
            fund_or_spv_name="Apex Growth Fund IV",
            share_class_or_tranche="Class A",
            commitment_amount=Decimal("250000"),
            called_amount=Decimal("100000"),
            capital_call_schedule="Quarterly",
            subscription_date=date(2026, 4, 1),
            closing_date=date(2026, 4, 5),
            lockup_period_months=36,
            management_fee_pct=Decimal("2.0"),
            performance_fee_carry_pct=Decimal("20.0"),
            hurdle_rate_pct=Decimal("8.0"),
            subscription_agreement_ref="SUB-AG-88",
            accredited_investor_flag=True,
        ),
    )
    assert pp.private_placement is not None

    # Unaccredited investor must fail
    with pytest.raises(ValidationError):
        PrivatePlacementDetails(
            fund_or_spv_name="Apex Growth Fund IV",
            share_class_or_tranche="Class A",
            commitment_amount=Decimal("250000"),
            called_amount=Decimal("100000"),
            capital_call_schedule="Quarterly",
            subscription_date=date(2026, 4, 1),
            closing_date=date(2026, 4, 5),
            lockup_period_months=36,
            management_fee_pct=Decimal("2.0"),
            performance_fee_carry_pct=Decimal("20.0"),
            hurdle_rate_pct=Decimal("8.0"),
            subscription_agreement_ref="SUB-AG-88",
            accredited_investor_flag=False,
        )

    eam = CoreBankingTradePayload(
        trade_reference_id="TRD-EAM-01",
        instrument_type=InstrumentType.EAM_EXECUTION,
        sub_product_type="EAM_BOND",
        isin="US0378331005",
        client_portfolio_id="PF-300",
        buy_sell_direction=BuySellDirection.BUY,
        trade_date=date(2026, 4, 1),
        settlement_date=date(2026, 4, 3),
        notional=Decimal("100000"),
        currency="USD",
        price_or_level=Decimal("99.5"),
        settlement_amount=Decimal("99500"),
        counterparty_ssi=_base_ssi(),
        eam_execution=EAMExecutionDetails(
            eam_entity_id="EAM-ZURICH-01",
            executing_broker="JPMorgan",
            execution_venue="XETR",
            execution_timestamp=datetime(2026, 4, 1, 10, 30, tzinfo=timezone.utc),
            gross_price=Decimal("99.5"),
            net_price=Decimal("99.7"),
            brokerage_commission=Decimal("150"),
            retrocession_or_markup_bps=Decimal("20"),
            rm_order_ticket_ref="RM-TICKET-991",
        ),
    )
    assert eam.eam_execution is not None
