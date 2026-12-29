"""Safe recipe personalization: Stage 1 deterministic gate + Stage 2 bounded LLM swap engine."""

from __future__ import annotations

import json
import re
from typing import Any

from app.db.client import compute_recipe_safety_metadata, get_supabase_client
from app.db.queries import evaluate_recipe_safety, fetch_user_safety_profile
from app.services.sarvam_client import SarvamClient

_ALLERGEN_KEYWORDS: dict[str, tuple[str, ...]] = {
    "dairy": (
        "milk",
        "butter",
        "ghee",
        "cream",
        "paneer",
        "curd",
        "yogurt",
        "yoghurt",
        "dahi",
        "cheese",
        "malai",
        "whey",
        "khoya",
        "mawa",
        "buttermilk",
        "lassi",
        "chenna",
    ),
    "peanuts": (
        "peanut",
        "peanuts",
        "groundnut",
        "groundnuts",
        "moongphali",
        "moongfali",
    ),
    "tree_nuts": (
        "cashew",
        "cashews",
        "kaju",
        "almond",
        "almonds",
        "badam",
        "walnut",
        "walnuts",
        "pistachio",
        "pistachios",
        "pista",
        "hazelnut",
        "pecan",
        "macadamia",
        "pine nut",
        "pine nuts",
    ),
    "gluten": (
        "wheat",
        "atta",
        "maida",
        "roti",
        "naan",
        "semolina",
        "sooji",
        "suji",
        "rava",
        "barley",
        "rye",
        "spelt",
        "bread",
        "pasta",
        "noodles",
        "seitan",
        "dalia",
    ),
    "soy": (
        "soy",
        "soya",
        "tofu",
        "edamame",
        "miso",
        "tempeh",
        "tamari",
        "soybean",
        "soybeans",
    ),
    "eggs": ("egg", "eggs", "anda", "mayonnaise", "mayo", "meringue"),
    "fish": (
        "fish",
        "salmon",
        "tuna",
        "cod",
        "mackerel",
        "sardine",
        "anchovy",
        "pomfret",
        "rohu",
        "surmai",
        "prawn",
        "prawns",
        "shrimp",
    ),
    "sesame": ("sesame", "til", "tahini", "gingelly"),
}

_NON_VEG_KEYWORDS: tuple[str, ...] = (
    "chicken",
    "mutton",
    "beef",
    "pork",
    "lamb",
    "meat",
    "gelatin",
    "lard",
) + _ALLERGEN_KEYWORDS["fish"]

_DIET_FORBIDDEN_KEYWORDS: dict[str, tuple[str, ...]] = {
    "jain": (
        "onion",
        "pyaaz",
        "pyaz",
        "kanda",
        "garlic",
        "lahsun",
        "lehsun",
        "potato",
        "aloo",
        "alu",
        "ginger",
        "adrak",
        "carrot",
        "gajar",
        "radish",
        "mooli",
        "beetroot",
        "chukandar",
        "turnip",
        "sweet potato",
        "shakarkandi",
        "yam",
        "honey",
        "shahad",
    )
    + _ALLERGEN_KEYWORDS["eggs"]
    + _NON_VEG_KEYWORDS,
    "vegan": _ALLERGEN_KEYWORDS["dairy"]
    + _ALLERGEN_KEYWORDS["eggs"]
    + _NON_VEG_KEYWORDS
    + ("honey", "shahad"),
    "vegetarian": _ALLERGEN_KEYWORDS["eggs"] + _NON_VEG_KEYWORDS,
    "eggetarian": _NON_VEG_KEYWORDS,
}

_STOP_WORDS: frozenset[str] = frozenset(
    {
        "a",
        "an",
        "and",
        "or",
        "of",
        "with",
        "in",
        "for",
        "to",
        "fresh",
        "chopped",
        "finely",
        "minced",
        "grated",
        "roasted",
        "raw",
        "cooked",
        "warm",
        "hot",
        "cold",
        "low",
        "fat",
        "free",
        "less",
        "lite",
        "light",
        "unsalted",
        "salted",
        "organic",
        "homemade",
        "tbsp",
        "tsp",
        "cup",
        "cups",
        "pinch",
        "taste",
        "paste",
        "powder",
        "oil",
        "water",
    }
)


