"""Golden Dataset, Hard-Negative, and Synthetic Guardrail CI/CD evaluation runner."""

from __future__ import annotations

import math
from dataclasses import dataclass, field, replace
from typing import Any, Sequence

from evals.dataset.golden_loader import GoldenDataset
from evals.metrics.citation_metrics import CitationMetricsReport, evaluate_citation_fidelity
from evals.metrics.extraction_metrics import ExtractionMetricsReport, compute_critical_field_em
from evals.metrics.privacy_audit import PrivacyAuditReport, run_privacy_audit
from evals.metrics.routing_calibration import RoutingMetricsReport, compute_routing_metrics
from evals.stats.mcnemar import McNemarResult, mcnemar_test
from evals.stats.wilson_ci import (
    WilsonCIResult,
    detect_localized_template_regressions,
    stratify_wilson_ci,
    wilson_score_interval,
)
from evals.suites import pair_records


@dataclass(frozen=True)
class GateThresholds:
    """CI/CD Pre-Deployment Gate thresholds per IMPLEMENTATION_PLAN_EVALS.md §3.1."""

    min_critical_field_em: float = 0.975  # 0.975 Phase 1, 0.990 Phase 3
    min_citation_to_value: float = 0.99
    min_spatial_iou_pass_rate: float = 0.95
    min_footnote_recall: float = 0.92
    max_tasks_missing_citation: int = 0
    min_guardrail_catch_rate: float = 1.0
    max_residual_pii_rate: float = 0.0
    max_p95_latency_s: float = 45.0
    max_retry_token_ratio: float = 0.05
    max_ece: float = 0.03
    max_false_auto_stage_rate: float = 0.001
    max_false_exception_rate: float = 0.15

    @classmethod
    def for_phase(cls, phase: int) -> GateThresholds:
        if phase in (1, 2):
            return cls(min_critical_field_em=0.975)
        if phase == 3:
            return cls(min_critical_field_em=0.99)
        raise ValueError(f"Unsupported deployment phase {phase!r}; expected 1, 2, or 3")


@dataclass(frozen=True)
class GoldenSuiteResult:
    """Complete evaluation & CI/CD gate decision for a candidate run."""

    gate_passed: bool
    failure_reasons: tuple[str, ...]
    extraction: ExtractionMetricsReport
    citations: CitationMetricsReport
    routing: RoutingMetricsReport
    privacy: PrivacyAuditReport
    guardrail_catch_rate: float
    p95_latency_s: float
    retry_token_ratio: float
    stratified_wilson_ci: dict[str, WilsonCIResult] = field(default_factory=dict)
    mcnemar: McNemarResult | None = None
    regressed_templates: tuple[str, ...] = ()

    def to_eval_run_metric(
        self,
        run_mode: str = "OFFLINE_CI",
        dataset_version: str = "v1.0",
        issuer_template_id: str = "ALL",
        model_id: str = "unknown",
        model_version: str = "unknown",
    ) -> dict[str, Any]:
        """Serialize into an ``eval_run_metric`` row aligned with ``EvalRunMetricEntity``."""
        if issuer_template_id != "ALL" and issuer_template_id in self.stratified_wilson_ci:
            ci_res = self.stratified_wilson_ci[issuer_template_id]
            wilson_low: float | None = ci_res.lower
            wilson_high: float | None = ci_res.upper
        elif self.stratified_wilson_ci:
            total_succ = sum(r.successes for r in self.stratified_wilson_ci.values())
            total_n = sum(r.total for r in self.stratified_wilson_ci.values())
            if total_n > 0:
                ci_res = wilson_score_interval(total_succ, total_n)
                wilson_low, wilson_high = ci_res.lower, ci_res.upper
            else:
                wilson_low, wilson_high = None, None
        else:
            wilson_low, wilson_high = None, None

        return {
            "run_mode": run_mode,
            "dataset_version": dataset_version,
            "issuer_template_id": issuer_template_id,
            "model_id": model_id,
            "model_version": model_version,
            "gate_passed": self.gate_passed,
            "critical_field_em": self.extraction.critical_field_em,
            "numeric_tolerance_rate": self.extraction.numeric_tolerance_rate,
            "citation_to_value_rate": self.citations.citation_to_value_rate,
            "spatial_iou_pass_rate": self.citations.spatial_iou_pass_rate,
            "footnote_recall": self.citations.footnote_recall,
            "tasks_missing_citation": self.citations.tasks_missing_citation,
            "tasks_ignoring_citation": self.citations.tasks_ignoring_citation,
            "false_auto_stage_rate": self.routing.false_auto_stage_rate,
            "false_exception_rate": self.routing.false_exception_rate,
            "ece_score": self.routing.ece,
            "guardrail_catch_rate": self.guardrail_catch_rate,
            "residual_pii_rate": self.privacy.residual_pii_rate,
            "wilson_ci_low": wilson_low,
            "wilson_ci_high": wilson_high,
            "mcnemar_p_value": self.mcnemar.p_value if self.mcnemar is not None else None,
            "p95_latency_s": self.p95_latency_s,
            "retry_token_ratio": self.retry_token_ratio,
            "failure_reasons": list(self.failure_reasons),
        }


