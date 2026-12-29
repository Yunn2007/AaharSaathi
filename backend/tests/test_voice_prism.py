"""Phase 4 tests: Sarvam Prism (/v2/systemone) intent routing, Path 2 Q&A & noise gate."""

from __future__ import annotations

import asyncio
import json
import os
from typing import Any
from unittest.mock import AsyncMock, patch

import httpx
import pytest
from dotenv import load_dotenv
from fastapi.testclient import TestClient

from app.db.queries import DietaryViolationError
from app.main import app
from app.services.sarvam_client import SarvamAPIError, SarvamClient
from app.services.voice_router import (
    VALID_INTENTS,
    build_prism_messages,
    extract_timer_seconds,
    parse_prism_response,
)

load_dotenv()

_SAMPLE_RECIPE: dict[str, Any] = {
    "id": 101,
    "title": "Dal Tadka",
    "diet_type": "veg",
    "allergens_json": [],
    "steps_json": [
        {"step": 1, "instruction": "Wash and soak toor dal for 15 minutes."},
        {"step": 2, "instruction": "Pressure cook dal with turmeric and salt for 3 whistles."},
        {"step": 3, "instruction": "Prepare ghee tadka with cumin, garlic, and red chili."},
    ],
}


def _prism_decision_json(
    choice: str,
    confidence: float = 0.96,
    *,
    model: str = "sarvam-prism",
) -> dict[str, Any]:
    return {
        "model": model,
        "answers": {
            "intent": {
                "type": "choice",
                "choice": choice,
                "confidence": confidence,
                "probabilities": {choice: confidence},
            }
        },
        "usage": {"input_tokens": 220, "output_tokens": 0},
    }


def _is_real_key(key: str | None) -> bool:
    cleaned = (key or "").strip()
    return bool(cleaned) and cleaned != "your-sarvam-api-key"


def _make_fake_wav() -> bytes:
    return b"RIFF\x24\x00\x00\x00WAVEfmt " + b"\x00" * 32


# ---------------------------------------------------------------------------
# Offline unit tests: voice_router helpers
# ---------------------------------------------------------------------------


def test_build_prism_messages_includes_candidates_and_text() -> None:
    msgs = build_prism_messages("5 minute ka timer lagao")
    assert len(msgs) == 2
    assert msgs[0]["role"] == "system"
    for intent in VALID_INTENTS:
        assert intent in msgs[0]["content"]
    assert msgs[1] == {"role": "user", "content": "5 minute ka timer lagao"}


def test_extract_timer_seconds_multilingual() -> None:
    assert extract_timer_seconds("5 minute ka timer lagao") == 300
    assert extract_timer_seconds("90 seconds timer") == 90
    assert extract_timer_seconds("2 मिनट का टाइमर") == 120
    assert extract_timer_seconds("30 सेकंड") == 30
    assert extract_timer_seconds("1 hour timer") == 3600
    assert extract_timer_seconds("no duration here") is None


def test_parse_prism_response_markdown_json_and_guardrails() -> None:
    fenced = '```json\n{"intent": "set_timer", "confidence": 1.4, "timer_seconds": null}\n```'
    parsed = parse_prism_response(fenced, original_text="5 minute ka timer lagao")
    assert parsed == {
        "model": "sarvam-prism",
        "intent": "set_timer",
        "confidence": 1.0,
        "timer_seconds": 300,
    }

    # Unknown intent falls back to cooking_qa
    unknown = parse_prism_response(
        '{"intent": "delete_recipe", "confidence": 0.99, "timer_seconds": null}',
        original_text="delete this",
    )
    assert unknown["intent"] == "cooking_qa"
    assert unknown["timer_seconds"] is None

    # Low-confidence next_step MUST NOT advance cooking state
    noisy_nav = parse_prism_response(
        _prism_decision_json("next_step", confidence=0.35),
        original_text="...sizzle... mmm",
    )
    assert noisy_nav["intent"] == "cooking_qa"
    assert noisy_nav["intent"] != "next_step"
    assert noisy_nav["timer_seconds"] is None

    # Low-confidence transcript asking to repeat downgrades to repeat_step
    noisy_repeat = parse_prism_response(
        _prism_decision_json("next_step", confidence=0.40),
        original_text="dobara bolo",
    )
    assert noisy_repeat["intent"] == "repeat_step"

    # Pure noise (<2 alphanumeric chars) safely returns repeat_step with confidence <= 0.3
    pure_noise = parse_prism_response(
        _prism_decision_json("next_step", confidence=0.95),
        original_text="... ! ?",
    )
    assert pure_noise["intent"] == "repeat_step"
    assert pure_noise["confidence"] <= 0.3
    assert pure_noise["timer_seconds"] is None


