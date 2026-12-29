"""Shared Supabase query and formatting helpers for recipe routes."""

from __future__ import annotations

from difflib import SequenceMatcher
import json
from pathlib import Path
from typing import Any

from app.db.client import (
    compute_recipe_safety_metadata,
    get_supabase_client,
    make_token_sorted_slug,
)

_RECIPE_IMAGES_PATH = Path(__file__).resolve().parent / "recipe_images.json"


def _load_recipe_images() -> dict[str, str]:
    try:
        if _RECIPE_IMAGES_PATH.is_file():
            data = json.loads(_RECIPE_IMAGES_PATH.read_text(encoding="utf-8"))
            if isinstance(data, dict):
                return {str(k): str(v) for k, v in data.items() if v}
    except Exception:
        pass
    return {}


RECIPE_IMAGES: dict[str, str] = _load_recipe_images()


def get_recipe_image_url(recipe: dict[str, Any]) -> str | None:
    """Resolve image_url from DB row if present, else static curated slug map."""
    direct = recipe.get("image_url")
    if direct and str(direct).strip():
        return str(direct).strip()
    slug = str(recipe.get("slug") or "").strip()
    return RECIPE_IMAGES.get(slug)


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


class DietaryViolationError(Exception):
    """Raised when a recipe violates a user's Stage 1 hard diet/allergen rules."""

    def __init__(
        self,
        *,
        recipe_id: int | None,
        recipe_title: str,
        missing_diet_tags: list[str],
        conflicting_allergens: list[str],
    ) -> None:
        self.recipe_id = recipe_id
        self.recipe_title = recipe_title
        self.missing_diet_tags = missing_diet_tags
        self.conflicting_allergens = conflicting_allergens

        reasons: list[str] = []
        if missing_diet_tags:
            reasons.append(f"diet_tags_missing={missing_diet_tags}")
        if conflicting_allergens:
            reasons.append(f"allergens={conflicting_allergens}")
        reason_str = ", ".join(reasons)
        self.detail = (
            f"Recipe '{recipe_title}' violates user exclusions: {reason_str}. "
            "LLM personalization was blocked."
        )
        super().__init__(self.detail)


def assert_recipe_safe_for_user(
    recipe: dict[str, Any],
    user_id: str | None,
) -> dict[str, Any]:
    """Enforce Stage 1 deterministic Postgres safety gate before any LLM runs.

    Raises DietaryViolationError (map to HTTP 403) if the recipe fails any
    hard dietary tag or allergen exclusion on the user's profile.
    """
    hard_diet_tags, excluded_allergens, filter_applied = fetch_user_safety_profile(user_id)
    if not filter_applied:
        return {
            "is_safe": True,
            "filter_applied": False,
            "hard_diet_tags": [],
            "excluded_allergens": [],
        }

    is_safe, missing_diet, conflicting_allergens = evaluate_recipe_safety(
        recipe, hard_diet_tags, excluded_allergens
    )
    if not is_safe:
        raise DietaryViolationError(
            recipe_id=int(recipe["id"]) if recipe.get("id") is not None else None,
            recipe_title=str(recipe.get("title", "Unknown Recipe")),
            missing_diet_tags=missing_diet,
            conflicting_allergens=conflicting_allergens,
        )

    return {
        "is_safe": True,
        "filter_applied": True,
        "hard_diet_tags": hard_diet_tags,
        "excluded_allergens": excluded_allergens,
    }


def filter_recipes_for_user(
    recipes: list[dict[str, Any]],
    user_id: str | None,
) -> tuple[list[dict[str, Any]], int, bool]:
    """Filter a list of recipes deterministically against a user's profile.

    Returns:
        (safe_recipes, blocked_count, filter_applied)
    """
    hard_diet_tags, excluded_allergens, filter_applied = fetch_user_safety_profile(user_id)
    if not filter_applied:
        return (list(recipes), 0, False)

    safe: list[dict[str, Any]] = []
    blocked = 0
    for recipe in recipes:
        is_safe, _, _ = evaluate_recipe_safety(recipe, hard_diet_tags, excluded_allergens)
        if is_safe:
            safe.append(recipe)
        else:
            blocked += 1
    return (safe, blocked, True)


_DIET_FLAG_MAP: dict[str, str] = {
    "vegetarian": "is_veg",
    "vegan": "is_vegan",
    "jain": "is_jain",
    "eggetarian": "is_eggetarian",
}