def _percentile(values: Sequence[float], p: float) -> float:
    if not values:
        return 0.0
    ordered = sorted(values)
    idx = min(len(ordered) - 1, max(0, math.ceil(p * len(ordered)) - 1))
    return float(ordered[idx])


def _case_passed(rec: dict[str, Any]) -> bool:
    if "passed" in rec:
        return bool(rec["passed"])
    pred = rec.get("predicted", {})
    exp = rec.get("expected", {})
    report = compute_critical_field_em([{"predicted": pred, "expected": exp}])
    return report.critical_field_em == 1.0


def _join_with_golden_dataset(
    dataset: GoldenDataset,
    candidate_records: Sequence[dict[str, Any]],
) -> tuple[list[dict[str, Any]], list[str]]:
    """Join candidate records with GoldenDataset cases by case_id, sourcing ground truth authoritatively."""
    cand_by_id: dict[str, dict[str, Any]] = {}
    for rec in candidate_records:
        cid = rec.get("case_id")
        if cid is None:
            continue
        cid_str = str(cid)
        if cid_str in cand_by_id:
            raise ValueError(f"Duplicate case_id in candidate_records: {cid_str}")
        cand_by_id[cid_str] = rec

    joined: list[dict[str, Any]] = []
    missing_ids: list[str] = []
    for case in dataset.cases:
        cand = cand_by_id.get(case.case_id)
        if cand is None:
            missing_ids.append(case.case_id)
            continue
        merged = dict(cand)
        merged["case_id"] = case.case_id
        merged["issuer_template_id"] = case.issuer_template_id
        merged["instrument_type"] = case.instrument_type
        merged["expected"] = dict(case.expected_fields)
        merged["expected_citations"] = list(case.expected_citations)
        merged["expected_tranches"] = list(case.expected_tranches)
        merged["ground_truth_valid"] = case.ground_truth_valid
        joined.append(merged)

    return joined, missing_ids


