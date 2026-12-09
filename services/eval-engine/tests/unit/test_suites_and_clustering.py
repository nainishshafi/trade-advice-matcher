"""Unit tests for model Pareto, memory ablation, ROC sweep, and weekly clustering."""

import unittest
from datetime import datetime, timezone

from clustering.hard_negative_promoter import promote_hard_negatives
from clustering.weekly_clustering_workflow import FlowableWeeklyClusteringHandler
from evals.suites.memory_ablation import run_memory_ablation
from evals.suites.model_pareto import ModelEvalPoint, recommend_model_routing
from evals.suites.roc_threshold_sweep import sweep_confidence_thresholds


class TestSuitesAndClustering(unittest.TestCase):
    def test_model_pareto_routes_email_to_slm_and_pdf_to_vlm(self) -> None:
        points = [
            ModelEvalPoint("slm-8b", "v1", "SLM", "EMAIL_CLASSIFICATION", 0.985, 0.002, 1.5, 0.01),
            ModelEvalPoint("vlm-72b", "v1", "VLM", "EMAIL_CLASSIFICATION", 0.988, 0.045, 18.0, 0.02),
            ModelEvalPoint("vlm-72b", "v1", "VLM", "COMPLEX_PDF_EXTRACTION", 0.992, 0.040, 24.0, 0.02),
        ]
        recs = recommend_model_routing(points, min_accuracy=0.98, max_cost_usd=0.05)
        self.assertEqual(recs["EMAIL_CLASSIFICATION"].model_tier, "SLM")
        self.assertEqual(recs["COMPLEX_PDF_EXTRACTION"].model_tier, "VLM")

    def test_memory_ablation_pauses_negative_lift_or_ignored_citation(self) -> None:
        without_mem = [
            {"issuer_template_id": "TPL_BAD", "passed": True, "citation_fidelity": 1.0, "total_tokens": 100},
            {"issuer_template_id": "TPL_GOOD", "passed": False, "citation_fidelity": 0.9, "total_tokens": 100},
        ]
        with_mem = [
            {
                "issuer_template_id": "TPL_BAD",
                "passed": False,
                "citation_fidelity": 0.8,
                "total_tokens": 120,
                "routing_decision": "AUTO_STAGED",
                "citation_ignored": True,
            },
            {
                "issuer_template_id": "TPL_GOOD",
                "passed": True,
                "citation_fidelity": 1.0,
                "total_tokens": 110,
                "routing_decision": "AUTO_STAGED",
                "citation_ignored": False,
            },
        ]
        report = run_memory_ablation(without_mem, with_mem)
        self.assertEqual(report.per_template["TPL_BAD"].recommended_status, "PAUSED")
        self.assertEqual(report.per_template["TPL_GOOD"].recommended_status, "ACTIVE")
        self.assertIn("TPL_BAD", report.paused_templates)

    def test_roc_threshold_sweep_respects_false_auto_stage_bound(self) -> None:
        samples = [
            {"instrument_type": "STRUCTURED_NOTE", "field_name": "notional", "confidence": 0.82, "ground_truth_valid": False},
            {"instrument_type": "STRUCTURED_NOTE", "field_name": "notional", "confidence": 0.91, "ground_truth_valid": True},
            {"instrument_type": "STRUCTURED_NOTE", "field_name": "notional", "confidence": 0.96, "ground_truth_valid": True},
        ]
        ops = sweep_confidence_thresholds(samples, max_false_auto_stage_rate=0.001, step=0.01)
        self.assertEqual(len(ops), 1)
        self.assertGreater(ops[0].optimal_threshold, 0.82)
        self.assertLess(ops[0].false_auto_stage_rate, 0.001)

    def test_weekly_clustering_ranks_stp_and_filters_pii_from_hard_negatives(self) -> None:
        now = datetime(2026, 12, 9, 12, 0, tzinfo=timezone.utc)
        entries = [
            {
                "id": "m1",
                "mistake_type": "MAKER_EVALUATION_ERROR",
                "issuer_template_id": "JPM_NOTE",
                "field_name": "notional",
                "root_cause_code": "TEMPLATE_DRIFT",
                "anonymized_diff": {"orig": "100000", "fixed": "1000000"},
                "created_at": "2026-12-08T10:00:00Z",
            },
            {
                "id": "m2",
                "mistake_type": "POST_BOOKING_BREAK",
                "issuer_template_id": "JPM_NOTE",
                "field_name": "notional",
                "root_cause_code": "TEMPLATE_DRIFT",
                "anonymized_diff": {"iban": "DE89370400440532013000"},  # Unscrubbed PII!
                "created_at": "2026-12-07T10:00:00Z",
            },
        ]
        handler = FlowableWeeklyClusteringHandler()
        res = handler.handle_task(entries, total_weekly_trades=100, reference_time=now)
        self.assertEqual(res.total_entries_processed, 2)
        self.assertEqual(len(res.clusters), 1)
        self.assertEqual(res.stp_opportunities[0].weekly_failure_count, 2)
        self.assertEqual(len(res.hard_negative_promotion.promoted), 1)
        self.assertEqual(res.hard_negative_promotion.rejected_for_pii, ("HN-m2",))

    def test_sla_before_pareto_does_not_hide_compliant_model(self) -> None:
        points = [
            # Over-budget VLM dominates the SLM on accuracy/latency if not filtered by SLA first
            ModelEvalPoint("vlm-overbudget", "v1", "VLM", "EMAIL_CLASSIFICATION", 0.995, 0.20, 1.0, 0.01),
            ModelEvalPoint("slm-8b", "v1", "SLM", "EMAIL_CLASSIFICATION", 0.985, 0.002, 2.0, 0.01),
        ]
        recs = recommend_model_routing(points, min_accuracy=0.98, max_cost_usd=0.05)
        self.assertIn("EMAIL_CLASSIFICATION", recs)
        self.assertEqual(recs["EMAIL_CLASSIFICATION"].model_id, "slm-8b")

    def test_roc_sweep_empty_auto_stage_fails_closed_to_one(self) -> None:
        samples = [
            {"instrument_type": "STRUCTURED_NOTE", "field_name": "notional", "confidence": 0.40, "ground_truth_valid": False},
        ]
        ops = sweep_confidence_thresholds(samples, max_false_auto_stage_rate=0.001, step=0.05)
        self.assertEqual(ops[0].optimal_threshold, 1.0)

    def test_hard_negative_promoter_handles_none_id_and_json_string_diff(self) -> None:
        res = promote_hard_negatives([
            {
                "id": None,
                "mistake_type": "MAKER_EVALUATION_ERROR",
                "issuer_template_id": "JPM_NOTE",
                "field_name": "notional",
                "anonymized_diff": '{"orig": "100", "fixed": "200"}',
            }
        ])
        self.assertEqual(len(res.promoted), 1)
        self.assertEqual(res.promoted[0].case_id, "HN-0")
        self.assertEqual(res.promoted[0].anonymized_diff, {"orig": "100", "fixed": "200"})


if __name__ == "__main__":
    unittest.main()
