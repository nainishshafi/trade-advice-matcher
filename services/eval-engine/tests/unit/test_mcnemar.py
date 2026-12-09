"""Unit tests for McNemar's paired exact and asymptotic tests."""

import unittest

from evals.stats.mcnemar import mcnemar_test


class TestMcNemar(unittest.TestCase):
    def test_identical_outcomes_give_p_one(self) -> None:
        res = mcnemar_test([True, False, True], [True, False, True])
        self.assertEqual(res.p_value, 1.0)
        self.assertFalse(res.significant_improvement)
        self.assertFalse(res.significant_regression)

    def test_exact_binomial_significant_improvement(self) -> None:
        # n_01 = 10, n_10 = 0 -> exact two-sided p = 2 * (0.5^10) = 2/1024 = 0.001953125
        base = [False] * 10 + [True] * 20
        cand = [True] * 10 + [True] * 20
        res = mcnemar_test(base, cand, alpha=0.05)
        self.assertEqual(res.method, "exact_binomial")
        self.assertEqual(res.n_01, 10)
        self.assertEqual(res.n_10, 0)
        self.assertAlmostEqual(res.p_value, 2.0 / 1024.0, places=6)
        self.assertTrue(res.significant_improvement)
        self.assertFalse(res.significant_regression)

    def test_asymptotic_chi2_significant_regression(self) -> None:
        # n_01 = 5, n_10 = 30 -> discordant = 35 >= 25
        base = [False] * 5 + [True] * 30 + [True] * 65
        cand = [True] * 5 + [False] * 30 + [True] * 65
        res = mcnemar_test(base, cand, alpha=0.05, continuity_correction=True)
        self.assertEqual(res.method, "asymptotic_chi2")
        # (|5 - 30| - 1)^2 / 35 = 576 / 35 = 16.45714
        self.assertAlmostEqual(res.statistic, 576.0 / 35.0, places=4)
        self.assertLess(res.p_value, 0.001)
        self.assertTrue(res.significant_regression)
        self.assertFalse(res.significant_improvement)


if __name__ == "__main__":
    unittest.main()
