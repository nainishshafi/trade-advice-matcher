"""Unit tests for OllamaVLLMClient structured JSON inference and health checks."""

from __future__ import annotations

import base64
import json
from pathlib import Path
import tempfile

import httpx
import pytest

from app.activities.extraction_activity import InferenceTier
from app.llm.ollama_client import OllamaClientError, OllamaConfig, OllamaVLLMClient


def test_ollama_generate_structured_parses_json_and_token_usage():
    captured: dict[str, object] = {}

    def handler(request: httpx.Request) -> httpx.Response:
        captured["url"] = str(request.url)
        captured["body"] = json.loads(request.content.decode("utf-8"))
        return httpx.Response(
            200,
            json={
                "model": "qwen3.5:4b",
                "message": {"role": "assistant", "content": '{"trade_reference_id":"TRD-1"}'},
                "prompt_eval_count": 120,
                "eval_count": 35,
            },
        )

    client = httpx.Client(transport=httpx.MockTransport(handler))
    ollama = OllamaVLLMClient(
        config=OllamaConfig(base_url="http://127.0.0.1:11434", vlm_model="qwen3.5:4b"),
        http_client=client,
    )

    parsed, usage = ollama.generate_structured(
        model_tier=InferenceTier.AIR_GAPPED_VLM,
        system_prompt="Extract JSON",
        user_prompt="Trade ref TRD-1",
        json_schema={"type": "object"},
    )

    assert captured["url"] == "http://127.0.0.1:11434/api/chat"
    assert parsed == {"trade_reference_id": "TRD-1"}
    assert usage.input_tokens == 120
    assert usage.output_tokens == 35


def test_ollama_encodes_local_image_and_strips_code_fences():
    with tempfile.NamedTemporaryFile(suffix=".png", delete=False) as tmp:
        tmp.write(b"fake-png-bytes")
        img_path = Path(tmp.name)

    try:
        captured: dict[str, object] = {}

        def handler(request: httpx.Request) -> httpx.Response:
            captured["body"] = json.loads(request.content.decode("utf-8"))
            return httpx.Response(
                200,
                json={
                    "message": {"role": "assistant", "content": '```json\n{"ok": true}\n```'},
                    "prompt_eval_count": 10,
                    "eval_count": 5,
                },
            )

        ollama = OllamaVLLMClient(http_client=httpx.Client(transport=httpx.MockTransport(handler)))
        parsed, _ = ollama.generate_structured(
            model_tier=InferenceTier.LOCAL_SLM,
            system_prompt="sys",
            user_prompt="usr",
            json_schema={"type": "object"},
            image_uris=[str(img_path)],
        )
        assert parsed == {"ok": True}
        sent_images = captured["body"]["messages"][1]["images"]  # type: ignore[index]
        assert sent_images == [base64.b64encode(b"fake-png-bytes").decode("ascii")]
    finally:
        img_path.unlink(missing_ok=True)


def test_ollama_rejects_invalid_json_and_http_errors():
    def bad_json_handler(_: httpx.Request) -> httpx.Response:
        return httpx.Response(200, json={"message": {"content": "not-json"}})

    ollama = OllamaVLLMClient(http_client=httpx.Client(transport=httpx.MockTransport(bad_json_handler)))
    with pytest.raises(OllamaClientError, match="non-JSON"):
        ollama.generate_structured(InferenceTier.LOCAL_SLM, "s", "u", {})

    def err_handler(_: httpx.Request) -> httpx.Response:
        return httpx.Response(503, text="model loading")

    ollama_err = OllamaVLLMClient(http_client=httpx.Client(transport=httpx.MockTransport(err_handler)))
    with pytest.raises(OllamaClientError, match="inference request failed"):
        ollama_err.generate_structured(InferenceTier.LOCAL_SLM, "s", "u", {})
