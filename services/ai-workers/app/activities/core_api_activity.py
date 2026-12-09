"""In-VPC Re-Hydration & Core API Submission Activity (Zone A only)."""

from __future__ import annotations

from dataclasses import dataclass
import logging
import os
import re
from typing import Any

import httpx

from app.privacy.token_vault import TokenVault, _TOKEN_RE
from app.schemas.core_banking import CoreBankingTradePayload

logger = logging.getLogger(__name__)
_TRADE_CASE_ID_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$")


def _contains_unresolved_tokens(data: Any) -> list[str]:
    found: list[str] = []
    if isinstance(data, str):
        found.extend(_TOKEN_RE.findall(data))
    elif isinstance(data, (list, tuple)):
        for item in data:
            found.extend(_contains_unresolved_tokens(item))
    elif isinstance(data, dict):
        for k, v in data.items():
            found.extend(_contains_unresolved_tokens(k))
            found.extend(_contains_unresolved_tokens(v))
    return found


class CoreAPISubmissionError(RuntimeError):
    """Raised when submitting a re-hydrated trade payload to core-api fails."""


@dataclass(frozen=True)
class CoreAPISubmissionResult:
    trade_case_id: str
    status_code: int
    response_body: dict[str, Any]


class CoreAPIActivity:
    """Re-hydrates PII inside Zone A and submits to trade-core-api /internal/v1/*."""

    def __init__(
        self,
        vault: TokenVault,
        core_api_base_url: str = "http://trade-core-api.zone-a.svc.cluster.local:8080",
        http_client: httpx.Client | None = None,
        internal_service_token: str | None = None,
    ) -> None:
        self.vault = vault
        self.core_api_base_url = core_api_base_url.rstrip("/")
        self._owns_client = http_client is None
        self.http_client = http_client or httpx.Client(timeout=10.0)
        token = (
            internal_service_token
            if internal_service_token is not None
            else os.environ.get("INTERNAL_SERVICE_TOKEN", "")
        ).strip()
        if not token:
            raise ValueError(
                "internal_service_token (or INTERNAL_SERVICE_TOKEN) must be non-empty"
            )
        self.internal_service_token = token

    def close(self) -> None:
        """Close the underlying httpx.Client if owned by this activity."""
        if self._owns_client:
            self.http_client.close()

    def __enter__(self) -> CoreAPIActivity:
        return self

    def __exit__(self, *args: object) -> None:
        self.close()

    def execute(
        self,
        trade_case_id: str,
        payload: CoreBankingTradePayload,
        traceparent: str | None = None,
        *,
        model_id: str = "qwen2.5-vl-72b-instruct",
        model_version: str = "v2.1.0",
        attempt_no: int = 1,
        validation_context: dict[str, Any] | None = None,
        idempotency_key: str | None = None,
    ) -> CoreAPISubmissionResult:
        if not _TRADE_CASE_ID_RE.fullmatch(trade_case_id):
            raise ValueError(f"Invalid trade_case_id format: {trade_case_id!r}")

        raw_dict = payload.model_dump(mode="json")
        rehydrated = self.vault.rehydrate_structure(trade_case_id, raw_dict)

        unresolved = _contains_unresolved_tokens(rehydrated)
        if unresolved:
            raise CoreAPISubmissionError(
                f"Fail-closed abort: unresolved PII placeholders remain for trade_case_id={trade_case_id}: {sorted(set(unresolved))}"
            )

        citations = rehydrated.pop("citations", {})
        token_usage = rehydrated.pop("token_usage", None)
        stage_request: dict[str, Any] = {
            "payload": rehydrated,
            "citations": citations,
            "modelId": model_id,
            "modelVersion": model_version,
            "attemptNo": attempt_no,
            "tokenUsage": token_usage,
            "validationContext": validation_context or {},
        }

        headers = {
            "Content-Type": "application/json",
            "X-Internal-Service-Token": self.internal_service_token,
            "Idempotency-Key": idempotency_key
            or f"stage-{trade_case_id}-attempt-{attempt_no}",
        }
        if traceparent:
            headers["traceparent"] = traceparent

        url = f"{self.core_api_base_url}/internal/v1/trades/{trade_case_id}/stage"
        try:
            response = self.http_client.post(url, json=stage_request, headers=headers)
            response.raise_for_status()
        except httpx.HTTPError as exc:
            logger.error(
                "Core API submission failed for trade_case_id=%s: %s",
                trade_case_id,
                exc,
            )
            raise CoreAPISubmissionError(
                f"Core API submission failed for trade_case_id={trade_case_id}: {exc}"
            ) from exc

        if response.content:
            try:
                body = response.json()
            except ValueError as exc:
                raise CoreAPISubmissionError(
                    f"Core API returned invalid JSON for trade_case_id={trade_case_id}: {exc}"
                ) from exc
        else:
            body = {}
        return CoreAPISubmissionResult(
            trade_case_id=trade_case_id,
            status_code=response.status_code,
            response_body=body,
        )
