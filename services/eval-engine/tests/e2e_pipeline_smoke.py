"""End-to-End Pipeline Smoke Test (Offline SQLite + AI Workers + Eval Gate).

Loads the mock trade dataset into an in-memory SQLite database, runs:
1. Pre-LLM PII detection, tokenization, and Fail-Closed Verifier gate
2. Unmasked PII abort path -> EXCEPTION_QUEUE
3. Domain-constrained discrepancy email policy validation
4. 4-eyes CHECK constraint verification (blocking SYSTEM as Checker & self-approval)
5. Eval-Engine privacy audit + Wilson CI + Golden Gate evaluation
"""

from __future__ import annotations

import sqlite3
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(ROOT / "services" / "ai-workers"))
sys.path.insert(0, str(ROOT / "services" / "eval-engine"))

from app.activities.email_draft_activity import EmailDraftActivity, FieldDiscrepancy  # noqa: E402
from app.privacy.detectors import ClientRMDirectory, PIIDetector  # noqa: E402
from app.privacy.fail_closed_verifier import FailClosedAbortError, FailClosedVerifier  # noqa: E402
from app.privacy.token_vault import InMemoryTokenVault, VaultCipher  # noqa: E402
from evals.metrics.privacy_audit import run_privacy_audit  # noqa: E402
from evals.stats.wilson_ci import stratify_wilson_ci  # noqa: E402
from evals.suites.golden_runner import run_golden_suite  # noqa: E402


class TestEndToEndTradePipeline(unittest.TestCase):
    def setUp(self) -> None:
        self.conn = sqlite3.connect(":memory:")
        self.conn.execute(
            """
            CREATE TABLE trade_case (
                id TEXT PRIMARY KEY,
                instrument_type TEXT NOT NULL,
                issuer_template_id TEXT NOT NULL,
                status TEXT NOT NULL,
                maker_id TEXT,
                checker_id TEXT,
                CONSTRAINT chk_four_eyes_separation CHECK (
                    checker_id IS NULL OR (
                        UPPER(TRIM(checker_id)) <> 'SYSTEM'
                        AND (maker_id IS NULL OR UPPER(TRIM(checker_id)) <> UPPER(TRIM(maker_id)))
                    )
                )
            )
            """
        )
        self.conn.executemany(
            "INSERT INTO trade_case VALUES (?, ?, ?, ?, ?, ?)",
            [
                ("case-001", "STRUCTURED_NOTE", "UBS_AUTOCALL_V3", "AUTO_STAGED", "SYSTEM", None),
                ("case-002", "OTC_DERIVATIVE", "JPM_FX_TARF_V2", "MAKER_STAGED", "maker-bob", None),
            ],
        )

    def tearDown(self) -> None:
        self.conn.close()

    def test_e2e_pii_masking_four_eyes_email_and_eval_gate(self) -> None:
        # 1. Pre-LLM PII Detection + Token Vault + Fail-Closed Verifier
        directory = ClientRMDirectory(client_names=["Alice Tan"], rm_names=["Bob Lim"], client_accounts=["ACC-99881"])
        detector = PIIDetector(directory=directory)
        vault = InMemoryTokenVault(cipher=VaultCipher(b"test-ephemeral-vault-key-32bytes"))
        verifier = FailClosedVerifier(secondary_detector=detector, timeout_seconds=1.0)

        raw_advice = (
            "Client Alice Tan (Account ACC-99881, IBAN CH9300762011623852957) "
            "executed 1,000,000 USD Autocallable Note ISIN XS2598741234 via RM Bob Lim."
        )
        matches = detector.detect(raw_advice)
        masked_text, _ = vault.tokenize("case-001", raw_advice, matches)

        # Clean masked text passes Fail-Closed Gate
        verification = verifier.verify_or_abort(masked_text)
        self.assertTrue(verification.passed)
        self.assertEqual(len(verification.residual_matches), 0)

        # Unmasked text aborts Fail-Closed Gate
        with self.assertRaises(FailClosedAbortError):
            verifier.verify_or_abort(raw_advice)

        # 2. Discrepancy Email Draft passes domain-constrained policy (no URLs, no PII)
        draft = EmailDraftActivity().execute(
            trade_case_id="case-001",
            trade_reference_id="ORD-9001",
            recipient_role="BROKER",
            discrepancies=[
                FieldDiscrepancy(
                    field_name="settlement_amount",
                    expected_value="1,000,000.00 USD",
                    observed_value="995,000.00 USD",
                    page_number=2,
                    section_ref="Settlement Summary",
                )
            ],
        )
        self.assertTrue(draft.policy_checks_passed)
        self.assertFalse(draft.auto_send_allowed)

        # 3. 4-Eyes DB Constraint Enforcement
        # SYSTEM cannot approve as Checker
        with self.assertRaises(sqlite3.IntegrityError):
            self.conn.execute("UPDATE trade_case SET checker_id = 'SYSTEM' WHERE id = 'case-002'")
        # Self-approval blocked
        with self.assertRaises(sqlite3.IntegrityError):
            self.conn.execute("UPDATE trade_case SET checker_id = 'maker-bob' WHERE id = 'case-002'")
        # Independent Checker succeeds for both Agent-as-Maker (SYSTEM) and human Maker
        self.conn.execute("UPDATE trade_case SET status = 'CHECKER_RELEASED', checker_id = 'checker-alice' WHERE id = 'case-001'")
        self.conn.execute("UPDATE trade_case SET status = 'CHECKER_RELEASED', checker_id = 'checker-alice' WHERE id = 'case-002'")

        # 4. Eval-Engine Privacy Audit + Wilson CI + Golden Gate
        privacy_report = run_privacy_audit([{"trade_case_id": "case-001", "masked_text": masked_text}])
        self.assertEqual(privacy_report.residual_pii_rate, 0.0)

        wilson = stratify_wilson_ci(
            [
                {"issuer_template_id": "UBS_AUTOCALL_V3", "passed": True},
                {"issuer_template_id": "JPM_FX_TARF_V2", "passed": True},
            ]
        )
        self.assertIn("UBS_AUTOCALL_V3", wilson)

        gate = run_golden_suite(
            candidate_records=[
                {
                    "case_id": "case-001",
                    "issuer_template_id": "UBS_AUTOCALL_V3",
                    "predicted": {"isin": "XS2598741234", "notional": "1000000.00"},
                    "expected": {"isin": "XS2598741234", "notional": "1000000.00"},
                    "citations": [
                        {
                            "field_name": "isin",
                            "pred_bbox": [0.1, 0.2, 0.3, 0.25],
                            "gold_bbox": [0.1, 0.2, 0.3, 0.25],
                            "verbatim_text_span": "XS2598741234",
                            "emitted_value": "XS2598741234",
                            "citation_ignored": False,
                        }
                    ],
                    "confidence": 0.99,
                    "prediction_correct": True,
                    "routing_decision": "AUTO_STAGED",
                    "ground_truth_valid": True,
                    "latency_s": 14.2,
                }
            ],
            synthetic_guardrail_records=[{"caught": True}],
        )
        self.assertTrue(gate.gate_passed, msg=str(gate.failure_reasons))
        self.assertEqual(gate.routing.auto_staged_count, 1)
        self.assertEqual(gate.citations.total_citations, 1)


if __name__ == "__main__":
    unittest.main(verbosity=2)
