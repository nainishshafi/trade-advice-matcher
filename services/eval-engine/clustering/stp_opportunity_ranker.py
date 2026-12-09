"""STP-Opportunity Ranker: prioritizes failure clusters by Auto-Stage unlock ROI."""

from __future__ import annotations

from dataclasses import dataclass
from typing import TYPE_CHECKING, Sequence

if TYPE_CHECKING:
    from clustering.weekly_clustering_workflow import FailureCluster


@dataclass(frozen=True)
class STPOpportunity:
    """Ranked remediation opportunity by projected Auto-Stage rate lift and Maker hours saved."""

    rank: int
    issuer_template_id: str
    field_name: str
    root_cause_code: str
    weekly_failure_count: int
    projected_auto_stage_lift: float
    estimated_maker_hours_saved_per_week: float
    recommended_action: str


def rank_stp_opportunities(
    clusters: Sequence[FailureCluster],
    *,
    total_weekly_trades: int,
    avg_maker_minutes_per_exception: float = 6.0,
) -> list[STPOpportunity]:
    """Rank failure clusters by projected Auto-Stage rate lift and Maker hours saved/week."""
    if total_weekly_trades <= 0:
        raise ValueError("total_weekly_trades must be positive")
    if not clusters:
        return []

    scored: list[tuple[float, float, FailureCluster]] = []
    for cl in clusters:
        # Weight POST_BOOKING_BREAK & MAKER_EVALUATION_ERROR slightly higher for risk-adjusted ROI
        break_bonus = 1.0 + 0.25 * (
            cl.mistake_type_counts.get("POST_BOOKING_BREAK", 0) / max(1, cl.count)
        )
        lift = cl.count / total_weekly_trades
        hours_saved = (cl.count * avg_maker_minutes_per_exception) / 60.0
        priority_score = hours_saved * break_bonus
        scored.append((priority_score, lift, cl))

    scored.sort(key=lambda item: (-item[0], -item[2].count, item[2].issuer_template_id))

    opportunities: list[STPOpportunity] = []
    for idx, (_, lift, cl) in enumerate(scored, start=1):
        hours_saved = (cl.count * avg_maker_minutes_per_exception) / 60.0
        opportunities.append(
            STPOpportunity(
                rank=idx,
                issuer_template_id=cl.issuer_template_id,
                field_name=cl.field_name,
                root_cause_code=cl.root_cause_code,
                weekly_failure_count=cl.count,
                projected_auto_stage_lift=round(lift, 6),
                estimated_maker_hours_saved_per_week=round(hours_saved, 2),
                recommended_action=cl.recommended_action,
            )
        )
    return opportunities
