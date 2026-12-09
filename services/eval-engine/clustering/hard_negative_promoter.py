"""Hard-Negative Promoter: scrubs and promotes MAKER_EVALUATION_ERROR / POST_BOOKING_BREAK to Golden Set."""

from __future__ import annotations

import json
from dataclasses import dataclass
from typing import Any, Iterable

from evals.metrics.privacy_audit import scan_payload_for_pii

PROMOTABLE_MISTAKE_TYPES: frozenset[str] = frozenset({
    "MAKER_EVALUATION_ERROR",
    "POST_BOOKING_BREAK",
})


@dataclass(frozen=True)
class PromotedHardNegative:
    """PII-verified Golden Dataset candidate promoted from production mistakes."""

    case_id: str
    issuer_template_id: str
    field_name: str
    mistake_type: str
    root_cause_code: str
    anonymized_diff: dict[str, Any]
    slice_tag: str = "HARD_NEGATIVE"


@dataclass(frozen=True)
class PromotionResult:
    """Summary of hard-negative promotion and privacy rejections."""

    promoted: tuple[PromotedHardNegative, ...] = ()
    rejected_for_pii: tuple[str, ...] = ()
    skipped_duplicates: int = 0
    total_candidates_inspected: int = 0


def promote_hard_negatives(
    entries: Iterable[dict[str, Any]],
    *,
    existing_ids: set[str] | None = None,
) -> PromotionResult:
    """Filter promotable mistake entries, enforce 0.0% PII gate, and format Golden Set records."""
    seen_ids = set(existing_ids or set())
    promoted: list[PromotedHardNegative] = []
    rejected_for_pii: list[str] = []
    skipped_duplicates = 0
    inspected = 0

    for idx, entry in enumerate(entries):
        mtype = str(entry.get("mistake_type", "")).upper()
        root_cause = str(entry.get("root_cause_code", "")).upper()
        if mtype not in PROMOTABLE_MISTAKE_TYPES and root_cause != "BAD_CITATION":
            continue

        inspected += 1
        raw_id = entry.get("id")
        case_id = f"HN-{raw_id if raw_id is not None else idx}"
        if case_id in seen_ids:
            skipped_duplicates += 1
            continue

        raw_diff = entry.get("anonymized_diff")
        if isinstance(raw_diff, str):
            try:
                parsed_diff = json.loads(raw_diff)
                diff = parsed_diff if isinstance(parsed_diff, dict) else {"value": parsed_diff}
            except json.JSONDecodeError:
                diff = {"raw_text": raw_diff}
        elif isinstance(raw_diff, dict):
            diff = dict(raw_diff)
        else:
            diff = {}

        tpl_id = str(entry.get("issuer_template_id") or "UNKNOWN")
        fname = str(entry.get("field_name") or "UNKNOWN")
        resolved_mtype = mtype or "BAD_CITATION"
        rc_code = str(entry.get("root_cause_code") or "UNCLASSIFIED")

        candidate_payload = {
            "case_id": case_id,
            "issuer_template_id": tpl_id,
            "field_name": fname,
            "mistake_type": resolved_mtype,
            "root_cause_code": rc_code,
            "anonymized_diff": diff,
        }
        findings = scan_payload_for_pii(candidate_payload, prefix=case_id)
        if findings:
            rejected_for_pii.append(case_id)
            continue

        seen_ids.add(case_id)
        promoted.append(
            PromotedHardNegative(
                case_id=case_id,
                issuer_template_id=tpl_id,
                field_name=fname,
                mistake_type=resolved_mtype,
                root_cause_code=rc_code,
                anonymized_diff=diff,
            )
        )

    return PromotionResult(
        promoted=tuple(promoted),
        rejected_for_pii=tuple(rejected_for_pii),
        skipped_duplicates=skipped_duplicates,
        total_candidates_inspected=inspected,
    )
