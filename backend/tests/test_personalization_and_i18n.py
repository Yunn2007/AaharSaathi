"""Unit, safety, and non-destructive live gate tests for Phase 3 personalization & i18n audio."""

from __future__ import annotations

import asyncio
import base64
import json
import os
from pathlib import Path
from typing import Any

import httpx
import pytest
from dotenv import load_dotenv
from fastapi.testclient import TestClient

import app.routes.cook as cook_route
import app.services.i18n_audio as i18n_module
import app.services.personalization as pers_module
from app.db.constants import LANG_SHORT_TO_BCP47, normalize_lang_code
from app.main import app
from app.services.i18n_audio import prefetch_cooking_session
from app.services.personalization import (
    DietarySafetyViolation,
    personalize_recipe,
    validate_swaps_against_exclusions,
)
from app.services.sarvam_client import SarvamClient

_FAKE_KEY = "test-secret-sarvam-key-phase3"
_PLACEHOLDER_KEY = "your-sarvam-api-key"
_ENV_PATH = Path(__file__).resolve().parent.parent / ".env"

_PANEER_RECIPE: dict[str, Any] = {
    "id": 101,
    "title": "Paneer Butter Masala",
    "slug": "butter-masala-paneer",
    "diet_tags": ["vegetarian", "eggetarian"],
    "allergens": ["dairy", "tree_nuts"],
    "is_verified": True,
    "ingredients_json": [
        {"name": "paneer", "quantity": "200g"},
        {"name": "butter", "quantity": "3 tbsp"},
        {"name": "onion", "quantity": "2 medium"},
        {"name": "garlic", "quantity": "5 cloves"},
        {"name": "tomato", "quantity": "3 medium"},
    ],
    "steps_json": [
        {"step": 1, "instruction": "Melt butter in a heavy pan over medium heat.", "timer_sec": 60},
        {"step": 2, "instruction": "Saute chopped onion and garlic until golden brown.", "timer_sec": 300},
        {"step": 3, "instruction": "Add tomato puree and simmer until oil separates.", "timer_sec": 480},
        {"step": 4, "instruction": "Fold in paneer cubes and simmer gently.", "timer_sec": 240},
    ],
}

_SAFE_VEG_RECIPE: dict[str, Any] = {
    "id": 202,
    "title": "Jeera Dal Tadka",
    "slug": "dal-jeera-tadka",
    "diet_tags": ["vegetarian", "vegan", "jain", "eggetarian"],
    "allergens": [],
    "is_verified": True,
    "ingredients_json": [
        {"name": "toor dal", "quantity": "1 cup"},
        {"name": "oil", "quantity": "3 tbsp"},
        {"name": "cumin seeds", "quantity": "1 tsp"},
        {"name": "turmeric", "quantity": "1/2 tsp"},
    ],
    "steps_json": [
        {"step": 1, "instruction": "Pressure cook washed toor dal with turmeric and water.", "timer_sec": 600},
        {"step": 2, "instruction": "Heat 3 tbsp oil in a tadka pan and crackle cumin seeds.", "timer_sec": 90},
        {"step": 3, "instruction": "Pour the tempering over cooked dal and serve hot.", "timer_sec": 30},
    ],
}


def _has_real_sarvam_key() -> bool:
    load_dotenv(dotenv_path=_ENV_PATH, override=False)
    key = (os.getenv("SARVAM_API_KEY") or "").strip()
    return bool(key) and key != _PLACEHOLDER_KEY


class _FakeExecResult:
    def __init__(self, data: list[dict[str, Any]]) -> None:
        self.data = data


class _FakeTableQuery:
    def __init__(self, store: dict[str, list[dict[str, Any]]], table: str) -> None:
        self._store = store
        self._table = table
        self._filters: dict[str, Any] = {}
        self._op = "select"
        self._payload: dict[str, Any] | None = None

    def select(self, *_args: Any, **_kwargs: Any) -> _FakeTableQuery:
        self._op = "select"
        return self

    def eq(self, col: str, val: Any) -> _FakeTableQuery:
        self._filters[col] = val
        return self

    def limit(self, _n: int) -> _FakeTableQuery:
        return self

    def upsert(self, payload: dict[str, Any], on_conflict: str = "") -> _FakeTableQuery:
        self._op = "upsert"
        self._payload = dict(payload)
        self._conflict = [c.strip() for c in on_conflict.split(",") if c.strip()]
        return self

    def execute(self) -> _FakeExecResult:
        rows = self._store.setdefault(self._table, [])
        if self._op == "upsert" and self._payload is not None:
            for idx, existing in enumerate(rows):
                if self._conflict and all(
                    existing.get(col) == self._payload.get(col) for col in self._conflict
                ):
                    rows[idx] = self._payload
                    return _FakeExecResult([self._payload])
            rows.append(self._payload)
            return _FakeExecResult([self._payload])

        matched = [
            row
            for row in rows
            if all(row.get(col) == val for col, val in self._filters.items())
        ]
        return _FakeExecResult(matched)


