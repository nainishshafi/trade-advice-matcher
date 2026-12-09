"""Unit tests for scripts/watch-folder.py."""

from __future__ import annotations

from email.message import EmailMessage
import importlib.util
import json
from pathlib import Path

import httpx
import pymupdf

_SCRIPT_PATH = Path(__file__).resolve().parents[3] / "scripts" / "watch-folder.py"
_SPEC = importlib.util.spec_from_file_location("watch_folder", _SCRIPT_PATH)
assert _SPEC is not None and _SPEC.loader is not None
watch_folder = importlib.util.module_from_spec(_SPEC)
_SPEC.loader.exec_module(watch_folder)


def _make_pdf_bytes(text: str, pages: int = 1) -> bytes:
    doc = pymupdf.open()
    for i in range(pages):
        page = doc.new_page()
        page.insert_text((40, 50), f"{text}\nPage {i + 1}")
    data = doc.tobytes()
    doc.close()
    return data


def test_process_inbox_submits_samples_and_moves_to_processed(tmp_path: Path) -> None:
    inbox = tmp_path / "inbox"
    inbox.mkdir()

    # 1. Standalone 2-page PDF
    (inbox / "note.pdf").write_bytes(
        _make_pdf_bytes("STRUCTURED NOTE PF-111111 RM-2026-0001", pages=2)
    )

    # 2. EML with PDF attachment
    msg = EmailMessage()
    msg["Message-ID"] = "<msg-2@test.local>"
    msg["In-Reply-To"] = "<msg-1@test.local>"
    msg["References"] = "<msg-1@test.local>"
    msg["From"] = "broker@test.local"
    msg["Subject"] = "Re: OTC Derivative Swap"
    msg["Date"] = "Wed, 09 Dec 2026 07:00:00 +0000"
    msg.set_content("See attached OTC Derivative confirmation for CIF-123456.")
    msg.add_attachment(
        _make_pdf_bytes("OTC DERIVATIVE RM-2026-0002", pages=1),
        maintype="application",
        subtype="pdf",
        filename="confirm.pdf",
    )
    (inbox / "otc.eml").write_bytes(msg.as_bytes())

    received_requests: list[tuple[str | None, dict]] = []

    def _handler(request: httpx.Request) -> httpx.Response:
        body = json.loads(request.content.decode("utf-8"))
        received_requests.append(
            (request.headers.get("X-Internal-Service-Token"), body)
        )
        return httpx.Response(
            201,
            json={
                "caseId": "00000000-0000-0000-0000-000000000001",
                "idempotencyKey": "a" * 64,
                "status": "INGESTED",
                "duplicate": False,
            },
        )

    client = httpx.Client(transport=httpx.MockTransport(_handler))
    try:
        results = watch_folder.process_inbox(
            inbox=inbox,
            core_api_url="http://127.0.0.1:8080",
            token="test-secret-token",
            default_instrument="STRUCTURED_NOTE",
            move_processed=True,
            dry_run=False,
            http_client=client,
        )
    finally:
        client.close()

    assert len(results) == 2
    assert all(r["status"] == "OK" for r in results)
    assert len(received_requests) == 2
    assert all(tok == "test-secret-token" for tok, _ in received_requests)

    by_filename = {body["filename"]: body for _, body in received_requests}
    assert by_filename["note.pdf"]["pageCount"] == 2
    assert by_filename["note.pdf"]["instrumentType"] == "STRUCTURED_NOTE"
    assert by_filename["note.pdf"]["clientPortfolioId"] == "PF-111111"

    assert by_filename["confirm.pdf"]["threadId"] == "<msg-1@test.local>"
    assert by_filename["confirm.pdf"]["instrumentType"] == "OTC_DERIVATIVE"
    assert by_filename["confirm.pdf"]["clientPortfolioId"] == "CIF-123456"
    assert by_filename["confirm.pdf"]["rawEmlS3Uri"].endswith("otc.eml")
    assert by_filename["confirm.pdf"]["originalS3Uri"].endswith("confirm.pdf")

    assert not (inbox / "note.pdf").exists()
    assert not (inbox / "otc.eml").exists()
    assert (inbox / "processed" / "note.pdf").exists()
    assert (inbox / "processed" / "otc.eml").exists()


def test_process_inbox_moves_to_failed_on_http_error(tmp_path: Path) -> None:
    inbox = tmp_path / "inbox"
    inbox.mkdir()
    (inbox / "bad.pdf").write_bytes(_make_pdf_bytes("EAM execution", pages=1))

    def _fail_handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(401, json={"error": "Unauthorized"})

    client = httpx.Client(transport=httpx.MockTransport(_fail_handler))
    try:
        results = watch_folder.process_inbox(
            inbox=inbox,
            core_api_url="http://127.0.0.1:8080",
            token="wrong-token",
            default_instrument="STRUCTURED_NOTE",
            move_processed=True,
            dry_run=False,
            http_client=client,
        )
    finally:
        client.close()

    assert len(results) == 1
    assert results[0]["status"] == "ERROR"
    assert (inbox / "failed" / "bad.pdf").exists()
