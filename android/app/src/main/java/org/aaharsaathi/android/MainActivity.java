package org.aaharsaathi.android;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.ArrayList;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

public final class MainActivity extends AppActivity {
    private static final String DRAFT = "preference_draft";

    private static final String[] DIET_CODES = {"vegetarian", "vegan", "jain", "eggetarian"};
    private static final String[] DIET_LABELS = {"Vegetarian", "Vegan", "Jain", "Eggetarian"};
    private static final String[] ALLERGEN_CODES = {"peanuts", "tree_nuts", "dairy", "gluten", "soy", "eggs", "fish", "shellfish", "sesame"};
    private static final String[] ALLERGEN_LABELS = {"Peanuts", "Tree nuts", "Dairy", "Gluten", "Soy", "Eggs", "Fish", "Shellfish", "Sesame"};
    private static final String[] GOAL_CODES = {"none", "high_protein", "low_oil", "diabetic_friendly", "low_calorie"};
    private static final String[] GOAL_LABELS = {"No specific goal", "High protein", "Low oil",
        "Diabetic friendly", "Low calorie"};
    private static final String[] LANGUAGE_CODES = {"hi", "en", "bn", "gu", "kn", "ml", "mr", "or", "pa", "ta", "te"};
    private static final String[] LANGUAGE_LABELS = {"Hindi", "English (India)", "Bengali", "Gujarati", "Kannada",
        "Malayalam", "Marathi", "Odia", "Punjabi", "Tamil", "Telugu"};

    private final ApiClient api = new ApiClient(BuildConfig.API_BASE_URL);
    private SharedPreferences store;
    private Map<String, CheckBox> diets;
    private Map<String, CheckBox> allergens;
    private Spinner goal;
    private SeekBar spice;
    private SeekBar sweetness;
    private Spinner language;
    private boolean editing;
    private boolean showingSettings;
    private OnBackInvokedCallback secondaryBack;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = getSharedPreferences(Preferences.STORE, MODE_PRIVATE);
        Bundle draft = state == null ? null : state.getBundle(DRAFT);
        if (draft != null) {
            showPreferences(Preferences.fromBundle(draft));
        } else if (state != null && state.getBoolean("settings")) {
            showSettings();
        } else if (store.getBoolean(Preferences.ONBOARDED, false)) {
            showHome();
        } else {
            showPreferences(Preferences.load(store));
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (editing) {
            state.putBundle(DRAFT, readForm().toBundle());
        }
        state.putBoolean("settings", showingSettings);
    }

    private void showPreferences(Preferences initial) {
        boolean onboarded = store.getBoolean(Preferences.ONBOARDED, false);
        editing = true;
        showingSettings = false;
        registerSecondaryBack(onboarded);
        LinearLayout content = page(R.string.onboarding_title, onboarded ? this::showSettings : null);
        content.addView(text(getString(R.string.onboarding_intro), BODY));

        LinearLayout dietCard = group(content, R.string.diet);
        diets = checkboxes(dietCard, DIET_CODES, DIET_LABELS, initial.diets);
        LinearLayout allergyCard = group(content, R.string.allergens);
        allergens = checkboxes(allergyCard, ALLERGEN_CODES, ALLERGEN_LABELS, initial.allergens);
        goal = picker(group(content, R.string.health_goal), R.string.health_goal, GOAL_LABELS,
            indexOf(GOAL_CODES, initial.goal));
        spice = slider(group(content, R.string.spice), R.string.spice, initial.spice);
        sweetness = slider(group(content, R.string.sweetness), R.string.sweetness, initial.sweetness);
        language = picker(group(content, R.string.language), R.string.language, LANGUAGE_LABELS,
            indexOf(LANGUAGE_CODES, initial.language));

        Button save = addButton(actionArea(), R.string.save, true);
        save.setOnClickListener(view -> {
            Preferences preferences = readForm();
            preferences.save(store);
            if (onboarded) {
                showSettings();
                syncProfile();
            } else {
                showHome();
            }
        });
    }

    private Preferences readForm() {
        return new Preferences(
            selected(diets), selected(allergens), GOAL_CODES[goal.getSelectedItemPosition()],
            spice.getProgress() + 1, sweetness.getProgress() + 1,
            LANGUAGE_CODES[language.getSelectedItemPosition()]
        );
    }

