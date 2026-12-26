"""User preference profile endpoints (GET/PUT /api/v1/users/preferences)."""

from __future__ import annotations

from typing import Any

from fastapi import APIRouter, HTTPException, Query
from pydantic import BaseModel, Field, field_validator

from app.db.client import get_supabase_client
from app.db.constants import (
    HealthGoal,
    VALID_ALLERGENS,
    VALID_DIET_TAGS,
    normalize_lang_code,
)

router = APIRouter(prefix="/api/v1/users", tags=["profiles"])


def _normalize_tag_list(values: list[str], allowed: frozenset[str], field_name: str) -> list[str]:
    normalized: set[str] = set()
    invalid: list[str] = []
    for raw in values:
        item = raw.strip().lower()
        if not item:
            continue
        if item not in allowed:
            invalid.append(raw)
        else:
            normalized.add(item)
    if invalid:
        allowed_str = ", ".join(sorted(allowed))
        raise ValueError(
            f"Unsupported {field_name}: {invalid}. Allowed values: {allowed_str}."
        )
    return sorted(normalized)


class PreferencesUpsertRequest(BaseModel):
    user_id: str = Field(..., min_length=1, max_length=128)
    hard_diet_tags: list[str] = Field(default_factory=list)
    excluded_allergens: list[str] = Field(default_factory=list)
    health_goal: HealthGoal = "none"
    spice_level: int = Field(default=3, ge=1, le=5)
    sweetness_level: int = Field(default=3, ge=1, le=5)
    preferred_lang: str = Field(default="hi", min_length=2, max_length=10)

    @field_validator("user_id")
    @classmethod
    def strip_user_id(cls, value: str) -> str:
        cleaned = value.strip()
        if not cleaned:
            raise ValueError("user_id must not be blank.")
        return cleaned

    @field_validator("hard_diet_tags")
    @classmethod
    def validate_diet_tags(cls, value: list[str]) -> list[str]:
        return _normalize_tag_list(value, VALID_DIET_TAGS, "hard_diet_tags")

    @field_validator("excluded_allergens")
    @classmethod
    def validate_allergens(cls, value: list[str]) -> list[str]:
        return _normalize_tag_list(value, VALID_ALLERGENS, "excluded_allergens")

    @field_validator("preferred_lang")
    @classmethod
    def validate_lang(cls, value: str) -> str:
        return normalize_lang_code(value)


def _default_preferences(user_id: str) -> dict[str, Any]:
    return {
        "user_id": user_id,
        "is_new_user": True,
        "hard_diet_tags": [],
        "excluded_allergens": [],
        "health_goal": "none",
        "spice_level": 3,
        "sweetness_level": 3,
        "preferred_lang": "hi",
        "updated_at": None,
    }


def _format_profile_row(row: dict[str, Any], *, saved: bool = False) -> dict[str, Any]:
    payload: dict[str, Any] = {
        "user_id": row["user_id"],
        "is_new_user": False,
        "hard_diet_tags": list(row.get("hard_diet_tags") or []),
        "excluded_allergens": list(row.get("excluded_allergens") or []),
        "health_goal": row.get("health_goal", "none"),
        "spice_level": int(row.get("spice_level", 3)),
        "sweetness_level": int(row.get("sweetness_level", 3)),
        "preferred_lang": row.get("preferred_lang", "hi"),
        "updated_at": row.get("updated_at"),
    }
    if saved:
        payload = {"status": "saved", **payload}
    return payload


@router.get("/preferences")
async def get_preferences(
    user_id: str = Query(..., min_length=1, max_length=128),
) -> dict[str, Any]:
    """Fetch saved user preferences or return safe defaults for a new user."""
    cleaned_id = user_id.strip()
    if not cleaned_id:
        raise HTTPException(status_code=422, detail="user_id must not be blank.")

    try:
        client = get_supabase_client()
        response = (
            client.table("user_profiles")
            .select("*")
            .eq("user_id", cleaned_id)
            .limit(1)
            .execute()
        )
    except RuntimeError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except Exception as exc:
        raise HTTPException(
            status_code=502,
            detail=f"Failed to fetch preferences: {type(exc).__name__}: {exc}",
        ) from exc

    rows = response.data or []
    if not rows:
        return _default_preferences(cleaned_id)
    return _format_profile_row(rows[0])


@router.put("/preferences")
async def upsert_preferences(body: PreferencesUpsertRequest) -> dict[str, Any]:
    """Create or update user preferences idempotently in Supabase."""
    record = {
        "user_id": body.user_id,
        "hard_diet_tags": body.hard_diet_tags,
        "excluded_allergens": body.excluded_allergens,
        "health_goal": body.health_goal,
        "spice_level": body.spice_level,
        "sweetness_level": body.sweetness_level,
        "preferred_lang": body.preferred_lang,
    }
    try:
        client = get_supabase_client()
        response = (
            client.table("user_profiles")
            .upsert(record, on_conflict="user_id")
            .execute()
        )
    except RuntimeError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except Exception as exc:
        raise HTTPException(
            status_code=502,
            detail=f"Failed to save preferences: {type(exc).__name__}: {exc}",
        ) from exc

    rows = response.data or []
    saved_row = rows[0] if rows else record
    return _format_profile_row(saved_row, saved=True)
