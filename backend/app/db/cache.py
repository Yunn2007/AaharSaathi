"""Composite (recipe_id, lang, health_goal) translation cache manager for Supabase."""

from __future__ import annotations

from typing import Any

from app.db.client import get_supabase_client
from app.db.constants import (
    VALID_HEALTH_GOALS,
    normalize_lang_code,
    to_sarvam_bcp47,
)

_TABLE = "recipe_translations"
_CONFLICT_COLS = "recipe_id,lang,health_goal"


def normalize_health_goal(health_goal: str | None) -> str:
    """Validate and normalize health_goal (defaults blank/None to 'none')."""
    cleaned = (health_goal or "none").strip().lower()
    if cleaned not in VALID_HEALTH_GOALS:
        allowed = ", ".join(VALID_HEALTH_GOALS)
        raise ValueError(
            f"Unsupported health_goal '{health_goal}'. Allowed: {allowed}."
        )
    return cleaned


def _format_translation_row(row: dict[str, Any]) -> dict[str, Any]:
    lang = normalize_lang_code(str(row["lang"]))
    return {
        "id": int(row["id"]) if row.get("id") is not None else None,
        "recipe_id": int(row["recipe_id"]),
        "lang": lang,
        "sarvam_lang_code": to_sarvam_bcp47(lang),
        "health_goal": str(row.get("health_goal", "none")),
        "translated_title": str(row.get("translated_title", "")),
        "translated_steps": list(row.get("translated_steps") or []),
        "tweak_summary": row.get("tweak_summary"),
        "created_at": row.get("created_at"),
    }


def get_cached_translation(
    recipe_id: int,
    lang: str,
    health_goal: str = "none",
) -> dict[str, Any] | None:
    """Lookup cached translation for (recipe_id, lang, health_goal).

    Accepts short ISO ('hi', 'or') or Sarvam BCP-47 ('hi-IN', 'od-IN') codes
    so callers always share the same canonical cache row.
    """
    canon_lang = normalize_lang_code(lang)
    canon_goal = normalize_health_goal(health_goal)

    client = get_supabase_client()
    response = (
        client.table(_TABLE)
        .select("*")
        .eq("recipe_id", int(recipe_id))
        .eq("lang", canon_lang)
        .eq("health_goal", canon_goal)
        .limit(1)
        .execute()
    )
    rows = response.data or []
    if not rows:
        return None
    return _format_translation_row(rows[0])


def upsert_translation(
    *,
    recipe_id: int,
    lang: str,
    translated_title: str,
    translated_steps: list[dict[str, Any]],
    health_goal: str = "none",
    tweak_summary: str | None = None,
) -> dict[str, Any]:
    """Idempotently store or update a (recipe_id, lang, health_goal) cache entry."""
    canon_lang = normalize_lang_code(lang)
    canon_goal = normalize_health_goal(health_goal)
    clean_title = translated_title.strip()
    if not clean_title:
        raise ValueError("translated_title must not be blank.")

    record: dict[str, Any] = {
        "recipe_id": int(recipe_id),
        "lang": canon_lang,
        "health_goal": canon_goal,
        "translated_title": clean_title,
        "translated_steps": translated_steps,
        "tweak_summary": tweak_summary,
    }

    client = get_supabase_client()
    response = (
        client.table(_TABLE)
        .upsert(record, on_conflict=_CONFLICT_COLS)
        .execute()
    )
    rows = response.data or []
    return _format_translation_row(rows[0] if rows else record)


def list_cached_translations(recipe_id: int) -> list[dict[str, Any]]:
    """Return metadata for all cached (lang, health_goal) entries of a recipe."""
    client = get_supabase_client()
    response = (
        client.table(_TABLE)
        .select("id, recipe_id, lang, health_goal, translated_title, created_at")
        .eq("recipe_id", int(recipe_id))
        .order("lang")
        .execute()
    )
    return [_format_translation_row(row) for row in (response.data or [])]


def delete_cached_translation(
    recipe_id: int,
    lang: str,
    health_goal: str = "none",
) -> None:
    """Delete a specific (recipe_id, lang, health_goal) entry from cache."""
    canon_lang = normalize_lang_code(lang)
    canon_goal = normalize_health_goal(health_goal)

    client = get_supabase_client()
    (
        client.table(_TABLE)
        .delete()
        .eq("recipe_id", int(recipe_id))
        .eq("lang", canon_lang)
        .eq("health_goal", canon_goal)
        .execute()
    )
