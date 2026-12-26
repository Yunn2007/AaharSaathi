"""Multimodal discovery routes: Mode A (/dish) and Mode B (/fridge)."""

from __future__ import annotations

from typing import Any

from fastapi import APIRouter, File, Form, HTTPException, UploadFile

from app.services.discovery import (
    ALLOWED_AUDIO_TYPES,
    ALLOWED_IMAGE_TYPES,
    MAX_UPLOAD_BYTES,
    discover_from_fridge,
    identify_finished_dish,
)
from app.services.sarvam_client import SarvamAPIError, SarvamConfigError
from app.services.serpapi_client import SerpAPIError

router = APIRouter(prefix="/api/v1/discover", tags=["discovery"])


async def _read_validated_upload(
    upload: UploadFile | None,
    allowed_types: frozenset[str],
    field_name: str,
) -> tuple[bytes | None, str | None, str | None]:
    if upload is None:
        return (None, None, None)

    content_type = (upload.content_type or "").strip().lower()
    if content_type not in allowed_types:
        allowed_str = ", ".join(sorted(allowed_types))
        raise HTTPException(
            status_code=400,
            detail=f"Unsupported {field_name} MIME type '{content_type}'. Allowed: {allowed_str}.",
        )

    raw = await upload.read()
    if len(raw) > MAX_UPLOAD_BYTES:
        raise HTTPException(
            status_code=413,
            detail=f"{field_name} exceeds maximum upload size of {MAX_UPLOAD_BYTES} bytes (4 MB).",
        )
    if not raw:
        raise HTTPException(status_code=400, detail=f"Uploaded {field_name} file is empty.")

    return (raw, content_type, upload.filename or f"{field_name}.bin")


@router.post("/dish")
async def discover_dish(
    image: UploadFile | None = File(default=None),
    audio: UploadFile | None = File(default=None),
    query: str | None = Form(default=None),
    image_url: str | None = Form(default=None),
    user_id: str | None = Form(default=None),
    lang: str = Form(default="en"),
) -> dict[str, Any]:
    """Mode A: Identify a finished dish from image, audio, or text query."""
    cleaned_query = (query or "").strip() or None
    cleaned_image_url = (image_url or "").strip() or None

    if image is None and audio is None and not cleaned_query and not cleaned_image_url:
        raise HTTPException(
            status_code=400,
            detail="Provide at least one of 'image', 'image_url', 'audio', or 'query'.",
        )

    image_bytes, image_mime, _ = await _read_validated_upload(
        image, ALLOWED_IMAGE_TYPES, "image"
    )
    audio_bytes, audio_mime, audio_filename = await _read_validated_upload(
        audio, ALLOWED_AUDIO_TYPES, "audio"
    )

    try:
        return await identify_finished_dish(
            image_bytes=image_bytes,
            image_mime=image_mime,
            image_url=cleaned_image_url,
            audio_bytes=audio_bytes,
            audio_filename=audio_filename or "audio.wav",
            audio_mime=audio_mime or "audio/wav",
            query=cleaned_query,
            user_id=(user_id or "").strip() or None,
            lang=lang,
        )
    except SarvamConfigError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except (SarvamAPIError, SerpAPIError) as exc:
        raise HTTPException(status_code=502, detail=str(exc)) from exc
    except RuntimeError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc


@router.post("/fridge")
async def discover_fridge(
    image: UploadFile | None = File(default=None),
    audio: UploadFile | None = File(default=None),
    text: str | None = Form(default=None),
    user_id: str | None = Form(default=None),
    lang: str = Form(default="en"),
) -> dict[str, Any]:
    """Mode B: Extract ingredients from fridge image, voice note, or text list."""
    cleaned_text = (text or "").strip() or None

    if image is None and audio is None and not cleaned_text:
        raise HTTPException(
            status_code=400,
            detail="Provide at least one of 'image', 'audio', or 'text'.",
        )

    image_bytes, image_mime, _ = await _read_validated_upload(
        image, ALLOWED_IMAGE_TYPES, "image"
    )
    audio_bytes, audio_mime, audio_filename = await _read_validated_upload(
        audio, ALLOWED_AUDIO_TYPES, "audio"
    )

    try:
        return await discover_from_fridge(
            image_bytes=image_bytes,
            image_mime=image_mime,
            audio_bytes=audio_bytes,
            audio_filename=audio_filename or "audio.wav",
            audio_mime=audio_mime or "audio/wav",
            text=cleaned_text,
            user_id=(user_id or "").strip() or None,
            lang=lang,
        )
    except SarvamConfigError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except (SarvamAPIError, SerpAPIError) as exc:
        raise HTTPException(status_code=502, detail=str(exc)) from exc
    except RuntimeError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc
