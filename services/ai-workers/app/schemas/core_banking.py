"""Immutable Pydantic v2 Core Banking contract (FR-4.0, FR-4.5-FR-4.9).

Defines the fixed Temenos T24 target schema, mandatory dual citations with
normalized [x1, y1, x2, y2] bounding boxes, multi-span footnote references,
product-specific sub-schemas, and vLLM token usage telemetry.
"""

from __future__ import annotations

import re
from datetime import date, datetime
from decimal import Decimal
from enum import StrEnum
from typing import Annotated

from pydantic import AfterValidator, BaseModel, ConfigDict, Field, field_validator, model_validator

_SHA256_RE = re.compile(r"^[0-9a-fA-F]{64}$")
_ISIN_RE = re.compile(r"^[A-Z]{2}[A-Z0-9]{9}[0-9]$")
_ISO_CURRENCY_RE = re.compile(r"^[A-Z]{3}$")


def validate_isin_luhn(isin: str) -> bool:
    """Validate ISO 6166 12-character ISIN format and Luhn mod-10 check digit."""
    normalized = isin.strip().upper()
    if not _ISIN_RE.match(normalized):
        return False

    # Convert letters A=10..Z=35 into digit string
    digits_str = "".join(
        str(ord(ch) - 55) if ch.isalpha() else ch for ch in normalized
    )
    total = 0
    # Luhn right-to-left doubling every second digit
    for idx, ch in enumerate(reversed(digits_str)):
        val = int(ch)
        if idx % 2 == 1:
            val *= 2
            if val > 9:
                val -= 9
        total += val
    return total % 10 == 0


def _validate_bbox(
    bbox: tuple[float, float, float, float],
) -> tuple[float, float, float, float]:
    if len(bbox) != 4:
        raise ValueError("bbox must contain exactly 4 floats: [x1, y1, x2, y2]")
    x1, y1, x2, y2 = bbox
    for coord in (x1, y1, x2, y2):
        if not (0.0 <= coord <= 1.0):
            raise ValueError(f"bbox coordinate {coord} must be normalized in [0.0, 1.0]")
    if x1 >= x2 or y1 >= y2:
        raise ValueError(
            f"bbox must satisfy x1 < x2 and y1 < y2, got [{x1}, {y1}, {x2}, {y2}]"
        )
    return bbox


NormalizedBbox = Annotated[tuple[float, float, float, float], AfterValidator(_validate_bbox)]


class InstrumentType(StrEnum):
    STRUCTURED_NOTE = "STRUCTURED_NOTE"
    OTC_DERIVATIVE = "OTC_DERIVATIVE"
    PRIVATE_PLACEMENT = "PRIVATE_PLACEMENT"
    EAM_EXECUTION = "EAM_EXECUTION"


class BuySellDirection(StrEnum):
    BUY = "BUY"
    SELL = "SELL"
    SUBSCRIPTION = "SUBSCRIPTION"
    REDEMPTION = "REDEMPTION"


class ObservationFrequency(StrEnum):
    EUROPEAN = "EUROPEAN"
    AMERICAN = "AMERICAN"
    DAILY = "DAILY"
    DISCRETE = "DISCRETE"


class SettlementType(StrEnum):
    CASH = "CASH"
    PHYSICAL = "PHYSICAL"


class DerivativeType(StrEnum):
    FX_ACCUMULATOR = "FX_ACCUMULATOR"
    TARF = "TARF"
    IRS = "IRS"
    EQUITY_OPTION = "EQUITY_OPTION"
    CDS = "CDS"


class OptionStyle(StrEnum):
    EUROPEAN = "EUROPEAN"
    AMERICAN = "AMERICAN"
    BERMUDAN = "BERMUDAN"


class PutCall(StrEnum):
    PUT = "PUT"
    CALL = "CALL"
    STRADDLE = "STRADDLE"
    NONE = "NONE"


class DayCountConvention(StrEnum):
    ACT_360 = "ACT/360"
    THIRTY_360 = "30/360"


class CitationStatus(StrEnum):
    VERIFIED = "VERIFIED"
    BAD_CITATION = "BAD_CITATION"
    MISSING = "MISSING"


class _ImmutableModel(BaseModel):
    model_config = ConfigDict(
        frozen=True,
        extra="forbid",
        str_strip_whitespace=True,
        allow_inf_nan=False,
    )


class FootnoteSpan(_ImmutableModel):
    """Secondary citation span for linked footnotes or appendix clauses (FR-4.8)."""

    page_number: Annotated[int, Field(ge=1)]
    bbox: NormalizedBbox
    verbatim_text_span: Annotated[str, Field(min_length=1)]


