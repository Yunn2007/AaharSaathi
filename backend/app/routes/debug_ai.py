"""Smoke-test route verifying live Sarvam AI chat + translation integration."""

from __future__ import annotations

import time

from fastapi import APIRouter, HTTPException

from app.services.sarvam_client import (
    SarvamAPIError,
    SarvamClient,
    SarvamConfigError,
)

router = APIRouter(prefix="/api/v1/debug", tags=["debug"])

_PING_PROMPT = (
    "Give one short, practical Indian cooking tip in English. "
    "Keep it strictly under 15 words. Reply with only the tip."
)


@router.get("/ping-ai")
async def ping_ai(target_lang: str = "hi-IN") -> dict[str, object]:
    """Smoke-test Sarvam sarvam-105b chat and mayura:v1 translation."""
    start = time.perf_counter()
    try:
        async with SarvamClient() as client:
            chat_result = await client.chat_105b(
                messages=[{"role": "user", "content": _PING_PROMPT}],
                model="sarvam-105b",
                max_tokens=128,
                reasoning_effort="none",
            )
            english_tip = str(chat_result["content"]).strip()
            translation_result = await client.translate_mayura(
                text=english_tip,
                source_language_code="en-IN",
                target_language_code=target_lang,
            )
    except SarvamConfigError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except SarvamAPIError as exc:
        raise HTTPException(status_code=502, detail=str(exc)) from exc

    latency_ms = int((time.perf_counter() - start) * 1000)
    return {
        "status": "ok",
        "chat_model": "sarvam-105b",
        "translate_model": "mayura:v1",
        "english_tip": english_tip,
        "target_lang": target_lang,
        "translated_tip": str(translation_result["translated_text"]).strip(),
        "latency_ms": latency_ms,
    }