def validate_swap_ingredients(
    proposed_replacements: list[str],
    hard_diet_tags: list[str],
    excluded_allergens: list[str],
    *,
    sim_threshold: float = 0.4,
) -> dict[str, Any]:
    """Stage 2 post-LLM validator guaranteeing zero allergen/diet leaks in swaps.

    Maps each proposed replacement token against `normalized_ingredients` via
    Supabase `match_ingredient_tokens` RPC. Any violation or unrecognized token
    marks `is_safe = False` conservatively.
    """
    diet_req = [str(t).strip().lower() for t in hard_diet_tags if str(t).strip()]
    allergen_excl = {str(a).strip().lower() for a in excluded_allergens if str(a).strip()}

    cleaned: list[str] = []
    seen: set[str] = set()
    for raw in proposed_replacements:
        tok = str(raw).strip().lower()
        if tok and tok not in seen:
            seen.add(tok)
            cleaned.append(tok)

    if not cleaned:
        return {
            "is_safe": True,
            "violations": [],
            "unverified_replacements": [],
            "verified_replacements": [],
        }

    client = get_supabase_client()
    rpc_res = client.rpc(
        "match_ingredient_tokens",
        {"raw_tokens": cleaned, "sim_threshold": sim_threshold},
    ).execute()

    rpc_map: dict[str, int] = {}
    for row in rpc_res.data or []:
        rpc_map[str(row["raw_token"]).strip().lower()] = int(row["ingredient_id"])

    ing_ids = sorted(set(rpc_map.values()))
    ing_by_id: dict[int, dict[str, Any]] = {}
    if ing_ids:
        ing_res = (
            client.table("normalized_ingredients")
            .select("id, canonical_name, is_veg, is_vegan, is_jain, is_eggetarian, allergens")
            .in_("id", ing_ids)
            .execute()
        )
        ing_by_id = {int(row["id"]): row for row in (ing_res.data or [])}

    violations: list[dict[str, Any]] = []
    unverified: list[str] = []
    verified: list[str] = []

    for tok in cleaned:
        ing_id = rpc_map.get(tok)
        if ing_id is None or ing_id not in ing_by_id:
            unverified.append(tok)
            continue

        ing_row = ing_by_id[ing_id]
        failed_diets = [
            tag
            for tag in diet_req
            if tag in _DIET_FLAG_MAP and not bool(ing_row.get(_DIET_FLAG_MAP[tag], False))
        ]
        ing_allergens = {
            str(a).strip().lower() for a in (ing_row.get("allergens") or [])
        }
        conflicting = sorted(allergen_excl & ing_allergens)

        if failed_diets or conflicting:
            violations.append(
                {
                    "replacement": tok,
                    "canonical_name": str(ing_row["canonical_name"]),
                    "failed_diet_tags": sorted(failed_diets),
                    "conflicting_allergens": conflicting,
                }
            )
        else:
            verified.append(str(ing_row["canonical_name"]))

    return {
        "is_safe": not violations and not unverified,
        "violations": violations,
        "unverified_replacements": unverified,
        "verified_replacements": sorted(set(verified)),
    }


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
        "image_url": get_recipe_image_url(recipe),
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


# Focal proteins, doughs, and meal bases used to prioritize dishes that actually
# feature the user's headline ingredients (e.g. 'chicken' + 'rice' -> Chicken Pulao,
# NOT Jeera Rice; 'maida' + veggies -> Veg Pizza / Momos, NOT Tomato Rasam).
PRIMARY_INGREDIENTS: frozenset[str] = frozenset(
    {
        "chicken",
        "mutton",
        "prawns",
        "rohu fish",
        "egg",
        "paneer",
        "soy chunks",
        "bread",
        "pav",
        "maida",
        "noodles",
        "peanut butter",
        "sabudana",
        "oats",
        "ragi flour",
        "rajma",
        "chickpeas",
        "toor dal",
        "moong dal",
        "masoor dal",
        "whole green moong",
        "chana dal",
        "poha",
        "semolina",
        "makhana",
    }
)


