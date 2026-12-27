"""Cooking routes: safe recipe personalization and 10-language TTS pre-fetch."""

from __future__ import annotations

from typing import Any, Literal

from fastapi import APIRouter, HTTPException
from pydantic import BaseModel, Field

from app.db.client import get_supabase_client
from app.db.constants import HealthGoal, normalize_lang_code
from app.services.i18n_audio import prefetch_cooking_session
from app.services.personalization import DietarySafetyViolation, personalize_recipe
from app.services.sarvam_client import SarvamAPIError, SarvamConfigError

router = APIRouter(tags=["cook"])


class PersonalizeRequest(BaseModel):
    user_id: str | None = None
    health_goal: HealthGoal = "none"
    spice_level: int = Field(default=3, ge=1, le=5)
    sweetness_level: int = Field(default=3, ge=1, le=5)


class PrefetchRequest(BaseModel):
    recipe_id: int
    lang: str = "hi"
    health_goal: HealthGoal = "none"
    include_audio: bool = True
    speaker: str = "default"
    audio_format: Literal["mp3", "wav"] = "mp3"


def _fetch_recipe_or_404(recipe_id: int) -> dict[str, Any]:
    client = get_supabase_client()
    response = (
        client.table("recipes")
        .select("*")
        .eq("id", recipe_id)
        .limit(1)
        .execute()
    )
    rows = response.data or []
    if not rows:
        raise HTTPException(status_code=404, detail=f"Recipe {recipe_id} not found.")
    return rows[0]


@router.post("/api/v1/recipes/{recipe_id}/personalize")
async def personalize_recipe_route(
    recipe_id: int,
    body: PersonalizeRequest,
) -> dict[str, Any]:
    """Stage 1 deterministic safety check + Stage 2 bounded Sarvam-105B swap engine."""
    recipe = _fetch_recipe_or_404(recipe_id)
    try:
        return await personalize_recipe(
            recipe,
            user_id=body.user_id,
            health_goal=body.health_goal,
            spice_level=body.spice_level,
            sweetness_level=body.sweetness_level,
        )
    except DietarySafetyViolation as exc:
        raise HTTPException(status_code=403, detail=str(exc)) from exc
    except SarvamConfigError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except SarvamAPIError as exc:
        raise HTTPException(status_code=502, detail=str(exc)) from exc
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc


@router.post("/api/v1/cook/prefetch")
async def cook_prefetch_route(body: PrefetchRequest) -> dict[str, Any]:
    """Pre-fetch translated cooking steps (Mayura) and batch audio (Bulbul TTS)."""
    try:
        normalize_lang_code(body.lang)
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc

    recipe = _fetch_recipe_or_404(body.recipe_id)
    try:
        return await prefetch_cooking_session(
            recipe=recipe,
            lang=body.lang,
            health_goal=body.health_goal,
            include_audio=body.include_audio,
            speaker=body.speaker,
            audio_format=body.audio_format,
        )
"""Start Cooking pre-fetch endpoint (POST /api/v1/cook/prefetch)."""

from __future__ import annotations

import asyncio
import base64
from typing import Any

from fastapi import APIRouter, HTTPException
from pydantic import BaseModel, Field, field_validator

from app.db.cache import get_cached_translation, upsert_translation
from app.db.client import get_supabase_client
from app.db.constants import HealthGoal, normalize_lang_code, to_sarvam_bcp47
from app.db.queries import DietaryViolationError, assert_recipe_safe_for_user
from app.services.sarvam_client import (
    SarvamAPIError,
    SarvamClient,
    SarvamConfigError,
)

router = APIRouter(prefix="/api/v1/cook", tags=["cook"])

# Keep total inline base64 audio safely under Vercel's 4.5 MB response limit
_MAX_INLINE_AUDIO_BYTES = 3_500_000
_MAX_MAYURA_CHARS = 1000


class PrefetchRequest(BaseModel):
    recipe_id: int = Field(..., ge=1)
    lang: str = Field(default="hi", min_length=2, max_length=10)
    health_goal: HealthGoal = "none"
    user_id: str | None = Field(default=None, max_length=128)
    include_audio: bool = True
    speaker: str | None = Field(default=None, max_length=64)

    @field_validator("lang")
    @classmethod
    def validate_lang(cls, value: str) -> str:
        return normalize_lang_code(value)


