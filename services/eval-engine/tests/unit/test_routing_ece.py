"""Unit tests for ECE binning and risk-based routing calibration."""

import unittest

from evals.metrics.routing_calibration import compute_ece, compute_routing_metrics


class TestRoutingECE(unittest.TestCase):
    def test_perfectly_calibrated_bins_have_zero_ece(self) -> None:
        # 10 samples at 0.85 confidence with 8/10? Let's use 0.80 confidence and 4/5 = 0.80 accuracy
        confs = [0.8] * 5 + [0.2] * 5
        accs = [1, 1, 1, 1, 0, 1, 0, 0, 0, 0]
        res = compute_ece(confs, accs, n_bins=10)
        self.assertAlmostEqual(res.ece, 0.0, places=6)

    def test_miscalibrated_confidence_produces_expected_ece(self) -> None:
        # All 4 samples at 0.95 confidence, only 2 correct (acc=0.50) -> ECE = |0.50 - 0.95| = 0.45
        res = compute_ece([0.95, 0.95, 0.95, 0.95], [1, 1, 0, 0], n_bins=10)
        self.assertAlmostEqual(res.ece, 0.45, places=6)

    def test_routing_metrics_false_auto_stage_and_false_exception(self) -> None:
        records = [
            {"routing_decision": "AUTO_STAGED", "ground_truth_valid": True, "confidence": 0.99},
            {"routing_decision": "AUTO_STAGED", "ground_truth_valid": False, "confidence": 0.99},
            {"routing_decision": "EXCEPTION_QUEUE", "ground_truth_valid": True, "confidence": 0.70},
            {"routing_decision": "EXCEPTION_QUEUE", "ground_truth_valid": False, "confidence": 0.30},
        ]
        report = compute_routing_metrics(records)
        self.assertEqual(report.false_auto_stage_count, 1)
        self.assertAlmostEqual(report.false_auto_stage_rate, 0.5)
        self.assertEqual(report.false_exception_count, 1)
        self.assertAlmostEqual(report.false_exception_rate, 0.5)


if __name__ == "__main__":
    unittest.main()