def run_mode_b_match(
    ingredients: list[str],
    *,
    user_id: str | None = None,
    sim_threshold: float = 0.45,
    max_missing: int = 3,
    max_upgrades: int = 12,
    apply_dietary_filter: bool = True,
) -> dict[str, Any]:
    """Shared Mode B fridge-to-recipe fuzzy matcher (reused by Teammate 1 & 2).

    Resolves raw/transliterated tokens via Supabase `match_ingredient_tokens`
    (`pg_trgm`), excludes pantry staples (`is_pantry_basic=TRUE`) from missing
    counts, optionally enforces Stage 1 deterministic dietary/allergen filters,
    and ranks dishes by:
      1. Verified catalog status (`is_verified DESC`)
      2. Primary/protein/base ingredient coverage (so 'chicken + rice' puts
         chicken-and-rice dishes above plain Jeera Rice, and 'maida + veggies'
         puts pizza/momos above Tomato Rasam)
      3. Blended user-input + recipe coverage score
      4. Fewest missing non-pantry ingredients
    """
    cleaned_tokens: list[str] = []
    seen: set[str] = set()
    for raw in ingredients:
        tok = str(raw).strip().lower()
        if tok and tok not in seen:
            seen.add(tok)
            cleaned_tokens.append(tok)

    if not cleaned_tokens:
        raise ValueError("ingredients must contain at least one non-blank item.")

    client = get_supabase_client()

    hard_diet_tags: list[str] = []
    excluded_allergens: list[str] = []
    filter_applied = False
    if apply_dietary_filter and user_id:
        hard_diet_tags, excluded_allergens, filter_applied = fetch_user_safety_profile(
            user_id
        )

    rpc_res = client.rpc(
        "match_ingredient_tokens",
        {"raw_tokens": cleaned_tokens, "sim_threshold": sim_threshold},
    ).execute()

    normalized_tokens: list[dict[str, Any]] = []
    matched_raw_tokens: set[str] = set()
    available_ids: set[int] = set()
    for row in rpc_res.data or []:
        raw_tok = str(row["raw_token"]).strip().lower()
        ing_id = int(row["ingredient_id"])
        matched_raw_tokens.add(raw_tok)
        available_ids.add(ing_id)
        normalized_tokens.append(
            {
                "raw_token": raw_tok,
                "ingredient_id": ing_id,
                "canonical_name": str(row["canonical_name"]),
                "is_pantry_basic": bool(row["is_pantry_basic"]),
                "similarity_score": round(float(row["similarity_score"]), 3),
            }
        )

    unmatched_tokens = sorted(
        tok for tok in cleaned_tokens if tok not in matched_raw_tokens
    )

    ing_res = (
        client.table("normalized_ingredients")
        .select("id, canonical_name, is_pantry_basic")
        .execute()
    )
    ing_meta: dict[int, tuple[str, bool]] = {
        int(row["id"]): (str(row["canonical_name"]), bool(row["is_pantry_basic"]))
        for row in (ing_res.data or [])
    }

    user_non_pantry_ids = {
        ing_id
        for ing_id in available_ids
        if ing_id in ing_meta and not ing_meta[ing_id][1]
    }
    user_primary_ids = {
        ing_id
        for ing_id in user_non_pantry_ids
        if ing_meta[ing_id][0] in PRIMARY_INGREDIENTS
    }

    recipes_res = (
        client.table("recipes")
        .select(
            "id, title, slug, cuisine, prep_time_min, cook_time_min, servings, "
            "est_cost_inr, swiggy_avg_cost_inr, diet_tags, allergens, "
            "is_verified, ingredient_ids"
        )
        .execute()
    )

    raw_cookable: list[dict[str, Any]] = []
    upgrade_suggestions: list[dict[str, Any]] = []
    # Track strong matches so we can demote single-ingredient side dishes (e.g.
    # Tomato Rasam on ['maida','onion','tomato','capsicum'] or Jeera Rice on
    # ['chicken','rice']) when dishes using the user's headline ingredients exist.
    any_primary_matched = False

    for recipe in recipes_res.data or []:
        if filter_applied:
            is_safe, _, _ = evaluate_recipe_safety(
                recipe, hard_diet_tags, excluded_allergens
            )
            if not is_safe:
                continue

        req_ids = sorted(
            {
                int(ing_id)
                for ing_id in (recipe.get("ingredient_ids") or [])
                if int(ing_id) in ing_meta and not ing_meta[int(ing_id)][1]
            }
        )
        if not req_ids:
            continue

        matched_ids = [ing_id for ing_id in req_ids if ing_id in available_ids]
        if not matched_ids:
            continue

        missing_ids = [ing_id for ing_id in req_ids if ing_id not in available_ids]
        missing_count = len(missing_ids)

        primary_match_count = len(set(matched_ids) & user_primary_ids)
        user_coverage = len(matched_ids) / max(1, len(user_non_pantry_ids))
        recipe_coverage = len(matched_ids) / len(req_ids)
        primary_bonus = (
            0.12 * (primary_match_count / len(user_primary_ids))
            if user_primary_ids and primary_match_count > 0
            else 0.0
        )
        match_score = min(
            1.0,
            round(0.55 * user_coverage + 0.33 * recipe_coverage + primary_bonus, 3),
        )

        # Allow up to 4 missing items when a dish uses >= 75% (and >= 2) of the
        # user's non-pantry items (e.g. Chicken Biryani / Chicken Fried Rice on
        # ['chicken','rice'], or Grilled Chicken Sandwich on ['chicken','bread']).
        effective_max_missing = (
            max(max_missing, 4)
            if len(matched_ids) >= 2 and user_coverage >= 0.75
            else max_missing
        )
        if missing_count > effective_max_missing:
            continue

        if primary_match_count > 0:
            any_primary_matched = True

        card = format_recipe_summary(recipe, match_score=match_score)
        card["matched_ingredients"] = sorted(ing_meta[i][0] for i in matched_ids)
        card["missing_ingredients"] = sorted(ing_meta[i][0] for i in missing_ids)
        card["missing_count"] = missing_count
        card["user_coverage"] = round(user_coverage, 3)
        card["matched_primary_count"] = primary_match_count

        if missing_count == 0:
            raw_cookable.append(card)
        else:
            upgrade_suggestions.append(card)

    immediately_cookable: list[dict[str, Any]] = []
    demoted_cookable: list[dict[str, Any]] = []
    has_multi_user_match = any(
        len(r["matched_ingredients"]) >= 2
        for r in (raw_cookable + upgrade_suggestions)
    )
    for card in raw_cookable:
        ignores_primary = any_primary_matched and card["matched_primary_count"] == 0
        tiny_partial_side = (
            len(user_non_pantry_ids) >= 3
            and len(card["matched_ingredients"]) == 1
            and card["user_coverage"] < 0.5
            and has_multi_user_match
        )
        if ignores_primary or tiny_partial_side:
            demoted_cookable.append(card)
        else:
            immediately_cookable.append(card)

    immediately_cookable.sort(
        key=lambda r: (
            not r["is_verified"],
            -r["matched_primary_count"],
            -r["user_coverage"],
            -r["match_score"],
            -len(r["matched_ingredients"]),
            r["title"].lower(),
        )
    )

    upgrade_suggestions.extend(demoted_cookable)
    # If the user gave >= 2 non-pantry items and we have strong dishes that use
    # more than 1 item, drop noisy 1-item non-primary matches when ranking upgrades
    # only if enough better matches already exist.
    strong_upgrades = [
        r
        for r in upgrade_suggestions
        if (r["matched_primary_count"] > 0 or len(r["matched_ingredients"]) >= 2)
    ]
    if len(user_non_pantry_ids) >= 2 and (len(immediately_cookable) + len(strong_upgrades)) >= 3:
        upgrade_pool = strong_upgrades
    else:
        upgrade_pool = upgrade_suggestions

    upgrade_pool.sort(
        key=lambda r: (
            not r["is_verified"],
            -r["matched_primary_count"],
            -r["user_coverage"],
            -r["match_score"],
            r["missing_count"],
            r["title"].lower(),
        )
    )

    # Strip internal ranking-only flags? Keeping user_coverage & matched_primary_count
    # is safe for Android (optJSON*) and helpful for debugging/transparency.
    return {
        "normalized_tokens": normalized_tokens,
        "unmatched_tokens": unmatched_tokens,
        "dietary_filter_applied": filter_applied,
        "immediately_cookable": immediately_cookable,
        "upgrade_suggestions": upgrade_pool[:max_upgrades],
    }


