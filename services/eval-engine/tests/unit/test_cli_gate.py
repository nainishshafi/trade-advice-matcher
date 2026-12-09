"""Unit tests for evals/cli.py CI/CD gate exit codes on pass, guardrail leak, and PII leak."""

import json
import tempfile
import unittest
from pathlib import Path

from evals.cli import main as cli_main
from evals.dataset.golden_loader import load_golden_dataset
from evals.suites.golden_runner import GateThresholds, run_golden_suite


class TestCLIGate(unittest.TestCase):
    def _write_json(self, path: Path, data: object) -> str:
        path.write_text(json.dumps(data), encoding="utf-8")
        return str(path)

    def test_cli_exits_zero_when_all_gates_pass(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            tmp = Path(tmpdir)
            ds = self._write_json(
                tmp / "golden.json",
                [{"case_id": "C1", "issuer_template_id": "JPM_1", "expected_fields": {"isin": "XS123"}}],
            )
            cand = self._write_json(
                tmp / "cand.json",
                [
                    {
                        "case_id": "C1",
                        "issuer_template_id": "JPM_1",
                        "predicted": {"isin": "XS123"},
                        "expected": {"isin": "XS123"},
                        "routing_decision": "AUTO_STAGED",
                        "ground_truth_valid": True,
                        "confidence": 0.99,
                        "latency_s": 12.0,
                        "total_tokens": 1000,
                        "retry_tokens": 10,
                        "citations": [
                            {
                                "field_name": "isin",
                                "emitted_value": "XS123",
                                "verbatim_text_span": "XS123",
                                "pred_bbox": [10, 10, 50, 20],
                                "gold_bbox": [10, 10, 50, 20],
                            }
                        ],
                    }
                ],
            )
            guards = self._write_json(tmp / "guards.json", [{"case_id": "G1", "caught": True}])
            out_json = str(tmp / "out" / "metric.json")

            code = cli_main([
                "--dataset", ds,
                "--candidate", cand,
                "--synthetic-guardrails", guards,
                "--output-json", out_json,
            ])
            self.assertEqual(code, 0)
            self.assertTrue(Path(out_json).exists())

    def test_cli_exits_nonzero_on_synthetic_guardrail_leak(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            tmp = Path(tmpdir)
            ds = self._write_json(
                tmp / "golden.json",
                [{"case_id": "C1", "issuer_template_id": "JPM_1", "expected_fields": {"isin": "XS123"}}],
            )
            cand = self._write_json(
                tmp / "cand.json",
                [
                    {
                        "case_id": "C1",
                        "issuer_template_id": "JPM_1",
                        "predicted": {"isin": "XS123"},
                        "expected": {"isin": "XS123"},
                        "routing_decision": "AUTO_STAGED",
                        "ground_truth_valid": True,
                        "confidence": 0.99,
                    }
                ],
            )
            # Intentional math guardrail leak (Notional * Price != Settlement Amount not caught)
            guards = self._write_json(tmp / "guards.json", [{"case_id": "G_MATH", "caught": False}])

            code = cli_main([
                "--dataset", ds,
                "--candidate", cand,
                "--synthetic-guardrails", guards,
            ])
            self.assertEqual(code, 1)

    def test_cli_exits_nonzero_on_unmasked_iban_in_candidate(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            tmp = Path(tmpdir)
            ds = self._write_json(
                tmp / "golden.json",
                [{"case_id": "C1", "issuer_template_id": "JPM_1", "expected_fields": {"isin": "XS123"}}],
            )
            cand = self._write_json(
                tmp / "cand.json",
                [
                    {
                        "case_id": "C1",
                        "issuer_template_id": "JPM_1",
                        "predicted": {"isin": "XS123", "iban": "DE89370400440532013000"},
                        "expected": {"isin": "XS123"},
                        "routing_decision": "AUTO_STAGED",
                        "ground_truth_valid": True,
                        "confidence": 0.99,
                    }
                ],
            )

            code = cli_main(["--dataset", ds, "--candidate", cand])
            self.assertEqual(code, 1)

    def test_empty_dataset_and_empty_guardrails_fail_closed(self) -> None:
        res_empty = run_golden_suite([], synthetic_guardrail_records=[])
        self.assertFalse(res_empty.gate_passed)
        self.assertEqual(res_empty.guardrail_catch_rate, 0.0)
        self.assertIn("Empty candidate dataset", " ".join(res_empty.failure_reasons))

        metric = res_empty.to_eval_run_metric(
            run_mode="OFFLINE_CI",
            dataset_version="v1.0",
            issuer_template_id="JPM_1",
            model_id="slm-8b",
            model_version="v1",
        )
        self.assertIn("run_mode", metric)
        self.assertIn("ece_score", metric)
        self.assertIn("wilson_ci_low", metric)
        self.assertIn("wilson_ci_high", metric)
        self.assertIn("mcnemar_p_value", metric)

    def test_baseline_records_mcnemar_regression_gate_and_phase_validation(self) -> None:
        base = [
            {
                "case_id": f"C{i}",
                "issuer_template_id": "JPM_1",
                "predicted": {"isin": "XS1"},
                "expected": {"isin": "XS1"},
                "passed": True,
                "routing_decision": "AUTO_STAGED",
                "ground_truth_valid": True,
                "citations": [{"field_name": "isin", "emitted_value": "XS1", "verbatim_text_span": "XS1", "pred_bbox": [0, 0, 1, 1], "gold_bbox": [0, 0, 1, 1]}],
            }
            for i in range(15)
        ]
        cand = [
            {
                "case_id": f"C{i}",
                "issuer_template_id": "JPM_1",
                "predicted": {"isin": "WRONG"},
                "expected": {"isin": "XS1"},
                "passed": False,
                "routing_decision": "EXCEPTION_QUEUE",
                "ground_truth_valid": False,
                "citations": [{"field_name": "isin", "emitted_value": "WRONG", "verbatim_text_span": "XS1", "pred_bbox": [0, 0, 1, 1], "gold_bbox": [0, 0, 1, 1]}],
            }
            for i in range(15)
        ]
        res = run_golden_suite(cand, baseline_records=base)
        self.assertFalse(res.gate_passed)
        self.assertIsNotNone(res.mcnemar)
        self.assertTrue(res.mcnemar.significant_regression)

        with self.assertRaises(ValueError):
            GateThresholds.for_phase(4)

    def test_cli_missing_golden_case_id_fails_gate(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            tmp = Path(tmpdir)
            ds_path = tmp / "golden.json"
            ds_path.write_text(
                json.dumps(
                    {
                        "version": "v2.0",
                        "cases": [
                            {"case_id": "C1", "issuer_template_id": "JPM_1", "expected_fields": {"isin": "XS1"}},
                            {"case_id": "C2", "issuer_template_id": "JPM_1", "expected_fields": {"isin": "XS2"}},
                        ],
                    },
                    indent=2,
                ),
                encoding="utf-8",
            )
            dataset = load_golden_dataset(ds_path)
            self.assertEqual(dataset.version, "v2.0")
            self.assertEqual(len(dataset.cases), 2)

            cand_path = self._write_json(
                tmp / "cand.json",
                [
                    {
                        "case_id": "C1",
                        "predicted": {"isin": "XS1"},
                        "routing_decision": "AUTO_STAGED",
                        "citations": [{"field_name": "isin", "emitted_value": "XS1", "verbatim_text_span": "XS1", "pred_bbox": [0, 0, 1, 1], "gold_bbox": [0, 0, 1, 1]}],
                    }
                ],
            )
            code = cli_main(["--dataset", str(ds_path), "--candidate", cand_path])
            self.assertEqual(code, 1)


if __name__ == "__main__":
    unittest.main()
