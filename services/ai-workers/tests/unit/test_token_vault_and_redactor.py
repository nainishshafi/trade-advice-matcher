"""Unit tests for TokenVault and PDFRedactor."""

from types import SimpleNamespace

import pytest

from app.privacy.detectors import PIIDetector, ClientRMDirectory, PIIEntityType, PIIMatch
from app.privacy.pdf_redactor import PDFRedactor, PDFRedactionError, build_redacted_s3_uri
from app.privacy.token_vault import InMemoryTokenVault


def test_token_vault_deterministic_and_rehydration() -> None:
    directory = ClientRMDirectory(client_names=["Alice Mercer"])
    detector = PIIDetector(directory=directory)
    vault = InMemoryTokenVault(ttl_seconds=86_400)

    raw = "Trade for Alice Mercer, IBAN CH9300762011623852957, confirm to Alice Mercer."
    matches = detector.detect(raw)
    masked, token_map = vault.tokenize("case-123", raw, matches)

    assert "Alice Mercer" not in masked
    assert "CH9300762011623852957" not in masked
    assert masked.count("<CLIENT_NAME_1>") == 2
    assert "<IBAN_1>" in masked
    assert len(token_map) == 2

    restored = vault.rehydrate("case-123", masked)
    assert restored == raw


def test_token_vault_ttl_expiration() -> None:
    vault = InMemoryTokenVault(ttl_seconds=-1)
    matches = [
        PIIMatch(
            entity_type=PIIEntityType.EMAIL,
            value="secret@example.com",
            start=0,
            end=18,
            confidence=1.0,
            source="regex_checksum",
        )
    ]
    masked, _ = vault.tokenize("case-expired", "secret@example.com", matches)
    assert masked == "<EMAIL_1>"
    # Immediately expired due to ttl=-1
    assert vault.rehydrate("case-expired", masked) == "<EMAIL_1>"


def test_pdf_redactor_with_stub_fitz() -> None:
    class FakePage:
        def __init__(self) -> None:
            self.redactions: list[tuple[object, tuple[int, int, int]]] = []
            self.applied = False

        def search_for(self, term: str) -> list[str]:
            return ["rect-1"] if term == "Alice Mercer" else []

        def add_redact_annot(self, rect: object, fill: tuple[int, int, int]) -> None:
            self.redactions.append((rect, fill))

        def apply_redactions(self) -> None:
            self.applied = True

        def get_text(self, mode: str) -> str:
            return "Redacted page text without PII" if self.applied else "Alice Mercer"

        def get_pixmap(self, dpi: int) -> SimpleNamespace:
            return SimpleNamespace(tobytes=lambda fmt: b"PNGDATA")

    fake_page = FakePage()

    class FakeDoc:
        def __len__(self) -> int:
            return 1

        def __getitem__(self, idx: int) -> FakePage:
            return fake_page

        def close(self) -> None:
            pass

    fake_fitz = SimpleNamespace(open=lambda stream, filetype: FakeDoc())
    redactor = PDFRedactor(dpi=150, fitz_module=fake_fitz)

    matches = [
        PIIMatch(
            entity_type=PIIEntityType.CLIENT_NAME,
            value="Alice Mercer",
            start=0,
            end=12,
            confidence=1.0,
            source="directory",
        )
    ]
    pages = redactor.redact_pdf_bytes(b"%PDF-1.4", matches, "case-1", "b" * 64)

    assert len(pages) == 1
    assert pages[0].redacted_boxes_count == 1
    assert fake_page.redactions[0][1] == (0, 0, 0)
    assert pages[0].png_bytes == b"PNGDATA"
    assert pages[0].s3_uri == build_redacted_s3_uri("case-1", "b" * 64, 1)

    with pytest.raises(PDFRedactionError):
        redactor.redact_pdf_bytes(b"", matches, "case-1", "b" * 64)