def find_similar_recipe(
    title: str,
    *,
    similarity_threshold: float = 0.75,
) -> tuple[dict[str, Any], float, str] | None:
    """Check canonical catalog for an exact slug or near-duplicate title match.

    Returns:
        (recipe_row, similarity_score, match_type) where match_type is
        'slug' or 'title_similarity', or None if no duplicate is found.
    """
    cleaned_title = title.strip()
    if not cleaned_title:
        return None

    slug = make_token_sorted_slug(cleaned_title)
    client = get_supabase_client()

    if slug:
        slug_res = (
            client.table("recipes")
            .select("*")
            .eq("slug", slug)
            .limit(1)
            .execute()
        )
        slug_rows = slug_res.data or []
        if slug_rows:
            return (slug_rows[0], 1.0, "slug")

    all_res = client.table("recipes").select("*").execute()
    target_l = cleaned_title.lower()
    best_row: dict[str, Any] | None = None
    best_sim = 0.0

    for row in all_res.data or []:
        existing_l = str(row.get("title", "")).strip().lower()
        if not existing_l:
            continue
        sim = SequenceMatcher(None, target_l, existing_l).ratio()
        if sim > best_sim:
            best_sim = sim
            best_row = row

    if best_row is not None and best_sim > similarity_threshold:
        return (best_row, best_sim, "title_similarity")
    return None