def _merge_english_instructions(
    translated_steps: list[dict[str, Any]],
    english_steps: list[dict[str, Any]],
) -> list[dict[str, Any]]:
    eng_by_step = {
        int(s.get("step", idx + 1)): str(s.get("instruction", ""))
        for idx, s in enumerate(english_steps)
        if isinstance(s, dict)
    }
    merged: list[dict[str, Any]] = []
    for idx, step in enumerate(translated_steps):
        step_num = int(step.get("step", idx + 1))
        instruction = str(step.get("instruction", ""))
        merged.append(
            {
                "step": step_num,
                "english_instruction": str(
                    step.get("english_instruction") or eng_by_step.get(step_num, "")
                ),
                "instruction": instruction,
                "timer_sec": int(step.get("timer_sec", 0)),
                "audio_format": None,
                "audio_base64": None,
                "audio_url": None,
            }
        )
    return merged


async def _translate_recipe_via_mayura(
    title: str,
    english_steps: list[dict[str, Any]],
    target_bcp47: str,
) -> tuple[str, list[dict[str, Any]]]:
    """Translate recipe title and each step in parallel via Sarvam mayura:v1."""
    step_texts = [str(step.get("instruction", "")).strip() for step in english_steps]
    all_texts = [title, *step_texts]
    for text in all_texts:
        if len(text) > _MAX_MAYURA_CHARS:
            raise ValueError(
                f"Step/title exceeds mayura:v1 {_MAX_MAYURA_CHARS}-char limit (got {len(text)})."
            )

    async with SarvamClient() as client:
        results = await asyncio.gather(
            *[
                client.translate_mayura(
                    text=text,
                    source_language_code="en-IN",
                    target_language_code=target_bcp47,
                )
                for text in all_texts
            ]
        )

    translated_title = str(results[0]["translated_text"]).strip()
    translated_steps: list[dict[str, Any]] = []
    for idx, step in enumerate(english_steps):
        translated_steps.append(
            {
                "step": int(step.get("step", idx + 1)),
                "english_instruction": step_texts[idx],
                "instruction": str(results[idx + 1]["translated_text"]).strip(),
                "timer_sec": int(step.get("timer_sec", 0)),
            }
        )
    return (translated_title, translated_steps)


async def _attach_bulbul_audio(
    steps: list[dict[str, Any]],
    target_bcp47: str,
    speaker: str | None,
) -> tuple[bool, str, bool]:
    """Attach Bulbul TTS audio per step in parallel with Vercel size protection.

    Returns:
        (audio_available, audio_status, audio_truncated)
    """
    try:
        async with SarvamClient() as client:
            audio_results = await asyncio.gather(
                *[
                    client.tts_bulbul(
                        step["instruction"],
                        target_language_code=target_bcp47,
                        speaker=speaker,
                    )
                    for step in steps
                ]
            )
    except NotImplementedError:
        return (False, "pending_bulbul_integration", False)
    except SarvamConfigError:
        return (False, "unavailable_missing_key", False)
    except SarvamAPIError:
        return (False, "unavailable_upstream_error", False)

    total_b64_bytes = 0
    truncated = False
    attached_any = False

    for step, raw_audio in zip(steps, audio_results):
        if not raw_audio:
            continue
        encoded = base64.b64encode(raw_audio).decode("ascii")
        if total_b64_bytes + len(encoded) > _MAX_INLINE_AUDIO_BYTES:
            truncated = True
            continue
        step["audio_format"] = "wav"
        step["audio_base64"] = encoded
        total_b64_bytes += len(encoded)
        attached_any = True

    status = "ok" if attached_any and not truncated else ("partial_size_limit" if truncated else "empty")
    return (attached_any, status, truncated)


