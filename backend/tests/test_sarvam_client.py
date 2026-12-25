"""Unit and live smoke tests for SarvamClient and /api/v1/debug/ping-ai."""

from __future__ import annotations

import asyncio
import json
import os
from pathlib import Path

import httpx
import pytest
from dotenv import load_dotenv
from fastapi.testclient import TestClient

from app.main import app
from app.services.sarvam_client import (
    SarvamAPIError,
    SarvamClient,
    SarvamConfigError,
)

_FAKE_KEY = "test-secret-sarvam-key-12345"
_PLACEHOLDER_KEY = "your-sarvam-api-key"
_ENV_PATH = Path(__file__).resolve().parent.parent / ".env"


def _has_real_sarvam_key() -> bool:
    load_dotenv(dotenv_path=_ENV_PATH, override=False)
    key = (os.getenv("SARVAM_API_KEY") or "").strip()
    return bool(key) and key != _PLACEHOLDER_KEY


def test_missing_and_placeholder_key_raise_config_error(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.delenv("SARVAM_API_KEY", raising=False)
    with pytest.raises(SarvamConfigError):
        SarvamClient()

    monkeypatch.setenv("SARVAM_API_KEY", "   ")
    with pytest.raises(SarvamConfigError):
        SarvamClient()

    monkeypatch.setenv("SARVAM_API_KEY", _PLACEHOLDER_KEY)
    with pytest.raises(SarvamConfigError):
        SarvamClient()


def test_ping_ai_returns_503_when_key_missing(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.delenv("SARVAM_API_KEY", raising=False)
    with TestClient(app) as client:
        response = client.get("/api/v1/debug/ping-ai")
    assert response.status_code == 503


def test_chat_105b_sends_headers_payload_and_parses_content(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("SARVAM_API_KEY", _FAKE_KEY)
    captured: dict[str, object] = {}

    def handler(request: httpx.Request) -> httpx.Response:
        captured["url"] = str(request.url)
        captured["api_key"] = request.headers.get("api-subscription-key")
        captured["body"] = json.loads(request.content.decode("utf-8"))
        return httpx.Response(
            200,
            json={
                "choices": [
                    {"message": {"role": "assistant", "content": "Bloom whole spices in warm ghee."}}
                ],
                "usage": {"prompt_tokens": 12, "completion_tokens": 7, "total_tokens": 19},
            },
        )

    async def _run() -> dict[str, object]:
        transport = httpx.MockTransport(handler)
        async with SarvamClient(transport=transport) as client:
            return await client.chat_105b(
                messages=[{"role": "user", "content": "Give a cooking tip."}],
                model="sarvam-105b",
                temperature=0.4,
                max_tokens=128,
                reasoning_effort="none",
            )

    result = asyncio.run(_run())
    assert captured["url"] == "https://api.sarvam.ai/v2/chat/completions"
    assert captured["api_key"] == _FAKE_KEY
    body = captured["body"]
    assert isinstance(body, dict)
    assert body["model"] == "sarvam-105b"
    assert body["reasoning_effort"] == "none"
    assert body["max_tokens"] == 128
    assert result["model"] == "sarvam-105b"
    assert result["content"] == "Bloom whole spices in warm ghee."
    assert result["usage"] == {"prompt_tokens": 12, "completion_tokens": 7, "total_tokens": 19}


def test_translate_mayura_enforces_length_and_parses_output(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("SARVAM_API_KEY", _FAKE_KEY)

    def handler(request: httpx.Request) -> httpx.Response:
        assert request.headers.get("api-subscription-key") == _FAKE_KEY
        body = json.loads(request.content.decode("utf-8"))
        assert body["model"] == "mayura:v1"
        assert body["source_language_code"] == "en-IN"
        assert body["target_language_code"] == "hi-IN"
        assert body["mode"] == "modern-colloquial"
        return httpx.Response(200, json={"translated_text": "गरम घी में साबुत मसाले भूनें।"})

    async def _run_guard() -> None:
        transport = httpx.MockTransport(handler)
        async with SarvamClient(transport=transport) as client:
            await client.translate_mayura("a" * 1001)

    with pytest.raises(ValueError, match="1000"):
        asyncio.run(_run_guard())

    async def _run_ok() -> dict[str, object]:
        transport = httpx.MockTransport(handler)
        async with SarvamClient(transport=transport) as client:
            return await client.translate_mayura(
                "Bloom whole spices in warm ghee.",
                source_language_code="en-IN",
                target_language_code="hi-IN",
            )

    result = asyncio.run(_run_ok())
    assert result == {
        "model": "mayura:v1",
        "source_language_code": "en-IN",
        "target_language_code": "hi-IN",
        "translated_text": "गरम घी में साबुत मसाले भूनें।",
    }


@pytest.mark.parametrize("status_code", [403, 500])
def test_upstream_error_maps_to_api_error_and_502_without_leaking_key(
    monkeypatch: pytest.MonkeyPatch,
    status_code: int,
) -> None:
    monkeypatch.setenv("SARVAM_API_KEY", _FAKE_KEY)

    def handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(
            status_code,
            text=f"upstream failure echoing key={_FAKE_KEY}",
        )

    async def _run_client() -> None:
        transport = httpx.MockTransport(handler)
        async with SarvamClient(transport=transport) as client:
            await client.chat_105b(messages=[{"role": "user", "content": "hi"}])

    with pytest.raises(SarvamAPIError) as exc_info:
        asyncio.run(_run_client())
    assert exc_info.value.status_code == status_code
    assert _FAKE_KEY not in str(exc_info.value)

    import app.routes.debug_ai as debug_ai_module

    class _ErrorClient(SarvamClient):
        def __init__(self) -> None:
            super().__init__(transport=httpx.MockTransport(handler))

    monkeypatch.setattr(debug_ai_module, "SarvamClient", _ErrorClient)
    with TestClient(app) as client:
        response = client.get("/api/v1/debug/ping-ai")
    assert response.status_code == 502
    assert _FAKE_KEY not in response.text


def test_ping_ai_returns_200_with_required_keys_when_mocked(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("SARVAM_API_KEY", _FAKE_KEY)

    def handler(request: httpx.Request) -> httpx.Response:
        if request.url.path == "/v2/chat/completions":
            return httpx.Response(
                200,
                json={
                    "choices": [
                        {"message": {"role": "assistant", "content": "Toast cumin seeds until aromatic."}}
                    ]
                },
            )
        if request.url.path == "/translate":
            return httpx.Response(
                200,
                json={"translated_text": "जीरे को खुशबू आने तक भूनें।"},
            )
        return httpx.Response(404, text="not found")

    import app.routes.debug_ai as debug_ai_module

    class _MockSarvamClient(SarvamClient):
        def __init__(self) -> None:
            super().__init__(transport=httpx.MockTransport(handler))

    monkeypatch.setattr(debug_ai_module, "SarvamClient", _MockSarvamClient)
    with TestClient(app) as client:
        response = client.get("/api/v1/debug/ping-ai?target_lang=hi-IN")

    assert response.status_code == 200
    payload = response.json()
    assert payload["status"] == "ok"
    assert payload["chat_model"] == "sarvam-105b"
    assert payload["translate_model"] == "mayura:v1"
    assert payload["english_tip"] == "Toast cumin seeds until aromatic."
    assert payload["target_lang"] == "hi-IN"
    assert payload["translated_tip"] == "जीरे को खुशबू आने तक भूनें।"
    assert isinstance(payload["latency_ms"], int)
    assert payload["latency_ms"] >= 0


def test_live_ping_ai() -> None:
    if not _has_real_sarvam_key():
        pytest.skip("LIVE_SKIPPED_NO_KEY")

    with TestClient(app) as client:
        response = client.get("/api/v1/debug/ping-ai?target_lang=hi-IN")

    assert response.status_code == 200, f"Unexpected status {response.status_code}: {response.text}"
    payload = response.json()
    assert payload["status"] == "ok"
    assert payload["chat_model"] == "sarvam-105b"
    assert payload["translate_model"] == "mayura:v1"
    assert payload["target_lang"] == "hi-IN"
    english_tip = str(payload["english_tip"]).strip()
    translated_tip = str(payload["translated_tip"]).strip()
    latency_ms = payload["latency_ms"]
    assert english_tip
    assert translated_tip
    print(
        f"[PHASE1_GATE] live_ok=true latency_ms={latency_ms} "
        f"english_tip={english_tip} translated_tip={translated_tip}"
    )
