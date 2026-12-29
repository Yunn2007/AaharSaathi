"""Multimodal discovery pipelines for Mode A (finished dish) and Mode B (fridge)."""

from __future__ import annotations

import asyncio
import json
import logging
import re
from typing import Any

logger = logging.getLogger(__name__)

from app.db.constants import MAX_UPLOAD_BYTES
from app.db.queries import (
    evaluate_recipe_safety,
    fetch_user_safety_profile,
    find_similar_recipe,
    format_recipe_detail,
    run_mode_b_match,
    save_fallback_recipe,
)
from app.services.sarvam_client import SarvamAPIError, SarvamClient
from app.services.serpapi_client import SerpAPIClient

ALLOWED_IMAGE_TYPES: frozenset[str] = frozenset(
    {"image/jpeg", "image/png", "image/webp"}
)
ALLOWED_AUDIO_TYPES: frozenset[str] = frozenset(
    {
        "audio/wav",
        "audio/x-wav",
        "audio/ogg",
        "audio/mp4",
        "audio/m4a",
        "audio/x-m4a",
        "audio/webm",
        "audio/mpeg",
    }
)

UNVERIFIED_CAUTION_MESSAGE = (
    "This recipe is an AI recreation based on model knowledge without a "
    "verified curated source. Please use caution while preparing it."
)

_FENCE_RE = re.compile(r"^```(?:json)?\s*|\s*```$", re.IGNORECASE)

_DISH_VISION_PROMPT = (
    "Identify the finished dish in this image (especially Indian or South Asian dishes). "
    "First decide if the image actually shows real, edible food or a cooked dish. "
    "Return ONLY valid JSON with keys: "
    '{"dish_name": string, "description": string, "confidence": number between 0 and 1, '
    '"is_food": boolean, "rejection_reason": string}. '
    "If the image does NOT show edible food, set is_food to false and give a short friendly rejection_reason."
)

_SAFE_FOOD_PHRASES_RE = re.compile(
    r"\b(?:citric|ascorbic|tartaric|acetic)\s+acid\b",
    re.IGNORECASE,
)

_INEDIBLE_TERMS_RE = re.compile(
    r"\b(?:"
    r"cement|concrete|brick|bricks|plastic|bleach|detergent|soap|shampoo|"
    r"toothpaste|gasoline|petrol|diesel|acid|poison|battery|batteries|"
    r"iphone|ipad|laptop|computer|phone|smartphone|metal|nail|nails|"
    r"screw|screws|tire|tires|tyre|tyres|shoe|shoes|dirt|sand|cardboard|"
    r"wire|wires|rubber|chalk|paint|glue"
    r")\b",
    re.IGNORECASE,
)

_CONSONANT_RUN_RE = re.compile(r"[bcdfghjklmnpqrstvwxyz]{8,}", re.IGNORECASE)
_REPEATED_CHAR_RE = re.compile(r"([^\W\d_])\1{3,}", re.IGNORECASE)


class InvalidDishError(ValueError):
    """Raised when a user query or image does not represent a real, edible dish."""


def _invalid_dish_message(query: str) -> str:
    return (
        f"I can only generate real, edible recipes. '{query}' doesn't look like "
        "a food or dish. Try something like 'Masala Dosa', 'Paneer Bhurji', "
        "or describe the ingredients you have."
    )


def validate_dish_query_basic(text: str) -> None:
    """Fast deterministic pre-check rejecting blank, gibberish, or obviously inedible dish queries."""
    cleaned = (text or "").strip()
    alpha_count = sum(1 for ch in cleaned if ch.isalpha())
    if not cleaned or alpha_count < 2:
        raise InvalidDishError(_invalid_dish_message(cleaned or text))

    if _CONSONANT_RUN_RE.search(cleaned) or _REPEATED_CHAR_RE.search(cleaned):
        raise InvalidDishError(_invalid_dish_message(cleaned))

    scrubbed = _SAFE_FOOD_PHRASES_RE.sub("", cleaned)
    if _INEDIBLE_TERMS_RE.search(scrubbed):
        raise InvalidDishError(_invalid_dish_message(cleaned))

_FRIDGE_VISION_PROMPT = (
    "List every visible raw cooking ingredient in this image as simple canonical lowercase "
    "English names (e.g. 'onion', 'tomato', 'paneer', 'green chili'). "
    'Return ONLY valid JSON: {"ingredients": [string, ...]}.'
)

