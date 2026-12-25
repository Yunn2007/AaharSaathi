from __future__ import annotations

import os
import re
from collections.abc import Iterable, Mapping
from typing import Any

_SUPABASE_CLIENT: Any | None = None

REQUIRED_TABLES = (
    "normalized_ingredients",
    "recipes",
    "user_profiles",
    "recipe_translations",
)


def make_token_sorted_slug(title: str) -> str:
    """Create a deterministic token-sorted slug for canonical recipe deduplication.

    Example:
        "Paneer Butter Masala" -> "butter-masala-paneer"
        "Butter Paneer Masala!" -> "butter-masala-paneer"
    """
    cleaned = re.sub(r"[^a-z0-9]+", " ", title.lower()).strip()
    if not cleaned:
        return ""
    tokens = sorted(set(cleaned.split()))
    return "-".join(tokens)


def compute_recipe_safety_metadata(
    ingredients: Iterable[Mapping[str, Any]],
) -> tuple[list[str], list[str]]:
    """Deterministically roll up diet_tags and allergens from normalized ingredients.

    Returns:
        (diet_tags, allergens) sorted for stable storage and comparisons.
    """
    items = list(ingredients)
    if not items:
        return ([], [])

    is_veg = all(bool(item.get("is_veg", False)) for item in items)
    is_vegan = all(bool(item.get("is_vegan", False)) for item in items)
    is_jain = all(bool(item.get("is_jain", False)) for item in items)
    is_eggetarian = all(bool(item.get("is_eggetarian", False)) for item in items)

    diet_tags: list[str] = []
    if is_eggetarian:
        diet_tags.append("eggetarian")
    if is_jain:
        diet_tags.append("jain")
    if is_vegan:
        diet_tags.append("vegan")
    if is_veg:
        diet_tags.append("vegetarian")

    allergen_set: set[str] = set()
    for item in items:
        for allergen in item.get("allergens") or ():
            normalized = str(allergen).strip().lower()
            if normalized:
                allergen_set.add(normalized)

    return (diet_tags, sorted(allergen_set))


def get_supabase_client() -> Any:
    """Return a lazily initialized Supabase client singleton.

    Reads SUPABASE_URL and SUPABASE_SERVICE_ROLE_KEY from the environment.
    Raises RuntimeError if credentials are missing.
    """
    global _SUPABASE_CLIENT
    if _SUPABASE_CLIENT is not None:
        return _SUPABASE_CLIENT

    url = os.getenv("SUPABASE_URL", "").strip()
    key = os.getenv("SUPABASE_SERVICE_ROLE_KEY", "").strip()

    if not url or not key:
        raise RuntimeError(
            "Missing SUPABASE_URL or SUPABASE_SERVICE_ROLE_KEY in environment."
        )

    from supabase import create_client

    _SUPABASE_CLIENT = create_client(url, key)
    return _SUPABASE_CLIENT


def check_db_connection() -> dict[str, int]:
    """Verify connectivity and exact row counts for all core AaharSaathi tables."""
    client = get_supabase_client()
    table_counts: dict[str, int] = {}

    for table in REQUIRED_TABLES:
        response = client.table(table).select("*", count="exact", head=True).execute()
        table_counts[table] = int(response.count or 0)

    return table_counts