    private void showHome() {
        editing = false;
        showingSettings = false;
        registerSecondaryBack(false);
        Preferences preferences = Preferences.load(store);
        String languageName = LANGUAGE_LABELS[indexOf(LANGUAGE_CODES, preferences.language)];
        LinearLayout content = homePage(languageName, preferences.language, () -> chooseLanguage(preferences));
        kitchenHero(content, () -> openDiscovery(true));
        actionPair(content,
            choice(R.string.scan_dish, R.string.scan_dish_note, R.drawable.ic_dish, R.color.app_primary_container,
                () -> openDiscovery(false, DiscoveryActivity.TAKE_PHOTO)),
            choice(R.string.scan_fridge, R.string.scan_fridge_note, R.drawable.ic_fridge, R.color.app_clay,
                () -> openDiscovery(true, DiscoveryActivity.TAKE_PHOTO)));
        Button voice = choice(R.string.hey_anjali, R.string.voice_discovery_note, R.drawable.ic_mic, R.color.app_panel,
            () -> openDiscovery(true, DiscoveryActivity.VOICE_PICKER));
        LinearLayout.LayoutParams voiceSpace = new LinearLayout.LayoutParams(-1, -2);
        voiceSpace.topMargin = dp(10);
        content.addView(voice, voiceSpace);

        List<String> labels = new ArrayList<>();
        for (int i = 0; i < DIET_CODES.length; i++) {
            if (preferences.diets.contains(DIET_CODES[i])) {
                labels.add(DIET_LABELS[i]);
            }
        }
        if (!"none".equals(preferences.goal)) {
            labels.add(GOAL_LABELS[indexOf(GOAL_CODES, preferences.goal)]);
        }
        Button preferencesButton = button(labels.isEmpty() ? getString(R.string.edit) : String.join(" · ", labels), false);
        preferencesButton.setOnClickListener(view -> showPreferences(preferences));
        leadingIcon(preferencesButton, R.drawable.ic_settings);
        LinearLayout.LayoutParams preferencesSpace = new LinearLayout.LayoutParams(-2, -2);
        preferencesSpace.topMargin = dp(12);
        content.addView(preferencesButton, preferencesSpace);
        LinearLayout ideas = group(content, R.string.recipe_ideas);
        loadIdeas(ideas);
        navigation(actionArea(), new int[]{R.string.home, R.string.discover, R.string.cook, R.string.profile},
            new int[]{R.drawable.ic_home, R.drawable.ic_search, R.drawable.ic_dish, R.drawable.ic_profile},
            0, new Runnable[]{() -> screen.smoothScrollTo(0, 0), () -> openDiscovery(true),
                () -> openLastRecipe(ideas), this::showSettings});
    }

    private void openLastRecipe(LinearLayout ideas) {
        long id = store.getLong(DiscoveryActivity.LAST_RECIPE, 0);
        if (id > 0) {
            openRecipe(id);
        } else {
            screen.smoothScrollTo(0, ideas.getTop());
        }
    }

    private void chooseLanguage(Preferences preferences) {
        new AlertDialog.Builder(this).setTitle(R.string.language)
            .setSingleChoiceItems(LANGUAGE_LABELS, indexOf(LANGUAGE_CODES, preferences.language), (dialog, item) -> {
                new Preferences(preferences.diets, preferences.allergens, preferences.goal, preferences.spice,
                    preferences.sweetness, LANGUAGE_CODES[item]).save(store);
                dialog.dismiss();
                showHome();
            }).setNegativeButton(android.R.string.cancel, null).show();
    }

