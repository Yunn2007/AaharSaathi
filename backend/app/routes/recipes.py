"""Recipe search and detail endpoints (feat(search))."""

from __future__ import annotations

import re
from difflib import SequenceMatcher
from typing import Any

from fastapi import APIRouter, HTTPException, Path, Query
from pydantic import BaseModel, Field, field_validator

from app.db.client import get_supabase_client
from app.db.queries import (
    evaluate_recipe_safety,
    fetch_user_safety_profile,
    format_recipe_detail,
    format_recipe_summary,
    run_mode_b_match,
)

router = APIRouter(prefix="/api/v1/recipes", tags=["recipes"])

_TOKEN_RE = re.compile(r"[a-z0-9]+")
_MIN_SEARCH_SCORE = 0.45


def _tokenize(text: str) -> list[str]:
    return _TOKEN_RE.findall(text.lower())


def _score_recipe_against_query(
    recipe: dict[str, Any],
    raw_query: str,
    query_tokens: list[str],
    canonical_tokens: set[str],
) -> float:
    """Compute a normalized [0.0, 1.0] relevance score using title, cuisine & aliases."""
    title_l = str(recipe.get("title", "")).lower()
    cuisine_l = str(recipe.get("cuisine", "")).lower()
    title_tokens = set(_tokenize(title_l))
    cuisine_tokens = set(_tokenize(cuisine_l))
    recipe_ing_names = {
        str(item.get("name", "")).lower()
        for item in (recipe.get("ingredients_json") or [])
        if isinstance(item, dict)
    }

    q_norm = " ".join(query_tokens)
    if not q_norm:
        return 0.0

    # Strong exact / substring title hits
    if q_norm == title_l:
        return 1.0
    substring_score = 0.9 if q_norm in title_l else 0.0

    # Whole-title similarity only when strong (avoids noisy single-char overlaps)
    raw_seq = SequenceMatcher(None, q_norm, title_l).ratio()
    seq_score = raw_seq if raw_seq >= 0.65 else 0.0

    # Token coverage across title, cuisine & canonical ingredient aliases
    matched = 0.0
    for tok in query_tokens:
        if tok in title_tokens:
            matched += 1.0
        elif any(
            (len(tok) >= 4 and tok in t)
            or SequenceMatcher(None, tok, t).ratio() >= 0.72
            for t in title_tokens
        ):
            matched += 0.85
        elif tok in cuisine_tokens or (len(tok) >= 4 and tok in cuisine_l):
            matched += 0.7
        elif any(tok in ing for ing in recipe_ing_names):
            matched += 0.55

    token_score = matched / len(query_tokens)

    # Boost if canonicalized regional/typo token (e.g. 'panir' -> 'paneer', 'kanda' -> 'onion')
    # appears directly in title or main ingredients
    canon_boost = 0.0
    if canonical_tokens:
        title_hits = sum(1 for ct in canonical_tokens if ct in title_l)
        ing_hits = sum(1 for ct in canonical_tokens if ct in recipe_ing_names)
        if title_hits > 0:
            canon_boost = 0.85 * (title_hits / len(canonical_tokens))
        elif ing_hits > 0:
            canon_boost = 0.5 * (ing_hits / len(canonical_tokens))

    return min(1.0, max(substring_score, seq_score, token_score, canon_boost))


def _resolve_canonical_query_tokens(query_tokens: list[str]) -> set[str]:
    """Resolve raw/transliterated query tokens via Supabase pg_trgm RPC."""
    if not query_tokens:
        return set()
    client = get_supabase_client()
    rpc_res = client.rpc(
        "match_ingredient_tokens",
        {"raw_tokens": query_tokens, "sim_threshold": 0.4},
    ).execute()
    return {
        str(row["canonical_name"]).strip().lower()
        for row in (rpc_res.data or [])
        if row.get("canonical_name")
    }


_FEATURED_BROWSE_TITLES = ("kanda poha", "moong dal khichdi")


