"""Multi-model Pareto benchmarking (SLM vs. VLM accuracy / cost / P95 latency)."""

from __future__ import annotations

from dataclasses import dataclass
from typing import Sequence


@dataclass(frozen=True)
class ModelEvalPoint:
    """Evaluated operating point for a model/task configuration."""

    model_id: str
    model_version: str
    model_tier: str  # "SLM" | "VLM"
    task_type: str  # "EMAIL_CLASSIFICATION" | "COMPLEX_PDF_EXTRACTION"
    accuracy: float
    cost_usd_per_trade: float
    p95_latency_s: float
    retry_token_ratio: float


def _dominates(a: ModelEvalPoint, b: ModelEvalPoint) -> bool:
    """Return True if point ``a`` Pareto-dominates ``b`` (higher acc, lower cost, lower latency)."""
    no_worse = (
        a.accuracy >= b.accuracy
        and a.cost_usd_per_trade <= b.cost_usd_per_trade
        and a.p95_latency_s <= b.p95_latency_s
    )
    strictly_better = (
        a.accuracy > b.accuracy
        or a.cost_usd_per_trade < b.cost_usd_per_trade
        or a.p95_latency_s < b.p95_latency_s
    )
    return no_worse and strictly_better


def compute_pareto_frontier(points: Sequence[ModelEvalPoint]) -> list[ModelEvalPoint]:
    """Return the non-dominated Pareto frontier sorted by descending accuracy."""
    frontier: list[ModelEvalPoint] = []
    for cand in points:
        if not any(_dominates(other, cand) for other in points if other is not cand):
            frontier.append(cand)
    return sorted(frontier, key=lambda p: (-p.accuracy, p.cost_usd_per_trade, p.p95_latency_s))


def recommend_model_routing(
    points: Sequence[ModelEvalPoint],
    *,
    min_accuracy: float = 0.975,
    max_cost_usd: float = 0.05,
    max_p95_latency_s: float = 45.0,
    max_retry_token_ratio: float = 0.05,
) -> dict[str, ModelEvalPoint]:
    """Select the lowest-cost SLA-compliant Pareto model per task_type.

    Encourages routing lightweight email classification to the local SLM while
    reserving the VLM for complex scanned documents (FR-5.5).
    """
    by_task: dict[str, list[ModelEvalPoint]] = {}
    for pt in points:
        by_task.setdefault(pt.task_type, []).append(pt)

    recommendations: dict[str, ModelEvalPoint] = {}
    for task_type, task_points in by_task.items():
        sla_compliant = [
            pt
            for pt in task_points
            if pt.accuracy >= min_accuracy
            and pt.cost_usd_per_trade <= max_cost_usd
            and pt.p95_latency_s <= max_p95_latency_s
            and pt.retry_token_ratio <= max_retry_token_ratio
        ]
        frontier = compute_pareto_frontier(sla_compliant)
        if frontier:
            recommendations[task_type] = min(
                frontier, key=lambda p: (p.cost_usd_per_trade, p.p95_latency_s, -p.accuracy)
            )
    return recommendations
