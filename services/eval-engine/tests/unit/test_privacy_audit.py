"""Unit tests for 0.0% residual PII privacy audit and Golden Dataset loader."""

import json
import tempfile
import unittest
from pathlib import Path

from evals.dataset.golden_loader import GoldenDatasetPrivacyError, load_golden_dataset
from evals.metrics.privacy_audit import run_privacy_audit


class TestPrivacyAudit(unittest.TestCase):
    def test_clean_masked_tokens_pass_zero_pii_gate(self) -> None:
        records = [
            {"client_name": "<CLIENT_NAME_1>", "iban": "<IBAN_1>", "isin": "CH0123456789"},
            {"notes": "Trade executed on 2026-12-09 for <PORTFOLIO_1>"},
        ]
        report = run_privacy_audit(records)
        self.assertTrue(report.passed)
        self.assertEqual(report.residual_pii_rate, 0.0)
        self.assertEqual(report.leaked_records, 0)

    def test_unmasked_iban_and_email_fail_hard_block(self) -> None:
        # Valid German IBAN DE89370400440532013000
        records = [
            {"client_name": "<CLIENT_NAME_1>", "settlement_iban": "DE89370400440532013000"},
            {"contact": "rm.advisor@privatebank.ch"},
        ]
        report = run_privacy_audit(records)
        self.assertFalse(report.passed)
        self.assertEqual(report.leaked_records, 2)
        self.assertEqual(report.residual_pii_rate, 1.0)
        categories = {f.category for f in report.findings}
        self.assertIn("IBAN", categories)
        self.assertIn("EMAIL", categories)

    def test_golden_loader_blocks_unscrubbed_fixture(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            fpath = Path(tmpdir) / "golden_bad.json"
            fpath.write_text(
                json.dumps([
                    {
                        "case_id": "CASE-1",
                        "issuer_template_id": "JPM_1",
                        "expected_fields": {"iban": "DE89370400440532013000"},
                    }
                ]),
                encoding="utf-8",
            )
            with self.assertRaises(GoldenDatasetPrivacyError):
                load_golden_dataset(fpath, verify_pii=True)

    def test_pretty_printed_json_loading_and_pii_edge_cases(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            fpath = Path(tmpdir) / "golden_pretty.json"
            fpath.write_text(
                json.dumps(
                    {
                        "version": "v1.2",
                        "cases": [
                            {
                                "case_id": "CASE-1",
                                "issuer_template_id": "JPM_1",
                                "expected_fields": {"notional": "1000000.00"},
                            }
                        ],
                    },
                    indent=2,
                ),
                encoding="utf-8",
            )
            ds = load_golden_dataset(fpath, verify_pii=True)
            self.assertEqual(ds.version, "v1.2")
            self.assertEqual(len(ds.cases), 1)

        clean_notional = run_privacy_audit([{"notional": "1000000.00", "raw_int": "100000000"}])
        self.assertTrue(clean_notional.passed)

        spaced_iban_and_acc = run_privacy_audit([
            {"iban": "DE89 3704 0044 0532 0130 00"},
            {"acct": "ACC-99881"},
        ])
        self.assertFalse(spaced_iban_and_acc.passed)
        self.assertEqual(spaced_iban_and_acc.leaked_records, 2)


if __name__ == "__main__":
    unittest.main()
