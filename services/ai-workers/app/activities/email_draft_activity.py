"""Pre-Drafted Broker / RM Discrepancy Email Generator (SP4-02, ARCHITECTURE.md §7.3).

Enforces domain-constrained discrepancy templates, blocks external URLs,
tracking images/HTML, unmasked PII, and off-policy language, and never
auto-sends without explicit human Maker/Checker approval.
"""

from __future__ import annotations

import re
from dataclasses import dataclass, field

from app.privacy.detectors import PIIDetector

_EXTERNAL_URL_RE = re.compile(
    r"(?:(?:https?|ftp)://|www\.|(?<![:\w])//[a-z0-9.-]+|!\[[^\]]*\]\([^)]+\)|data:image/|cid:|(?:javascript|vbscript):)",
    re.IGNORECASE,
)
_HTML_TRACKING_RE = re.compile(r"<\s*(?:img|script|iframe|object|embed|svg)\b", re.IGNORECASE)
_HTML_TAG_RE = re.compile(r"<[a-z][^>]*>", re.IGNORECASE)
_OFF_POLICY_PHRASES = (
    "auto-booked",
    "automatically booked",
    "bypass 4-eyes",
    "skip checker",
    "guaranteed return",
    "guaranteed profit",
)


class EmailPolicyViolationError(ValueError):
    """Raised when a drafted discrepancy email violates security or policy guardrails."""

    def __init__(self, violations: list[str]) -> None:
        super().__init__(f"Email policy violation(s): {'; '.join(violations)}")
        self.violations = violations


@dataclass(frozen=True)
class FieldDiscrepancy:
    """Single field-level mismatch with PDF page/section citation."""

    field_name: str
    expected_value: str
    observed_value: str
    page_number: int
    section_ref: str


@dataclass(frozen=True)
class EmailDraftResult:
    """Domain-constrained discrepancy email draft awaiting human approval."""

    trade_case_id: str
    subject: str
    body: str
    requires_human_approval: bool = True
    auto_send_allowed: bool = False
    policy_checks_passed: bool = True
    violations: list[str] = field(default_factory=list)


def validate_email_policy(
    subject: str,
    body: str,
    pii_detector: PIIDetector | None = None,
) -> list[str]:
    """Check subject and body for external URLs, tracking tags, off-policy phrases, and PII."""
    combined = f"{subject}\n{body}"
    violations: list[str] = []

    if "\r" in subject or "\n" in subject:
        violations.append("CR/LF characters are prohibited in email subject")

    if _EXTERNAL_URL_RE.search(combined):
        violations.append("External URLs (http/https/www) are prohibited in email drafts")

    if _HTML_TRACKING_RE.search(combined):
        violations.append("HTML tracking images/scripts/iframes are prohibited")
    elif _HTML_TAG_RE.search(combined):
        violations.append("HTML tags are prohibited in email drafts")

    lowered = combined.lower()
    for phrase in _OFF_POLICY_PHRASES:
        if phrase in lowered:
            violations.append(f"Off-policy phrase detected: '{phrase}'")

    detector = pii_detector or PIIDetector()
    pii_matches = detector.detect(combined)
    if pii_matches:
        types = sorted({m.entity_type.value for m in pii_matches})
        violations.append(f"Unmasked PII detected in email draft: {', '.join(types)}")

    return violations


class EmailDraftActivity:
    """Generates and policy-validates broker/RM discrepancy emails."""

    def __init__(self, pii_detector: PIIDetector | None = None) -> None:
        self.pii_detector = pii_detector or PIIDetector()

    def execute(
        self,
        trade_case_id: str,
        trade_reference_id: str,
        discrepancies: list[FieldDiscrepancy],
        recipient_role: str = "BROKER",
    ) -> EmailDraftResult:
        if not discrepancies:
            raise ValueError("At least one FieldDiscrepancy is required to draft an email")

        subject = f"[ACTION REQUIRED] Trade Confirmation Discrepancy - Ref {trade_reference_id}"
        lines = [
            f"Dear {recipient_role.title()} Operations Team,",
            "",
            f"During pre-booking verification for Trade Reference {trade_reference_id} (Case {trade_case_id}),",
            "the following field-level discrepancies were identified against our internal order record:",
            "",
        ]
        for idx, d in enumerate(discrepancies, start=1):
            lines.append(
                f"{idx}. Field `{d.field_name}` (PDF Page {d.page_number}, {d.section_ref}): "
                f"Expected `{d.expected_value}`, Observed `{d.observed_value}`."
            )
        lines.extend(
            [
                "",
                "Please review and issue an amended confirmation or written clarification.",
                "Note: This draft requires Operations Maker/Checker approval prior to dispatch.",
            ]
        )
        body = "\n".join(lines)

        violations = validate_email_policy(subject, body, pii_detector=self.pii_detector)
        if violations:
            raise EmailPolicyViolationError(violations)

        return EmailDraftResult(
            trade_case_id=trade_case_id,
            subject=subject,
            body=body,
            requires_human_approval=True,
            auto_send_allowed=False,
            policy_checks_passed=True,
            violations=[],
        )
