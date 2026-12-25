package org.aaharsaathi.android;

import android.content.SharedPreferences;
import android.os.Bundle;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

final class Preferences {
    private static final String DIETS = "hard_diet_tags";
    private static final String ALLERGENS = "excluded_allergens";
    private static final String GOAL = "health_goal";
    private static final String SPICE = "spice_level";
    private static final String SWEETNESS = "sweetness_level";
    private static final String LANGUAGE = "preferred_lang";

    static final String ONBOARDED = "onboarding_complete";

    final Set<String> diets;
    final Set<String> allergens;
    final String goal;
    final int spice;
    final int sweetness;
    final String language;

    Preferences(Set<String> diets, Set<String> allergens, String goal, int spice,
                int sweetness, String language) {
        this.diets = diets;
        this.allergens = allergens;
        this.goal = goal;
        this.spice = spice;
        this.sweetness = sweetness;
        this.language = language;
    }

    static Preferences load(SharedPreferences store) {
        return new Preferences(
            store.getStringSet(DIETS, Collections.emptySet()),
            store.getStringSet(ALLERGENS, Collections.emptySet()),
            store.getString(GOAL, "none"),
            store.getInt(SPICE, 3),
            store.getInt(SWEETNESS, 3),
            store.getString(LANGUAGE, "hi")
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
            .putBoolean(ONBOARDED, true)
            .apply();
    }

    Bundle toBundle() {
        Bundle bundle = new Bundle();
        bundle.putStringArrayList(DIETS, new ArrayList<>(diets));
        bundle.putStringArrayList(ALLERGENS, new ArrayList<>(allergens));
        bundle.putString(GOAL, goal);
        bundle.putInt(SPICE, spice);
        bundle.putInt(SWEETNESS, sweetness);
        bundle.putString(LANGUAGE, language);
        return bundle;
    }

    static Preferences fromBundle(Bundle bundle) {
        return new Preferences(
            new HashSet<>(bundle.getStringArrayList(DIETS)),
            new HashSet<>(bundle.getStringArrayList(ALLERGENS)),
            bundle.getString(GOAL),
            bundle.getInt(SPICE),
            bundle.getInt(SWEETNESS),
            bundle.getString(LANGUAGE)
        );
    }
}
