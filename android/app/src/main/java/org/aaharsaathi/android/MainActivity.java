package org.aaharsaathi.android;

import android.annotation.SuppressLint;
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

import java.io.IOException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.json.JSONException;

public final class MainActivity extends AppActivity {
    private static final String DRAFT = "preference_draft";

    private static final String[] DIET_CODES = {"vegetarian", "vegan", "jain", "eggetarian"};
    private static final String[] DIET_LABELS = {"Vegetarian", "Vegan", "Jain", "Eggetarian"};
    private static final String[] ALLERGEN_CODES = {"peanuts", "tree_nuts", "dairy", "gluten", "soy", "eggs"};
    private static final String[] ALLERGEN_LABELS = {"Peanuts", "Tree nuts", "Dairy", "Gluten", "Soy", "Eggs"};
    private static final String[] GOAL_CODES = {"none", "high_protein", "low_oil", "diabetic_friendly", "low_calorie"};
    private static final String[] GOAL_LABELS = {"No specific goal", "High protein", "Low oil",
        "Diabetic friendly", "Low calorie"};
    private static final String[] LANGUAGE_CODES = {"hi", "bn", "gu", "kn", "ml", "mr", "or", "pa", "ta", "te"};
    private static final String[] LANGUAGE_LABELS = {"Hindi", "Bengali", "Gujarati", "Kannada",
        "Malayalam", "Marathi", "Odia", "Punjabi", "Tamil", "Telugu"};

    private final ExecutorService network = Executors.newSingleThreadExecutor();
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
        store = getSharedPreferences("cooking_preferences", MODE_PRIVATE);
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

    @Override
    protected void onDestroy() {
        network.shutdownNow();
        super.onDestroy();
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
        LinearLayout content = page(R.string.home_title);
        choice(content, R.string.mode_ingredients, R.string.ingredients_intro,
            R.drawable.ic_ingredients, true, () -> openDiscovery(true));
        choice(content, R.string.mode_dish, R.string.dish_intro,
            R.drawable.ic_dish, false, () -> openDiscovery(false));
        addButton(actionArea(), R.string.settings).setOnClickListener(view -> showSettings());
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
        Intent intent = new Intent(this, DiscoveryActivity.class);
        intent.putExtra(DiscoveryActivity.EXTRA_INGREDIENT_MODE, ingredients);
        startActivity(intent);
    }

    private void checkBackend(ScrollView currentScreen, Button check, TextView status) {
        check.setEnabled(false);
        status.setText(R.string.checking);
        network.execute(() -> {
            int message = R.string.connection_failed;
            try {
                if (api.isHealthy()) {
                    message = R.string.connected;
                }
            } catch (IOException | JSONException ignored) {
                // The retry button stays available when the backend cannot be reached.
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