class FieldCitation(_ImmutableModel):
    """Mandatory dual citation for every extracted Core Banking field (FR-4.5)."""

    document_hash: str
    page_number: Annotated[int, Field(ge=1)]
    bbox: NormalizedBbox
    verbatim_text_span: Annotated[str, Field(min_length=1)]
    footnote_spans: list[FootnoteSpan] = Field(default_factory=list)
    rule_id: str | None = None
    confidence_score: Annotated[float, Field(ge=0.0, le=1.0)]
    citation_status: CitationStatus = CitationStatus.VERIFIED

    @field_validator("document_hash")
    @classmethod
    def check_document_hash(cls, v: str) -> str:
        if not _SHA256_RE.match(v):
            raise ValueError("document_hash must be a 64-character hex SHA-256 digest")
        return v.lower()


class TokenUsage(_ImmutableModel):
    """vLLM / SLM inference token and latency telemetry (NFR-8.3)."""

    input_tokens: Annotated[int, Field(ge=0)]
    output_tokens: Annotated[int, Field(ge=0)]
    cached_tokens: Annotated[int, Field(ge=0)] = 0
    retry_tokens: Annotated[int, Field(ge=0)] = 0
    latency_ms: Annotated[int, Field(ge=0)] = 0


class CounterpartySSI(_ImmutableModel):
    """Standard Settlement Instructions for counterparty clearing."""

    bic: Annotated[str, Field(min_length=8, max_length=11)]
    account_or_iban: Annotated[str, Field(min_length=4, max_length=64)]
    custodian: Annotated[str, Field(min_length=1)]
    depository: Annotated[str, Field(min_length=1)]


class CommissionRetrocession(_ImmutableModel):
    """Fee / retrocession structure attached to a trade."""

    fee_type: Annotated[str, Field(min_length=1)]
    amount_or_bps: Annotated[Decimal, Field(ge=Decimal("0"))]
    is_bps: bool = True
    payer: Annotated[str, Field(min_length=1)]
    payee: Annotated[str, Field(min_length=1)]


class StructuredNoteDetails(_ImmutableModel):
    """Product-specific fields for STRUCTURED_NOTE."""

    issuer_name: Annotated[str, Field(min_length=1)]
    underlying_basket: Annotated[list[str], Field(min_length=1)]
    initial_fixing_date: date
    maturity_date: date
    strike_level: Annotated[Decimal, Field(gt=Decimal("0"))]
    knock_in_barrier: Annotated[Decimal | None, Field(gt=Decimal("0"))] = None
    knock_out_autocall_level: Annotated[Decimal | None, Field(gt=Decimal("0"))] = None
    observation_frequency: ObservationFrequency | None = None
    coupon_rate_or_formula: Annotated[str, Field(min_length=1)]
    memory_coupon_flag: bool = False
    capital_protection_pct: Annotated[Decimal, Field(ge=Decimal("0"), le=Decimal("100"))]
    settlement_type: SettlementType

    @model_validator(mode="after")
    def validate_structured_note(self) -> StructuredNoteDetails:
        if self.initial_fixing_date >= self.maturity_date:
            raise ValueError("initial_fixing_date must be strictly before maturity_date")
        if (
            self.knock_in_barrier is not None or self.knock_out_autocall_level is not None
        ) and self.observation_frequency is None:
            raise ValueError(
                "observation_frequency is mandatory when a barrier or autocall level is specified"
            )
        return self


class OTCDerivativeDetails(_ImmutableModel):
    """Product-specific fields for OTC_DERIVATIVE."""

    derivative_type: DerivativeType
    underlying_pair_or_rate: Annotated[str, Field(min_length=1)]
    option_style: OptionStyle
    put_call: PutCall
    strike_rate: Annotated[Decimal, Field(gt=Decimal("0"))]
    knock_out_barrier: Annotated[Decimal | None, Field(gt=Decimal("0"))] = None
    fixing_schedule: Annotated[str, Field(min_length=1)]
    leverage_ratio: Annotated[Decimal, Field(ge=Decimal("1.0"))] = Decimal("1.0")
    day_count_convention: DayCountConvention
    isda_master_ref: Annotated[str, Field(min_length=1)]
    premium_amount: Annotated[Decimal, Field(ge=Decimal("0"))]
    premium_date: date


class PrivatePlacementDetails(_ImmutableModel):
    """Product-specific fields for PRIVATE_PLACEMENT."""

    fund_or_spv_name: Annotated[str, Field(min_length=1)]
    share_class_or_tranche: Annotated[str, Field(min_length=1)]
    commitment_amount: Annotated[Decimal, Field(gt=Decimal("0"))]
    called_amount: Annotated[Decimal, Field(ge=Decimal("0"))]
    capital_call_schedule: Annotated[str, Field(min_length=1)]
    subscription_date: date
    closing_date: date
    lockup_period_months: Annotated[int, Field(ge=0)]
    management_fee_pct: Annotated[Decimal, Field(ge=Decimal("0"), le=Decimal("100"))]
    performance_fee_carry_pct: Annotated[Decimal, Field(ge=Decimal("0"), le=Decimal("100"))]
    hurdle_rate_pct: Annotated[Decimal, Field(ge=Decimal("0"), le=Decimal("100"))]
    subscription_agreement_ref: Annotated[str, Field(min_length=1)]
    accredited_investor_flag: bool

    @model_validator(mode="after")
    def validate_private_placement(self) -> PrivatePlacementDetails:
        if self.called_amount > self.commitment_amount:
            raise ValueError("called_amount cannot exceed commitment_amount")
        if self.subscription_date > self.closing_date:
            raise ValueError("subscription_date must be <= closing_date")
        if not self.accredited_investor_flag:
            raise ValueError(
                "accredited_investor_flag must be True per suitability guard"
            )
        return self


