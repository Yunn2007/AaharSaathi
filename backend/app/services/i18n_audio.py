"""10-language Mayura translation, Bulbul TTS batch audio, and recipe_translations caching."""

from __future__ import annotations

import asyncio
import re
from typing import Any

from app.db.client import get_supabase_client
from app.db.constants import LANG_SHORT_TO_BCP47, normalize_lang_code
from app.services.sarvam_client import SarvamClient

_MAX_CHUNK_CHARS = 950
_TRANSLATE_CONCURRENCY = 5
_TTS_CONCURRENCY = 4


def _split_for_mayura(text: str, max_chars: int = _MAX_CHUNK_CHARS) -> list[str]:
    cleaned = text.strip()
    if len(cleaned) <= max_chars:
        return [cleaned] if cleaned else []

    sentences = re.split(r"(?<=[.!?।])\s+", cleaned)
    chunks: list[str] = []
    current = ""

    for sentence in sentences:
        if not sentence:
            continue
        if len(sentence) > max_chars:
            if current:
                chunks.append(current)
                current = ""
            for start in range(0, len(sentence), max_chars):
                chunks.append(sentence[start : start + max_chars].strip())
            continue

        candidate = f"{current} {sentence}".strip() if current else sentence
        if len(candidate) <= max_chars:
            current = candidate
        else:
            if current:
                chunks.append(current)
            current = sentence

    if current:
        chunks.append(current)
    return chunks


async def translate_text_chunked(
    client: SarvamClient,
    text: str,
    target_bcp47: str,
) -> str:
    """Translate text into target_bcp47 via mayura:v1, splitting >950-char strings safely."""
    if not text or not text.strip() or target_bcp47 == "en-IN":
        return text

    chunks = _split_for_mayura(text, _MAX_CHUNK_CHARS)
    translated_parts: list[str] = []
    for chunk in chunks:
        res = await client.translate_mayura(
            chunk,
            source_language_code="en-IN",
            target_language_code=target_bcp47,
            mode="classic-colloquial",
        )
        translated_parts.append(str(res["translated_text"]).strip())
    return " ".join(part for part in translated_parts if part)


def _extract_raw_steps(recipe: dict[str, Any]) -> list[dict[str, Any]]:
    raw_steps = recipe.get("steps")
    if raw_steps is None:
        raw_steps = recipe.get("steps_json") or []
    normalized: list[dict[str, Any]] = []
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
        normalized.append(
            {
                "step": step_num,
                "english_instruction": instruction,
                "timer_sec": timer_sec,
            }
        )
    return normalized


def _lookup_translation_cache(
    client: Any,
    recipe_id: int,
    lang_short: str,
    health_goal: str,
) -> dict[str, Any] | None:
    if client is None:
        return None
    res = (
        client.table("recipe_translations")
        .select("translated_title, translated_steps, tweak_summary")
        .eq("recipe_id", recipe_id)
        .eq("lang", lang_short)
        .eq("health_goal", health_goal)
        .limit(1)
        .execute()
    )
    rows = res.data or []
    return rows[0] if rows else None


def _upsert_translation_cache(
    client: Any,
    *,
    recipe_id: int,
    lang_short: str,
    health_goal: str,
    translated_title: str,
    translated_steps: list[dict[str, Any]],
    tweak_summary: str | None,
) -> None:
    if client is None:
        return
    payload = {
        "recipe_id": recipe_id,
        "lang": lang_short,
        "health_goal": health_goal,
        "translated_title": translated_title,
        "translated_steps": translated_steps,
        "tweak_summary": tweak_summary,
    }
    client.table("recipe_translations").upsert(
        payload,
        on_conflict="recipe_id,lang,health_goal",
    ).execute()


