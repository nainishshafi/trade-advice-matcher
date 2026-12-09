"""Paired Counterparty Memory ablation evaluation (memory_lift_delta & auto-pause gate)."""

from __future__ import annotations

from dataclasses import dataclass
from typing import Any, Sequence

from evals.suites import pair_records


@dataclass(frozen=True)
class TemplateAblationResult:
    """Paired with- vs. without-Counterparty Memory metrics for one issuer_template_id."""

    issuer_template_id: str
    sample_count: int
    accuracy_without_memory: float
    accuracy_with_memory: float
    memory_lift_delta: float
    citation_fidelity_without_memory: float
    citation_fidelity_with_memory: float
    citation_fidelity_delta: float
    token_overhead_ratio: float
    tasks_ignoring_citation_auto_stage: int
    recommended_status: str  # "ACTIVE" | "PAUSED"
    pause_reason: str | None = None


@dataclass(frozen=True)
class MemoryAblationReport:
    """Overall and per-template Counterparty Memory ablation summary."""

    overall_lift_delta: float
    overall_token_overhead_ratio: float
    paused_templates: tuple[str, ...]
    per_template: dict[str, TemplateAblationResult]


def run_memory_ablation(
    without_memory_records: Sequence[dict[str, Any]],
    with_memory_records: Sequence[dict[str, Any]],
) -> MemoryAblationReport:
    """Compare paired runs with vs. without ``counterparty_memory_hint``.

    Per ARCHITECTURE.md §12.1, sets ``recommended_status = 'PAUSED'`` when
    ``memory_lift_delta < 0`` or ``tasks_ignoring_citation > 0`` on Auto-Stage.
    """
    pairs = pair_records(without_memory_records, with_memory_records)

    grouped: dict[str, list[tuple[dict[str, Any], dict[str, Any]]]] = {}
    for base, mem in pairs:
        tpl = str(mem.get("issuer_template_id") or base.get("issuer_template_id") or "UNKNOWN")
        grouped.setdefault(tpl, []).append((base, mem))

    per_template: dict[str, TemplateAblationResult] = {}
    paused: list[str] = []

    total_base_acc = 0
    total_mem_acc = 0
    total_base_tokens = 0
    total_mem_tokens = 0
    total_n = len(with_memory_records)

    for tpl, pairs in sorted(grouped.items()):
        n = len(pairs)
        base_acc = sum(1 for b, _ in pairs if b.get("passed")) / n
        mem_acc = sum(1 for _, m in pairs if m.get("passed")) / n
        lift = mem_acc - base_acc

        base_cit = sum(float(b.get("citation_fidelity", 1.0)) for b, _ in pairs) / n
        mem_cit = sum(float(m.get("citation_fidelity", 1.0)) for _, m in pairs) / n
        cit_delta = mem_cit - base_cit

        base_tok = sum(int(b.get("total_tokens", 0)) for b, _ in pairs)
        mem_tok = sum(int(m.get("total_tokens", 0)) for _, m in pairs)
        tok_overhead = ((mem_tok - base_tok) / base_tok) if base_tok > 0 else 0.0

        ignored_auto = sum(
            1
            for _, m in pairs
            if str(m.get("routing_decision", "")).upper() == "AUTO_STAGED"
            and bool(m.get("citation_ignored", False))
        )

        total_base_acc += sum(1 for b, _ in pairs if b.get("passed"))
        total_mem_acc += sum(1 for _, m in pairs if m.get("passed"))
        total_base_tokens += base_tok
        total_mem_tokens += mem_tok

        pause_reasons: list[str] = []
        if lift < 0.0:
            pause_reasons.append(f"negative memory_lift_delta ({lift:.4f})")
        if ignored_auto > 0:
            pause_reasons.append(f"tasks_ignoring_citation_auto_stage={ignored_auto}")

        status = "PAUSED" if pause_reasons else "ACTIVE"
        if status == "PAUSED":
            paused.append(tpl)

        per_template[tpl] = TemplateAblationResult(
            issuer_template_id=tpl,
            sample_count=n,
            accuracy_without_memory=base_acc,
            accuracy_with_memory=mem_acc,
            memory_lift_delta=lift,
            citation_fidelity_without_memory=base_cit,
            citation_fidelity_with_memory=mem_cit,
            citation_fidelity_delta=cit_delta,
            token_overhead_ratio=tok_overhead,
            tasks_ignoring_citation_auto_stage=ignored_auto,
            recommended_status=status,
            pause_reason="; ".join(pause_reasons) if pause_reasons else None,
        )

    overall_lift = ((total_mem_acc - total_base_acc) / total_n) if total_n > 0 else 0.0
    overall_tok = (
        ((total_mem_tokens - total_base_tokens) / total_base_tokens)
        if total_base_tokens > 0
        else 0.0
    )

    return MemoryAblationReport(
        overall_lift_delta=overall_lift,
        overall_token_overhead_ratio=overall_tok,
        paused_templates=tuple(paused),
        per_template=per_template,
    )