_AUDIO_INGREDIENTS_PROMPT = (
    "Extract every cooking ingredient mentioned in the user text below as simple canonical "
    "lowercase English names (e.g. 'onion', 'tomato', 'egg', 'green chili'). "
    'Return ONLY valid JSON: {"ingredients": [string, ...]}.\n\nText: '
)


def parse_json_object(raw_text: str) -> dict[str, Any]:
    """Parse a JSON object from LLM/VLM text, stripping accidental markdown fences."""
    cleaned = (raw_text or "").strip()
    if cleaned.startswith("```"):
        cleaned = _FENCE_RE.sub("", cleaned).strip()

    try:
        parsed = json.loads(cleaned)
    except json.JSONDecodeError:
        start = cleaned.find("{")
        end = cleaned.rfind("}")
        if start == -1 or end <= start:
            raise SarvamAPIError(
                "Model returned invalid JSON object",
                body=cleaned[:300],
            )
        try:
            parsed = json.loads(cleaned[start : end + 1])
        except json.JSONDecodeError as exc:
            raise SarvamAPIError(
                "Model returned unparseable JSON object",
                body=cleaned[:300],
            ) from exc

    if not isinstance(parsed, dict):
        raise SarvamAPIError(
            "Model JSON response must be an object",
            body=cleaned[:300],
        )
    return parsed


def _split_ingredient_text(text: str) -> list[str]:
    tokens: list[str] = []
    seen: set[str] = set()
    for part in re.split(r"[,\n;]+", text):
        cleaned = part.strip().lower()
        if cleaned and cleaned not in seen:
            seen.add(cleaned)
            tokens.append(cleaned)
    return tokens


def _reconcile_dish_name(
    vision_name: str,
    reverse_titles: list[str],
    confidence: float,
) -> str:
    base = vision_name.strip()
    if base and confidence >= 0.7:
        return base
    for title in reverse_titles:
        candidate = title.split(" - ")[0].split(" | ")[0].strip()
        if 3 <= len(candidate) <= 60:
            return candidate
    return base


def _build_fallback_prompt(dish_name: str, search_results: list[dict[str, str]]) -> str:
    snippets = "\n".join(
        f"- {item.get('title', '')}: {item.get('snippet', '')}"
        for item in search_results[:5]
        if item.get("title") or item.get("snippet")
    )
    context_block = (
        f"\nReference web search snippets:\n{snippets}\n"
        if snippets
        else ""
    )
    return (
        f"You are verifying and recreating a recipe for: {dish_name}.{context_block}\n"
        "FIRST, check whether the requested item is a real, edible, safely cookable dish "
        "(Indian or global). If it is fictional, impossible, nonsensical, toxic, or non-food "
        "(e.g. 'cloud soup', 'unicorn biryani', 'moon rock curry', 'invisible dal', 'chair masala'), "
        "return ONLY this JSON:\n"
        '{"is_valid_dish": false, "rejection_reason": "<1 short friendly sentence explaining why>", '
        '"suggestion": "<1-2 real similar dishes or next step>"}\n\n'
        "If it IS a real, edible dish, create an authentic, practical home-style recipe in English "
        "and return ONLY valid JSON with this exact schema:\n"
        "{\n"
        '  "is_valid_dish": true,\n'
        '  "title": string,\n'
        '  "cuisine": string,\n'
        '  "prep_time_min": integer,\n'
        '  "cook_time_min": integer,\n'
        '  "servings": integer,\n'
        '  "ingredients": [{"name": string, "quantity": string, "is_pantry_basic": boolean}],\n'
        '  "steps": [{"step": integer, "instruction": string, "timer_sec": integer}]\n'
        "}\n"
        "Keep ingredient names simple canonical lowercase English (e.g. 'onion', 'paneer', 'tomato'). "
        "Every step must have a positive timer_sec integer."
    )


