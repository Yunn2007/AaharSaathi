package org.aaharsaathi.android;

import android.util.Base64;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

record CookingBundle(JSONObject recipe, String[] audioPaths) {
    static CookingBundle download(JSONObject original, JSONObject payload, File cache)
            throws IOException, JSONException {
        if (payload.getLong("recipe_id") != original.getLong("id")) {
            throw new JSONException("Cooking bundle is for a different recipe.");
        }
        JSONArray originalSteps = original.getJSONArray("steps");
        JSONArray downloadedSteps = payload.getJSONArray("steps");
        int count = originalSteps.length();
        if (count == 0 || downloadedSteps.length() != count) {
            throw new JSONException("Cooking bundle is missing steps.");
        }
        JSONObject recipe = new JSONObject(original.toString());
        recipe.put("title", payload.optString("translated_title", original.getString("title")));
        recipe.put("show_caution_banner", RecipePayload.caution(original) || RecipePayload.caution(payload));
        JSONArray translated = new JSONArray();
        String[] clips = new String[count];
        boolean complete = false;
        try {
            for (int i = 0; i < count; i++) {
                JSONObject originalStep = originalSteps.getJSONObject(i);
                JSONObject step = downloadedSteps.getJSONObject(i);
                if (originalStep.optInt("step", i + 1) != step.optInt("step", i + 1)
                    || !originalStep.optString("instruction").equals(step.optString("english_instruction"))) {
                    throw new JSONException("Cooking bundle steps do not match this recipe.");
                }
                translated.put(new JSONObject()
                    .put("step", originalStep.optInt("step", i + 1))
                    .put("instruction", step.getString("instruction"))
                    .put("timer_sec", originalStep.optInt("timer_sec")));
                if (!step.isNull("audio_base64") && !step.getString("audio_base64").isEmpty()) {
                    File clip = File.createTempFile("aahar-step-", ".mp3", cache);
                    clips[i] = clip.getAbsolutePath();
                    try (var output = new FileOutputStream(clip)) {
                        output.write(Base64.decode(step.getString("audio_base64"), Base64.DEFAULT));
                    }
                }
            }
            recipe.put("steps", translated);
            complete = true;
            return new CookingBundle(recipe, clips);
        } finally {
            if (!complete) {
                discard(clips);
            }
        }
    }

    static void discard(String[] clips) {
        if (clips != null) {
            for (String path : clips) {
                if (path != null) {
                    new File(path).delete();
                }
            }
        }
    }
}