# ---------------------------------------------------------------------------
# Offline unit tests: SarvamClient.route_prism HTTP contract
# ---------------------------------------------------------------------------


def test_route_prism_hits_systemone_with_exact_contract() -> None:
    captured: list[httpx.Request] = []

    def handler(request: httpx.Request) -> httpx.Response:
        captured.append(request)
        return httpx.Response(
            200,
            json=_prism_decision_json("set_timer", confidence=0.94),
        )

    transport = httpx.MockTransport(handler)

    async def _run() -> dict[str, Any]:
        async with SarvamClient(api_key="test-secret-key", transport=transport) as client:
            return await client.route_prism("5 minute ka timer lagao")

    result = asyncio.run(_run())

    assert len(captured) == 1
    req = captured[0]
    assert req.method == "POST"
    assert req.url.path == "/v2/systemone"
    assert req.url.path != "/v2/chat/completions"
    assert req.headers["api-subscription-key"] == "test-secret-key"

    body = json.loads(req.content.decode("utf-8"))
    assert body["model"] == "sarvam-prism"
    assert body["state"] == "5 minute ka timer lagao"
    assert body["questions"]["intent"]["type"] == "choice"
    assert set(VALID_INTENTS).issubset(set(body["questions"]["intent"]["criteria"].keys()))
    assert "messages" not in body
    assert "temperature" not in body
    assert "max_tokens" not in body

    assert result["model"] == "sarvam-prism"
    assert result["intent"] == "set_timer"
    assert result["timer_seconds"] == 300
    assert 0.9 <= result["confidence"] <= 1.0
    assert isinstance(result["latency_ms"], int) and result["latency_ms"] >= 0


def test_route_prism_blank_text_and_error_redaction() -> None:
    transport = httpx.MockTransport(
        lambda _req: httpx.Response(500, text="upstream failed with test-secret-key")
    )

    async def _run() -> None:
        async with SarvamClient(api_key="test-secret-key", transport=transport) as client:
            with pytest.raises(ValueError):
                await client.route_prism("   ")
            with pytest.raises(SarvamAPIError) as exc_info:
                await client.route_prism("next step")
        assert "test-secret-key" not in str(exc_info.value)
        assert "[REDACTED]" in str(exc_info.value)

    asyncio.run(_run())


# ---------------------------------------------------------------------------
# Offline route tests: POST /api/v1/cook/voice-command
# ---------------------------------------------------------------------------


