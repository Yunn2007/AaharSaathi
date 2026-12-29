# AaharSaathi — API Contract & Integration Guide

**Audience:** Teammate 2 (AI Pipelines & Sarvam AI) & Teammate 3 (Native Android Thin Client)  
**Owner:** Teammate 1 (Backend Core & Database)  
**API Version:** `v1` · **Wake-Word:** Strictly **`"Hey Anjali"`**  
**Companion Postman Collection:** [`docs/AaharSaathi_API.postman_collection.json`](AaharSaathi_API.postman_collection.json)

---

## 1. Global Conventions

### Base URLs
| Environment | Base URL |
|---|---|
| Local Dev (Android Emulator) | `http://10.0.2.2:8000` |
| Local Dev (Browser / Postman / iOS Sim) | `http://localhost:8000` |
| Production (Vercel Serverless) | `https://aahar-saathi.vercel.app` |
| OpenAPI Interactive Docs | `https://aahar-saathi.vercel.app/docs` |

### Status Badges Used in This Contract
- **`LIVE`** — Implemented, tested, and merged on `main` right now.
- **`DAY 2`** — Being implemented next (profiles, fuzzy search, Mode A & Mode B).
- **`DAY 3`** — Safe personalization, translation cache, and cooking pre-fetch.
- **`DAY 4`** — Hands-free `"Hey Anjali"` voice command routing (Sarvam Prism + Q&A).

### Security & Payload Guardrails
- **Zero secrets in Android.** No `SARVAM_API_KEY`, `SERPAPI_API_KEY`, or `SUPABASE_SERVICE_ROLE_KEY` may ever ship in `/android`.
- **No Supabase direct calls from Android.** All reads/writes go through FastAPI (RLS blocks `anon` access).
- **Vercel 4.5 MB Payload Limit.** Android MUST compress dish/fridge photos (`JPEG`, max ~`1280px`, quality `75–80%`, target `< 500 KB`) and send only clipped VAD speech segments (not continuous audio streams).
- **Standard Error Envelope (Day 5 hardened):** Every error response preserves top-level `"detail"` for compatibility and adds structured `"error"` + `"request_id"` (also echoed via `X-Request-ID` and `X-Process-Time-Ms` headers):
  ```json
  {
    "detail": "Recipe 999 not found.",
    "error": { "code": "not_found", "message": "Recipe 999 not found.", "status": 404 },
    "request_id": "a1b2c3d4e5f6"
  }
  ```
  | HTTP Code | Meaning | Typical Cause |
  |---|---|---|
  | `200 OK` | Success | Request succeeded |
  | `400 Bad Request` | Business rule error | Invalid diet tag, unsupported file type, empty query |
  | `403 Forbidden` | Safety block | Requested recipe violates user's hard dietary/allergy exclusion |
  | `404 Not Found` | Missing resource | Unknown `recipe_id` |
  | `413 Payload Too Large` | File too big | Image/audio exceeds 4 MB upload limit |
  | `422 Unprocessable Entity` | Schema validation failed | FastAPI/Pydantic validation error (e.g., `spice_level: 9`) |
  | `429 Too Many Requests` | Rate limited | Per-IP limit hit (`120`/min general, `30`/min AI); includes `Retry-After` |
  | `502 Bad Gateway` | Upstream failure | Supabase / Sarvam AI / SerpAPI error |
  | `503 Service Unavailable` | Misconfigured env | Required server env var missing |
  | `504 Gateway Timeout` | Timeout | Request exceeded `55s` graceful timeout guard |

---

## 2. Shared Enums & Canonical Values

### `hard_diet_tags` (array of lowercase strings)
| Value | Meaning |
|---|---|
| `"vegetarian"` | No meat, fish, or eggs |
| `"vegan"` | No animal products (no dairy, honey, eggs, meat, fish) |
| `"jain"` | Pure vegetarian + no onion, garlic, potato, ginger, carrot, yam, etc. |
| `"eggetarian"` | Vegetarian + eggs allowed (no meat or fish) |

### `excluded_allergens` (array of lowercase strings)
Currently seeded across our **118 canonical ingredients** (and **82 verified recipes**):
`"dairy"`, `"peanuts"`, `"tree_nuts"`, `"gluten"`, `"soy"`, `"eggs"`, `"fish"`, `"shellfish"`, `"sesame"`

### `health_goal` (single enum string — NOT an array)
`"none"` (default) · `"high_protein"` · `"low_oil"` · `"diabetic_friendly"` · `"low_calorie"`

