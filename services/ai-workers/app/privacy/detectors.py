"""Local zero-egress PII detectors (NFR-8.1a).

Combines:
1. Deterministic regex + checksum validation (IBAN mod-97, TIN/SSN, email, phone).
2. Core Banking Client & RM Master Directory lookup.
3. Pluggable local NER / SLM hook for unstructured names, UBOs, and addresses.
"""

from __future__ import annotations

import re
from dataclasses import dataclass
from enum import StrEnum
from typing import Protocol, runtime_checkable


class PIIEntityType(StrEnum):
    IBAN = "IBAN"
    TIN_SSN = "TIN_SSN"
    EMAIL = "EMAIL"
    PHONE = "PHONE"
    CLIENT_NAME = "CLIENT_NAME"
    RM_NAME = "RM_NAME"
    CLIENT_ACCOUNT = "CLIENT_ACCOUNT"
    ADDRESS = "ADDRESS"
    CUSTOM_NER = "CUSTOM_NER"


@dataclass(frozen=True)
class PIIMatch:
    """Single detected PII span in text."""

    entity_type: PIIEntityType
    value: str
    start: int
    end: int
    confidence: float
    source: str  # "regex_checksum", "directory", "ner_slm"


@runtime_checkable
class NERHook(Protocol):
    """Protocol for pluggable on-prem NER or SLM PII detector."""

    def detect(self, text: str) -> list[PIIMatch]:
        ...


# IBAN candidate: 2 country letters + 2 check digits + 11..30 alphanumeric (allowing spaces/hyphens)
_IBAN_CANDIDATE_RE = re.compile(
    r"\b[A-Z]{2}\d{2}(?:[\s-]?[A-Z0-9]){11,30}\b",
    re.IGNORECASE,
)
# US SSN (XXX-XX-XXXX) or EIN/TIN (XX-XXXXXXX), avoiding obvious 000/666/9xx invalid SSN prefixes
_TIN_SSN_RE = re.compile(
    r"\b(?:(?!000|666|9\d\d)\d{3}-(?!00)\d{2}-(?!0000)\d{4}|\d{2}-\d{7})\b"
)
_EMAIL_RE = re.compile(
    r"\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b"
)
# International / E.164 (including separator-less) / regional phone numbers (>= 8 digits)
_PHONE_RE = re.compile(
    r"(?<!\w)\+\d{8,15}\b|(?:(?<!\w)\+\d{1,3}[\s.-]?)?(?:\(\d{2,4}\)[\s.-]?|\b\d{2,4}[\s.-])\d{3,4}[\s.-]\d{3,4}\b"
)


def validate_iban_mod97(iban: str) -> bool:
    """Validate an IBAN string using ISO 13616 mod-97 checksum.

    Steps:
    1. Strip spaces/hyphens and uppercase.
    2. Verify length (15..34) and format ^[A-Z]{2}\\d{2}[A-Z0-9]+$.
    3. Move first 4 chars to end.
    4. Convert A=10..Z=35, compute integer mod 97 == 1.
    """
    cleaned = re.sub(r"[\s-]+", "", iban).upper()
    if not (15 <= len(cleaned) <= 34):
        return False
    if not re.match(r"^[A-Z]{2}\d{2}[A-Z0-9]+$", cleaned):
        return False

    rearranged = cleaned[4:] + cleaned[:4]
    numeric_str = "".join(
        str(ord(ch) - 55) if ch.isalpha() else ch for ch in rearranged
    )
    # Streaming mod-97 to avoid huge integer allocations
    remainder = 0
    for ch in numeric_str:
        remainder = (remainder * 10 + int(ch)) % 97
    return remainder == 1


