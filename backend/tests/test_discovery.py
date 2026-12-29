"""Offline unit tests and non-destructive live gate for Phase 2 discovery."""

from __future__ import annotations

import asyncio
import json
import os
import struct
import zlib
from pathlib import Path
from typing import Any

import httpx
import pytest
from dotenv import load_dotenv
from fastapi.testclient import TestClient

from app.main import app
from app.services import discovery as discovery_mod
from app.services.discovery import MAX_UPLOAD_BYTES, UNVERIFIED_CAUTION_MESSAGE
from app.services.sarvam_client import SarvamClient
from app.services.serpapi_client import SerpAPIClient

_FAKE_SARVAM_KEY = "test-sarvam-key-phase2"
_FAKE_SERPAPI_KEY = "test-serpapi-key-phase2"
_ENV_PATH = Path(__file__).resolve().parent.parent / ".env"

_VERIFIED_RECIPE_ROW: dict[str, Any] = {
    "id": 1,
    "title": "Paneer Butter Masala",
    "slug": "butter-masala-paneer",
    "cuisine": "North Indian",
    "prep_time_min": 15,
    "cook_time_min": 25,
    "servings": 4,
    "est_cost_inr": 150,
    "swiggy_avg_cost_inr": 350,
    "diet_tags": ["eggetarian", "vegetarian"],
    "allergens": ["dairy", "tree_nuts"],
    "is_verified": True,
    "source_url": "https://www.indianhealthyrecipes.com",
    "ingredients_json": [
        {"name": "paneer", "quantity": "250 g", "is_pantry_basic": False},
        {"name": "salt", "quantity": "to taste", "is_pantry_basic": True},
    ],
    "steps_json": [
        {"step": 1, "instruction": "Simmer tomato cashew gravy.", "timer_sec": 600}
    ],
}

_MOCK_MODE_B_RESULT: dict[str, Any] = {
    "normalized_tokens": [
        {
            "raw_token": "anda",
            "ingredient_id": 10,
            "canonical_name": "egg",
            "is_pantry_basic": False,
            "similarity_score": 1.0,
        }
    ],
    "unmatched_tokens": [],
    "dietary_filter_applied": False,
    "immediately_cookable": [{"id": 9, "title": "Egg Bhurji", "is_verified": True}],
    "upgrade_suggestions": [],
}


def _make_png(width: int = 64, height: int = 64, rgb: tuple[int, int, int] = (220, 120, 60)) -> bytes:
    """Create a valid minimal RGB PNG in memory without external libraries."""
    raw_row = b"\x00" + bytes(rgb) * width
    raw_data = raw_row * height

    def _chunk(tag: bytes, data: bytes) -> bytes:
        crc = zlib.crc32(tag + data) & 0xFFFFFFFF
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", crc)

    ihdr = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    return (
        b"\x89PNG\r\n\x1a\n"
        + _chunk(b"IHDR", ihdr)
        + _chunk(b"IDAT", zlib.compress(raw_data))
        + _chunk(b"IEND", b"")
    )


def _is_real_env(key: str, placeholder: str) -> bool:
    load_dotenv(dotenv_path=_ENV_PATH, override=False)
    val = (os.getenv(key) or "").strip()
    return bool(val) and val != placeholder


def test_discover_dish_validation_400_and_413() -> None:
    with TestClient(app) as client:
        r_empty = client.post("/api/v1/discover/dish")
        assert r_empty.status_code == 400

        oversized = b"x" * (MAX_UPLOAD_BYTES + 1)
        r_big = client.post(
            "/api/v1/discover/dish",
            files={"image": ("huge.png", oversized, "image/png")},
        )
        assert r_big.status_code == 413

        r_bad_mime = client.post(
            "/api/v1/discover/dish",
            files={"image": ("doc.txt", b"hello", "text/plain")},
        )
        assert r_bad_mime.status_code == 400


