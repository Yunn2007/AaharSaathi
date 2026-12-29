import os
from pathlib import Path

from dotenv import load_dotenv
from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware

from app.middleware import HardeningMiddleware, register_exception_handlers
from app.routes.cook import router as cook_router
from app.routes.debug import router as debug_router
from app.routes.debug_ai import router as debug_ai_router
from app.routes.discover import router as discover_router
from app.routes.profiles import router as profiles_router
from app.routes.recipes import router as recipes_router

# Load backend/.env when running locally (no-op on Vercel where env vars are injected)
_ENV_PATH = Path(__file__).resolve().parent.parent / ".env"
load_dotenv(dotenv_path=_ENV_PATH, override=False)

app = FastAPI(
    title="AaharSaathi API",
    version="0.1.0",
    description=(
        "Multimodal AI recipe discovery, safe personalization, and hands-free "
        "cooking navigator backend (wake-word: 'Hey Anjali')."
    ),
)

_raw_origins = os.getenv("ALLOWED_ORIGINS", "*").strip()
if _raw_origins == "*":
    _allow_origins = ["*"]
    _allow_credentials = False
else:
    _allow_origins = [origin.strip() for origin in _raw_origins.split(",") if origin.strip()]
    _allow_credentials = True

app.add_middleware(HardeningMiddleware)
app.add_middleware(
    CORSMiddleware,
    allow_origins=_allow_origins,
    allow_credentials=_allow_credentials,
    allow_methods=["*"],
    allow_headers=["*"],
)
register_exception_handlers(app)


@app.get("/", tags=["meta"])
async def root() -> dict[str, str]:
    return {
        "service": "aaharsaathi-backend",
        "status": "ok",
        "wake_word": "Hey Anjali",
        "docs": "/docs",
    }


@app.get("/health", tags=["meta"])
async def health() -> dict[str, str]:
    return {
        "status": "ok",
        "service": "aaharsaathi-backend",
        "environment": os.getenv("ENVIRONMENT", "development"),
        "wake_word": "Hey Anjali",
    }


# Routers will be mounted here as routes are added:
# - Teammate 1: profiles, recipes (Mode B + Stage 1), cache/prefetch, db-ping
# - Teammate 2: /api/v1/debug/ping-ai and AI/voice pipelines
app.include_router(debug_router)
app.include_router(debug_ai_router)
app.include_router(profiles_router)
app.include_router(recipes_router)
app.include_router(discover_router)
app.include_router(cook_router)