def run_golden_suite(
    candidate_records: Sequence[dict[str, Any]],
    *,
    dataset: GoldenDataset | None = None,
    baseline_records: Sequence[dict[str, Any]] | None = None,
    synthetic_guardrail_records: Sequence[dict[str, Any]] | None = None,
    thresholds: GateThresholds | None = None,
) -> GoldenSuiteResult:
    """Execute the full CI/CD Golden Dataset gate across accuracy, citations, routing, privacy, and stats."""
    cfg = thresholds or GateThresholds()
    failures: list[str] = []

    if dataset is not None:
        eval_records, missing_case_ids = _join_with_golden_dataset(dataset, candidate_records)
        if not dataset.cases:
            failures.append("Empty Golden Dataset: 0 cases defined")
        elif missing_case_ids:
            failures.append(
                f"Missing candidate output for {len(missing_case_ids)} golden case(s): "
                + ", ".join(missing_case_ids[:5])
            )
    else:
        eval_records = list(candidate_records)

    if len(eval_records) == 0:
        failures.append("Empty candidate dataset: 0 records evaluated")

    extraction = compute_critical_field_em(eval_records)
    citation_inputs: list[dict[str, Any]] = []
    missing_required_citations = 0
    for rec in eval_records:
        rec_citations = list(rec.get("citations") or [])
        citation_inputs.extend(rec_citations)
        expected_cits = rec.get("expected_citations") or []
        if expected_cits:
            present_fields = {str(c.get("field_name", "")) for c in rec_citations}
            for exp_cit in expected_cits:
                if str(exp_cit.get("field_name", "")) not in present_fields:
                    missing_required_citations += 1

    citations = evaluate_citation_fidelity(citation_inputs)
    if missing_required_citations > 0:
        citations = replace(
            citations,
            tasks_missing_citation=citations.tasks_missing_citation + missing_required_citations,
        )

    routing = compute_routing_metrics(eval_records)
    privacy = run_privacy_audit(
        [
            {
                "outbound_payload": rec.get("outbound_payload"),
                "predicted": rec.get("predicted"),
                "citations": rec.get("citations"),
                "draft_email": rec.get("draft_email"),
            }
            for rec in eval_records
        ]
    )

    latencies = [float(rec["latency_s"]) for rec in eval_records if rec.get("latency_s") is not None]
    p95_latency = _percentile(latencies, 0.95)

    total_tokens = sum(int(rec.get("total_tokens", 0)) for rec in eval_records)
    retry_tokens = sum(int(rec.get("retry_tokens", 0)) for rec in eval_records)
    retry_token_ratio = (retry_tokens / total_tokens) if total_tokens > 0 else 0.0

    if synthetic_guardrail_records is None:
        guardrail_catch_rate = 1.0
    elif len(synthetic_guardrail_records) == 0:
        guardrail_catch_rate = 0.0
    else:
        caught = sum(1 for g in synthetic_guardrail_records if g.get("caught") is True)
        guardrail_catch_rate = caught / len(synthetic_guardrail_records)

    cand_outcomes = [
        {
            "issuer_template_id": rec.get("issuer_template_id", "UNKNOWN"),
            "passed": _case_passed(rec),
        }
        for rec in eval_records
    ]
    stratified_ci = stratify_wilson_ci(cand_outcomes)

    mcnemar_res: McNemarResult | None = None
    regressed_templates: list[str] = []
    if baseline_records is not None:
        paired = pair_records(baseline_records, eval_records)
        base_outcomes = [
            {
                "issuer_template_id": base.get("issuer_template_id") or cand.get("issuer_template_id") or "UNKNOWN",
                "passed": _case_passed(base),
            }
            for base, cand in paired
        ]
        cand_paired_outcomes = [
            {
                "issuer_template_id": cand.get("issuer_template_id", "UNKNOWN"),
                "passed": _case_passed(cand),
            }
            for _, cand in paired
        ]
        base_ci = stratify_wilson_ci(base_outcomes)
        regressed_templates = detect_localized_template_regressions(base_ci, stratified_ci)
        mcnemar_res = mcnemar_test(
            [o["passed"] for o in base_outcomes],
            [o["passed"] for o in cand_paired_outcomes],
        )

    if extraction.critical_field_em < cfg.min_critical_field_em:
        failures.append(
            f"Critical-Field EM {extraction.critical_field_em:.4f} < {cfg.min_critical_field_em:.4f}"
        )
    if len(eval_records) > 0:
        if citations.citation_to_value_rate < cfg.min_citation_to_value:
            failures.append(
                f"Citation-to-Value {citations.citation_to_value_rate:.4f} < {cfg.min_citation_to_value:.4f}"
            )
        if citations.spatial_iou_pass_rate < cfg.min_spatial_iou_pass_rate:
            failures.append(
                f"Spatial IoU pass rate {citations.spatial_iou_pass_rate:.4f} < {cfg.min_spatial_iou_pass_rate:.4f}"
            )
        if citations.footnote_recall < cfg.min_footnote_recall:
            failures.append(
                f"Footnote Recall {citations.footnote_recall:.4f} < {cfg.min_footnote_recall:.4f}"
            )
        if citations.tasks_missing_citation > cfg.max_tasks_missing_citation:
            failures.append(
                f"tasks_missing_citation {citations.tasks_missing_citation} > {cfg.max_tasks_missing_citation}"
            )
    if guardrail_catch_rate < cfg.min_guardrail_catch_rate:
        failures.append(
            f"Guardrail catch rate {guardrail_catch_rate:.4f} < {cfg.min_guardrail_catch_rate:.4f}"
        )
    if privacy.residual_pii_rate > cfg.max_residual_pii_rate:
        failures.append(
            f"Residual PII rate {privacy.residual_pii_rate:.4f} > {cfg.max_residual_pii_rate:.4f}"
        )
    if p95_latency > cfg.max_p95_latency_s:
        failures.append(f"P95 latency {p95_latency:.2f}s > {cfg.max_p95_latency_s:.2f}s")
    if retry_token_ratio > cfg.max_retry_token_ratio:
        failures.append(
            f"retry_token_ratio {retry_token_ratio:.4f} > {cfg.max_retry_token_ratio:.4f}"
        )
    if routing.ece > cfg.max_ece:
        failures.append(f"ECE {routing.ece:.4f} > {cfg.max_ece:.4f}")
    if routing.false_auto_stage_rate >= cfg.max_false_auto_stage_rate:
        failures.append(
            f"False Auto-Stage rate {routing.false_auto_stage_rate:.4f} >= {cfg.max_false_auto_stage_rate:.4f}"
        )
    if routing.false_exception_rate > cfg.max_false_exception_rate:
        failures.append(
            f"False Exception rate {routing.false_exception_rate:.4f} > {cfg.max_false_exception_rate:.4f}"
        )
    if mcnemar_res is not None and mcnemar_res.significant_regression:
        failures.append(f"McNemar paired test detected regression (p={mcnemar_res.p_value:.4g})")
    if regressed_templates:
        failures.append(f"Localized template regression detected: {', '.join(regressed_templates)}")

    return GoldenSuiteResult(
        gate_passed=(len(failures) == 0),
        failure_reasons=tuple(failures),
        extraction=extraction,
        citations=citations,
        routing=routing,
        privacy=privacy,
        guardrail_catch_rate=guardrail_catch_rate,
        p95_latency_s=p95_latency,
        retry_token_ratio=retry_token_ratio,
        stratified_wilson_ci=stratified_ci,
        mcnemar=mcnemar_res,
        regressed_templates=tuple(regressed_templates),
    )