### `preferred_lang` / `lang` (10 Indian Languages + English)
> **Convention note:** `user_profiles.preferred_lang` accepts short ISO codes (`"hi"`, `"or"`, `"en"`, etc.) **and** BCP-47 Sarvam codes (`"hi-IN"`, `"od-IN"`, `"en-IN"`). Backend normalizes Odia aliases (`"or"`, `"od"`, `"or-IN"`, `"od-IN"`) to canonical DB code **`"or"`** and maps it to Sarvam's **`"od-IN"`** when calling Sarvam APIs (`mayura:v1`, `Saaras`, `Bulbul`).

| Language | Short Code (`DB` / Android) | Sarvam BCP-47 Code |
|---|---|---|
| Hindi | `"hi"` | `"hi-IN"` |
| English (India) | `"en"` | `"en-IN"` |
| Bengali | `"bn"` | `"bn-IN"` |
| Tamil | `"ta"` | `"ta-IN"` |
| Telugu | `"te"` | `"te-IN"` |
| Marathi | `"mr"` | `"mr-IN"` |
| Gujarati | `"gu"` | `"gu-IN"` |
| Kannada | `"kn"` | `"kn-IN"` |
| Malayalam | `"ml"` | `"ml-IN"` |
| Punjabi | `"pa"` | `"pa-IN"` |
| Odia | `"or"` *(alias `"od"` accepted)* | `"od-IN"` |

### Mandatory Recipe Object Shape (Reused Across Endpoints)
```json
{
  "id": 1,
  "title": "Paneer Butter Masala",
  "slug": "butter-masala-paneer",
  "cuisine": "North Indian",
  "prep_time_min": 15,
  "cook_time_min": 25,
  "servings": 4,
  "est_cost_inr": 150,
  "swiggy_avg_cost_inr": 350,
  "diet_tags": ["eggetarian", "vegetarian"],
  "allergens": ["dairy", "tree_nuts"],
  "is_verified": true,
  "show_caution_banner": false,
  "source_url": "https://www.indianhealthyrecipes.com",
  "ingredients": [
    { "name": "paneer", "quantity": "250 g cubed", "is_pantry_basic": false },
    { "name": "salt", "quantity": "to taste", "is_pantry_basic": true }
  ],
  "steps": [
    {
      "step": 1,
      "instruction": "Boil chopped tomatoes, onion, ginger, garlic, and soaked cashews in water until completely soft.",
      "timer_sec": 600
    }
  ]
}
```
> **Android UI rule (non-negotiable):** Whenever `is_verified === false` (or `show_caution_banner === true`), **always render a prominent caution banner** stating that this recipe is an AI recreation without a verified curated source and advising caution while preparing it.

---

## 3. Meta & Debug Endpoints (`LIVE`)

### `GET /` — Service Info
**Status:** `LIVE`  
**Response `200 OK`:**
```json
{
  "service": "aaharsaathi-backend",
  "status": "ok",
  "wake_word": "Hey Anjali",
  "docs": "/docs"
}
```

### `GET /health` — Healthcheck
**Status:** `LIVE`  
**Response `200 OK`:**
```json
{
  "status": "ok",
  "service": "aaharsaathi-backend",
  "environment": "development",
  "wake_word": "Hey Anjali"
}
```

### `GET /api/v1/debug/db-ping` — Supabase Connectivity & Table Counts
**Status:** `LIVE`  
**Response `200 OK`:**
```json
{
  "status": "ok",
  "database": "supabase-postgres",
  "tables": {
    "normalized_ingredients": 92,
    "recipes": 40,
    "user_profiles": 0,
    "recipe_translations": 0
  }
}
```
**Error `503 Service Unavailable`** *(missing env vars)*:
```json
{
  "detail": "Missing SUPABASE_URL or SUPABASE_SERVICE_ROLE_KEY in environment."
}
```
**Error `502 Bad Gateway`** *(DB permission/network failure)*:
```json
{
  "detail": "Database check failed: APIError: {'message': 'Forbidden', 'code': '42501'}"
}
```

### `GET /api/v1/debug/ping-ai?target_lang=hi-IN` — Sarvam 105B + Mayura Smoke Test
**Status:** `LIVE` (Teammate 2)  
**Query Params:**
- `target_lang` *(optional, default `"hi-IN"`)* — Sarvam BCP-47 language code.