class DietarySafetyViolation(RuntimeError):
    """Raised when Stage 1 deterministic safety checks block a recipe for a user."""

    def __init__(
        self,
        recipe_title: str,
        violated_diet_tags: list[str] | None = None,
        violated_allergens: list[str] | None = None,
    ) -> None:
        self.recipe_title = recipe_title
        self.violated_diet_tags = sorted(violated_diet_tags or [])
        self.violated_allergens = sorted(violated_allergens or [])

        parts: list[str] = [
            f"Recipe '{recipe_title}' violates user dietary safety constraints; LLM personalization was blocked."
        ]
        if self.violated_diet_tags:
            parts.append(f"Violated diet tags: {', '.join(self.violated_diet_tags)}.")
        if self.violated_allergens:
            parts.append(f"Conflicting allergens: {', '.join(self.violated_allergens)}.")
        super().__init__(" ".join(parts))


def _tokenize_replacement(text: str) -> list[str]:
    cleaned = re.sub(r"[^a-zA-Z0-9\s-]", " ", text.lower())
    tokens: list[str] = []
    seen: set[str] = set()
    for word in cleaned.split():
        if len(word) < 2 or word in _STOP_WORDS:
            continue
        if word not in seen:
            seen.add(word)
            tokens.append(word)
    full_phrase = " ".join(cleaned.split()).strip()
    if full_phrase and full_phrase not in seen:
        tokens.insert(0, full_phrase)
    return tokens


def _keyword_matches(text_lower: str, keyword: str) -> bool:
    if " " in keyword:
        return keyword in text_lower
    return re.search(rf"\b{re.escape(keyword)}\b", text_lower) is not None


def _strip_json_fences(raw: str) -> str:
    text = raw.strip()
    if text.startswith("```"):
        text = re.sub(r"^```(?:json)?\s*", "", text)
        text = re.sub(r"\s*```$", "", text)
    return text.strip()