class ClientRMDirectory:
    """In-memory / injectable Core Banking Client & RM Master Directory."""

    def __init__(
        self,
        client_names: list[str] | None = None,
        rm_names: list[str] | None = None,
        client_accounts: list[str] | None = None,
    ) -> None:
        self.client_names = [n.strip() for n in (client_names or []) if n.strip()]
        self.rm_names = [n.strip() for n in (rm_names or []) if n.strip()]
        self.client_accounts = [a.strip() for a in (client_accounts or []) if a.strip()]
        self._compiled_patterns: list[tuple[PIIEntityType, re.Pattern[str]]] = []
        for entity_type, terms in (
            (PIIEntityType.CLIENT_NAME, self.client_names),
            (PIIEntityType.RM_NAME, self.rm_names),
            (PIIEntityType.CLIENT_ACCOUNT, self.client_accounts),
        ):
            if terms:
                joined = "|".join(re.escape(t) for t in sorted(terms, key=len, reverse=True))
                self._compiled_patterns.append(
                    (entity_type, re.compile(rf"(?<!\w)(?:{joined})(?!\w)", re.IGNORECASE))
                )

    def detect(self, text: str) -> list[PIIMatch]:
        matches: list[PIIMatch] = []
        for entity_type, pattern in self._compiled_patterns:
            for m in pattern.finditer(text):
                matches.append(
                    PIIMatch(
                        entity_type=entity_type,
                        value=m.group(0),
                        start=m.start(),
                        end=m.end(),
                        confidence=1.0,
                        source="directory",
                    )
                )
        return matches


def _resolve_overlaps(matches: list[PIIMatch]) -> list[PIIMatch]:
    """Sort and merge overlapping spans, keeping higher-confidence / longer spans."""
    if not matches:
        return []
    # Sort by start asc, then longest span desc, then confidence desc
    ordered = sorted(
        matches,
        key=lambda m: (m.start, -(m.end - m.start), -m.confidence),
    )
    resolved: list[PIIMatch] = []
    for candidate in ordered:
        if not resolved:
            resolved.append(candidate)
            continue
        prev = resolved[-1]
        if candidate.start < prev.end:
            # Merge overlapping spans so no partial PII leaks through
            prev_score = (prev.confidence, prev.end - prev.start)
            cand_score = (candidate.confidence, candidate.end - candidate.start)
            winner = candidate if cand_score > prev_score else prev
            merged_start = min(prev.start, candidate.start)
            merged_end = max(prev.end, candidate.end)
            if candidate.end <= prev.end:
                merged_value = prev.value
            else:
                overlap_len = prev.end - candidate.start
                merged_value = prev.value + candidate.value[overlap_len:]
            resolved[-1] = PIIMatch(
                entity_type=winner.entity_type,
                value=merged_value,
                start=merged_start,
                end=merged_end,
                confidence=max(prev.confidence, candidate.confidence),
                source=winner.source,
            )
        else:
            resolved.append(candidate)
    return resolved


class PIIDetector:
    """Composite pre-LLM PII detector combining regex/checksum, directory, and NER."""

    def __init__(
        self,
        directory: ClientRMDirectory | None = None,
        ner_hook: NERHook | None = None,
    ) -> None:
        self.directory = directory or ClientRMDirectory()
        self.ner_hook = ner_hook

    def detect(self, text: str) -> list[PIIMatch]:
        if not text:
            return []

        matches: list[PIIMatch] = []

        # 1. IBAN with strict mod-97 checksum
        for m in _IBAN_CANDIDATE_RE.finditer(text):
            raw = m.group(0)
            if validate_iban_mod97(raw):
                matches.append(
                    PIIMatch(
                        entity_type=PIIEntityType.IBAN,
                        value=raw,
                        start=m.start(),
                        end=m.end(),
                        confidence=1.0,
                        source="regex_checksum",
                    )
                )

        # 2. TIN / SSN
        for m in _TIN_SSN_RE.finditer(text):
            matches.append(
                PIIMatch(
                    entity_type=PIIEntityType.TIN_SSN,
                    value=m.group(0),
                    start=m.start(),
                    end=m.end(),
                    confidence=0.98,
                    source="regex_checksum",
                )
            )

        # 3. Email
        for m in _EMAIL_RE.finditer(text):
            matches.append(
                PIIMatch(
                    entity_type=PIIEntityType.EMAIL,
                    value=m.group(0),
                    start=m.start(),
                    end=m.end(),
                    confidence=0.99,
                    source="regex_checksum",
                )
            )

        # 4. Phone
        for m in _PHONE_RE.finditer(text):
            matches.append(
                PIIMatch(
                    entity_type=PIIEntityType.PHONE,
                    value=m.group(0),
                    start=m.start(),
                    end=m.end(),
                    confidence=0.92,
                    source="regex_checksum",
                )
            )

        # 5. Core Banking Client/RM Directory
        matches.extend(self.directory.detect(text))

        # 6. Pluggable local NER / SLM hook
        if self.ner_hook is not None:
            matches.extend(self.ner_hook.detect(text))

        return _resolve_overlaps(matches)
