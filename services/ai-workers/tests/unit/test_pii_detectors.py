"""Unit tests for PII detectors, IBAN mod-97 checksum, directory, and NER hook."""

from app.privacy.detectors import (
    ClientRMDirectory,
    PIIDetector,
    PIIEntityType,
    PIIMatch,
    validate_iban_mod97,
)


def test_iban_mod97_valid_and_invalid() -> None:
    assert validate_iban_mod97("CH93 0076 2011 6238 5295 7") is True
    assert validate_iban_mod97("DE89370400440532013000") is True
    assert validate_iban_mod97("CH94 0076 2011 6238 5295 7") is False  # wrong check digit
    assert validate_iban_mod97("DE89370400440532013001") is False
    assert validate_iban_mod97("NOTANIBAN123456") is False


def test_regex_detectors_iban_tin_email_phone() -> None:
    detector = PIIDetector()
    text = (
        "Wire to IBAN CH93 0076 2011 6238 5295 7, TIN 123-45-6789, "
        "contact alice.wong@privatebank.example or +41 44 555 1234."
    )
    matches = detector.detect(text)
    types = {m.entity_type for m in matches}
    assert PIIEntityType.IBAN in types
    assert PIIEntityType.TIN_SSN in types
    assert PIIEntityType.EMAIL in types
    assert PIIEntityType.PHONE in types


def test_directory_and_pluggable_ner_hook() -> None:
    class StubNERHook:
        def detect(self, text: str) -> list[PIIMatch]:
            idx = text.find("Bahnhofstrasse 42")
            if idx == -1:
                return []
            return [
                PIIMatch(
                    entity_type=PIIEntityType.ADDRESS,
                    value="Bahnhofstrasse 42",
                    start=idx,
                    end=idx + len("Bahnhofstrasse 42"),
                    confidence=0.91,
                    source="ner_slm",
                )
            ]

    directory = ClientRMDirectory(
        client_names=["Johnathan Doe"],
        rm_names=["Marcus Vance"],
        client_accounts=["ACC-998877"],
    )
    detector = PIIDetector(directory=directory, ner_hook=StubNERHook())
    text = "Client Johnathan Doe (ACC-998877) at Bahnhofstrasse 42 via RM Marcus Vance."
    matches = detector.detect(text)

    found = {(m.entity_type, m.value) for m in matches}
    assert (PIIEntityType.CLIENT_NAME, "Johnathan Doe") in found
    assert (PIIEntityType.CLIENT_ACCOUNT, "ACC-998877") in found
    assert (PIIEntityType.RM_NAME, "Marcus Vance") in found
    assert (PIIEntityType.ADDRESS, "Bahnhofstrasse 42") in found
