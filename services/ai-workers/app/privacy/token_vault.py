"""Ephemeral Reversible PII Token Vault (NFR-8.1b).

Stores format-preserving placeholders (<CLIENT_NAME_1>, <IBAN_1>, etc.)
mapped to encrypted original values in Redis hash `pii:vault:{trade_case_id}`
with a strict 24-hour TTL. Includes an InMemoryTokenVault for unit tests.
"""

from __future__ import annotations

import base64
import hashlib
import os
import re
import time
from abc import ABC, abstractmethod
from typing import Any

from cryptography.exceptions import InvalidTag
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

from app.privacy.detectors import PIIEntityType, PIIMatch

VAULT_TTL_SECONDS = 86_400  # 24 hours
_TOKEN_RE = re.compile(r"<[A-Z_]+_\d+>")
_MIN_KEY_BYTES = 32


class VaultCipher:
    """Authenticated AES-256-GCM cipher for ephemeral vault values."""

    def __init__(self, key: bytes | None = None) -> None:
        if key is not None:
            raw_key = key
        else:
            env_val = os.environ.get("PII_VAULT_KEY")
            if not env_val:
                raise ValueError(
                    "PII_VAULT_KEY environment variable is required and must be at least 32 bytes"
                )
            raw_key = env_val.encode("utf-8")

        if len(raw_key) < _MIN_KEY_BYTES:
            raise ValueError(
                f"PII_VAULT_KEY must be at least {_MIN_KEY_BYTES} bytes, got {len(raw_key)}"
            )

        self._key = (
            raw_key if len(raw_key) == _MIN_KEY_BYTES else hashlib.sha256(raw_key).digest()
        )
        self._aesgcm = AESGCM(self._key)

    def encrypt(self, plaintext: str, aad: bytes = b"") -> str:
        nonce = os.urandom(12)
        ciphertext = self._aesgcm.encrypt(nonce, plaintext.encode("utf-8"), aad)
        return base64.urlsafe_b64encode(nonce + ciphertext).decode("ascii")

    def decrypt(self, token: str, aad: bytes = b"") -> str:
        blob = base64.urlsafe_b64decode(token.encode("ascii"))
        if len(blob) < 28:
            raise ValueError("Corrupted vault ciphertext")
        nonce, ciphertext = blob[:12], blob[12:]
        try:
            plaintext = self._aesgcm.decrypt(nonce, ciphertext, aad)
        except InvalidTag as exc:
            raise ValueError("Vault ciphertext integrity check failed") from exc
        return plaintext.decode("utf-8")


class TokenVault(ABC):
    """Abstract base for reversible PII tokenization."""

    def __init__(
        self,
        ttl_seconds: int = VAULT_TTL_SECONDS,
        cipher: VaultCipher | None = None,
    ) -> None:
        self.ttl_seconds = ttl_seconds
        self.cipher = cipher or VaultCipher()

    @staticmethod
    def vault_key(trade_case_id: str) -> str:
        return f"pii:vault:{trade_case_id}"

    @staticmethod
    def _aad(trade_case_id: str, placeholder: str) -> bytes:
        return f"{trade_case_id}:{placeholder}".encode("utf-8")

    @abstractmethod
    def _get_all_encrypted(self, trade_case_id: str) -> dict[str, str]:
        ...

    @abstractmethod
    def _set_mapping(
        self, trade_case_id: str, placeholder: str, encrypted_value: str
    ) -> None:
        ...

    @abstractmethod
    def purge(self, trade_case_id: str) -> None:
        ...

    def tokenize(
        self,
        trade_case_id: str,
        text: str,
        matches: list[PIIMatch],
    ) -> tuple[str, dict[str, str]]:
        """Replace PII spans in `text` with deterministic placeholders."""
        if not matches:
            return text, {}

        existing_enc = self._get_all_encrypted(trade_case_id)
        value_to_placeholder: dict[tuple[PIIEntityType, str], str] = {}
        type_counters: dict[PIIEntityType, int] = {}

        for ph, enc_val in existing_enc.items():
            if not _TOKEN_RE.fullmatch(ph):
                continue
            prefix, idx_str = ph[1:-1].rsplit("_", 1)
            try:
                etype = PIIEntityType(prefix)
                idx = int(idx_str)
            except ValueError:
                continue
            raw_val = self.cipher.decrypt(enc_val, aad=self._aad(trade_case_id, ph))
            value_to_placeholder[(etype, raw_val)] = ph
            type_counters[etype] = max(type_counters.get(etype, 0), idx)

        ordered = sorted(matches, key=lambda m: m.start)
        parts: list[str] = []
        cursor = 0
        token_map: dict[str, str] = {}

        for m in ordered:
            if m.start < cursor:
                continue
            parts.append(text[cursor : m.start])
            key = (m.entity_type, m.value)
            placeholder = value_to_placeholder.get(key)
            if placeholder is None:
                next_idx = type_counters.get(m.entity_type, 0) + 1
                type_counters[m.entity_type] = next_idx
                placeholder = f"<{m.entity_type.value}_{next_idx}>"
                value_to_placeholder[key] = placeholder
                self._set_mapping(
                    trade_case_id,
                    placeholder,
                    self.cipher.encrypt(m.value, aad=self._aad(trade_case_id, placeholder)),
                )
            parts.append(placeholder)
            token_map[placeholder] = m.value
            cursor = m.end

        parts.append(text[cursor:])
        return "".join(parts), token_map

    def _decrypt_vault(self, trade_case_id: str) -> dict[str, str]:
        encrypted_map = self._get_all_encrypted(trade_case_id)
        if not encrypted_map:
            return {}
        decrypted: dict[str, str] = {}
        for ph, enc in encrypted_map.items():
            if not _TOKEN_RE.fullmatch(ph):
                continue
            decrypted[ph] = self.cipher.decrypt(enc, aad=self._aad(trade_case_id, ph))
        return decrypted

    @staticmethod
    def _rehydrate_text(text: str, decrypted: dict[str, str]) -> str:
        if not text or "<" not in text or not decrypted:
            return text
        return _TOKEN_RE.sub(lambda match: decrypted.get(match.group(0), match.group(0)), text)

    def _rehydrate_with_map(self, data: Any, decrypted: dict[str, str]) -> Any:
        if isinstance(data, str):
            return self._rehydrate_text(data, decrypted)
        if isinstance(data, list):
            return [self._rehydrate_with_map(item, decrypted) for item in data]
        if isinstance(data, tuple):
            return tuple(self._rehydrate_with_map(item, decrypted) for item in data)
        if isinstance(data, dict):
            return {
                k: self._rehydrate_with_map(v, decrypted)
                for k, v in data.items()
            }
        return data

    def rehydrate(self, trade_case_id: str, masked_text: str) -> str:
        """Restore placeholders inside Zone A using the ephemeral vault."""
        if not masked_text or "<" not in masked_text:
            return masked_text
        decrypted = self._decrypt_vault(trade_case_id)
        return self._rehydrate_text(masked_text, decrypted)

    def rehydrate_structure(self, trade_case_id: str, data: Any) -> Any:
        """Recursively rehydrate placeholders in dicts, lists, and strings."""
        decrypted = self._decrypt_vault(trade_case_id)
        if not decrypted:
            return data
        return self._rehydrate_with_map(data, decrypted)


