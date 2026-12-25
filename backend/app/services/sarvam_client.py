"""Async HTTP client for Sarvam AI APIs."""

from __future__ import annotations

import os
from typing import Any

import httpx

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
                "Content-Type": "application/json",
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

    async def chat_105b(
        self,
        messages: list[dict[str, str]],
        *,
        model: str = "sarvam-105b",
        temperature: float = 0.6,
        max_tokens: int = 512,
        reasoning_effort: str | None = "none",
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

        data = await self._post_json(endpoint, payload)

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
                body=_sanitize_body(str(data), self._api_key),
            )

        return {
            "model": model,
            "content": content.strip(),
            "usage": data.get("usage", {}) if isinstance(data.get("usage"), dict) else {},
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

    async def vision_qwen(
        self,
        image_bytes: bytes,
        prompt: str,
        *,
        model: str = "qwen38-27b",
    ) -> dict[str, Any]:
        """Stub for Days 2-4 multimodal vision analysis (target model: qwen38-27b)."""
        raise NotImplementedError("vision_qwen is scheduled for Phase 2+.")

    async def stt_saaras(
        self,
        audio_bytes: bytes,
        *,
        language_code: str = "unknown",
    ) -> dict[str, Any]:
        """Stub for Days 2-4 speech-to-text via Saaras."""
        raise NotImplementedError("stt_saaras is scheduled for Phase 2+.")

    async def tts_bulbul(
        self,
        text: str,
        *,
        target_language_code: str = "hi-IN",
        speaker: str | None = None,
    ) -> bytes:
        """Stub for Days 2-4 text-to-speech via Bulbul."""
        raise NotImplementedError("tts_bulbul is scheduled for Phase 2+.")

    async def route_prism(
        self,
        text: str,
        *,
        candidates: list[str] | None = None,
    ) -> dict[str, Any]:
        """Stub for Days 2-4 intent routing via Sarvam Prism."""
        raise NotImplementedError("route_prism is scheduled for Phase 2+.")
