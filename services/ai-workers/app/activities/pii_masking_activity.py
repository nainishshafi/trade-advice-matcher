"""Pre-LLM PII Masking, Pixel Redaction & Fail-Closed Gate Activity (SP2-02, SP2-03)."""

from __future__ import annotations

from dataclasses import dataclass

from app.privacy.detectors import PIIDetector, PIIMatch
from app.privacy.fail_closed_verifier import FailClosedVerifier, VerificationResult
from app.privacy.pdf_redactor import PDFRedactor, RedactedPage
from app.privacy.token_vault import TokenVault


@dataclass(frozen=True)
class PIIMaskingOutput:
    """Verified PII-free artifacts safe for air-gapped VLM/SLM inference."""

    trade_case_id: str
    masked_text: str
    redacted_pages: list[RedactedPage]
    token_count: int
    verification: VerificationResult


class PIIMaskingActivity:
    """Runs detection -> tokenization -> PDF redaction -> fail-closed verification."""

    def __init__(
        self,
        detector: PIIDetector,
        vault: TokenVault,
        redactor: PDFRedactor,
        verifier: FailClosedVerifier,
    ) -> None:
        self.detector = detector
        self.vault = vault
        self.redactor = redactor
        self.verifier = verifier

    def _extract_pdf_page_texts(self, pdf_bytes: bytes) -> list[str]:
        """Extract text from every page of `pdf_bytes` using PyMuPDF."""
        fitz = self.redactor._get_fitz()
        doc = fitz.open(stream=pdf_bytes, filetype="pdf")
        try:
            return [doc[idx].get_text("text") or "" for idx in range(len(doc))]
        finally:
            doc.close()

    def execute(
        self,
        trade_case_id: str,
        raw_text: str,
        pdf_bytes: bytes | None = None,
        doc_sha256: str = "",
    ) -> PIIMaskingOutput:
        raw_matches = self.detector.detect(raw_text)
        masked_text, token_map = self.vault.tokenize(trade_case_id, raw_text, raw_matches)

        all_matches: list[PIIMatch] = list(raw_matches)
        redacted_pages: list[RedactedPage] = []
        if pdf_bytes is not None:
            if pdf_bytes:
                for page_text in self._extract_pdf_page_texts(pdf_bytes):
                    if not page_text.strip():
                        continue
                    page_matches = self.detector.detect(page_text)
                    if page_matches:
                        _, page_tokens = self.vault.tokenize(
                            trade_case_id, page_text, page_matches
                        )
                        token_map.update(page_tokens)
                        all_matches.extend(page_matches)

            redacted_pages = self.redactor.redact_pdf_bytes(
                pdf_bytes=pdf_bytes,
                pii_matches=all_matches,
                trade_case_id=trade_case_id,
                doc_sha256=doc_sha256,
            )

        # Fail-closed gate: raises FailClosedAbortError on residual PII, error, or timeout
        verification = self.verifier.verify_or_abort(
            masked_text=masked_text,
            redacted_pages=redacted_pages,
        )

        return PIIMaskingOutput(
            trade_case_id=trade_case_id,
            masked_text=masked_text,
            redacted_pages=redacted_pages,
            token_count=len(token_map),
            verification=verification,
        )
