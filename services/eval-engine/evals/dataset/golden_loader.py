"""Immutable Golden Dataset loader with mandatory 0.0% PII verification (NFR-8.1d)."""

from __future__ import annotations

import json
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any, Callable

from evals.metrics.privacy_audit import PrivacyAuditReport, run_privacy_audit


class GoldenDatasetPrivacyError(ValueError):
    """Raised when a Golden Dataset fixture contains unmasked residual PII."""


@dataclass(frozen=True)
class GoldenCase:
    """Single PII-scrubbed Golden Dataset evaluation case."""

    case_id: str
    issuer_template_id: str
    instrument_type: str
    expected_fields: dict[str, Any]
    expected_citations: list[dict[str, Any]] = field(default_factory=list)
    expected_tranches: list[dict[str, Any]] = field(default_factory=list)
    ground_truth_valid: bool = True
    slice_tag: str = "GOLDEN"  # GOLDEN | HARD_NEGATIVE | SYNTHETIC_GUARDRAIL
    metadata: dict[str, Any] = field(default_factory=dict)


@dataclass(frozen=True)
class GoldenDataset:
    """Loaded Golden Dataset with privacy audit metadata."""

    version: str
    source_uri: str
    cases: tuple[GoldenCase, ...]
    privacy_audit: PrivacyAuditReport


def _parse_cases(raw_items: list[dict[str, Any]]) -> tuple[GoldenCase, ...]:
    cases: list[GoldenCase] = []
    for item in raw_items:
        cases.append(
            GoldenCase(
                case_id=str(item["case_id"]),
                issuer_template_id=str(item.get("issuer_template_id", "UNKNOWN")),
                instrument_type=str(item.get("instrument_type", "STRUCTURED_NOTE")),
                expected_fields=dict(item.get("expected_fields", {})),
                expected_citations=list(item.get("expected_citations", [])),
                expected_tranches=list(item.get("expected_tranches", [])),
                ground_truth_valid=bool(item.get("ground_truth_valid", True)),
                slice_tag=str(item.get("slice_tag", "GOLDEN")),
                metadata=dict(item.get("metadata", {})),
            )
        )
    return tuple(cases)


def load_golden_dataset(
    path_or_uri: str | Path,
    *,
    version: str = "v1.0",
    verify_pii: bool = True,
    s3_reader: Callable[[str], str] | None = None,
) -> GoldenDataset:
    """Load Golden Dataset JSON/JSONL from local disk or ``s3://`` URI.

    When ``verify_pii=True`` (default), enforces a strict 0.0% residual PII gate
    before returning any fixtures.
    """
    uri_str = str(path_or_uri)
    if uri_str.startswith("s3://"):
        if s3_reader is None:
            raise ValueError(
                f"Cannot read remote URI '{uri_str}' without an explicit s3_reader adapter"
            )
        raw_text = s3_reader(uri_str)
    else:
        path = Path(path_or_uri)
        if not path.exists():
            raise FileNotFoundError(f"Golden dataset file not found: {path}")
        raw_text = path.read_text(encoding="utf-8")

    stripped = raw_text.strip()
    if not stripped:
        raw_items: list[dict[str, Any]] = []
    elif stripped.startswith("["):
        raw_items = json.loads(stripped)
    elif stripped.startswith("{"):
        try:
            parsed = json.loads(stripped)
        except json.JSONDecodeError:
            raw_items = [json.loads(line) for line in stripped.splitlines() if line.strip()]
        else:
            if isinstance(parsed, dict) and "cases" in parsed and isinstance(parsed["cases"], list):
                version = str(parsed.get("version", version))
                raw_items = parsed["cases"]
            elif isinstance(parsed, dict):
                raw_items = [parsed]
            else:
                raise ValueError("Unexpected JSON root type in Golden Dataset")
    else:
        raw_items = [json.loads(line) for line in stripped.splitlines() if line.strip()]

    audit = run_privacy_audit(raw_items)
    if verify_pii and not audit.passed:
        raise GoldenDatasetPrivacyError(
            f"Golden dataset '{uri_str}' failed 0.0% PII verification: "
            f"{audit.leaked_records}/{audit.total_records} records leaked PII"
        )

    return GoldenDataset(
        version=version,
        source_uri=uri_str,
        cases=_parse_cases(raw_items),
        privacy_audit=audit,
    )