@pytest.mark.parametrize(
    ("transcript", "expected_intent", "expected_timer"),
    [
        ("Agle step pe jao", "next_step", None),
        ("Go to previous step", "prev_step", None),
        ("Repeat that please", "repeat_step", None),
        ("Ruko ek second pause karo", "pause", None),
        ("Resume cooking", "resume", None),
        ("5 minute ka timer lagao", "set_timer", 300),
        ("Cancel timer", "cancel_timer", None),
    ],
)
def test_voice_command_all_path_1_intents_via_prism(
    transcript: str,
    expected_intent: str,
    expected_timer: int | None,
) -> None:
    def handler(request: httpx.Request) -> httpx.Response:
        if request.url.path == "/speech-to-text":
            return httpx.Response(200, json={"transcript": transcript, "language_code": "hi-IN"})
        if request.url.path == "/v2/systemone":
            return httpx.Response(200, json=_prism_decision_json(expected_intent, confidence=0.95))
        raise AssertionError(f"Unexpected endpoint called for Path 1: {request.url.path}")

    transport = httpx.MockTransport(handler)
    real_cls = SarvamClient

    def client_factory(*args: Any, **kwargs: Any) -> SarvamClient:
        return real_cls(api_key="test-key", transport=transport)

    with (
        patch("app.routes.cook._fetch_recipe_or_404", return_value=_SAMPLE_RECIPE),
        patch("app.routes.cook.assert_recipe_safe_for_user", return_value=None),
        patch("app.routes.cook.fetch_user_safety_profile", return_value=(None, [], {})),
        patch("app.routes.cook.SarvamClient", side_effect=client_factory),
    ):
        client = TestClient(app)
        resp = client.post(
            "/api/v1/cook/voice-command",
            data={"recipe_id": "101", "current_step": "2", "lang": "hi"},
            files={"audio": ("cmd.wav", _make_fake_wav(), "audio/wav")},
        )

    assert resp.status_code == 200, resp.text
    data = resp.json()
    assert data["path"] == "path_1"
    assert data["router"] == "sarvam_prism"
    assert data["intent"] == expected_intent
    assert data["timer_seconds"] == expected_timer
    assert data["audio_base64"] is None
    assert data["answer_text"] is None


def test_voice_command_path_2_qa_calls_105b_mayura_and_bulbul() -> None:
    calls: list[str] = []

    def handler(request: httpx.Request) -> httpx.Response:
        calls.append(request.url.path)
        if request.url.path == "/speech-to-text":
            return httpx.Response(
                200,
                json={"transcript": "Can I substitute butter with ghee?", "language_code": "en-IN"},
            )
        if request.url.path == "/v2/systemone":
            return httpx.Response(200, json=_prism_decision_json("cooking_qa", confidence=0.97))
        if request.url.path == "/v2/chat/completions":
            return httpx.Response(
                200,
                json={
                    "choices": [
                        {
                            "message": {
                                "content": "Yes, use the same amount of ghee for a richer aroma."
                            }
                        }
                    ]
                },
            )
        if request.url.path == "/translate":
            return httpx.Response(
                200,
                json={"translated_text": "हाँ, आप बेहतर खुशबू के लिए बराबर मात्रा में घी उपयोग कर सकते हैं।"},
            )
        if request.url.path == "/text-to-speech":
            return httpx.Response(200, json={"audios": ["RkFLRV9NUDNfQVVESU8="]})
        raise AssertionError(f"Unexpected endpoint: {request.url.path}")

    transport = httpx.MockTransport(handler)
    real_cls = SarvamClient

    def client_factory(*args: Any, **kwargs: Any) -> SarvamClient:
        return real_cls(api_key="test-key", transport=transport)

    with (
        patch("app.routes.cook._fetch_recipe_or_404", return_value=_SAMPLE_RECIPE),
        patch("app.routes.cook.assert_recipe_safe_for_user", return_value=None),
        patch("app.routes.cook.fetch_user_safety_profile", return_value=("veg", ["peanut"], {})),
        patch("app.routes.cook.SarvamClient", side_effect=client_factory),
    ):
        client = TestClient(app)
        resp = client.post(
            "/api/v1/cook/voice-command",
            data={"recipe_id": "101", "current_step": "3", "lang": "hi", "user_id": "u-1"},
            files={"audio": ("qa.wav", _make_fake_wav(), "audio/wav")},
        )

    assert resp.status_code == 200, resp.text
    data = resp.json()
    assert data["path"] == "path_2"
    assert data["router"] == "sarvam_prism"
    assert data["intent"] == "cooking_qa"
    assert data["answer_text"]
    assert data["audio_format"] == "mp3"
    assert data["audio_base64"] == "RkFLRV9NUDNfQVVESU8="
    assert calls == [
        "/speech-to-text",
        "/v2/systemone",
        "/v2/chat/completions",
        "/translate",
        "/text-to-speech",
    ]


