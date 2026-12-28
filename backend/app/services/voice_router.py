"""Sarvam Prism (/v2/systemone) voice-command intent routing helpers."""

from __future__ import annotations

import json
import re
from typing import Any

VALID_INTENTS: tuple[str, ...] = (
    "next_step",
    "prev_step",
    "repeat_step",
    "pause",
    "resume",
    "set_timer",
    "cancel_timer",
    "cooking_qa",
)

NOISY_CONFIDENCE_THRESHOLD = 0.60

INTENT_CRITERIA: dict[str, str] = {
    "next_step": (
        "Explicit command to move forward to the next cooking step "
        "(e.g. next, next step, agla, agle step pe jao, aage, अगला, आगे)."
    ),
    "prev_step": (
        "Explicit command to go back to the previous cooking step "
        "(e.g. previous, prev, back, piche, pichla, peeche, पिछला, पीछे)."
    ),
    "repeat_step": (
        "Explicit command to repeat the current cooking step again "
        "(e.g. repeat, say that again, dobara, phir se, ek baar aur, फिर से, दोहराओ)."
    ),
    "pause": (
        "Explicit command to pause, hold, or wait on the current step "
        "(e.g. pause, wait, hold on, ruko, ruk, stop for a second, रुको)."
    ),
    "resume": (
        "Explicit command to resume or continue cooking after a pause "
        "(e.g. resume, continue, keep going, chalu karo, start again, शुरू)."
    ),
    "set_timer": (
        "Explicit command to start or set a countdown timer or alarm "
        "(e.g. set a timer, timer lagao, 5 minute ka timer, 90 seconds, टाइमर, अलार्म)."
    ),
    "cancel_timer": (
        "Explicit command to cancel, stop, or clear an active timer "
        "(e.g. cancel timer, stop timer, clear timer, timer band karo, timer hatao)."
    ),
    "cooking_qa": (
        "A cooking question (substitutions, heat, ingredients, timing, taste), "
        "general speech, or ambiguous/unclear kitchen background noise that is not "
        "a clear navigation or timer command."
    ),
}

_MARKDOWN_FENCE_RE = re.compile(r"^\s*```(?:json)?\s*|\s*```\s*$", re.IGNORECASE)
_ALNUM_RE = re.compile(r"[0-9a-zA-Z\u0900-\u097F]")
_TIMER_RE = re.compile(
    r"(\d+)\s*(?:hr|hrs|hour|hours|घंटा|घंटे|min|mins|minute|minutes|मिनट|minit|म|"
    r"sec|secs|second|seconds|सेकंड|s)\b",
    re.IGNORECASE,
)
_HOURS_WORD_RE = re.compile(r"\b(?:hr|hrs|hour|hours|घंटा|घंटे)\b", re.IGNORECASE)
_SECONDS_WORD_RE = re.compile(r"\b(?:sec|secs|second|seconds|सेकंड|s)\b", re.IGNORECASE)
_TIMER_WORD_RE = re.compile(r"(?:timer|alarm|टाइमर|अलार्म)", re.IGNORECASE)
_REPEAT_WORD_RE = re.compile(
    r"(?:repeat|again|dobara|phir\s+se|ek\s+baar\s+aur|फिर\s+से|दोहरा)",
    re.IGNORECASE,
)


def _resolve_candidates(candidates: list[str] | None) -> list[str]:
    if not candidates:
        return list(VALID_INTENTS)
    cleaned = [str(c).strip() for c in candidates if str(c).strip()]
    return cleaned or list(VALID_INTENTS)


def extract_timer_seconds(text: str) -> int | None:
    """Extract a positive countdown duration in seconds from English/Hindi/Hinglish text."""
    match = _TIMER_RE.search(text or "")
    if not match:
        return None
    amount = int(match.group(1))
    if amount <= 0:
        return None
    token_text = match.group(0)
    if _HOURS_WORD_RE.search(token_text):
        return amount * 3600
    if _SECONDS_WORD_RE.search(token_text):
        return amount
    return amount * 60


def build_prism_messages(
    text: str,
    candidates: list[str] | None = None,
) -> list[dict[str, str]]:
    """Build concise system+user messages describing intent classification for Prism."""
    allowed = _resolve_candidates(candidates)
    candidate_str = ", ".join(allowed)
    system_prompt = (
        "Classify the spoken Indian kitchen voice command (English, Hindi, Hinglish, "
        f"or any Indian language) into strictly one of: [{candidate_str}]. "
        "Extract timer_seconds as a positive integer for set_timer (e.g. '5 minute ka timer' "
        "-> 300, '90 seconds' -> 90) or null otherwise. "
        'Return compact JSON only: {"intent": "<one_of_candidates>", '
        '"confidence": <0.0_to_1.0>, "timer_seconds": <int_or_null>}.'
    )
    return [
        {"role": "system", "content": system_prompt},
        {"role": "user", "content": text.strip()},
    ]