async def identify_finished_dish(
    *,
    image_bytes: bytes | None = None,
    image_mime: str | None = None,
    image_url: str | None = None,
    audio_bytes: bytes | None = None,
    audio_filename: str = "audio.wav",
    audio_mime: str = "audio/wav",
    query: str | None = None,
    user_id: str | None = None,
    lang: str = "en",
) -> dict[str, Any]:
    """Mode A: Identify a finished dish, check catalog, or reconstruct via AI fallback."""
    dish_name = ""
    confidence = 1.0
    vision_model: str | None = None
    reverse_image_used = False
    serpapi_engine = "google"

    if not image_bytes and not (image_url and image_url.strip()) and not audio_bytes:
        dish_name = (query or "").strip()
        validate_dish_query_basic(dish_name)

    async with SarvamClient() as sarvam, SerpAPIClient() as serpapi:
        # Step 1: Identify dish name from image / audio / text query
        if image_bytes:
            mime = image_mime or "image/jpeg"
            vision_coro = sarvam.vision_qwen(
                image_bytes,
                mime,
                _DISH_VISION_PROMPT,
                model="qwen38-27b",
                json_mode=True,
            )
            if image_url and image_url.strip():
                vision_res, reverse_res = await asyncio.gather(
                    vision_coro,
                    serpapi.reverse_image_search(image_url.strip()),
                )
                reverse_image_used = bool(reverse_res.get("used"))
                if reverse_image_used:
                    serpapi_engine = "google_lens"
            else:
                vision_res = await vision_coro
                reverse_res = {"used": False, "titles": [], "snippets": [], "top_url": None}

            vision_model = str(vision_res.get("model", "qwen38-27b"))
            parsed_vision = parse_json_object(str(vision_res.get("content", "")))
            if parsed_vision.get("is_food") is False:
                reason = str(parsed_vision.get("rejection_reason") or "").strip()
                msg = (
                    "That photo doesn't appear to show an edible dish. "
                    "Try taking a closer photo of your food or switch to Fridge mode for raw ingredients."
                )
                if reason:
                    msg = f"{msg} ({reason})"
                raise InvalidDishError(msg)
            raw_dish = str(parsed_vision.get("dish_name", "")).strip()
            try:
                confidence = float(parsed_vision.get("confidence", 0.75))
            except (TypeError, ValueError):
                confidence = 0.75
            confidence = max(0.0, min(1.0, confidence))
            dish_name = _reconcile_dish_name(
                raw_dish,
                list(reverse_res.get("titles") or []),
                confidence,
            )
        elif image_url and image_url.strip():
            reverse_res = await serpapi.reverse_image_search(image_url.strip())
            reverse_image_used = bool(reverse_res.get("used"))
            if reverse_image_used:
                serpapi_engine = "google_lens"
            titles = list(reverse_res.get("titles") or [])
            dish_name = _reconcile_dish_name("", titles, 0.0)
            confidence = 0.75 if dish_name else 0.0
        elif audio_bytes:
            stt_res = await sarvam.stt_saaras(
                audio_bytes,
                filename=audio_filename,
                content_type=audio_mime,
                mode="translate",
            )
            dish_name = str(stt_res.get("transcript", "")).strip()
            if dish_name:
                validate_dish_query_basic(dish_name)
            confidence = 0.85 if dish_name else 0.0
        else:
            dish_name = (query or "").strip()
            confidence = 1.0

        if not dish_name:
            raise SarvamAPIError("Could not identify a dish name from the provided input.")

        # Step 2: Check canonical catalog for exact slug or > 0.75 title similarity
        match = find_similar_recipe(dish_name, similarity_threshold=0.75)
        if match is not None:
            recipe_row, _sim, _match_type = match
            recipe_detail = format_recipe_detail(recipe_row)
            is_verified = bool(recipe_detail.get("is_verified", False))
            return {
                "mode": "mode_a",
                "source": "catalog",
                "identified_dish": dish_name,
                "confidence": round(confidence, 3),
                "pipeline": {
                    "vision_model": vision_model,
                    "serpapi_engine": serpapi_engine,
                    "reverse_image_used": reverse_image_used,
                    "fallback_llm_used": False,
                },
                "show_caution_banner": not is_verified,
                "caution_message": None if is_verified else UNVERIFIED_CAUTION_MESSAGE,
                "recipe": recipe_detail,
            }

        # Step 3: Catalog miss -> SerpAPI web grounding + sarvam-105b reconstruction
        web_res = await serpapi.web_search(
            f"{dish_name} Indian recipe ingredients steps",
            num=5,
        )
        search_results = list(web_res.get("results") or [])
        source_url = search_results[0].get("link") if search_results else None

        llm_res = await sarvam.chat_105b(
            messages=[
                {
                    "role": "user",
                    "content": _build_fallback_prompt(dish_name, search_results),
                }
            ],
            model="sarvam-105b",
            temperature=0.3,
            max_tokens=1600,
            reasoning_effort="none",
            response_format={"type": "json_object"},
        )
        generated = parse_json_object(str(llm_res.get("content", "")))

        if generated.get("is_valid_dish") is False:
            reason = str(generated.get("rejection_reason") or "").strip()
            suggestion = str(generated.get("suggestion") or "").strip()
            parts = [part for part in (reason, suggestion) if part]
            if not parts:
                parts = [_invalid_dish_message(dish_name)]
            raise InvalidDishError(" ".join(parts))

        title = str(generated.get("title") or dish_name).strip()
        ingredients = generated.get("ingredients")
        steps = generated.get("steps")
        if not isinstance(ingredients, list) or not isinstance(steps, list):
            raise SarvamAPIError("Fallback LLM returned invalid recipe ingredients/steps.")

        saved = save_fallback_recipe(
            title=title,
            ingredients=[item for item in ingredients if isinstance(item, dict)],
            steps=[item for item in steps if isinstance(item, dict)],
            cuisine=str(generated.get("cuisine") or "Indian").strip(),
            prep_time_min=int(generated.get("prep_time_min") or 0),
            cook_time_min=int(generated.get("cook_time_min") or 0),
            servings=max(1, int(generated.get("servings") or 2)),
            source_url=source_url,
            similarity_threshold=0.75,
        )

        recipe_detail = saved["recipe"]
        is_verified = bool(recipe_detail.get("is_verified", False))
        return {
            "mode": "mode_a",
            "source": "ai_fallback",
            "identified_dish": dish_name,
            "confidence": round(confidence, 3),
            "pipeline": {
                "vision_model": vision_model,
                "serpapi_engine": serpapi_engine,
                "reverse_image_used": reverse_image_used,
                "fallback_llm_used": True,
                "dedupe_action": saved.get("dedupe_action"),
            },
            "show_caution_banner": not is_verified,
            "caution_message": None if is_verified else UNVERIFIED_CAUTION_MESSAGE,
            "recipe": recipe_detail,
        }


