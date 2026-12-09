"""Unit tests for extraction metrics (EM, numeric tolerance, Tranche F1) and email judge."""

import unittest

from evals.metrics.email_judge import evaluate_email_batch, normalized_levenshtein_distance, score_email_rubric
from evals.metrics.extraction_metrics import compute_critical_field_em, compute_tranche_f1, is_exact_match


class TestExtractionAndEmail(unittest.TestCase):
    def test_critical_field_em_normalizes_numbers_and_dates(self) -> None:
        records = [
            {
                "predicted": {
                    "isin": " xs1234567890 ",
                    "notional": "1,000,000.00",
                    "price": "99.50",
                    "trade_date": "09/12/2026",
                },
                "expected": {
                    "isin": "XS1234567890",
                    "notional": 1000000,
                    "price": 99.5,
                    "trade_date": "2026-12-09",
                },
            }
        ]
        report = compute_critical_field_em(records, critical_fields=("isin", "notional", "price", "trade_date"))
        self.assertEqual(report.critical_field_em, 1.0)
        self.assertEqual(report.numeric_tolerance_rate, 1.0)

    def test_tranche_f1(self) -> None:
        pred = [
            {"isin": "XS111", "notional": "500000", "price": "100"},
            {"isin": "XS222", "notional": "250000", "price": "99.5"},
        ]
        exp = [
            {"isin": "XS111", "notional": "500000", "price": "100"},
            {"isin": "XS333", "notional": "100000", "price": "101"},
        ]
        res = compute_tranche_f1(pred, exp)
        self.assertEqual(res.true_positives, 1)
        self.assertAlmostEqual(res.f1, 0.5)

    def test_email_judge_rubric_and_edit_distance(self) -> None:
        draft = (
            "Dear Operations Team, please verify Notional and Settlement Amount "
            "on Term Sheet page 2 section 4, as they differ from the blotter."
        )
        final = (
            "Dear Operations Team, please verify Notional and Settlement Amount "
            "on Term Sheet page 2 section 4, as they differ from our blotter."
        )
        res = score_email_rubric(draft, ["Notional", "Settlement Amount"], final_maker_email=final)
        self.assertGreaterEqual(res.rubric_score, 4.5)
        self.assertTrue(res.passed_rubric)
        self.assertLessEqual(res.normalized_edit_distance, 0.20)
        self.assertTrue(res.passed_edit_distance)
        self.assertAlmostEqual(normalized_levenshtein_distance("abc", "abc"), 0.0)

    def test_european_decimals_scientific_notation_and_non_finite_rejection(self) -> None:
        self.assertTrue(is_exact_match("EUR 1.234,56", "1234.56", "notional"))
        self.assertTrue(is_exact_match("CHF 100,50", 100.5, "price"))
        self.assertTrue(is_exact_match("1.5E6", "1500000", "notional"))
        self.assertTrue(is_exact_match("1,5e6", 1500000, "notional"))
        self.assertFalse(is_exact_match(float("nan"), 100.0, "price"))
        self.assertFalse(is_exact_match(float("inf"), 100.0, "price"))

    def test_email_judge_blocks_pii_and_forwards_llm_judge(self) -> None:
        res = score_email_rubric(
            "Dear Team, please check page 2 section 1 for DE89370400440532013000.",
            [],
            llm_judge_fn=lambda _txt, _disc: 5.0,
            min_score=3.0,
        )
        self.assertFalse(res.passed_rubric)

        batch_empty = evaluate_email_batch([])
        self.assertEqual(batch_empty.total_emails, 0)
        self.assertEqual(batch_empty.pass_rate, 0.0)

        batch = evaluate_email_batch(
            [{"draft_email": "Dear Team, please check Notional on page 2 section 4 of Term Sheet."}],
            llm_judge_fn=lambda _txt, _disc: 5.0,
        )
        self.assertEqual(batch.total_emails, 1)
        self.assertGreaterEqual(batch.mean_rubric_score, 4.5)


if __name__ == "__main__":
    unittest.main()
