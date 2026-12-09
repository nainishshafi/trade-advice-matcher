"""Folder-watcher for ingesting .eml and .pdf trade advice files into Core API.

Polls an inbox directory for new .eml and .pdf files, parses email headers
and PDF metadata (SHA-256, page count, instrument type heuristics), and
submits IngestCaseRequest payloads to Core API's /internal/v1/cases/ingest.
"""

from __future__ import annotations

import argparse
from datetime import datetime, timezone
from email import policy
from email.parser import BytesParser
from email.utils import parsedate_to_datetime
import hashlib
import logging
import os
from pathlib import Path
import re
import shutil
import sys
import time
from typing import Any

import httpx
import pymupdf

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s [%(levelname)s] %(message)s",
)
logger = logging.getLogger("watch-folder")

_SUBJECT_PREFIX_RE = re.compile(r"^(?:(?:re|fw|fwd)\s*:\s*)+", re.IGNORECASE)
_PORTFOLIO_RE = re.compile(r"\b(PF-[A-Z0-9-]{4,20}|CIF-\d{5,12})\b")
_RM_TICKET_RE = re.compile(r"\b(RM-[A-Z0-9-]{4,20})\b")

SUPPORTED_EXTENSIONS = {".pdf", ".eml"}

DEFAULT_TEMPLATE_BY_INSTRUMENT: dict[str, str] = {
    "STRUCTURED_NOTE": "UBS_AUTOCALL_V3",
    "OTC_DERIVATIVE": "JPM_FX_TARF_V2",
    "PRIVATE_PLACEMENT": "GS_PE_FUND_V1",
    "EAM_EXECUTION": "EAM_EQUITY_V1",
}


def normalize_subject(subject: str) -> str:
    """Strip Re:/Fwd: prefixes and collapse whitespace."""
    cleaned = _SUBJECT_PREFIX_RE.sub("", subject.strip())
    return re.sub(r"\s+", " ", cleaned).strip().lower() or "untitled trade advice"


def compute_sha256(data: bytes) -> str:
    """Return lowercase 64-char hex SHA-256 digest."""
    return hashlib.sha256(data).hexdigest()


def to_file_uri(path: Path) -> str:
    """Convert a local Path to a file:/// URI."""
    return path.resolve().as_uri()


def infer_instrument_type(text: str, default: str = "STRUCTURED_NOTE") -> str:
    """Heuristically classify InstrumentType from email/PDF text."""
    lowered = text.lower()
    if any(k in lowered for k in ("otc derivative", "fx forward", "interest rate swap", "option collar")):
        return "OTC_DERIVATIVE"
    if any(k in lowered for k in ("private placement", "subscription agreement", "limited partnership")):
        return "PRIVATE_PLACEMENT"
    if any(k in lowered for k in ("eam", "external asset manager", "execution advice")):
        return "EAM_EXECUTION"
    if any(k in lowered for k in ("structured note", "autocall", "barrier", "coupon", "isin")):
        return "STRUCTURED_NOTE"
    return default


def extract_pdf_metadata(pdf_bytes: bytes) -> tuple[int, str]:
    """Return (page_count, extracted_text) from PDF bytes."""
    with pymupdf.open(stream=pdf_bytes, filetype="pdf") as doc:
        page_count = max(1, doc.page_count)
        text = "\n".join(page.get_text("text") for page in doc)
    return page_count, text


def extract_entity_refs(text: str) -> tuple[str | None, str | None]:
    """Extract optional clientPortfolioId and rmOrderTicketRef."""
    pf = _PORTFOLIO_RE.search(text)
    rm = _RM_TICKET_RE.search(text)
    return (pf.group(1) if pf else None, rm.group(1) if rm else None)


def build_payload_from_pdf(path: Path, default_instrument: str) -> dict[str, Any]:
    """Build an IngestCaseRequest payload from a standalone .pdf file."""
    pdf_bytes = path.read_bytes()
    sha256 = compute_sha256(pdf_bytes)
    page_count, text = extract_pdf_metadata(pdf_bytes)
    portfolio_id, rm_ref = extract_entity_refs(text)
    msg_id = f"<pdf-{sha256[:16]}@local-inbox>"
    uri = to_file_uri(path)
    received_at = datetime.fromtimestamp(path.stat().st_mtime, tz=timezone.utc).isoformat()

    instrument_type = infer_instrument_type(f"{path.stem}\n{text}", default_instrument)
    return {
        "threadId": msg_id,
        "internetMessageId": msg_id,
        "inReplyTo": None,
        "referencesChain": [],
        "senderAddress": "inbox-watcher@local.dev",
        "subjectNormalized": normalize_subject(path.stem.replace("_", " ").replace("-", " ")),
        "rawEmlS3Uri": uri,
        "receivedAt": received_at,
        "clientPortfolioId": portfolio_id,
        "rmOrderTicketRef": rm_ref,
        "instrumentType": instrument_type,
        "subProductType": None,
        "issuerTemplateId": DEFAULT_TEMPLATE_BY_INSTRUMENT.get(instrument_type),
        "documentSha256": sha256,
        "filename": path.name,
        "mimeType": "application/pdf",
        "pageCount": page_count,
        "originalS3Uri": uri,
    }