def _build_mode_b_fallback_prompt(
    ingredients: list[str],
    *,
    hard_diet_tags: list[str],
    excluded_allergens: list[str],
) -> str:
    ing_list = ", ".join(ingredients)
    constraints: list[str] = []
    if hard_diet_tags:
        constraints.append(f"Strictly satisfy diet tags: {', '.join(hard_diet_tags)}.")
    if excluded_allergens:
        constraints.append(
            f"Strictly avoid allergens: {', '.join(excluded_allergens)}."
        )
    constraint_block = (
        "\nDietary & safety rules:\n- " + "\n- ".join(constraints)
        if constraints
        else ""
    )
    return (
        f"The user has these ingredients at home: {ing_list}.\n"
        "Assume everyday Indian pantry staples (salt, water, oil, turmeric, red chili powder, "
        "cumin, coriander powder, garam masala, green chili, ginger, garlic, coriander leaves, lemon) "
        "are already available.\n"
        "Suggest 2 practical, popular STANDALONE dishes that actually feature MOST of the listed "
        "ingredients together (for example, maida + veggies -> homemade pizza/flatbread/momos, "
        "bread + peanut butter -> sandwich/toast, chicken + rice -> pulao/fried rice/biryani). "
        "Do NOT suggest thin accompaniments like rasam, raita, or chutney as main dishes."
        f"{constraint_block}\n"
        "Return ONLY valid JSON with this exact schema:\n"
        "{\n"
        '  "recipes": [\n'
        "    {\n"
        '      "title": string,\n'
        '      "cuisine": string,\n'
        '      "prep_time_min": integer,\n'
        '      "cook_time_min": integer,\n'
        '      "servings": integer,\n'
        '      "missing_ingredients": [string],\n'
        '      "ingredients": [{"name": string, "quantity": string, "is_pantry_basic": boolean}],\n'
        '      "steps": [{"step": integer, "instruction": string, "timer_sec": integer}]\n'
        "    }\n"
        "  ]\n"
        "}\n"
        "Keep ingredient names simple canonical lowercase English. Every step must have a non-negative timer_sec integer."
    )