def build_prism_payload(
    text: str,
    *,
    candidates: list[str] | None = None,
    model: str = "sarvam-prism",
) -> dict[str, Any]:
    """Build the verified Sarvam Prism POST /v2/systemone decision request payload."""
    allowed = _resolve_candidates(candidates)
    criteria = {
        label: INTENT_CRITERIA.get(label, f"Intent matching '{label}'.")
        for label in allowed
    }
    return {
        "model": model,
        "state": text.strip(),
        "questions": {
            "intent": {
                "type": "choice",
                "criteria": criteria,
            }
        },
    }


def _strip_fences(raw: str) -> str:
    return _MARKDOWN_FENCE_RE.sub("", raw).strip()


def _clamp_confidence(value: Any, default: float = 0.0) -> float:
    try:
        num = float(value)
    except (TypeError, ValueError):
        return default
    if num < 0.0:
        return 0.0
    if num > 1.0:
        return 1.0
    return num


def _parse_raw_fields(raw_content: str | dict[str, Any]) -> tuple[str, float, Any]:
    """Extract (intent, confidence, raw_timer_seconds) from /v2/systemone or JSON string."""
    if isinstance(raw_content, dict):
        # Live POST /v2/systemone decision response shape:
        # {"model": "sarvam-prism", "answers": {"intent": {"type": "choice", "choice": "...", "confidence": ...}}}
        answers = raw_content.get("answers")
        if isinstance(answers, dict) and isinstance(answers.get("intent"), dict):
            ans = answers["intent"]
            return (
                str(ans.get("choice", "")).strip(),
                _clamp_confidence(ans.get("confidence"), default=0.0),
                ans.get("timer_seconds"),
            )
        return (
            str(raw_content.get("intent", "")).strip(),
            _clamp_confidence(raw_content.get("confidence"), default=0.0),
            raw_content.get("timer_seconds"),
        )

    cleaned = _strip_fences(str(raw_content))
    data = json.loads(cleaned)
    if not isinstance(data, dict):
        raise ValueError("Prism response JSON must be an object.")
    return _parse_raw_fields(data)


def parse_prism_response(
    raw_content: str | dict[str, Any],
    *,
    original_text: str,
    candidates: list[str] | None = None,
) -> dict[str, Any]:
    """Parse, validate, and apply noisy-kitchen guardrails to a Sarvam Prism response."""
    allowed = _resolve_candidates(candidates)
    allowed_set = set(allowed)
    transcript = (original_text or "").strip()

    try:
        raw_intent, confidence, raw_timer = _parse_raw_fields(raw_content)
    except (ValueError, TypeError, json.JSONDecodeError):
        raw_intent, confidence, raw_timer = ("cooking_qa", 0.0, None)

    intent = raw_intent if raw_intent in allowed_set else "cooking_qa"

    # Guardrail 1: pure noise / < 2 alphanumeric chars must never advance cooking state.
    if len(_ALNUM_RE.findall(transcript)) < 2:
        return {
            "model": "sarvam-prism",
            "intent": "repeat_step",
            "confidence": min(confidence, 0.3) if confidence > 0 else 0.3,
            "timer_seconds": None,
        }

    # Guardrail 2: low-confidence Path 1 navigation/timer intents are downgraded safely.
    if intent != "cooking_qa" and confidence < NOISY_CONFIDENCE_THRESHOLD:
        if _REPEAT_WORD_RE.search(transcript):
            intent = "repeat_step"
        else:
            intent = "cooking_qa"
        timer_seconds = None
    elif intent == "set_timer":
        timer_seconds: int | None = None
        if isinstance(raw_timer, (int, float)) and not isinstance(raw_timer, bool):
            candidate_secs = int(raw_timer)
            if candidate_secs > 0:
                timer_seconds = candidate_secs
        if timer_seconds is None:
            timer_seconds = extract_timer_seconds(transcript)
        if timer_seconds is None and _TIMER_WORD_RE.search(transcript):
            timer_seconds = 300
    else:
        timer_seconds = None

    return {
        "model": "sarvam-prism",
        "intent": intent,
        "confidence": confidence,
        "timer_seconds": timer_seconds,
    }