def validate_swaps_against_exclusions(
    swaps: list[dict[str, Any]],
    hard_diet_tags: list[str],
    excluded_allergens: list[str],
    *,
    supabase_client: Any = None,
) -> tuple[bool, list[str]]:
    """Validate proposed replacement ingredients against user hard diet tags and allergens.

    Uses both `match_ingredient_tokens` RPC + `compute_recipe_safety_metadata`
    and a direct keyword fallback for common allergens and diet-restricted foods.
    """
    norm_diet = [str(t).strip().lower() for t in hard_diet_tags if str(t).strip()]
    norm_allergens = [
        str(a).strip().lower() for a in excluded_allergens if str(a).strip()
    ]
    if not norm_diet and not norm_allergens:
        return (True, [])

    violations: list[str] = []
    seen_violations: set[str] = set()

    def _add_violation(msg: str) -> None:
        if msg not in seen_violations:
            seen_violations.add(msg)
            violations.append(msg)

    all_tokens: list[str] = []
    token_seen: set[str] = set()

    for swap in swaps:
        if not isinstance(swap, dict):
            continue
        replacement = str(swap.get("replacement", "")).strip()
        if not replacement:
            continue
        rep_lower = replacement.lower()

        for allergen in norm_allergens:
            for kw in _ALLERGEN_KEYWORDS.get(allergen, ()):
                if _keyword_matches(rep_lower, kw):
                    _add_violation(
                        f"Replacement '{replacement}' introduces excluded allergen '{allergen}' (matched '{kw}')."
                    )
                    break

        for diet_tag in norm_diet:
            for kw in _DIET_FORBIDDEN_KEYWORDS.get(diet_tag, ()):
                if _keyword_matches(rep_lower, kw):
                    _add_violation(
                        f"Replacement '{replacement}' violates hard diet tag '{diet_tag}' (matched '{kw}')."
                    )
                    break

        for tok in _tokenize_replacement(replacement):
            if tok not in token_seen:
                token_seen.add(tok)
                all_tokens.append(tok)

    if all_tokens:
        client = supabase_client
        if client is None:
            try:
                client = get_supabase_client()
            except Exception:
                client = None

        if client is not None:
            try:
                rpc_res = client.rpc(
                    "match_ingredient_tokens",
                    {"raw_tokens": all_tokens, "sim_threshold": 0.65},
                ).execute()
                matched_ids = sorted(
                    {
                        int(row["ingredient_id"])
                        for row in (rpc_res.data or [])
                        if row.get("ingredient_id") is not None
                    }
                )
                if matched_ids:
                    ing_res = (
                        client.table("normalized_ingredients")
                        .select(
                            "id, canonical_name, is_veg, is_vegan, is_jain, is_eggetarian, allergens"
                        )
                        .in_("id", matched_ids)
                        .execute()
                    )
                    for row in ing_res.data or []:
                        diet_tags, allergens = compute_recipe_safety_metadata([row])
                        is_safe, missing_diet, conflicting = evaluate_recipe_safety(
                            {"diet_tags": diet_tags, "allergens": allergens},
                            norm_diet,
                            norm_allergens,
                        )
                        if not is_safe:
                            canonical = str(row.get("canonical_name", "unknown"))
                            if conflicting:
                                _add_violation(
                                    f"Ingredient '{canonical}' introduces excluded allergens: {', '.join(conflicting)}."
                                )
                            if missing_diet:
                                _add_violation(
                                    f"Ingredient '{canonical}' violates hard diet tags: {', '.join(missing_diet)}."
                                )
            except Exception:
                # Keyword fallback already ran above; do not crash validation on transient DB errors.
                pass

    return (len(violations) == 0, violations)


def _normalize_steps(raw_steps: list[dict[str, Any]]) -> list[dict[str, Any]]:
    steps: list[dict[str, Any]] = []
    for idx, item in enumerate(raw_steps, start=1):
        if not isinstance(item, dict):
            continue
        step_num = int(item.get("step", idx))
        instruction = str(item.get("instruction", "")).strip()
        timer_sec = item.get("timer_sec")
        if timer_sec is not None:
            try:
                timer_sec = int(timer_sec)
            except (TypeError, ValueError):
                timer_sec = None
        steps.append(
            {
                "step": step_num,
                "instruction": instruction,
                "timer_sec": timer_sec,
            }
        )
    return steps


def _build_personalization_messages(
    *,
    title: str,
    ingredients: list[dict[str, Any]],
    steps: list[dict[str, Any]],
    health_goal: str,
    spice_level: int,
    sweetness_level: int,
    hard_diet_tags: list[str],
    excluded_allergens: list[str],
    protein_target_grams: int | None = None,
    violation_feedback: list[str] | None = None,
) -> list[dict[str, str]]:
    system_prompt = (
        "You are Anjali, an Indian culinary nutritionist AI. "
        "Personalize the given recipe for the user's health goal, spice level (1-5), "
        "and sweetness level (1-5) while STRICTLY obeying all forbidden allergens and hard diet tags. "
        "Patch ONLY the steps that actually need changes; keep core cooking ratios, temperatures, "
        "and timing intact. "
        "Respond with valid JSON ONLY in this exact schema:\n"
        '{"tweak_summary": "<short summary>", '
        '"swaps": [{"original": "<item>", "replacement": "<safe item>", "reason": "<why>"}], '
        '"patched_steps": [{"step": <int>, "instruction": "<updated instruction>"}]}'
    )
    if protein_target_grams is not None and health_goal == "high_protein":
        system_prompt += (
            f"\nTarget approximately {protein_target_grams}g protein per serving."
        )

    constraints: dict[str, Any] = {
        "recipe_title": title,
        "health_goal": health_goal,
        "spice_level_1_to_5": spice_level,
        "sweetness_level_1_to_5": sweetness_level,
        "required_hard_diet_tags": hard_diet_tags,
        "forbidden_allergens": excluded_allergens,
        "ingredients": ingredients,
        "steps": steps,
    }
    if protein_target_grams is not None and health_goal == "high_protein":
        constraints["protein_target_grams"] = protein_target_grams
    user_content = json.dumps(constraints, ensure_ascii=False)
    if violation_feedback:
        user_content += (
            "\n\nYour previous response was REJECTED for safety violations:\n- "
            + "\n- ".join(violation_feedback)
            + "\nReturn a corrected JSON response using ONLY safe replacements."
        )

    return [
        {"role": "system", "content": system_prompt},
        {"role": "user", "content": user_content},
    ]