def build_payload_from_eml(path: Path, default_instrument: str) -> dict[str, Any]:
    """Build an IngestCaseRequest payload from an .eml file (and its PDF attachment if present)."""
    eml_bytes = path.read_bytes()
    msg = BytesParser(policy=policy.default).parsebytes(eml_bytes)

    internet_message_id = (msg.get("Message-ID") or f"<eml-{compute_sha256(eml_bytes)[:16]}@local-inbox>").strip()
    in_reply_to = msg.get("In-Reply-To")
    if in_reply_to:
        in_reply_to = in_reply_to.strip()

    refs_raw = msg.get("References") or ""
    references_chain = [r.strip() for r in refs_raw.split() if r.strip()]
    thread_id = references_chain[0] if references_chain else (in_reply_to or internet_message_id)

    sender = (msg.get("From") or "unknown@local.dev").strip()
    subject = normalize_subject(msg.get("Subject") or path.stem)

    date_hdr = msg.get("Date")
    if date_hdr:
        try:
            dt = parsedate_to_datetime(date_hdr)
            if dt.tzinfo is None:
                dt = dt.replace(tzinfo=timezone.utc)
            received_at = dt.astimezone(timezone.utc).isoformat()
        except (TypeError, ValueError):
            received_at = datetime.now(timezone.utc).isoformat()
    else:
        received_at = datetime.fromtimestamp(path.stat().st_mtime, tz=timezone.utc).isoformat()

    body_parts: list[str] = []
    pdf_attachment: tuple[str, bytes] | None = None

    if msg.is_multipart():
        for part in msg.walk():
            ctype = part.get_content_type()
            filename = part.get_filename()
            if ctype == "application/pdf" or (filename and filename.lower().endswith(".pdf")):
                payload = part.get_payload(decode=True)
                if payload:
                    pdf_attachment = (filename or f"{path.stem}.pdf", payload)
            elif ctype == "text/plain" and not part.get_filename():
                text_content = part.get_content()
                if isinstance(text_content, str):
                    body_parts.append(text_content)
    else:
        content = msg.get_content()
        if isinstance(content, str):
            body_parts.append(content)

    body_text = "\n".join(body_parts)
    eml_uri = to_file_uri(path)

    if pdf_attachment is not None:
        att_name, att_bytes = pdf_attachment
        doc_sha256 = compute_sha256(att_bytes)
        page_count, pdf_text = extract_pdf_metadata(att_bytes)
        mime_type = "application/pdf"
        filename = Path(att_name).name
        att_dir = path.parent / "attachments"
        att_dir.mkdir(parents=True, exist_ok=True)
        att_path = att_dir / f"{doc_sha256[:16]}_{filename}"
        if not att_path.exists():
            att_path.write_bytes(att_bytes)
        original_uri = to_file_uri(att_path)
        combined_text = f"{subject}\n{body_text}\n{pdf_text}"
    else:
        doc_sha256 = compute_sha256(eml_bytes)
        page_count = 1
        mime_type = "message/rfc822"
        filename = path.name
        original_uri = eml_uri
        combined_text = f"{subject}\n{body_text}"

    portfolio_id, rm_ref = extract_entity_refs(combined_text)

    instrument_type = infer_instrument_type(combined_text, default_instrument)
    return {
        "threadId": thread_id,
        "internetMessageId": internet_message_id,
        "inReplyTo": in_reply_to,
        "referencesChain": references_chain,
        "senderAddress": sender,
        "subjectNormalized": subject,
        "rawEmlS3Uri": eml_uri,
        "receivedAt": received_at,
        "clientPortfolioId": portfolio_id,
        "rmOrderTicketRef": rm_ref,
        "instrumentType": instrument_type,
        "subProductType": None,
        "issuerTemplateId": DEFAULT_TEMPLATE_BY_INSTRUMENT.get(instrument_type),
        "documentSha256": doc_sha256,
        "filename": filename,
        "mimeType": mime_type,
        "pageCount": page_count,
        "originalS3Uri": original_uri,
    }


def build_payload(path: Path, default_instrument: str) -> dict[str, Any]:
    """Dispatch payload construction by file extension."""
    ext = path.suffix.lower()
    if ext == ".pdf":
        return build_payload_from_pdf(path, default_instrument)
    if ext == ".eml":
        return build_payload_from_eml(path, default_instrument)
    raise ValueError(f"Unsupported file extension: {ext}")