def _should_trigger_mode_b_fallback(
    match_result: dict[str, Any],
    deduped_tokens: list[str],
) -> bool:
    cookable = list(match_result.get("immediately_cookable") or [])
    if cookable:
        return False
    upgrades = list(match_result.get("upgrade_suggestions") or [])
    if len(upgrades) < 2:
        return True
    non_pantry_count = sum(
        1
        for tok in (match_result.get("normalized_tokens") or [])
        if not tok.get("is_pantry_basic")
    )
    unmatched_count = len(match_result.get("unmatched_tokens") or [])
    effective_user_items = non_pantry_count + unmatched_count
    if effective_user_items >= 2:
        max_matched = max(
            (len(r.get("matched_ingredients") or []) for r in upgrades),
            default=0,
        )
        if max_matched < 2:
            return True
    return len(deduped_tokens) >= 2 and unmatched_count >= 1 and not upgrades


async def _generate_mode_b_fallback_cards(
    ingredients: list[str],
    *,
    user_id: str | None,
    existing_ids: set[int],
) -> list[dict[str, Any]]:
    hard_diet_tags: list[str] = []
    excluded_allergens: list[str] = []
    filter_applied = False
    if user_id:
        hard_diet_tags, excluded_allergens, filter_applied = fetch_user_safety_profile(
            user_id
        )

    prompt = _build_mode_b_fallback_prompt(
        ingredients,
        hard_diet_tags=hard_diet_tags,
        excluded_allergens=excluded_allergens,
    )
    async with SarvamClient() as sarvam:
        llm_res = await sarvam.chat_105b(
            messages=[{"role": "user", "content": prompt}],
            model="sarvam-105b",
            temperature=0.3,
            max_tokens=1600,
            reasoning_effort="none",
            response_format={"type": "json_object"},
        )

    parsed = parse_json_object(str(llm_res.get("content", "")))
    raw_recipes = parsed.get("recipes")
    if not isinstance(raw_recipes, list):
        return []

    cards: list[dict[str, Any]] = []
    for gen in raw_recipes[:2]:
        if not isinstance(gen, dict):
            continue
        title = str(gen.get("title") or "").strip()
        raw_ings = gen.get("ingredients")
        raw_steps = gen.get("steps")
        if not title or not isinstance(raw_ings, list) or not isinstance(raw_steps, list):
            continue
        if title.islower():
            title = title.title()
        cuisine_str = str(gen.get("cuisine") or "Indian").strip()
        if cuisine_str.islower():
            cuisine_str = cuisine_str.title()

        saved = save_fallback_recipe(
            title=title,
            ingredients=[item for item in raw_ings if isinstance(item, dict)],
            steps=[item for item in raw_steps if isinstance(item, dict)],
            cuisine=cuisine_str,
            prep_time_min=int(gen.get("prep_time_min") or 10),
            cook_time_min=int(gen.get("cook_time_min") or 15),
            servings=max(1, int(gen.get("servings") or 2)),
            source_url=None,
            similarity_threshold=0.75,
        )
        recipe = saved["recipe"]
        recipe_id = int(recipe["id"])
        if recipe_id in existing_ids:
            continue

        if filter_applied:
            is_safe, _, _ = evaluate_recipe_safety(
                recipe, hard_diet_tags, excluded_allergens
            )
            if not is_safe:
                continue

        recipe_ing_names = {
            str(i.get("name", "")).strip().lower()
            for i in (recipe.get("ingredients") or [])
            if isinstance(i, dict)
        }
        matched_user = [
            tok
            for tok in ingredients
            if any(tok in name or name in tok for name in recipe_ing_names)
        ] or list(ingredients)
        missing = [
            str(m).strip().lower()
            for m in (gen.get("missing_ingredients") or [])
            if str(m).strip()
        ]
        existing_ids.add(recipe_id)
        is_verified = bool(recipe.get("is_verified", False))
        cards.append(
            {
                "id": recipe_id,
                "title": recipe["title"],
                "slug": recipe["slug"],
                "cuisine": recipe.get("cuisine", "Indian"),
                "prep_time_min": int(recipe.get("prep_time_min", 0)),
                "cook_time_min": int(recipe.get("cook_time_min", 0)),
                "servings": int(recipe.get("servings", 2)),
                "est_cost_inr": recipe.get("est_cost_inr"),
                "swiggy_avg_cost_inr": recipe.get("swiggy_avg_cost_inr"),
                "diet_tags": list(recipe.get("diet_tags") or []),
                "allergens": list(recipe.get("allergens") or []),
                "is_verified": is_verified,
                "show_caution_banner": not is_verified,
                "match_score": round(len(matched_user) / max(1, len(ingredients)), 3),
                "matched_ingredients": matched_user,
                "missing_ingredients": missing,
                "missing_count": len(missing),
            }
        )
    return cards