**Response `200 OK`:**
```json
{
  "status": "ok",
  "chat_model": "sarvam-105b",
  "translate_model": "mayura:v1",
  "english_tip": "Toast whole spices in warm oil first to release their full aroma.",
  "target_lang": "hi-IN",
  "translated_tip": "पूरे मसालों की पूरी खुशबू के लिए उन्हें पहले हल्के गरम तेल में भूनें।",
  "latency_ms": 842
}
```
**Error `503 Service Unavailable`:**
```json
{
  "detail": "SARVAM_API_KEY is missing, blank, or still set to the placeholder value."
}
```

---

## 4. User Preferences (`DAY 2` — Teammate 1)

### `GET /api/v1/users/preferences?user_id=<id>`
Fetches saved preferences for onboarding/Settings. If `user_id` does not exist yet in `user_profiles`, returns safe defaults with `"is_new_user": true` so Android can launch onboarding cleanly without treating it as an error.

**Query Params:**
- `user_id` *(required, string — device UUID or auth user ID)*

**Example 1 — Existing User (`200 OK`):**
```json
{
  "user_id": "device-android-001",
  "is_new_user": false,
  "hard_diet_tags": ["vegetarian", "jain"],
  "excluded_allergens": ["peanuts", "dairy"],
  "health_goal": "low_oil",
  "spice_level": 2,
  "sweetness_level": 3,
  "preferred_lang": "gu",
  "updated_at": "2026-12-26T08:15:30.123Z"
}
```

**Example 2 — New User Defaults (`200 OK`):**
```json
{
  "user_id": "device-android-new-999",
  "is_new_user": true,
  "hard_diet_tags": [],
  "excluded_allergens": [],
  "health_goal": "none",
  "spice_level": 3,
  "sweetness_level": 3,
  "preferred_lang": "hi",
  "updated_at": null
}
```

### `PUT /api/v1/users/preferences`
Creates or updates the user's preference profile (idempotent upsert on `user_id`).

**Request Body — Example 1 (Jain + Low-Oil + Gujarati):**
```json
{
  "user_id": "device-android-001",
  "hard_diet_tags": ["jain"],
  "excluded_allergens": ["peanuts"],
  "health_goal": "low_oil",
  "spice_level": 2,
  "sweetness_level": 3,
  "preferred_lang": "gu"
}
```

**Request Body — Example 2 (High-Protein + Egg/Non-Veg + Hindi):**
```json
{
  "user_id": "device-android-002",
  "hard_diet_tags": [],
  "excluded_allergens": ["dairy", "soy"],
  "health_goal": "high_protein",
  "spice_level": 4,
  "sweetness_level": 2,
  "preferred_lang": "hi"
}
```

**Response `200 OK`:**
```json
{
  "status": "saved",
  "user_id": "device-android-001",
  "is_new_user": false,
  "hard_diet_tags": ["jain"],
  "excluded_allergens": ["peanuts"],
  "health_goal": "low_oil",
  "spice_level": 2,
  "sweetness_level": 3,
  "preferred_lang": "gu",
  "updated_at": "2026-12-26T08:20:11.456Z"
}
```

**Error `422 Unprocessable Entity`** *(e.g. `spice_level: 7` or invalid `health_goal`)*:
```json
{
  "detail": [
    {
      "loc": ["body", "spice_level"],
      "msg": "Input should be less than or equal to 5",
      "type": "less_than_equal"
    }
  ]
}
```

---

## 5. Recipe Search & Detail (`DAY 2` — Teammate 1)

### `GET /api/v1/recipes/search`
Canonical English title & cuisine fuzzy search using `pg_trgm`. Always sorts **`ORDER BY is_verified DESC, match_score DESC`**. Optionally applies Stage 1 deterministic dietary/allergen filters if `user_id` is passed.

**Query Params:**
- `q` *(required, string)* — Dish name (e.g., `"paneer"`, `"panir butter"`, `"khichdi"`)
- `user_id` *(optional, string)* — When provided, enforces user's `hard_diet_tags` & `excluded_allergens` deterministically
- `limit` *(optional, int, default `10`, max `30`)*
- `include_unverified` *(optional, bool, default `true`)*

