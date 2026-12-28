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
    {
        "dairy",
        "peanuts",
        "tree_nuts",
        "gluten",
        "soy",
        "eggs",
        "fish",
        "shellfish",
        "sesame",
    }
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
    "or": "od-IN",  # Odia: Android uses ISO 'or', Sarvam expects 'od-IN'
}

# Accept alternate/alias codes on input and map to canonical short code
_LANG_ALIASES_TO_SHORT: dict[str, str] = {
    **{bcp.lower(): short for short, bcp in LANG_SHORT_TO_BCP47.items()},
    "od": "or",
    "or-in": "or",
}


def normalize_lang_code(value: str) -> str:
    """Normalize short ISO ('hi', 'or') or BCP-47 ('hi-IN', 'od-IN') to canonical short code."""
    cleaned = value.strip().lower()
    if cleaned in LANG_SHORT_TO_BCP47:
        return cleaned
    if cleaned in _LANG_ALIASES_TO_SHORT:
        return _LANG_ALIASES_TO_SHORT[cleaned]
    supported = ", ".join(sorted(LANG_SHORT_TO_BCP47))
    raise ValueError(
        f"Unsupported language code '{value}'. Supported: {supported} (or matching *-IN BCP-47 codes)."
    )


def to_sarvam_bcp47(value: str) -> str:
    """Convert any supported short/alias/BCP-47 language code to Sarvam BCP-47 format."""
    return LANG_SHORT_TO_BCP47[normalize_lang_code(value)]
