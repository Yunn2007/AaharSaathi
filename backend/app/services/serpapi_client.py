"""Async HTTP client for SerpAPI (Google Lens reverse-image & Google web search)."""

from __future__ import annotations

import os
from typing import Any

import httpx

SERPAPI_SEARCH_URL = "https://serpapi.com/search.json"
_PLACEHOLDER_KEY = "your-serpapi-api-key"
_MAX_ERROR_BODY_CHARS = 500


class SerpAPIError(RuntimeError):
    """Raised when SerpAPI returns an error or invalid response."""

    def __init__(
        self,
        message: str,
        *,
        status_code: int | None = None,
        engine: str = "",
        body: str = "",
    ) -> None:
        self.status_code = status_code
        self.engine = engine
        self.body = body[:_MAX_ERROR_BODY_CHARS]
        parts = [message]
        if engine:
            parts.append(f"engine={engine}")
        if status_code is not None:
            parts.append(f"status={status_code}")
        if self.body:
            parts.append(f"body={self.body}")
        super().__init__(" | ".join(parts))


def _resolve_api_key(api_key: str | None = None) -> str:
    raw = api_key if api_key is not None else os.getenv("SERPAPI_API_KEY")
    cleaned = (raw or "").strip()
    if not cleaned or cleaned == _PLACEHOLDER_KEY:
        return ""
    return cleaned


def _sanitize_body(text: str, secret: str) -> str:
    cleaned = text
    if secret:
        cleaned = cleaned.replace(secret, "[REDACTED]")
    return cleaned[:_MAX_ERROR_BODY_CHARS]


class SerpAPIClient:
    """Async context-managed SerpAPI wrapper with safe unconfigured fallback."""

    def __init__(
        self,
        *,
        api_key: str | None = None,
        timeout: float = 15.0,
        transport: httpx.AsyncBaseTransport | None = None,
    ) -> None:
        self._api_key = _resolve_api_key(api_key)
        self._timeout = timeout
        self._transport = transport
        self._client: httpx.AsyncClient | None = None

    def is_configured(self) -> bool:
        return bool(self._api_key)

    async def __aenter__(self) -> SerpAPIClient:
        self._client = httpx.AsyncClient(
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
                "SerpAPIClient must be used inside an 'async with SerpAPIClient()' block."
            )
        return self._client

    async def _get_json(self, params: dict[str, Any], engine: str) -> dict[str, Any]:
        client = self._get_client()
        try:
            response = await client.get(SERPAPI_SEARCH_URL, params=params)
        except httpx.HTTPError as exc:
            safe_msg = _sanitize_body(f"{type(exc).__name__}: {exc}", self._api_key)
            raise SerpAPIError(
                "SerpAPI request failed",
                engine=engine,
                body=safe_msg,
            ) from exc

        if response.status_code >= 400:
            safe_body = _sanitize_body(response.text, self._api_key)
            raise SerpAPIError(
                "SerpAPI returned an error response",
                status_code=response.status_code,
                engine=engine,
                body=safe_body,
            )

        try:
            data = response.json()
        except ValueError as exc:
            safe_body = _sanitize_body(response.text, self._api_key)
            raise SerpAPIError(
                "SerpAPI returned invalid JSON",
                status_code=response.status_code,
                engine=engine,
                body=safe_body,
            ) from exc

        if not isinstance(data, dict):
            raise SerpAPIError(
                "SerpAPI returned unexpected JSON payload type",
                status_code=response.status_code,
                engine=engine,
            )
        return data

    async def reverse_image_search(self, image_url: str) -> dict[str, Any]:
        """Run Google Lens reverse-image search for a public image URL."""
        cleaned_url = (image_url or "").strip()
        if not self.is_configured() or not cleaned_url:
            return {"used": False, "titles": [], "snippets": [], "top_url": None}

        data = await self._get_json(
            {
                "engine": "google_lens",
                "url": cleaned_url,
                "api_key": self._api_key,
            },
            engine="google_lens",
        )

        titles: list[str] = []
        snippets: list[str] = []
        top_url: str | None = None

        visual_matches = data.get("visual_matches")
        if isinstance(visual_matches, list):
            for match in visual_matches[:5]:
                if not isinstance(match, dict):
                    continue
                title = str(match.get("title", "")).strip()
                if title:
                    titles.append(title)
                snippet = str(match.get("snippet", "") or match.get("source", "")).strip()
                if snippet:
                    snippets.append(snippet)
                link = str(match.get("link", "")).strip()
                if link and top_url is None:
                    top_url = link

        knowledge_graph = data.get("knowledge_graph")
        if isinstance(knowledge_graph, list):
            for item in knowledge_graph[:3]:
                if isinstance(item, dict):
                    title = str(item.get("title", "")).strip()
                    if title:
                        titles.insert(0, title)

        return {
            "used": True,
            "titles": titles[:6],
            "snippets": snippets[:6],
            "top_url": top_url,
        }

    async def web_search(self, query: str, *, num: int = 5) -> dict[str, Any]:
        """Run Google web search via SerpAPI to ground fallback recipe generation."""
        cleaned_query = (query or "").strip()
        if not self.is_configured() or not cleaned_query:
            return {"used": False, "results": []}

        data = await self._get_json(
            {
                "engine": "google",
                "q": cleaned_query,
                "num": num,
                "api_key": self._api_key,
            },
            engine="google",
        )

        results: list[dict[str, str]] = []
        organic = data.get("organic_results")
        if isinstance(organic, list):
            for item in organic[:num]:
                if not isinstance(item, dict):
                    continue
                results.append(
                    {
                        "title": str(item.get("title", "")).strip(),
                        "snippet": str(item.get("snippet", "")).strip(),
                        "link": str(item.get("link", "")).strip(),
                    }
                )

        return {
            "used": True,
            "results": results,
        }
