"""Unit tests for Wilson Score Confidence Intervals and template stratification."""

import unittest

from evals.stats.wilson_ci import (
    detect_localized_template_regressions,
    stratify_wilson_ci,
    wilson_score_interval,
)


class TestWilsonCI(unittest.TestCase):
    def test_zero_total_returns_full_unit_interval(self) -> None:
        res = wilson_score_interval(0, 0)
        self.assertEqual(res.lower, 0.0)
        self.assertEqual(res.upper, 1.0)
        self.assertEqual(res.proportion, 0.0)

    def test_all_successes_small_n_has_non_zero_width(self) -> None:
        # 5/5 should NOT collapse to [1.0, 1.0]
        res = wilson_score_interval(5, 5, confidence=0.95)
        self.assertEqual(res.proportion, 1.0)
        self.assertGreater(res.lower, 0.50)
        self.assertLess(res.lower, 0.65)
        self.assertEqual(res.upper, 1.0)

    def test_known_binomial_proportion(self) -> None:
        # 80/100 at 95% CI: Wilson lower ~ 0.711, upper ~ 0.867
        res = wilson_score_interval(80, 100, confidence=0.95)
        self.assertAlmostEqual(res.proportion, 0.80, places=4)
        self.assertAlmostEqual(res.lower, 0.7112, places=3)
        self.assertAlmostEqual(res.upper, 0.8670, places=3)

    def test_stratification_and_localized_regression_detection(self) -> None:
        base_records = [
            {"issuer_template_id": "JPM_EQ_NOTE", "passed": True} for _ in range(50)
        ] + [{"issuer_template_id": "UBS_FX_OPT", "passed": True} for _ in range(50)]

        cand_records = (
            [{"issuer_template_id": "JPM_EQ_NOTE", "passed": True} for _ in range(50)]
            + [{"issuer_template_id": "UBS_FX_OPT", "passed": True} for _ in range(30)]
            + [{"issuer_template_id": "UBS_FX_OPT", "passed": False} for _ in range(20)]
        )

        base_ci = stratify_wilson_ci(base_records)
        cand_ci = stratify_wilson_ci(cand_records)
        regressed = detect_localized_template_regressions(base_ci, cand_ci)
        self.assertEqual(regressed, ["UBS_FX_OPT"])


if __name__ == "__main__":
    unittest.main()