def test_voice_command_low_confidence_next_step_does_not_advance() -> None:
    def handler(request: httpx.Request) -> httpx.Response:
        if request.url.path == "/speech-to-text":
            return httpx.Response(200, json={"transcript": "uhh ... sizzle ... hmm"})
        if request.url.path == "/v2/systemone":
            return httpx.Response(200, json=_prism_decision_json("next_step", confidence=0.35))
        if request.url.path == "/v2/chat/completions":
            return httpx.Response(
                200,
                json={"choices": [{"message": {"content": "Sorry, could you repeat that?"}}]},
            )
        if request.url.path == "/text-to-speech":
            return httpx.Response(200, json={"audios": ["RkFLRV9NUDM="]})
        raise AssertionError(f"Unexpected endpoint: {request.url.path}")

    transport = httpx.MockTransport(handler)
    real_cls = SarvamClient

    def client_factory(*args: Any, **kwargs: Any) -> SarvamClient:
        return real_cls(api_key="test-key", transport=transport)

    with (
        patch("app.routes.cook._fetch_recipe_or_404", return_value=_SAMPLE_RECIPE),
        patch("app.routes.cook.assert_recipe_safe_for_user", return_value=None),
        patch("app.routes.cook.fetch_user_safety_profile", return_value=(None, [], {})),
        patch("app.routes.cook.SarvamClient", side_effect=client_factory),
    ):
        client = TestClient(app)
        resp = client.post(
            "/api/v1/cook/voice-command",
            data={"recipe_id": "101", "current_step": "1", "lang": "en"},
            files={"audio": ("noise.wav", _make_fake_wav(), "audio/wav")},
        )

    assert resp.status_code == 200, resp.text
    data = resp.json()
    assert data["intent"] != "next_step"
    assert data["intent"] != "cancel_timer"
    assert data["router"] == "sarvam_prism"


def test_voice_command_stage_1_dietary_violation_blocks_before_ai() -> None:
    mock_client = AsyncMock()
    with (
        patch("app.routes.cook._fetch_recipe_or_404", return_value=_SAMPLE_RECIPE),
        patch(
            "app.routes.cook.assert_recipe_safe_for_user",
            side_effect=DietaryViolationError(
                recipe_id=101,
                recipe_title="Dal Tadka",
                missing_diet_tags=[],
                conflicting_allergens=["peanut"],
            ),
        ),
        patch("app.routes.cook.SarvamClient", return_value=mock_client) as mocked_cls,
    ):
        client = TestClient(app)
        resp = client.post(
            "/api/v1/cook/voice-command",
            data={"recipe_id": "101", "current_step": "1", "lang": "en", "user_id": "u-allergy"},
            files={"audio": ("cmd.wav", _make_fake_wav(), "audio/wav")},
        )

    assert resp.status_code == 403
    mocked_cls.assert_not_called()


