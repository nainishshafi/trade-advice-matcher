"""Extraction accuracy metrics: Critical-Field Normalized EM, Numeric Tolerance, and Tranche F1."""

from __future__ import annotations

import math
import re
from dataclasses import dataclass, field
from datetime import datetime
from decimal import Decimal, InvalidOperation
from typing import Any, Iterable, Sequence

DEFAULT_CRITICAL_FIELDS: tuple[str, ...] = (
    "isin",
    "notional",
    "price",
    "settlement_amount",
    "currency",
    "trade_date",
    "settlement_date",
    "side",
)

NUMERIC_FIELDS: frozenset[str] = frozenset({
    "notional",
    "price",
    "settlement_amount",
    "quantity",
    "coupon_rate",
    "strike_price",
    "accrued_interest",
})

DATE_FIELDS: frozenset[str] = frozenset({
    "trade_date",
    "settlement_date",
    "maturity_date",
    "value_date",
})


@dataclass(frozen=True)
class TrancheF1Result:
    """Precision, recall, and F1 for multi-tranche extraction."""

    precision: float
    recall: float
    f1: float
    true_positives: int
    predicted_count: int
    expected_count: int


@dataclass(frozen=True)
class ExtractionMetricsReport:
    """Aggregated extraction accuracy metrics across a dataset."""

    total_fields: int
    exact_matches: int
    critical_field_em: float
    numeric_total: int
    numeric_within_tolerance: int
    numeric_tolerance_rate: float
    per_field_em: dict[str, float] = field(default_factory=dict)
    tranche_f1: TrancheF1Result | None = None


def _parse_decimal(value: Any) -> Decimal | None:
    if value is None or isinstance(value, bool):
        return None
    if isinstance(value, Decimal):
        return value if value.is_finite() else None
    if isinstance(value, int):
        return Decimal(value)
    if isinstance(value, float):
        if not math.isfinite(value):
            return None
        return Decimal(str(value))
    cleaned = re.sub(r"(?i)\b(?:CHF|USD|EUR|GBP|JPY|SGD|HKD|AUD|CAD)\b|[$€£¥\s]", "", str(value).strip())
    if "," in cleaned and "." in cleaned:
        if cleaned.rfind(",") > cleaned.rfind("."):
            # European format: 1.234.567,89
            cleaned = cleaned.replace(".", "").replace(",", ".")
        else:
            # US/UK format: 1,234,567.89
            cleaned = cleaned.replace(",", "")
    elif "," in cleaned:
        parts = cleaned.split(",")
        if len(parts) == 2 and (len(parts[1]) in (1, 2, 4) or "e" in parts[1].lower()):
            cleaned = f"{parts[0]}.{parts[1]}"
        else:
            cleaned = cleaned.replace(",", "")
    elif cleaned.count(".") > 1:
        cleaned = cleaned.replace(".", "")
    if not cleaned:
        return None
    try:
        dec = Decimal(cleaned)
        return dec if dec.is_finite() else None
    except InvalidOperation:
        return None


def _normalize_date(value: Any) -> str:
    text = str(value).strip()
    for fmt in ("%Y-%m-%d", "%d/%m/%Y", "%m/%d/%Y", "%d-%b-%Y", "%d %b %Y", "%Y%m%d"):
        try:
            return datetime.strptime(text, fmt).strftime("%Y-%m-%d")
        except ValueError:
            continue
    return re.sub(r"\s+", " ", text).casefold()


def normalize_field_value(value: Any, field_name: str = "text") -> str:
    """Normalize a field value deterministically for Exact Match comparison."""
    if value is None:
        return ""
    if field_name in NUMERIC_FIELDS:
        dec = _parse_decimal(value)
        if dec is not None:
            # Normalize trailing zeros (e.g., 100.00 -> 100)
            normalized = dec.normalize()
            return format(normalized, "f") if "E" in str(normalized) else str(normalized)
    if field_name in DATE_FIELDS:
        return _normalize_date(value)
    text = re.sub(r"\s+", " ", str(value).strip())
    return text.casefold()


def is_exact_match(predicted: Any, expected: Any, field_name: str = "text") -> bool:
    """Return True if normalized predicted value equals normalized expected value."""
    return normalize_field_value(predicted, field_name) == normalize_field_value(expected, field_name)


