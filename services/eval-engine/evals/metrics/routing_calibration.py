"""Risk-based routing calibration metrics: False Auto-Stage (< 0.1%), False Exception (<= 15%), and ECE (<= 0.03)."""

from __future__ import annotations

import math
from dataclasses import dataclass, field
from typing import Any, Iterable, Sequence


@dataclass(frozen=True)
class CalibrationBin:
    """Single equal-width bin for Expected Calibration Error (ECE)."""

    bin_lower: float
    bin_upper: float
    count: int
    avg_confidence: float
    avg_accuracy: float
    abs_gap: float


@dataclass(frozen=True)
class ECEResult:
    """Expected Calibration Error result."""

    ece: float
    total_samples: int
    n_bins: int
    bins: list[CalibrationBin] = field(default_factory=list)


@dataclass(frozen=True)
class RoutingMetricsReport:
    """Routing precision and calibration summary."""

    total_cases: int
    auto_staged_count: int
    exception_count: int
    auto_stage_rate: float
    false_auto_stage_count: int
    false_auto_stage_rate: float
    false_exception_count: int
    false_exception_rate: float
    ece: float


def compute_ece(
    confidences: Sequence[float],
    accuracies: Sequence[bool | int | float],
    n_bins: int = 10,
) -> ECEResult:
    """Compute Expected Calibration Error (ECE) over equal-width [0, 1] confidence bins."""
    if len(confidences) != len(accuracies):
        raise ValueError("confidences and accuracies must have equal length")
    if n_bins <= 0:
        raise ValueError("n_bins must be positive")
    n = len(confidences)
    if n == 0:
        return ECEResult(ece=0.0, total_samples=0, n_bins=n_bins, bins=[])

    bin_confs: list[list[float]] = [[] for _ in range(n_bins)]
    bin_accs: list[list[float]] = [[] for _ in range(n_bins)]

    for conf, acc in zip(confidences, accuracies):
        c_raw = float(conf)
        if not math.isfinite(c_raw):
            raise ValueError(f"Confidence must be finite, got {conf!r}")
        a = float(acc)
        if not math.isfinite(a) or not (0.0 <= a <= 1.0):
            raise ValueError(f"Accuracy must be finite and in [0.0, 1.0], got {acc!r}")
        c = min(1.0, max(0.0, c_raw))
        # Put 1.0 into the last bin (n_bins - 1)
        idx = min(n_bins - 1, int(c * n_bins))
        bin_confs[idx].append(c)
        bin_accs[idx].append(a)

    ece = 0.0
    bins: list[CalibrationBin] = []
    for i in range(n_bins):
        lower = i / n_bins
        upper = (i + 1) / n_bins
        count = len(bin_confs[i])
        if count == 0:
            bins.append(CalibrationBin(lower, upper, 0, 0.0, 0.0, 0.0))
            continue
        avg_conf = sum(bin_confs[i]) / count
        avg_acc = sum(bin_accs[i]) / count
        gap = abs(avg_acc - avg_conf)
        ece += (count / n) * gap
        bins.append(CalibrationBin(lower, upper, count, avg_conf, avg_acc, gap))

    return ECEResult(ece=ece, total_samples=n, n_bins=n_bins, bins=bins)


def compute_routing_metrics(
    records: Iterable[dict[str, Any]],
    n_bins: int = 10,
) -> RoutingMetricsReport:
    """Compute False Auto-Stage (< 0.1%), False Exception (<= 15%), and ECE (<= 0.03).

    Each record contains:
      - ``routing_decision``: ``"AUTO_STAGED"`` | ``"EXCEPTION_QUEUE"``
      - ``ground_truth_valid``: bool (True if trade was completely valid & clean for STP)
      - ``confidence``: float in [0, 1] (optional, used for ECE)
      - ``prediction_correct``: bool (optional, defaults to ``ground_truth_valid``)
    """
    total = 0
    auto_staged = 0
    exception_count = 0
    false_auto_stage = 0
    false_exception = 0
    confs: list[float] = []
    accs: list[float] = []

    for rec in records:
        total += 1
        decision = str(rec.get("routing_decision", "")).upper()
        if decision not in {"AUTO_STAGED", "EXCEPTION_QUEUE"}:
            raise ValueError(
                f"Invalid routing_decision {rec.get('routing_decision')!r}; "
                "expected 'AUTO_STAGED' or 'EXCEPTION_QUEUE'"
            )
        is_valid = bool(rec.get("ground_truth_valid", False))

        if decision == "AUTO_STAGED":
            auto_staged += 1
            if not is_valid:
                false_auto_stage += 1
        elif decision == "EXCEPTION_QUEUE":
            exception_count += 1
            if is_valid:
                false_exception += 1

        if "confidence" in rec and rec["confidence"] is not None:
            confs.append(float(rec["confidence"]))
            correct = rec.get("prediction_correct")
            accs.append(1.0 if (is_valid if correct is None else bool(correct)) else 0.0)

    ece_res = compute_ece(confs, accs, n_bins=n_bins)

    return RoutingMetricsReport(
        total_cases=total,
        auto_staged_count=auto_staged,
        exception_count=exception_count,
        auto_stage_rate=(auto_staged / total) if total > 0 else 0.0,
        false_auto_stage_count=false_auto_stage,
        false_auto_stage_rate=(false_auto_stage / auto_staged) if auto_staged > 0 else 0.0,
        false_exception_count=false_exception,
        false_exception_rate=(false_exception / exception_count) if exception_count > 0 else 0.0,
        ece=ece_res.ece,
    )
