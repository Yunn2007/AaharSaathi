package org.aaharsaathi.android;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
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
    private static final String WELCOME_SEEN = "welcome_seen";

    private static final String[] DIET_CODES = {"vegetarian", "vegan", "jain", "eggetarian"};
    private static final String[] DIET_LABELS = {"Vegetarian", "Vegan", "Jain", "Eggetarian"};
    private static final String[] ALLERGEN_CODES = {"peanuts", "tree_nuts", "dairy", "gluten", "soy", "eggs", "fish", "sesame"};
    private static final String[] ALLERGEN_LABELS = {"Peanuts", "Tree nuts", "Dairy", "Gluten", "Soy", "Eggs", "Fish", "Sesame"};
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
    private boolean tasteStep;
    private Preferences formSnapshot;
    private OnBackInvokedCallback secondaryBack;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = getSharedPreferences(Preferences.STORE, MODE_PRIVATE);
        Bundle draft = state == null ? null : state.getBundle(DRAFT);
        if (draft != null) {
            tasteStep = state.getBoolean("taste_step");
            showPreferences(Preferences.fromBundle(draft));
        } else if (state != null && state.getBoolean("settings")) {
            showSettings();
        } else if (!store.getBoolean(WELCOME_SEEN, false)) {
            showWelcome();
        } else if (store.getBoolean(Preferences.ONBOARDED, false)) {
            showHome();
        } else {
            showPreferences(Preferences.load(store));
        }
    }

    private void showWelcome() {
        boolean onboarded = store.getBoolean(Preferences.ONBOARDED, false);
        editing = false;
        showingSettings = false;
        registerSecondaryBack(false);
        LinearLayout content = page("", null);
        content.setGravity(Gravity.CENTER_VERTICAL);
        welcomeArtwork(content);
        TextView title = heading(getString(R.string.welcome_title), 34);
        title.setGravity(Gravity.CENTER);
        title.setLetterSpacing(-.035f);
        title.setPaddingRelative(dp(6), dp(24), dp(6), dp(8));
        content.addView(title);
        TextView intro = text(getString(R.string.welcome_body), BODY);
        intro.setGravity(Gravity.CENTER);
        intro.setTextColor(getColor(R.color.app_secondary));
        intro.setPaddingRelative(dp(14), 0, dp(14), dp(8));
        content.addView(intro);
        Button start = addButton(actionArea(), onboarded ? R.string.continue_home : R.string.get_started, true);
        start.setOnClickListener(view -> {
            if (onboarded) {
                store.edit().putBoolean(WELCOME_SEEN, true).apply();
                showHome();
            } else {
                tasteStep = false;
                showPreferences(formSnapshot == null ? Preferences.load(store) : formSnapshot);
            }
            revealPage();
        });
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (editing) {
            state.putBundle(DRAFT, readForm().toBundle());
            state.putBoolean("taste_step", tasteStep);
        }
        state.putBoolean("settings", showingSettings);
    }

    private void showPreferences(Preferences initial) {
        boolean onboarded = store.getBoolean(Preferences.ONBOARDED, false);
        formSnapshot = initial;
        editing = true;
        showingSettings = false;
        registerSecondaryBack(true);
        int title = onboarded ? R.string.onboarding_title
            : tasteStep ? R.string.setup_taste_title : R.string.setup_diet_title;
        LinearLayout content = editorialPage(getString(title), this::goBack);
        if (!onboarded) {
            int step = tasteStep ? 2 : 1;
            appBarTitle(getString(R.string.setup_progress, step));
            stepProgress(content, step, 2);
        }
        TextView intro = text(getString(onboarded ? R.string.onboarding_intro
            : tasteStep ? R.string.setup_taste_intro : R.string.setup_diet_intro), BODY);
        intro.setTextColor(getColor(R.color.app_secondary));
        intro.setPadding(0, dp(10), 0, dp(6));
        content.addView(intro);

        diets = null;
        allergens = null;
        goal = null;
        if (onboarded || !tasteStep) {
            LinearLayout dietCard = group(content, R.string.diet);
            diets = checkboxes(dietCard, DIET_CODES, DIET_LABELS, initial.diets);
            LinearLayout allergyCard = group(content, R.string.allergens);
            allergens = checkboxes(allergyCard, ALLERGEN_CODES, ALLERGEN_LABELS, initial.allergens);
        }
        if (onboarded || tasteStep) {
            language = picker(group(content, R.string.language), R.string.language, LANGUAGE_LABELS,
                indexOf(LANGUAGE_CODES, initial.language));
            goal = picker(group(content, R.string.health_goal), R.string.health_goal, GOAL_LABELS,
                indexOf(GOAL_CODES, initial.goal));
            spice = slider(group(content, R.string.spice), R.string.spice, initial.spice);
            sweetness = slider(group(content, R.string.sweetness), R.string.sweetness, initial.sweetness);
        }

        Button action = addButton(actionArea(), onboarded ? R.string.save
            : tasteStep ? R.string.open_kitchen : R.string.continue_setup, true);
        action.setOnClickListener(view -> {
            Preferences preferences = readForm();
            if (!onboarded && !tasteStep) {
                tasteStep = true;
                showPreferences(preferences);
                revealPage();
                return;
            }
            preferences.save(store);
            store.edit().putBoolean(WELCOME_SEEN, true).apply();
            if (onboarded) {
                showSettings();
                syncProfile();
            } else {
                showHome();
                revealPage();
            }
        });
    }

    private Preferences readForm() {
        return new Preferences(
            diets == null ? formSnapshot.diets : selected(diets),
            allergens == null ? formSnapshot.allergens : selected(allergens),
            goal == null ? formSnapshot.goal : GOAL_CODES[goal.getSelectedItemPosition()],
            goal == null ? formSnapshot.spice : spice.getProgress() + 1,
            goal == null ? formSnapshot.sweetness : sweetness.getProgress() + 1,
            goal == null ? formSnapshot.language : LANGUAGE_CODES[language.getSelectedItemPosition()]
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
        if (!labels.isEmpty()) {
            Button preferencesButton = button(String.join(" · ", labels), false);
            preferencesButton.setOnClickListener(view -> showPreferences(preferences));
            leadingIcon(preferencesButton, R.drawable.ic_settings);
            LinearLayout.LayoutParams preferencesSpace = new LinearLayout.LayoutParams(-2, -2);
            preferencesSpace.topMargin = dp(12);
            content.addView(preferencesButton, preferencesSpace);
        }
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
        LinearLayout cards = new LinearLayout(this);
        boolean columns = getResources().getConfiguration().screenWidthDp >= 360
            && getResources().getConfiguration().fontScale <= 1.25f;
        cards.setOrientation(columns ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        LinearLayout.LayoutParams gridSpace = new LinearLayout.LayoutParams(-1, -2);
        gridSpace.topMargin = dp(6);
        parent.addView(cards, gridSpace);
        for (JSONObject recipe : recipes) {
            LinearLayout slot = new LinearLayout(this);
            slot.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams space = columns ? new LinearLayout.LayoutParams(0, -2, 1)
                : new LinearLayout.LayoutParams(-1, -2);
            space.topMargin = dp(columns ? 0 : 10);
            if (cards.getChildCount() > 0 && columns) {
                space.setMarginStart(dp(12));
            }
            cards.addView(slot, space);
            makeRecipeTile(slot, () -> openRecipe(recipe.optLong("id")));
            int photo = RecipePayload.photo(recipe);
            if (photo != 0) {
                if (columns) {
                    foodPhoto(slot, photo, 132, 0);
                } else {
                    foodPhoto(slot, photo);
                }
            }
            String title = recipe.optString("title");
            boolean caution = RecipePayload.caution(recipe);
            TextView source = text(getString(caution ? R.string.unverified_title : R.string.verified_recipe), 12);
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
        } else if (!store.getBoolean(Preferences.ONBOARDED, false)) {
            if (tasteStep) {
                Preferences draft = readForm();
                tasteStep = false;
                showPreferences(draft);
            } else {
                formSnapshot = readForm();
                showWelcome();
            }
        } else {
            showSettings();
        }
    }

    @Override
    @SuppressLint("GestureBackNavigation") // Android 13+ uses the dispatcher above.
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (showingSettings || editing) {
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
        boolean columns = getResources().getConfiguration().screenWidthDp >= 360
            && getResources().getConfiguration().fontScale <= 1.25f;
        LinearLayout row = null;
        for (int i = 0; i < codes.length; i++) {
            CheckBox box = new CheckBox(this);
            box.setText(labels[i]);
            box.setMinHeight(dp(48));
            box.setChecked(selected.contains(codes[i]));
            if (columns) {
                if (i % 2 == 0) {
                    row = new LinearLayout(this);
                    card.addView(row);
                }
                row.addView(box, new LinearLayout.LayoutParams(0, -2, 1));
            } else {
                card.addView(box);
            }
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
