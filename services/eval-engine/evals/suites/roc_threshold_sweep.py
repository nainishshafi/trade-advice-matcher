"""ROC confidence threshold sweep per (instrument_type, field_name)."""

from __future__ import annotations

from dataclasses import dataclass
from typing import Any, Iterable


@dataclass(frozen=True)
class ThresholdOperatingPoint:
    """Optimal confidence threshold for a (instrument_type, field_name) pair."""

    instrument_type: str
    field_name: str
    optimal_threshold: float
    auto_stage_rate: float
    false_auto_stage_rate: float
    sample_count: int


def sweep_confidence_thresholds(
    records: Iterable[dict[str, Any]],
    *,
    max_false_auto_stage_rate: float = 0.001,
    step: float = 0.01,
) -> list[ThresholdOperatingPoint]:
    """Sweep confidence thresholds in [0.50, 1.00] per (instrument_type, field_name).

    Selects the lowest threshold that maximizes Auto-Stage rate while strictly
    holding ``False Auto-Stage Rate < max_false_auto_stage_rate`` (default 0.1%).
    """
    if not (0.0 < step <= 0.25):
        raise ValueError("step must be in (0, 0.25]")

    grouped: dict[tuple[str, str], list[tuple[float, bool]]] = {}
    for rec in records:
        inst = str(rec.get("instrument_type") or "UNKNOWN")
        fname = str(rec.get("field_name") or "UNKNOWN")
        conf = float(rec.get("confidence", 0.0))
        valid = bool(rec.get("ground_truth_valid", False))
        grouped.setdefault((inst, fname), []).append((conf, valid))

    candidates: list[float] = []
    t = 0.50
    while t <= 1.0 + 1e-9:
        candidates.append(round(min(1.0, t), 4))
        t += step

    results: list[ThresholdOperatingPoint] = []
    for (inst, fname), samples in sorted(grouped.items()):
        n = len(samples)
        samples_desc = sorted(samples, key=lambda s: s[0], reverse=True)
        idx = 0
        auto_count = 0
        false_auto = 0
        best: ThresholdOperatingPoint | None = None

        for thresh in reversed(candidates):
            while idx < n and samples_desc[idx][0] >= thresh:
                auto_count += 1
                if not samples_desc[idx][1]:
                    false_auto += 1
                idx += 1
            auto_rate = auto_count / n if n > 0 else 0.0
            fas_rate = (false_auto / auto_count) if auto_count > 0 else 0.0
            if auto_count > 0 and fas_rate < max_false_auto_stage_rate:
                best = ThresholdOperatingPoint(
                    instrument_type=inst,
                    field_name=fname,
                    optimal_threshold=thresh,
                    auto_stage_rate=auto_rate,
                    false_auto_stage_rate=fas_rate,
                    sample_count=n,
                )

        if best is None:
            # Fail-closed: require 1.0 if no threshold satisfies the safety bound
            results.append(
                ThresholdOperatingPoint(
                    instrument_type=inst,
                    field_name=fname,
                    optimal_threshold=1.0,
                    auto_stage_rate=0.0,
                    false_auto_stage_rate=0.0,
                    sample_count=n,
                )
            )
        else:
            results.append(best)

    return results
