"""Ollama-backed VLLMClient implementation for local structured JSON & vision inference."""

from __future__ import annotations

import base64
from dataclasses import dataclass
import json
import os
from pathlib import Path
import re
from typing import Any

import httpx

from app.activities.extraction_activity import InferenceTier
from app.schemas.core_banking import TokenUsage

_CODE_FENCE_RE = re.compile(r"^```(?:json)?\s*|\s*```$", re.IGNORECASE)


class OllamaClientError(RuntimeError):
    """Raised when Ollama returns a non-2xx response or invalid JSON output."""


@dataclass(frozen=True)
class OllamaConfig:
    base_url: str = "http://127.0.0.1:11434"
    vlm_model: str = "qwen3.5:4b"
    slm_model: str = "qwen3.5:4b"
    timeout_seconds: float = 120.0

    @classmethod
    def from_env(cls) -> "OllamaConfig":
        vlm_model = os.getenv("OLLAMA_MODEL", "qwen3.5:4b").strip() or "qwen3.5:4b"
        slm_model = os.getenv("OLLAMA_SLM_MODEL", vlm_model).strip() or vlm_model
        base_url = os.getenv("OLLAMA_BASE_URL", "http://127.0.0.1:11434").strip() or "http://127.0.0.1:11434"
        timeout_raw = os.getenv("OLLAMA_TIMEOUT_S", "120.0").strip()
        try:
            timeout_seconds = max(1.0, float(timeout_raw))
        except ValueError:
            timeout_seconds = 120.0
        return cls(
            base_url=base_url.rstrip("/"),
            vlm_model=vlm_model,
            slm_model=slm_model,
            timeout_seconds=timeout_seconds,
        )


def _encode_image_uri(uri: str) -> str:
    """Encode a local file path or data URI to raw base64 for Ollama /api/chat."""
    if uri.startswith("data:"):
        _, _, b64 = uri.partition(",")
        return b64
    path = Path(uri.removeprefix("file://"))
    if path.is_file():
        return base64.b64encode(path.read_bytes()).decode("ascii")
    raise OllamaClientError(f"Unsupported or missing image URI for Ollama: {uri}")


def _strip_json_fences(content: str) -> str:
    stripped = content.strip()
    if stripped.startswith("```"):
        stripped = _CODE_FENCE_RE.sub("", stripped).strip()
    return stripped


class OllamaVLLMClient:
    """Implements ExtractionActivity's VLLMClient protocol against local Ollama."""

    def __init__(
        self,
        config: OllamaConfig | None = None,
        http_client: httpx.Client | None = None,
    ) -> None:
        self.config = config or OllamaConfig.from_env()
        self._http_client = http_client

    def _model_for_tier(self, model_tier: InferenceTier) -> str:
        if model_tier == InferenceTier.LOCAL_SLM:
            return self.config.slm_model
        return self.config.vlm_model

    def health_check(self) -> list[str]:
        """Return available model names from Ollama /api/tags."""
        url = f"{self.config.base_url}/api/tags"
        try:
            if self._http_client is not None:
                resp = self._http_client.get(url, timeout=5.0)
            else:
                with httpx.Client(timeout=5.0) as client:
                    resp = client.get(url)
            resp.raise_for_status()
            data = resp.json()
            return [m["name"] for m in data.get("models", []) if isinstance(m, dict) and "name" in m]
        except (httpx.HTTPError, ValueError) as exc:
            raise OllamaClientError(f"Ollama health check failed: {exc}") from exc

    def generate_structured(
        self,
        model_tier: InferenceTier,
        system_prompt: str,
        user_prompt: str,
        json_schema: dict[str, Any],
        image_uris: list[str] | None = None,
    ) -> tuple[dict[str, Any], TokenUsage]:
        model_name = self._model_for_tier(model_tier)
        user_message: dict[str, Any] = {"role": "user", "content": user_prompt}
        if image_uris:
            user_message["images"] = [_encode_image_uri(uri) for uri in image_uris]

        payload: dict[str, Any] = {
            "model": model_name,
            "messages": [
                {"role": "system", "content": system_prompt},
                user_message,
            ],
            "format": json_schema,
            "stream": False,
            "options": {"temperature": 0},
        }
        url = f"{self.config.base_url}/api/chat"
        try:
            if self._http_client is not None:
                resp = self._http_client.post(url, json=payload, timeout=self.config.timeout_seconds)
            else:
                with httpx.Client(timeout=self.config.timeout_seconds) as client:
                    resp = client.post(url, json=payload)
            resp.raise_for_status()
            body = resp.json()
        except (httpx.HTTPError, ValueError) as exc:
            raise OllamaClientError(f"Ollama inference request failed: {exc}") from exc

        message = body.get("message") or {}
        raw_content = message.get("content", "")
        if not isinstance(raw_content, str) or not raw_content.strip():
            raise OllamaClientError("Ollama returned empty message content")

        try:
            parsed = json.loads(_strip_json_fences(raw_content))
        except json.JSONDecodeError as exc:
            raise OllamaClientError(f"Ollama returned non-JSON content: {exc}") from exc

        if not isinstance(parsed, dict):
            raise OllamaClientError("Ollama structured output must be a JSON object")

        input_tokens = max(0, int(body.get("prompt_eval_count") or 0))
        output_tokens = max(0, int(body.get("eval_count") or 0))
        total_duration_ns = int(body.get("total_duration") or 0)
        usage = TokenUsage(
            input_tokens=input_tokens,
            output_tokens=output_tokens,
            latency_ms=max(0, total_duration_ns // 1_000_000),
        )
        return parsed, usage
