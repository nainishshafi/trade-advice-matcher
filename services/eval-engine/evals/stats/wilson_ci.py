"""95% Wilson Score Confidence Intervals stratified by issuer_template_id."""

from __future__ import annotations

import math
from dataclasses import dataclass
from statistics import NormalDist
from typing import Any, Iterable


@dataclass(frozen=True)
class WilsonCIResult:
    """Wilson Score confidence interval for a binomial proportion."""

    successes: int
    total: int
    proportion: float
    lower: float
    upper: float
    confidence: float


def wilson_score_interval(
    successes: int,
    total: int,
    confidence: float = 0.95,
) -> WilsonCIResult:
    """Compute the Wilson Score confidence interval for ``successes / total``.

    Handles edge cases (``total == 0``, ``successes == 0``, ``successes == total``)
    without collapsing to zero width.
    """
    if not (0.0 < confidence < 1.0):
        raise ValueError(f"confidence must be in (0, 1), got {confidence}")
    if total < 0 or successes < 0 or successes > total:
        raise ValueError(f"Invalid counts: successes={successes}, total={total}")
    if total == 0:
        return WilsonCIResult(
            successes=0,
            total=0,
            proportion=0.0,
            lower=0.0,
            upper=1.0,
            confidence=confidence,
        )

    z = NormalDist().inv_cdf(1.0 - (1.0 - confidence) / 2.0)
    z2 = z * z
    p_hat = successes / total
    denom = 1.0 + z2 / total
    center = (p_hat + z2 / (2.0 * total)) / denom
    half_width = (z * math.sqrt((p_hat * (1.0 - p_hat) + z2 / (4.0 * total)) / total)) / denom

    lower = max(0.0, center - half_width)
    upper = min(1.0, center + half_width)
    return WilsonCIResult(
        successes=successes,
        total=total,
        proportion=p_hat,
        lower=lower,
        upper=upper,
        confidence=confidence,
    )


def stratify_wilson_ci(
    records: Iterable[dict[str, Any]],
    group_key: str = "issuer_template_id",
    success_key: str = "passed",
    confidence: float = 0.95,
) -> dict[str, WilsonCIResult]:
    """Compute Wilson Score CIs stratified by ``issuer_template_id``."""
    counts: dict[str, list[int]] = {}
    for rec in records:
        group = str(rec.get(group_key) or "UNKNOWN")
        if group not in counts:
            counts[group] = [0, 0]
        counts[group][1] += 1
        if rec.get(success_key):
            counts[group][0] += 1

    return {
        group: wilson_score_interval(succ, tot, confidence=confidence)
        for group, (succ, tot) in sorted(counts.items())
    }


def detect_localized_template_regressions(
    baseline_stratified: dict[str, WilsonCIResult],
    candidate_stratified: dict[str, WilsonCIResult],
    min_drop: float = 0.02,
) -> list[str]:
    """Return list of issuer_template_id keys showing localized regression.

    A template regresses if its candidate proportion drops by more than ``min_drop``
    below baseline AND the candidate's upper Wilson CI falls below baseline's lower Wilson CI
    (or baseline proportion when sample size is large).
    """
    regressed: list[str] = []
    for template_id, base_ci in baseline_stratified.items():
        cand_ci = candidate_stratified.get(template_id)
        if cand_ci is None or cand_ci.total == 0 or base_ci.total == 0:
            continue
        drop = base_ci.proportion - cand_ci.proportion
        if drop > min_drop and cand_ci.upper < base_ci.lower:
            regressed.append(template_id)
    return regressed