def _merge_patched_steps(
    original_steps: list[dict[str, Any]],
    patched_steps: list[dict[str, Any]],
) -> tuple[list[dict[str, Any]], list[int]]:
    patch_map: dict[int, str] = {}
    for item in patched_steps:
        if not isinstance(item, dict):
            continue
        try:
            step_num = int(item["step"])
        except (KeyError, TypeError, ValueError):
            continue
        instruction = str(item.get("instruction", "")).strip()
        if instruction:
            patch_map[step_num] = instruction

    merged: list[dict[str, Any]] = []
    modified_numbers: list[int] = []
    for orig in original_steps:
        step_num = int(orig["step"])
        orig_instr = str(orig["instruction"])
        new_instr = patch_map.get(step_num, orig_instr)
        if new_instr != orig_instr:
            modified_numbers.append(step_num)
        merged.append(
            {
                "step": step_num,
                "instruction": new_instr,
                "timer_sec": orig.get("timer_sec"),
            }
        )

    return (merged, sorted(modified_numbers))


def _parse_llm_patch(raw_content: str) -> tuple[str, list[dict[str, Any]], list[dict[str, Any]]]:
    cleaned = _strip_json_fences(raw_content)
    parsed = json.loads(cleaned)
    if not isinstance(parsed, dict):
        raise ValueError("LLM personalization response must be a JSON object.")

    tweak_summary = str(parsed.get("tweak_summary", "")).strip()
    raw_swaps = parsed.get("swaps") or []
    swaps: list[dict[str, Any]] = []
    if isinstance(raw_swaps, list):
        for s in raw_swaps:
            if not isinstance(s, dict):
                continue
            orig = str(s.get("original", "")).strip()
            repl = str(s.get("replacement", "")).strip()
            reason = str(s.get("reason", "")).strip()
            if orig or repl:
                swaps.append(
                    {"original": orig, "replacement": repl, "reason": reason}
                )

    raw_patched = parsed.get("patched_steps") or []
    patched_steps = raw_patched if isinstance(raw_patched, list) else []
    return (tweak_summary, swaps, patched_steps)


async def _call_llm_for_patch(
    client: SarvamClient,
    messages: list[dict[str, str]],
) -> tuple[str, list[dict[str, Any]], list[dict[str, Any]]]:
    res = await client.chat_105b(
        messages,
        model="sarvam-105b",
        temperature=0.3,
        max_tokens=1600,
        reasoning_effort="none",
        response_format={"type": "json_object"},
    )
    return _parse_llm_patch(str(res.get("content", "")))


