"""Async HTTP client for Sarvam AI APIs."""

from __future__ import annotations

import base64
import os
import time
from typing import Any

import httpx

from app.services.voice_router import build_prism_payload, parse_prism_response

DEFAULT_BASE_URL = "https://api.sarvam.ai"
_PLACEHOLDER_KEY = "your-sarvam-api-key"
_MAX_MAYURA_CHARS = 1000
_MAX_ERROR_BODY_CHARS = 500


class SarvamConfigError(RuntimeError):
    """Raised when Sarvam AI configuration (e.g. API key) is missing or invalid."""


class SarvamAPIError(RuntimeError):
    """Raised when a Sarvam AI endpoint returns an error or invalid payload."""

    def __init__(
        self,
        message: str,
        *,
        status_code: int | None = None,
        endpoint: str = "",
        body: str = "",
    ) -> None:
        self.status_code = status_code
        self.endpoint = endpoint
        self.body = body[:_MAX_ERROR_BODY_CHARS]
        parts = [message]
        if endpoint:
            parts.append(f"endpoint={endpoint}")
        if status_code is not None:
            parts.append(f"status={status_code}")
        if self.body:
            parts.append(f"body={self.body}")
        super().__init__(" | ".join(parts))


def _resolve_api_key(api_key: str | None = None) -> str:
    raw = api_key if api_key is not None else os.getenv("SARVAM_API_KEY")
    cleaned = (raw or "").strip()
    if not cleaned or cleaned == _PLACEHOLDER_KEY:
        raise SarvamConfigError(
            "SARVAM_API_KEY is missing, blank, or still set to the placeholder value."
        )
    return cleaned


def _resolve_base_url(base_url: str | None = None) -> str:
    raw = base_url if base_url is not None else os.getenv("SARVAM_BASE_URL")
    cleaned = (raw or DEFAULT_BASE_URL).strip().rstrip("/")
    return cleaned or DEFAULT_BASE_URL


def _sanitize_body(text: str, secret: str) -> str:
    cleaned = text
    if secret:
        cleaned = cleaned.replace(secret, "[REDACTED]")
    return cleaned[:_MAX_ERROR_BODY_CHARS]


def _extract_chat_content(data: dict[str, Any], endpoint: str, secret: str) -> str:
    choices = data.get("choices")
    content: Any = None
    if isinstance(choices, list) and choices:
        first = choices[0]
        if isinstance(first, dict):
            message = first.get("message")
            if isinstance(message, dict):
                content = message.get("content")

    if not isinstance(content, str) or not content.strip():
        raise SarvamAPIError(
            "Sarvam chat completion returned empty content",
            status_code=200,
            endpoint=endpoint,
            body=_sanitize_body(str(data), secret),
        )
    return content.strip()