def is_within_numeric_tolerance(
    predicted: Any,
    expected: Any,
    abs_tol: float = 0.01,
    rel_tol: float = 1e-4,
) -> bool:
    """Check whether two numeric values match within absolute or relative tolerance."""
    pred_dec = _parse_decimal(predicted)
    exp_dec = _parse_decimal(expected)
    if pred_dec is None or exp_dec is None:
        return False
    diff = abs(pred_dec - exp_dec)
    allowed = max(Decimal(str(abs_tol)), Decimal(str(rel_tol)) * abs(exp_dec))
    return diff <= allowed


def _tranche_signature(tranche: dict[str, Any], key_fields: Sequence[str]) -> tuple[str, ...]:
    return tuple(normalize_field_value(tranche.get(k), k) for k in key_fields)


def compute_tranche_f1(
    predicted_tranches: Sequence[dict[str, Any]],
    expected_tranches: Sequence[dict[str, Any]],
    key_fields: Sequence[str] = ("isin", "notional", "price"),
) -> TrancheF1Result:
    """Compute set-based Precision, Recall, and F1 over extracted trade tranches."""
    if not predicted_tranches and not expected_tranches:
        return TrancheF1Result(1.0, 1.0, 1.0, 0, 0, 0)

    pred_counts: dict[tuple[str, ...], int] = {}
    for item in predicted_tranches:
        sig = _tranche_signature(item, key_fields)
        pred_counts[sig] = pred_counts.get(sig, 0) + 1

    exp_counts: dict[tuple[str, ...], int] = {}
    for item in expected_tranches:
        sig = _tranche_signature(item, key_fields)
        exp_counts[sig] = exp_counts.get(sig, 0) + 1

    tp = sum(min(pred_counts.get(sig, 0), exp_cnt) for sig, exp_cnt in exp_counts.items())
    pred_total = len(predicted_tranches)
    exp_total = len(expected_tranches)

    precision = tp / pred_total if pred_total > 0 else 0.0
    recall = tp / exp_total if exp_total > 0 else 0.0
    f1 = (2 * precision * recall / (precision + recall)) if (precision + recall) > 0 else 0.0

    return TrancheF1Result(
        precision=precision,
        recall=recall,
        f1=f1,
        true_positives=tp,
        predicted_count=pred_total,
        expected_count=exp_total,
    )


def compute_critical_field_em(
    records: Iterable[dict[str, Any]],
    critical_fields: Sequence[str] = DEFAULT_CRITICAL_FIELDS,
    abs_tol: float = 0.01,
    rel_tol: float = 1e-4,
) -> ExtractionMetricsReport:
    """Compute Critical-Field Normalized EM, numeric tolerance rate, and Tranche F1.

    Each record is expected to contain ``predicted`` and ``expected`` dicts, and
    optionally ``predicted_tranches`` / ``expected_tranches``.
    """
    total_fields = 0
    exact_matches = 0
    numeric_total = 0
    numeric_within = 0
    field_totals: dict[str, int] = {}
    field_hits: dict[str, int] = {}
    all_pred_tranches: list[dict[str, Any]] = []
    all_exp_tranches: list[dict[str, Any]] = []
    has_tranches = False

    for rec in records:
        pred = rec.get("predicted", {})
        exp = rec.get("expected", {})
        for fname in critical_fields:
            if fname not in exp:
                continue
            total_fields += 1
            field_totals[fname] = field_totals.get(fname, 0) + 1
            matched = is_exact_match(pred.get(fname), exp.get(fname), fname)
            if matched:
                exact_matches += 1
                field_hits[fname] = field_hits.get(fname, 0) + 1

            if fname in NUMERIC_FIELDS:
                numeric_total += 1
                if is_within_numeric_tolerance(pred.get(fname), exp.get(fname), abs_tol, rel_tol):
                    numeric_within += 1

        if "expected_tranches" in rec or "predicted_tranches" in rec:
            has_tranches = True
            all_pred_tranches.extend(rec.get("predicted_tranches") or [])
            all_exp_tranches.extend(rec.get("expected_tranches") or [])

    per_field_em = {
        fname: field_hits.get(fname, 0) / cnt
        for fname, cnt in field_totals.items()
        if cnt > 0
    }
    tranche_res = compute_tranche_f1(all_pred_tranches, all_exp_tranches) if has_tranches else None

    return ExtractionMetricsReport(
        total_fields=total_fields,
        exact_matches=exact_matches,
        critical_field_em=(exact_matches / total_fields) if total_fields > 0 else 0.0,
        numeric_total=numeric_total,
        numeric_within_tolerance=numeric_within,
        numeric_tolerance_rate=(numeric_within / numeric_total) if numeric_total > 0 else 0.0,
        per_field_em=per_field_em,
        tranche_f1=tranche_res,
    )