class EAMExecutionDetails(_ImmutableModel):
    """Product-specific fields for EAM_EXECUTION."""

    eam_entity_id: Annotated[str, Field(min_length=1)]
    executing_broker: Annotated[str, Field(min_length=1)]
    execution_venue: Annotated[str, Field(min_length=1)]
    execution_timestamp: datetime
    gross_price: Annotated[Decimal, Field(gt=Decimal("0"))]
    net_price: Annotated[Decimal, Field(gt=Decimal("0"))]
    brokerage_commission: Annotated[Decimal, Field(ge=Decimal("0"))]
    retrocession_or_markup_bps: Annotated[Decimal, Field(ge=Decimal("0"))]
    accrued_interest: Annotated[Decimal, Field(ge=Decimal("0"))] = Decimal("0")
    fx_rate: Annotated[Decimal, Field(gt=Decimal("0"))] = Decimal("1.0")
    rm_order_ticket_ref: Annotated[str, Field(min_length=1)]


class CoreBankingTradePayload(_ImmutableModel):
    """Canonical immutable Core Banking trade payload (FR-4.0)."""

    trade_reference_id: Annotated[str, Field(min_length=1, max_length=64)]
    instrument_type: InstrumentType
    sub_product_type: Annotated[str, Field(min_length=1, max_length=64)]
    isin: str | None = None
    client_portfolio_id: Annotated[str, Field(min_length=1, max_length=64)]
    buy_sell_direction: BuySellDirection
    trade_date: date
    settlement_date: date
    notional: Annotated[Decimal, Field(gt=Decimal("0"))]
    currency: str
    price_or_level: Annotated[Decimal, Field(gt=Decimal("0"))]
    settlement_amount: Annotated[Decimal, Field(gt=Decimal("0"))]
    counterparty_ssi: CounterpartySSI
    commission_retrocession: CommissionRetrocession | None = None
    issuer_template_id: str | None = None

    structured_note: StructuredNoteDetails | None = None
    otc_derivative: OTCDerivativeDetails | None = None
    private_placement: PrivatePlacementDetails | None = None
    eam_execution: EAMExecutionDetails | None = None

    citations: dict[str, FieldCitation] = Field(default_factory=dict)
    token_usage: TokenUsage | None = None

    @field_validator("currency")
    @classmethod
    def check_currency(cls, v: str) -> str:
        upper = v.upper()
        if not _ISO_CURRENCY_RE.match(upper):
            raise ValueError("currency must be a 3-letter ISO 4217 code")
        return upper

    @field_validator("isin")
    @classmethod
    def check_isin(cls, v: str | None) -> str | None:
        if v is None:
            return None
        upper = v.upper()
        if not validate_isin_luhn(upper):
            raise ValueError(f"Invalid ISIN format or Luhn checksum: {v}")
        return upper

    @model_validator(mode="after")
    def validate_cross_fields(self) -> CoreBankingTradePayload:
        if self.trade_date > self.settlement_date:
            raise ValueError("trade_date must be <= settlement_date")

        sub_schemas = {
            InstrumentType.STRUCTURED_NOTE: self.structured_note,
            InstrumentType.OTC_DERIVATIVE: self.otc_derivative,
            InstrumentType.PRIVATE_PLACEMENT: self.private_placement,
            InstrumentType.EAM_EXECUTION: self.eam_execution,
        }

        expected = sub_schemas[self.instrument_type]
        if expected is None:
            raise ValueError(
                f"Product sub-schema for {self.instrument_type.value} is required"
            )

        for inst_type, value in sub_schemas.items():
            if inst_type != self.instrument_type and value is not None:
                raise ValueError(
                    f"Unexpected sub-schema for {inst_type.value} when instrument_type is {self.instrument_type.value}"
                )

        if self.instrument_type == InstrumentType.STRUCTURED_NOTE:
            if not self.isin:
                raise ValueError("isin is mandatory for STRUCTURED_NOTE")
            assert self.structured_note is not None
            if not (
                self.structured_note.initial_fixing_date
                <= self.trade_date
                <= self.settlement_date
                < self.structured_note.maturity_date
            ):
                raise ValueError(
                    "STRUCTURED_NOTE must satisfy initial_fixing_date <= trade_date <= settlement_date < maturity_date"
                )

        return self
