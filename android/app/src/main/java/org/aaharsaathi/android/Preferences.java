package org.aaharsaathi.android;

import android.content.SharedPreferences;
import android.os.Bundle;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class Preferences {
    private static final String DIETS = "hard_diet_tags";
    private static final String ALLERGENS = "excluded_allergens";
    private static final String GOAL = "health_goal";
    private static final String SPICE = "spice_level";
    private static final String SWEETNESS = "sweetness_level";
    private static final String LANGUAGE = "preferred_lang";
    private static final String PROTEIN_TARGET = "protein_target_grams";
    static final int DEFAULT_PROTEIN_TARGET = 35;

    static final String ONBOARDED = "onboarding_complete";
    static final String STORE = "cooking_preferences";
    private static final String USER_ID = "device_user_id";
    private static final String REVISION = "preferences_revision";
    private static final String SYNCED = "preferences_synced:" + BuildConfig.API_BASE_URL;

    final Set<String> diets;
    final Set<String> allergens;
    final String goal;
    final int spice;
    final int sweetness;
    final String language;
    final int proteinTargetGrams;

    Preferences(Set<String> diets, Set<String> allergens, String goal, int spice,
                int sweetness, String language) {
        this(diets, allergens, goal, spice, sweetness, language, DEFAULT_PROTEIN_TARGET);
    }

    Preferences(Set<String> diets, Set<String> allergens, String goal, int spice,
                int sweetness, String language, int proteinTargetGrams) {
        this.diets = diets;
        this.allergens = allergens;
        this.goal = goal;
        this.spice = spice;
        this.sweetness = sweetness;
        this.language = language;
        this.proteinTargetGrams = proteinTargetGrams;
    }

    static Preferences load(SharedPreferences store) {
        return new Preferences(
            store.getStringSet(DIETS, Collections.emptySet()),
            store.getStringSet(ALLERGENS, Collections.emptySet()),
            store.getString(GOAL, "none"),
            store.getInt(SPICE, 3),
            store.getInt(SWEETNESS, 3),
            store.getString(LANGUAGE, "hi"),
            store.getInt(PROTEIN_TARGET, DEFAULT_PROTEIN_TARGET)
        );
    }

    void save(SharedPreferences store) {
        store.edit()
            .putStringSet(DIETS, diets)
            .putStringSet(ALLERGENS, allergens)
            .putString(GOAL, goal)
            .putInt(SPICE, spice)
            .putInt(SWEETNESS, sweetness)
            .putString(LANGUAGE, language)
            .putInt(PROTEIN_TARGET, proteinTargetGrams)
            .putString(REVISION, UUID.randomUUID().toString())
            .putBoolean(ONBOARDED, true)
            .apply();
    }

    // All callers run on the shared API worker so older writes cannot finish after newer writes.
    static String sync(ApiClient api, SharedPreferences store) throws IOException, JSONException {
        String userId = store.getString(USER_ID, "");
        if (userId.isEmpty()) {
            userId = "android-" + UUID.randomUUID();
            store.edit().putString(USER_ID, userId).apply();
        }
        String revision = store.getString(REVISION, "initial");
        if (!revision.equals(store.getString(SYNCED, ""))) {
            Preferences current = load(store);
            api.savePreferences(new JSONObject()
                .put("user_id", userId)
                .put(DIETS, new JSONArray(current.diets))
                .put(ALLERGENS, new JSONArray(current.allergens))
                .put(GOAL, current.goal)
                .put(SPICE, current.spice)
                .put(SWEETNESS, current.sweetness)
                .put(LANGUAGE, current.language));
            store.edit().putString(SYNCED, revision).apply();
        }
        return userId;
    }

    Bundle toBundle() {
        Bundle bundle = new Bundle();
        bundle.putStringArrayList(DIETS, new ArrayList<>(diets));
        bundle.putStringArrayList(ALLERGENS, new ArrayList<>(allergens));
        bundle.putString(GOAL, goal);
        bundle.putInt(SPICE, spice);
        bundle.putInt(SWEETNESS, sweetness);
        bundle.putString(LANGUAGE, language);
        bundle.putInt(PROTEIN_TARGET, proteinTargetGrams);
        return bundle;
    }

    static Preferences fromBundle(Bundle bundle) {
        return new Preferences(
            new HashSet<>(bundle.getStringArrayList(DIETS)),
            new HashSet<>(bundle.getStringArrayList(ALLERGENS)),
            bundle.getString(GOAL),
            bundle.getInt(SPICE),
            bundle.getInt(SWEETNESS),
            bundle.getString(LANGUAGE),
            bundle.getInt(PROTEIN_TARGET, DEFAULT_PROTEIN_TARGET)
        );
    }
}
