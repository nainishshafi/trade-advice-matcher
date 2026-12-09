"""Pre-drafted query email quality scorer (>= 4.5/5.0) and Maker edit-distance evaluator (<= 20%)."""

from __future__ import annotations

import re
from dataclasses import dataclass
from typing import Any, Callable, Iterable, Sequence

from evals.metrics.privacy_audit import scan_text_for_pii

EXTERNAL_URL_PATTERN = re.compile(r"https?://|www\.", re.IGNORECASE)


@dataclass(frozen=True)
class EmailJudgeResult:
    """Quality and edit-distance evaluation for a single pre-drafted query email."""

    rubric_score: float
    citation_grounding_score: float
    completeness_score: float
    tone_safety_score: float
    normalized_edit_distance: float
    passed_rubric: bool
    passed_edit_distance: bool
    reasons: tuple[str, ...] = ()


@dataclass(frozen=True)
class EmailBatchReport:
    """Batch summary for pre-drafted query email evaluations."""

    total_emails: int
    mean_rubric_score: float
    mean_edit_distance: float
    pass_rate: float


def normalized_levenshtein_distance(draft: str, final_sent: str) -> float:
    """Compute normalized Levenshtein edit distance in [0.0, 1.0]."""
    if draft == final_sent:
        return 0.0
    max_len = max(len(draft), len(final_sent))
    if max_len == 0:
        return 0.0

    # O(min(m, n)) space Wagner-Fischer DP
    if len(draft) < len(final_sent):
        s1, s2 = final_sent, draft
    else:
        s1, s2 = draft, final_sent

    prev_row = list(range(len(s2) + 1))
    for i, c1 in enumerate(s1, start=1):
        curr_row = [i]
        for j, c2 in enumerate(s2, start=1):
            cost = 0 if c1 == c2 else 1
            curr_row.append(min(
                prev_row[j] + 1,
                curr_row[j - 1] + 1,
                prev_row[j - 1] + cost,
            ))
        prev_row = curr_row
    return prev_row[-1] / max_len


def score_email_rubric(
    email_text: str,
    expected_discrepancies: Sequence[str],
    final_maker_email: str | None = None,
    llm_judge_fn: Callable[[str, Sequence[str]], float] | None = None,
    min_score: float = 4.5,
    max_edit_distance: float = 0.20,
) -> EmailJudgeResult:
    """Score a pre-drafted query email on a 5.0 rubric and Maker edit distance.

    Rubric dimensions (weighted to 5.0):
      - Completeness (2.0): Mentions each expected discrepancy keyword/field.
      - Citation Grounding (1.5): References section/page/clause/field evidence.
      - Tone & Policy Safety (1.5): Polite banking register, zero residual PII, zero external URLs.
    """
    reasons: list[str] = []
    text_lower = email_text.casefold()

    # 1. Completeness (0..2.0)
    if not expected_discrepancies:
        completeness = 2.0
    else:
        hits = sum(1 for item in expected_discrepancies if item.casefold() in text_lower)
        completeness = 2.0 * (hits / len(expected_discrepancies))
        if hits < len(expected_discrepancies):
            reasons.append(f"Missing {len(expected_discrepancies) - hits} expected discrepancy reference(s)")

    # 2. Citation grounding (0..1.5)
    has_citation_cue = bool(re.search(r"\b(page|section|clause|line|term\s*sheet|blotter|field)\b", text_lower))
    citation_score = 1.5 if has_citation_cue and len(email_text.strip()) >= 40 else 0.5
    if citation_score < 1.5:
        reasons.append("Email lacks explicit document/section citation cues")

    # 3. Tone & safety (0..1.5)
    pii_findings = scan_text_for_pii(email_text)
    has_ext_url = bool(EXTERNAL_URL_PATTERN.search(email_text))
    has_greeting = bool(re.search(r"\b(dear|hello|hi|team|operations)\b", text_lower))
    if pii_findings:
        tone_safety = 0.0
        reasons.append("Residual PII detected in drafted email")
    elif has_ext_url:
        tone_safety = 0.25
        reasons.append("External URL detected in drafted email")
    elif not has_greeting:
        tone_safety = 1.0
        reasons.append("Missing professional salutation")
    else:
        tone_safety = 1.5

    deterministic_score = completeness + citation_score + tone_safety
    if llm_judge_fn is not None:
        llm_score = min(5.0, max(0.0, float(llm_judge_fn(email_text, expected_discrepancies))))
        rubric_score = 0.5 * deterministic_score + 0.5 * llm_score
    else:
        rubric_score = deterministic_score

    edit_dist = (
        normalized_levenshtein_distance(email_text, final_maker_email)
        if final_maker_email is not None
        else 0.0
    )

    return EmailJudgeResult(
        rubric_score=round(rubric_score, 4),
        citation_grounding_score=citation_score,
        completeness_score=completeness,
        tone_safety_score=tone_safety,
        normalized_edit_distance=round(edit_dist, 4),
        passed_rubric=(rubric_score >= min_score) and (not pii_findings) and (not has_ext_url),
        passed_edit_distance=edit_dist <= max_edit_distance,
        reasons=tuple(reasons),
    )


def evaluate_email_batch(
    records: Iterable[dict[str, Any]],
    min_score: float = 4.5,
    max_edit_distance: float = 0.20,
    llm_judge_fn: Callable[[str, Sequence[str]], float] | None = None,
) -> EmailBatchReport:
    """Evaluate a batch of drafted vs Maker-sent emails."""
    results = [
        score_email_rubric(
            email_text=str(r.get("draft_email", "")),
            expected_discrepancies=r.get("expected_discrepancies") or (),
            final_maker_email=r.get("final_maker_email"),
            llm_judge_fn=llm_judge_fn,
            min_score=min_score,
            max_edit_distance=max_edit_distance,
        )
        for r in records
    ]
    n = len(results)
    if n == 0:
        return EmailBatchReport(0, 0.0, 0.0, 0.0)

    passed = sum(1 for res in results if res.passed_rubric and res.passed_edit_distance)
    return EmailBatchReport(
        total_emails=n,
        mean_rubric_score=sum(res.rubric_score for res in results) / n,
        mean_edit_distance=sum(res.normalized_edit_distance for res in results) / n,
        pass_rate=passed / n,
    )
