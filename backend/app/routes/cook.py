"""Personalization, Start Cooking pre-fetch, and hands-free voice command routes."""

from __future__ import annotations

import re
import time
from typing import Any, Literal

from fastapi import APIRouter, File, Form, HTTPException, UploadFile
from pydantic import BaseModel, Field

from app.db.client import get_supabase_client
from app.db.constants import (
    HealthGoal,
    MAX_UPLOAD_BYTES,
    normalize_lang_code,
    to_sarvam_bcp47,
)
from app.db.queries import (
    DietaryViolationError,
    assert_recipe_safe_for_user,
    fetch_user_safety_profile,
)
from app.services.discovery import ALLOWED_AUDIO_TYPES
from app.services.i18n_audio import prefetch_cooking_session
from app.services.personalization import DietarySafetyViolation, personalize_recipe
from app.services.sarvam_client import SarvamAPIError, SarvamClient, SarvamConfigError

router = APIRouter(tags=["cook"])

_PATH_1_CANDIDATES = [
    "next_step",
    "prev_step",
    "repeat_step",
    "pause",
    "resume",
    "set_timer",
    "cancel_timer",
    "cooking_qa",
]

_TIMER_RE = re.compile(
    r"(\d+)\s*(?:min|mins|minute|minutes|मिनट|म|minit|sec|secs|second|seconds|सेकंड|s)\b",
    re.IGNORECASE,
)
_SECONDS_WORD_RE = re.compile(r"\b(sec|secs|second|seconds|सेकंड)\b", re.IGNORECASE)


class PersonalizeRequest(BaseModel):
    user_id: str | None = None
    health_goal: HealthGoal = "none"
    spice_level: int = Field(default=3, ge=1, le=5)
    sweetness_level: int = Field(default=3, ge=1, le=5)
    protein_target_grams: int | None = Field(default=None, ge=10, le=120)


class PrefetchRequest(BaseModel):
    recipe_id: int
    lang: str = "hi"
    health_goal: HealthGoal = "none"
    user_id: str | None = None
    include_audio: bool = True
    speaker: str = "default"
    audio_format: Literal["mp3", "wav"] = "mp3"


def _fetch_recipe_or_404(recipe_id: int) -> dict[str, Any]:
    try:
        client = get_supabase_client()
        response = (
            client.table("recipes")
            .select("*")
            .eq("id", recipe_id)
            .limit(1)
            .execute()
        )
    except RuntimeError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except Exception as exc:
        raise HTTPException(
            status_code=502,
            detail=f"Failed to fetch recipe: {type(exc).__name__}: {exc}",
        ) from exc
    rows = response.data or []
    if not rows:
        raise HTTPException(status_code=404, detail=f"Recipe {recipe_id} not found.")
    return rows[0]


def _extract_timer_seconds(transcript: str) -> int | None:
    match = _TIMER_RE.search(transcript)
    if not match:
        return None
    amount = int(match.group(1))
    if amount <= 0:
        return None
    token_text = match.group(0)
    if _SECONDS_WORD_RE.search(token_text):
        return amount
    return amount * 60


def _fallback_classify_intent(transcript: str) -> tuple[str, int | None, float]:
    """Deterministic fallback intent classifier used until Sarvam Prism is wired."""
    text = transcript.strip().lower()

    if any(kw in text for kw in ("cancel timer", "stop timer", "clear timer", "timer band", "timer hatao")):
        return ("cancel_timer", None, 0.9)
    if "timer" in text or "अलार्म" in text or "टाइमर" in text:
        secs = _extract_timer_seconds(text)
        if secs is not None:
            return ("set_timer", secs, 0.92)
        return ("set_timer", 300, 0.7)
    if any(kw in text for kw in ("repeat", "again", "dobara", "phir se", "ek baar aur", "फिर से", "दोहरा")):
        return ("repeat_step", None, 0.9)
    if any(kw in text for kw in ("previous", "prev", "back", "piche", "pichla", "peeche", "पिछला", "पीछे")):
        return ("prev_step", None, 0.9)
    if any(kw in text for kw in ("next", "forward", "agla", "agle", "aage", "अगला", "आगे")):
        return ("next_step", None, 0.9)
    if any(kw in text for kw in ("pause", "wait", "stop", "ruko", "ruk", "रुको")):
        return ("pause", None, 0.88)
    if any(kw in text for kw in ("resume", "continue", "chalu", "start again", "शुरू")):
        return ("resume", None, 0.88)

    return ("cooking_qa", None, 0.75)