def save_fallback_recipe(
    *,
    title: str,
    ingredients: list[dict[str, Any]],
    steps: list[dict[str, Any]],
    cuisine: str = "Indian",
    prep_time_min: int = 0,
    cook_time_min: int = 0,
    servings: int = 2,
    est_cost_inr: float | None = None,
    swiggy_avg_cost_inr: float | None = None,
    source_url: str | None = None,
    similarity_threshold: float = 0.75,
) -> dict[str, Any]:
    """Safely persist an AI-reconstructed recipe (is_verified=FALSE) with deduplication.

    - Reuses existing catalog recipe if token-sorted slug matches or title
      similarity exceeds `similarity_threshold` (default 0.75).
    - Maps ingredients through `match_ingredient_tokens` and rolls up safety
      metadata deterministically. If any ingredient is unrecognized, clears
      `diet_tags` conservatively so unverified dishes never claim false compliance.
    """
    cleaned_title = title.strip()
    slug = make_token_sorted_slug(cleaned_title)
    if not slug:
        raise ValueError("Recipe title must contain alphanumeric characters.")

    existing = find_similar_recipe(
        cleaned_title, similarity_threshold=similarity_threshold
    )
    if existing is not None:
        row, sim, match_type = existing
        return {
            "dedupe_action": "reused_existing",
            "match_type": match_type,
            "similarity": round(float(sim), 3),
            "unmatched_ingredients": [],
            "recipe": format_recipe_detail(row),
        }

    raw_names = [
        str(item.get("name", "")).strip().lower()
        for item in ingredients
        if isinstance(item, dict) and str(item.get("name", "")).strip()
    ]
    unique_raw_names = list(dict.fromkeys(raw_names))

    client = get_supabase_client()
    rpc_map: dict[str, int] = {}
    if unique_raw_names:
        rpc_res = client.rpc(
            "match_ingredient_tokens",
            {"raw_tokens": unique_raw_names, "sim_threshold": 0.4},
        ).execute()
        for r in rpc_res.data or []:
            rpc_map[str(r["raw_token"]).strip().lower()] = int(r["ingredient_id"])

    matched_ids = sorted(set(rpc_map.values()))
    ing_by_id: dict[int, dict[str, Any]] = {}
    if matched_ids:
        ing_res = (
            client.table("normalized_ingredients")
            .select("*")
            .in_("id", matched_ids)
            .execute()
        )
        ing_by_id = {int(row["id"]): row for row in (ing_res.data or [])}

    linked_rows: list[dict[str, Any]] = []
    unmatched_ingredients: list[str] = []
    ingredients_json: list[dict[str, Any]] = []

    for item in ingredients:
        if not isinstance(item, dict):
            continue
        raw_name = str(item.get("name", "")).strip()
        if not raw_name:
            continue
        key = raw_name.lower()
        quantity = str(item.get("quantity", "")).strip()
        matched_id = rpc_map.get(key)
        if matched_id is not None and matched_id in ing_by_id:
            ing_row = ing_by_id[matched_id]
            linked_rows.append(ing_row)
            ingredients_json.append(
                {
                    "name": ing_row["canonical_name"],
                    "quantity": quantity,
                    "is_pantry_basic": bool(ing_row.get("is_pantry_basic", False)),
                }
            )
        else:
            unmatched_ingredients.append(raw_name)
            ingredients_json.append(
                {
                    "name": raw_name.lower(),
                    "quantity": quantity,
                    "is_pantry_basic": False,
                }
            )

    diet_tags, allergens = compute_recipe_safety_metadata(linked_rows)
    if unmatched_ingredients:
        # Conservative safety: never claim veg/vegan/jain if an ingredient is unknown
        diet_tags = []

    payload: dict[str, Any] = {
        "title": cleaned_title,
        "slug": slug,
        "cuisine": cuisine.strip() or "Indian",
        "prep_time_min": max(0, int(prep_time_min)),
        "cook_time_min": max(0, int(cook_time_min)),
        "servings": max(1, int(servings)),
        "est_cost_inr": est_cost_inr,
        "swiggy_avg_cost_inr": swiggy_avg_cost_inr,
        "ingredient_ids": matched_ids,
        "ingredients_json": ingredients_json,
        "steps_json": steps,
        "diet_tags": diet_tags,
        "allergens": allergens,
        "is_verified": False,
        "source_url": source_url,
    }

    insert_res = client.table("recipes").insert(payload).execute()
    inserted_row = (insert_res.data or [payload])[0]
    return {
        "dedupe_action": "inserted_new",
        "match_type": None,
        "similarity": None,
        "unmatched_ingredients": unmatched_ingredients,
        "recipe": format_recipe_detail(inserted_row),
    }
