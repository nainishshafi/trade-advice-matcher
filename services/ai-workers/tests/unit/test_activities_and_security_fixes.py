"""Unit tests for IngestionActivity, PIIMaskingActivity, CoreAPIActivity, AESGCM TokenVault, and security fixes."""

from __future__ import annotations

from datetime import date, datetime, timedelta, timezone
from decimal import Decimal
import json
from types import SimpleNamespace
from typing import Any

from fastapi.testclient import TestClient
import httpx
import pytest

from app.activities.core_api_activity import CoreAPIActivity, CoreAPISubmissionError
from app.activities.email_draft_activity import validate_email_policy
from app.activities.ingestion_activity import (
    IngestionActivity,
    RawAttachment,
    RawEmailMessage,
)
from app.activities.pii_masking_activity import PIIMaskingActivity
from app.main import app
from app.memory.counterparty_retriever import CounterpartyRetriever
from app.memory.pii_scrubber import PIIScrubber
from app.privacy.detectors import PIIDetector, PIIEntityType, PIIMatch
from app.privacy.fail_closed_verifier import FailClosedAbortError, FailClosedVerifier
from app.privacy.pdf_redactor import PDFRedactor, RedactedPage
from app.privacy.token_vault import InMemoryTokenVault, RedisTokenVault, VaultCipher
from app.schemas.core_banking import (
    BuySellDirection,
    CoreBankingTradePayload,
    CounterpartySSI,
    FieldCitation,
    InstrumentType,
    ObservationFrequency,
    SettlementType,
    StructuredNoteDetails,
)


def _make_pdf_fitz(page_texts: list[str]) -> Any:
    class FakePage:
        def __init__(self, initial_text: str) -> None:
            self.initial_text = initial_text
            self.redacted_terms: list[str] = []
            self.applied = False

        def search_for(self, term: str) -> list[str]:
            if term in self.initial_text:
                self.redacted_terms.append(term)
                return [f"rect:{term}"]
            return []

        def add_redact_annot(self, rect: object, fill: tuple[int, int, int]) -> None:
            pass

        def apply_redactions(self) -> None:
            self.applied = True

        def get_text(self, mode: str) -> str:
            text = self.initial_text
            if self.applied:
                for term in self.redacted_terms:
                    text = text.replace(term, "")
            return text

        def get_pixmap(self, dpi: int) -> SimpleNamespace:
            return SimpleNamespace(tobytes=lambda fmt: b"PNGBYTES")

    class FakeDoc:
        def __init__(self) -> None:
            self.pages = [FakePage(t) for t in page_texts]

        def __len__(self) -> int:
            return len(self.pages)

        def __getitem__(self, idx: int) -> FakePage:
            return self.pages[idx]

        def close(self) -> None:
            pass

    return SimpleNamespace(open=lambda stream, filetype: FakeDoc())


