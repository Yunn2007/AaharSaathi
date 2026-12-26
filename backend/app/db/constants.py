"""Shared canonical constants for AaharSaathi backend routes and DB helpers."""

from __future__ import annotations

from typing import Literal

HealthGoal = Literal[
    "none",
    "high_protein",
    "low_oil",
    "diabetic_friendly",
    "low_calorie",
]

VALID_HEALTH_GOALS: tuple[str, ...] = (
    "none",
    "high_protein",
    "low_oil",
    "diabetic_friendly",
    "low_calorie",
)

VALID_DIET_TAGS: frozenset[str] = frozenset(
    {"vegetarian", "vegan", "jain", "eggetarian"}
)

VALID_ALLERGENS: frozenset[str] = frozenset(
    {"dairy", "peanuts", "tree_nuts", "gluten", "soy", "eggs", "fish", "sesame"}
)

# Stay safely under Vercel's 4.5 MB serverless request payload cap
MAX_UPLOAD_BYTES: int = 4 * 1024 * 1024  # 4 MB

LANG_SHORT_TO_BCP47: dict[str, str] = {
    "hi": "hi-IN",
    "en": "en-IN",
    "bn": "bn-IN",
    "ta": "ta-IN",
    "te": "te-IN",
    "mr": "mr-IN",
    "gu": "gu-IN",
    "kn": "kn-IN",
    "ml": "ml-IN",
    "pa": "pa-IN",
}

LANG_BCP47_TO_SHORT: dict[str, str] = {
    bcp.lower(): short for short, bcp in LANG_SHORT_TO_BCP47.items()
}


def normalize_lang_code(value: str) -> str:
    """Normalize short ISO ('hi') or BCP-47 ('hi-IN') to canonical short code ('hi')."""
    cleaned = value.strip().lower()
    if cleaned in LANG_SHORT_TO_BCP47:
        return cleaned
    if cleaned in LANG_BCP47_TO_SHORT:
        return LANG_BCP47_TO_SHORT[cleaned]
    supported = ", ".join(sorted(LANG_SHORT_TO_BCP47))
    raise ValueError(
        f"Unsupported language code '{value}'. Supported: {supported} (or matching *-IN BCP-47 codes)."
    )