def move_file(src: Path, target_dir: Path) -> Path:
    """Move a file into target_dir, avoiding name collisions."""
    target_dir.mkdir(parents=True, exist_ok=True)
    dest = target_dir / src.name
    if dest.exists():
        stem = src.stem
        suffix = src.suffix
        dest = target_dir / f"{stem}_{int(time.time())}{suffix}"
    return Path(shutil.move(str(src), str(dest)))


def process_inbox(
    inbox: Path,
    core_api_url: str,
    token: str,
    default_instrument: str,
    move_processed: bool = True,
    dry_run: bool = False,
    http_client: httpx.Client | None = None,
) -> list[dict[str, Any]]:
    """Scan inbox once and submit any .pdf / .eml files to Core API."""
    files = sorted(
        p for p in inbox.iterdir()
        if p.is_file() and p.suffix.lower() in SUPPORTED_EXTENSIONS
    )
    if not files:
        return []

    endpoint = f"{core_api_url.rstrip('/')}/internal/v1/cases/ingest"
    headers = {"X-Internal-Service-Token": token}
    results: list[dict[str, Any]] = []

    owns_client = http_client is None
    client = http_client or httpx.Client(timeout=15.0)
    try:
        for path in files:
            try:
                payload = build_payload(path, default_instrument)
                if dry_run:
                    logger.info("[DRY-RUN] %s -> %s", path.name, payload)
                    results.append({"file": path.name, "status": "DRY_RUN", "payload": payload})
                    continue

                resp = client.post(endpoint, json=payload, headers=headers)
                resp.raise_for_status()
                data = resp.json()
                logger.info(
                    "Ingested %s -> tradeCaseId=%s status=%s duplicate=%s",
                    path.name,
                    data.get("tradeCaseId") or data.get("caseId"),
                    data.get("status"),
                    data.get("duplicate"),
                )
                results.append({"file": path.name, "status": "OK", "response": data})
                if move_processed:
                    move_file(path, inbox / "processed")
            except Exception as exc:  # noqa: BLE001
                logger.error("Failed to ingest %s: %s", path.name, exc)
                results.append({"file": path.name, "status": "ERROR", "error": str(exc)})
                if move_processed and not dry_run:
                    move_file(path, inbox / "failed")
    finally:
        if owns_client:
            client.close()

    return results


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Watch a folder for .eml and .pdf files and ingest them into Core API."
    )
    parser.add_argument(
        "--inbox",
        type=Path,
        default=Path("infra/mockdata/inbox"),
        help="Directory to watch for .eml and .pdf files (default: infra/mockdata/inbox)",
    )
    parser.add_argument(
        "--core-api-url",
        default=os.environ.get("CORE_API_BASE_URL", "http://127.0.0.1:8080"),
        help="Core API base URL (default: http://127.0.0.1:8080)",
    )
    parser.add_argument(
        "--token",
        default=os.environ.get("INTERNAL_SERVICE_TOKEN", "dev-internal-mtls-token"),
        help="X-Internal-Service-Token header value",
    )
    parser.add_argument(
        "--instrument",
        default="STRUCTURED_NOTE",
        choices=["STRUCTURED_NOTE", "OTC_DERIVATIVE", "PRIVATE_PLACEMENT", "EAM_EXECUTION"],
        help="Fallback InstrumentType if heuristics do not match",
    )
    parser.add_argument(
        "--interval",
        type=float,
        default=3.0,
        help="Polling interval in seconds (default: 3.0)",
    )
    parser.add_argument(
        "--once",
        action="store_true",
        help="Process existing files once and exit",
    )
    parser.add_argument(
        "--no-move",
        action="store_true",
        help="Do not move files to processed/ or failed/ after handling",
    )
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="Parse files and print payloads without calling Core API or moving files",
    )
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    args.inbox.mkdir(parents=True, exist_ok=True)
    logger.info(
        "Watching %s -> %s/internal/v1/cases/ingest (once=%s, dry_run=%s)",
        args.inbox.resolve(),
        args.core_api_url.rstrip("/"),
        args.once,
        args.dry_run,
    )

    if args.once:
        results = process_inbox(
            inbox=args.inbox,
            core_api_url=args.core_api_url,
            token=args.token,
            default_instrument=args.instrument,
            move_processed=not args.no_move,
            dry_run=args.dry_run,
        )
        return 1 if any(r["status"] == "ERROR" for r in results) else 0

    try:
        while True:
            process_inbox(
                inbox=args.inbox,
                core_api_url=args.core_api_url,
                token=args.token,
                default_instrument=args.instrument,
                move_processed=not args.no_move,
                dry_run=args.dry_run,
            )
            time.sleep(args.interval)
    except KeyboardInterrupt:
        logger.info("Folder watcher stopped.")
        return 0


if __name__ == "__main__":
    sys.exit(main())