def test_aesgcm_vault_cipher_fails_fast_and_binds_aad(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.delenv("PII_VAULT_KEY", raising=False)
    with pytest.raises(ValueError, match="PII_VAULT_KEY"):
        VaultCipher()

    monkeypatch.setenv("PII_VAULT_KEY", "too-short")
    with pytest.raises(ValueError, match="at least 32 bytes"):
        VaultCipher()

    key = b"k" * 32
    cipher = VaultCipher(key=key)
    ct = cipher.encrypt("CH9300762011623852957", aad=b"case-1:<IBAN_1>")
    assert cipher.decrypt(ct, aad=b"case-1:<IBAN_1>") == "CH9300762011623852957"

    # Cross-case or cross-placeholder AAD swap must fail authentication
    with pytest.raises(ValueError, match="integrity check failed"):
        cipher.decrypt(ct, aad=b"case-2:<IBAN_1>")


def test_redis_token_vault_atomic_pipeline_and_malformed_key_guard() -> None:
    class FakePipeline:
        def __init__(self, store: dict[str, dict[bytes, bytes]]) -> None:
            self.store = store
            self.ops: list[tuple[str, tuple[Any, ...]]] = []

        def hset(self, key: str, field: str, value: str) -> FakePipeline:
            self.ops.append(("hset", (key, field, value)))
            return self

        def expire(self, key: str, ttl: int) -> FakePipeline:
            self.ops.append(("expire", (key, ttl)))
            return self

        def execute(self) -> list[Any]:
            for op, args in self.ops:
                if op == "hset":
                    k, f, v = args
                    self.store.setdefault(k, {})[f.encode("utf-8")] = v.encode("utf-8")
            return [True] * len(self.ops)

    class FakeRedis:
        def __init__(self) -> None:
            self.hashes: dict[str, dict[bytes, bytes]] = {}
            self.pipeline_calls = 0

        def hgetall(self, key: str) -> dict[bytes, bytes]:
            return self.hashes.get(key, {})

        def pipeline(self, transaction: bool = True) -> FakePipeline:
            assert transaction is True
            self.pipeline_calls += 1
            return FakePipeline(self.hashes)

        def delete(self, key: str) -> None:
            self.hashes.pop(key, None)

    fake_redis = FakeRedis()
    cipher = VaultCipher(key=b"z" * 32)
    vault = RedisTokenVault(redis_client=fake_redis, cipher=cipher)
    # Seed a malformed key in Redis hash; tokenize & rehydrate must ignore it safely
    fake_redis.hashes[vault.vault_key("case-r1")] = {b"NOT_A_TOKEN": b"garbage"}

    detector = PIIDetector()
    text = "Contact alice@example.com"
    masked, token_map = vault.tokenize("case-r1", text, detector.detect(text))
    assert masked == "Contact <EMAIL_1>"
    assert token_map == {"<EMAIL_1>": "alice@example.com"}
    assert fake_redis.pipeline_calls == 1
    assert vault.rehydrate_structure("case-r1", {"email": masked}) == {
        "email": "Contact alice@example.com"
    }


def test_pii_masking_activity_extracts_pdf_text_and_tokenizes() -> None:
    fake_fitz = _make_pdf_fitz(["Beneficiary email: pdf.secret@client.ch, IBAN CH9300762011623852957"])
    vault = InMemoryTokenVault()
    verifier = FailClosedVerifier()
    activity = PIIMaskingActivity(
        detector=PIIDetector(),
        vault=vault,
        redactor=PDFRedactor(fitz_module=fake_fitz),
        verifier=verifier,
    )
    try:
        out = activity.execute(
            trade_case_id="case-pdf-1",
            raw_text="Email body without PII",
            pdf_bytes=b"%PDF-1.4-mock",
            doc_sha256="a" * 64,
        )
        assert out.verification.passed is True
        assert out.token_count == 2
        assert out.redacted_pages[0].redacted_boxes_count == 2
        assert "pdf.secret@client.ch" not in out.redacted_pages[0].post_redaction_text
    finally:
        verifier.close()


def test_scanned_pdf_without_text_layer_fails_closed_unless_ocr_configured() -> None:
    fake_fitz = _make_pdf_fitz([""])
    redactor = PDFRedactor(fitz_module=fake_fitz)
    pages = redactor.redact_pdf_bytes(b"%PDF-1.4-scan", [], "case-scan", "c" * 64)
    assert pages[0].has_text_layer is False

    # No OCR -> fail closed
    with FailClosedVerifier() as verifier_no_ocr:
        with pytest.raises(FailClosedAbortError, match="no extractable text layer"):
            verifier_no_ocr.verify_or_abort("Clean text", redacted_pages=pages)

    # OCR detects leaked PII -> fail closed
    with FailClosedVerifier(ocr_fn=lambda _png: "Leaked: leak@bank.com") as verifier_leak:
        with pytest.raises(FailClosedAbortError, match="residual PII"):
            verifier_leak.verify_or_abort("Clean text", redacted_pages=pages)

    # OCR scans cleanly -> proceeds
    with FailClosedVerifier(ocr_fn=lambda _png: "Notional USD 500,000") as verifier_ok:
        res = verifier_ok.verify_or_abort("Clean text", redacted_pages=pages)
        assert res.passed is True
        assert res.route_to == "PROCEED_TO_VLM"


def test_ingestion_activity_utc_normalization_ordering_and_bounded_dedup() -> None:
    tz_plus_2 = timezone(timedelta(hours=2))
    tz_minus_5 = timezone(timedelta(hours=-5))
    # msg_later is 12:00 UTC; msg_early is 11:00 UTC (even though local wall clock is 13:00+02:00 vs 07:00-05:00)
    msg_later = RawEmailMessage(
        internet_message_id="<msg-2@example.com>",
        subject="Re: Trade Advice PF-10023",
        sender_address="broker@example.com",
        body_text="Follow up",
        received_at=datetime(2026, 3, 10, 7, 0, tzinfo=tz_minus_5),  # 12:00 UTC
        in_reply_to="<msg-1@example.com>",
    )
    msg_early = RawEmailMessage(
        internet_message_id="<msg-1@example.com>",
        subject="Fwd: Trade Advice RM-99881",
        sender_address="rm@example.com",
        body_text="Initial",
        received_at=datetime(2026, 3, 10, 13, 0, tzinfo=tz_plus_2),  # 11:00 UTC
    )
    att1 = RawAttachment(
        filename="v1.pdf",
        mime_type="application/pdf",
        content_bytes=b"pdf-v1",
        received_at=datetime(2026, 3, 10, 11, 5),  # naive -> UTC
    )
    att2 = RawAttachment(
        filename="v2.pdf",
        mime_type="application/pdf",
        content_bytes=b"pdf-v2",
        received_at=datetime(2026, 3, 10, 12, 5, tzinfo=timezone.utc),
    )

    activity = IngestionActivity(max_seen_keys=2)
    res1 = activity.execute(messages=[msg_later, msg_early], attachments=[att1, att2])
    assert res1.thread_root_msg_id == "<msg-1@example.com>"
    assert res1.normalized_subject == "trade advice rm-99881"
    assert res1.is_duplicate is False
    assert res1.client_portfolio_id == "PF-10023"
    assert res1.rm_order_ticket_ref == "RM-99881"
    latest = [d for d in res1.documents if d.is_latest_amendment]
    assert len(latest) == 1 and latest[0].filename == "v2.pdf"

    # Second call with same thread + latest doc is duplicate
    res2 = activity.execute(messages=[msg_later, msg_early], attachments=[att1, att2])
    assert res2.is_duplicate is True


def test_core_api_activity_guards_unresolved_tokens_and_invalid_inputs() -> None:
    vault = InMemoryTokenVault()
    transport = httpx.MockTransport(lambda _req: httpx.Response(200, json={"ok": True}))

    with pytest.raises(ValueError, match="non-empty"):
        CoreAPIActivity(vault=vault, internal_service_token="   ")

    payload = CoreBankingTradePayload(
        trade_reference_id="TRD-1",
        instrument_type=InstrumentType.STRUCTURED_NOTE,
        sub_product_type="AUTOCALL",
        isin="US0378331005",
        client_portfolio_id="<CLIENT_ACCOUNT_1>",
        buy_sell_direction=BuySellDirection.BUY,
        trade_date=date(2026, 3, 10),
        settlement_date=date(2026, 3, 12),
        notional=Decimal("1000"),
        currency="USD",
        price_or_level=Decimal("100"),
        settlement_amount=Decimal("1000"),
        counterparty_ssi=CounterpartySSI(
            bic="UBSWCHZH80A",
            account_or_iban="CH9300762011623852957",
            custodian="UBS",
            depository="Euroclear",
        ),
        structured_note=StructuredNoteDetails(
            issuer_name="UBS",
            underlying_basket=["AAPL"],
            initial_fixing_date=date(2026, 3, 10),
            maturity_date=date(2027, 3, 10),
            strike_level=Decimal("100"),
            observation_frequency=ObservationFrequency.DISCRETE,
            coupon_rate_or_formula="5%",
            capital_protection_pct=Decimal("0"),
            settlement_type=SettlementType.CASH,
        ),
        citations={
            "notional": FieldCitation(
                document_hash="a" * 64,
                page_number=1,
                bbox=(0.1, 0.2, 0.3, 0.4),
                verbatim_text_span="1000",
                confidence_score=0.99,
            )
        },
    )

    with httpx.Client(transport=transport) as client:
        act = CoreAPIActivity(
            vault=vault,
            core_api_base_url="http://core-api.local",
            http_client=client,
            internal_service_token="secret",
        )
        with pytest.raises(ValueError, match="Invalid trade_case_id"):
            act.execute(trade_case_id="../bad", payload=payload)

        # Unresolved <CLIENT_ACCOUNT_1> not in vault -> fail closed
        with pytest.raises(CoreAPISubmissionError, match="unresolved PII placeholders"):
            act.execute(trade_case_id="case-unresolved", payload=payload)


def test_webhook_auth_and_p1_edge_cases(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("INTERNAL_SERVICE_TOKEN", "top-secret-webhook-token")
    with TestClient(app) as client:
        ready_resp = client.get("/ready")
        assert ready_resp.status_code == 200
        assert ready_resp.json()["status"] == "READY"

        unauth = client.post(
            "/webhooks/mail",
            json={
                "internet_message_id": "<m1@test>",
                "subject": "Test",
                "sender_address": "a@b.com",
                "body_text": "Hello",
            },
        )
        assert unauth.status_code == 401

        authed = client.post(
            "/webhooks/mail",
            headers={"X-Internal-Service-Token": "top-secret-webhook-token"},
            json={
                "internet_message_id": "<m1@test>",
                "subject": "Trade PF-12345",
                "sender_address": "a@b.com",
                "body_text": "Order RM-99887",
            },
        )
        assert authed.status_code == 200
        assert authed.json()["client_portfolio_id"] == "PF-12345"

    # Detector P1/P2: E.164 separator-less phone + lowercase IBAN + overlap merge
    detector = PIIDetector()
    matches = detector.detect("Call +41445551234 or wire ch93 0076 2011 6238 5295 7")
    assert {m.entity_type for m in matches} == {PIIEntityType.PHONE, PIIEntityType.IBAN}

    # Scrubber P1: dict keys, tuples, sets
    scrubber = PIIScrubber()
    scrubbed = scrubber.scrub_dict(
        {
            "owner_alice@bank.com": ("bob@bank.com", {"carol@bank.com"}),
        }
    )
    assert "[REDACTED_EMAIL]" in next(iter(scrubbed.keys()))
    val_tuple = next(iter(scrubbed.values()))
    assert val_tuple[0] == "[REDACTED_EMAIL]"
    assert val_tuple[1] == {"[REDACTED_EMAIL]"}

    # CounterpartyRetriever P1: non-finite embedding rejected
    with pytest.raises(ValueError, match="finite"):
        CounterpartyRetriever.format_vector_literal([0.1, float("nan")])

    # EmailDraftActivity P1: CR/LF in subject and generic HTML tags rejected
    violations = validate_email_policy("Subj\r\nBcc: evil@x.com", "<a href='x'>click</a>")
    assert any("CR/LF" in v for v in violations)
    assert any("HTML tags" in v for v in violations)
