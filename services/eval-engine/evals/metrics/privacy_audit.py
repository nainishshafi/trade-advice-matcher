"""Residual PII Leakage audit (0.0% hard-block gate per NFR-8.1d)."""

from __future__ import annotations

import re
from dataclasses import dataclass, field
from typing import Any, Iterable

# Pre-compiled deterministic PII patterns
_IBAN_RE = re.compile(r"\b[A-Z]{2}\d{2}(?:[ -]?[A-Z0-9]){11,30}\b")
_EMAIL_RE = re.compile(r"\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b")
_PHONE_RE = re.compile(r"(?<!\w)(?:\+\d{1,3}[-.\s]?)?(?:\(?\d{2,4}\)?[-.\s]?){2,4}\d{3,4}(?!\w)")
_SSN_RE = re.compile(r"\b\d{3}-\d{2}-\d{4}\b")
_CC_RE = re.compile(r"\b(?:\d[ -]*?){13,19}\b")
_CLIENT_ACCT_RE = re.compile(r"\b(?:ACC|ACCT|ACCOUNT|CIF|PORTFOLIO)[-_:\s#]*\d{5,14}\b", re.IGNORECASE)


@dataclass(frozen=True)
class PIIFinding:
    """Single detected residual PII occurrence."""

    category: str
    masked_snippet: str
    field_path: str = ""


@dataclass(frozen=True)
class PrivacyAuditReport:
    """Privacy gate report enforcing strict 0.0% residual PII tolerance."""

    total_records: int
    leaked_records: int
    residual_pii_rate: float
    passed: bool
    findings: list[PIIFinding] = field(default_factory=list)


def _passes_luhn(digits_only: str) -> bool:
    if not digits_only.isdigit() or not (13 <= len(digits_only) <= 19):
        return False
    total = 0
    reverse = digits_only[::-1]
    for idx, ch in enumerate(reverse):
        n = int(ch)
        if idx % 2 == 1:
            n *= 2
            if n > 9:
                n -= 9
        total += n
    return total % 10 == 0


def _validate_iban_mod97(iban: str) -> bool:
    compact = re.sub(r"[\s-]+", "", iban).upper()
    if not (15 <= len(compact) <= 34):
        return False
    rearranged = compact[4:] + compact[:4]
    numeric = "".join(str(ord(c) - 55) if c.isalpha() else c for c in rearranged)
    return int(numeric) % 97 == 1


def _mask_snippet(raw: str) -> str:
    if len(raw) <= 4:
        return "****"
    return f"{raw[:2]}***{raw[-2:]}"


def scan_text_for_pii(text: str, field_path: str = "") -> list[PIIFinding]:
    """Scan a string for unmasked IBANs, emails, phone numbers, SSNs, credit cards, or account IDs."""
    if not text:
        return []

    findings: list[PIIFinding] = []

    for match in _IBAN_RE.finditer(text):
        candidate = match.group(0)
        if _validate_iban_mod97(candidate):
            findings.append(PIIFinding("IBAN", _mask_snippet(candidate), field_path))

    for match in _EMAIL_RE.finditer(text):
        findings.append(PIIFinding("EMAIL", _mask_snippet(match.group(0)), field_path))

    for match in _SSN_RE.finditer(text):
        findings.append(PIIFinding("SSN", _mask_snippet(match.group(0)), field_path))

    for match in _CLIENT_ACCT_RE.finditer(text):
        findings.append(PIIFinding("CLIENT_ACCOUNT", _mask_snippet(match.group(0)), field_path))

    for match in _CC_RE.finditer(text):
        digits = re.sub(r"\D", "", match.group(0))
        if _passes_luhn(digits):
            findings.append(PIIFinding("CREDIT_CARD", _mask_snippet(digits), field_path))

    for match in _PHONE_RE.finditer(text):
        raw = match.group(0).strip()
        if not any(ch in raw for ch in "+()- "):
            continue
        digits = re.sub(r"\D", "", raw)
        # Avoid false positives on ISO dates (YYYY-MM-DD -> 8 digits) or plain small numbers
        if len(digits) >= 9 and not re.fullmatch(r"\d{4}[-/]\d{2}[-/]\d{2}", raw):
            findings.append(PIIFinding("PHONE", _mask_snippet(raw), field_path))

    return findings


def scan_payload_for_pii(payload: Any, prefix: str = "") -> list[PIIFinding]:
    """Recursively scan any nested dict/list/string payload for residual PII."""
    findings: list[PIIFinding] = []
    if isinstance(payload, str):
        findings.extend(scan_text_for_pii(payload, prefix))
    elif isinstance(payload, dict):
        for key, val in payload.items():
            path = f"{prefix}.{key}" if prefix else str(key)
            findings.extend(scan_payload_for_pii(val, path))
    elif isinstance(payload, (list, tuple)):
        for idx, item in enumerate(payload):
            path = f"{prefix}[{idx}]"
            findings.extend(scan_payload_for_pii(item, path))
    return findings


def run_privacy_audit(records: Iterable[Any]) -> PrivacyAuditReport:
    """Audit a collection of payloads/records and enforce 0.0% residual PII tolerance."""
    total = 0
    leaked = 0
    all_findings: list[PIIFinding] = []

    for idx, rec in enumerate(records):
        total += 1
        rec_findings = scan_payload_for_pii(rec, prefix=f"record[{idx}]")
        if rec_findings:
            leaked += 1
            all_findings.extend(rec_findings)

    rate = (leaked / total) if total > 0 else 0.0
    return PrivacyAuditReport(
        total_records=total,
        leaked_records=leaked,
        residual_pii_rate=rate,
        passed=(leaked == 0),
        findings=all_findings,
    )