class SarvamClient:
    """Async context-managed HTTP client for Sarvam AI endpoints."""

    def __init__(
        self,
        *,
        api_key: str | None = None,
        base_url: str | None = None,
        timeout: float = 30.0,
        transport: httpx.AsyncBaseTransport | None = None,
    ) -> None:
        self._api_key = _resolve_api_key(api_key)
        self._base_url = _resolve_base_url(base_url)
        self._timeout = timeout
        self._transport = transport
        self._client: httpx.AsyncClient | None = None

    async def __aenter__(self) -> SarvamClient:
        self._client = httpx.AsyncClient(
            base_url=self._base_url,
            headers={
                "api-subscription-key": self._api_key,
            },
            timeout=self._timeout,
            transport=self._transport,
        )
        return self

    async def __aexit__(self, exc_type: Any, exc: Any, tb: Any) -> None:
        await self.aclose()

    async def aclose(self) -> None:
        if self._client is not None:
            await self._client.aclose()
            self._client = None

    def _get_client(self) -> httpx.AsyncClient:
        if self._client is None:
            raise RuntimeError(
                "SarvamClient must be used inside an 'async with SarvamClient()' block."
            )
        return self._client

    def _parse_response(self, response: httpx.Response, endpoint: str) -> dict[str, Any]:
        if response.status_code >= 400:
            safe_body = _sanitize_body(response.text, self._api_key)
            raise SarvamAPIError(
                "Sarvam AI returned an error response",
                status_code=response.status_code,
                endpoint=endpoint,
                body=safe_body,
            )

        try:
            data = response.json()
        except ValueError as exc:
            safe_body = _sanitize_body(response.text, self._api_key)
            raise SarvamAPIError(
                "Sarvam AI returned invalid JSON",
                status_code=response.status_code,
                endpoint=endpoint,
                body=safe_body,
            ) from exc

        if not isinstance(data, dict):
            raise SarvamAPIError(
                "Sarvam AI returned unexpected JSON payload type",
                status_code=response.status_code,
                endpoint=endpoint,
            )
        return data

    async def _post_json(self, endpoint: str, payload: dict[str, Any]) -> dict[str, Any]:
        client = self._get_client()
        try:
            response = await client.post(endpoint, json=payload)
        except httpx.HTTPError as exc:
            safe_msg = _sanitize_body(f"{type(exc).__name__}: {exc}", self._api_key)
            raise SarvamAPIError(
                "Sarvam AI request failed",
                endpoint=endpoint,
                body=safe_msg,
            ) from exc
        return self._parse_response(response, endpoint)

    async def _post_multipart(
        self,
        endpoint: str,
        *,
        files: dict[str, tuple[str, bytes, str]],
        data: dict[str, str],
    ) -> dict[str, Any]:
        client = self._get_client()
        try:
            response = await client.post(endpoint, files=files, data=data)
        except httpx.HTTPError as exc:
            safe_msg = _sanitize_body(f"{type(exc).__name__}: {exc}", self._api_key)
            raise SarvamAPIError(
                "Sarvam AI request failed",
                endpoint=endpoint,
                body=safe_msg,
            ) from exc
        return self._parse_response(response, endpoint)

    async def chat_105b(
        self,
        messages: list[dict[str, str]],
        *,
        model: str = "sarvam-105b",
        temperature: float = 0.6,
        max_tokens: int = 512,
        reasoning_effort: str | None = "none",
        response_format: dict[str, Any] | None = None,
    ) -> dict[str, Any]:
        """Call Sarvam chat completions endpoint (default: sarvam-105b)."""
        endpoint = "/v2/chat/completions"
        payload: dict[str, Any] = {
            "model": model,
            "messages": messages,
            "temperature": temperature,
            "max_tokens": max_tokens,
        }
        if reasoning_effort is not None:
            payload["reasoning_effort"] = reasoning_effort
        if response_format is not None:
            payload["response_format"] = response_format

        data = await self._post_json(endpoint, payload)
        content = _extract_chat_content(data, endpoint, self._api_key)

        return {
            "model": model,
            "content": content,
            "usage": data.get("usage", {}) if isinstance(data.get("usage"), dict) else {},
        }

    async def vision_qwen(
        self,
        image_bytes: bytes,
        mime_type: str,
        prompt: str,
        *,
        model: str = "qwen38-27b",
        max_tokens: int = 1024,
        temperature: float = 0.2,
        json_mode: bool = True,
    ) -> dict[str, Any]:
        """Analyze an image using inline base64 data URI on Sarvam Qwen VL."""
        if not image_bytes:
            raise ValueError("image_bytes must be non-empty.")

        b64 = base64.b64encode(image_bytes).decode("ascii")
        data_uri = f"data:{mime_type};base64,{b64}"

        endpoint = "/v2/chat/completions"
        payload: dict[str, Any] = {
            "model": model,
            "reasoning_effort": "none",
            "temperature": temperature,
            "max_tokens": max_tokens,
            "messages": [
                {
                    "role": "user",
                    "content": [
                        {"type": "text", "text": prompt},
                        {"type": "image_url", "image_url": {"url": data_uri}},
                    ],
                }
            ],
        }
        if json_mode:
            payload["response_format"] = {"type": "json_object"}

        data = await self._post_json(endpoint, payload)
        content = _extract_chat_content(data, endpoint, self._api_key)

        return {
            "model": model,
            "content": content,
            "usage": data.get("usage", {}) if isinstance(data.get("usage"), dict) else {},
        }

    async def stt_saaras(
        self,
        audio_bytes: bytes,
        filename: str = "audio.wav",
        content_type: str = "audio/wav",
        *,
        model: str = "saaras:v4",
        mode: str = "translate",
        language_code: str | None = None,
    ) -> dict[str, Any]:
        """Transcribe/translate speech via Sarvam Saaras STT."""
        if not audio_bytes:
            raise ValueError("audio_bytes must be non-empty.")

        endpoint = "/speech-to-text"
        form_data: dict[str, str] = {
            "model": model,
            "mode": mode,
        }
        if language_code and mode != "translate":
            form_data["language_code"] = language_code

        files = {
            "file": (filename, audio_bytes, content_type),
        }
        data = await self._post_multipart(endpoint, files=files, data=form_data)
        transcript = str(data.get("transcript", "")).strip()

        return {
            "model": model,
            "mode": mode,
            "transcript": transcript,
            "language_code": data.get("language_code"),
        }

    async def translate_mayura(
        self,
        text: str,
        *,
        source_language_code: str = "en-IN",
        target_language_code: str = "hi-IN",
        mode: str = "modern-colloquial",
    ) -> dict[str, Any]:
        """Translate text via Sarvam mayura:v1 (max 1,000 characters)."""
        if len(text) > _MAX_MAYURA_CHARS:
            raise ValueError(
                f"mayura:v1 input exceeds {_MAX_MAYURA_CHARS} characters (got {len(text)})."
            )

        endpoint = "/translate"
        payload: dict[str, Any] = {
            "input": text,
            "source_language_code": source_language_code,
            "target_language_code": target_language_code,
            "model": "mayura:v1",
            "mode": mode,
        }
        data = await self._post_json(endpoint, payload)

        translated_text = data.get("translated_text")
        if not isinstance(translated_text, str) or not translated_text.strip():
            raise SarvamAPIError(
                "Sarvam translate returned empty translated_text",
                status_code=200,
                endpoint=endpoint,
                body=_sanitize_body(str(data), self._api_key),
            )

        return {
            "model": "mayura:v1",
            "source_language_code": source_language_code,
            "target_language_code": target_language_code,
            "translated_text": translated_text.strip(),
        }

    async def tts_bulbul(
        self,
        text: str,
        *,
        language_code: str = "hi-IN",
        speaker: str = "priya",
        model: str = "bulbul:v3",
        output_audio_codec: str = "mp3",
        speech_sample_rate: int = 16000,
        pace: float = 1.0,
        enable_preprocessing: bool = True,
    ) -> dict[str, Any]:
        """Synthesize speech via Sarvam Bulbul TTS (max 2,500 characters)."""
        cleaned_text = (text or "").strip()
        if not (1 <= len(cleaned_text) <= 2500):
            raise ValueError(
                f"bulbul TTS text must be between 1 and 2500 characters (got {len(cleaned_text)})."
            )

        raw_speaker = (speaker or "").strip().lower()
        resolved_speaker = "priya" if not raw_speaker or raw_speaker == "default" else raw_speaker

        endpoint = "/text-to-speech"
        payload: dict[str, Any] = {
            "text": cleaned_text,
            "language_code": language_code,
            "speaker": resolved_speaker,
            "model": model,
            "output_audio_codec": output_audio_codec,
            "speech_sample_rate": speech_sample_rate,
            "pace": pace,
            "enable_preprocessing": enable_preprocessing,
        }
        data = await self._post_json(endpoint, payload)

        audios = data.get("audios")
        audio_b64: Any = None
        if isinstance(audios, list) and audios:
            audio_b64 = audios[0]

        if not isinstance(audio_b64, str) or not audio_b64.strip():
            raise SarvamAPIError(
                "Sarvam TTS returned empty audios[0]",
                status_code=200,
                endpoint=endpoint,
                body=_sanitize_body(str(data), self._api_key),
            )

        return {
            "model": model,
            "language_code": language_code,
            "speaker": resolved_speaker,
            "audio_format": output_audio_codec,
            "audio_base64": audio_b64.strip(),
        }

    async def route_prism(
        self,
        text: str,
        *,
        candidates: list[str] | None = None,
        model: str = "sarvam-prism",
        temperature: float = 0.0,  # kept for signature compatibility; /v2/systemone forbids it
        max_tokens: int = 96,  # kept for signature compatibility; /v2/systemone forbids it
    ) -> dict[str, Any]:
        """Classify a spoken kitchen command via Sarvam Prism (POST /v2/systemone)."""
        _ = (temperature, max_tokens)
        cleaned_text = (text or "").strip()
        if not cleaned_text:
            raise ValueError("route_prism text must be non-empty.")

        endpoint = "/v2/systemone"
        payload = build_prism_payload(
            cleaned_text,
            candidates=candidates,
            model=model,
        )

        start = time.perf_counter()
        data = await self._post_json(endpoint, payload)
        latency_ms = int((time.perf_counter() - start) * 1000)

        answers = data.get("answers")
        intent_ans = answers.get("intent") if isinstance(answers, dict) else None
        choice = intent_ans.get("choice") if isinstance(intent_ans, dict) else None
        if not isinstance(choice, str) or not choice.strip():
            raise SarvamAPIError(
                "Sarvam Prism returned empty answers.intent.choice",
                status_code=200,
                endpoint=endpoint,
                body=_sanitize_body(str(data), self._api_key),
            )

        parsed = parse_prism_response(
            data,
            original_text=cleaned_text,
            candidates=candidates,
        )
        parsed["model"] = model
        parsed["latency_ms"] = latency_ms
        return parsed