@router.post("/prefetch")
async def prefetch_cooking_session(body: PrefetchRequest) -> dict[str, Any]:
    """Return cached translated steps (+ optional TTS bundle) for offline cooking.

    Composite cache key: (recipe_id, lang, health_goal).
    Runs Stage 1 deterministic dietary gate first whenever `user_id` is supplied.
    """
    canon_lang = body.lang  # already normalized by validator
    sarvam_lang = to_sarvam_bcp47(canon_lang)
    goal = body.health_goal

    try:
        client = get_supabase_client()
        response = (
            client.table("recipes")
            .select("*")
            .eq("id", body.recipe_id)
            .limit(1)
            .execute()
        )
        rows = response.data or []
        if not rows:
            raise HTTPException(
                status_code=404, detail=f"Recipe {body.recipe_id} not found."
            )
        recipe = rows[0]

        # Stage 1 deterministic safety check before any translation/TTS runs
        assert_recipe_safe_for_user(recipe, body.user_id)

        english_steps = list(recipe.get("steps_json") or [])
        is_verified = bool(recipe.get("is_verified", False))
        tweak_summary: str | None = None
        variant_status = "exact"

        cached = get_cached_translation(body.recipe_id, canon_lang, goal)
        if cached is not None:
            cache_status = "HIT"
            translated_title = cached["translated_title"]
            tweak_summary = cached["tweak_summary"]
            steps = _merge_english_instructions(cached["translated_steps"], english_steps)
        elif canon_lang == "en" and goal == "none":
            cache_status = "BYPASS_EN"
            translated_title = str(recipe["title"])
            steps = _merge_english_instructions(english_steps, english_steps)
        else:
            # Never poison a personalized health_goal cache key with un-swapped base steps.
            # If goal != 'none' misses, fall back cleanly to cached/fresh base ('none') row.
            target_cache_goal = "none" if goal != "none" else goal
            base_cached = (
                get_cached_translation(body.recipe_id, canon_lang, "none")
                if goal != "none"
                else None
            )
            if base_cached is not None:
                cache_status = "HIT_BASE_FALLBACK"
                variant_status = "base_fallback"
                translated_title = base_cached["translated_title"]
                tweak_summary = None
                steps = _merge_english_instructions(
                    base_cached["translated_steps"], english_steps
                )
            else:
                cache_status = "MISS"
                if goal != "none":
                    variant_status = "base_fallback"
                if canon_lang == "en":
                    translated_title = str(recipe["title"])
                    raw_steps = [
                        {
                            "step": int(s.get("step", idx + 1)),
                            "english_instruction": str(s.get("instruction", "")),
                            "instruction": str(s.get("instruction", "")),
                            "timer_sec": int(s.get("timer_sec", 0)),
                        }
                        for idx, s in enumerate(english_steps)
                    ]
                else:
                    translated_title, raw_steps = await _translate_recipe_via_mayura(
                        str(recipe["title"]), english_steps, sarvam_lang
                    )
                    upsert_translation(
                        recipe_id=body.recipe_id,
                        lang=canon_lang,
                        health_goal=target_cache_goal,
                        translated_title=translated_title,
                        translated_steps=raw_steps,
                        tweak_summary=None,
                    )
                steps = _merge_english_instructions(raw_steps, english_steps)
    except DietaryViolationError as exc:
        raise HTTPException(status_code=403, detail=exc.detail) from exc
    except HTTPException:
        raise
    except SarvamConfigError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except SarvamAPIError as exc:
        raise HTTPException(status_code=502, detail=str(exc)) from exc
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc
    except RuntimeError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except Exception as exc:
        raise HTTPException(
            status_code=502,
            detail=f"Prefetch failed: {type(exc).__name__}: {exc}",
        ) from exc

    audio_available = False
    audio_status = "skipped"
    audio_truncated = False
    if body.include_audio:
        audio_available, audio_status, audio_truncated = await _attach_bulbul_audio(
            steps, sarvam_lang, body.speaker
        )

    return {
        "recipe_id": body.recipe_id,
        "lang": canon_lang,
        "sarvam_lang_code": sarvam_lang,
        "health_goal": goal,
        "cache_status": cache_status,
        "variant_status": variant_status,
        "is_verified": is_verified,
        "show_caution_banner": not is_verified,
        "translated_title": translated_title,
        "tweak_summary": tweak_summary,
        "audio_available": audio_available,
        "audio_status": audio_status,
        "audio_truncated": audio_truncated,
        "steps": steps,
    }
