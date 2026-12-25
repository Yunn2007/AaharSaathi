# AaharSaathi

**Multimodal AI Recipe Discovery, Safe Personalization & Hands-Free Cooking Navigator**

> *Aahar* (nourishment) + *Saathi* (companion) — a consumer-grade Pan-Indian culinary companion built around a **"Google Maps for Cooking"** paradigm, powered by **Sarvam AI** and the hands-free voice assistant **Anjali** (*wake-word: `"Hey Anjali"`*).

![Backend](https://img.shields.io/badge/Backend-FastAPI-009688?style=flat-square)
![Database](https://img.shields.io/badge/Database-Supabase%20PostgreSQL-3ECF8E?style=flat-square)
![Client](https://img.shields.io/badge/Client-Native%20Android-3DDC84?style=flat-square)
![AI](https://img.shields.io/badge/AI-Sarvam%20AI-FF6F00?style=flat-square)
![Deploy](https://img.shields.io/badge/Deploy-Vercel%20Serverless-000000?style=flat-square)

---

## Table of Contents

- [Product Overview & Vision](#product-overview--vision)
- [Sarvam AI Model Stack & Usage](#sarvam-ai-model-stack--usage)
- [System Architecture](#system-architecture)
- [Core Product Workflows](#core-product-workflows)
- [Safety, Trust & Catalog Integrity](#safety-trust--catalog-integrity)
- [Multilingual Design (10 Indian Languages)](#multilingual-design-10-indian-languages)
- [Hands-Free Turn-by-Turn Cooking ("Hey Anjali")](#hands-free-turn-by-turn-cooking-hey-anjali)
- [Database Schema (Supabase PostgreSQL)](#database-schema-supabase-postgresql)
- [API Endpoints](#api-endpoints)
- [Non-Functional Guardrails](#non-functional-guardrails)
- [Monorepo Structure](#monorepo-structure)
- [Local Setup & Deployment](#local-setup--deployment)
- [Future Roadmap (v2)](#future-roadmap-v2)

---

## Product Overview & Vision

Figuring out what to cook, adapting recipes for dietary restrictions or health goals, translating instructions into a preferred language, and operating a phone with messy hands are everyday friction points in Indian kitchens.

**AaharSaathi** removes that friction through three pillars:

1. **Multimodal Recipe Identification (Modes A & B):** Snap a photo of a finished dish, scan raw fridge/countertop ingredients, speak a voice note, or type a query to discover cookable meals and 1–2 missing-ingredient upgrades.
2. **Safe Personalization:** Enforce hard dietary and allergy exclusions deterministically at the PostgreSQL layer *before* applying bounded AI swaps for taste and health goals.
3. **Hands-Free Turn-by-Turn Navigation (`"Hey Anjali"`):** Combine on-device wake-word gating and lightweight Voice Activity Detection (VAD) with pre-fetched multilingual audio for instant, offline-resilient cooking guidance across 10 major Indian languages.

---

## Sarvam AI Model Stack & Usage

AaharSaathi uses **Sarvam AI** as its sovereign Indian-language intelligence layer — chosen specifically for native support across regional scripts, code-mixed inputs (such as Hinglish), everyday culinary phrasing, Indian accents in noisy kitchen environments, and ultra-low-latency routing and speech synthesis.

All Sarvam AI calls are centralized and isolated in [`backend/app/services/sarvam_client.py`](backend/app/services/sarvam_client.py) with strict server-side API key management and automatic secret redaction in error payloads.

| Model | Code / Endpoint | Official Highlights | Role in AaharSaathi | Current Status |
|---|---|---|---|---|
| **Sarvam 105B** | `sarvam-105b`<br>`POST /v2/chat/completions` | Open-weight Mixture-of-Experts LLM (105B total / 10.3B active params, 128K context, Apache 2.0) tuned for Indian languages, reasoning & agents. | Structured recipe reconstruction (Mode A web fallback), Stage 2 bounded ingredient/spice swaps + tweak summaries, and Path 2 open-ended cooking Q&A. | **Live** (`SarvamClient.chat_105b`, smoke-tested via `/api/v1/debug/ping-ai`) |
| **Mayura Translate** | `mayura:v1`<br>`POST /translate`<br>(`mode="modern-colloquial"`) | Colloquial translation model built for informal text, romanized inputs, slang, and code-mixing across English and core Indian languages. | Translates canonical English recipe steps into natural, everyday cooking instructions across 10 Indian languages. Results are cached per `(recipe_id, lang, health_goal)`. | **Live** (`SarvamClient.translate_mayura`, 1,000-char guard, smoke-tested via `/api/v1/debug/ping-ai`) |
| **Saaras (STT)** | `SarvamClient.stt_saaras()` | Flagship Indian ASR covering 22 Indian languages + English; robust to noisy acoustics, telephonic audio, native numerals & code-mixing. | Transcribes clipped `"Hey Anjali"` voice commands and spoken fridge ingredient lists (e.g., *"mere paas pyaaz aur panir hai"*) for canonical English normalization. | **Stubbed** (scheduled next phase) |
| **Bulbul (TTS)** | `SarvamClient.tts_bulbul()` | Expressive Indian-language TTS with native pronunciation of Indian names/loanwords and low-latency first audio chunk streaming (`< 250 ms` on Flash). | Voices **Anjali** for pre-fetched, offline-resilient step-by-step instructions and spoken replies to live cooking Q&A. | **Stubbed** (scheduled next phase) |
| **Sarvam Prism** | `SarvamClient.route_prism()` | Fast "System One" calibrated decision & routing model built on Sarvam 105B (`~44 ms` on enterprise GPUs, order-invariant classification). | Routes every transcribed voice utterance into **Path 1** (instant local navigation/timer controls) vs. **Path 2** (contextual cooking Q&A via Sarvam 105B). | **Stubbed** (scheduled next phase) |
| **Qwen3.8-27B VL** | `qwen38-27b`<br>`SarvamClient.vision_qwen()` | Multimodal vision-language model served via Sarvam API. | Converts finished-dish photos (Mode A) into structured dish descriptions and fridge/countertop photos (Mode B) into raw ingredient lists. | **Stubbed** (scheduled next phase) |

### Why This Multi-Model Split Works

- **Latency & cost discipline:** Pre-computed `mayura:v1` translations and `Bulbul` TTS clips are cached and pre-fetched before cooking starts; `Sarvam Prism` keeps simple commands (`"next"`, `"repeat"`, `"set 5-minute timer"`) off the heavy generative path.
- **Real-world kitchen accuracy:** `Saaras` handles Hinglish/regional code-mixing and background clutter; `Mayura` (`modern-colloquial`) avoids stiff textbook translations that sound unnatural while cooking.
- **Safety boundary:** `Sarvam 105B` never acts as the sole dietary gatekeeper — PostgreSQL enforces hard exclusions first, and suggested swaps are validated back against `normalized_ingredients`.
- **Single-client isolation:** `SarvamClient` uses `httpx.AsyncClient` with `SARVAM_API_KEY` from environment variables (optional `SARVAM_BASE_URL`, default `https://api.sarvam.ai`), never exposes keys to Android, and scrubs keys from any logged/returned error body.

---

## System Architecture

AaharSaathi follows a **Thin Client + Centralized Backend** architecture. All API keys, fuzzy ingredient matching, deterministic dietary filtering, and translation caching live strictly on the FastAPI backend.

```mermaid
flowchart LR
    subgraph Client["Native Android Client (Thin Client)"]
        UI["Onboarding, Discovery & Cooking UI"]
        Wake["Local 'Hey Anjali' Wake-Word + Tiny VAD"]
        Cache["Local Pre-Fetch Cache (Steps + Audio + Timers)"]
    end

    subgraph API["FastAPI Backend (Vercel Serverless)"]
        Routes["REST API Routes"]
        Filter["Stage 1 Dietary Filter & Dedupe Logic"]
        SarvamWrap["SarvamClient (Async HTTPX)"]
        SearchWrap["SerpAPI Integration"]
    end

    subgraph Data["Supabase PostgreSQL"]
        PG["Recipes · Normalized Ingredients · Profiles · Translation Cache (pg_trgm + RLS)"]
    end

    subgraph AI["External AI & Search Services"]
        Sarvam["Sarvam AI: Qwen3.8-27B · Saaras · Bulbul · Sarvam 105B · Prism · Mayura"]
        Serp["SerpAPI: Reverse Image & Web Fallback"]
    end

    UI --> Routes
    Wake -->|"Clipped audio only"| Routes
    Routes -->|"Pre-fetch bundle"| Cache
    Routes --> Filter
    Filter <--> PG
    Routes --> SarvamWrap --> Sarvam
    Routes --> SearchWrap --> Serp
```

| Layer | Technology / Service | Core Responsibilities |
|---|---|---|
| **Mobile Client** | Native Android App | Camera & audio capture, local `"Hey Anjali"` wake-word detection, tiny local VAD speech clipping, offline-resilient step/audio playback, onboarding & settings UI. |
| **Backend API** | FastAPI (Python) | API key isolation, multimodal pipeline orchestration, fuzzy ingredient matcher integration, dietary filter enforcement, Sarvam Prism routing, translation cache manager. |
| **Database** | Supabase (PostgreSQL) | Canonical English recipe catalog, `normalized_ingredients`, hard dietary/allergen tags, `user_profiles`, composite `(recipe_id, lang, health_goal)` translation cache, verification flags, `pg_trgm`. |
| **Vision & Search** | Qwen3.8-27B VL + SerpAPI | Converts dish/fridge photos into structured descriptions; runs parallel reverse image search and web fallback for unknown dishes. |
| **Voice & Reasoning** | Sarvam AI Suite | 10-language STT/TTS powering Anjali, Sarvam Prism command routing, bounded recipe swaps, live cooking Q&A, and colloquial recipe translation. |

---

## Core Product Workflows

### Mode A — Finished Dish Identification
1. **Trigger:** User snaps a photo of a prepared meal, speaks a dish name/description, or types a query.
2. **Parallel Image Pipeline:** The backend sends the image to **Qwen3.8-27B VL** for a detailed dish description and runs **SerpAPI reverse image search** in parallel (`asyncio.gather`) to pinpoint exact dish identity.
3. **Catalog Lookup & Organic Fallback:**
   - Queries the canonical PostgreSQL catalog first.
   - If absent, runs web search + **Sarvam 105B** structured recipe reconstruction.
   - Checks `pg_trgm` title similarity (`> 0.75`) and token-sorted slug to avoid near-duplicates, saves the new entry into PostgreSQL with `is_verified = FALSE`, and flags it as unverified.

### Mode B — Raw Ingredients / Fridge Discovery
1. **Trigger:** User photographs their fridge/countertop, speaks available ingredients in any of the 10 supported languages, or types an ingredient list.
2. **Extraction & Normalization:** **Qwen3.8-27B VL** (images) or **Saaras STT** (audio) extracts ingredient mentions, which are normalized to canonical English tokens.
3. **Pure PostgreSQL Fuzzy Matching (`pg_trgm`):**
   - Calls `match_ingredient_tokens(raw_tokens TEXT[], sim_threshold REAL DEFAULT 0.4)` to map transliterated/regional inputs (`"kanda"`, `"pyaaz"`, `"panir"`) to canonical `ingredient_id`s.
   - Ignores common pantry staples flagged `is_pantry_basic = TRUE` (e.g., `salt`, `water`, `vegetable oil`, `turmeric powder`, `red chili powder`).
   - Returns **(1) immediately cookable recipes (0 missing)** and **(2) high-value upgrade suggestions (1–2 missing ingredients)**, explicitly listing what is missing.

---

## Safety, Trust & Catalog Integrity

### 1. Canonical Catalog, Deduplication & Ranking
- **Canonical English Schema:** All base recipes, normalized ingredients, step timers, and dietary/allergen flags are stored in English to prevent cross-language synonym fragmentation during fuzzy search.
- **Token-Sorted Slugs:** `make_token_sorted_slug()` strips non-alphanumeric characters, lowercases, deduplicates, sorts words alphabetically, and joins with `-` (so `"Paneer Butter Masala"` and `"Butter Paneer Masala"` both map to `butter-masala-paneer`), enforced with `UNIQUE(slug)`.
- **Pre-Insert Similarity Guard:** Before saving an AI-reconstructed recipe (`is_verified = FALSE`), a `pg_trgm` check (`similarity > 0.75`) prevents near-duplicate entries.
- **Verified-First Ranking:** Search and Mode B results always sort with `ORDER BY is_verified DESC, match_score DESC` so curated gold-standard recipes strictly outrank unverified AI entries.

> **Mandatory Safety & Transparency Disclaimer (Unverified Recipes)**
> Whenever a recipe is reconstructed via AI/web fallback without a verified curated source (`is_verified = FALSE`), AaharSaathi displays a prominent caution banner informing the user that the recipe is an AI recreation based on model knowledge without a verified source, and advising caution while preparing it.

### 2. Two-Stage Personalization & Dietary Safety
User preferences follow a fixed schema captured during onboarding and editable anytime in Settings:
- **Hard Dietary & Allergy Tags:** Deterministic exclusions (`vegetarian`, `vegan`, `jain`, `eggetarian`; allergens such as `dairy`, `peanuts`, `tree_nuts`, `gluten`, `soy`, `eggs`).
- **Single Primary Health Goal:** One active target (`none`, `high_protein`, `low_oil`, `diabetic_friendly`, `low_calorie`) to prevent conflicting nutritional trade-offs.
- **Taste Preference Sliders:** Adjustable `spice_level` (`1–5`) and `sweetness_level` (`1–5`).

Safety is enforced in two stages:
1. **Stage 1 — Deterministic PostgreSQL Filtering:** Every ingredient in `normalized_ingredients` carries boolean flags (`is_veg`, `is_vegan`, `is_jain`, `is_eggetarian`) and `allergens TEXT[]`, rolled up deterministically onto `recipes` via `compute_recipe_safety_metadata()`. Postgres removes incompatible recipes *before* any LLM runs.
2. **Stage 2 — Bounded AI Swaps + Validation:** **Sarvam 105B** applies targeted ingredient and spice/seasoning swaps aligned with the user's single health goal and taste sliders — patching only affected steps while preserving cooking ratios, temperatures, and timings — and surfaces a clear `tweak_summary`. Any proposed swap is validated back against `normalized_ingredients` to guarantee zero allergen or dietary leaks.

---

## Multilingual Design (10 Indian Languages)

- **Coverage:** Voice input (**Saaras STT**), colloquial step text (**Mayura Translate**), and spoken guidance (**Bulbul TTS**) across 10 major Indian languages.
- **Canonical Query Normalization:** Regional/transliterated terms (e.g., `'kanda'`, `'pyaaz'`, `'vengayam'`) resolve to canonical English tokens (`'onion'`) via `normalized_ingredients.aliases` and `pg_trgm`.
- **Composite Translation & Variant Cache:** `recipe_translations` is keyed by **`UNIQUE (recipe_id, lang, health_goal)`**:
  - `health_goal = 'none'` stores the canonical base recipe translation.
  - `'high_protein'`, `'low_oil'`, `'diabetic_friendly'`, `'low_calorie'` cache personalized variants.
  - Subsequent sessions load instantly with zero live translation latency or API cost.

---

## Hands-Free Turn-by-Turn Cooking ("Hey Anjali")

Engineered for wet/oily hands, noisy kitchens, and unstable Wi-Fi:

1. **On-Device Audio Capture & Gating:**
   - **Local Wake-Word (`"Hey Anjali"`):** Runs natively on Android to gate microphone activation so background chatter and Anjali's own TTS playback never trigger unnecessary API calls.
   - **Tiny Local VAD:** After waking, an on-device Voice Activity Detector listens until the user stops speaking, clips only that speech segment, and sends only the clipped audio to **Saaras STT**.
2. **Intent Routing via Sarvam Prism:**
   - **Path 1 — Navigation & Timer Controls:** Commands like `"next"`, `"previous"`, `"repeat"`, `"pause"`, or `"set 5-minute timer"` trigger instant local UI/timer actions with pre-cached audio playback.
   - **Path 2 — Open-Ended Cooking Q&A:** Contextual questions (e.g., *"can I substitute butter with ghee?"*, *"how do I know the onions are browned enough?"*) route to **Sarvam 105B** with current recipe/step context and return a spoken **Bulbul TTS** answer.
3. **Pre-Fetched Offline-Resilient Playback:**
   - Tapping **Start Cooking** downloads cached translated steps and pre-generates/caches **Bulbul TTS** audio upfront.
   - Step navigation, repeats, and countdown timers work instantaneously with zero network lag — even if Wi-Fi drops mid-cook. Connectivity is only needed for live Path 2 Q&A.

---

## Database Schema (Supabase PostgreSQL)

Defined in [`backend/app/db/schema.sql`](backend/app/db/schema.sql) with `pg_trgm`, GIN indexes, Row Level Security (RLS), and explicit `service_role` grants:

| Table | Key Columns | Purpose |
|---|---|---|
| **`normalized_ingredients`** | `id`, `canonical_name` (UNIQUE), `aliases TEXT[]`, `is_pantry_basic`, `is_veg`, `is_vegan`, `is_jain`, `is_eggetarian`, `allergens TEXT[]`, `created_at` | Source of truth for fuzzy ingredient matching and deterministic dietary/allergen rollups. |
| **`recipes`** | `id`, `title`, `slug` (UNIQUE, token-sorted), `cuisine`, `prep_time_min`, `cook_time_min`, `servings`, `est_cost_inr`, `swiggy_avg_cost_inr`, `ingredient_ids BIGINT[]`, `ingredients_json`, `steps_json`, `diet_tags TEXT[]`, `allergens TEXT[]`, `is_verified`, `source_url`, `created_at` | Canonical English recipe catalog storing verified curated dishes and unverified AI-reconstructed entries. |
| **`user_profiles`** | `user_id` (PK), `hard_diet_tags TEXT[]`, `excluded_allergens TEXT[]`, `health_goal`, `spice_level (1–5)`, `sweetness_level (1–5)`, `preferred_lang`, `updated_at` | Persisted preference profile powering Stage 1 deterministic filtering and Stage 2 bounded swaps. |
| **`recipe_translations`** | `id`, `recipe_id` (FK → `recipes.id` CASCADE), `lang`, `health_goal`, `translated_title`, `translated_steps JSONB`, `tweak_summary`, `created_at` | Composite cache keyed by `UNIQUE (recipe_id, lang, health_goal)`. |

- **SQL Helper:** `match_ingredient_tokens(raw_tokens TEXT[], sim_threshold REAL DEFAULT 0.4)` returns the best canonical ingredient match per input token using exact + alias + trigram similarity scoring.
- **Indexes:** GIN `gin_trgm_ops` on `normalized_ingredients.canonical_name` and `recipes.title`; GIN indexes on `aliases`, `ingredient_ids`, `diet_tags`, and `allergens`; B-tree index on `is_verified DESC`.
- **Security:** RLS is enabled on all 4 tables to block direct `anon`/public access; FastAPI accesses Supabase strictly with `SUPABASE_SERVICE_ROLE_KEY`.

---

## API Endpoints

### Currently Implemented on `main`
| Method | Endpoint | Description |
|---|---|---|
| `GET` | `/` | Service metadata, wake-word (`"Hey Anjali"`), and `/docs` pointer |
| `GET` | `/health` | Service healthcheck (`status`, `environment`, `wake_word`) |
| `GET` | `/api/v1/debug/db-ping` | Verifies live Supabase PostgreSQL connectivity and exact row counts across all 4 tables |
| `GET` | `/api/v1/debug/ping-ai?target_lang=hi-IN` | Live smoke test chaining `sarvam-105b` + `mayura:v1` translation and returning latency (`ms`) |

### Planned Endpoints (Next Phases)
- `GET/PUT /api/v1/users/preferences` — Read/update persisted dietary, allergy, health goal, taste & language settings
- Mode A & Mode B multimodal recipe discovery & SQL fuzzy matching endpoints (verified-first ranking + 1–2 missing-ingredient suggestions)
- `POST /api/v1/cook/prefetch` — Returns cached `(recipe_id, lang, health_goal)` translated steps and TTS audio bundle
- `POST /api/v1/cook/voice-command` — Accepts clipped VAD audio + active step context, routes via **Sarvam Prism** (Path 1 vs. Path 2)

---

## Non-Functional Guardrails

| Category | Requirement / Guardrail |
|---|---|
| **Security** | Zero API keys embedded in Android; all secrets live server-side in FastAPI env vars; `SarvamClient` redacts secrets in errors; RLS enabled on all Supabase tables. |
| **Latency** | Cached `(recipe_id, lang, health_goal)` translations and pre-fetched `Bulbul` TTS audio ensure sub-second navigation; local wake-word + VAD eliminate idle STT streaming. |
| **Offline Resilience** | Active cooking sessions survive mid-cook network drops for step navigation, repeats, timers, and audio playback. |
| **Dietary Safety** | Allergens and hard dietary rules are filtered deterministically in PostgreSQL before LLM swaps run, and swaps are validated against `normalized_ingredients`. |
| **Trust & Transparency** | Unverified AI-reconstructed recipes (`is_verified = FALSE`) always display a prominent caution banner and rank below curated recipes. |
| **Serverless Limits** | Designed for Vercel (`@vercel/python`): client compresses photos before upload to respect the **4.5 MB** payload limit, and external AI/search calls run in parallel (`asyncio.gather`) to prevent timeouts. Portable to Render or Railway with zero code changes if needed. |

---

## Monorepo Structure

```text
AaharSaathi/
├── .gitignore
├── README.md
├── android/                          # Native Android thin client
│   └── .gitkeep
└── backend/
    ├── .env.example                  # Shared environment variable template
    ├── requirements.txt              # FastAPI, Uvicorn, Supabase, httpx, Pydantic, python-dotenv
    ├── vercel.json                   # @vercel/python routing -> app/main.py
    ├── tests/
    │   ├── .gitkeep
    │   └── test_sarvam_client.py     # Unit tests for SarvamClient
    └── app/
        ├── __init__.py
        ├── main.py                   # FastAPI entrypoint, CORS, /, /health, router mounts
        ├── db/
        │   ├── __init__.py
        │   ├── client.py             # Lazy Supabase client, token-sorted slugs, safety rollups
        │   ├── schema.sql            # pg_trgm, 4 tables, GIN indexes, matcher RPC, RLS + grants
        │   └── seed.py               # 58 canonical ingredients + 25 verified recipes (--dry-run)
        ├── routes/
        │   ├── __init__.py
        │   ├── debug.py              # GET /api/v1/debug/db-ping
        │   └── debug_ai.py           # GET /api/v1/debug/ping-ai
        └── services/
            ├── .gitkeep
            └── sarvam_client.py      # Centralized async Sarvam AI client wrapper
```

---

## Local Setup & Deployment

### 1. Environment Setup
```bash
cd backend
python3 -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt
cp .env.example .env
```

Fill in `backend/.env` (**never commit `.env`**):
```env
ENVIRONMENT=development
ALLOWED_ORIGINS=*

SUPABASE_URL=https://your-project-ref.supabase.co
SUPABASE_SERVICE_ROLE_KEY=your-supabase-service-role-key

SARVAM_API_KEY=your-sarvam-api-key
SERPAPI_API_KEY=your-serpapi-api-key
```
> Use the base Supabase Project URL (without `/rest/v1`) and the **service role / secret key** — never the `anon` key.

### 2. Apply Database Schema & Validate Seed Pack
1. Run [`backend/app/db/schema.sql`](backend/app/db/schema.sql) in the **Supabase SQL Editor**.
2. Validate the curated starter catalog (58 normalized ingredients, 25 verified recipes) locally without modifying Supabase:
   ```bash
   python -m app.db.seed --dry-run
   ```
3. Populate Supabase idempotently when ready:
   ```bash
   python -m app.db.seed
   ```

### 3. Run Locally & Verify
```bash
uvicorn app.main:app --reload --port 8000
```
- `GET http://localhost:8000/health` → service status & `"Hey Anjali"`
- `GET http://localhost:8000/api/v1/debug/db-ping` → live Supabase table counts
- `GET http://localhost:8000/api/v1/debug/ping-ai?target_lang=hi-IN` → live `sarvam-105b` + `mayura:v1` smoke test
- Interactive OpenAPI docs: `http://localhost:8000/docs`

### 4. Deploy to Vercel
- Import the repository on Vercel with **Root Directory** set to `backend`.
- [`backend/vercel.json`](backend/vercel.json) routes `/(.*)` to `app/main.py` via `@vercel/python`.
- Add `SUPABASE_URL`, `SUPABASE_SERVICE_ROLE_KEY`, `SARVAM_API_KEY`, `SERPAPI_API_KEY`, `ENVIRONMENT=production`, and `ALLOWED_ORIGINS=*` in Vercel Project Settings → Environment Variables.

---

## Future Roadmap (v2)

The FastAPI + PostgreSQL backend is structured to support these expansions without re-architecture:

- **Strava-Style Social & Activity Feed:** Shareable cooking session stat cards with cook duration, steps completed, macros, skill badges, and a final dish photo.
- **Verified Cooking Streaks:** Daily/weekly cooking consistency backed by real step-timer telemetry and end-of-cook photo verification instead of honor-system check-ins.
- **Community Rating & Moderation System:** Recipe ratings and voting to validate or demote AI-reconstructed entries and power social discovery.
- **Adaptive Taste Learning:** Automatically evolve user preference profiles over time from historical ingredient swaps, skipped steps, and dish ratings.
