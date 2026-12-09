"""PyMuPDF solid black-box visual PDF redaction helper (NFR-8.1a).

Maps detected PII strings to PDF page coordinates, applies permanent solid
black-box redactions (RGB 0,0,0), and renders PNG pages for air-gapped VLM
consumption at `s3://redacted-pages/{trade_case_id}/{sha256}/page_{nnn}.png`.
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import Any

from app.privacy.detectors import PIIMatch


@dataclass(frozen=True)
class RedactedPage:
    """Rendered redacted PNG page and post-redaction extracted text."""

    page_number: int
    png_bytes: bytes
    post_redaction_text: str
    redacted_boxes_count: int
    s3_uri: str
    has_text_layer: bool = True


class PDFRedactionError(RuntimeError):
    """Raised when PDF redaction fails (must trigger fail-closed abort)."""


def build_redacted_s3_uri(trade_case_id: str, doc_sha256: str, page_number: int) -> str:
    """Return canonical S3 URI for a redacted page PNG."""
    return f"s3://redacted-pages/{trade_case_id}/{doc_sha256}/page_{page_number:03d}.png"


class PDFRedactor:
    """Applies solid black-box redactions to PDF pages using PyMuPDF (fitz)."""

    def __init__(self, dpi: int = 150, fitz_module: Any | None = None) -> None:
        self.dpi = dpi
        self._fitz = fitz_module

    def _get_fitz(self) -> Any:
        if self._fitz is not None:
            return self._fitz
        try:
            import fitz  # type: ignore[import-not-found]

            return fitz
        except ImportError as exc:
            raise PDFRedactionError(
                "PyMuPDF (fitz) is required for PDF redaction"
            ) from exc

    def redact_pdf_bytes(
        self,
        pdf_bytes: bytes,
        pii_matches: list[PIIMatch],
        trade_case_id: str,
        doc_sha256: str,
    ) -> list[RedactedPage]:
        """Redact all PII values from every page and render solid black-boxed PNGs."""
        if not pdf_bytes:
            raise PDFRedactionError("Empty PDF bytes provided for redaction")

        fitz = self._get_fitz()
        unique_terms = sorted(
            {m.value.strip() for m in pii_matches if m.value.strip()},
            key=len,
            reverse=True,
        )

        doc = fitz.open(stream=pdf_bytes, filetype="pdf")
        pages_out: list[RedactedPage] = []
        try:
            for idx in range(len(doc)):
                page = doc[idx]
                page_number = idx + 1
                pre_text = page.get_text("text") or ""
                has_text_layer = bool(pre_text.strip())
                redacted_count = 0

                for term in unique_terms:
                    rects = page.search_for(term)
                    for rect in rects:
                        page.add_redact_annot(rect, fill=(0, 0, 0))
                        redacted_count += 1

                if redacted_count > 0:
                    page.apply_redactions()

                post_text = page.get_text("text") or ""
                pix = page.get_pixmap(dpi=self.dpi)
                png_bytes = pix.tobytes("png")
                pages_out.append(
                    RedactedPage(
                        page_number=page_number,
                        png_bytes=png_bytes,
                        post_redaction_text=post_text,
                        redacted_boxes_count=redacted_count,
                        s3_uri=build_redacted_s3_uri(
                            trade_case_id, doc_sha256, page_number
                        ),
                        has_text_layer=has_text_layer,
                    )
                )
        finally:
            doc.close()

        return pages_out
