"""Day 5 API hardening: request IDs, timeouts, rate limits, and structured errors."""

from __future__ import annotations

import asyncio
import logging
import os
import re
import threading
import time
import uuid
from collections import defaultdict, deque
from typing import Any

from fastapi import FastAPI, HTTPException, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from starlette.middleware.base import BaseHTTPMiddleware
from starlette.responses import Response

logger = logging.getLogger("aaharsaathi.api")

_EXEMPT_PATHS: frozenset[str] = frozenset(
    {"/", "/health", "/docs", "/redoc", "/openapi.json", "/favicon.ico"}
)
_AI_PATH_PREFIXES: tuple[str, ...] = (
    "/api/v1/discover/",
    "/api/v1/cook/",
    "/api/v1/debug/ping-ai",
)
_PERSONALIZE_RE = re.compile(r"^/api/v1/recipes/\d+/personalize$")
_SECRET_SCRUB_RE = re.compile(
    r"(?:sb_secret_[A-Za-z0-9_\-]+|sk_[A-Za-z0-9_\-]+|Bearer\s+[A-Za-z0-9\-._~+/]+=*)"
)


def _scrub_secrets(message: str) -> str:
    cleaned = _SECRET_SCRUB_RE.sub("[REDACTED]", message or "")
    for env_name in ("SARVAM_API_KEY", "SERPAPI_API_KEY", "SUPABASE_SERVICE_ROLE_KEY"):
        secret = os.getenv(env_name, "").strip()
        if secret and len(secret) >= 8:
            cleaned = cleaned.replace(secret, "[REDACTED]")
    return cleaned


def _http_code_label(status_code: int) -> str:
    return {
        400: "bad_request",
        401: "unauthorized",
        403: "dietary_or_access_forbidden",
        404: "not_found",
        413: "payload_too_large",
        422: "validation_error",
        429: "rate_limit_exceeded",
        500: "internal_error",
        502: "upstream_error",
        503: "service_unavailable",
        504: "gateway_timeout",
    }.get(status_code, f"http_{status_code}")


def error_response(
    *,
    status_code: int,
    detail: Any,
    request_id: str | None = None,
    code: str | None = None,
    headers: dict[str, str] | None = None,
) -> JSONResponse:
    """Build a structured JSON error response keeping top-level 'detail' compatible."""
    safe_detail: Any = _scrub_secrets(detail) if isinstance(detail, str) else detail
    message = safe_detail if isinstance(safe_detail, str) else "Request validation failed."
    body: dict[str, Any] = {
        "detail": safe_detail,
        "error": {
            "code": code or _http_code_label(status_code),
            "message": message,
            "status": status_code,
        },
        "request_id": request_id,
    }
    resp_headers = dict(headers or {})
    if request_id:
        resp_headers["X-Request-ID"] = request_id
    return JSONResponse(status_code=status_code, content=body, headers=resp_headers)


class _SlidingWindowLimiter:
    """Thread-safe in-memory sliding-window rate limiter keyed by (bucket, client_ip)."""

    def __init__(self) -> None:
        self._hits: dict[tuple[str, str], deque[float]] = defaultdict(deque)
        self._lock = threading.Lock()

    def check(self, key: tuple[str, str], limit: int, window_sec: float = 60.0) -> tuple[bool, int]:
        if limit <= 0:
            return (True, 0)
        now = time.monotonic()
        cutoff = now - window_sec
        with self._lock:
            dq = self._hits[key]
            while dq and dq[0] <= cutoff:
                dq.popleft()
            if len(dq) >= limit:
                retry_after = max(1, int(window_sec - (now - dq[0])) + 1)
                return (False, retry_after)
            dq.append(now)
            return (True, 0)

    def reset(self) -> None:
        with self._lock:
            self._hits.clear()


rate_limiter = _SlidingWindowLimiter()


def _client_ip(request: Request) -> str:
    forwarded = request.headers.get("x-forwarded-for", "")
    if forwarded:
        return forwarded.split(",")[0].strip() or "unknown"
    return request.client.host if request.client else "unknown"


def _is_ai_path(path: str) -> bool:
    if path.startswith(_AI_PATH_PREFIXES):
        return True
    return bool(_PERSONALIZE_RE.match(path))


class HardeningMiddleware(BaseHTTPMiddleware):
    """Adds X-Request-ID, process timing, sliding-window rate limiting, and timeout guard."""

    async def dispatch(self, request: Request, call_next) -> Response:
        req_id = request.headers.get("x-request-id", "").strip() or uuid.uuid4().hex[:12]
        request.state.request_id = req_id
        start = time.perf_counter()

        path = request.url.path
        if request.method != "OPTIONS" and path not in _EXEMPT_PATHS:
            is_ai = _is_ai_path(path)
            limit = int(
                os.getenv(
                    "RATE_LIMIT_AI_PER_MIN" if is_ai else "RATE_LIMIT_PER_MIN",
                    "30" if is_ai else "120",
                )
            )
            bucket = "ai" if is_ai else "general"
            allowed, retry_after = rate_limiter.check((bucket, _client_ip(request)), limit)
            if not allowed:
                return error_response(
                    status_code=429,
                    detail=(
                        f"Rate limit exceeded ({limit} requests/min for {bucket} endpoints). "
                        f"Retry in {retry_after}s."
                    ),
                    request_id=req_id,
                    headers={"Retry-After": str(retry_after)},
                )

        timeout_sec = float(os.getenv("REQUEST_TIMEOUT_SEC", "55"))
        try:
            response = await asyncio.wait_for(call_next(request), timeout=timeout_sec)
        except asyncio.TimeoutError:
            logger.warning("Request timed out (%ss): %s %s [%s]", timeout_sec, request.method, path, req_id)
            return error_response(
                status_code=504,
                detail=f"Request timed out after {int(timeout_sec)}s. Please try again.",
                request_id=req_id,
            )

        elapsed_ms = int((time.perf_counter() - start) * 1000)
        response.headers["X-Request-ID"] = req_id
        response.headers["X-Process-Time-Ms"] = str(elapsed_ms)
        return response


def register_exception_handlers(app: FastAPI) -> None:
    """Attach consistent JSON error handlers across all routes."""

    @app.exception_handler(HTTPException)
    async def http_exception_handler(request: Request, exc: HTTPException) -> JSONResponse:
        req_id = getattr(request.state, "request_id", None)
        return error_response(
            status_code=exc.status_code,
            detail=exc.detail,
            request_id=req_id,
            headers=dict(exc.headers) if exc.headers else None,
        )

    @app.exception_handler(RequestValidationError)
    async def validation_exception_handler(
        request: Request, exc: RequestValidationError
    ) -> JSONResponse:
        req_id = getattr(request.state, "request_id", None)
        clean_errors = [
            {
                "loc": list(err.get("loc", ())),
                "msg": str(err.get("msg", "Invalid value")),
                "type": str(err.get("type", "value_error")),
            }
            for err in exc.errors()
        ]
        return error_response(
            status_code=422,
            detail=clean_errors,
            request_id=req_id,
            code="validation_error",
        )

    @app.exception_handler(Exception)
    async def unhandled_exception_handler(request: Request, exc: Exception) -> JSONResponse:
        req_id = getattr(request.state, "request_id", None)
        logger.exception("Unhandled error [%s]: %s %s", req_id, request.method, request.url.path)
        return error_response(
            status_code=500,
            detail="Internal server error. Please try again later.",
            request_id=req_id,
        )
