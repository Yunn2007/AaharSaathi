"""Phase 5 (Day 5) E2E Ship Gate: OpenAPI contract, 10 Indian languages & live Vercel check."""

from __future__ import annotations

import asyncio
import inspect
import os
import time

import httpx
import pytest
from dotenv import load_dotenv

from app.db.constants import LANG_SHORT_TO_BCP47
from app.main import app
from app.services.sarvam_client import SarvamClient

load_dotenv()

_REQUIRED_OPENAPI_PATHS: tuple[str, ...] = (
    "/health",
    "/api/v1/debug/db-ping",
    "/api/v1/debug/ping-ai",
    "/api/v1/users/preferences",
    "/api/v1/recipes/search",
    "/api/v1/recipes/match-ingredients",
    "/api/v1/discover/dish",
    "/api/v1/discover/fridge",
    "/api/v1/recipes/{recipe_id}/personalize",
    "/api/v1/cook/prefetch",
    "/api/v1/cook/voice-command",
)

_REQUIRED_SARVAM_METHODS: tuple[str, ...] = (
    "chat_105b",
    "vision_qwen",
    "translate_mayura",
    "stt_saaras",
    "tts_bulbul",
    "route_prism",
)

_PROD_BASE_URL = "https://aahar-saathi.vercel.app"


def _has_real_sarvam_key() -> bool:
    key = (os.getenv("SARVAM_API_KEY") or "").strip()
    return bool(key) and not key.startswith("your-")


def test_all_6_sarvam_products_wired_and_importable() -> None:
    """Offline contract check for FastAPI OpenAPI routes, all 6 Sarvam methods & languages."""
    schema = app.openapi()
    paths = set(schema.get("paths", {}).keys())
    missing_paths = [p for p in _REQUIRED_OPENAPI_PATHS if p not in paths]
    assert not missing_paths, f"Missing OpenAPI paths: {missing_paths}"

    for method_name in _REQUIRED_SARVAM_METHODS:
        method = getattr(SarvamClient, method_name, None)
        assert callable(method), f"SarvamClient.{method_name} is missing or not callable"
        assert inspect.iscoroutinefunction(method), (
            f"SarvamClient.{method_name} must be async"
        )
        source = inspect.getsource(method)
        assert "NotImplementedError" not in source, (
            f"SarvamClient.{method_name} must not raise NotImplementedError"
        )

    assert len(LANG_SHORT_TO_BCP47) >= 10, (
        f"Expected >= 10 languages in LANG_SHORT_TO_BCP47, got {len(LANG_SHORT_TO_BCP47)}"
    )


def test_live_all_10_indian_languages_mayura() -> None:
    """Live non-destructive Mayura translation check across all non-English languages."""
    if not _has_real_sarvam_key():
        pytest.skip("SARVAM_API_KEY missing or placeholder")

    target_codes = [
        bcp47 for short, bcp47 in LANG_SHORT_TO_BCP47.items() if short != "en"
    ]
    sample_text = "Simmer for 5 minutes and serve hot."

    async def _run() -> list[tuple[str, str]]:
        semaphore = asyncio.Semaphore(4)
        async with SarvamClient() as client:
            async def _translate_one(code: str) -> tuple[str, str]:
                async with semaphore:
                    res = await client.translate_mayura(
                        sample_text,
                        source_language_code="en-IN",
                        target_language_code=code,
                        mode="classic-colloquial",
                    )
                    translated = str(res.get("translated_text", "")).strip()
                    return code, translated

            return await asyncio.gather(*(_translate_one(code) for code in target_codes))

    results = asyncio.run(_run())
    assert len(results) == len(target_codes)
    for code, translated in results:
        assert translated, f"Empty Mayura translation returned for {code}"

    verified_codes = ",".join(code for code, _ in results)
    print(f"\n[SHIP_GATE_LANGS] verified_count={len(results)} codes={verified_codes}")


def test_live_production_vercel_deployment() -> None:
    """Live read-only smoke check against the deployed Vercel production API."""

    async def _run() -> tuple[int, int, int]:
        async with httpx.AsyncClient(timeout=20.0) as client:
            t0 = time.perf_counter()
            health_resp = await client.get(f"{_PROD_BASE_URL}/health")
            health_ms = round((time.perf_counter() - t0) * 1000)
            assert health_resp.status_code == 200, (
                f"/health returned {health_resp.status_code}: {health_resp.text}"
            )
            health_data = health_resp.json()
            assert health_data.get("status") == "ok", f"Unexpected /health: {health_data}"
            assert health_data.get("wake_word") == "Hey Anjali", (
                f"Unexpected wake_word: {health_data}"
            )

            docs_resp = await client.get(f"{_PROD_BASE_URL}/docs")
            assert docs_resp.status_code == 200, (
                f"/docs returned {docs_resp.status_code}"
            )

            ping_resp = await client.get(f"{_PROD_BASE_URL}/api/v1/debug/db-ping")
            assert ping_resp.status_code == 200, (
                f"/api/v1/debug/db-ping returned {ping_resp.status_code}: {ping_resp.text}"
            )
            ping_data = ping_resp.json()
            tables = ping_data.get("tables", {})
            recipes_count = int(tables.get("recipes", 0))
            ingredients_count = int(tables.get("normalized_ingredients", 0))
            assert recipes_count >= 80, f"Expected >= 80 recipes, got {recipes_count}"

            search_resp = await client.get(
                f"{_PROD_BASE_URL}/api/v1/recipes/search",
                params={"q": "paneer", "limit": 3},
            )
            assert search_resp.status_code == 200, (
                f"/api/v1/recipes/search returned {search_resp.status_code}: {search_resp.text}"
            )
            search_data = search_resp.json()
            results = search_data.get("results", [])
            assert len(results) >= 1, f"Expected >= 1 paneer search result: {search_data}"

            return recipes_count, ingredients_count, health_ms

    recipes_count, ingredients_count, health_ms = asyncio.run(_run())
    print(
        f"\n[SHIP_GATE_PROD] vercel_ok=true recipes={recipes_count} "
        f"ingredients={ingredients_count} health_ms={health_ms}"
    )
