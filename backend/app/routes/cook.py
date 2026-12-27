"""Personalization and Start Cooking pre-fetch routes."""

from __future__ import annotations

from typing import Any, Literal

from fastapi import APIRouter, HTTPException
from pydantic import BaseModel, Field

from app.db.client import get_supabase_client
from app.db.constants import HealthGoal, normalize_lang_code
from app.db.queries import DietaryViolationError, assert_recipe_safe_for_user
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
    user_id: str | None = None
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
        assert_recipe_safe_for_user(recipe, body.user_id)
        return await prefetch_cooking_session(
            recipe=recipe,
            lang=body.lang,
            health_goal=body.health_goal,
            include_audio=body.include_audio,
            speaker=body.speaker,
            audio_format=body.audio_format,
        )
    except DietaryViolationError as exc:
        raise HTTPException(status_code=403, detail=exc.detail) from exc
    except SarvamConfigError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except SarvamAPIError as exc:
        raise HTTPException(status_code=502, detail=str(exc)) from exc
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc
    except RuntimeError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