def test_voice_command_text_only_skips_stt_and_returns_200() -> None:
    def handler(request: httpx.Request) -> httpx.Response:
        if request.url.path == "/speech-to-text":
            raise AssertionError("STT must be skipped when text is provided without audio.")
        if request.url.path == "/v2/systemone":
            return httpx.Response(200, json=_prism_decision_json("cooking_qa", confidence=0.92))
        if request.url.path == "/v2/chat/completions":
            return httpx.Response(
                200,
                json={"choices": [{"message": {"content": "Use roasted chana dal or pumpkin seeds."}}]},
            )
        if request.url.path == "/text-to-speech":
            return httpx.Response(200, json={"audios": ["RkFLRV9NUDM="]})
        raise AssertionError(f"Unexpected endpoint: {request.url.path}")

    transport = httpx.MockTransport(handler)
    real_cls = SarvamClient

    def client_factory(*args: Any, **kwargs: Any) -> SarvamClient:
        return real_cls(api_key="test-key", transport=transport)

    with (
        patch("app.routes.cook._fetch_recipe_or_404", return_value=_SAMPLE_RECIPE),
        patch("app.routes.cook.assert_recipe_safe_for_user", return_value=None),
        patch("app.routes.cook.fetch_user_safety_profile", return_value=(None, [], {})),
        patch("app.routes.cook.SarvamClient", side_effect=client_factory),
    ):
        client = TestClient(app)
        resp = client.post(
            "/api/v1/cook/voice-command",
            data={
                "recipe_id": "101",
                "current_step": "1",
                "lang": "en",
                "text": "what can I use instead of peanuts",
            },
        )

    assert resp.status_code == 200, resp.text
    data = resp.json()
    assert data["path"] == "path_2"
    assert data["intent"] == "cooking_qa"
    assert data["transcript"] == "what can I use instead of peanuts"
    assert "chana dal" in (data["answer_text"] or "").lower()


def test_voice_command_requires_audio_or_text() -> None:
    client = TestClient(app)
    resp = client.post(
        "/api/v1/cook/voice-command",
        data={"recipe_id": "101", "current_step": "1", "lang": "en"},
    )
    assert resp.status_code == 400
    assert "audio" in resp.json()["detail"].lower()


# ---------------------------------------------------------------------------
# Live non-destructive Sarvam Prism routing & latency benchmark gate
# ---------------------------------------------------------------------------


def test_live_prism_routing_and_latency() -> None:
    if not _is_real_key(os.getenv("SARVAM_API_KEY")):
        pytest.skip("SARVAM_API_KEY is missing or placeholder.")

    cases: list[tuple[str, str | None, int | None]] = [
        ("Agle step pe jao", "next_step", None),
        ("5 minute ka timer lagao", "set_timer", 300),
        ("Repeat that please", "repeat_step", None),
        ("Ruko ek second pause karo", "pause", None),
        ("Can I use ghee instead of butter here?", "cooking_qa", None),
        ("uhh ... sizzle ... hmm", None, None),  # noisy: must NOT be next_step or cancel_timer
    ]

    async def _run() -> tuple[list[int], int, bool]:
        latencies: list[int] = []
        passed = 0
        noisy_safe = True

        async with SarvamClient() as client:
            for text, expected_intent, expected_timer in cases:
                res = await client.route_prism(text)
                latencies.append(int(res["latency_ms"]))
                print(
                    f"  [PRISM] text={text!r} -> intent={res['intent']} "
                    f"conf={res['confidence']:.3f} timer={res['timer_seconds']} "
                    f"latency_ms={res['latency_ms']}"
                )
                if expected_intent is None:
                    ok = res["intent"] not in ("next_step", "cancel_timer")
                    noisy_safe = ok
                else:
                    ok = res["intent"] == expected_intent
                    if expected_timer is not None:
                        ok = ok and res["timer_seconds"] == expected_timer
                if ok:
                    passed += 1
        return (latencies, passed, noisy_safe)

    latencies, passed, noisy_safe = asyncio.run(_run())

    avg_ms = round(sum(latencies) / len(latencies))
    max_ms = max(latencies)
    print(
        f"[PHASE4_GATE] live_prism_ok=true accuracy={passed}/6 "
        f"avg_latency_ms={avg_ms} max_latency_ms={max_ms} noisy_safe={str(noisy_safe).lower()}"
    )
    assert noisy_safe, "Noisy kitchen clip must never trigger next_step or cancel_timer."
    assert passed == 6, f"Expected 6/6 Prism routing accuracy, got {passed}/6."