async def personalize_recipe(
    recipe: dict[str, Any],
    *,
    user_id: str | None,
    health_goal: str,
    spice_level: int = 3,
    sweetness_level: int = 3,
    protein_target_grams: int | None = None,
    sarvam_client: SarvamClient | None = None,
    supabase_client: Any = None,
) -> dict[str, Any]:
    """Run Stage 1 deterministic safety check followed by Stage 2 bounded LLM swap engine."""
    recipe_id = int(recipe["id"])
    title = str(recipe.get("title", "")).strip()
    is_verified = bool(recipe.get("is_verified", False))
    raw_ingredients = recipe.get("ingredients")
    if raw_ingredients is None:
        raw_ingredients = recipe.get("ingredients_json") or []
    raw_steps = recipe.get("steps")
    if raw_steps is None:
        raw_steps = recipe.get("steps_json") or []
    original_steps = _normalize_steps(list(raw_steps))

    # Stage 1: Deterministic gate BEFORE any LLM call
    hard_diet_tags, excluded_allergens, _ = fetch_user_safety_profile(user_id)
    is_safe, missing_diet, conflicting_allergens = evaluate_recipe_safety(
        recipe, hard_diet_tags, excluded_allergens
    )
    if not is_safe:
        raise DietarySafetyViolation(
            recipe_title=title,
            violated_diet_tags=missing_diet,
            violated_allergens=conflicting_allergens,
        )

    # Fast path (no-op)
    if health_goal == "none" and spice_level == 3 and sweetness_level == 3:
        return {
            "recipe_id": recipe_id,
            "title": title,
            "health_goal": health_goal,
            "is_verified": is_verified,
            "show_caution_banner": not is_verified,
            "stage1_passed": True,
            "swap_validation_passed": True,
            "tweak_summary": "No changes needed — recipe already matches your preferences.",
            "modified_step_numbers": [],
            "swaps": [],
            "steps": original_steps,
        }

    async def _run_with_client(client: SarvamClient) -> dict[str, Any]:
        messages = _build_personalization_messages(
            title=title,
            ingredients=list(raw_ingredients),
            steps=original_steps,
            health_goal=health_goal,
            spice_level=spice_level,
            sweetness_level=sweetness_level,
            hard_diet_tags=hard_diet_tags,
            excluded_allergens=excluded_allergens,
            protein_target_grams=protein_target_grams,
        )
        tweak_summary, swaps, patched_steps = await _call_llm_for_patch(client, messages)
        valid, reasons = validate_swaps_against_exclusions(
            swaps,
            hard_diet_tags,
            excluded_allergens,
            supabase_client=supabase_client,
        )

        # Retry ONCE with explicit safety violation feedback if first pass leaked
        if not valid:
            retry_messages = _build_personalization_messages(
                title=title,
                ingredients=list(raw_ingredients),
                steps=original_steps,
                health_goal=health_goal,
                spice_level=spice_level,
                sweetness_level=sweetness_level,
                hard_diet_tags=hard_diet_tags,
                excluded_allergens=excluded_allergens,
                protein_target_grams=protein_target_grams,
                violation_feedback=reasons,
            )
            tweak_summary, swaps, patched_steps = await _call_llm_for_patch(
                client, retry_messages
            )
            valid, reasons = validate_swaps_against_exclusions(
                swaps,
                hard_diet_tags,
                excluded_allergens,
                supabase_client=supabase_client,
            )

        if not valid:
            return {
                "recipe_id": recipe_id,
                "title": title,
                "health_goal": health_goal,
                "is_verified": is_verified,
                "show_caution_banner": not is_verified,
                "stage1_passed": True,
                "swap_validation_passed": False,
                "tweak_summary": (
                    "Safety fallback: AI-suggested swaps were rejected to protect your "
                    "dietary restrictions (" + "; ".join(reasons) + "). Showing original steps."
                ),
                "modified_step_numbers": [],
                "swaps": [],
                "steps": original_steps,
            }

        merged_steps, modified_step_numbers = _merge_patched_steps(
            original_steps, patched_steps
        )
        return {
            "recipe_id": recipe_id,
            "title": title,
            "health_goal": health_goal,
            "is_verified": is_verified,
            "show_caution_banner": not is_verified,
            "stage1_passed": True,
            "swap_validation_passed": True,
            "tweak_summary": tweak_summary or "Personalized recipe steps for your preferences.",
            "modified_step_numbers": modified_step_numbers,
            "swaps": swaps,
            "steps": merged_steps,
        }

    if sarvam_client is not None:
        return await _run_with_client(sarvam_client)

    async with SarvamClient() as client:
        return await _run_with_client(client)
