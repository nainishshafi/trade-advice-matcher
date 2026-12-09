"""Unit tests for PIIScrubber (0.0% residual PII) and CounterpartyRetriever (pgvector HNSW)."""

import pytest

from app.memory.counterparty_retriever import CounterpartyRetriever
from app.memory.pii_scrubber import PIIScrubber, ResidualPIIDetectedError
from app.privacy.detectors import ClientRMDirectory, PIIDetector, PIIMatch
from app.privacy.fail_closed_verifier import FailClosedVerifier


def test_pii_scrubber_strips_all_pii_before_memory_write() -> None:
    directory = ClientRMDirectory(client_names=["Jane Sterling"])
    detector = PIIDetector(directory=directory)
    scrubber = PIIScrubber(detector=detector)

    raw_hint = (
        "For Jane Sterling (CH9300762011623852957), parse Net Consideration from table 2."
    )
    res = scrubber.scrub_text(raw_hint)
    assert res.verified_zero_pii is True
    assert res.scrubbed_count == 2
    assert "Jane Sterling" not in res.clean_text
    assert "CH9300762011623852957" not in res.clean_text
    assert "[REDACTED_CLIENT_NAME]" in res.clean_text
    assert "[REDACTED_IBAN]" in res.clean_text


def test_pii_scrubber_blocks_write_if_residual_pii_detected() -> None:
    class PermissiveFirstPass(PIIDetector):
        def detect(self, text: str) -> list[PIIMatch]:
            return []

    strict_verifier = FailClosedVerifier(secondary_detector=PIIDetector())
    scrubber = PIIScrubber(
        detector=PermissiveFirstPass(),
        verifier=strict_verifier,
    )
    with pytest.raises(ResidualPIIDetectedError):
        scrubber.scrub_text("Residual email leak@client.com in hint")


def test_counterparty_retriever_executes_hnsw_active_query() -> None:
    executed: list[tuple[str, tuple[object, ...]]] = []

    class FakeCursor:
        def __enter__(self) -> "FakeCursor":
            return self

        def __exit__(self, *args: object) -> None:
            pass

        def execute(self, query: str, params: tuple[object, ...]) -> None:
            executed.append((query, params))

        def fetchall(self) -> list[tuple[object, ...]]:
            return [
                (
                    "hint-uuid-1",
                    "UBS_AUTOCALL_V1",
                    "settlement_amount",
                    "Multiply price in bps by 0.01",
                    0.94,
                    "checker-01",
                )
            ]

    class FakeConn:
        def cursor(self) -> FakeCursor:
            return FakeCursor()

    retriever = CounterpartyRetriever(db_conn=FakeConn())
    hints = retriever.retrieve_active_hints(
        issuer_template_id="UBS_AUTOCALL_V1",
        query_embedding=[0.1, 0.2, 0.3],
        top_k=3,
    )

    assert len(hints) == 1
    assert hints[0].field_name == "settlement_amount"
    assert hints[0].approved_by_checker_id == "checker-01"
    sql, params = executed[0]
    assert "status = 'ACTIVE'" in sql
    assert "embedding <=>" in sql
    assert params[1] == "UBS_AUTOCALL_V1"
    assert params[3] == 3