class InMemoryTokenVault(TokenVault):
    """In-memory TokenVault with TTL enforcement for unit tests."""

    def __init__(
        self,
        ttl_seconds: int = VAULT_TTL_SECONDS,
        cipher: VaultCipher | None = None,
    ) -> None:
        if cipher is None and not os.environ.get("PII_VAULT_KEY"):
            cipher = VaultCipher(key=os.urandom(_MIN_KEY_BYTES))
        super().__init__(ttl_seconds=ttl_seconds, cipher=cipher)
        self._store: dict[str, tuple[float, dict[str, str]]] = {}

    def _evict_if_expired(self, trade_case_id: str) -> None:
        entry = self._store.get(trade_case_id)
        if entry is not None and time.monotonic() > entry[0]:
            del self._store[trade_case_id]

    def _get_all_encrypted(self, trade_case_id: str) -> dict[str, str]:
        self._evict_if_expired(trade_case_id)
        entry = self._store.get(trade_case_id)
        return dict(entry[1]) if entry else {}

    def _set_mapping(
        self, trade_case_id: str, placeholder: str, encrypted_value: str
    ) -> None:
        self._evict_if_expired(trade_case_id)
        expires_at = time.monotonic() + self.ttl_seconds
        _, mapping = self._store.get(trade_case_id, (expires_at, {}))
        mapping[placeholder] = encrypted_value
        self._store[trade_case_id] = (expires_at, mapping)

    def purge(self, trade_case_id: str) -> None:
        self._store.pop(trade_case_id, None)


class RedisTokenVault(TokenVault):
    """Redis 7 Sentinel-backed ephemeral vault (`pii:vault:{trade_case_id}`)."""

    def __init__(
        self,
        redis_client: Any,
        ttl_seconds: int = VAULT_TTL_SECONDS,
        cipher: VaultCipher | None = None,
    ) -> None:
        super().__init__(ttl_seconds=ttl_seconds, cipher=cipher)
        self.redis = redis_client

    def _get_all_encrypted(self, trade_case_id: str) -> dict[str, str]:
        raw = self.redis.hgetall(self.vault_key(trade_case_id))
        result: dict[str, str] = {}
        for k, v in raw.items():
            key_str = k.decode("utf-8") if isinstance(k, bytes) else str(k)
            val_str = v.decode("utf-8") if isinstance(v, bytes) else str(v)
            result[key_str] = val_str
        return result

    def _set_mapping(
        self, trade_case_id: str, placeholder: str, encrypted_value: str
    ) -> None:
        rkey = self.vault_key(trade_case_id)
        pipe = self.redis.pipeline(transaction=True)
        pipe.hset(rkey, placeholder, encrypted_value)
        pipe.expire(rkey, self.ttl_seconds)
        pipe.execute()

    def purge(self, trade_case_id: str) -> None:
        self.redis.delete(self.vault_key(trade_case_id))