async def prefetch_cooking_session(
    *,
    recipe: dict[str, Any],
    lang: str = "hi",
    health_goal: str = "none",
    include_audio: bool = True,
    speaker: str = "default",
    audio_format: str = "mp3",
    sarvam_client: SarvamClient | None = None,
    supabase_client: Any = None,
) -> dict[str, Any]:
    """Return translated recipe steps and optional batch Bulbul TTS audio with DB caching."""
    lang_short = normalize_lang_code(lang)
    sarvam_lang_code = LANG_SHORT_TO_BCP47[lang_short]

    recipe_id = int(recipe["id"])
    english_title = str(recipe.get("title", "")).strip()
    is_verified = bool(recipe.get("is_verified", False))
    english_steps = _extract_raw_steps(recipe)
    english_by_step = {
        s["step"]: s["english_instruction"] for s in english_steps
    }

    db_client = supabase_client
    if db_client is None:
        db_client = get_supabase_client()

    cached = _lookup_translation_cache(db_client, recipe_id, lang_short, health_goal)

    async def _run_with_client(client: SarvamClient) -> dict[str, Any]:
        if cached is not None:
            cache_status = "HIT"
            translated_title = str(cached.get("translated_title") or english_title)
            tweak_summary = cached.get("tweak_summary")
            cached_steps = cached.get("translated_steps") or []
            steps_for_audio: list[dict[str, Any]] = []
            for idx, item in enumerate(cached_steps, start=1):
                if not isinstance(item, dict):
                    continue
                step_num = int(item.get("step", idx))
                eng_instr = str(
                    item.get("english_instruction")
                    or english_by_step.get(step_num, "")
                )
                steps_for_audio.append(
                    {
                        "step": step_num,
                        "english_instruction": eng_instr,
                        "instruction": str(item.get("instruction") or eng_instr),
                        "timer_sec": item.get("timer_sec"),
                    }
                )
        else:
            cache_status = "MISS"
            tweak_summary = None
            trans_sem = asyncio.Semaphore(_TRANSLATE_CONCURRENCY)

            async def _bounded_translate(value: str) -> str:
                async with trans_sem:
                    return await translate_text_chunked(client, value, sarvam_lang_code)

            title_task = _bounded_translate(english_title)
            step_tasks = [
                _bounded_translate(s["english_instruction"]) for s in english_steps
            ]
            results = await asyncio.gather(title_task, *step_tasks)
            translated_title = results[0]
            translated_instructions = results[1:]

            steps_for_audio = []
            cache_steps_payload: list[dict[str, Any]] = []
            for s, t_instr in zip(english_steps, translated_instructions):
                row = {
                    "step": s["step"],
                    "english_instruction": s["english_instruction"],
                    "instruction": t_instr,
                    "timer_sec": s["timer_sec"],
                }
                steps_for_audio.append(row)
                cache_steps_payload.append(row)

            _upsert_translation_cache(
                db_client,
                recipe_id=recipe_id,
                lang_short=lang_short,
                health_goal=health_goal,
                translated_title=translated_title,
                translated_steps=cache_steps_payload,
                tweak_summary=tweak_summary,
            )

        final_steps: list[dict[str, Any]] = []
        if include_audio and steps_for_audio:
            tts_sem = asyncio.Semaphore(_TTS_CONCURRENCY)

            async def _bounded_tts(instruction: str) -> dict[str, Any]:
                async with tts_sem:
                    return await client.tts_bulbul(
                        instruction,
                        language_code=sarvam_lang_code,
                        speaker=speaker,
                        output_audio_codec=audio_format,
                    )

            tts_results = await asyncio.gather(
                *[_bounded_tts(s["instruction"]) for s in steps_for_audio]
            )
            for s, tts in zip(steps_for_audio, tts_results):
                final_steps.append(
                    {
                        "step": s["step"],
                        "english_instruction": s["english_instruction"],
                        "instruction": s["instruction"],
                        "timer_sec": s["timer_sec"],
                        "audio_format": tts["audio_format"],
                        "audio_base64": tts["audio_base64"],
                        "audio_url": None,
                    }
                )
        else:
            for s in steps_for_audio:
                final_steps.append(
                    {
                        "step": s["step"],
                        "english_instruction": s["english_instruction"],
                        "instruction": s["instruction"],
                        "timer_sec": s["timer_sec"],
                        "audio_format": None,
                        "audio_base64": None,
                        "audio_url": None,
                    }
                )

        return {
            "recipe_id": recipe_id,
            "lang": lang_short,
            "sarvam_lang_code": sarvam_lang_code,
            "health_goal": health_goal,
            "cache_status": cache_status,
            "is_verified": is_verified,
            "show_caution_banner": not is_verified,
            "translated_title": translated_title,
            "tweak_summary": tweak_summary,
            "steps": final_steps,
        }

    if sarvam_client is not None:
        return await _run_with_client(sarvam_client)

    async with SarvamClient() as client:
        return await _run_with_client(client)
