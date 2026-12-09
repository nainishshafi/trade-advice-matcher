"""Evaluation suites and experiment orchestrators."""

from __future__ import annotations

from typing import Any, Sequence


def pair_records(
    left: Sequence[dict[str, Any]],
    right: Sequence[dict[str, Any]],
) -> list[tuple[dict[str, Any], dict[str, Any]]]:
    """Pair two record sequences by ``case_id`` when present, validating lengths and template IDs."""
    if len(left) != len(right):
        raise ValueError(
            f"Paired evaluation requires equal-length record sequences ({len(left)} != {len(right)})"
        )
    has_left_ids = any(rec.get("case_id") is not None for rec in left)
    has_right_ids = any(rec.get("case_id") is not None for rec in right)
    if has_left_ids or has_right_ids:
        left_by_id: dict[str, dict[str, Any]] = {}
        for rec in left:
            cid = rec.get("case_id")
            if cid is None:
                raise ValueError("Paired evaluation requires case_id on all records when case_id is used")
            cid_str = str(cid)
            if cid_str in left_by_id:
                raise ValueError(f"Duplicate case_id in baseline records: {cid_str}")
            left_by_id[cid_str] = rec

        right_ids: set[str] = set()
        for rec in right:
            cid = rec.get("case_id")
            if cid is None:
                raise ValueError("Paired evaluation requires case_id on all records when case_id is used")
            cid_str = str(cid)
            if cid_str in right_ids:
                raise ValueError(f"Duplicate case_id in candidate records: {cid_str}")
            right_ids.add(cid_str)

        if set(left_by_id) != right_ids:
            missing = sorted(set(left_by_id) - right_ids)
            extra = sorted(right_ids - set(left_by_id))
            raise ValueError(
                f"Mismatched case_id sets in paired records: missing={missing[:5]}, extra={extra[:5]}"
            )

        pairs = [(left_by_id[str(rec["case_id"])], rec) for rec in right]
    else:
        pairs = list(zip(left, right))

    for lhs, rhs in pairs:
        lhs_tpl = lhs.get("issuer_template_id")
        rhs_tpl = rhs.get("issuer_template_id")
        if lhs_tpl is not None and rhs_tpl is not None and str(lhs_tpl) != str(rhs_tpl):
            raise ValueError(
                f"Mismatched issuer_template_id in paired records: {lhs_tpl!r} vs {rhs_tpl!r}"
            )
    return pairs

