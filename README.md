# AaharSaathi

**Multimodal AI Recipe Discovery, Safe Personalization & Hands-Free Cooking Navigator**

> *Aahar* (nourishment) + *Saathi* (companion) — a Pan-Indian culinary companion built around a **"Google Maps for Cooking"** paradigm, powered by **Sarvam AI** and the hands-free voice assistant **Anjali** (*wake-word: `"Hey Anjali"`*).

![Backend](https://img.shields.io/badge/Backend-FastAPI-009688?style=flat-square)
![Database](https://img.shields.io/badge/Database-Supabase%20PostgreSQL-3ECF8E?style=flat-square)
![Client](https://img.shields.io/badge/Client-Native%20Android-3DDC84?style=flat-square)
![AI](https://img.shields.io/badge/AI-Sarvam%20AI-FF6F00?style=flat-square)
![Catalog](https://img.shields.io/badge/Catalog-82%20Verified%20Recipes%20%7C%2016%20Cuisines-2E7D32?style=flat-square)
![Deploy](https://img.shields.io/badge/Deploy-Vercel%20Serverless-000000?style=flat-square)
![Live API](https://img.shields.io/badge/Live%20API-aahar--saathi.vercel.app-0288D1?style=flat-square)

---

## Table of Contents

- [Who It Is For & Product Vision](#who-it-is-for--product-vision)
- [Sarvam AI Model Stack & Integration](#sarvam-ai-model-stack--integration)
- [System Architecture](#system-architecture)
- [Core Product Workflows](#core-product-workflows)
- [Verified Regional Recipe Catalog](#verified-regional-recipe-catalog)
- [Safety, Trust & Catalog Integrity](#safety-trust--catalog-integrity)
- [Multilingual Design (10 Indian Languages)](#multilingual-design-10-indian-languages)
- [Hands-Free Turn-by-Turn Cooking ("Hey Anjali")](#hands-free-turn-by-turn-cooking-hey-anjali)
- [Database Schema (Supabase PostgreSQL)](#database-schema-supabase-postgresql)
- [API Endpoints](#api-endpoints)
- [Native Android App](#native-android-app)
- [Non-Functional Guardrails](#non-functional-guardrails)
- [Monorepo Structure](#monorepo-structure)
- [Local Setup, Testing & Deployment](#local-setup-testing--deployment)
- [Future Roadmap (v2)](#future-roadmap-v2)

---

## Who It Is For & Product Vision

Students, young professionals, and gym-goers living away from home often keep up with demanding schedules and workouts, yet still struggle to focus on diet. Decision fatigue, limited fridge ingredients, strict dietary rules or allergies, language barriers, and checking a phone with messy hands push people back toward expensive, oily takeout.

**AaharSaathi** removes that friction through three pillars:

1. **Multimodal Discovery (Modes A & B):** Snap a photo of a finished dish, scan raw fridge ingredients, speak a voice note, or type a query to discover cookable meals and 1–2 missing-ingredient upgrades.
2. **Safe Personalization:** Enforce hard dietary rules and allergen exclusions deterministically in PostgreSQL *before* applying bounded AI swaps for taste preferences and a single active health goal.
3. **Hands-Free Turn-by-Turn Cooking (`"Hey Anjali"`):** Pair on-device wake-word gating and lightweight Voice Activity Detection (VAD) with cached translations and pre-fetched audio so cooking steps and timers keep working even if Wi-Fi drops.

---

## Sarvam AI Model Stack & Integration

AaharSaathi uses **Sarvam AI** as its sovereign Indian-language intelligence layer — selected for native regional script support, code-mixed inputs (such as Hinglish), colloquial everyday cooking phrasing, robustness in noisy kitchens, and fast decision routing.

All Sarvam AI calls are centralized inside [`backend/app/services/sarvam_client.py`](backend/app/services/sarvam_client.py) using a single async `httpx.AsyncClient` wrapper reading `SARVAM_API_KEY` from server environment variables (`api-subscription-key` header to `https://api.sarvam.ai`, overridable via `SARVAM_BASE_URL`). API keys are scrubbed from error responses before anything leaves the backend.

| Model / Platform | Code / Endpoint | Official Role & Strengths | Usage in AaharSaathi | Status on `main` |
|---|---|---|---|---|
| **Sarvam 105B** | `sarvam-105b`<br>`POST /v2/chat/completions` | Open-weight Mixture-of-Experts LLM (105B total / 10.3B active params, 128K context, Apache 2.0) tuned for Indian languages & reasoning. | Mode A fallback recipe reconstruction, Mode B normalization, Stage 2 bounded health/taste swaps + tweak summaries, and Path 2 live cooking Q&A. | **Live** (`chat_105b` wired into `/api/v1/debug/ping-ai` & `/api/v1/discover/*`) |
| **Token Factory & Qwen3.8-27B VL** | `qwen38-27b`<br>`POST /v2/chat/completions` | Sarvam's serverless inference platform hosting `Qwen3.8-27B`, `Sarvam 105B`, and `Sarvam Prism`. | Accepts inline base64 image data URIs in JSON mode to identify finished dishes (Mode A) and extract raw fridge ingredients (Mode B). | **Live** (`vision_qwen` wired into `/api/v1/discover/dish` & `/api/v1/discover/fridge`) |
| **Mayura Translate** | `mayura:v1`<br>`POST /translate`<br>(`mode="modern-colloquial"`) | Colloquial translator built for informal phrasing, romanized input, and code-mixing across English & Indian languages. | Translates canonical English recipe steps into natural cooking instructions across 10 Indian languages, cached per `(recipe_id, lang, health_goal)`. | **Live** (`translate_mayura`, 1,000-char guard, verified via `/api/v1/debug/ping-ai`) |
| **Saaras (STT)** | `saaras:v4`<br>`POST /speech-to-text`<br>(`mode="translate"`) | Flagship Indian ASR covering 22 Indian languages + English; robust to noisy acoustics and code-mixing. | Transcribes spoken dish names, fridge ingredient lists, and clipped `"Hey Anjali"` voice commands. | **Live** (`stt_saaras` multipart upload wired into `/api/v1/discover/*`) |
| **Bulbul (TTS)** | `bulbul:v3`<br>`SarvamClient.tts_bulbul()` | Expressive Indian-language TTS with native pronunciation and compressed MP3/WAV output. | Voices **Anjali** for pre-fetched offline step narration and spoken answers to live cooking Q&A. | **Live** (`tts_bulbul` wired into `/api/v1/cook/prefetch` & `/api/v1/cook/voice-command`) |
| **Sarvam Prism** | `sarvam-prism`<br>`POST /v2/systemone` | Fast "System One" calibrated decision model built on Sarvam 105B (`~55 ms` measured routing latency). | Splits transcribed commands into **Path 1** (instant local navigation & timers) vs. **Path 2** (open-ended contextual Q&A) with noisy-kitchen guardrails. | **Live** (`route_prism` + `voice_router.py` wired into `/api/v1/cook/voice-command`) |

### Why This Multi-Model Design Matters
- **Zero-trust client boundary:** Android never calls Sarvam AI or SerpAPI directly and holds zero secrets.
- **Latency & cost discipline:** Pre-computed translations and TTS clips are cached and pre-fetched before cooking; `Sarvam Prism` keeps simple commands (`"next"`, `"repeat"`, `"set 5-minute timer"`) off the heavy LLM path.
- **Real Indian kitchen fit:** `saaras:v4` handles Hinglish and regional speech; `mayura:v1` (`modern-colloquial`) avoids stiff textbook translations that sound awkward while cooking.
- **Deterministic safety first:** `Sarvam 105B` never acts as the sole dietary gatekeeper — PostgreSQL filters hard dietary rules and allergies before any generative model runs.

---

## System Architecture

AaharSaathi uses a **Thin Client + Centralized Backend** architecture. API keys, fuzzy ingredient matching, deterministic dietary filtering, deduplication, and translation caching live strictly on the FastAPI backend.

```mermaid
flowchart LR
    subgraph Client["Native Android App (Thin Client)"]
        UI["Onboarding, Discovery & Cooking UI"]
        Wake["Local 'Hey Anjali' Wake-Word + Tiny VAD"]
        Cache["Local Pre-Fetch Cache (Steps + Audio + Timers)"]
    end

    subgraph API["FastAPI Backend (Vercel Serverless)"]
        MW["Hardening Middleware (Request ID, 429 Rate Limit, 55s Timeout, Errors)"]
        Routes["REST Routes (/health, /users, /recipes, /discover, /cook)"]
        Safety["Deterministic Dietary Gate & Dedupe Helpers"]
        SarvamWrap["SarvamClient (Async HTTPX)"]
        SearchWrap["SerpAPIClient (Async HTTPX)"]
    end

    subgraph Data["Supabase PostgreSQL"]
        PG["118 Ingredients · 82 Verified Recipes · Profiles · Translation Cache (pg_trgm + RLS)"]
    end

    subgraph AI["External AI & Search"]
        Sarvam["Sarvam AI: Qwen3.8-27B · Saaras v4 · Sarvam 105B · Mayura v1 · Bulbul v3 · Prism"]
        Serp["SerpAPI: Web Search & Optional Reverse Image"]
    end

    UI --> MW --> Routes
    Wake -->|"Clipped audio (<= 4 MB)"| MW
    Routes -->|"Cached bundle"| Cache
    Routes --> Safety
    Safety <--> PG
    Routes --> SarvamWrap --> Sarvam
    Routes --> SearchWrap --> Serp
```

---

## Core Product Workflows

### Mode A — Finished Dish Identification (`POST /api/v1/discover/dish`)
1. **Trigger:** Upload a compressed photo (`image`), pass a public `image_url`, record a voice note (`audio`), or send a typed `query`.
2. **Parallel Pipeline:** Runs **Qwen3.8-27B VL** (raw upload) or **Saaras v4 STT** (audio) alongside **SerpAPI** (`engine=google` web search for raw uploads; `google_lens` / reverse image only when a public `image_url` is provided).
3. **Catalog First & Safe Fallback:**
   - Queries the canonical PostgreSQL catalog first via `find_similar_recipe()` (token-sorted slug + title similarity `> 0.75`).
   - On a miss, reconstructs a structured recipe using **SerpAPI + Sarvam 105B**, persists it via `save_fallback_recipe()` with **`is_verified = FALSE`**, and clears `diet_tags` conservatively if any ingredient is unrecognized.

### Mode B — Raw Ingredients / Fridge Discovery (`POST /api/v1/discover/fridge` & `/api/v1/recipes/match-ingredients`)
1. **Trigger:** Fridge/countertop photo, spoken ingredient list in any supported Indian language, or comma-separated text.
2. **Extraction & Shared Matching Engine:** **Qwen3.8-27B VL** / **Saaras v4** extracts ingredient mentions and delegates directly to the shared **`app.db.queries.run_mode_b_match()`** helper (zero duplicated SQL/RPC logic).
3. **Pure PostgreSQL `pg_trgm` Fuzzy Matching & Primary-Ingredient Ranking:**
   - Calls `match_ingredient_tokens(raw_tokens, sim_threshold=0.45)` to map transliterated/regional names and typos (`"kanda"`, `"pyaaz"`, `"vengayam"`, `"paner"`, `"tamator"`, `"haak"`, `"rui"`, `"murga"`, `"sarson"`).
   - Excludes everyday pantry staples and garnishes (`salt`, `oil`, `spices`, `green chili`, `coriander leaves`, `curry leaves`, `lemon`, `garlic`, `ginger`, `mint leaves`) from missing counts while preserving `is_jain = FALSE` on garlic/ginger and keeping allergen-bearing dairy items required.
   - Scores by **primary/protein/base ingredient coverage** plus blended user/recipe coverage so headline combos always rank first (e.g., `chicken + rice` → `Simple Chicken Pulao`, `Chicken Fried Rice`, `Home-Style Chicken Biryani` ahead of `Jeera Rice`; `maida + veggies` → `Homemade Tawa Veg Pizza` ahead of `Tomato Rasam`; `bread + peanut butter` → `Peanut Butter Sandwich`).
   - Returns **`immediately_cookable`** (`0` missing) and **`upgrade_suggestions`** (up to `3` missing, or `4` when a dish covers ≥ 75% of user items), strictly ranked **verified-first**.
4. **Combo-Aware AI Fallback:** When the catalog returns 0 cookable dishes and sparse/unmatched results (e.g., `pasta, cheese`), `POST /api/v1/discover/fridge` calls **Sarvam 105B** for 2 practical standalone dishes, persists them via `save_fallback_recipe()` (`is_verified = FALSE`), applies user dietary/allergen filtering, and appends them to `upgrade_suggestions` with `show_caution_banner: true`.

---

## Verified Regional Recipe Catalog

Seeded via [`backend/app/db/seed.py`](backend/app/db/seed.py) with **`118` canonical normalized ingredients** and **`82` verified Indian recipes (`is_verified = TRUE`) across `16` cuisines**, cross-checked against trusted culinary references (`source_url` stored per recipe):

- **North Indian & Punjabi:** Paneer Butter Masala, Dal Tadka, Jeera Rice, Chana Masala, Aloo Gobi, Palak Paneer, Rajma Masala, Bhindi Masala, Kadai Paneer, Butter Chicken, Aloo Paratha, Jain Besan Chilla, Jain Paneer Bhurji, Soya Bhurji, Punjabi Sarson ka Saag, Pan-Seared Chicken Tikka, Simple Chicken Pulao, Chicken Keema Matar, Chicken Bhuna Masala, Punjabi Mutton Curry, Paneer Bhurji Sandwich, Steamed Veg Momos, Aloo Matar, Lauki Chana Dal, Punjabi Baingan Bharta
- **South Indian, Tamil Nadu, Kerala, Karnataka & Andhra:** Soft South Indian Idli, Rava Upma, Tomato Rasam, South Indian Lemon Rice, Andhra Pesarattu, Kerala Avial, Instant Ragi Dosa, Karnataka Moong Dal Kosambari, Onion Tomato Uttapam, Kerala Egg Roast, South Indian Pepper Chicken Fry
- **West, Central & Goan (Maharashtra, Gujarat, Rajasthan, Goa):** Kanda Poha, Multigrain Thalipeeth, Instant Khaman Dhokla, Rajasthani Bajra Khichdi, Dalia Khichdi, Gujarati Kadhi, Sabudana Khichdi, Moong Sprouts Chaat, Tawa Fish Fry, Goan Prawn Masala, Veg Grilled Sandwich, Aloo Masala Toast
- **East, Hyderabadi & Kashmiri (West Bengal, Odisha, Hyderabad, Kashmir):** Bengali Masoor Dal, Bengali Rohu Machher Jhol, Kolkata Egg Roll, Odia Dalma, Kashmiri Haak Saag
- **Pan-Indian Essentials & Quick Meals:** Egg Bhurji, Masala Omelette, Home-Style Chicken Curry, Chicken Fried Rice, Quick Egg Fried Rice, Grilled Chicken Sandwich, High-Protein Egg Sandwich, Home-Style Chicken Biryani, Vegetable Dum Biryani, Moong Dal Khichdi, Vegetable Pulao, Cucumber Raita, Oats Besan Chilla, Peanut Butter Sandwich, Peanut Butter Banana Toast, Masala French Toast, Homemade Tawa Veg Pizza, Homemade Paneer Tikka Pizza, Veg Hakka Noodles, Masala Chai

All **9 allergen groups** are tracked accurately across ingredients and deterministically rolled up onto recipes: `dairy`, `peanuts`, `tree_nuts`, `gluten`, `soy`, `eggs`, `fish`, `shellfish`, and `sesame`.

---

## Safety, Trust & Catalog Integrity

- **Token-Sorted Slug Deduplication:** `make_token_sorted_slug()` maps `"Paneer Butter Masala"` and `"Butter Paneer Masala"` to the same `butter-masala-paneer` slug (`UNIQUE`).
- **Near-Duplicate Title Guard:** `find_similar_recipe()` checks exact slug first and title similarity (`> 0.75`) before inserting fallback dishes.
- **Verified-First Ranking:** Search and Mode B always sort `is_verified DESC, match_score DESC` so curated recipes strictly outrank AI-reconstructed entries.
- **Conservative Fallback Safety:** Unrecognized ingredients in AI-reconstructed dishes clear `diet_tags = []` so unverified recipes never falsely claim `vegan`, `jain`, or `vegetarian` compliance.

> **Mandatory Caution Disclaimer (Unverified Recipes)**
> Whenever `is_verified = FALSE` (`show_caution_banner = TRUE`), the client must render a prominent caution banner informing the user that the recipe is an AI recreation without a verified curated source and advising caution while preparing it.

### Two-Stage Personalization & Dietary Safety
- **Hard Exclusions (Stage 1 — Deterministic PostgreSQL):** Filters `hard_diet_tags` (`vegetarian`, `vegan`, `jain`, `eggetarian`) and `excluded_allergens` directly against rolled-up metadata *before* any LLM call runs.
- **Single Primary Health Goal:** One active target (`none`, `high_protein`, `low_oil`, `diabetic_friendly`, `low_calorie`) plus `spice_level` (`1–5`) and `sweetness_level` (`1–5`).
- **Bounded Swaps (Stage 2):** **Sarvam 105B** patches only affected steps, returns a clear `tweak_summary`, and proposed swaps are validated back against `normalized_ingredients`.

---

## Multilingual Design (10 Indian Languages)

- **Canonical Query Normalization:** Regional aliases (e.g., `'kanda'`, `'pyaaz'`, `'vengayam'` → `'onion'`; `'sarson'` → `'mustard greens'`, `'sarson dana'` → `'mustard seeds'`) resolve via `normalized_ingredients.aliases` and `pg_trgm`.
- **Composite Translation & Variant Cache:** `recipe_translations` uses `UNIQUE (recipe_id, lang, health_goal)` — `'none'` for canonical base recipes and health-goal keys for personalized variants.
- **Note on Language Codes:** Our Android picker uses two-letter ISO codes (including Odia `"or"`), while Sarvam APIs use BCP-47 (`"hi-IN"`, `"od-IN"`, etc.). Shared normalization keeps both layers aligned.

### Supported Indian Languages

| Language | Short Code | Sarvam BCP-47 | Translate + Bulbul TTS |
|---|---|---|---|
| Hindi | `hi` | `hi-IN` | `mayura:v1` + `bulbul:v3` |
| English (India) | `en` | `en-IN` | Source + `bulbul:v3` |
| Bengali | `bn` | `bn-IN` | `mayura:v1` + `bulbul:v3` |
| Tamil | `ta` | `ta-IN` | `mayura:v1` + `bulbul:v3` |
| Telugu | `te` | `te-IN` | `mayura:v1` + `bulbul:v3` |
| Marathi | `mr` | `mr-IN` | `mayura:v1` + `bulbul:v3` |
| Gujarati | `gu` | `gu-IN` | `mayura:v1` + `bulbul:v3` |
| Kannada | `kn` | `kn-IN` | `mayura:v1` + `bulbul:v3` |
| Malayalam | `ml` | `ml-IN` | `mayura:v1` + `bulbul:v3` |
| Punjabi | `pa` | `pa-IN` | `mayura:v1` + `bulbul:v3` |
| Odia | `or` | `od-IN` | `mayura:v1` + `bulbul:v3` |

---

## Hands-Free Turn-by-Turn Cooking ("Hey Anjali")

1. **On-Device Gating:** Native local `"Hey Anjali"` wake-word detection + tiny VAD clips only the spoken command segment (preventing kitchen chatter or Anjali's own audio from triggering API calls).
2. **Sarvam Prism Routing:** Splits transcribed commands into **Path 1** (instant local navigation/timer controls) and **Path 2** (live contextual Q&A answered by **Sarvam 105B** + **Bulbul TTS**).
3. **Offline-Resilient Playback:** Tapping **Start Cooking** pre-fetches cached translated steps and audio so step navigation, repeats, and countdown timers survive mid-cook Wi-Fi drops.

---

## Database Schema (Supabase PostgreSQL)

Defined in [`backend/app/db/schema.sql`](backend/app/db/schema.sql) with `pg_trgm`, GIN indexes, Row Level Security (RLS), and explicit `service_role` grants:

| Table | Key Columns | Purpose |
|---|---|---|
| **`normalized_ingredients`** | `id`, `canonical_name` (UNIQUE), `aliases TEXT[]`, `is_pantry_basic`, `is_veg`, `is_vegan`, `is_jain`, `is_eggetarian`, `allergens TEXT[]`, `created_at` | Source of truth for fuzzy ingredient matching & deterministic diet/allergen rollups. |
| **`recipes`** | `id`, `title`, `slug` (UNIQUE), `cuisine`, `prep_time_min`, `cook_time_min`, `servings`, `est_cost_inr`, `swiggy_avg_cost_inr`, `ingredient_ids BIGINT[]`, `ingredients_json`, `steps_json`, `diet_tags TEXT[]`, `allergens TEXT[]`, `is_verified`, `source_url`, `created_at` | Canonical English recipe catalog (curated verified + unverified AI entries). |
| **`user_profiles`** | `user_id` (PK), `hard_diet_tags TEXT[]`, `excluded_allergens TEXT[]`, `health_goal`, `spice_level (1–5)`, `sweetness_level (1–5)`, `preferred_lang`, `updated_at` | Persisted preference profile powering Stage 1 filters & Stage 2 swaps. |
| **`recipe_translations`** | `id`, `recipe_id` (FK CASCADE), `lang`, `health_goal`, `translated_title`, `translated_steps JSONB`, `tweak_summary`, `created_at` | Composite cache keyed by `UNIQUE (recipe_id, lang, health_goal)`. |

- **RPC:** `match_ingredient_tokens(raw_tokens TEXT[], sim_threshold REAL DEFAULT 0.4)` (called at `0.45` by default from FastAPI)
- **Indexes:** `GIN (canonical_name gin_trgm_ops)`, `GIN (title gin_trgm_ops)`, `GIN (aliases)`, `GIN (ingredient_ids)`, `GIN (diet_tags)`, `GIN (allergens)`, B-tree `(is_verified DESC)`, plus Day 4 performance indexes on `is_pantry_basic`, `cuisine`, `(is_verified, created_at)`, `(lang, health_goal)`, and `preferred_lang`.
- **RLS:** Enabled on all 4 tables; direct `anon`/public access is blocked; backend connects strictly with `SUPABASE_SERVICE_ROLE_KEY`.

---

## API Endpoints

**Live Production Base URL:** `https://aahar-saathi.vercel.app` · **Interactive Swagger Docs:** `https://aahar-saathi.vercel.app/docs`  
Full request/response examples: [`docs/API_CONTRACT.md`](docs/API_CONTRACT.md) · Importable Postman collection: [`docs/AaharSaathi_API.postman_collection.json`](docs/AaharSaathi_API.postman_collection.json)

### Live Endpoints (14 Total)
| Method | Endpoint | Purpose |
|---|---|---|
| `GET` | `/` | Service info, `"Hey Anjali"` wake-word, `/docs` link |
| `GET` | `/health` | Healthcheck & environment status |
| `GET` | `/api/v1/debug/db-ping` | Live Supabase connectivity & row counts across all 4 tables |
| `GET` | `/api/v1/debug/ping-ai` | Smoke test chaining `sarvam-105b` + `mayura:v1` (`?target_lang=hi-IN`) |
| `GET` | `/api/v1/users/preferences` | Fetch user preferences (`?user_id=...`) or new-user defaults |
| `PUT` | `/api/v1/users/preferences` | Idempotent upsert of dietary tags, allergens (9 incl. `shellfish`), health goal, taste sliders & language |
| `GET` | `/api/v1/recipes/search` | Fuzzy search with canonical alias support & `is_verified DESC, match_score DESC` |
| `GET` | `/api/v1/recipes/{recipe_id}` | Full recipe details, timed steps, pantry flags & optional `safety_status` |
| `POST` | `/api/v1/recipes/match-ingredients` | Mode B `pg_trgm` matcher with primary-ingredient & user-coverage ranking |
| `POST` | `/api/v1/discover/dish` | Mode A finished-dish discovery (image / `image_url` / audio / text → catalog or AI fallback) |
| `POST` | `/api/v1/discover/fridge` | Mode B multimodal fridge scan (image / audio / text → shared matcher + AI combo fallback) |
| `POST` | `/api/v1/recipes/{recipe_id}/personalize` | Stage 1 `403` dietary gate + Stage 2 bounded `sarvam-105b` swaps & Stage 2 validator |
| `POST` | `/api/v1/cook/prefetch` | Composite `(recipe_id, lang, health_goal)` cached `mayura:v1` translation + `bulbul:v3` MP3 bundle |
| `POST` | `/api/v1/cook/voice-command` | Clipped `"Hey Anjali"` audio → `saaras:v4` STT → `sarvam-prism` routing (Path 1 nav/timer vs. Path 2 Q&A + MP3) |

---

## Native Android App

### Android Quick Start
1. **Build debug APK** from `android/` (requires JDK 17, Android SDK 36, Build Tools 36.0.0):
   - Windows: `.\gradlew.bat :app:assembleDebug :app:lintDebug`
   - macOS/Linux: `sh ./gradlew :app:assembleDebug :app:lintDebug`
2. **Install** `app/build/outputs/apk/debug/app-debug.apk` on a device or emulator (default backend: `https://aahar-saathi.vercel.app/`).
3. **Verify connection** via **Profile → Check backend connection** (or override for local FastAPI with `-PaaharApiBaseUrl=http://10.0.2.2:8000` on emulator, or `adb reverse tcp:8000 tcp:8000` + `-PaaharApiBaseUrl=http://127.0.0.1:8000` on USB).

The native Java Android client lives in [`android/`](android/) (see [`android/README.md`](android/README.md) for full build instructions):
- Onboarding & Settings UI (`MainActivity`, `Preferences`) saving dietary rules, allergens, single health goal, spice/sweetness sliders, and 10-language picker.
- Discovery & Cooking Preview (`DiscoveryActivity`, `PreviewCatalog`) covering camera/gallery/audio attachment, unverified caution banner, persistent countdown step timers across navigation, and offline TTS preview.
- Configurable backend base URL via `-PaaharApiBaseUrl=https://YOUR_BACKEND_HOST` (defaults to `http://10.0.2.2:8000` for emulator; debug-only cleartext HTTP, release builds stay HTTPS-only).
- Zero API keys embedded anywhere in `/android`.

---

## Non-Functional Guardrails

| Category | Guardrail |
|---|---|
| **Security** | Zero API keys in `/android`; `SarvamClient` and error middleware scrub secrets; RLS enabled on all 4 Supabase tables; release Android manifest is HTTPS-only. |
| **Rate Limits & Timeouts** | Per-IP sliding-window limits (`120`/min general, `30`/min AI endpoints → `429` + `Retry-After`), `55s` timeout guard (`504 Gateway Timeout` before Vercel's `60s` limit), structured error envelope with `X-Request-ID` & `X-Process-Time-Ms`. |
| **Payload Limits** | `MAX_UPLOAD_BYTES = 4 MB` enforced (`413 Payload Too Large`) to stay under Vercel's `4.5 MB` serverless limit; inline pre-fetch audio defaults to compressed `mp3`. |
| **Latency** | Parallel external calls (`asyncio.gather`), composite translation caching, pre-fetched TTS clips, and local wake-word + VAD gating. |
| **Offline Resilience** | Active cooking sessions retain step navigation, repeats, timers, and cached audio through mid-cook network drops. |
| **Dietary Safety** | Allergens and hard dietary rules are enforced deterministically in PostgreSQL before any LLM runs. |
| **Trust & Transparency** | Unverified AI-reconstructed recipes always display the caution banner and rank strictly below curated recipes. |

---

## Monorepo Structure

```text
AaharSaathi/
├── .gitignore
├── README.md
├── docs/
│   ├── API_CONTRACT.md                       # Shared API contract & integration guide
│   └── AaharSaathi_API.postman_collection.json
├── android/                                  # Native Android client (Java, Gradle)
│   ├── README.md
│   └── app/src/main/java/org/aaharsaathi/android/
│       ├── ApiClient.java
│       ├── AppActivity.java
│       ├── DiscoveryActivity.java
│       ├── MainActivity.java
│       ├── Preferences.java
│       └── PreviewCatalog.java
└── backend/
    ├── .env.example
    ├── requirements.txt
    ├── vercel.json
    ├── tests/
    │   ├── test_discovery.py
    │   ├── test_personalization_and_i18n.py
    │   ├── test_sarvam_client.py
    │   └── test_voice_prism.py
    └── app/
        ├── main.py
        ├── middleware.py                     # Request ID, rate limits (429), timeout (504), structured errors
        ├── db/
        │   ├── cache.py                      # Composite (recipe_id, lang, health_goal) translation cache
        │   ├── client.py                     # Lazy Supabase client, slug & safety rollups
        │   ├── constants.py                  # Enums, 9 allergens, language codes & MAX_UPLOAD_BYTES
        │   ├── queries.py                    # Shared Mode B primary-ingredient matcher & dedupe helpers
        │   ├── schema.sql                    # pg_trgm, 4 tables, GIN + perf indexes, RPC, RLS + grants
        │   └── seed.py                       # 118 ingredients & 82 verified regional recipes
        ├── routes/
        │   ├── cook.py                       # POST /personalize, /cook/prefetch, /cook/voice-command
        │   ├── debug.py                      # GET /api/v1/debug/db-ping
        │   ├── debug_ai.py                   # GET /api/v1/debug/ping-ai
        │   ├── discover.py                   # POST /api/v1/discover/dish & /fridge
        │   ├── profiles.py                   # GET/PUT /api/v1/users/preferences
        │   └── recipes.py                    # GET /search, GET /{id}, POST /match-ingredients
        └── services/
            ├── discovery.py                  # Mode A/B orchestration & combo-aware AI fallback
            ├── i18n_audio.py                 # Mayura translation & Bulbul v3 MP3 bundling
            ├── personalization.py            # Stage 1/2 bounded Sarvam-105B swap engine
            ├── sarvam_client.py              # Async Sarvam AI client (all 6 models live)
            ├── serpapi_client.py             # Async SerpAPI client
            └── voice_router.py               # Sarvam Prism /v2/systemone schema & noisy-kitchen guardrails
```

---

## Local Setup, Testing & Deployment

### 1. Backend Setup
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
> Use the base Supabase Project URL (without `/rest/v1`) and the **service role / secret key**, never the `anon` key.

### 2. Schema & Seed Catalog
1. Run [`backend/app/db/schema.sql`](backend/app/db/schema.sql) in the **Supabase SQL Editor**.
2. Validate locally without modifying Supabase:
   ```bash
   python -m app.db.seed --dry-run
   ```
3. Populate all 118 ingredients and 82 verified recipes idempotently:
   ```bash
   python -m app.db.seed
   ```

### 3. Run & Test
```bash
uvicorn app.main:app --reload --port 8000
```
- Interactive OpenAPI docs: `http://localhost:8000/docs`
- Unit & integration tests (install `pytest` locally for dev):
  ```bash
  pip install pytest
  pytest tests/
  ```

### Verified Live Benchmarks & Test Coverage

| Metric | Verified Result |
|---|---|
| Backend test suite (Phases 1–5) | **49 tests** passing (`test_sarvam_client`, `test_discovery`, `test_personalization_and_i18n`, `test_voice_prism`, `test_e2e_ship_gate`) |
| `Sarvam Prism` routing latency | **~55 ms** measured routing latency (`POST /v2/systemone`, Path 1 vs. Path 2) |
| `Bulbul v3` step narration audio | **~38 KB/step** compressed MP3 (`39,744` bytes measured) |
| Multilingual translation | All **10** non-English Indian languages live-verified via `mayura:v1` |
| Production Vercel deployment | `https://aahar-saathi.vercel.app` live-verified (read-only `/health`, `/docs`, `/db-ping`, `/recipes/search`) |

### 4. Deploy to Vercel
- Import the repository with **Root Directory** set to `backend`.
- [`backend/vercel.json`](backend/vercel.json) routes `/(.*)` to `app/main.py` via `@vercel/python`.
- Add `SUPABASE_URL`, `SUPABASE_SERVICE_ROLE_KEY`, `SARVAM_API_KEY`, `SERPAPI_API_KEY`, `ENVIRONMENT=production`, and `ALLOWED_ORIGINS=*` in Vercel Project Settings → Environment Variables.
- Portable to Render or Railway with zero code changes if needed.

---

## Future Roadmap (v2)

The FastAPI + PostgreSQL architecture supports these expansions without re-architecture:

- **Strava-Style Social & Activity Feed:** Shareable cooking stat cards with cook duration, steps completed, macros, skill badges, and a final dish photo.
- **Verified Cooking Streaks:** Daily/weekly consistency backed by real step-timer telemetry and end-of-cook photo verification instead of honor-system check-ins.
- **Community Rating & Moderation System:** Recipe ratings and voting to validate or demote AI-reconstructed entries.
- **Adaptive Taste Learning:** Automatically refine user preference profiles from historical swaps, skipped steps, and dish ratings.