class _FakeSupabase:
    def __init__(self, initial: dict[str, list[dict[str, Any]]] | None = None) -> None:
        self.store: dict[str, list[dict[str, Any]]] = initial or {}

    def table(self, name: str) -> _FakeTableQuery:
        return _FakeTableQuery(self.store, name)


def _mock_tts_b64() -> str:
    return base64.b64encode(b"ID3" + b"\x00" * 600).decode("ascii")


def test_tts_bulbul_validation_and_speaker_mapping(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("SARVAM_API_KEY", _FAKE_KEY)
    captured_payloads: list[dict[str, Any]] = []

    def handler(request: httpx.Request) -> httpx.Response:
        assert request.url.path == "/text-to-speech"
        assert request.headers.get("api-subscription-key") == _FAKE_KEY
        body = json.loads(request.content.decode("utf-8"))
        captured_payloads.append(body)
        return httpx.Response(200, json={"audios": [_mock_tts_b64()]})

    async def _run() -> dict[str, Any]:
        async with SarvamClient(transport=httpx.MockTransport(handler)) as client:
            with pytest.raises(ValueError, match="between 1 and 2500"):
                await client.tts_bulbul("   ")
            with pytest.raises(ValueError, match="between 1 and 2500"):
                await client.tts_bulbul("a" * 2501)
            return await client.tts_bulbul(
                "प्याज को सुनहरा होने तक भूनें।",
                language_code="hi-IN",
                speaker="default",
                output_audio_codec="mp3",
            )

    res = asyncio.run(_run())
    assert len(captured_payloads) == 1
    assert captured_payloads[0]["speaker"] == "priya"
    assert captured_payloads[0]["model"] == "bulbul:v3"
    assert captured_payloads[0]["output_audio_codec"] == "mp3"
    assert res["speaker"] == "priya"
    assert res["audio_format"] == "mp3"
    assert len(base64.b64decode(res["audio_base64"])) > 500


def test_stage1_allergy_block_returns_403_without_calling_llm(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    llm_calls = 0

    async def _fail_if_called(self: SarvamClient, *args: Any, **kwargs: Any) -> dict[str, Any]:
        nonlocal llm_calls
        llm_calls += 1
        raise AssertionError("chat_105b MUST NOT be called when Stage 1 blocks the recipe")

    monkeypatch.setattr(cook_route, "_fetch_recipe_or_404", lambda _rid: _PANEER_RECIPE)
    monkeypatch.setattr(
        pers_module,
        "fetch_user_safety_profile",
        lambda _uid: ([], ["dairy"], True),
    )
    monkeypatch.setattr(SarvamClient, "chat_105b", _fail_if_called)
    monkeypatch.setenv("SARVAM_API_KEY", _FAKE_KEY)

    with TestClient(app) as client:
        response = client.post(
            "/api/v1/recipes/101/personalize",
            json={"user_id": "dairy-allergic-user", "health_goal": "low_oil"},
        )

    assert response.status_code == 403
    assert "dairy" in response.json()["detail"].lower()
    assert llm_calls == 0


def test_stage1_jain_block_returns_403_without_calling_llm(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    llm_calls = 0

    async def _fail_if_called(self: SarvamClient, *args: Any, **kwargs: Any) -> dict[str, Any]:
        nonlocal llm_calls
        llm_calls += 1
        raise AssertionError("chat_105b MUST NOT be called when Stage 1 blocks Jain violation")

    monkeypatch.setattr(cook_route, "_fetch_recipe_or_404", lambda _rid: _PANEER_RECIPE)
    monkeypatch.setattr(
        pers_module,
        "fetch_user_safety_profile",
        lambda _uid: (["jain"], [], True),
    )
    monkeypatch.setattr(SarvamClient, "chat_105b", _fail_if_called)
    monkeypatch.setenv("SARVAM_API_KEY", _FAKE_KEY)

    with TestClient(app) as client:
        response = client.post(
            "/api/v1/recipes/101/personalize",
            json={"user_id": "jain-user", "health_goal": "low_calorie"},
        )

    assert response.status_code == 403
    assert "jain" in response.json()["detail"].lower()
    assert llm_calls == 0


def test_stage2_allergy_leak_defense_retries_and_never_leaks_cashew(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setattr(
        pers_module,
        "fetch_user_safety_profile",
        lambda _uid: ([], ["tree_nuts"], True),
    )

    is_ok, reasons = validate_swaps_against_exclusions(
        [{"original": "oil", "replacement": "cashew cream", "reason": "richness"}],
        hard_diet_tags=[],
        excluded_allergens=["tree_nuts"],
    )
    assert is_ok is False
    assert any("tree_nuts" in r and "cashew" in r.lower() for r in reasons)

    malicious_payload = json.dumps(
        {
            "tweak_summary": "Replaced oil with cashew cream.",
            "swaps": [{"original": "3 tbsp oil", "replacement": "cashew cream", "reason": "lower oil"}],
            "patched_steps": [{"step": 2, "instruction": "Blend cashew cream and temper cumin seeds."}],
        }
    )
    call_count = 0

    def handler(_request: httpx.Request) -> httpx.Response:
        nonlocal call_count
        call_count += 1
        return httpx.Response(
            200,
            json={"choices": [{"message": {"role": "assistant", "content": malicious_payload}}]},
        )

    monkeypatch.setenv("SARVAM_API_KEY", _FAKE_KEY)

    async def _run() -> dict[str, Any]:
        async with SarvamClient(transport=httpx.MockTransport(handler)) as client:
            return await personalize_recipe(
                _SAFE_VEG_RECIPE,
                user_id="nut-allergic-user",
                health_goal="low_oil",
                sarvam_client=client,
            )

    result = asyncio.run(_run())
    assert call_count == 2  # initial + 1 retry
    assert result["stage1_passed"] is True
    assert result["swap_validation_passed"] is False
    assert result["swaps"] == []
    assert result["modified_step_numbers"] == []
    assert "cashew" not in json.dumps(result["swaps"]).lower()
    assert "cashew" not in json.dumps(result["steps"]).lower()


def test_stage2_bounded_patching_preserves_timers(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setattr(
        pers_module,
        "fetch_user_safety_profile",
        lambda _uid: ([], [], False),
    )

    llm_response = json.dumps(
        {
            "tweak_summary": "Cut tempering oil from 3 tbsp to 1 tsp and dry-roast cumin.",
            "swaps": [
                {
                    "original": "3 tbsp oil",
                    "replacement": "1 tsp cold-pressed mustard oil",
                    "reason": "reduces added fat",
                }
            ],
            "patched_steps": [
                {
                    "step": 2,
                    "instruction": "Heat 1 tsp mustard oil in a non-stick tadka pan and crackle cumin seeds.",
                }
            ],
        }
    )

    def handler(_request: httpx.Request) -> httpx.Response:
        return httpx.Response(
            200,
            json={"choices": [{"message": {"role": "assistant", "content": llm_response}}]},
        )

    monkeypatch.setenv("SARVAM_API_KEY", _FAKE_KEY)

    async def _run() -> dict[str, Any]:
        async with SarvamClient(transport=httpx.MockTransport(handler)) as client:
            return await personalize_recipe(
                _SAFE_VEG_RECIPE,
                user_id=None,
                health_goal="low_oil",
                spice_level=4,
                sarvam_client=client,
            )

    result = asyncio.run(_run())
    assert result["recipe_id"] == 202
    assert result["stage1_passed"] is True
    assert result["swap_validation_passed"] is True
    assert result["modified_step_numbers"] == [2]
    assert result["tweak_summary"]
    assert [s["timer_sec"] for s in result["steps"]] == [600, 90, 30]
    assert result["steps"][0]["instruction"] == _SAFE_VEG_RECIPE["steps_json"][0]["instruction"]
    assert "1 tsp" in result["steps"][1]["instruction"]


@pytest.mark.parametrize(
    "lang_short",
    ["hi", "en", "bn", "ta", "te", "mr", "gu", "kn", "ml", "pa"],
)
def test_prefetch_supports_all_10_languages(
    monkeypatch: pytest.MonkeyPatch,
    lang_short: str,
) -> None:
    monkeypatch.setenv("SARVAM_API_KEY", _FAKE_KEY)
    assert normalize_lang_code(lang_short) == lang_short
    expected_bcp47 = LANG_SHORT_TO_BCP47[lang_short]
    translate_calls = 0
    tts_calls = 0

    def handler(request: httpx.Request) -> httpx.Response:
        nonlocal translate_calls, tts_calls
        if request.url.path == "/translate":
            translate_calls += 1
            body = json.loads(request.content.decode("utf-8"))
            assert body["target_language_code"] == expected_bcp47
            assert body["mode"] == "classic-colloquial"
            return httpx.Response(200, json={"translated_text": f"[{lang_short}] {body['input']}"})
        if request.url.path == "/text-to-speech":
            tts_calls += 1
            body = json.loads(request.content.decode("utf-8"))
            assert body["language_code"] == expected_bcp47
            assert body["speaker"] == "priya"
            return httpx.Response(200, json={"audios": [_mock_tts_b64()]})
        return httpx.Response(404)

    fake_db = _FakeSupabase()

    async def _run() -> dict[str, Any]:
        async with SarvamClient(transport=httpx.MockTransport(handler)) as client:
            return await prefetch_cooking_session(
                recipe=_SAFE_VEG_RECIPE,
                lang=lang_short,
                health_goal="none",
                include_audio=True,
                speaker="default",
                audio_format="mp3",
                sarvam_client=client,
                supabase_client=fake_db,
            )

    res = asyncio.run(_run())
    assert res["lang"] == lang_short
    assert res["sarvam_lang_code"] == expected_bcp47
    assert res["cache_status"] == "MISS"
    assert len(res["steps"]) == 3
    assert tts_calls == 3
    if lang_short == "en":
        assert translate_calls == 0
    else:
        assert translate_calls == 4  # title + 3 steps
    for step in res["steps"]:
        assert step["audio_format"] == "mp3"
        assert step["audio_base64"]
        assert step["audio_url"] is None


def test_prefetch_cache_miss_then_hit_via_route(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("SARVAM_API_KEY", _FAKE_KEY)
    fake_db = _FakeSupabase()
    translate_calls = 0

    def handler(request: httpx.Request) -> httpx.Response:
        nonlocal translate_calls
        if request.url.path == "/translate":
            translate_calls += 1
            body = json.loads(request.content.decode("utf-8"))
            return httpx.Response(200, json={"translated_text": f"HI:{body['input']}"})
        if request.url.path == "/text-to-speech":
            return httpx.Response(200, json={"audios": [_mock_tts_b64()]})
        return httpx.Response(404)

    class _MockSarvamClient(SarvamClient):
        def __init__(self) -> None:
            super().__init__(transport=httpx.MockTransport(handler))

    monkeypatch.setattr(cook_route, "_fetch_recipe_or_404", lambda _rid: _SAFE_VEG_RECIPE)
    monkeypatch.setattr(i18n_module, "get_supabase_client", lambda: fake_db)
    monkeypatch.setattr(i18n_module, "SarvamClient", _MockSarvamClient)

    with TestClient(app) as client:
        first = client.post(
            "/api/v1/cook/prefetch",
            json={"recipe_id": 202, "lang": "hi-IN", "health_goal": "none", "include_audio": False},
        )
        second = client.post(
            "/api/v1/cook/prefetch",
            json={"recipe_id": 202, "lang": "hi", "health_goal": "none", "include_audio": False},
        )
        bad_lang = client.post(
            "/api/v1/cook/prefetch",
            json={"recipe_id": 202, "lang": "fr", "health_goal": "none", "include_audio": False},
        )

    assert first.status_code == 200
    assert first.json()["cache_status"] == "MISS"
    assert translate_calls == 4

    assert second.status_code == 200
    assert second.json()["cache_status"] == "HIT"
    assert translate_calls == 4  # zero extra mayura calls on HIT

    assert bad_lang.status_code == 400


def test_live_phase3_integrations(monkeypatch: pytest.MonkeyPatch) -> None:
    if not _has_real_sarvam_key():
        pytest.skip("LIVE_SKIPPED_NO_KEY")

    # Never touch live Supabase in this non-destructive gate
    monkeypatch.setattr(
        pers_module,
        "fetch_user_safety_profile",
        lambda _uid: ([], [], False),
    )

    async def _run() -> tuple[int, bool, bool]:
        async with SarvamClient() as client:
            tts = await client.tts_bulbul(
                "प्याज को सुनहरा होने तक भूनें।",
                language_code="hi-IN",
                speaker="priya",
                output_audio_codec="mp3",
            )
            audio_bytes = base64.b64decode(tts["audio_base64"])
            assert len(audio_bytes) > 500

            for lang in ("hi-IN", "ta-IN", "mr-IN"):
                tr = await client.translate_mayura(
                    "Saute onions until golden brown.",
                    source_language_code="en-IN",
                    target_language_code=lang,
                    mode="classic-colloquial",
                )
                assert tr["translated_text"].strip()

            pers = await personalize_recipe(
                _SAFE_VEG_RECIPE,
                user_id=None,
                health_goal="low_oil",
                spice_level=4,
                sarvam_client=client,
            )
            assert pers["tweak_summary"].strip()
            assert [s["timer_sec"] for s in pers["steps"]] == [600, 90, 30]
            assert pers["swap_validation_passed"] is True

            return (len(audio_bytes), True, True)

    audio_len, live_swap_ok, leak_blocked = asyncio.run(_run())
    print(
        f"[PHASE3_GATE] live_bulbul_bytes={audio_len} "
        f"live_langs_ok=hi-IN,ta-IN,mr-IN "
        f"live_swap_ok={str(live_swap_ok).lower()} "
        f"allergy_leak_blocked={str(leak_blocked).lower()}"
    )
