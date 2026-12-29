package org.aaharsaathi.android;

import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import java.util.HashSet;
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
    private static final int[] GOAL_DESCS = {
        R.string.goal_none_desc, R.string.goal_high_protein_desc, R.string.goal_low_oil_desc,
        R.string.goal_diabetic_desc, R.string.goal_low_calorie_desc
    };
    private static final int[] SPICE_LEVELS = {
        R.string.spice_1, R.string.spice_2, R.string.spice_3, R.string.spice_4, R.string.spice_5
    };
    private static final int[] SWEET_LEVELS = {
        R.string.sweet_1, R.string.sweet_2, R.string.sweet_3, R.string.sweet_4, R.string.sweet_5
    };
    private static final String[] LANGUAGE_CODES = {"hi", "en", "bn", "gu", "kn", "ml", "mr", "or", "pa", "ta", "te"};
    private static final String[] LANGUAGE_LABELS = {
        "हिन्दी · Hindi", "English (India)", "বাংলা · Bengali", "ગુજરાતી · Gujarati",
        "ಕನ್ನಡ · Kannada", "മലയാളം · Malayalam", "मराठी · Marathi", "ଓଡ଼ିଆ · Odia",
        "ਪੰਜਾਬੀ · Punjabi", "தமிழ் · Tamil", "తెలుగు · Telugu"
    };

    private final ApiClient api = new ApiClient(BuildConfig.API_BASE_URL);
    private SharedPreferences store;
    private Preferences pendingOnboardingDraft;
    private Set<String> draftDiets = new HashSet<>();
    private Set<String> draftAllergens = new HashSet<>();
    private final String[] draftGoal = {"none"};
    private int draftSpice = 3;
    private int draftSweetness = 3;
    private String draftLanguage = "hi";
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
            showWelcome();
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

    private void showWelcome() {
        editing = false;
        showingSettings = false;
        registerSecondaryBack(false);
        LinearLayout content = fullBleedPage();

        // Full-bleed hero card with photo + dark-to-warm bottom gradient scrim.
        FrameLayout hero = new FrameLayout(this);
        hero.setBackground(shape(R.color.app_primary, 24, 0));
        hero.setClipToOutline(true);
        int heroHeight = Math.max(260, Math.min(340,
            Math.round(getResources().getConfiguration().screenHeightDp * 0.42f)));
        content.addView(hero, new LinearLayout.LayoutParams(-1, dp(heroHeight)));

        ImageView photo = new ImageView(this);
        photo.setImageResource(R.drawable.kanda_poha);
        photo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        photo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        hero.addView(photo, new FrameLayout.LayoutParams(-1, -1));

        View scrim = new View(this);
        scrim.setBackground(new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{0x421C241E, 0x621C241E, 0xCE181E19, 0xF5141C16}
        ));
        hero.addView(scrim, new FrameLayout.LayoutParams(-1, -1));

        // Top-left high-contrast brand pill anchored cleanly away from the dish center.
        TextView badge = text(getString(R.string.welcome_badge), 12);
        badge.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        badge.setTextColor(getColor(R.color.app_on_primary));
        badge.setBackground(shape(R.color.app_primary, 16, 0));
        badge.setPadding(dp(12), dp(5), dp(12), dp(5));
        FrameLayout.LayoutParams badgeSpace = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        badgeSpace.setMargins(dp(16), dp(16), dp(16), 0);
        hero.addView(badge, badgeSpace);

        LinearLayout heroCopy = new LinearLayout(this);
        heroCopy.setOrientation(LinearLayout.VERTICAL);
        heroCopy.setGravity(Gravity.BOTTOM);
        heroCopy.setPadding(dp(20), dp(20), dp(20), dp(20));
        hero.addView(heroCopy, new FrameLayout.LayoutParams(-1, -1));

        TextView headline = heading(getString(R.string.welcome_headline), 34);
        headline.setTypeface(Typeface.create("serif", Typeface.BOLD));
        headline.setTextColor(Color.WHITE);
        headline.setLineSpacing(0f, 1.08f);
        headline.setShadowLayer(dp(4), 0, dp(2), 0xB0000000);
        heroCopy.addView(headline, new LinearLayout.LayoutParams(-1, -2));

        TextView subtitle = text(getString(R.string.welcome_subtitle), 15);
        subtitle.setTextColor(0xFFF3EFE6);
        subtitle.setLineSpacing(0f, 1.25f);
        subtitle.setPadding(0, dp(8), 0, 0);
        heroCopy.addView(subtitle, new LinearLayout.LayoutParams(-1, -2));

        // Soft Cream card with 3 compact feature rows.
        LinearLayout features = new LinearLayout(this);
        features.setOrientation(LinearLayout.VERTICAL);
        features.setPadding(dp(16), dp(14), dp(16), dp(14));
        features.setBackground(shape(R.color.app_panel, 20, R.color.app_divider));
        LinearLayout.LayoutParams featuresSpace = new LinearLayout.LayoutParams(-1, -2);
        featuresSpace.topMargin = dp(14);
        content.addView(features, featuresSpace);

        welcomeFeatureRow(features, R.drawable.ic_camera, R.color.app_primary_container,
            R.color.app_primary, R.string.welcome_feature_scan_title, R.string.welcome_feature_scan_desc, false);
        welcomeFeatureRow(features, R.drawable.ic_shield, R.color.app_clay,
            R.color.app_accent, R.string.welcome_feature_safe_title, R.string.welcome_feature_safe_desc, true);
        welcomeFeatureRow(features, R.drawable.ic_mic, R.color.app_primary_container,
            R.color.app_primary, R.string.welcome_feature_voice_title, R.string.welcome_feature_voice_desc, true);

        LinearLayout bottom = actionArea();
        Button getStarted = pillButton(getString(R.string.welcome_get_started), true);
        LinearLayout.LayoutParams startSpace = new LinearLayout.LayoutParams(-1, -2);
        startSpace.topMargin = dp(8);
        bottom.addView(getStarted, startSpace);
        getStarted.setOnClickListener(view -> showPreferences(
            pendingOnboardingDraft != null ? pendingOnboardingDraft : Preferences.load(store)
        ));

        Button skip = new Button(this);
        skip.setText(R.string.welcome_skip);
        skip.setAllCaps(false);
        skip.setLetterSpacing(0);
        skip.setTextSize(14);
        skip.setTextColor(getColor(R.color.app_secondary));
        skip.setMinimumHeight(dp(48));
        skip.setStateListAnimator(null);
        skip.setBackground(new RippleDrawable(
            ColorStateList.valueOf(getColor(R.color.app_ripple)),
            null,
            shape(R.color.app_on_primary, 24, 0)
        ));
        LinearLayout.LayoutParams skipSpace = new LinearLayout.LayoutParams(-1, -2);
        skipSpace.topMargin = dp(2);
        bottom.addView(skip, skipSpace);
        skip.setOnClickListener(view -> {
            Preferences.load(store).save(store);
            showHome();
        });
        revealPage();
    }

    private void welcomeFeatureRow(LinearLayout parent, int iconRes, int circleFill, int iconTint,
                                   int titleRes, int descRes, boolean dividerAbove) {
        if (dividerAbove) {
            View rule = new View(this);
            rule.setBackgroundColor(getColor(R.color.app_divider));
            LinearLayout.LayoutParams ruleSpace = new LinearLayout.LayoutParams(-1, dp(1));
            ruleSpace.topMargin = dp(10);
            ruleSpace.bottomMargin = dp(10);
            parent.addView(rule, ruleSpace);
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(row, new LinearLayout.LayoutParams(-1, -2));

        ImageView badge = new ImageView(this);
        badge.setImageDrawable(icon(iconRes, iconTint));
        badge.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        badge.setBackground(shape(circleFill, 20, 0));
        badge.setPadding(dp(9), dp(9), dp(9), dp(9));
        badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams iconSpace = new LinearLayout.LayoutParams(dp(40), dp(40));
        iconSpace.setMarginEnd(dp(12));
        row.addView(badge, iconSpace);

        LinearLayout copy = new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        TextView title = heading(getString(titleRes), 15);
        copy.addView(title);
        TextView desc = text(getString(descRes), 13);
        desc.setTextColor(getColor(R.color.app_secondary));
        desc.setPadding(0, dp(1), 0, 0);
        copy.addView(desc);
    }

    private void showPreferences(Preferences initial) {
        boolean onboarded = store.getBoolean(Preferences.ONBOARDED, false);
        editing = true;
        showingSettings = false;
        draftDiets = new HashSet<>(initial.diets);
        draftAllergens = new HashSet<>(initial.allergens);
        draftGoal[0] = initial.goal;
        draftSpice = initial.spice;
        draftSweetness = initial.sweetness;
        draftLanguage = initial.language;

        registerSecondaryBack(true);
        LinearLayout content = page(R.string.onboarding_title, this::goBack);
        TextView intro = text(getString(R.string.onboarding_intro), BODY);
        intro.setTextColor(getColor(R.color.app_secondary));
        intro.setPadding(0, 0, 0, dp(4));
        content.addView(intro);

        LinearLayout dietCard = sectionCard(content, R.string.diet, R.string.diet_hint);
        chipGrid2(dietCard, DIET_LABELS, DIET_CODES, draftDiets);

        LinearLayout allergyCard = sectionCard(content, R.string.allergens, R.string.allergens_hint);
        flowChips(allergyCard, ALLERGEN_LABELS, ALLERGEN_CODES, draftAllergens, true);

        LinearLayout goalCard = sectionCard(content, R.string.health_goal, R.string.health_goal_hint);
        String[] goalDescs = new String[GOAL_DESCS.length];
        for (int i = 0; i < GOAL_DESCS.length; i++) {
            goalDescs[i] = getString(GOAL_DESCS[i]);
        }
        goalCards(goalCard, GOAL_LABELS, goalDescs, GOAL_CODES, draftGoal);

        LinearLayout tasteCard = sectionCard(content, R.string.taste_profile, R.string.taste_profile_hint);
        tasteSlider(tasteCard, getString(R.string.spice), levelLabels(SPICE_LEVELS), draftSpice,
            value -> draftSpice = value);
        View tasteDivider = new View(this);
        tasteDivider.setBackgroundColor(getColor(R.color.app_divider));
        LinearLayout.LayoutParams divSpace = new LinearLayout.LayoutParams(-1, dp(1));
        divSpace.topMargin = dp(6);
        divSpace.bottomMargin = dp(10);
        tasteCard.addView(tasteDivider, divSpace);
        tasteSlider(tasteCard, getString(R.string.sweetness), levelLabels(SWEET_LEVELS), draftSweetness,
            value -> draftSweetness = value);

        LinearLayout langCard = sectionCard(content, R.string.language, R.string.language_hint);
        LinearLayout langRow = new LinearLayout(this);
        langRow.setOrientation(LinearLayout.HORIZONTAL);
        langRow.setGravity(Gravity.CENTER_VERTICAL);
        langRow.setMinimumHeight(dp(52));
        langRow.setPadding(dp(14), dp(10), dp(14), dp(10));
        langRow.setClickable(true);
        langRow.setFocusable(true);
        langRow.setBackground(new RippleDrawable(
            ColorStateList.valueOf(getColor(R.color.app_ripple)),
            shape(R.color.app_surface, 14, R.color.app_outline),
            shape(R.color.app_on_primary, 14, 0)
        ));
        TextView langPill = text(LANGUAGE_LABELS[indexOf(LANGUAGE_CODES, draftLanguage)], 14);
        langPill.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        langPill.setTextColor(getColor(R.color.app_primary));
        langPill.setBackground(shape(R.color.app_primary_container, 16, 0));
        langPill.setPadding(dp(12), dp(6), dp(12), dp(6));
        langRow.addView(langPill, new LinearLayout.LayoutParams(-2, -2));

        View spacer = new View(this);
        langRow.addView(spacer, new LinearLayout.LayoutParams(0, 0, 1));

        TextView changeText = text(getString(R.string.change_language), 14);
        changeText.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        changeText.setTextColor(getColor(R.color.app_primary));
        langRow.addView(changeText, new LinearLayout.LayoutParams(-2, -2));

        ImageView chevron = new ImageView(this);
        chevron.setImageDrawable(icon(R.drawable.ic_forward, R.color.app_primary));
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams chevSpace = new LinearLayout.LayoutParams(dp(20), dp(20));
        chevSpace.setMarginStart(dp(4));
        langRow.addView(chevron, chevSpace);

        langRow.setOnClickListener(view -> showLanguageSheet(draftLanguage, selectedCode -> {
            draftLanguage = selectedCode;
            langPill.setText(LANGUAGE_LABELS[indexOf(LANGUAGE_CODES, selectedCode)]);
        }));
        langCard.addView(langRow, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout bottom = actionArea();
        Button save = pillButton(getString(onboarded ? R.string.save : R.string.save_and_start), true);
        LinearLayout.LayoutParams saveSpace = new LinearLayout.LayoutParams(-1, -2);
        saveSpace.topMargin = dp(8);
        bottom.addView(save, saveSpace);
        save.setOnClickListener(view -> {
            pendingOnboardingDraft = null;
            Preferences preferences = readForm();
            preferences.save(store);
            if (onboarded) {
                showSettings();
                syncProfile();
            } else {
                showHome();
            }
        });
        revealPage();
    }

    private void showLanguageSheet(String currentCode, java.util.function.Consumer<String> onPick) {
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(20), dp(18), dp(20), dp(16));
        sheet.setBackground(shape(R.color.app_panel, 24, R.color.app_divider));

        TextView title = heading(getString(R.string.language), 20);
        sheet.addView(title);
        TextView hint = text(getString(R.string.language_hint), 13);
        hint.setTextColor(getColor(R.color.app_secondary));
        hint.setPadding(0, dp(2), 0, dp(12));
        sheet.addView(hint);

        ScrollView listScroll = new ScrollView(this);
        listScroll.setVerticalScrollBarEnabled(false);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        listScroll.addView(list);
        int maxListHeight = Math.min(dp(380), Math.round(getResources().getDisplayMetrics().heightPixels * 0.52f));
        sheet.addView(listScroll, new LinearLayout.LayoutParams(-1, maxListHeight));

        for (int i = 0; i < LANGUAGE_CODES.length; i++) {
            final String code = LANGUAGE_CODES[i];
            final boolean active = code.equals(currentCode);
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.HORIZONTAL);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setMinimumHeight(dp(48));
            item.setPadding(dp(14), dp(10), dp(14), dp(10));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(getColor(active ? R.color.app_primary_container : R.color.app_surface));
            bg.setCornerRadius(dp(14));
            bg.setStroke(dp(active ? 2 : 1), getColor(active ? R.color.app_primary : R.color.app_divider));
            item.setBackground(new RippleDrawable(
                ColorStateList.valueOf(getColor(R.color.app_ripple)),
                bg,
                shape(R.color.app_on_primary, 14, 0)
            ));
            TextView label = text(LANGUAGE_LABELS[i], 15);
            label.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
            label.setTextColor(getColor(active ? R.color.app_primary : R.color.app_ink));
            item.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
            if (active) {
                TextView dot = text("●", 14);
                dot.setTextColor(getColor(R.color.app_primary));
                item.addView(dot, new LinearLayout.LayoutParams(-2, -2));
            }
            LinearLayout.LayoutParams itemSpace = new LinearLayout.LayoutParams(-1, -2);
            if (i > 0) {
                itemSpace.topMargin = dp(8);
            }
            list.addView(item, itemSpace);
            item.setOnClickListener(view -> {
                onPick.accept(code);
                dialog.dismiss();
            });
        }

        Button cancel = button(getString(android.R.string.cancel), false);
        cancel.setOnClickListener(view -> dialog.dismiss());
        LinearLayout.LayoutParams cancelSpace = new LinearLayout.LayoutParams(-1, -2);
        cancelSpace.topMargin = dp(12);
        sheet.addView(cancel, cancelSpace);

        dialog.setContentView(sheet);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setLayout(Math.min(dp(420), getResources().getDisplayMetrics().widthPixels - dp(32)), -2);
            window.setGravity(Gravity.CENTER);
        }
        dialog.show();
    }

    private String[] levelLabels(int[] resIds) {
        String[] labels = new String[resIds.length];
        for (int i = 0; i < resIds.length; i++) {
            labels[i] = getString(resIds[i]);
        }
        return labels;
    }

    private Preferences readForm() {
        return new Preferences(
            new HashSet<>(draftDiets), new HashSet<>(draftAllergens), draftGoal[0],
            draftSpice, draftSweetness, draftLanguage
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
        showLanguageSheet(preferences.language, code -> {
            new Preferences(preferences.diets, preferences.allergens, preferences.goal, preferences.spice,
                preferences.sweetness, code).save(store);
            showHome();
        });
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
                        parent.addView(text(apiErrorMessage(error), LABEL));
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
                if (photo != 0) {
                    if (columns) {
                        foodPhoto(slot, photo, 132, 0);
                    } else {
                        foodPhoto(slot, photo);
                    }
                }
                String title = recipe.optString("title");
                boolean caution = RecipePayload.caution(recipe);
                String cuisine = recipe.optString("cuisine", "").trim();
                String badge = getString(caution ? R.string.unverified_title : R.string.verified_recipe);
                if (photo == 0 && !cuisine.isEmpty()) {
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
        } else if (editing) {
            if (store.getBoolean(Preferences.ONBOARDED, false)) {
                showSettings();
            } else {
                pendingOnboardingDraft = readForm();
                showWelcome();
            }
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
            String message = getString(R.string.connection_failed);
            try {
                if ("ok".equals(api.health().optString("status"))) {
                    api.preferences(Preferences.sync(api, store));
                    message = getString(R.string.connected);
                }
            } catch (Exception error) {
                message = apiErrorMessage(error);
            }
            String result = message;
            runOnUiThread(() -> {
                if (!isDestroyed() && screen == currentScreen) {
                    status.setText(result);
                    check.setEnabled(true);
                }
            });
        });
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