async def _read_voice_clip(audio: UploadFile) -> tuple[bytes, str, str]:
    content_type = (audio.content_type or "").strip().lower()
    if content_type not in ALLOWED_AUDIO_TYPES:
        allowed_str = ", ".join(sorted(ALLOWED_AUDIO_TYPES))
        raise HTTPException(
            status_code=400,
            detail=f"Unsupported audio MIME type '{content_type}'. Allowed: {allowed_str}.",
        )

    raw = await audio.read()
    if len(raw) > MAX_UPLOAD_BYTES:
        raise HTTPException(
            status_code=413,
            detail=f"audio exceeds maximum upload size of {MAX_UPLOAD_BYTES} bytes (4 MB).",
        )
    if not raw:
        raise HTTPException(status_code=400, detail="Uploaded audio clip is empty.")

    return (raw, content_type, audio.filename or "voice_command.wav")


@router.post("/api/v1/recipes/{recipe_id}/personalize")
async def personalize_recipe_route(
    recipe_id: int,
    body: PersonalizeRequest,
) -> dict[str, Any]:
    """Stage 1 deterministic safety check + Stage 2 bounded Sarvam-105B swap engine."""
    recipe = _fetch_recipe_or_404(recipe_id)
    try:
        return await personalize_recipe(
            recipe,
            user_id=body.user_id,
            health_goal=body.health_goal,
            spice_level=body.spice_level,
            sweetness_level=body.sweetness_level,
            protein_target_grams=body.protein_target_grams,
        )
    except DietarySafetyViolation as exc:
        raise HTTPException(status_code=403, detail=str(exc)) from exc
    except SarvamConfigError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except SarvamAPIError as exc:
        raise HTTPException(status_code=502, detail=str(exc)) from exc
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc


@router.post("/api/v1/cook/prefetch")
async def cook_prefetch_route(body: PrefetchRequest) -> dict[str, Any]:
    """Pre-fetch translated cooking steps (Mayura) and batch audio (Bulbul TTS)."""
    try:
        normalize_lang_code(body.lang)
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc

    recipe = _fetch_recipe_or_404(body.recipe_id)
    try:
        assert_recipe_safe_for_user(recipe, body.user_id)
        return await prefetch_cooking_session(
            recipe=recipe,
            lang=body.lang,
            health_goal=body.health_goal,
            include_audio=body.include_audio,
            speaker=body.speaker,
            audio_format=body.audio_format,
        )
    except DietaryViolationError as exc:
        raise HTTPException(status_code=403, detail=exc.detail) from exc
    except SarvamConfigError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except SarvamAPIError as exc:
        raise HTTPException(status_code=502, detail=str(exc)) from exc
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc
    except RuntimeError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc


