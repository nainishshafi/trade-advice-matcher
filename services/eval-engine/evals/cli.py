"""CI/CD Gate CLI entrypoint (`eval-gate`) enforcing non-regression and zero PII leakage."""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path
from typing import Any, Sequence

from evals.dataset.golden_loader import GoldenDatasetPrivacyError, load_golden_dataset
from evals.suites.golden_runner import GateThresholds, run_golden_suite


def _load_json_records(path: str | Path) -> list[dict[str, Any]]:
    file_path = Path(path)
    if not file_path.exists():
        raise FileNotFoundError(f"Records file not found: {file_path}")
    text = file_path.read_text(encoding="utf-8").strip()
    if not text:
        return []
    if text.startswith("["):
        return list(json.loads(text))
    if text.startswith("{"):
        try:
            parsed = json.loads(text)
        except json.JSONDecodeError:
            return [json.loads(line) for line in text.splitlines() if line.strip()]
        if isinstance(parsed, dict):
            return [parsed]
        raise ValueError(f"Expected JSON object in {file_path}")
    return [json.loads(line) for line in text.splitlines() if line.strip()]


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="eval-gate",
        description="Run Trade Advice Matcher offline Golden Dataset CI/CD gate.",
    )
    parser.add_argument("--dataset", required=True, help="Path to Golden Dataset JSON/JSONL")
    parser.add_argument("--candidate", required=True, help="Path to candidate output records JSON/JSONL")
    parser.add_argument("--baseline", default=None, help="Optional path to baseline records JSON/JSONL")
    parser.add_argument(
        "--synthetic-guardrails",
        default=None,
        help="Optional path to synthetic guardrail catch results JSON/JSONL",
    )
    parser.add_argument("--phase", type=int, choices=(1, 2, 3), default=1, help="Deployment phase (1, 2, or 3)")
    parser.add_argument("--run-mode", default="OFFLINE_CI", help="Evaluation run mode")
    parser.add_argument("--issuer-template-id", default="ALL", help="Issuer template ID or ALL")
    parser.add_argument("--model-id", default="unknown", help="Evaluated model ID")
    parser.add_argument("--model-version", default="unknown", help="Evaluated model version")
    parser.add_argument("--output-json", default=None, help="Optional path to write eval_run_metric JSON")
    return parser


def main(argv: Sequence[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)

    try:
        dataset = load_golden_dataset(args.dataset, verify_pii=True)
        candidate_records = _load_json_records(args.candidate)
        baseline_records = _load_json_records(args.baseline) if args.baseline else None
        guardrail_records = (
            _load_json_records(args.synthetic_guardrails) if args.synthetic_guardrails else None
        )
    except (FileNotFoundError, ValueError, GoldenDatasetPrivacyError) as exc:
        print(f"[eval-gate] ERROR: {exc}", file=sys.stderr)
        return 2

    thresholds = GateThresholds.for_phase(args.phase)
    try:
        result = run_golden_suite(
            candidate_records=candidate_records,
            dataset=dataset,
            baseline_records=baseline_records,
            synthetic_guardrail_records=guardrail_records,
            thresholds=thresholds,
        )
    except ValueError as exc:
        print(f"[eval-gate] ERROR: {exc}", file=sys.stderr)
        return 2

    metric_payload = result.to_eval_run_metric(
        run_mode=args.run_mode,
        dataset_version=dataset.version,
        issuer_template_id=args.issuer_template_id,
        model_id=args.model_id,
        model_version=args.model_version,
    )

    if args.output_json:
        out_path = Path(args.output_json)
        out_path.parent.mkdir(parents=True, exist_ok=True)
        out_path.write_text(json.dumps(metric_payload, indent=2), encoding="utf-8")

    print(json.dumps(metric_payload, indent=2))
    if not result.gate_passed:
        print(
            "[eval-gate] GATE FAILED:\n  - " + "\n  - ".join(result.failure_reasons),
            file=sys.stderr,
        )
        return 1

    print("[eval-gate] GATE PASSED", file=sys.stderr)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