**Example — `GET /api/v1/recipes/search?q=panir+butter&limit=5` (`200 OK`):**
```json
{
  "query": "panir butter",
  "total": 2,
  "dietary_filter_applied": false,
  "results": [
    {
      "id": 1,
      "title": "Paneer Butter Masala",
      "slug": "butter-masala-paneer",
      "cuisine": "North Indian",
      "prep_time_min": 15,
      "cook_time_min": 25,
      "servings": 4,
      "est_cost_inr": 150,
      "swiggy_avg_cost_inr": 350,
      "diet_tags": ["eggetarian", "vegetarian"],
      "allergens": ["dairy", "tree_nuts"],
      "is_verified": true,
      "show_caution_banner": false,
      "match_score": 0.68
    },
    {
      "id": 41,
      "title": "Dhaba Style Butter Paneer",
      "slug": "butter-dhaba-paneer-style",
      "cuisine": "North Indian",
      "prep_time_min": 15,
      "cook_time_min": 30,
      "servings": 4,
      "est_cost_inr": 160,
      "swiggy_avg_cost_inr": 360,
      "diet_tags": ["eggetarian", "vegetarian"],
      "allergens": ["dairy"],
      "is_verified": false,
      "show_caution_banner": true,
      "match_score": 0.82
    }
  ]
}
```
> Notice: `Paneer Butter Masala` (`is_verified: true`, `0.68`) **strictly outranks** the unverified AI entry (`0.82`).

### `GET /api/v1/recipes/{recipe_id}`
Fetches full recipe details including ingredients and timed steps.

**Path Param:** `recipe_id` *(int)*  
**Query Param:** `user_id` *(optional — returns `safety_status` warnings without hiding detail)*

**Response `200 OK`:**
```json
{
  "id": 26,
  "title": "Soft South Indian Idli",
  "slug": "idli-indian-soft-south",
  "cuisine": "Tamil Nadu",
  "prep_time_min": 20,
  "cook_time_min": 12,
  "servings": 4,
  "est_cost_inr": 45,
  "swiggy_avg_cost_inr": 150,
  "diet_tags": ["eggetarian", "jain", "vegan", "vegetarian"],
  "allergens": [],
  "is_verified": true,
  "show_caution_banner": false,
  "source_url": "https://www.indianhealthyrecipes.com",
  "ingredients": [
    { "name": "idli rice", "quantity": "3 cups parboiled short-grain", "is_pantry_basic": false },
    { "name": "whole urad dal", "quantity": "1 cup skinned", "is_pantry_basic": false },
    { "name": "fenugreek seeds", "quantity": "1/2 tsp", "is_pantry_basic": true },
    { "name": "salt", "quantity": "1.5 tsp", "is_pantry_basic": true },
    { "name": "water", "quantity": "as needed for soaking & grinding", "is_pantry_basic": true },
    { "name": "vegetable oil", "quantity": "1 tsp for greasing plates", "is_pantry_basic": true }
  ],
  "steps": [
    { "step": 1, "instruction": "Rinse and soak idli rice separately from urad dal and fenugreek seeds for 4-6 hours.", "timer_sec": 18000 },
    { "step": 2, "instruction": "Grind urad dal with cold water until light and fluffy; grind rice separately slightly coarse.", "timer_sec": 600 },
    { "step": 3, "instruction": "Mix batters with salt and ferment covered in a warm place until doubled and airy.", "timer_sec": 28800 },
    { "step": 4, "instruction": "Spoon batter into greased idli molds and steam on medium-high without overcooking.", "timer_sec": 660 },
    { "step": 5, "instruction": "Turn off heat, rest covered briefly, then unmold gently with a wet spoon.", "timer_sec": 180 }
  ]
}
```
**Error `404 Not Found`:**
```json
{
  "detail": "Recipe 9999 not found."
}
```

---

## 6. Mode B — Fridge / Raw Ingredients Fuzzy Matching (`DAY 2` — Teammate 1)

### `POST /api/v1/recipes/match-ingredients`
Pure PostgreSQL `pg_trgm` ingredient matcher. Accepts raw English, transliterated Hindi/Marathi/Tamil/etc., or slightly misspelled ingredient names (`"kanda"`, `"pyaaz"`, `"paner"`, `"tamator"`, `"haak"`, `"rui"`).

- Resolves tokens via `match_ingredient_tokens(raw_tokens, sim_threshold)`.
- Ignores pantry basics (`is_pantry_basic = TRUE`) when counting missing ingredients.
- Returns **`immediately_cookable`** (`0` missing non-pantry items) and **`upgrade_suggestions`** (`1–2` missing non-pantry items).
- Both lists strictly sort by **`is_verified DESC, match_score DESC`**.

**Request Body — Example 1 (Hindi/Marathi/English Mixed Fridge List):**
```json
{
  "ingredients": ["kanda", "tamator", "paner", "hari mirch", "shimla mirch", "dhaniya"],
  "user_id": "device-android-001",
  "sim_threshold": 0.4,
  "max_missing": 2,
  "apply_dietary_filter": true
}
```