@router.post("/api/v1/cook/voice-command")
async def cook_voice_command_route(
    audio: UploadFile | None = File(default=None),
    text: str | None = Form(default=None),
    recipe_id: int = Form(..., ge=1),
    current_step: int = Form(..., ge=1),
    lang: str = Form(default="hi"),
    user_id: str | None = Form(default=None),
) -> dict[str, Any]:
    """Hands-free 'Hey Anjali' voice command endpoint.

    Pipeline:
      1. Validate either audio upload (<= 4 MB, supported MIME) or non-empty text.
      2. Fetch recipe + enforce Stage 1 dietary safety gate when user_id is set.
      3. Transcribe speech via Saaras STT (skipped when `text` is supplied directly).
      4. Route intent via Sarvam Prism (falls back cleanly to deterministic
         classifier if `route_prism` is still stubbed).
      5. Path 1 -> instant local nav/timer action.
         Path 2 -> contextual Sarvam-105B answer + Bulbul TTS MP3 reply.
    """
    start = time.perf_counter()
    try:
        canon_lang = normalize_lang_code(lang)
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc
    sarvam_lang = to_sarvam_bcp47(canon_lang)

    cleaned_text = (text or "").strip()
    if audio is None and not cleaned_text:
        raise HTTPException(
            status_code=400,
            detail="Provide either an audio clip or text command.",
        )

    audio_bytes: bytes | None = None
    audio_mime = "audio/wav"
    audio_filename = "voice_command.wav"
    if audio is not None:
        audio_bytes, audio_mime, audio_filename = await _read_voice_clip(audio)

    recipe = _fetch_recipe_or_404(recipe_id)

    steps = list(recipe.get("steps_json") or [])
    if steps and current_step > len(steps):
        raise HTTPException(
            status_code=400,
            detail=f"current_step {current_step} exceeds total steps ({len(steps)}).",
        )
    step_obj = steps[current_step - 1] if steps else {}
    step_instruction = str(step_obj.get("instruction", ""))

    try:
        assert_recipe_safe_for_user(recipe, user_id)
        hard_diet, excluded_allergens, _ = fetch_user_safety_profile(user_id)

        async with SarvamClient() as client:
            if cleaned_text and audio_bytes is None:
                transcript = cleaned_text
            else:
                assert audio_bytes is not None
                stt_res = await client.stt_saaras(
                    audio_bytes,
                    filename=audio_filename,
                    content_type=audio_mime,
                    mode="translate",
                )
                transcript = str(stt_res.get("transcript", "")).strip()
                if not transcript:
                    raise HTTPException(
                        status_code=400,
                        detail="Could not transcribe any speech from the audio clip.",
                    )

            router_used = "sarvam_prism"
            timer_seconds: int | None = None
            try:
                prism_res = await client.route_prism(
                    transcript,
                    candidates=_PATH_1_CANDIDATES,
                )
                intent = str(prism_res.get("intent", "cooking_qa")).strip()
                confidence = float(prism_res.get("confidence", 0.85))
                if intent == "set_timer":
                    timer_seconds = (
                        int(prism_res["timer_seconds"])
                        if prism_res.get("timer_seconds") is not None
                        else _extract_timer_seconds(transcript) or 300
                    )
            except NotImplementedError:
                router_used = "deterministic_fallback"
                intent, timer_seconds, confidence = _fallback_classify_intent(transcript)

            if intent != "cooking_qa":
                latency_ms = int((time.perf_counter() - start) * 1000)
                return {
                    "path": "path_1",
                    "intent": intent,
                    "router": router_used,
                    "transcript": transcript,
                    "confidence": round(confidence, 3),
                    "timer_seconds": timer_seconds,
                    "answer_text": None,
                    "audio_format": None,
                    "audio_base64": None,
                    "latency_ms": latency_ms,
                }

            # Path 2: contextual cooking Q&A via Sarvam 105B + Bulbul MP3
            safety_note = ""
            if hard_diet or excluded_allergens:
                safety_note = (
                    f" Respect user hard diet={hard_diet} and never suggest "
                    f"excluded allergens={excluded_allergens}."
                )
            prompt = (
                f"You are Anjali, a concise Indian home-cooking voice assistant. "
                f"Recipe: {recipe['title']}. Current step ({current_step}/{max(1, len(steps))}): "
                f"{step_instruction}.{safety_note} "
                f"Answer the user's question in 1-2 short, practical spoken sentences "
                f"(under 40 words) suitable for reading aloud in a kitchen. "
                f"Question: {transcript}"
            )
            chat_res = await client.chat_105b(
                messages=[{"role": "user", "content": prompt}],
                model="sarvam-105b",
                temperature=0.3,
                max_tokens=160,
                reasoning_effort="none",
            )
            answer_en = str(chat_res["content"]).strip()

            answer_text = answer_en
            if canon_lang != "en":
                tr_res = await client.translate_mayura(
                    text=answer_en,
                    source_language_code="en-IN",
                    target_language_code=sarvam_lang,
                )
                answer_text = str(tr_res["translated_text"]).strip()

            tts_res = await client.tts_bulbul(
                answer_text,
                language_code=sarvam_lang,
                output_audio_codec="mp3",
            )
            latency_ms = int((time.perf_counter() - start) * 1000)
            return {
                "path": "path_2",
                "intent": "cooking_qa",
                "router": router_used,
                "transcript": transcript,
                "confidence": round(confidence, 3),
                "timer_seconds": None,
                "answer_text": answer_text,
                "audio_format": tts_res.get("audio_format", "mp3"),
                "audio_base64": tts_res.get("audio_base64"),
                "latency_ms": latency_ms,
            }
    except DietaryViolationError as exc:
        raise HTTPException(status_code=403, detail=exc.detail) from exc
    except HTTPException:
        raise
    except SarvamConfigError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except SarvamAPIError as exc:
        raise HTTPException(status_code=502, detail=str(exc)) from exc
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc
    except RuntimeError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