@router.get("/search")
async def search_recipes(
    q: str = Query(default="", max_length=120),
    user_id: str | None = Query(default=None, max_length=128),
    limit: int = Query(default=10, ge=1, le=100),
    include_unverified: bool = Query(default=True),
) -> dict[str, Any]:
    """Fuzzy recipe search (or full catalog browse when 'q' is blank) with verified-first ranking."""
    cleaned_q = q.strip()
    is_browse = not cleaned_q
    query_tokens = [] if is_browse else _tokenize(cleaned_q)
    if not is_browse and not query_tokens:
        raise HTTPException(status_code=400, detail="Query 'q' must contain searchable text.")

    try:
        hard_diet_tags, excluded_allergens, filter_applied = fetch_user_safety_profile(user_id)
        canonical_tokens = set() if is_browse else _resolve_canonical_query_tokens(query_tokens)

        client = get_supabase_client()
        query = client.table("recipes").select(
            "id, title, slug, cuisine, prep_time_min, cook_time_min, servings, "
            "est_cost_inr, swiggy_avg_cost_inr, diet_tags, allergens, "
            "is_verified, ingredients_json"
        )
        if not include_unverified:
            query = query.eq("is_verified", True)
        response = query.execute()
    except RuntimeError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except Exception as exc:
        raise HTTPException(
            status_code=502,
            detail=f"Recipe search failed: {type(exc).__name__}: {exc}",
        ) from exc

    scored_results: list[dict[str, Any]] = []
    for recipe in response.data or []:
        if filter_applied:
            is_safe, _, _ = evaluate_recipe_safety(recipe, hard_diet_tags, excluded_allergens)
            if not is_safe:
                continue

        if is_browse:
            scored_results.append(format_recipe_summary(recipe, match_score=1.0))
        else:
            score = _score_recipe_against_query(recipe, cleaned_q, query_tokens, canonical_tokens)
            if score >= _MIN_SEARCH_SCORE:
                scored_results.append(format_recipe_summary(recipe, match_score=score))

    # Strict verified-first ranking: verified recipes always outrank unverified entries.
    # For browse mode, surface the two hero-photo dishes first, then the rest alphabetically.
    if is_browse:
        scored_results.sort(
            key=lambda item: (
                not item["is_verified"],
                item["title"].lower() not in _FEATURED_BROWSE_TITLES,
                _FEATURED_BROWSE_TITLES.index(item["title"].lower())
                if item["title"].lower() in _FEATURED_BROWSE_TITLES
                else 99,
                item["title"].lower(),
            )
        )
    else:
        scored_results.sort(
            key=lambda item: (not item["is_verified"], -item["match_score"], item["title"].lower())
        )
    limited = scored_results[:limit]

    return {
        "query": cleaned_q,
        "total": len(limited),
        "dietary_filter_applied": filter_applied,
        "results": limited,
    }


class MatchIngredientsRequest(BaseModel):
    ingredients: list[str] = Field(..., min_length=1, max_length=50)
    user_id: str | None = Field(default=None, max_length=128)
    sim_threshold: float = Field(default=0.45, ge=0.1, le=1.0)
    max_missing: int = Field(default=3, ge=0, le=5)
    apply_dietary_filter: bool = True

    @field_validator("ingredients")
    @classmethod
    def clean_ingredients(cls, values: list[str]) -> list[str]:
        cleaned: list[str] = []
        seen: set[str] = set()
        for raw in values:
            tok = raw.strip().lower()
            if tok and tok not in seen:
                seen.add(tok)
                cleaned.append(tok)
        if not cleaned:
            raise ValueError("ingredients must contain at least one non-blank item.")
        return cleaned


@router.post("/match-ingredients")
async def match_ingredients(body: MatchIngredientsRequest) -> dict[str, Any]:
    """Mode B fridge-to-recipe fuzzy matcher using pure PostgreSQL pg_trgm.

    Delegates directly to `app.db.queries.run_mode_b_match` so Mode B discovery
    wrappers share the exact same logic and response shape.
    """
    try:
        return run_mode_b_match(
            body.ingredients,
            user_id=body.user_id,
            sim_threshold=body.sim_threshold,
            max_missing=body.max_missing,
            apply_dietary_filter=body.apply_dietary_filter,
        )
    except ValueError as exc:
        raise HTTPException(status_code=422, detail=str(exc)) from exc
    except RuntimeError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except Exception as exc:
        raise HTTPException(
            status_code=502,
            detail=f"Mode B matching failed: {type(exc).__name__}: {exc}",
        ) from exc


@router.get("/{recipe_id}")
async def get_recipe_detail(
    recipe_id: int = Path(..., ge=1),
    user_id: str | None = Query(default=None, max_length=128),
) -> dict[str, Any]:
    """Fetch full recipe detail including ingredients, pantry flags, and timed steps."""
    try:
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

        payload = format_recipe_detail(rows[0])

        hard_diet_tags, excluded_allergens, filter_applied = fetch_user_safety_profile(user_id)
        if filter_applied:
            is_safe, missing_diet, conflicting_allergens = evaluate_recipe_safety(
                rows[0], hard_diet_tags, excluded_allergens
            )
            payload["safety_status"] = {
                "is_safe": is_safe,
                "missing_diet_tags": missing_diet,
                "conflicting_allergens": conflicting_allergens,
            }
    except HTTPException:
        raise
    except RuntimeError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except Exception as exc:
        raise HTTPException(
            status_code=502,
            detail=f"Failed to fetch recipe: {type(exc).__name__}: {exc}",
        ) from exc

    return payload