**Response `200 OK`:**
```json
{
  "normalized_tokens": [
    { "raw_token": "kanda", "ingredient_id": 33, "canonical_name": "onion", "is_pantry_basic": false, "similarity_score": 1.0 },
    { "raw_token": "tamator", "ingredient_id": 39, "canonical_name": "tomato", "is_pantry_basic": false, "similarity_score": 0.45 },
    { "raw_token": "paner", "ingredient_id": 60, "canonical_name": "paneer", "is_pantry_basic": false, "similarity_score": 0.62 },
    { "raw_token": "hari mirch", "ingredient_id": 40, "canonical_name": "green chili", "is_pantry_basic": false, "similarity_score": 1.0 },
    { "raw_token": "shimla mirch", "ingredient_id": 50, "canonical_name": "bell pepper", "is_pantry_basic": false, "similarity_score": 1.0 },
    { "raw_token": "dhaniya", "ingredient_id": 41, "canonical_name": "coriander leaves", "is_pantry_basic": false, "similarity_score": 1.0 }
  ],
  "unmatched_tokens": [],
  "dietary_filter_applied": true,
  "immediately_cookable": [
    {
      "id": 24,
      "title": "Jain Paneer Bhurji",
      "slug": "bhurji-jain-paneer",
      "cuisine": "North Indian",
      "prep_time_min": 8,
      "cook_time_min": 12,
      "est_cost_inr": 110,
      "swiggy_avg_cost_inr": 260,
      "diet_tags": ["eggetarian", "jain", "vegetarian"],
      "allergens": ["dairy"],
      "is_verified": true,
      "show_caution_banner": false,
      "match_score": 1.0,
      "matched_ingredients": ["paneer", "tomato", "bell pepper", "green chili", "coriander leaves"],
      "missing_ingredients": [],
      "missing_count": 0
    }
  ],
  "upgrade_suggestions": [
    {
      "id": 13,
      "title": "Kadai Paneer",
      "slug": "kadai-paneer",
      "cuisine": "North Indian",
      "prep_time_min": 15,
      "cook_time_min": 20,
      "est_cost_inr": 130,
      "swiggy_avg_cost_inr": 320,
      "diet_tags": ["eggetarian", "vegetarian"],
      "allergens": ["dairy"],
      "is_verified": true,
      "show_caution_banner": false,
      "match_score": 0.6,
      "matched_ingredients": ["paneer", "bell pepper", "onion", "tomato"],
      "missing_ingredients": ["ginger", "garlic"],
      "missing_count": 2
    },
    {
      "id": 6,
      "title": "Palak Paneer",
      "slug": "palak-paneer",
      "cuisine": "North Indian",
      "prep_time_min": 15,
      "cook_time_min": 22,
      "est_cost_inr": 120,
      "swiggy_avg_cost_inr": 310,
      "diet_tags": ["eggetarian", "vegetarian"],
      "allergens": ["dairy"],
      "is_verified": true,
      "show_caution_banner": false,
      "match_score": 0.67,
      "matched_ingredients": ["paneer", "onion", "tomato", "green chili"],
      "missing_ingredients": ["spinach", "ginger"],
      "missing_count": 2
    }
  ]
}
```

**Request Body — Example 2 (Quick Minimal Egg Fridge):**
```json
{
  "ingredients": ["anda", "pyaaz", "tamatar", "hari mirch"],
  "max_missing": 1
}
```
Matches `Egg Bhurji` (`0` missing) and `Masala Omelette` (`0` missing)!

---

## 7. Multimodal Discovery Wrappers (`DAY 2` — Teammate 2 + Teammate 1)

### `POST /api/v1/discover/dish` *(Mode A — Finished Dish Identification)*
**Content-Type:** `multipart/form-data` *(requires `python-multipart` in `backend/requirements.txt`)*  
**Form Fields:**
- `image` *(optional file, JPEG/PNG/WebP, max **`4 MB`** — enforced via `MAX_UPLOAD_BYTES` with `413 Payload Too Large`)*
- `image_url` *(optional string — public image URL; only when provided do we call SerpAPI `google_lens` / `google_reverse_image`)*
- `audio` *(optional file, WAV/OGG/M4A/WEBM, max **`4 MB`** — clipped voice note)*
- `query` *(optional string — typed dish name/description)*
- `user_id` *(optional string)*
- `lang` *(optional string, default `"en"`)*

