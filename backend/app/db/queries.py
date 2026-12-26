"""Shared Supabase query and formatting helpers for recipe routes."""

from __future__ import annotations

from typing import Any

from app.db.client import get_supabase_client


def fetch_user_safety_profile(user_id: str | None) -> tuple[list[str], list[str], bool]:
    """Load (hard_diet_tags, excluded_allergens, filter_applied) for a user_id.

    Returns empty filters when user_id is omitted or not found in user_profiles.
    """
    if not user_id or not user_id.strip():
        return ([], [], False)

    client = get_supabase_client()
    response = (
        client.table("user_profiles")
        .select("hard_diet_tags, excluded_allergens")
        .eq("user_id", user_id.strip())
        .limit(1)
        .execute()
    )
    rows = response.data or []
    if not rows:
        return ([], [], False)

    diet_tags = [str(t).strip().lower() for t in (rows[0].get("hard_diet_tags") or []) if t]
    allergens = [str(a).strip().lower() for a in (rows[0].get("excluded_allergens") or []) if a]
    return (diet_tags, allergens, bool(diet_tags or allergens))


def evaluate_recipe_safety(
    recipe: dict[str, Any],
    hard_diet_tags: list[str],
    excluded_allergens: list[str],
) -> tuple[bool, list[str], list[str]]:
    """Deterministically check a recipe against user diet & allergen exclusions.

    Returns:
        (is_safe, missing_diet_tags, conflicting_allergens)
    """
    recipe_diet = {str(t).strip().lower() for t in (recipe.get("diet_tags") or [])}
    recipe_allergens = {str(a).strip().lower() for a in (recipe.get("allergens") or [])}

    missing_diet = sorted(tag for tag in hard_diet_tags if tag not in recipe_diet)
    conflicting_allergens = sorted(
        allergen for allergen in excluded_allergens if allergen in recipe_allergens
    )
    is_safe = not missing_diet and not conflicting_allergens
    return (is_safe, missing_diet, conflicting_allergens)


def _to_float_or_none(value: Any) -> float | None:
    return float(value) if value is not None else None


def format_recipe_summary(recipe: dict[str, Any], *, match_score: float | None = None) -> dict[str, Any]:
    """Serialize a recipe row into the shared summary shape."""
    is_verified = bool(recipe.get("is_verified", False))
    payload: dict[str, Any] = {
        "id": int(recipe["id"]),
        "title": recipe["title"],
        "slug": recipe["slug"],
        "cuisine": recipe.get("cuisine", "Indian"),
        "prep_time_min": int(recipe.get("prep_time_min", 0)),
        "cook_time_min": int(recipe.get("cook_time_min", 0)),
        "servings": int(recipe.get("servings", 2)),
        "est_cost_inr": _to_float_or_none(recipe.get("est_cost_inr")),
        "swiggy_avg_cost_inr": _to_float_or_none(recipe.get("swiggy_avg_cost_inr")),
        "diet_tags": list(recipe.get("diet_tags") or []),
        "allergens": list(recipe.get("allergens") or []),
        "is_verified": is_verified,
        "show_caution_banner": not is_verified,
    }
    if match_score is not None:
        payload["match_score"] = round(float(match_score), 3)
    return payload


def format_recipe_detail(recipe: dict[str, Any]) -> dict[str, Any]:
    """Serialize a full recipe row including ingredients and timed steps."""
    summary = format_recipe_summary(recipe)
    summary["source_url"] = recipe.get("source_url")
    summary["ingredients"] = list(recipe.get("ingredients_json") or [])
    summary["steps"] = list(recipe.get("steps_json") or [])
    return summary
