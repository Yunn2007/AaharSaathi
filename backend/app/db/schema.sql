-- AaharSaathi — Supabase PostgreSQL Schema
-- Teammate 1 (Backend & DB)
-- Safe to re-run (uses IF NOT EXISTS where supported).

-- 1. Enable trigram fuzzy matching extension
CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- 2. Normalized Ingredients (Source of truth for fuzzy matching + diet/allergen safety)
CREATE TABLE IF NOT EXISTS normalized_ingredients (
    id BIGSERIAL PRIMARY KEY,
    canonical_name TEXT NOT NULL UNIQUE,
    aliases TEXT[] NOT NULL DEFAULT '{}',
    is_pantry_basic BOOLEAN NOT NULL DEFAULT FALSE,
    is_veg BOOLEAN NOT NULL DEFAULT TRUE,
    is_vegan BOOLEAN NOT NULL DEFAULT FALSE,
    is_jain BOOLEAN NOT NULL DEFAULT FALSE,
    is_eggetarian BOOLEAN NOT NULL DEFAULT TRUE,
    allergens TEXT[] NOT NULL DEFAULT '{}',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_norm_ing_canonical_trgm
    ON normalized_ingredients USING GIN (canonical_name gin_trgm_ops);

CREATE INDEX IF NOT EXISTS idx_norm_ing_aliases_gin
    ON normalized_ingredients USING GIN (aliases);

-- 3. Canonical English Recipe Catalog
CREATE TABLE IF NOT EXISTS recipes (
    id BIGSERIAL PRIMARY KEY,
    title TEXT NOT NULL,
    slug TEXT NOT NULL UNIQUE,
    cuisine TEXT NOT NULL DEFAULT 'Indian',
    prep_time_min INTEGER NOT NULL DEFAULT 0 CHECK (prep_time_min >= 0),
    cook_time_min INTEGER NOT NULL DEFAULT 0 CHECK (cook_time_min >= 0),
    servings INTEGER NOT NULL DEFAULT 2 CHECK (servings > 0),
    est_cost_inr NUMERIC(8, 2),
    swiggy_avg_cost_inr NUMERIC(8, 2),
    ingredient_ids BIGINT[] NOT NULL DEFAULT '{}',
    ingredients_json JSONB NOT NULL DEFAULT '[]'::jsonb,
    steps_json JSONB NOT NULL DEFAULT '[]'::jsonb,
    diet_tags TEXT[] NOT NULL DEFAULT '{}',
    allergens TEXT[] NOT NULL DEFAULT '{}',
    is_verified BOOLEAN NOT NULL DEFAULT FALSE,
    source_url TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- Trigram index on title supports Mode A near-duplicate pre-check (> 0.75)
CREATE INDEX IF NOT EXISTS idx_recipes_title_trgm
    ON recipes USING GIN (title gin_trgm_ops);

CREATE INDEX IF NOT EXISTS idx_recipes_ingredient_ids_gin
    ON recipes USING GIN (ingredient_ids);

CREATE INDEX IF NOT EXISTS idx_recipes_diet_tags_gin
    ON recipes USING GIN (diet_tags);

CREATE INDEX IF NOT EXISTS idx_recipes_allergens_gin
    ON recipes USING GIN (allergens);

CREATE INDEX IF NOT EXISTS idx_recipes_is_verified
    ON recipes (is_verified DESC);

-- 4. User Preference Profiles (Stage 1 deterministic filter inputs)
CREATE TABLE IF NOT EXISTS user_profiles (
    user_id TEXT PRIMARY KEY,
    hard_diet_tags TEXT[] NOT NULL DEFAULT '{}',
    excluded_allergens TEXT[] NOT NULL DEFAULT '{}',
    health_goal TEXT NOT NULL DEFAULT 'none'
        CHECK (health_goal IN ('none', 'high_protein', 'low_oil', 'diabetic_friendly', 'low_calorie')),
    spice_level SMALLINT NOT NULL DEFAULT 3 CHECK (spice_level BETWEEN 1 AND 5),
    sweetness_level SMALLINT NOT NULL DEFAULT 3 CHECK (sweetness_level BETWEEN 1 AND 5),
    preferred_lang TEXT NOT NULL DEFAULT 'hi',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE OR REPLACE FUNCTION set_updated_at()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    NEW.updated_at = NOW();
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_user_profiles_updated_at ON user_profiles;
CREATE TRIGGER trg_user_profiles_updated_at
    BEFORE UPDATE ON user_profiles
    FOR EACH ROW
    EXECUTE FUNCTION set_updated_at();

-- 5. Translation & Personalized Variant Cache
CREATE TABLE IF NOT EXISTS recipe_translations (
    id BIGSERIAL PRIMARY KEY,
    recipe_id BIGINT NOT NULL REFERENCES recipes(id) ON DELETE CASCADE,
    lang TEXT NOT NULL,
    health_goal TEXT NOT NULL DEFAULT 'none'
        CHECK (health_goal IN ('none', 'high_protein', 'low_oil', 'diabetic_friendly', 'low_calorie')),
    translated_title TEXT NOT NULL,
    translated_steps JSONB NOT NULL DEFAULT '[]'::jsonb,
    tweak_summary TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_recipe_translations_key UNIQUE (recipe_id, lang, health_goal)
);

-- 6. Mode B Fuzzy Ingredient Token Matcher (pure pg_trgm)
-- Resolves raw English/transliterated tokens (e.g., 'kanda', 'pyaaz', 'panir')
-- to the best matching canonical ingredient row.
CREATE OR REPLACE FUNCTION match_ingredient_tokens(
    raw_tokens TEXT[],
    sim_threshold REAL DEFAULT 0.4
)
RETURNS TABLE (
    raw_token TEXT,
    ingredient_id BIGINT,
    canonical_name TEXT,
    is_pantry_basic BOOLEAN,
    similarity_score REAL
)
LANGUAGE sql
STABLE
AS $$
    WITH cleaned_tokens AS (
        SELECT DISTINCT LOWER(BTRIM(tok)) AS tok
        FROM unnest(raw_tokens) AS tok
        WHERE tok IS NOT NULL AND BTRIM(tok) <> ''
    ),
    scored AS (
        SELECT
            ct.tok,
            ni.id AS ingredient_id,
            ni.canonical_name,
            ni.is_pantry_basic,
            CASE
                WHEN LOWER(ni.canonical_name) = ct.tok THEN 1.0::real
                WHEN EXISTS (
                    SELECT 1
                    FROM unnest(ni.aliases) AS a
                    WHERE LOWER(BTRIM(a)) = ct.tok
                ) THEN 1.0::real
                ELSE GREATEST(
                    similarity(LOWER(ni.canonical_name), ct.tok),
                    COALESCE(
                        (
                            SELECT MAX(similarity(LOWER(BTRIM(a)), ct.tok))
                            FROM unnest(ni.aliases) AS a
                        ),
                        0.0::real
                    )
                )
            END AS score
        FROM cleaned_tokens ct
        CROSS JOIN normalized_ingredients ni
    )
    SELECT DISTINCT ON (s.tok)
        s.tok AS raw_token,
        s.ingredient_id,
        s.canonical_name,
        s.is_pantry_basic,
        s.score AS similarity_score
    FROM scored s
    WHERE s.score >= sim_threshold
    ORDER BY s.tok, s.score DESC, s.ingredient_id ASC;
$$;

-- 7. Row Level Security & Backend (service_role) Grants
-- All client traffic goes through FastAPI; block direct anon/public access
-- and grant full privileges strictly to service_role.
ALTER TABLE normalized_ingredients ENABLE ROW LEVEL SECURITY;
ALTER TABLE recipes ENABLE ROW LEVEL SECURITY;
ALTER TABLE user_profiles ENABLE ROW LEVEL SECURITY;
ALTER TABLE recipe_translations ENABLE ROW LEVEL SECURITY;

GRANT USAGE ON SCHEMA public TO service_role;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO service_role;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO service_role;
GRANT EXECUTE ON FUNCTION match_ingredient_tokens(TEXT[], REAL) TO service_role;

-- 8. Additional Performance Indexes (Day 4 perf(db))
-- Speeds up Mode B pantry filtering, dietary/swap checks, regional browsing,
-- verified-first catalog queries, and language cache warmup.
CREATE INDEX IF NOT EXISTS idx_norm_ing_is_pantry_basic
    ON normalized_ingredients (is_pantry_basic);

CREATE INDEX IF NOT EXISTS idx_norm_ing_diet_flags
    ON normalized_ingredients (is_veg, is_vegan, is_jain, is_eggetarian);

CREATE INDEX IF NOT EXISTS idx_recipes_cuisine_lower
    ON recipes (LOWER(cuisine));

CREATE INDEX IF NOT EXISTS idx_recipes_verified_created
    ON recipes (is_verified DESC, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_recipe_translations_lang_goal
    ON recipe_translations (lang, health_goal);

CREATE INDEX IF NOT EXISTS idx_user_profiles_preferred_lang
    ON user_profiles (preferred_lang);
