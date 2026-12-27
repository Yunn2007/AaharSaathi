package org.aaharsaathi.android;

import java.util.ArrayList;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class RecipePayload {
    private RecipePayload() {}

    static boolean caution(JSONObject recipe) {
        return !recipe.optBoolean("is_verified") || recipe.optBoolean("show_caution_banner");
    }

    static boolean blocked(JSONObject recipe) {
        JSONObject safety = recipe.optJSONObject("safety_status");
        return safety != null && !safety.optBoolean("is_safe");
    }

    static int minutes(JSONObject recipe) {
        return recipe.optInt("prep_time_min") + recipe.optInt("cook_time_min");
    }

    static int photo(JSONObject recipe) {
        return switch (recipe.optString("title").toLowerCase(java.util.Locale.ROOT)) {
            case "kanda poha" -> R.drawable.kanda_poha;
            case "moong dal khichdi" -> R.drawable.moong_dal_khichdi;
            default -> 0;
        };
    }

    static String items(JSONArray values) {
        List<String> items = new ArrayList<>();
        if (values != null) {
            for (int i = 0; i < values.length(); i++) {
                String value = values.optString(i, "").trim();
                if (!value.isEmpty()) {
                    items.add(value);
                }
            }
        }
        return String.join(", ", items);
    }

    static PreviewCatalog.Recipe detail(JSONObject recipe) throws JSONException {
        JSONArray ingredients = recipe.getJSONArray("ingredients");
        JSONArray steps = recipe.getJSONArray("steps");
        String[] lines = new String[ingredients.length()];
        for (int i = 0; i < lines.length; i++) {
            JSONObject ingredient = ingredients.getJSONObject(i);
            String quantity = ingredient.optString("quantity", "").trim();
            lines[i] = quantity.isEmpty() ? ingredient.getString("name")
                : ingredient.getString("name") + " · " + quantity;
        }
        PreviewCatalog.Step[] directions = new PreviewCatalog.Step[steps.length()];
        for (int i = 0; i < directions.length; i++) {
            JSONObject step = steps.getJSONObject(i);
            directions[i] = new PreviewCatalog.Step("", step.getString("instruction"),
                Math.max(0, step.optInt("timer_sec")));
        }
        return new PreviewCatalog.Recipe(recipe.getString("title"), lines, directions,
            !caution(recipe), null, null);
    }
}