    private void loadIdeas(LinearLayout parent) {
        ScrollView origin = screen;
        parent.addView(text(getString(R.string.loading_recipes), LABEL));
        ApiClient.WORKER.execute(() -> {
            List<JSONObject> recipes = new ArrayList<>();
            boolean fixture = false;
            try {
                String userId = Preferences.sync(api, store);
                fixture = "local-fixture".equals(api.health().optString("environment"));
                try {
                    JSONArray matches = api.browse(userId, 100, true).getJSONArray("results");
                    for (int i = 0; i < matches.length(); i++) {
                        recipes.add(matches.getJSONObject(i));
                    }
                } catch (ApiClient.HttpError error) {
                    if (error.status != 422) {
                        throw error;
                    }
                    // Fallback for older backends that required non-empty 'q'.
                    for (String name : new String[]{"Kanda Poha", "Moong Dal Khichdi"}) {
                        JSONArray matches = api.search(name, userId, 4, true).getJSONArray("results");
                        for (int i = 0; i < matches.length(); i++) {
                            JSONObject recipe = matches.getJSONObject(i);
                            if (name.equalsIgnoreCase(recipe.getString("title"))) {
                                recipes.add(recipe);
                                break;
                            }
                        }
                    }
                }
                boolean local = fixture;
                runOnUiThread(() -> displayIdeas(parent, origin, recipes, local));
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (!isDestroyed() && screen == origin) {
                        parent.removeViews(1, parent.getChildCount() - 1);
                        parent.addView(text(getString(apiError(error)), LABEL));
                        addButton(parent, R.string.retry).setOnClickListener(view -> showHome());
                        addButton(parent, R.string.offline_preview).setOnClickListener(view -> openRecipe(0));
                    }
                });
            }
        });
    }

    private void displayIdeas(LinearLayout parent, ScrollView origin, List<JSONObject> recipes, boolean fixture) {
        if (isDestroyed() || screen != origin) {
            return;
        }
        parent.removeViews(1, parent.getChildCount() - 1);
        if (fixture) {
            parent.addView(text(getString(R.string.local_catalog), LABEL));
        }
        if (recipes.isEmpty()) {
            parent.addView(text(getString(R.string.no_recipe_ideas), BODY));
        }
        boolean columns = getResources().getConfiguration().screenWidthDp >= 360
            && getResources().getConfiguration().fontScale <= 1.25f;
        int perRow = columns ? 2 : 1;
        for (int i = 0; i < recipes.size(); i += perRow) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rowSpace = new LinearLayout.LayoutParams(-1, -2);
            rowSpace.topMargin = dp(i == 0 ? 6 : 12);
            parent.addView(row, rowSpace);

            for (int col = 0; col < perRow; col++) {
                int idx = i + col;
                LinearLayout.LayoutParams space = new LinearLayout.LayoutParams(0, -2, 1);
                if (col > 0) {
                    space.setMarginStart(dp(12));
                }
                if (idx >= recipes.size()) {
                    row.addView(new View(this), space);
                    continue;
                }
                JSONObject recipe = recipes.get(idx);
                LinearLayout slot = new LinearLayout(this);
                slot.setOrientation(LinearLayout.VERTICAL);
                row.addView(slot, space);
                makeRecipeTile(slot, () -> openRecipe(recipe.optLong("id")));
                int photo = RecipePayload.photo(recipe);
                String imageUrl = recipe.optString("image_url", "");
                int photoHeight = columns ? 132 : Math.max(112, Math.min(232,
                    Math.round((getResources().getConfiguration().screenWidthDp - 40) / 1.85f)));
                remoteFoodPhoto(slot, imageUrl, photo, photoHeight, columns ? 0 : 8);
                String title = recipe.optString("title");
                boolean caution = RecipePayload.caution(recipe);
                String cuisine = recipe.optString("cuisine", "").trim();
                String badge = getString(caution ? R.string.unverified_title : R.string.verified_recipe);
                if (!cuisine.isEmpty()) {
                    badge = cuisine + " · " + badge;
                }
                TextView source = text(badge, 12);
                source.setTextColor(getColor(caution ? R.color.app_on_warning : R.color.app_primary));
                source.setPaddingRelative(dp(4), dp(8), dp(4), 0);
                slot.addView(source);
                TextView name = text(title, 17);
                name.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
                name.setPaddingRelative(dp(4), dp(2), dp(4), dp(4));
                slot.addView(name);
                String meta = getString(R.string.recipe_minutes, RecipePayload.minutes(recipe));
                if (!recipe.isNull("est_cost_inr")) {
                    meta += getString(R.string.recipe_cost, recipe.optDouble("est_cost_inr"));
                }
                TextView details = text(meta, LABEL);
                details.setTextColor(getColor(R.color.app_secondary));
                details.setPaddingRelative(dp(4), 0, dp(4), 0);
                slot.addView(details);
            }
        }
    }

    private void showSettings() {
        editing = false;
        showingSettings = true;
        registerSecondaryBack(true);
        Preferences preferences = Preferences.load(store);
        LinearLayout content = page(R.string.settings, this::showHome);
        LinearLayout settings = group(content, R.string.onboarding_title);
        String languageName = LANGUAGE_LABELS[indexOf(LANGUAGE_CODES, preferences.language)];
        settings.addView(text(getString(R.string.saved_body, languageName), BODY));
        addButton(settings, R.string.edit).setOnClickListener(view -> showPreferences(preferences));

        LinearLayout connection = group(content, R.string.backend_connection);
        TextView status = text("", LABEL);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        Button check = addButton(connection, R.string.check_connection);
        connection.addView(status);
        check.setOnClickListener(view -> checkBackend(screen, check, status));
    }

    private void registerSecondaryBack(boolean enabled) {
        if (Build.VERSION.SDK_INT >= 33) {
            if (enabled && secondaryBack == null) {
                secondaryBack = this::goBack;
                getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, secondaryBack
                );
            } else if (!enabled && secondaryBack != null) {
                getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(secondaryBack);
                secondaryBack = null;
            }
        }
    }

    private void goBack() {
        if (showingSettings) {
            showHome();
        } else {
            showSettings();
        }
    }

    @Override
    @SuppressLint("GestureBackNavigation") // Android 13+ uses the dispatcher above.
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (showingSettings || (editing && store.getBoolean(Preferences.ONBOARDED, false))) {
            goBack();
        } else {
            super.onBackPressed();
        }
    }

    private void openDiscovery(boolean ingredients) {
        openDiscovery(ingredients, 0);
    }

    private void openDiscovery(boolean ingredients, int action) {
        Intent intent = new Intent(this, DiscoveryActivity.class);
        intent.putExtra(DiscoveryActivity.EXTRA_INGREDIENT_MODE, ingredients);
        intent.putExtra(DiscoveryActivity.EXTRA_INPUT_ACTION, action);
        startActivity(intent);
    }

    private void openRecipe(long id) {
        Intent intent = new Intent(this, DiscoveryActivity.class);
        intent.putExtra(DiscoveryActivity.EXTRA_RECIPE_ID, id);
        startActivity(intent);
    }

    private void syncProfile() {
        ApiClient.WORKER.execute(() -> {
            try {
                Preferences.sync(api, store);
            } catch (Exception ignored) {
                // The next request retries the locally saved revision.
            }
        });
    }

    private void checkBackend(ScrollView currentScreen, Button check, TextView status) {
        check.setEnabled(false);
        status.setText(R.string.checking);
        ApiClient.WORKER.execute(() -> {
            int message = R.string.connection_failed;
            try {
                if ("ok".equals(api.health().optString("status"))) {
                    api.preferences(Preferences.sync(api, store));
                    message = R.string.connected;
                }
            } catch (Exception error) {
                message = apiError(error);
            }
            int result = message;
            runOnUiThread(() -> {
                if (!isDestroyed() && screen == currentScreen) {
                    status.setText(result);
                    check.setEnabled(true);
                }
            });
        });
    }

    private Map<String, CheckBox> checkboxes(LinearLayout card, String[] codes, String[] labels,
                                            Set<String> selected) {
        Map<String, CheckBox> options = new LinkedHashMap<>();
        for (int i = 0; i < codes.length; i++) {
            CheckBox box = new CheckBox(this);
            box.setText(labels[i]);
            box.setMinHeight(dp(48));
            box.setChecked(selected.contains(codes[i]));
            card.addView(box);
            options.put(codes[i], box);
        }
        return options;
    }

    private static Set<String> selected(Map<String, CheckBox> options) {
        Set<String> checked = new HashSet<>();
        options.forEach((code, box) -> {
            if (box.isChecked()) {
                checked.add(code);
            }
        });
        return checked;
    }

    private Spinner picker(LinearLayout card, int label, String[] labels, int selection) {
        Spinner picker = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        picker.setAdapter(adapter);
        picker.setSelection(selection);
        picker.setContentDescription(getString(label));
        picker.setMinimumHeight(dp(48));
        card.addView(picker);
        return picker;
    }

    private SeekBar slider(LinearLayout card, int title, int value) {
        String name = getString(title);
        TextView label = text(getString(R.string.taste_level, name, value), LABEL);
        card.addView(label);
        SeekBar slider = new SeekBar(this);
        slider.setMax(4);
        slider.setProgress(value - 1);
        slider.setContentDescription(name);
        slider.setMinimumHeight(dp(48));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                label.setText(getString(R.string.taste_level, name, progress + 1));
            }

            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });
        card.addView(slider, new LinearLayout.LayoutParams(-1, -2));
        return slider;
    }

    private static int indexOf(String[] options, String value) {
        for (int i = 0; i < options.length; i++) {
            if (options[i].equals(value)) {
                return i;
            }
        }
        return 0;
    }
}
