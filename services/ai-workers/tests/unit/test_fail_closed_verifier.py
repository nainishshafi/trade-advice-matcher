"""Unit tests for FailClosedVerifier (timeout, error, and residual PII hard-abort)."""

import time

import pytest

from app.privacy.detectors import PIIDetector, PIIMatch
from app.privacy.fail_closed_verifier import FailClosedAbortError, FailClosedVerifier
from app.privacy.pdf_redactor import RedactedPage


def test_fail_closed_verifier_passes_clean_payload() -> None:
    verifier = FailClosedVerifier(secondary_detector=PIIDetector(), timeout_seconds=1.0)
    page = RedactedPage(
        page_number=1,
        png_bytes=b"png",
        post_redaction_text="Notional USD 1,000,000 for <CLIENT_NAME_1>.",
        redacted_boxes_count=1,
        s3_uri="s3://redacted-pages/case-1/abc/page_001.png",
    )
    res = verifier.verify_or_abort("Trade <IBAN_1> settled.", redacted_pages=[page])
    assert res.passed is True
    assert res.route_to == "PROCEED_TO_VLM"


def test_fail_closed_verifier_aborts_on_residual_pii() -> None:
    verifier = FailClosedVerifier(secondary_detector=PIIDetector(), timeout_seconds=1.0)
    with pytest.raises(FailClosedAbortError) as exc_info:
        verifier.verify_or_abort("Leaked email: trader@leakedbank.com")
    assert exc_info.value.route_to == "EXCEPTION_QUEUE"
    assert len(exc_info.value.residual_matches) == 1


def test_fail_closed_verifier_aborts_on_pdf_post_redaction_leakage() -> None:
    verifier = FailClosedVerifier(secondary_detector=PIIDetector(), timeout_seconds=1.0)
    leaked_page = RedactedPage(
        page_number=2,
        png_bytes=b"png",
        post_redaction_text="Residual IBAN CH9300762011623852957",
        redacted_boxes_count=0,
        s3_uri="s3://redacted-pages/case-1/abc/page_002.png",
    )
    with pytest.raises(FailClosedAbortError) as exc_info:
        verifier.verify_or_abort("Clean email body", redacted_pages=[leaked_page])
    assert exc_info.value.route_to == "EXCEPTION_QUEUE"


def test_fail_closed_verifier_aborts_on_timeout_and_exception() -> None:
    class SlowDetector(PIIDetector):
        def detect(self, text: str) -> list[PIIMatch]:
            time.sleep(0.25)
            return []

    slow_verifier = FailClosedVerifier(
        secondary_detector=SlowDetector(), timeout_seconds=0.05
    )
    with pytest.raises(FailClosedAbortError) as exc_info:
        slow_verifier.verify_or_abort("Clean text")
    assert "timed out" in exc_info.value.reason
    assert exc_info.value.route_to == "EXCEPTION_QUEUE"

    class BrokenDetector(PIIDetector):
        def detect(self, text: str) -> list[PIIMatch]:
            raise RuntimeError("NER model crashed")

    broken_verifier = FailClosedVerifier(
        secondary_detector=BrokenDetector(), timeout_seconds=1.0
    )
    with pytest.raises(FailClosedAbortError) as exc_err:
        broken_verifier.verify_or_abort("Clean text")
    assert "error" in exc_err.value.reason.lower()
    assert exc_err.value.route_to == "EXCEPTION_QUEUE"
