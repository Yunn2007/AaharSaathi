package org.aaharsaathi.android;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.animation.AlphaAnimation;
import android.view.animation.Animation;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.json.JSONArray;
import org.json.JSONObject;

public final class MainActivity extends AppActivity {
    private static final String DRAFT = "preference_draft";
    private static final String SPOTLIGHT_SEEN = "spotlight_seen";
    private static final int REQ_HOME_MIC_PERM = 201;
    private static final int PICK_HOME_AUDIO = 202;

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
    private static final int[] PROTEIN_TARGETS = {25, 35, 45};
    private static final int[] PROTEIN_TARGET_LABELS = {
        R.string.protein_target_25, R.string.protein_target_35, R.string.protein_target_45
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
    private static final String[] LANGUAGE_SHORT = {
        "हिन्दी", "English", "বাংলা", "ગુજરાતી", "ಕನ್ನಡ", "മലയാളം", "मराठी", "ଓଡ଼ିଆ", "ਪੰਜਾਬੀ", "தமிழ்", "తెలుగు"
    };
    private static final String[] FILTER_KEYS = {"all", "quick", "budget", "vegetarian", "high_protein"};
    private static final int[] FILTER_LABELS = {
        R.string.filter_all, R.string.filter_quick, R.string.filter_budget,
        R.string.filter_veg, R.string.filter_protein
    };
    private static final String[] FAILSAFE_SUGGESTIONS = {"Kanda Poha", "Paneer Bhurji", "Masala Dosa"};

    private final ApiClient api = new ApiClient(BuildConfig.API_BASE_URL);
    private SharedPreferences store;
    private Preferences pendingOnboardingDraft;
    private Set<String> draftDiets = new HashSet<>();
    private Set<String> draftAllergens = new HashSet<>();
    private final String[] draftGoal = {"none"};
    private int draftProteinTarget = Preferences.DEFAULT_PROTEIN_TARGET;
    private int draftSpice = 3;
    private int draftSweetness = 3;
    private String draftLanguage = "hi";
    private boolean editing;
    private boolean showingSettings;
    private boolean showingKitchen;
    private boolean diagnosticsExpanded;
    private String activeFilter = "all";
    private EditText homeSearchInput;
    private List<JSONObject> cachedCatalog = new ArrayList<>();
    private boolean catalogFixture;
    private OnBackInvokedCallback secondaryBack;
    private SpotlightOverlay activeSpotlight;
    private AnjaliVoiceOverlay anjaliOverlay;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = getSharedPreferences(Preferences.STORE, MODE_PRIVATE);
        Bundle draft = state == null ? null : state.getBundle(DRAFT);
        if (draft != null) {
            showPreferences(Preferences.fromBundle(draft));
        } else if (state != null && state.getBoolean("settings")) {
            showSettings();
        } else if (state != null && state.getBoolean("kitchen")) {
            showKitchen();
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
        state.putBoolean("kitchen", showingKitchen);
    }

    private void showWelcome() {
        editing = false;
        showingSettings = false;
        showingKitchen = false;
        dismissSpotlight();
        registerSecondaryBack(false);
        LinearLayout content = fullBleedPage();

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
        copy.addView(heading(getString(titleRes), 15));
        TextView desc = text(getString(descRes), 13);
        desc.setTextColor(getColor(R.color.app_secondary));
        desc.setPadding(0, dp(1), 0, 0);
        copy.addView(desc);
    }

    private void showPreferences(Preferences initial) {
        boolean onboarded = store.getBoolean(Preferences.ONBOARDED, false);
        editing = true;
        showingSettings = false;
        showingKitchen = false;
        dismissSpotlight();
        draftDiets = new HashSet<>(initial.diets);
        draftAllergens = new HashSet<>(initial.allergens);
        draftGoal[0] = initial.goal;
        draftProteinTarget = initial.proteinTargetGrams;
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
        chipGrid2(dietCard, DIET_LABELS, DIET_CODES, draftDiets, (key, selected) -> {
            if (!selected) return;
            switch (key) {
                case "vegan" -> {
                    draftDiets.remove("vegetarian");
                    draftDiets.remove("eggetarian");
                }
                case "vegetarian" -> {
                    draftDiets.remove("vegan");
                    draftDiets.remove("eggetarian");
                }
                case "eggetarian" -> {
                    draftDiets.remove("vegan");
                    draftDiets.remove("vegetarian");
                    draftDiets.remove("jain");
                }
                case "jain" -> draftDiets.remove("eggetarian");
                default -> { }
            }
        });

        LinearLayout allergyCard = sectionCard(content, R.string.allergens, R.string.allergens_hint);
        flowChips(allergyCard, ALLERGEN_LABELS, ALLERGEN_CODES, draftAllergens, true);

        LinearLayout goalCard = sectionCard(content, R.string.health_goal, R.string.health_goal_hint);
        String[] goalDescs = new String[GOAL_DESCS.length];
        for (int i = 0; i < GOAL_DESCS.length; i++) {
            goalDescs[i] = getString(GOAL_DESCS[i]);
        }

        LinearLayout proteinBox = new LinearLayout(this);
        proteinBox.setOrientation(LinearLayout.VERTICAL);
        proteinBox.setPadding(0, dp(12), 0, 0);
        TextView proteinLabel = heading(getString(R.string.protein_target_label), 14);
        proteinLabel.setTextColor(getColor(R.color.app_primary));
        proteinLabel.setPadding(0, 0, 0, dp(8));
        proteinBox.addView(proteinLabel);
        LinearLayout proteinRow = new LinearLayout(this);
        proteinRow.setOrientation(LinearLayout.HORIZONTAL);
        Button[] proteinPills = new Button[PROTEIN_TARGETS.length];
        for (int i = 0; i < PROTEIN_TARGETS.length; i++) {
            final int grams = PROTEIN_TARGETS[i];
            Button pill = new Button(this);
            pill.setText(PROTEIN_TARGET_LABELS[i]);
            pill.setAllCaps(false);
            pill.setLetterSpacing(0);
            pill.setTextSize(13);
            pill.setMinimumHeight(dp(44));
            pill.setMinHeight(dp(44));
            pill.setPadding(dp(8), dp(6), dp(8), dp(6));
            pill.setStateListAnimator(null);
            proteinPills[i] = pill;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            if (i > 0) {
                lp.setMarginStart(dp(8));
            }
            proteinRow.addView(pill, lp);
            pill.setOnClickListener(v -> {
                draftProteinTarget = grams;
                styleProteinPills(proteinPills, grams);
            });
        }
        styleProteinPills(proteinPills, draftProteinTarget);
        proteinBox.addView(proteinRow, new LinearLayout.LayoutParams(-1, -2));
        proteinBox.setVisibility("high_protein".equals(draftGoal[0]) ? View.VISIBLE : View.GONE);

        goalCards(goalCard, GOAL_LABELS, goalDescs, GOAL_CODES, draftGoal, selectedGoal -> {
            proteinBox.setVisibility("high_protein".equals(selectedGoal) ? View.VISIBLE : View.GONE);
        });
        goalCard.addView(proteinBox, new LinearLayout.LayoutParams(-1, -2));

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

        langRow.addView(new View(this), new LinearLayout.LayoutParams(0, 0, 1));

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

    private void styleProteinPills(Button[] pills, int activeGrams) {
        for (int i = 0; i < pills.length; i++) {
            boolean active = PROTEIN_TARGETS[i] == activeGrams;
            Button pill = pills[i];
            pill.setSelected(active);
            pill.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
            pill.setTextColor(getColor(active ? R.color.app_on_primary : R.color.app_ink));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(getColor(active ? R.color.app_primary : R.color.app_surface));
            bg.setCornerRadius(dp(20));
            bg.setStroke(dp(active ? 2 : 1), getColor(active ? R.color.app_primary : R.color.app_outline));
            pill.setBackground(new RippleDrawable(
                ColorStateList.valueOf(getColor(active ? R.color.app_on_primary_ripple : R.color.app_ripple)),
                bg, shape(R.color.app_on_primary, 20, 0)
            ));
        }
    }

    private void showLanguageSheet(String currentCode, java.util.function.Consumer<String> onPick) {
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(20), dp(18), dp(20), dp(16));
        sheet.setBackground(shape(R.color.app_panel, 24, R.color.app_divider));

        sheet.addView(heading(getString(R.string.language), 20));
        TextView hint = text(getString(R.string.language_hint), 13);
        hint.setTextColor(getColor(R.color.app_secondary));
        hint.setPadding(0, dp(2), 0, dp(10));
        sheet.addView(hint);

        ScrollView listScroll = new ScrollView(this);
        listScroll.setVerticalScrollBarEnabled(true);
        listScroll.setScrollbarFadingEnabled(false);
        listScroll.setFadingEdgeLength(dp(28));
        listScroll.setVerticalFadingEdgeEnabled(true);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, 0, dp(6), dp(4));
        listScroll.addView(list);
        int maxListHeight = Math.min(dp(360), Math.round(getResources().getDisplayMetrics().heightPixels * 0.48f));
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
                bg, shape(R.color.app_on_primary, 14, 0)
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

        TextView scrollHint = text(getString(R.string.language_scroll_hint), 11);
        scrollHint.setTextColor(getColor(R.color.app_secondary));
        scrollHint.setGravity(Gravity.CENTER);
        scrollHint.setPadding(0, dp(6), 0, 0);
        sheet.addView(scrollHint);

        Button cancel = button(getString(android.R.string.cancel), false);
        cancel.setOnClickListener(view -> dialog.dismiss());
        LinearLayout.LayoutParams cancelSpace = new LinearLayout.LayoutParams(-1, -2);
        cancelSpace.topMargin = dp(8);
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
            draftSpice, draftSweetness, draftLanguage, draftProteinTarget
        );
    }

    private void showHome() {
        editing = false;
        showingSettings = false;
        showingKitchen = false;
        dismissSpotlight();
        registerSecondaryBack(false);
        Preferences preferences = Preferences.load(store);
        int langIdx = indexOf(LANGUAGE_CODES, preferences.language);
        String languageShort = LANGUAGE_SHORT[langIdx];

        final View[] spotlightTargets = new View[4];
        LinearLayout content = homePage(languageShort, preferences.language,
            () -> chooseLanguage(preferences),
            () -> runSpotlight(spotlightTargets));
        spotlightTargets[3] = homeLanguageButton;

        // 1. Pill Search Bar
        LinearLayout searchBar = new LinearLayout(this);
        searchBar.setOrientation(LinearLayout.HORIZONTAL);
        searchBar.setGravity(Gravity.CENTER_VERTICAL);
        searchBar.setMinimumHeight(dp(50));
        searchBar.setPadding(dp(14), dp(4), dp(8), dp(4));
        searchBar.setBackground(shape(R.color.app_panel, 25, R.color.app_outline));

        ImageView searchIcon = new ImageView(this);
        searchIcon.setImageDrawable(icon(R.drawable.ic_search, R.color.app_primary));
        searchIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams sIconLp = new LinearLayout.LayoutParams(dp(22), dp(22));
        sIconLp.setMarginEnd(dp(10));
        searchBar.addView(searchIcon, sIconLp);

        EditText searchInput = new EditText(this);
        searchInput.setHint(R.string.search_hint);
        searchInput.setHintTextColor(getColor(R.color.app_secondary));
        searchInput.setTextColor(getColor(R.color.app_ink));
        searchInput.setTextSize(14);
        searchInput.setSingleLine(true);
        searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchInput.setBackground(null);
        searchInput.setPadding(0, dp(8), 0, dp(8));
        searchBar.addView(searchInput, new LinearLayout.LayoutParams(0, -2, 1));
        homeSearchInput = searchInput;

        ImageButton clearBtn = new ImageButton(this);
        clearBtn.setImageDrawable(icon(R.drawable.ic_close, R.color.app_secondary));
        clearBtn.setContentDescription(getString(R.string.search_clear));
        clearBtn.setVisibility(View.GONE);
        clearBtn.setBackground(new RippleDrawable(
            ColorStateList.valueOf(getColor(R.color.app_ripple)), null, shape(R.color.app_on_primary, 24, 0)
        ));
        searchBar.addView(clearBtn, new LinearLayout.LayoutParams(dp(48), dp(48)));
        content.addView(searchBar, new LinearLayout.LayoutParams(-1, -2));
        spotlightTargets[0] = searchBar;

        searchInput.setOnFocusChangeListener((v, focused) ->
            searchBar.setBackground(shape(R.color.app_panel, 25, focused ? R.color.app_primary : R.color.app_outline)));

        // Containers toggled between discovery layout & search results
        LinearLayout discoveryContainer = new LinearLayout(this);
        discoveryContainer.setOrientation(LinearLayout.VERTICAL);
        content.addView(discoveryContainer, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout searchResultsContainer = new LinearLayout(this);
        searchResultsContainer.setOrientation(LinearLayout.VERTICAL);
        searchResultsContainer.setVisibility(View.GONE);
        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(-1, -2);
        srLp.topMargin = dp(12);
        content.addView(searchResultsContainer, srLp);

        // 2. Compact Equal-Height Action Strip
        LinearLayout scanRow = new LinearLayout(this);
        scanRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams scanRowLp = new LinearLayout.LayoutParams(-1, -2);
        scanRowLp.topMargin = dp(12);
        discoveryContainer.addView(scanRow, scanRowLp);

        LinearLayout scanDishCard = actionTile(
            R.string.scan_dish, R.string.scan_dish_note, R.drawable.ic_dish,
            R.color.app_primary_container, R.color.app_primary,
            () -> openDiscovery(false, DiscoveryActivity.TAKE_PHOTO)
        );
        LinearLayout scanFridgeCard = actionTile(
            R.string.scan_fridge, R.string.scan_fridge_note, R.drawable.ic_fridge,
            R.color.app_clay, R.color.app_accent,
            () -> openDiscovery(true, DiscoveryActivity.TAKE_PHOTO)
        );
        LinearLayout.LayoutParams leftTile = new LinearLayout.LayoutParams(0, -1, 1);
        leftTile.setMarginEnd(dp(8));
        scanRow.addView(scanDishCard, leftTile);
        scanRow.addView(scanFridgeCard, new LinearLayout.LayoutParams(0, -1, 1));
        spotlightTargets[1] = scanRow;

        // 3. Hey Anjali full-width banner
        LinearLayout anjaliCard = new LinearLayout(this);
        anjaliCard.setOrientation(LinearLayout.HORIZONTAL);
        anjaliCard.setGravity(Gravity.CENTER_VERTICAL);
        anjaliCard.setMinimumHeight(dp(64));
        anjaliCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        anjaliCard.setClickable(true);
        anjaliCard.setFocusable(true);
        anjaliCard.setBackground(new RippleDrawable(
            ColorStateList.valueOf(getColor(R.color.app_ripple)),
            shape(R.color.app_panel, 18, R.color.app_divider),
            shape(R.color.app_on_primary, 18, 0)
        ));
        ImageView micBadge = new ImageView(this);
        micBadge.setImageDrawable(icon(R.drawable.ic_mic, R.color.app_on_primary));
        micBadge.setBackground(shape(R.color.app_primary, 20, 0));
        micBadge.setPadding(dp(9), dp(9), dp(9), dp(9));
        micBadge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams micLp = new LinearLayout.LayoutParams(dp(40), dp(40));
        micLp.setMarginEnd(dp(12));
        anjaliCard.addView(micBadge, micLp);

        LinearLayout anjaliCopy = new LinearLayout(this);
        anjaliCopy.setOrientation(LinearLayout.VERTICAL);
        anjaliCard.addView(anjaliCopy, new LinearLayout.LayoutParams(0, -2, 1));
        anjaliCopy.addView(heading(getString(R.string.hey_anjali), 15));
        TextView anjaliSub = text(getString(R.string.voice_discovery_note), 12);
        anjaliSub.setTextColor(getColor(R.color.app_secondary));
        anjaliCopy.addView(anjaliSub);
        ImageView anjaliArrow = new ImageView(this);
        anjaliArrow.setImageDrawable(icon(R.drawable.ic_forward, R.color.app_primary));
        anjaliArrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        anjaliCard.addView(anjaliArrow, new LinearLayout.LayoutParams(dp(20), dp(20)));
        anjaliCard.setOnClickListener(view -> openHomeAnjaliOverlay());

        LinearLayout.LayoutParams anjaliLp = new LinearLayout.LayoutParams(-1, -2);
        anjaliLp.topMargin = dp(10);
        discoveryContainer.addView(anjaliCard, anjaliLp);
        spotlightTargets[2] = anjaliCard;

        // 4. Compact preferences pill
        Button preferencesButton = button(preferencesSummary(preferences), false);
        preferencesButton.setTextSize(13);
        preferencesButton.setMinimumHeight(dp(44));
        preferencesButton.setPaddingRelative(dp(14), dp(8), dp(14), dp(8));
        leadingIcon(preferencesButton, R.drawable.ic_settings);
        preferencesButton.setOnClickListener(view -> showPreferences(preferences));
        LinearLayout.LayoutParams prefLp = new LinearLayout.LayoutParams(-2, -2);
        prefLp.topMargin = dp(10);
        discoveryContainer.addView(preferencesButton, prefLp);

        // 5. Catalog container (skeleton -> shelves + filter chips + grid)
        LinearLayout catalogSection = new LinearLayout(this);
        catalogSection.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams catLp = new LinearLayout.LayoutParams(-1, -2);
        catLp.topMargin = dp(16);
        discoveryContainer.addView(catalogSection, catLp);
        showSkeletons(catalogSection);
        loadIdeas(catalogSection, preferences);

        // Search wiring
        Runnable runSearch = () -> {
            String query = searchInput.getText().toString().trim();
            hideKeyboard(searchInput);
            if (query.isEmpty()) {
                searchResultsContainer.setVisibility(View.GONE);
                discoveryContainer.setVisibility(View.VISIBLE);
                return;
            }
            discoveryContainer.setVisibility(View.GONE);
            searchResultsContainer.setVisibility(View.VISIBLE);
            executeSearch(searchResultsContainer, query, preferences);
        };

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) {
                boolean hasText = s.length() > 0;
                clearBtn.setVisibility(hasText ? View.VISIBLE : View.GONE);
                if (!hasText) {
                    searchResultsContainer.setVisibility(View.GONE);
                    discoveryContainer.setVisibility(View.VISIBLE);
                }
            }
        });
        searchInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                runSearch.run();
                return true;
            }
            return false;
        });
        clearBtn.setOnClickListener(v -> {
            searchInput.setText("");
            hideKeyboard(searchInput);
            searchResultsContainer.setVisibility(View.GONE);
            discoveryContainer.setVisibility(View.VISIBLE);
        });

        // Bottom nav
        navigation(actionArea(), new int[]{R.string.home, R.string.discover, R.string.cook, R.string.profile},
            new int[]{R.drawable.ic_home, R.drawable.ic_search, R.drawable.ic_dish, R.drawable.ic_profile},
            0, new Runnable[]{() -> screen.smoothScrollTo(0, 0), () -> openDiscovery(true),
                this::showKitchen, this::showSettings});

        if (!store.getBoolean(SPOTLIGHT_SEEN, false)) {
            content.post(() -> {
                if (!isDestroyed() && !editing && !showingSettings && !showingKitchen) {
                    runSpotlight(spotlightTargets);
                }
            });
        }
    }

    private LinearLayout actionTile(int titleRes, int descRes, int iconRes, int fillRes, int tintRes, Runnable click) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER_VERTICAL);
        tile.setMinimumHeight(dp(92));
        tile.setPadding(dp(14), dp(12), dp(14), dp(12));
        tile.setClickable(true);
        tile.setFocusable(true);
        tile.setBackground(new RippleDrawable(
            ColorStateList.valueOf(getColor(R.color.app_ripple)),
            shape(fillRes, 18, R.color.app_divider),
            shape(R.color.app_on_primary, 18, 0)
        ));
        ImageView iv = new ImageView(this);
        iv.setImageDrawable(icon(iconRes, tintRes));
        iv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(24), dp(24));
        iconLp.bottomMargin = dp(6);
        tile.addView(iv, iconLp);

        TextView title = heading(getString(titleRes), 15);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        tile.addView(title);

        TextView desc = text(getString(descRes), 12);
        desc.setTextColor(getColor(R.color.app_secondary));
        desc.setMaxLines(2);
        desc.setEllipsize(TextUtils.TruncateAt.END);
        desc.setPadding(0, dp(2), 0, 0);
        tile.addView(desc);

        tile.setOnClickListener(v -> click.run());
        return tile;
    }

    private String preferencesSummary(Preferences preferences) {
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < DIET_CODES.length; i++) {
            if (preferences.diets.contains(DIET_CODES[i])) {
                labels.add(DIET_LABELS[i]);
            }
        }
        if (!"none".equals(preferences.goal)) {
            String goalLabel = GOAL_LABELS[indexOf(GOAL_CODES, preferences.goal)];
            if ("high_protein".equals(preferences.goal)) {
                goalLabel += " · " + preferences.proteinTargetGrams + "g";
            }
            labels.add(goalLabel);
        }
        return labels.isEmpty() ? getString(R.string.edit) : String.join(" · ", labels);
    }

    private void showSkeletons(LinearLayout parent) {
        parent.removeAllViews();
        for (int rowIdx = 0; rowIdx < 2; rowIdx++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(-1, -2);
            if (rowIdx > 0) {
                rLp.topMargin = dp(12);
            }
            parent.addView(row, rLp);
            for (int col = 0; col < 2; col++) {
                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(dp(8), dp(8), dp(8), dp(12));
                card.setBackground(shape(R.color.app_panel, 18, R.color.app_divider));
                View img = new View(this);
                img.setBackground(shape(R.color.app_divider, 12, 0));
                card.addView(img, new LinearLayout.LayoutParams(-1, dp(104)));
                View line1 = new View(this);
                line1.setBackground(shape(R.color.app_divider, 6, 0));
                LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(-1, dp(14));
                l1.topMargin = dp(10);
                card.addView(line1, l1);
                View line2 = new View(this);
                line2.setBackground(shape(R.color.app_divider, 6, 0));
                LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(dp(84), dp(12));
                l2.topMargin = dp(6);
                card.addView(line2, l2);

                AlphaAnimation pulse = new AlphaAnimation(0.35f, 0.85f);
                pulse.setDuration(750);
                pulse.setRepeatMode(Animation.REVERSE);
                pulse.setRepeatCount(Animation.INFINITE);
                card.startAnimation(pulse);

                LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, -2, 1);
                if (col > 0) {
                    cLp.setMarginStart(dp(12));
                }
                row.addView(card, cLp);
            }
        }
    }

    private void loadIdeas(LinearLayout parent, Preferences preferences) {
        ScrollView origin = screen;
        ApiClient.WORKER.execute(() -> {
            List<JSONObject> recipes = new ArrayList<>();
            boolean fixture = false;
            try {
                String userId = Preferences.sync(api, store);
                fixture = "local-fixture".equals(api.health().optString("environment"));
                try {
                    JSONArray matches = api.browse(userId, 40, true).getJSONArray("results");
                    for (int i = 0; i < matches.length(); i++) {
                        recipes.add(matches.getJSONObject(i));
                    }
                } catch (ApiClient.HttpError error) {
                    if (error.status != 422) {
                        throw error;
                    }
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
                runOnUiThread(() -> {
                    if (!isDestroyed() && screen == origin) {
                        cachedCatalog = recipes;
                        catalogFixture = local;
                        renderCatalog(parent, preferences);
                    }
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (!isDestroyed() && screen == origin) {
                        parent.removeAllViews();
                        parent.addView(text(apiErrorMessage(error), LABEL));
                        addButton(parent, R.string.retry).setOnClickListener(view -> showHome());
                        addButton(parent, R.string.offline_preview).setOnClickListener(view -> openRecipe(0, "Kanda Poha"));
                    }
                });
            }
        });
    }

    private void renderCatalog(LinearLayout parent, Preferences preferences) {
        parent.removeAllViews();
        if (catalogFixture) {
            TextView localBadge = text(getString(R.string.local_catalog), 12);
            localBadge.setTextColor(getColor(R.color.app_secondary));
            localBadge.setPadding(0, 0, 0, dp(6));
            parent.addView(localBadge);
        }

        // Filter chip row
        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < FILTER_KEYS.length; i++) {
            final String key = FILTER_KEYS[i];
            boolean selected = key.equals(activeFilter);
            Button chip = new Button(this);
            chip.setText(FILTER_LABELS[i]);
            chip.setAllCaps(false);
            chip.setLetterSpacing(0);
            chip.setTextSize(13);
            chip.setTypeface(Typeface.DEFAULT, selected ? Typeface.BOLD : Typeface.NORMAL);
            chip.setTextColor(getColor(selected ? R.color.app_on_primary : R.color.app_ink));
            chip.setMinimumHeight(dp(40));
            chip.setMinHeight(dp(40));
            chip.setMinimumWidth(0);
            chip.setMinWidth(0);
            chip.setPadding(dp(14), dp(6), dp(14), dp(6));
            chip.setStateListAnimator(null);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(getColor(selected ? R.color.app_primary : R.color.app_panel));
            bg.setCornerRadius(dp(20));
            bg.setStroke(dp(1), getColor(selected ? R.color.app_primary : R.color.app_outline));
            chip.setBackground(new RippleDrawable(
                ColorStateList.valueOf(getColor(selected ? R.color.app_on_primary_ripple : R.color.app_ripple)),
                bg, shape(R.color.app_on_primary, 20, 0)
            ));
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(-2, -2);
            if (i > 0) {
                cLp.setMarginStart(dp(8));
            }
            chipRow.addView(chip, cLp);
            chip.setOnClickListener(v -> {
                activeFilter = key;
                renderCatalog(parent, preferences);
            });
        }
        chipScroll.addView(chipRow);
        parent.addView(chipScroll, new LinearLayout.LayoutParams(-1, -2));

        if ("all".equals(activeFilter) && !cachedCatalog.isEmpty()) {
            // Shelf 1: Picked for You
            List<JSONObject> picked = cachedCatalog.subList(0, Math.min(6, cachedCatalog.size()));
            renderShelf(parent, R.string.shelf_picked, picked);

            // Shelf 2: Quick (< 25 min)
            List<JSONObject> quick = new ArrayList<>();
            for (JSONObject r : cachedCatalog) {
                if (RecipePayload.minutes(r) > 0 && RecipePayload.minutes(r) <= 25) {
                    quick.add(r);
                }
                if (quick.size() >= 6) break;
            }
            if (!quick.isEmpty()) {
                renderShelf(parent, R.string.shelf_quick, quick);
            }

            // Shelf 3: Budget-Friendly
            List<JSONObject> budget = new ArrayList<>();
            for (JSONObject r : cachedCatalog) {
                if (!r.isNull("est_cost_inr") && r.optDouble("est_cost_inr", 0) > 0) {
                    budget.add(r);
                }
            }
            budget.sort(Comparator.comparingDouble(r -> r.optDouble("est_cost_inr", 9999)));
            if (!budget.isEmpty()) {
                renderShelf(parent, R.string.shelf_budget, budget.subList(0, Math.min(6, budget.size())));
            }
        }

        // Filtered 2-column grid
        List<JSONObject> filtered = filterCatalog(cachedCatalog, activeFilter);
        TextView gridTitle = heading(getString(R.string.shelf_all), 18);
        gridTitle.setPadding(0, dp(16), 0, dp(6));
        parent.addView(gridTitle);
        if (filtered.isEmpty()) {
            TextView empty = text(getString(R.string.no_recipe_ideas), BODY);
            empty.setTextColor(getColor(R.color.app_secondary));
            parent.addView(empty);
        } else {
            renderRecipeGrid(parent, filtered);
        }
    }

    private List<JSONObject> filterCatalog(List<JSONObject> source, String filter) {
        if ("all".equals(filter)) {
            return source;
        }
        List<JSONObject> out = new ArrayList<>();
        for (JSONObject r : source) {
            boolean match = switch (filter) {
                case "quick" -> RecipePayload.minutes(r) > 0 && RecipePayload.minutes(r) <= 25;
                case "budget" -> !r.isNull("est_cost_inr") && r.optDouble("est_cost_inr", 999) <= 120;
                case "vegetarian" -> hasTag(r, "diet_tags", "vegetarian") || hasTag(r, "diet_tags", "vegan");
                case "high_protein" -> hasTag(r, "health_tags", "high_protein")
                    || r.optString("title").toLowerCase(Locale.ROOT).contains("dal")
                    || r.optString("title").toLowerCase(Locale.ROOT).contains("paneer")
                    || r.optString("title").toLowerCase(Locale.ROOT).contains("chana")
                    || r.optString("title").toLowerCase(Locale.ROOT).contains("egg");
                default -> true;
            };
            if (match) {
                out.add(r);
            }
        }
        return out;
    }

    private static boolean hasTag(JSONObject recipe, String field, String value) {
        JSONArray arr = recipe.optJSONArray(field);
        if (arr == null) return false;
        for (int i = 0; i < arr.length(); i++) {
            if (value.equalsIgnoreCase(arr.optString(i))) return true;
        }
        return false;
    }

    private void renderShelf(LinearLayout parent, int titleRes, List<JSONObject> items) {
        TextView title = heading(getString(titleRes), 17);
        title.setPadding(0, dp(16), 0, dp(8));
        parent.addView(title);

        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < items.size(); i++) {
            JSONObject recipe = items.get(i);
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            makeRecipeTile(card, () -> openRecipe(recipe.optLong("id"), recipe.optString("title")));
            int photo = RecipePayload.photo(recipe);
            if (photo != 0) {
                foodPhoto(card, photo, 100, 0);
            } else {
                FrameLayout ph = new FrameLayout(this);
                ph.setBackground(shape(R.color.app_primary_container, 12, 0));
                ImageView phIcon = new ImageView(this);
                phIcon.setImageDrawable(icon(R.drawable.ic_dish, R.color.app_primary));
                phIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                ph.addView(phIcon, new FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER));
                card.addView(ph, new LinearLayout.LayoutParams(-1, dp(100)));
            }
            boolean caution = RecipePayload.caution(recipe);
            TextView badge = text(getString(caution ? R.string.unverified_title : R.string.verified_recipe), 11);
            badge.setTextColor(getColor(caution ? R.color.app_on_warning : R.color.app_primary));
            badge.setPaddingRelative(dp(4), dp(6), dp(4), 0);
            card.addView(badge);

            TextView name = text(recipe.optString("title"), 14);
            name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setPaddingRelative(dp(4), dp(2), dp(4), dp(2));
            card.addView(name);

            String meta = getString(R.string.recipe_minutes, RecipePayload.minutes(recipe));
            if (!recipe.isNull("est_cost_inr")) {
                meta += getString(R.string.recipe_cost, recipe.optDouble("est_cost_inr"));
            }
            TextView details = text(meta, 12);
            details.setTextColor(getColor(R.color.app_secondary));
            details.setPaddingRelative(dp(4), 0, dp(4), 0);
            card.addView(details);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(168), -2);
            if (i > 0) {
                lp.setMarginStart(dp(10));
            }
            row.addView(card, lp);
        }
        scroll.addView(row);
        parent.addView(scroll, new LinearLayout.LayoutParams(-1, -2));
    }

    private void renderRecipeGrid(LinearLayout parent, List<JSONObject> recipes) {
        boolean columns = getResources().getConfiguration().screenWidthDp >= 360
            && getResources().getConfiguration().fontScale <= 1.25f;
        int perRow = columns ? 2 : 1;
        for (int i = 0; i < recipes.size(); i += perRow) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rowSpace = new LinearLayout.LayoutParams(-1, -2);
            rowSpace.topMargin = dp(i == 0 ? 4 : 12);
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
                makeRecipeTile(slot, () -> openRecipe(recipe.optLong("id"), recipe.optString("title")));
                int photo = RecipePayload.photo(recipe);
                String imageUrl = recipe.optString("image_url", "");
                int cardPhotoHeight = columns ? 116 : 160;
                if (photo != 0 || imageUrl.startsWith("https://")) {
                    remoteFoodPhoto(slot, imageUrl, photo, cardPhotoHeight, 0);
                } else {
                    FrameLayout ph = new FrameLayout(this);
                    ph.setBackground(shape(R.color.app_primary_container, 12, 0));
                    ImageView phIcon = new ImageView(this);
                    phIcon.setImageDrawable(icon(R.drawable.ic_dish, R.color.app_primary));
                    ph.addView(phIcon, new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER));
                    slot.addView(ph, new LinearLayout.LayoutParams(-1, dp(columns ? 116 : 140)));
                }
                boolean caution = RecipePayload.caution(recipe);
                String cuisine = recipe.optString("cuisine", "").trim();
                String badge = getString(caution ? R.string.unverified_title : R.string.verified_recipe);
                if (!cuisine.isEmpty()) {
                    badge = cuisine + " · " + badge;
                }
                TextView source = text(badge, 11);
                source.setTextColor(getColor(caution ? R.color.app_on_warning : R.color.app_primary));
                source.setPaddingRelative(dp(4), dp(8), dp(4), 0);
                slot.addView(source);
                TextView name = text(recipe.optString("title"), 15);
                name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                name.setMaxLines(2);
                name.setEllipsize(TextUtils.TruncateAt.END);
                name.setPaddingRelative(dp(4), dp(2), dp(4), dp(2));
                slot.addView(name);
                String meta = getString(R.string.recipe_minutes, RecipePayload.minutes(recipe));
                if (!recipe.isNull("est_cost_inr")) {
                    meta += getString(R.string.recipe_cost, recipe.optDouble("est_cost_inr"));
                }
                TextView details = text(meta, 12);
                details.setTextColor(getColor(R.color.app_secondary));
                details.setPaddingRelative(dp(4), 0, dp(4), 0);
                slot.addView(details);
            }
        }
    }

    private void executeSearch(LinearLayout container, String query, Preferences preferences) {
        container.removeAllViews();
        container.addView(heading(getString(R.string.search_results_title, query), 18));
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(-1, -2);
        bLp.topMargin = dp(8);
        container.addView(body, bLp);
        showSkeletons(body);

        // Always render the Ask AI footer as its own sibling slot so it is guaranteed visible
        // for BOTH 0 matches AND >= 1 verified/fuzzy catalog matches.
        LinearLayout askAiSlot = new LinearLayout(this);
        askAiSlot.setOrientation(LinearLayout.VERTICAL);
        container.addView(askAiSlot, new LinearLayout.LayoutParams(-1, -2));
        addAskAiCard(askAiSlot, container, query, preferences);

        ScrollView origin = screen;
        ApiClient.WORKER.execute(() -> {
            List<JSONObject> results = new ArrayList<>();
            Exception failure = null;
            try {
                String userId = Preferences.sync(api, store);
                JSONArray matches = api.search(query, userId, 12, true).getJSONArray("results");
                for (int i = 0; i < matches.length(); i++) {
                    results.add(matches.getJSONObject(i));
                }
            } catch (Exception e) {
                failure = e;
            }
            Exception err = failure;
            runOnUiThread(() -> {
                if (isDestroyed() || screen != origin) return;
                clearAnimationsRecursive(body);
                body.removeAllViews();
                if (err != null) {
                    TextView errText = text(apiErrorMessage(err), LABEL);
                    errText.setTextColor(getColor(R.color.app_on_warning));
                    body.addView(errText);
                } else if (results.isEmpty()) {
                    TextView empty = text(getString(R.string.search_empty, query), 14);
                    empty.setTextColor(getColor(R.color.app_secondary));
                    empty.setPadding(0, 0, 0, dp(8));
                    body.addView(empty);
                } else {
                    renderRecipeGrid(body, results);
                }
                container.requestLayout();
            });
        });
    }

    private void clearAnimationsRecursive(View view) {
        view.clearAnimation();
        if (view instanceof android.view.ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                clearAnimationsRecursive(group.getChildAt(i));
            }
        }
    }

    private void addAskAiCard(LinearLayout parent, LinearLayout searchContainer, String query, Preferences preferences) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setBackground(shape(R.color.app_panel, 18, R.color.app_primary));
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(-1, -2);
        cLp.topMargin = dp(14);
        parent.addView(card, cLp);

        card.addView(heading(getString(R.string.ask_ai_title, query), 16));
        TextView desc = text(getString(R.string.ask_ai_body), 13);
        desc.setTextColor(getColor(R.color.app_secondary));
        desc.setPadding(0, dp(2), 0, dp(10));
        card.addView(desc);

        LinearLayout feedbackSlot = new LinearLayout(this);
        feedbackSlot.setOrientation(LinearLayout.VERTICAL);
        card.addView(feedbackSlot, new LinearLayout.LayoutParams(-1, -2));

        Button generate = pillButton(getString(R.string.generate_with_ai), true);
        card.addView(generate, new LinearLayout.LayoutParams(-1, -2));
        generate.setOnClickListener(v -> {
            generate.setEnabled(false);
            generate.setText(R.string.generating_ai);
            feedbackSlot.removeAllViews();
            ScrollView origin = screen;
            ApiClient.WORKER.execute(() -> {
                try {
                    String userId = Preferences.sync(api, store);
                    JSONObject res = api.discover(false, query, userId, preferences.language, null);
                    JSONArray matches = res.optJSONArray("matches");
                    JSONArray upgrades = res.optJSONArray("upgrade_matches");
                    JSONObject recipe = (matches != null && matches.length() > 0)
                        ? matches.getJSONObject(0)
                        : (upgrades != null && upgrades.length() > 0 ? upgrades.getJSONObject(0) : null);
                    runOnUiThread(() -> {
                        if (isDestroyed() || screen != origin) return;
                        generate.setEnabled(true);
                        generate.setText(R.string.generate_with_ai);
                        if (recipe != null && recipe.optLong("id") > 0) {
                            openRecipe(recipe.optLong("id"), recipe.optString("title"));
                        } else {
                            showFailsafeCard(feedbackSlot, searchContainer,
                                getString(R.string.no_matches), preferences);
                        }
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        if (isDestroyed() || screen != origin) return;
                        generate.setEnabled(true);
                        generate.setText(R.string.generate_with_ai);
                        showFailsafeCard(feedbackSlot, searchContainer, apiErrorMessage(e), preferences);
                    });
                }
            });
        });
    }

    private void showFailsafeCard(LinearLayout slot, LinearLayout searchContainer, String message, Preferences preferences) {
        slot.removeAllViews();
        LinearLayout amber = new LinearLayout(this);
        amber.setOrientation(LinearLayout.VERTICAL);
        amber.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(getColor(R.color.app_warning));
        bg.setCornerRadius(dp(14));
        bg.setStroke(dp(1), getColor(R.color.app_accent));
        amber.setBackground(bg);

        TextView title = heading(getString(R.string.failsafe_title), 15);
        title.setTextColor(getColor(R.color.app_on_warning));
        amber.addView(title);

        TextView body = text(message, 13);
        body.setTextColor(getColor(R.color.app_on_warning));
        body.setPadding(0, dp(3), 0, dp(8));
        amber.addView(body);

        TextView tryLabel = text(getString(R.string.failsafe_try), 12);
        tryLabel.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tryLabel.setTextColor(getColor(R.color.app_on_warning));
        amber.addView(tryLabel);

        FlowLayout chips = new FlowLayout(this, dp(8), dp(8));
        LinearLayout.LayoutParams chipsLp = new LinearLayout.LayoutParams(-1, -2);
        chipsLp.topMargin = dp(6);
        for (String suggestion : FAILSAFE_SUGGESTIONS) {
            Button chip = new Button(this);
            chip.setText(suggestion);
            chip.setAllCaps(false);
            chip.setLetterSpacing(0);
            chip.setTextSize(12);
            chip.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            chip.setTextColor(getColor(R.color.app_primary));
            chip.setMinimumHeight(dp(40));
            chip.setMinHeight(dp(40));
            chip.setMinimumWidth(0);
            chip.setMinWidth(0);
            chip.setPadding(dp(12), dp(6), dp(12), dp(6));
            chip.setStateListAnimator(null);
            chip.setBackground(shape(R.color.app_panel, 18, R.color.app_primary));
            chip.setOnClickListener(v -> {
                if (homeSearchInput != null) {
                    homeSearchInput.setText(suggestion);
                    homeSearchInput.setSelection(suggestion.length());
                }
                executeSearch(searchContainer, suggestion, preferences);
            });
            chips.addView(chip, new LinearLayout.LayoutParams(-2, -2));
        }
        amber.addView(chips, chipsLp);

        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(-1, -2);
        aLp.bottomMargin = dp(10);
        slot.addView(amber, aLp);
    }

    private void showKitchen() {
        editing = false;
        showingSettings = false;
        showingKitchen = true;
        dismissSpotlight();
        registerSecondaryBack(true);
        LinearLayout content = page(R.string.kitchen, null);
        long lastId = store.getLong(DiscoveryActivity.LAST_RECIPE, 0);
        String lastTitle = store.getString(DiscoveryActivity.LAST_RECIPE_TITLE, "").trim();

        if (lastId <= 0) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setGravity(Gravity.CENTER_HORIZONTAL);
            card.setPadding(dp(24), dp(32), dp(24), dp(28));
            card.setBackground(shape(R.color.app_panel, 24, R.color.app_divider));
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(-1, -2);
            cLp.topMargin = dp(20);
            content.addView(card, cLp);

            ImageView iconView = new ImageView(this);
            iconView.setImageDrawable(icon(R.drawable.ic_dish, R.color.app_primary));
            iconView.setBackground(shape(R.color.app_primary_container, 32, 0));
            iconView.setPadding(dp(16), dp(16), dp(16), dp(16));
            iconView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(dp(64), dp(64));
            iLp.bottomMargin = dp(16);
            card.addView(iconView, iLp);

            TextView title = heading(getString(R.string.kitchen_empty_title), 24);
            title.setTypeface(Typeface.create("serif", Typeface.BOLD));
            title.setGravity(Gravity.CENTER);
            card.addView(title);

            TextView body = text(getString(R.string.kitchen_empty_body), 14);
            body.setTextColor(getColor(R.color.app_secondary));
            body.setGravity(Gravity.CENTER);
            body.setLineSpacing(0f, 1.25f);
            body.setPadding(0, dp(8), 0, dp(20));
            card.addView(body);

            Button browse = pillButton(getString(R.string.kitchen_browse), true);
            browse.setOnClickListener(v -> showHome());
            card.addView(browse, new LinearLayout.LayoutParams(-1, -2));

            Button scan = pillButton(getString(R.string.scan_fridge), false);
            scan.setOnClickListener(v -> openDiscovery(true, DiscoveryActivity.TAKE_PHOTO));
            LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(-1, -2);
            sLp.topMargin = dp(10);
            card.addView(scan, sLp);
        } else {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(20), dp(20), dp(20), dp(20));
            card.setBackground(shape(R.color.app_panel, 24, R.color.app_primary));
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(-1, -2);
            cLp.topMargin = dp(16);
            content.addView(card, cLp);

            TextView badge = text(getString(R.string.kitchen_active_badge), 12);
            badge.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            badge.setTextColor(getColor(R.color.app_primary));
            badge.setBackground(shape(R.color.app_primary_container, 14, 0));
            badge.setPadding(dp(12), dp(5), dp(12), dp(5));
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(-2, -2);
            bLp.bottomMargin = dp(10);
            card.addView(badge, bLp);

            TextView title = heading(lastTitle.isEmpty() ? getString(R.string.resume_cooking) : lastTitle, 24);
            title.setTypeface(Typeface.create("serif", Typeface.BOLD));
            card.addView(title);

            TextView hint = text(getString(R.string.kitchen_active_hint), 14);
            hint.setTextColor(getColor(R.color.app_secondary));
            hint.setPadding(0, dp(6), 0, dp(18));
            card.addView(hint);

            Button resume = pillButton(getString(R.string.resume_cooking), true);
            resume.setOnClickListener(v -> openRecipe(lastId, lastTitle));
            card.addView(resume, new LinearLayout.LayoutParams(-1, -2));

            Button clear = pillButton(getString(R.string.kitchen_clear_session), false);
            clear.setOnClickListener(v -> {
                store.edit()
                    .remove(DiscoveryActivity.LAST_RECIPE)
                    .remove(DiscoveryActivity.LAST_RECIPE_TITLE)
                    .apply();
                showKitchen();
            });
            LinearLayout.LayoutParams clLp = new LinearLayout.LayoutParams(-1, -2);
            clLp.topMargin = dp(10);
            card.addView(clear, clLp);
        }

        navigation(actionArea(), new int[]{R.string.home, R.string.discover, R.string.cook, R.string.profile},
            new int[]{R.drawable.ic_home, R.drawable.ic_search, R.drawable.ic_dish, R.drawable.ic_profile},
            2, new Runnable[]{this::showHome, () -> openDiscovery(true), () -> screen.smoothScrollTo(0, 0),
                this::showSettings});
    }

    private void showSettings() {
        editing = false;
        showingSettings = true;
        showingKitchen = false;
        dismissSpotlight();
        registerSecondaryBack(true);
        Preferences preferences = Preferences.load(store);
        LinearLayout content = page(R.string.settings, this::showHome);
        LinearLayout settings = sectionCard(content, R.string.onboarding_title, 0);
        String languageName = LANGUAGE_LABELS[indexOf(LANGUAGE_CODES, preferences.language)];
        TextView summary = text(getString(R.string.saved_body, languageName), BODY);
        summary.setPadding(0, dp(4), 0, dp(10));
        settings.addView(summary);
        Button edit = pillButton(getString(R.string.edit), true);
        edit.setOnClickListener(view -> showPreferences(preferences));
        settings.addView(edit, new LinearLayout.LayoutParams(-1, -2));

        // Collapsed Developer & Diagnostics expandable card
        LinearLayout devCard = new LinearLayout(this);
        devCard.setOrientation(LinearLayout.VERTICAL);
        devCard.setPadding(dp(16), dp(14), dp(16), dp(14));
        devCard.setBackground(shape(R.color.app_panel, 20, R.color.app_divider));
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(-1, -2);
        dLp.topMargin = dp(14);
        content.addView(devCard, dLp);

        LinearLayout devHeader = new LinearLayout(this);
        devHeader.setOrientation(LinearLayout.HORIZONTAL);
        devHeader.setGravity(Gravity.CENTER_VERTICAL);
        devHeader.setMinimumHeight(dp(48));
        LinearLayout devCopy = new LinearLayout(this);
        devCopy.setOrientation(LinearLayout.VERTICAL);
        devCopy.addView(heading(getString(R.string.dev_diagnostics), 16));
        TextView devHint = text(getString(R.string.dev_diagnostics_hint), 12);
        devHint.setTextColor(getColor(R.color.app_secondary));
        devCopy.addView(devHint);
        devHeader.addView(devCopy, new LinearLayout.LayoutParams(0, -2, 1));
        TextView toggleIcon = text(diagnosticsExpanded ? "▲" : "▼", 13);
        toggleIcon.setTextColor(getColor(R.color.app_secondary));
        devHeader.addView(toggleIcon, new LinearLayout.LayoutParams(-2, -2));
        devCard.addView(devHeader, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout devBody = new LinearLayout(this);
        devBody.setOrientation(LinearLayout.VERTICAL);
        devBody.setVisibility(diagnosticsExpanded ? View.VISIBLE : View.GONE);
        TextView status = text("", LABEL);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        Button check = addButton(devBody, R.string.check_connection);
        devBody.addView(status);
        check.setOnClickListener(view -> checkBackend(screen, check, status));
        devCard.addView(devBody, new LinearLayout.LayoutParams(-1, -2));

        devHeader.setOnClickListener(v -> {
            diagnosticsExpanded = !diagnosticsExpanded;
            devBody.setVisibility(diagnosticsExpanded ? View.VISIBLE : View.GONE);
            toggleIcon.setText(diagnosticsExpanded ? "▲" : "▼");
        });
    }

    private void runSpotlight(View[] targets) {
        dismissSpotlight();
        List<SpotlightOverlay.Step> steps = new ArrayList<>();
        steps.add(new SpotlightOverlay.Step(targets[0],
            getString(R.string.spotlight_search_title), getString(R.string.spotlight_search_body)));
        steps.add(new SpotlightOverlay.Step(targets[1],
            getString(R.string.spotlight_scan_title), getString(R.string.spotlight_scan_body)));
        steps.add(new SpotlightOverlay.Step(targets[2],
            getString(R.string.spotlight_anjali_title), getString(R.string.spotlight_anjali_body)));
        steps.add(new SpotlightOverlay.Step(targets[3],
            getString(R.string.spotlight_lang_title), getString(R.string.spotlight_lang_body)));
        activeSpotlight = SpotlightOverlay.show(this, screen, steps, () -> {
            activeSpotlight = null;
            store.edit().putBoolean(SPOTLIGHT_SEEN, true).apply();
            if (screen != null) {
                screen.smoothScrollTo(0, 0);
            }
        });
    }

    private void dismissSpotlight() {
        if (activeSpotlight != null) {
            SpotlightOverlay overlay = activeSpotlight;
            activeSpotlight = null;
            overlay.finish();
        }
    }

    private void chooseLanguage(Preferences preferences) {
        showLanguageSheet(preferences.language, code -> {
            new Preferences(preferences.diets, preferences.allergens, preferences.goal, preferences.spice,
                preferences.sweetness, code, preferences.proteinTargetGrams).save(store);
            showHome();
        });
    }

    private void hideKeyboard(View view) {
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (imm != null) {
            imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
        }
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

    @Override
    protected void onPause() {
        if (anjaliOverlay != null) {
            anjaliOverlay.releaseRecorder();
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (anjaliOverlay != null) {
            anjaliOverlay.releaseRecorder();
            anjaliOverlay = null;
        }
        super.onDestroy();
    }

    private void openHomeAnjaliOverlay() {
        if (anjaliOverlay != null) {
            return;
        }
        android.view.ViewGroup host = findViewById(android.R.id.content);
        if (host == null) {
            return;
        }
        anjaliOverlay = AnjaliVoiceOverlay.forDiscovery(this, new AnjaliVoiceOverlay.Listener() {
            @Override
            public void onSubmitAudio(java.io.File audioFile) {
                dismissHomeAnjali();
                Intent intent = new Intent(MainActivity.this, DiscoveryActivity.class);
                intent.putExtra(DiscoveryActivity.EXTRA_INGREDIENT_MODE, true);
                intent.putExtra(DiscoveryActivity.EXTRA_AUTO_AUDIO_PATH, audioFile.getAbsolutePath());
                startActivity(intent);
            }

            @Override
            public void onQuickCommand(String commandText) {
                dismissHomeAnjali();
                Intent intent = new Intent(MainActivity.this, DiscoveryActivity.class);
                intent.putExtra(DiscoveryActivity.EXTRA_INGREDIENT_MODE, true);
                intent.putExtra(DiscoveryActivity.EXTRA_AUTO_QUERY, commandText);
                startActivity(intent);
            }

            @Override
            public void onRequestMicPermission() {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                    == PackageManager.PERMISSION_GRANTED) {
                    if (anjaliOverlay != null) {
                        anjaliOverlay.startRecording();
                    }
                } else {
                    requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_HOME_MIC_PERM);
                }
            }

            @Override
            public void onPickAudioFile() {
                Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("audio/*");
                picker.addCategory(Intent.CATEGORY_OPENABLE);
                try {
                    startActivityForResult(picker, PICK_HOME_AUDIO);
                } catch (android.content.ActivityNotFoundException ignored) {
                    if (anjaliOverlay != null) {
                        anjaliOverlay.showError(getString(R.string.picker_unavailable));
                    }
                }
            }

            @Override
            public void onDismiss() {
                anjaliOverlay = null;
                if (!editing && !showingSettings && !showingKitchen) {
                    registerSecondaryBack(false);
                }
            }
        });
        host.addView(anjaliOverlay, new android.view.ViewGroup.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.MATCH_PARENT
        ));
        anjaliOverlay.setAlpha(0f);
        anjaliOverlay.animate().alpha(1f).setDuration(160).start();
        registerSecondaryBack(true);
        // Auto-start hands-free VAD listening immediately on open.
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            anjaliOverlay.startRecording();
        } else {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_HOME_MIC_PERM);
        }
    }

    private void dismissHomeAnjali() {
        if (anjaliOverlay != null) {
            AnjaliVoiceOverlay overlay = anjaliOverlay;
            anjaliOverlay = null;
            overlay.dismiss();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_HOME_MIC_PERM && anjaliOverlay != null) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                anjaliOverlay.startRecording();
            } else {
                anjaliOverlay.showError(getString(R.string.anjali_mic_denied));
            }
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == PICK_HOME_AUDIO && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try (var in = getContentResolver().openInputStream(uri);
                 var out = new java.io.FileOutputStream(new java.io.File(getCacheDir(), "anjali_discover_pick"))) {
                if (in != null) {
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        out.write(buf, 0, n);
                    }
                    java.io.File picked = new java.io.File(getCacheDir(), "anjali_discover_pick");
                    dismissHomeAnjali();
                    Intent intent = new Intent(this, DiscoveryActivity.class);
                    intent.putExtra(DiscoveryActivity.EXTRA_INGREDIENT_MODE, true);
                    intent.putExtra(DiscoveryActivity.EXTRA_AUTO_AUDIO_PATH, picked.getAbsolutePath());
                    startActivity(intent);
                }
            } catch (Exception ignored) {
                if (anjaliOverlay != null) {
                    anjaliOverlay.showError(getString(R.string.upload_invalid));
                }
            }
        }
    }

    private void goBack() {
        if (anjaliOverlay != null) {
            dismissHomeAnjali();
        } else if (activeSpotlight != null) {
            dismissSpotlight();
        } else if (showingSettings || showingKitchen) {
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
    @SuppressLint("GestureBackNavigation")
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (anjaliOverlay != null || activeSpotlight != null || showingSettings || showingKitchen || editing) {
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

    private void openRecipe(long id, String title) {
        if (id > 0) {
            store.edit()
                .putLong(DiscoveryActivity.LAST_RECIPE, id)
                .putString(DiscoveryActivity.LAST_RECIPE_TITLE, title == null ? "" : title)
                .apply();
        }
        Intent intent = new Intent(this, DiscoveryActivity.class);
        intent.putExtra(DiscoveryActivity.EXTRA_RECIPE_ID, id);
        startActivity(intent);
    }

    private void syncProfile() {
        ApiClient.WORKER.execute(() -> {
            try {
                Preferences.sync(api, store);
            } catch (Exception ignored) {
                // Retried on next request.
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