*(At least one of `image`, `image_url`, `audio`, or `query` is required; otherwise `400 Bad Request`. Files exceeding `MAX_UPLOAD_BYTES` (`4 MB`) MUST return `413 Payload Too Large` to stay under Vercel's `4.5 MB` serverless limit.)*

> **SerpAPI Pipeline Rule (raw upload vs. public URL):**  
> Because no public Supabase Storage bucket is configured yet, Android uploads raw image bytes. For raw uploads, run **`qwen38-27b` vision + SerpAPI web search (`engine=google`)** and set `"reverse_image_used": false`. Only invoke `google_lens` / `google_reverse_image` (with `"reverse_image_used": true`) when a public `image_url` is provided.

**Example 1 — Catalog Hit (`is_verified: true`, raw upload, `200 OK`):**
```json
{
  "mode": "mode_a",
  "source": "catalog",
  "identified_dish": "Paneer Butter Masala",
  "confidence": 0.94,
  "pipeline": {
    "vision_model": "qwen38-27b",
    "serpapi_engine": "google",
    "reverse_image_used": false,
    "fallback_llm_used": false
  },
  "show_caution_banner": false,
  "caution_message": null,
  "recipe": {
    "id": 1,
    "title": "Paneer Butter Masala",
    "slug": "butter-masala-paneer",
    "is_verified": true,
    "diet_tags": ["eggetarian", "vegetarian"],
    "allergens": ["dairy", "tree_nuts"],
    "prep_time_min": 15,
    "cook_time_min": 25,
    "servings": 4
  }
}
```

**Example 2 — Unknown Dish Fallback (`is_verified: false`, `200 OK`):**
```json
{
  "mode": "mode_a",
  "source": "ai_fallback",
  "identified_dish": "Goan Mushroom Xacuti",
  "confidence": 0.81,
  "pipeline": {
    "vision_model": "qwen38-27b",
    "serpapi_engine": "google",
    "reverse_image_used": false,
    "fallback_llm_used": true,
    "dedupe_action": "inserted_new"
  },
  "show_caution_banner": true,
  "caution_message": "This recipe is an AI recreation based on model knowledge without a verified curated source. Please use caution while preparing it.",
  "recipe": {
    "id": 41,
    "title": "Goan Mushroom Xacuti",
    "slug": "goan-mushroom-xacuti",
    "is_verified": false,
    "diet_tags": [],
    "allergens": [],
    "prep_time_min": 20,
    "cook_time_min": 30,
    "servings": 4
  }
}
```

### `POST /api/v1/discover/fridge` *(Mode B — Multimodal Fridge Scan)*
**Content-Type:** `multipart/form-data` *(requires `python-multipart` in `backend/requirements.txt`)*  
**Form Fields:**
- `image` *(optional file, max **`4 MB`** — returns `413 Payload Too Large` if exceeded)*
- `audio` *(optional file, max **`4 MB`** — spoken ingredient list in any of the 10 languages)*
- `text` *(optional string — comma-separated ingredient list)*
- `user_id` *(optional string)*
- `lang` *(optional string, default `"en"`)*

**Pipeline:** `Qwen3.8-27B VL` (image) or `Saaras STT` (audio) → canonical English tokens → **MUST import and call `app.db.queries.run_mode_b_match(...)` directly** (no duplicated SQL/RPC matching logic) so the returned payload matches Section 6 identically!

**Response `200 OK`:** Same payload as `POST /api/v1/recipes/match-ingredients`, plus:
```json
{
  "mode": "mode_b",
  "input_type": "image",
  "extracted_raw_tokens": ["pyaaz", "tamatar", "paneer", "dhaniya"],
  "normalized_tokens": [],
  "unmatched_tokens": [],
  "dietary_filter_applied": true,
  "immediately_cookable": [],
  "upgrade_suggestions": []
}
```

---

## 8. Personalization & Bounded Swaps (`DAY 3` — Teammates 1 & 2)

### `POST /api/v1/recipes/{recipe_id}/personalize`
Applies **Stage 1 deterministic Postgres safety checks** first, then **Stage 2 bounded `sarvam-105b` swaps** aligned with the user's single `health_goal` and taste sliders, validating every proposed swap against `normalized_ingredients`.

**Request Body:**
```json
{
  "user_id": "device-android-002",
  "health_goal": "low_oil",
  "spice_level": 4,
  "sweetness_level": 2
}
```

**Response `200 OK` (Allowed & Patched):**
```json
{
  "recipe_id": 1,
  "title": "Paneer Butter Masala",
  "health_goal": "low_oil",
  "is_verified": true,
  "show_caution_banner": false,
  "stage1_passed": true,
  "swap_validation_passed": true,
  "tweak_summary": "Reduced butter from 2.5 tbsp to 1 tbsp and replaced fresh cream with 2 tbsp thick cashew-milk emulsion. Boosted Kashmiri chili by 1/2 tsp for spice level 4 while keeping cook times and ratios intact.",
  "modified_step_numbers": [3, 5, 6],
  "swaps": [
    { "original": "butter (2.5 tbsp)", "replacement": "butter (1 tbsp) + warm water splash", "reason": "low_oil" },
    { "original": "fresh cream (2 tbsp)", "replacement": "blended cashew-milk emulsion (2 tbsp)", "reason": "low_oil" }
  ],
  "steps": [
    { "step": 1, "instruction": "Boil chopped tomatoes, onion, ginger, garlic, and soaked cashews in water until completely soft.", "timer_sec": 600 },
    { "step": 3, "instruction": "Melt 1 tbsp butter with a splash of water on low heat and bloom Kashmiri red chili powder (2 tsp total).", "timer_sec": 45 }
  ]
}
```

**Response `403 Forbidden` (Stage 1 Hard Exclusion Blocked — LLM Never Called!):**
```json
{
  "detail": "Recipe 'Paneer Butter Masala' violates user exclusions: allergens=['dairy']. LLM personalization was blocked."
}
```

---

## 9. Translation Cache & Cooking Pre-Fetch (`DAY 3` — Teammates 1 & 2)

### `POST /api/v1/cook/prefetch`
Called when the user taps **"Start Cooking"**. Reads `(recipe_id, lang, health_goal)` from `recipe_translations` cache; on cache miss, generates via `mayura:v1` + `Bulbul TTS`, stores in Supabase, and returns the complete offline-ready bundle.

**Request Body:**
```json
{
  "recipe_id": 2,
  "lang": "hi",
  "health_goal": "none",
  "include_audio": true,
  "speaker": "default"
}
```

**Response `200 OK` (Cache Hit Example):**
```json
{
  "recipe_id": 2,
  "lang": "hi",
  "sarvam_lang_code": "hi-IN",
  "health_goal": "none",
  "cache_status": "HIT",
  "is_verified": true,
  "show_caution_banner": false,
  "translated_title": "दाल तड़का",
  "tweak_summary": null,
  "steps": [
    {
      "step": 1,
      "english_instruction": "Pressure cook rinsed toor dal with 3.5 cups water, turmeric, and salt for 4-5 whistles.",
      "instruction": "धुली हुई तूर दाल को 3.5 कप पानी, हल्दी और नमक के साथ 4-5 सीटी आने तक प्रेशर कुकर में पकाएं।",
      "timer_sec": 720,
      "audio_format": "wav",
      "audio_base64": "<base64-encoded-audio-chunk>",
      "audio_url": null
    }
  ]
}
```
> **Vercel 4.5 MB Response Guardrail:** In addition to the 4 MB upload cap, Vercel caps **response bodies at 4.5 MB**. Translate **per step** (respecting `mayura:v1`'s 1,000-char limit), parallelize external calls with `asyncio.gather`, and prefer compressed TTS audio (`mp3`/`opus`) or per-step audio URLs rather than large uncompressed inline WAV payloads.  
> **Android Offline Note:** Save `steps` and decoded audio files to local app storage immediately so mid-cook Wi-Fi drops do **not** affect step navigation, repeats, or timers.

---

## 10. Hands-Free Voice Command Routing (`DAY 4` — Teammates 1 & 2)

### `POST /api/v1/cook/voice-command`
Accepts clipped VAD audio (recorded **after** local `"Hey Anjali"` wake-word detection) plus current step context. Transcribes with **Saaras STT** and classifies intent with **Sarvam Prism** into:
- **Path 1 (`navigation` / `timer`):** Instant local action executed by Android.
- **Path 2 (`qa`):** Contextual answer generated by **Sarvam 105B** + spoken **Bulbul TTS** reply.

**Content-Type:** `multipart/form-data`  
**Form Fields:**
- `audio` *(required file — short VAD clip, WAV/OGG/M4A, `< 1 MB`)*
- `recipe_id` *(required int)*
- `current_step` *(required int, 1-indexed)*
- `lang` *(optional string, default `"hi"`)*
- `user_id` *(optional string)*

**Example 1 — Path 1 Navigation (`"Agle step pe jao"` / `"Next step"`, `200 OK`):**
```json
{
  "path": "path_1",
  "intent": "next_step",
  "transcript": "agle step pe jao",
  "confidence": 0.97,
  "timer_seconds": null,
  "answer_text": null,
  "audio_base64": null,
  "latency_ms": 210
}
```

**Example 2 — Path 1 Timer (`"5 minute ka timer lagao"`, `200 OK`):**
```json
{
  "path": "path_1",
  "intent": "set_timer",
  "transcript": "5 minute ka timer lagao",
  "confidence": 0.96,
  "timer_seconds": 300,
  "answer_text": null,
  "audio_base64": null,
  "latency_ms": 235
}
```
Supported Path 1 `intent` values: `"next_step"`, `"prev_step"`, `"repeat_step"`, `"pause"`, `"resume"`, `"set_timer"`, `"cancel_timer"`.

**Example 3 — Path 2 Contextual Q&A (`"Kya main butter ki jagah ghee daal sakta hoon?"`, `200 OK`):**
```json
{
  "path": "path_2",
  "intent": "cooking_qa",
  "transcript": "kya main butter ki jagah ghee daal sakta hoon",
  "confidence": 0.95,
  "timer_seconds": null,
  "answer_text": "हाँ, आप मक्खन की जगह उतनी ही मात्रा में देसी घी इस्तेमाल कर सकते हैं — बस आँच धीमी रखें ताकि मसाले जलें नहीं।",
  "audio_format": "wav",
  "audio_base64": "<base64-encoded-bulbul-tts>",
  "latency_ms": 1120
}
```

---

## 11. Internal Backend Contract (Teammate 1 ↔ Teammate 2)

Already available inside `backend/app/db/client.py`, `backend/app/db/constants.py`, and `backend/app/db/queries.py`:
- **`MAX_UPLOAD_BYTES`** (`constants.py`) → `4 * 1024 * 1024` (4 MB). Enforce on every `UploadFile` endpoint and raise `HTTPException(status_code=413, ...)` when exceeded.
- **`get_supabase_client()`** (`client.py`) → lazy Supabase client singleton (`SUPABASE_URL`, `SUPABASE_SERVICE_ROLE_KEY`).
- **`make_token_sorted_slug(title: str) -> str`** (`client.py`) → deterministic canonical slug (`"Paneer Butter Masala"` → `"butter-masala-paneer"`).
- **`compute_recipe_safety_metadata(ingredients)`** (`client.py`) → deterministic `(diet_tags, allergens)` rollup.
- **`run_mode_b_match(ingredients, *, user_id=None, sim_threshold=0.45, max_missing=3, max_upgrades=12, apply_dietary_filter=True)`** (`queries.py`) → shared Mode B matcher returning `normalized_tokens`, `unmatched_tokens`, `dietary_filter_applied`, `immediately_cookable`, `upgrade_suggestions` (with `user_coverage` and `matched_primary_count` for primary-ingredient relevance ranking). **Imported inside `POST /api/v1/discover/fridge`**, which also appends up to 2 `sarvam-105b` standalone fallback recipes (`ai_fallback_used`, `fallback_recipes_added`, `show_caution_banner: true`) when DB hits are sparse/unmatched.
- **`find_similar_recipe(title, *, similarity_threshold=0.75)`** (`queries.py`) → slug + title similarity dedupe check.
- **`save_fallback_recipe(title=..., ingredients=..., steps=..., ...)`** (`queries.py`) → safely persists AI-reconstructed dishes (`is_verified=False`) with dedupe and conservative `diet_tags=[]` whenever any ingredient is unmatched.
- **`DietaryViolationError` / `assert_recipe_safe_for_user(recipe, user_id)` / `filter_recipes_for_user(recipes, user_id)`** (`queries.py`) → Stage 1 deterministic Postgres safety gate (map `DietaryViolationError` to HTTP `403` before any LLM swap call runs).
- **`validate_swap_ingredients(proposed_replacements, hard_diet_tags, excluded_allergens)`** (`queries.py`) → Stage 2 post-LLM validator returning `{is_safe, violations, unverified_replacements, verified_replacements}` so swaps can never leak allergens or violate hard dietary tags.

---

## 12. Android Integration Checklist (Teammate 3)

- [ ] Point Retrofit/OkHttp base URL to Vercel URL (or `http://10.0.2.2:8000` for emulator).
- [ ] Zero API keys embedded anywhere in `/android`.
- [ ] Compress dish/fridge images (`< 500 KB` JPEG) before uploading to respect Vercel's **4.5 MB** limit.
- [ ] Show the **mandatory caution banner** on every card/screen where `is_verified === false` (`show_caution_banner === true`).
- [ ] Gate microphone activation with local **`"Hey Anjali"`** wake-word detection + tiny VAD clipper so Anjali's own TTS playback never self-triggers `/api/v1/cook/voice-command`.
- [ ] Cache `/api/v1/cook/prefetch` steps and audio locally on **"Start Cooking"** so navigation, repeats, and countdown timers work in airplane mode.
