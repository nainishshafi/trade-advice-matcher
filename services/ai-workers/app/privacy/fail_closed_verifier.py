"""Fail-Closed Secondary PII Verifier Gate (NFR-8.1c).

Scans outbound masked text and post-redaction PDF page text prior to any
VLM/SLM inference. If residual PII is detected, or if the verifier errors
or times out, VLM inference is hard-aborted and routed to EXCEPTION_QUEUE.
"""

from __future__ import annotations

import concurrent.futures
from collections.abc import Callable
from dataclasses import dataclass, field

from app.privacy.detectors import PIIDetector, PIIMatch
from app.privacy.pdf_redactor import RedactedPage


class FailClosedAbortError(RuntimeError):
    """Raised when the Fail-Closed Verifier blocks VLM inference."""

    def __init__(
        self,
        reason: str,
        residual_matches: list[PIIMatch] | None = None,
        route_to: str = "EXCEPTION_QUEUE",
    ) -> None:
        super().__init__(reason)
        self.reason = reason
        self.residual_matches = residual_matches or []
        self.route_to = route_to


@dataclass(frozen=True)
class VerificationResult:
    """Outcome of the secondary PII verification gate."""

    passed: bool
    reason: str
    residual_matches: list[PIIMatch] = field(default_factory=list)
    route_to: str = "PROCEED_TO_VLM"


class FailClosedVerifier:
    """Secondary verifier gate that hard-aborts on residual PII, error, or timeout."""

    def __init__(
        self,
        secondary_detector: PIIDetector | None = None,
        timeout_seconds: float = 2.0,
        ocr_fn: Callable[[bytes], str] | None = None,
        max_workers: int = 2,
    ) -> None:
        self.secondary_detector = secondary_detector or PIIDetector()
        self.timeout_seconds = timeout_seconds
        self.ocr_fn = ocr_fn
        self._executor = concurrent.futures.ThreadPoolExecutor(
            max_workers=max_workers,
            thread_name_prefix="pii-verifier",
        )

    def close(self) -> None:
        """Shut down the bounded verifier thread pool."""
        self._executor.shutdown(wait=False, cancel_futures=True)

    def __enter__(self) -> FailClosedVerifier:
        return self

    def __exit__(self, *args: object) -> None:
        self.close()

    def _scan_payload(
        self,
        masked_text: str,
        redacted_pages: list[RedactedPage] | None,
    ) -> list[PIIMatch]:
        matches = list(self.secondary_detector.detect(masked_text))
        if redacted_pages:
            for page in redacted_pages:
                if not page.has_text_layer:
                    if self.ocr_fn is None:
                        raise ValueError(
                            f"Page {page.page_number} has no extractable text layer and no OCR verifier is configured"
                        )
                    ocr_text = self.ocr_fn(page.png_bytes)
                    if ocr_text:
                        matches.extend(self.secondary_detector.detect(ocr_text))
                if page.post_redaction_text:
                    matches.extend(
                        self.secondary_detector.detect(page.post_redaction_text)
                    )
        return matches

    def verify(
        self,
        masked_text: str,
        redacted_pages: list[RedactedPage] | None = None,
    ) -> VerificationResult:
        """Run secondary scan with strict timeout; never raises on expected failures."""
        future = self._executor.submit(self._scan_payload, masked_text, redacted_pages)
        try:
            residual = future.result(timeout=self.timeout_seconds)
        except concurrent.futures.TimeoutError:
            future.cancel()
            return VerificationResult(
                passed=False,
                reason=f"Fail-closed abort: secondary PII verifier timed out after {self.timeout_seconds}s",
                route_to="EXCEPTION_QUEUE",
            )
        except Exception as exc:  # noqa: BLE001 — fail-closed on any verifier error
            return VerificationResult(
                passed=False,
                reason=f"Fail-closed abort: secondary PII verifier error: {exc}",
                route_to="EXCEPTION_QUEUE",
            )

        if residual:
            return VerificationResult(
                passed=False,
                reason=f"Fail-closed abort: {len(residual)} residual PII span(s) detected",
                residual_matches=residual,
                route_to="EXCEPTION_QUEUE",
            )

        return VerificationResult(
            passed=True,
            reason="Verified zero residual PII",
            residual_matches=[],
            route_to="PROCEED_TO_VLM",
        )

    def verify_or_abort(
        self,
        masked_text: str,
        redacted_pages: list[RedactedPage] | None = None,
    ) -> VerificationResult:
        """Verify payload or raise FailClosedAbortError to block VLM inference."""
        result = self.verify(masked_text, redacted_pages)
        if not result.passed:
            raise FailClosedAbortError(
                reason=result.reason,
                residual_matches=result.residual_matches,
                route_to=result.route_to,
            )
        return result
