"""McNemar's paired statistical test (exact binomial and asymptotic chi-square)."""

from __future__ import annotations

import math
from dataclasses import dataclass
from typing import Sequence


@dataclass(frozen=True)
class McNemarResult:
    """Result of McNemar's paired test comparing baseline vs. candidate."""

    n_00: int  # Both baseline and candidate wrong
    n_01: int  # Baseline wrong, candidate right (candidate wins)
    n_10: int  # Baseline right, candidate wrong (baseline wins)
    n_11: int  # Both baseline and candidate right
    statistic: float
    p_value: float
    method: str  # "exact_binomial" | "asymptotic_chi2"
    alpha: float
    significant_improvement: bool
    significant_regression: bool


def mcnemar_test(
    baseline_correct: Sequence[bool],
    candidate_correct: Sequence[bool],
    alpha: float = 0.05,
    continuity_correction: bool = True,
    exact_threshold: int = 25,
) -> McNemarResult:
    """Run McNemar's paired test on aligned boolean outcomes.

    Uses the exact two-sided binomial test when discordant pairs ``n_01 + n_10 < exact_threshold``
    and the asymptotic chi-square test (df=1) otherwise.
    """
    if len(baseline_correct) != len(candidate_correct):
        raise ValueError("baseline_correct and candidate_correct must have the same length")

    n_00 = n_01 = n_10 = n_11 = 0
    for base_ok, cand_ok in zip(baseline_correct, candidate_correct):
        b_ok = bool(base_ok)
        c_ok = bool(cand_ok)
        if not b_ok and not c_ok:
            n_00 += 1
        elif not b_ok and c_ok:
            n_01 += 1
        elif b_ok and not c_ok:
            n_10 += 1
        else:
            n_11 += 1

    n_disc = n_01 + n_10
    if n_disc == 0:
        return McNemarResult(
            n_00=n_00,
            n_01=n_01,
            n_10=n_10,
            n_11=n_11,
            statistic=0.0,
            p_value=1.0,
            method="exact_binomial",
            alpha=alpha,
            significant_improvement=False,
            significant_regression=False,
        )

    if n_disc < exact_threshold:
        k_min = min(n_01, n_10)
        # Exact two-sided binomial p-value under p = 0.5
        tail_prob = sum(math.comb(n_disc, k) for k in range(k_min + 1)) * (0.5 ** n_disc)
        p_value = min(1.0, 2.0 * tail_prob)
        statistic = float(k_min)
        method = "exact_binomial"
    else:
        diff = abs(n_01 - n_10)
        if continuity_correction:
            numerator = max(0.0, diff - 1.0) ** 2
        else:
            numerator = float(diff ** 2)
        statistic = numerator / n_disc
        # Survival function for chi-square(df=1): P(X >= x) = erfc(sqrt(x / 2))
        p_value = math.erfc(math.sqrt(statistic / 2.0))
        method = "asymptotic_chi2"

    is_sig = p_value < alpha
    return McNemarResult(
        n_00=n_00,
        n_01=n_01,
        n_10=n_10,
        n_11=n_11,
        statistic=statistic,
        p_value=p_value,
        method=method,
        alpha=alpha,
        significant_improvement=(is_sig and n_01 > n_10),
        significant_regression=(is_sig and n_10 > n_01),
    )
