"""Flowable 7-day timer handler for clustering mistake_ledger_entry records."""

from __future__ import annotations

from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
from typing import Any, Iterable

from clustering.hard_negative_promoter import PromotionResult, promote_hard_negatives
from clustering.stp_opportunity_ranker import STPOpportunity, rank_stp_opportunities

TRACKED_MISTAKE_TYPES: frozenset[str] = frozenset({
    "AGENT_EXTRACTION_ERROR",
    "MAKER_EVALUATION_ERROR",
    "POST_BOOKING_BREAK",
})


@dataclass(frozen=True)
class FailureCluster:
    """Aggregated failure cluster keyed by (issuer_template_id, field_name, root_cause_code)."""

    issuer_template_id: str
    field_name: str
    root_cause_code: str
    count: int
    mistake_type_counts: dict[str, int]
    sample_entry_ids: tuple[str, ...] = ()
    recommended_action: str = "REVIEW_TEMPLATE_MAPPING"


@dataclass(frozen=True)
class WeeklyClusteringResult:
    """Output of the 7-day weekly failure clustering workflow."""

    window_start: datetime
    window_end: datetime
    total_entries_processed: int
    clusters: tuple[FailureCluster, ...]
    stp_opportunities: tuple[STPOpportunity, ...] = ()
    hard_negative_promotion: PromotionResult | None = None


def _parse_ts(value: Any) -> datetime | None:
    if value is None:
        return None
    if isinstance(value, datetime):
        return value if value.tzinfo else value.replace(tzinfo=timezone.utc)
    text = str(value).strip()
    if not text:
        return None
    if text.endswith("Z"):
        text = text[:-1] + "+00:00"
    try:
        dt = datetime.fromisoformat(text)
    except ValueError:
        return None
    return dt if dt.tzinfo else dt.replace(tzinfo=timezone.utc)


def _filter_entries_in_window(
    entries: Iterable[dict[str, Any]],
    start_ts: datetime,
    end_ts: datetime,
) -> list[dict[str, Any]]:
    """Return entries whose created_at falls within [start_ts, end_ts], skipping malformed timestamps."""
    filtered: list[dict[str, Any]] = []
    for entry in entries:
        created_raw = entry.get("created_at")
        if created_raw is not None:
            created_at = _parse_ts(created_raw)
            if created_at is None or not (start_ts <= created_at <= end_ts):
                continue
        filtered.append(entry)
    return filtered


def _recommend_action(root_cause_code: str, mistake_type_counts: dict[str, int]) -> str:
    code = root_cause_code.upper()
    if "CITATION" in code:
        return "TIGHTEN_CITATION_AND_BBOX_PROMPT"
    if "TEMPLATE" in code or "DRIFT" in code:
        return "UPDATE_ISSUER_TEMPLATE_PROFILE"
    if mistake_type_counts.get("MAKER_EVALUATION_ERROR", 0) > 0:
        return "ADD_INLINE_MAKER_WARNING_AND_CHECKLIST"
    return "ADD_COUNTERPARTY_MEMORY_HINT"


def cluster_mistake_ledger(
    entries: Iterable[dict[str, Any]],
    *,
    window_days: int = 7,
    reference_time: datetime | None = None,
) -> tuple[datetime, datetime, int, list[FailureCluster]]:
    """Aggregate 7-day mistake_ledger_entry records by (issuer_template_id, field_name, root_cause_code)."""
    end_ts = reference_time or datetime.now(timezone.utc)
    if end_ts.tzinfo is None:
        end_ts = end_ts.replace(tzinfo=timezone.utc)
    start_ts = end_ts - timedelta(days=window_days)

    buckets: dict[tuple[str, str, str], dict[str, Any]] = {}
    processed = 0

    for entry in _filter_entries_in_window(entries, start_ts, end_ts):
        mtype = str(entry.get("mistake_type", "")).upper()
        if mtype not in TRACKED_MISTAKE_TYPES:
            continue

        processed += 1
        key = (
            str(entry.get("issuer_template_id") or "UNKNOWN"),
            str(entry.get("field_name") or "UNKNOWN"),
            str(entry.get("root_cause_code") or "UNCLASSIFIED"),
        )
        bucket = buckets.setdefault(key, {"count": 0, "types": {}, "ids": []})
        bucket["count"] += 1
        bucket["types"][mtype] = bucket["types"].get(mtype, 0) + 1
        if entry.get("id") is not None and len(bucket["ids"]) < 5:
            bucket["ids"].append(str(entry["id"]))

    clusters = [
        FailureCluster(
            issuer_template_id=tpl,
            field_name=fname,
            root_cause_code=rc,
            count=data["count"],
            mistake_type_counts=dict(data["types"]),
            sample_entry_ids=tuple(data["ids"]),
            recommended_action=_recommend_action(rc, data["types"]),
        )
        for (tpl, fname, rc), data in buckets.items()
    ]
    clusters.sort(key=lambda c: (-c.count, c.issuer_template_id, c.field_name))
    return start_ts, end_ts, processed, clusters


class FlowableWeeklyClusteringHandler:
    """Flowable External Worker handler for the 7-day ``weekly-failure-clustering`` timer job."""

    def handle_task(
        self,
        entries: Iterable[dict[str, Any]],
        *,
        total_weekly_trades: int = 1000,
        existing_golden_ids: set[str] | None = None,
        reference_time: datetime | None = None,
    ) -> WeeklyClusteringResult:
        entry_list = list(entries)
        start_ts, end_ts, processed, clusters = cluster_mistake_ledger(
            entry_list, window_days=7, reference_time=reference_time
        )
        window_entries = _filter_entries_in_window(entry_list, start_ts, end_ts)
        opportunities = rank_stp_opportunities(clusters, total_weekly_trades=total_weekly_trades)
        promotion = promote_hard_negatives(window_entries, existing_ids=existing_golden_ids)
        return WeeklyClusteringResult(
            window_start=start_ts,
            window_end=end_ts,
            total_entries_processed=processed,
            clusters=tuple(clusters),
            stp_opportunities=tuple(opportunities),
            hard_negative_promotion=promotion,
        )
