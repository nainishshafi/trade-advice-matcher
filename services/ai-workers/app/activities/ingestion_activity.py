"""Idempotent Ingestion, Thread Consolidation, SHA-256 Dedup & Entity Linking (FR-1.2-FR-1.4)."""

from __future__ import annotations

from collections import OrderedDict
import hashlib
import re
import threading
from dataclasses import dataclass, field
from datetime import datetime, timezone
from typing import Any

_SUBJECT_PREFIX_RE = re.compile(r"^(?:(?:re|fw|fwd)\s*:\s*)+", re.IGNORECASE)
_RM_TICKET_RE = re.compile(r"\b(RM-[A-Z0-9-]{4,20})\b")
_PORTFOLIO_RE = re.compile(r"\b(PF-[A-Z0-9-]{4,20}|CIF-\d{5,12})\b")


def _to_utc(dt: datetime) -> datetime:
    """Normalize naive or offset-aware datetimes to UTC for safe comparison."""
    if dt.tzinfo is None:
        return dt.replace(tzinfo=timezone.utc)
    return dt.astimezone(timezone.utc)


def normalize_subject(subject: str) -> str:
    """Strip Re:/Fwd: prefixes and collapse whitespace."""
    cleaned = _SUBJECT_PREFIX_RE.sub("", subject.strip())
    return re.sub(r"\s+", " ", cleaned).strip().lower()


def compute_sha256(data: bytes) -> str:
    """Return lowercase 64-char hex SHA-256 digest."""
    return hashlib.sha256(data).hexdigest()


def build_source_pdf_s3_uri(sha256_hash: str) -> str:
    """Build sharded MinIO/S3 URI: `s3://source-pdfs/{sha256[0:2]}/{sha256}.pdf`."""
    digest = sha256_hash.lower()
    return f"s3://source-pdfs/{digest[:2]}/{digest}.pdf"


def compute_idempotency_key(thread_root_msg_id: str, latest_doc_sha256: str) -> str:
    """Compute NFR-8.4 idempotency key SHA-256(thread_root_msg_id || latest_doc_sha256)."""
    raw = f"{thread_root_msg_id.strip()}||{latest_doc_sha256.strip().lower()}".encode("utf-8")
    return hashlib.sha256(raw).hexdigest()


@dataclass(frozen=True)
class RawEmailMessage:
    internet_message_id: str
    subject: str
    sender_address: str
    body_text: str
    received_at: datetime
    in_reply_to: str | None = None
    references_chain: list[str] = field(default_factory=list)


@dataclass(frozen=True)
class RawAttachment:
    filename: str
    mime_type: str
    content_bytes: bytes
    received_at: datetime


@dataclass(frozen=True)
class DeduplicatedDocument:
    sha256_hash: str
    filename: str
    mime_type: str
    s3_uri: str
    is_latest_amendment: bool
    content_bytes: bytes


@dataclass(frozen=True)
class IngestionResult:
    idempotency_key: str
    thread_root_msg_id: str
    normalized_subject: str
    is_duplicate: bool
    documents: list[DeduplicatedDocument]
    client_portfolio_id: str | None
    rm_order_ticket_ref: str | None


class IngestionActivity:
    """Consolidates email threads, deduplicates attachments, and links entities."""

    IDEMP_TTL_SECONDS = 7 * 86_400

    def __init__(
        self,
        redis_client: Any | None = None,
        max_seen_keys: int = 10_000,
    ) -> None:
        if max_seen_keys <= 0:
            raise ValueError("max_seen_keys must be >= 1")
        self.redis = redis_client
        self._max_seen_keys = max_seen_keys
        self._lock = threading.Lock()
        self._seen_keys: OrderedDict[str, None] = OrderedDict()

    def resolve_thread_root(self, messages: list[RawEmailMessage]) -> str:
        """Determine canonical root Message-ID using References / In-Reply-To / earliest msg."""
        if not messages:
            raise ValueError("At least one email message is required")
        ordered = sorted(messages, key=lambda m: _to_utc(m.received_at))
        for msg in ordered:
            if msg.references_chain:
                return msg.references_chain[0]
            if msg.in_reply_to:
                return msg.in_reply_to
        return ordered[0].internet_message_id

    def deduplicate_attachments(
        self, attachments: list[RawAttachment]
    ) -> list[DeduplicatedDocument]:
        """Deduplicate by SHA-256 and mark only the newest document as latest amendment."""
        if not attachments:
            return []
        ordered = sorted(attachments, key=lambda a: _to_utc(a.received_at))
        by_hash: dict[str, tuple[RawAttachment, str]] = {}
        for att in ordered:
            digest = compute_sha256(att.content_bytes)
            by_hash[digest] = (att, digest)

        latest_digest = compute_sha256(ordered[-1].content_bytes)
        docs: list[DeduplicatedDocument] = []
        for digest, (att, _) in by_hash.items():
            docs.append(
                DeduplicatedDocument(
                    sha256_hash=digest,
                    filename=att.filename,
                    mime_type=att.mime_type,
                    s3_uri=build_source_pdf_s3_uri(digest),
                    is_latest_amendment=(digest == latest_digest),
                    content_bytes=att.content_bytes,
                )
            )
        return docs

    @staticmethod
    def link_entities(text: str) -> tuple[str | None, str | None]:
        """Extract client_portfolio_id and rm_order_ticket_ref heuristics."""
        pf_match = _PORTFOLIO_RE.search(text)
        rm_match = _RM_TICKET_RE.search(text)
        return (
            pf_match.group(1) if pf_match else None,
            rm_match.group(1) if rm_match else None,
        )

    def _check_and_mark_idempotency(self, idemp_key: str) -> bool:
        if self.redis is not None:
            rkey = f"idemp:ingest:{idemp_key}"
            acquired = self.redis.set(rkey, "1", nx=True, ex=self.IDEMP_TTL_SECONDS)
            return not bool(acquired)
        with self._lock:
            if idemp_key in self._seen_keys:
                self._seen_keys.move_to_end(idemp_key)
                return True
            self._seen_keys[idemp_key] = None
            while len(self._seen_keys) > self._max_seen_keys:
                self._seen_keys.popitem(last=False)
            return False

    def execute(
        self,
        messages: list[RawEmailMessage],
        attachments: list[RawAttachment],
    ) -> IngestionResult:
        if not messages:
            raise ValueError("At least one email message is required")
        ordered_messages = sorted(messages, key=lambda m: _to_utc(m.received_at))
        thread_root = self.resolve_thread_root(ordered_messages)
        docs = self.deduplicate_attachments(attachments)
        latest_hash = next(
            (d.sha256_hash for d in docs if d.is_latest_amendment),
            compute_sha256(b""),
        )
        idemp_key = compute_idempotency_key(thread_root, latest_hash)
        is_dup = self._check_and_mark_idempotency(idemp_key)
        combined_text = "\n".join(
            f"{m.subject}\n{m.body_text}" for m in ordered_messages
        )
        portfolio_id, rm_ref = self.link_entities(combined_text)
        return IngestionResult(
            idempotency_key=idemp_key,
            thread_root_msg_id=thread_root,
            normalized_subject=normalize_subject(ordered_messages[0].subject),
            is_duplicate=is_dup,
            documents=docs,
            client_portfolio_id=portfolio_id,
            rm_order_ticket_ref=rm_ref,
        )