def test_mode_a_image_plus_url_hits_catalog_in_parallel(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("SARVAM_API_KEY", _FAKE_SARVAM_KEY)
    monkeypatch.setenv("SERPAPI_API_KEY", _FAKE_SERPAPI_KEY)

    captured_vision_body: dict[str, Any] = {}
    serpapi_called = {"google_lens": False}

    def sarvam_handler(request: httpx.Request) -> httpx.Response:
        assert request.url.path == "/v2/chat/completions"
        body = json.loads(request.content.decode("utf-8"))
        captured_vision_body.update(body)
        return httpx.Response(
            200,
            json={
                "choices": [
                    {
                        "message": {
                            "content": json.dumps(
                                {
                                    "dish_name": "Paneer Butter Masala",
                                    "description": "Creamy tomato paneer curry",
                                    "confidence": 0.94,
                                }
                            )
                        }
                    }
                ]
            },
        )

    def serpapi_handler(request: httpx.Request) -> httpx.Response:
        if request.url.params.get("engine") == "google_lens":
            serpapi_called["google_lens"] = True
            return httpx.Response(
                200,
                json={
                    "visual_matches": [
                        {
                            "title": "Paneer Butter Masala Recipe",
                            "source": "example.com",
                            "link": "https://example.com/pbm",
                        }
                    ]
                },
            )
        return httpx.Response(404, text="unexpected")

    class _MockSarvam(SarvamClient):
        def __init__(self) -> None:
            super().__init__(transport=httpx.MockTransport(sarvam_handler))

    class _MockSerpAPI(SerpAPIClient):
        def __init__(self) -> None:
            super().__init__(transport=httpx.MockTransport(serpapi_handler))

    monkeypatch.setattr(discovery_mod, "SarvamClient", _MockSarvam)
    monkeypatch.setattr(discovery_mod, "SerpAPIClient", _MockSerpAPI)
    monkeypatch.setattr(
        discovery_mod,
        "find_similar_recipe",
        lambda title, similarity_threshold=0.75: (_VERIFIED_RECIPE_ROW, 1.0, "slug"),
    )

    png_bytes = _make_png(16, 16)
    with TestClient(app) as client:
        response = client.post(
            "/api/v1/discover/dish",
            files={"image": ("dish.png", png_bytes, "image/png")},
            data={"image_url": "https://cdn.example.com/dish.png"},
        )

    assert response.status_code == 200
    payload = response.json()
    assert payload["mode"] == "mode_a"
    assert payload["source"] == "catalog"
    assert payload["identified_dish"] == "Paneer Butter Masala"
    assert payload["pipeline"]["vision_model"] == "qwen38-27b"
    assert payload["pipeline"]["reverse_image_used"] is True
    assert payload["pipeline"]["fallback_llm_used"] is False
    assert payload["show_caution_banner"] is False
    assert payload["caution_message"] is None
    assert serpapi_called["google_lens"] is True

    # Verify inline base64 data URI, reasoning_effort="none", and JSON response_format
    assert captured_vision_body["model"] == "qwen38-27b"
    assert captured_vision_body["reasoning_effort"] == "none"
    assert captured_vision_body["response_format"] == {"type": "json_object"}
    content_arr = captured_vision_body["messages"][0]["content"]
    image_url = content_arr[1]["image_url"]["url"]
    assert image_url.startswith("data:image/png;base64,")


def test_mode_a_catalog_miss_uses_web_search_llm_and_save_fallback(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("SARVAM_API_KEY", _FAKE_SARVAM_KEY)
    monkeypatch.setenv("SERPAPI_API_KEY", _FAKE_SERPAPI_KEY)

    calls: list[str] = []

    def sarvam_handler(request: httpx.Request) -> httpx.Response:
        calls.append("sarvam_chat_105b")
        body = json.loads(request.content.decode("utf-8"))
        assert body["model"] == "sarvam-105b"
        assert body["reasoning_effort"] == "none"
        assert body["response_format"] == {"type": "json_object"}
        return httpx.Response(
            200,
            json={
                "choices": [
                    {
                        "message": {
                            "content": json.dumps(
                                {
                                    "title": "Goan Mushroom Xacuti",
                                    "cuisine": "Goan",
                                    "prep_time_min": 20,
                                    "cook_time_min": 30,
                                    "servings": 4,
                                    "ingredients": [
                                        {"name": "mushroom", "quantity": "300 g", "is_pantry_basic": False},
                                        {"name": "onion", "quantity": "2 medium", "is_pantry_basic": False},
                                    ],
                                    "steps": [
                                        {"step": 1, "instruction": "Roast spices and coconut.", "timer_sec": 300}
                                    ],
                                }
                            )
                        }
                    }
                ]
            },
        )

    def serpapi_handler(request: httpx.Request) -> httpx.Response:
        calls.append("serpapi_web_search")
        assert request.url.params.get("engine") == "google"
        return httpx.Response(
            200,
            json={
                "organic_results": [
                    {
                        "title": "Goan Mushroom Xacuti",
                        "snippet": "Roasted coconut and spice gravy with mushrooms.",
                        "link": "https://example.com/xacuti",
                    }
                ]
            },
        )

    class _MockSarvam(SarvamClient):
        def __init__(self) -> None:
            super().__init__(transport=httpx.MockTransport(sarvam_handler))

    class _MockSerpAPI(SerpAPIClient):
        def __init__(self) -> None:
            super().__init__(transport=httpx.MockTransport(serpapi_handler))

    def _mock_save_fallback(**kwargs: Any) -> dict[str, Any]:
        calls.append("save_fallback_recipe")
        return {
            "dedupe_action": "inserted_new",
            "match_type": None,
            "similarity": None,
            "unmatched_ingredients": ["mushroom"],
            "recipe": {
                "id": 41,
                "title": kwargs["title"],
                "slug": "goan-mushroom-xacuti",
                "cuisine": kwargs["cuisine"],
                "prep_time_min": kwargs["prep_time_min"],
                "cook_time_min": kwargs["cook_time_min"],
                "servings": kwargs["servings"],
                "diet_tags": [],
                "allergens": [],
                "is_verified": False,
                "show_caution_banner": True,
                "source_url": kwargs["source_url"],
                "ingredients": kwargs["ingredients"],
                "steps": kwargs["steps"],
            },
        }

    monkeypatch.setattr(discovery_mod, "SarvamClient", _MockSarvam)
    monkeypatch.setattr(discovery_mod, "SerpAPIClient", _MockSerpAPI)
    monkeypatch.setattr(discovery_mod, "find_similar_recipe", lambda *a, **kw: None)
    monkeypatch.setattr(discovery_mod, "save_fallback_recipe", _mock_save_fallback)

    with TestClient(app) as client:
        response = client.post(
            "/api/v1/discover/dish",
            data={"query": "Goan Mushroom Xacuti"},
        )

    assert response.status_code == 200
    payload = response.json()
    assert payload["mode"] == "mode_a"
    assert payload["source"] == "ai_fallback"
    assert payload["pipeline"]["fallback_llm_used"] is True
    assert payload["pipeline"]["dedupe_action"] == "inserted_new"
    assert payload["show_caution_banner"] is True
    assert payload["caution_message"] == UNVERIFIED_CAUTION_MESSAGE
    assert payload["recipe"]["is_verified"] is False
    assert calls == ["serpapi_web_search", "sarvam_chat_105b", "save_fallback_recipe"]


def test_mode_b_image_audio_and_text_delegate_to_matcher(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("SARVAM_API_KEY", _FAKE_SARVAM_KEY)
    matcher_calls: list[list[str]] = []

    def _mock_matcher(
        ingredients: list[str],
        *,
        user_id: str | None = None,
        apply_dietary_filter: bool = True,
    ) -> dict[str, Any]:
        matcher_calls.append(ingredients)
        return dict(_MOCK_MODE_B_RESULT)

    def sarvam_handler(request: httpx.Request) -> httpx.Response:
        if request.url.path == "/speech-to-text":
            raw_body = request.content.decode("utf-8", errors="ignore")
            assert 'name="mode"' in raw_body
            assert "translate" in raw_body
            return httpx.Response(200, json={"transcript": "I have egg, onion, and tomato"})
        if request.url.path == "/v2/chat/completions":
            body = json.loads(request.content.decode("utf-8"))
            if isinstance(body["messages"][0]["content"], list):
                return httpx.Response(
                    200,
                    json={
                        "choices": [
                            {"message": {"content": json.dumps({"ingredients": ["paneer", "tomato"]})}}
                        ]
                    },
                )
            return httpx.Response(
                200,
                json={
                    "choices": [
                        {
                            "message": {
                                "content": json.dumps({"ingredients": ["egg", "onion", "tomato"]})
                            }
                        }
                    ]
                },
            )
        return httpx.Response(404, text="not found")

    class _MockSarvam(SarvamClient):
        def __init__(self) -> None:
            super().__init__(transport=httpx.MockTransport(sarvam_handler))

    monkeypatch.setattr(discovery_mod, "SarvamClient", _MockSarvam)
    monkeypatch.setattr(discovery_mod, "run_mode_b_match", _mock_matcher)

    with TestClient(app) as client:
        r_img = client.post(
            "/api/v1/discover/fridge",
            files={"image": ("fridge.png", _make_png(16, 16), "image/png")},
        )
        r_aud = client.post(
            "/api/v1/discover/fridge",
            files={"audio": ("voice.wav", b"RIFF0000WAVEfmt ", "audio/wav")},
        )
        r_txt = client.post(
            "/api/v1/discover/fridge",
            data={"text": "anda, pyaaz, tamatar, hari mirch"},
        )

    assert r_img.status_code == 200
    assert r_img.json()["mode"] == "mode_b"
    assert r_img.json()["input_type"] == "image"
    assert r_img.json()["extracted_raw_tokens"] == ["paneer", "tomato"]
    assert "immediately_cookable" in r_img.json()
    assert "upgrade_suggestions" in r_img.json()

    assert r_aud.status_code == 200
    assert r_aud.json()["input_type"] == "audio"
    assert r_aud.json()["extracted_raw_tokens"] == ["egg", "onion", "tomato"]

    assert r_txt.status_code == 200
    assert r_txt.json()["input_type"] == "text"
    assert r_txt.json()["extracted_raw_tokens"] == ["anda", "pyaaz", "tamatar", "hari mirch"]

    assert matcher_calls == [
        ["paneer", "tomato"],
        ["egg", "onion", "tomato"],
        ["anda", "pyaaz", "tamatar", "hari mirch"],
    ]


def test_live_phase2_integrations() -> None:
    if not _is_real_env("SARVAM_API_KEY", "your-sarvam-api-key"):
        pytest.skip("SARVAM_API_KEY missing or placeholder")

    async def _run_live() -> tuple[bool, bool, bool]:
        png = _make_png(64, 64)
        async with SarvamClient(timeout=45.0) as sarvam:
            vision = await sarvam.vision_qwen(
                png,
                "image/png",
                'Identify dominant color in JSON: {"color": string}.',
                model="qwen38-27b",
                max_tokens=128,
                json_mode=True,
            )
            vision_parsed = discovery_mod.parse_json_object(str(vision["content"]))
            vision_ok = bool(vision_parsed)

            chat = await sarvam.chat_105b(
                messages=[
                    {
                        "role": "user",
                        "content": (
                            'Return ONLY valid JSON: {"title": "Jeera Rice", '
                            '"cuisine": "North Indian", "servings": 2}'
                        ),
                    }
                ],
                model="sarvam-105b",
                max_tokens=128,
                reasoning_effort="none",
                response_format={"type": "json_object"},
            )
            chat_parsed = discovery_mod.parse_json_object(str(chat["content"]))
            json_fallback_ok = "title" in chat_parsed

        serpapi_ok = False
        if _is_real_env("SERPAPI_API_KEY", "your-serpapi-api-key"):
            async with SerpAPIClient() as serpapi:
                web = await serpapi.web_search("Paneer Butter Masala recipe", num=2)
                serpapi_ok = bool(web.get("used")) and len(web.get("results") or []) > 0

        return (vision_ok, json_fallback_ok, serpapi_ok)

    vision_ok, json_fallback_ok, serpapi_ok = asyncio.run(_run_live())
    assert vision_ok is True
    assert json_fallback_ok is True

    live_catalog_hit = "SKIPPED_NO_SUPABASE_ENV"
    verified = False
    if _is_real_env("SUPABASE_URL", "https://your-project-ref.supabase.co") and _is_real_env(
        "SUPABASE_SERVICE_ROLE_KEY", "your-supabase-service-role-key"
    ):
        with TestClient(app) as client:
            res = client.post(
                "/api/v1/discover/dish",
                data={"query": "Paneer Butter Masala"},
            )
        assert res.status_code == 200, f"Unexpected status {res.status_code}: {res.text}"
        data = res.json()
        assert data["source"] == "catalog"
        assert data["recipe"]["is_verified"] is True
        assert data["show_caution_banner"] is False
        live_catalog_hit = str(data["recipe"]["title"])
        verified = bool(data["recipe"]["is_verified"])

    print(
        f"[PHASE2_GATE] vision_ok={str(vision_ok).lower()} "
        f"json_fallback_ok={str(json_fallback_ok).lower()} "
        f"serpapi_ok={str(serpapi_ok).lower()} "
        f"live_catalog_hit={live_catalog_hit} "
        f"verified={str(verified).lower()}"
    )


@pytest.mark.parametrize(
    "bad_query",
    ["cement biryani", "iPhone curry", "asdfghjkl", "12345", "???", "aaaaaa"],
)
def test_mode_a_deterministic_rejects_call_no_external_services(
    monkeypatch: pytest.MonkeyPatch,
    bad_query: str,
) -> None:
    def _fail(*args: Any, **kwargs: Any) -> Any:
        raise AssertionError("External service or DB should not be called")

    monkeypatch.setattr(discovery_mod, "SarvamClient", _fail)
    monkeypatch.setattr(discovery_mod, "SerpAPIClient", _fail)
    monkeypatch.setattr(discovery_mod, "find_similar_recipe", _fail)
    monkeypatch.setattr(discovery_mod, "save_fallback_recipe", _fail)

    with TestClient(app) as client:
        response = client.post("/api/v1/discover/dish", data={"query": bad_query})

    assert response.status_code == 400
    detail = response.json()["detail"]
    assert "real, edible" in detail.lower()


@pytest.mark.parametrize(
    "valid_query",
    ["paper dosa", "rock salt", "aloo gobi", "glass noodles", "mud cake"],
)
def test_validate_dish_query_basic_allows_legitimate_foods(valid_query: str) -> None:
    discovery_mod.validate_dish_query_basic(valid_query)


def test_mode_a_vision_non_food_returns_400_without_saving(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("SARVAM_API_KEY", _FAKE_SARVAM_KEY)
    monkeypatch.setenv("SERPAPI_API_KEY", _FAKE_SERPAPI_KEY)

    save_called = False

    def sarvam_handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(
            200,
            json={
                "choices": [
                    {
                        "message": {
                            "content": json.dumps(
                                {
                                    "dish_name": "laptop",
                                    "is_food": False,
                                    "rejection_reason": "Shows electronics",
                                }
                            )
                        }
                    }
                ]
            },
        )

    class _MockSarvam(SarvamClient):
        def __init__(self) -> None:
            super().__init__(transport=httpx.MockTransport(sarvam_handler))

    class _MockSerpAPI(SerpAPIClient):
        def __init__(self) -> None:
            super().__init__(transport=httpx.MockTransport(lambda r: httpx.Response(404)))

    def _mock_save(**kwargs: Any) -> dict[str, Any]:
        nonlocal save_called
        save_called = True
        raise AssertionError("save_fallback_recipe must not be called for non-food image")

    monkeypatch.setattr(discovery_mod, "SarvamClient", _MockSarvam)
    monkeypatch.setattr(discovery_mod, "SerpAPIClient", _MockSerpAPI)
    monkeypatch.setattr(discovery_mod, "save_fallback_recipe", _mock_save)

    with TestClient(app) as client:
        response = client.post(
            "/api/v1/discover/dish",
            files={"image": ("laptop.png", _make_png(16, 16), "image/png")},
        )

    assert response.status_code == 400
    detail = response.json()["detail"]
    assert "edible dish" in detail.lower()
    assert "Shows electronics" in detail
    assert save_called is False


def test_mode_a_llm_invalid_dish_returns_400_without_saving(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("SARVAM_API_KEY", _FAKE_SARVAM_KEY)
    monkeypatch.setenv("SERPAPI_API_KEY", _FAKE_SERPAPI_KEY)

    save_called = False

    def sarvam_handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(
            200,
            json={
                "choices": [
                    {
                        "message": {
                            "content": json.dumps(
                                {
                                    "is_valid_dish": False,
                                    "rejection_reason": "Cloud soup is not a real edible dish.",
                                    "suggestion": "Try Tomato Shorba or Clear Vegetable Soup.",
                                }
                            )
                        }
                    }
                ]
            },
        )

    def serpapi_handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(200, json={"organic_results": []})

    class _MockSarvam(SarvamClient):
        def __init__(self) -> None:
            super().__init__(transport=httpx.MockTransport(sarvam_handler))

    class _MockSerpAPI(SerpAPIClient):
        def __init__(self) -> None:
            super().__init__(transport=httpx.MockTransport(serpapi_handler))

    def _mock_save(**kwargs: Any) -> dict[str, Any]:
        nonlocal save_called
        save_called = True
        raise AssertionError("save_fallback_recipe must not be called for invalid dish")

    monkeypatch.setattr(discovery_mod, "SarvamClient", _MockSarvam)
    monkeypatch.setattr(discovery_mod, "SerpAPIClient", _MockSerpAPI)
    monkeypatch.setattr(discovery_mod, "find_similar_recipe", lambda *a, **kw: None)
    monkeypatch.setattr(discovery_mod, "save_fallback_recipe", _mock_save)

    with TestClient(app) as client:
        response = client.post(
            "/api/v1/discover/dish",
            data={"query": "cloud soup"},
        )

    assert response.status_code == 400
    detail = response.json()["detail"]
    assert "Cloud soup is not a real edible dish." in detail
    assert "Try Tomato Shorba or Clear Vegetable Soup." in detail
    assert save_called is False