async def discover_from_fridge(
    *,
    image_bytes: bytes | None = None,
    image_mime: str | None = None,
    audio_bytes: bytes | None = None,
    audio_filename: str = "audio.wav",
    audio_mime: str = "audio/wav",
    text: str | None = None,
    user_id: str | None = None,
    lang: str = "en",
) -> dict[str, Any]:
    """Mode B: Extract ingredients from image/audio/text, match catalog, and fallback via AI if sparse."""
    extracted_tokens: list[str] = []
    input_type: str

    if image_bytes:
        input_type = "image"
        async with SarvamClient() as sarvam:
            vision_res = await sarvam.vision_qwen(
                image_bytes,
                image_mime or "image/jpeg",
                _FRIDGE_VISION_PROMPT,
                model="qwen38-27b",
                json_mode=True,
            )
        parsed = parse_json_object(str(vision_res.get("content", "")))
        raw_list = parsed.get("ingredients")
        if isinstance(raw_list, list):
            extracted_tokens = [
                str(item).strip().lower() for item in raw_list if str(item).strip()
            ]
    elif audio_bytes:
        input_type = "audio"
        async with SarvamClient() as sarvam:
            stt_res = await sarvam.stt_saaras(
                audio_bytes,
                filename=audio_filename,
                content_type=audio_mime,
                mode="translate",
            )
            transcript = str(stt_res.get("transcript", "")).strip()
            if not transcript:
                raise SarvamAPIError("Saaras STT returned an empty transcript.")
            llm_res = await sarvam.chat_105b(
                messages=[
                    {
                        "role": "user",
                        "content": f"{_AUDIO_INGREDIENTS_PROMPT}{transcript}",
                    }
                ],
                model="sarvam-105b",
                temperature=0.1,
                max_tokens=256,
                reasoning_effort="none",
                response_format={"type": "json_object"},
            )
        parsed = parse_json_object(str(llm_res.get("content", "")))
        raw_list = parsed.get("ingredients")
        if isinstance(raw_list, list):
            extracted_tokens = [
                str(item).strip().lower() for item in raw_list if str(item).strip()
            ]
    else:
        input_type = "text"
        extracted_tokens = _split_ingredient_text(text or "")

    # Deduplicate preserving order
    deduped_tokens: list[str] = []
    seen: set[str] = set()
    for tok in extracted_tokens:
        if tok not in seen:
            seen.add(tok)
            deduped_tokens.append(tok)

    if not deduped_tokens:
        raise ValueError("Could not extract any cooking ingredients from the provided input.")

    match_result = run_mode_b_match(
        deduped_tokens,
        user_id=user_id,
        apply_dietary_filter=bool(user_id),
    )

    ai_fallback_used = False
    fallback_recipes_added = 0
    if _should_trigger_mode_b_fallback(match_result, deduped_tokens):
        existing_ids = {
            int(r["id"])
            for r in (
                list(match_result.get("immediately_cookable") or [])
                + list(match_result.get("upgrade_suggestions") or [])
            )
        }
        try:
            fallback_cards = await _generate_mode_b_fallback_cards(
                deduped_tokens,
                user_id=user_id,
                existing_ids=existing_ids,
            )
            if fallback_cards:
                ai_fallback_used = True
                fallback_recipes_added = len(fallback_cards)
                match_result["upgrade_suggestions"] = (
                    list(match_result.get("upgrade_suggestions") or []) + fallback_cards
                )
        except Exception as exc:
            # Never fail Mode B matching if optional AI fallback is unavailable
            logger.warning("Mode B AI fallback skipped: %s: %s", type(exc).__name__, exc)

    return {
        "mode": "mode_b",
        "input_type": input_type,
        "extracted_raw_tokens": deduped_tokens,
        "ai_fallback_used": ai_fallback_used,
        "fallback_recipes_added": fallback_recipes_added,
        **match_result,
    }


__all__ = [
    "ALLOWED_AUDIO_TYPES",
    "ALLOWED_IMAGE_TYPES",
    "InvalidDishError",
    "MAX_UPLOAD_BYTES",
    "UNVERIFIED_CAUTION_MESSAGE",
    "discover_from_fridge",
    "identify_finished_dish",
    "parse_json_object",
    "validate_dish_query_basic",
]
