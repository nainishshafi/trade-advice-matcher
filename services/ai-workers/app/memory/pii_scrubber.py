"""0.0% Residual PII Scrubber for Counterparty Memory & Mistake Ledger (NFR-8.1d).

All writes to `counterparty_memory_hint` and `mistake_ledger_entry` must pass
through PIIScrubber. Any residual PII after scrubbing aborts the persistence.
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import Any

from app.privacy.detectors import PIIDetector
from app.privacy.fail_closed_verifier import FailClosedVerifier


class ResidualPIIDetectedError(RuntimeError):
    """Raised when scrubbed memory/ledger payload still contains residual PII."""


@dataclass(frozen=True)
class ScrubResult:
    """Result of scrubbing a text payload for memory/ledger persistence."""

    clean_text: str
    scrubbed_count: int
    verified_zero_pii: bool


class PIIScrubber:
    """Enforces 0.0% residual PII tolerance before memory/ledger persistence."""

    def __init__(
        self,
        detector: PIIDetector | None = None,
        verifier: FailClosedVerifier | None = None,
    ) -> None:
        self.detector = detector or PIIDetector()
        self.verifier = verifier or FailClosedVerifier(secondary_detector=self.detector)

    def scrub_text(self, text: str) -> ScrubResult:
        """Scrub all PII from `text` and verify 0.0% residual PII."""
        if not text:
            return ScrubResult(clean_text="", scrubbed_count=0, verified_zero_pii=True)

        matches = self.detector.detect(text)
        if not matches:
            check = self.verifier.verify(text)
            if not check.passed:
                raise ResidualPIIDetectedError(check.reason)
            return ScrubResult(
                clean_text=text, scrubbed_count=0, verified_zero_pii=True
            )

        ordered = sorted(matches, key=lambda m: m.start)
        parts: list[str] = []
        cursor = 0
        count = 0
        for m in ordered:
            if m.start < cursor:
                continue
            parts.append(text[cursor : m.start])
            parts.append(f"[REDACTED_{m.entity_type.value}]")
            cursor = m.end
            count += 1
        parts.append(text[cursor:])
        scrubbed = "".join(parts)

        verification = self.verifier.verify(scrubbed)
        if not verification.passed:
            raise ResidualPIIDetectedError(
                f"0.0% residual PII gate failed after scrubbing: {verification.reason}"
            )

        return ScrubResult(
            clean_text=scrubbed,
            scrubbed_count=count,
            verified_zero_pii=True,
        )

    def scrub_dict(self, payload: dict[str, Any]) -> dict[Any, Any]:
        """Recursively scrub all string keys and values in a dictionary (e.g. anonymized_diff)."""
        cleaned: dict[Any, Any] = {}
        for key, value in payload.items():
            scrubbed_key = self.scrub_text(key).clean_text if isinstance(key, str) else key
            cleaned[scrubbed_key] = self._scrub_value(value)
        return cleaned

    def _scrub_value(self, value: Any) -> Any:
        if isinstance(value, str):
            return self.scrub_text(value).clean_text
        if isinstance(value, list):
            return [self._scrub_value(item) for item in value]
        if isinstance(value, tuple):
            return tuple(self._scrub_value(item) for item in value)
        if isinstance(value, set):
            return {self._scrub_value(item) for item in value}
        if isinstance(value, dict):
            return self.scrub_dict(value)
        return value
