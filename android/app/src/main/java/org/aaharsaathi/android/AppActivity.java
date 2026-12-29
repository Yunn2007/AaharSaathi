package org.aaharsaathi.android;

import android.app.Activity;
import android.animation.ValueAnimator;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Bundle;
import android.util.LruCache;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

abstract class AppActivity extends Activity {
    static final int LABEL = 14;
    static final int BODY = 16;
    static final int TITLE = 20;
    static final int HEADLINE = 32;
    private static final int MATCH = LinearLayout.LayoutParams.MATCH_PARENT;
    private static final int WRAP = LinearLayout.LayoutParams.WRAP_CONTENT;
    private static final ExecutorService IMAGE_LOADER = Executors.newFixedThreadPool(4);
    private static final LruCache<String, Bitmap> IMAGE_CACHE = new LruCache<>(16 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount() / 1024;
        }
    };

    ScrollView screen;
    private LinearLayout root;
    private LinearLayout content;
    private TextView barTitle;
    private int gutter;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
        } else {
            getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
    }

    LinearLayout page(int title) {
        return page(getString(title), null);
    }

    LinearLayout page(int title, Runnable up) {
        return page(getString(title), up);
    }

    LinearLayout page(String title, Runnable up) {
        return page(title, up, false);
    }

    LinearLayout editorialPage(String title, Runnable up) {
        return page(title, up, true);
    }

    LinearLayout homePage(String language, String languageCode, Runnable chooseLanguage) {
        LinearLayout body = page("", null, false);
        LinearLayout bar = (LinearLayout) root.getChildAt(0);
        boolean compact = getResources().getConfiguration().screenWidthDp < 360
            || getResources().getConfiguration().fontScale > 1.25f;
        Button select = button(compact ? languageCode.toUpperCase(java.util.Locale.ROOT) : language, false);
        select.setContentDescription(getString(R.string.saved_body, language));
        select.setOnClickListener(view -> chooseLanguage.run());
        bar.addView(select, new LinearLayout.LayoutParams(WRAP, WRAP));
        return body;
    }

    private LinearLayout page(String title, Runnable up, boolean editorial) {
        int extraWidth = Math.max(0, getResources().getConfiguration().screenWidthDp - 640);
        gutter = dp(20 + extraWidth / 2);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getColor(R.color.app_surface));
        root.addView(appBar(up), new LinearLayout.LayoutParams(MATCH, WRAP));
        View barRule = new View(this);
        barRule.setBackgroundColor(getColor(R.color.app_divider));
        root.addView(barRule, new LinearLayout.LayoutParams(MATCH, dp(1)));
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return insets;
            });
        }

        screen = new ScrollView(this);
        screen.setFillViewport(true);
        root.addView(screen, new LinearLayout.LayoutParams(MATCH, 0, 1));
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(gutter, dp(20), gutter, dp(24));
        screen.addView(content);

        if (!title.isEmpty()) {
            TextView heading = heading(title, HEADLINE);
            if (editorial) {
                heading.setTypeface(Typeface.create("serif", Typeface.NORMAL));
                heading.setTextSize(36);
            }
            heading.setPadding(0, 0, 0, dp(8));
            content.addView(heading);
        }
        setContentView(root);
        return content;
    }

    private LinearLayout appBar(Runnable up) {
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setMinimumHeight(dp(up == null ? 64 : 56));
        bar.setPaddingRelative(up == null ? gutter : gutter - dp(12), 0, gutter, 0);
        if (up != null) {
            appBarAction(bar, R.drawable.ic_back, R.string.navigate_up, up);
        }
        barTitle = heading(getString(R.string.app_name), up == null ? 26 : TITLE);
        barTitle.setTextColor(getColor(R.color.app_primary));
        bar.addView(barTitle, new LinearLayout.LayoutParams(0, WRAP, 1));
        return bar;
    }

    void appBarTitle(String title) {
        barTitle.setText(title);
        barTitle.setTextSize(LABEL);
        barTitle.setTextColor(getColor(R.color.app_ink));
        barTitle.setMaxLines(2);
    }

    void reveal(View view, int offset, long duration) {
        view.animate().cancel();
        if (!ValueAnimator.areAnimatorsEnabled()) {
            view.setAlpha(1f);
            view.setTranslationY(0f);
            return;
        }
        view.setAlpha(.65f);
        view.setTranslationY(dp(offset));
        view.animate().alpha(1f).translationY(0f).setDuration(duration)
            .setInterpolator(new DecelerateInterpolator(1.5f)).start();
    }

    void revealPage() {
        reveal(content, 7, 200);
    }

    void kitchenHero(LinearLayout parent, Runnable discover) {
        FrameLayout hero = new FrameLayout(this);
        hero.setBackground(shape(R.color.app_primary, 18, 0));
        hero.setClipToOutline(true);
        float extraScale = Math.max(0f, getResources().getConfiguration().fontScale - 1f);
        parent.addView(hero, new LinearLayout.LayoutParams(MATCH, dp(156 + Math.round(115 * extraScale))));

        ImageView photo = new ImageView(this);
        photo.setImageResource(R.drawable.kitchen_ingredients);
        photo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        photo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        hero.addView(photo, new FrameLayout.LayoutParams(MATCH, MATCH));
        View shade = new View(this);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            new int[]{0xF0162B20, 0x9E162B20, 0x30162B20}));
        hero.addView(shade, new FrameLayout.LayoutParams(MATCH, MATCH));

        LinearLayout copy = new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.setGravity(Gravity.BOTTOM);
        copy.setPaddingRelative(dp(16), dp(18), dp(16), dp(12));
        hero.addView(copy, new FrameLayout.LayoutParams(MATCH, MATCH));
        TextView question = heading(getString(R.string.kitchen_prompt), 27);
        question.setTypeface(Typeface.create("serif", Typeface.NORMAL));
        question.setTextColor(android.graphics.Color.WHITE);
        question.setShadowLayer(dp(3), 0, dp(1), 0xC0162B20);
        copy.addView(question, new LinearLayout.LayoutParams(MATCH, WRAP));
        Button useIngredients = button(getString(R.string.use_ingredients), false);
        LinearLayout.LayoutParams actionSpace = new LinearLayout.LayoutParams(WRAP, WRAP);
        actionSpace.topMargin = dp(8);
        copy.addView(useIngredients, actionSpace);
        useIngredients.setOnClickListener(view -> discover.run());
    }

    Button modeButton(int label, boolean selected) {
        Button mode = button(getString(label), false);
        styleButton(mode, selected ? R.color.app_primary_container : R.color.app_panel,
            selected ? R.color.app_primary : R.color.app_ink, selected ? R.color.app_primary : R.color.app_divider,
            12, false);
        mode.setSelected(selected);
        return mode;
    }

    void stepProgress(LinearLayout parent, int current, int total) {
        LinearLayout track = new LinearLayout(this);
        track.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        for (int index = 0; index < total; index++) {
            View segment = new View(this);
            segment.setBackground(shape(index < current ? R.color.app_primary : R.color.app_divider, 3, 0));
            LinearLayout.LayoutParams space = new LinearLayout.LayoutParams(0, dp(5), 1);
            if (index > 0) {
                space.setMarginStart(dp(4));
            }
            track.addView(segment, space);
        }
        parent.addView(track, new LinearLayout.LayoutParams(MATCH, WRAP));
    }

    private void appBarAction(LinearLayout bar, int symbol, int label, Runnable action) {
        ImageButton button = new ImageButton(this);
        button.setImageDrawable(icon(symbol, R.color.app_ink));
        button.setContentDescription(getString(label));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(getColor(R.color.app_ripple)),
            null, shape(R.color.app_on_primary, 24, 0)));
        button.setOnClickListener(view -> action.run());
        bar.addView(button, new LinearLayout.LayoutParams(dp(48), dp(48)));
    }

    void foodPhoto(LinearLayout parent, int drawable) {
        int contentWidth = getResources().getConfiguration().screenWidthDp - 40;
        foodPhoto(parent, drawable, Math.max(112, Math.min(232, Math.round(contentWidth / 1.85f))), 8);
    }

    void foodPhoto(LinearLayout parent, int drawable, int height, int topMargin) {
        ImageView photo = new ImageView(this);
        photo.setImageResource(drawable);
        photo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        photo.setBackground(shape(R.color.app_panel, 14, 0));
        photo.setClipToOutline(true);
        photo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams space = new LinearLayout.LayoutParams(MATCH, dp(height));
        space.topMargin = dp(topMargin);
        parent.addView(photo, space);
    }

    void remoteFoodPhoto(LinearLayout parent, String imageUrl, int fallbackDrawable, int height, int topMargin) {
        if (fallbackDrawable != 0) {
            foodPhoto(parent, fallbackDrawable, height, topMargin);
            return;
        }
        String url = imageUrl == null ? "" : imageUrl.trim();
        if (!url.startsWith("https://")) {
            return;
        }
        ImageView photo = new ImageView(this);
        photo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        photo.setBackground(shape(R.color.app_panel, 14, 0));
        photo.setClipToOutline(true);
        photo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams space = new LinearLayout.LayoutParams(MATCH, dp(height));
        space.topMargin = dp(topMargin);
        parent.addView(photo, space);

        Bitmap cached = IMAGE_CACHE.get(url);
        if (cached != null) {
            photo.setImageBitmap(cached);
            return;
        }
        photo.setTag(url);
        IMAGE_LOADER.execute(() -> {
            Bitmap bitmap = fetchBitmap(url);
            if (bitmap == null) {
                return;
            }
            IMAGE_CACHE.put(url, bitmap);
            runOnUiThread(() -> {
                if (!isDestroyed() && url.equals(photo.getTag())) {
                    photo.setImageBitmap(bitmap);
                }
            });
        });
    }

    private static Bitmap fetchBitmap(String imageUrl) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(imageUrl).openConnection();
            conn.setConnectTimeout(6_000);
            conn.setReadTimeout(8_000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0");
            if (conn.getResponseCode() != 200) {
                return null;
            }
            try (InputStream stream = conn.getInputStream();
                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = stream.read(buf)) != -1) {
                    if (out.size() + n > 4_000_000) {
                        return null;
                    }
                    out.write(buf, 0, n);
                }
                byte[] bytes = out.toByteArray();
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
                int sample = 1;
                while (Math.max(bounds.outWidth, bounds.outHeight) / sample > 800) {
                    sample *= 2;
                }
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inSampleSize = sample;
                return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
            }
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    void outlineInput(EditText field) {
        StateListDrawable frame = new StateListDrawable();
        frame.addState(new int[]{android.R.attr.state_focused},
            shape(R.color.app_panel, 12, R.color.app_primary));
        frame.addState(new int[0], shape(R.color.app_panel, 12, R.color.app_outline));
        field.setBackground(frame);
        field.setPaddingRelative(dp(16), dp(12), dp(16), dp(12));
    }

    LinearLayout actionArea() {
        if (getResources().getConfiguration().screenHeightDp < 420) {
            return content;
        }
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.VERTICAL);
        actions.setBackgroundColor(getColor(R.color.app_panel));
        actions.setPadding(gutter, dp(4), gutter, dp(12));
        View rule = new View(this);
        rule.setBackgroundColor(getColor(R.color.app_divider));
        root.addView(rule, new LinearLayout.LayoutParams(MATCH, dp(1)));
        root.addView(actions, new LinearLayout.LayoutParams(MATCH, WRAP));
        return actions;
    }

    LinearLayout group(LinearLayout parent, int title) {
        LinearLayout group = new LinearLayout(this);
        group.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams space = new LinearLayout.LayoutParams(MATCH, WRAP);
        space.topMargin = dp(24);
        parent.addView(group, space);
        TextView label = heading(getString(title), TITLE);
        label.setPadding(0, 0, 0, dp(4));
        group.addView(label);
        return group;
    }

    LinearLayout panel(LinearLayout parent, String title, int tone, int titleColor) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setBackground(shape(tone, 20, tone == R.color.app_panel ? R.color.app_divider : 0));
        LinearLayout.LayoutParams space = new LinearLayout.LayoutParams(MATCH, WRAP);
        space.topMargin = dp(12);
        parent.addView(card, space);
        TextView label = heading(title, TITLE);
        label.setTextColor(getColor(titleColor));
        label.setPadding(0, 0, 0, dp(4));
        card.addView(label);
        return card;
    }

    Button addButton(LinearLayout parent, int title) {
        return addButton(parent, title, false);
    }

    Button addButton(LinearLayout parent, int title, boolean primary) {
        Button button = button(getString(title), primary);
        LinearLayout.LayoutParams space = new LinearLayout.LayoutParams(MATCH, WRAP);
        space.topMargin = dp(8);
        parent.addView(button, space);
        return button;
    }

    Button button(String title, boolean primary) {
        Button button = new Button(this);
        button.setText(title);
        button.setTextSize(LABEL);
        button.setLetterSpacing(0);
        button.setAllCaps(false);
        button.setMinimumHeight(dp(48));
        button.setPaddingRelative(dp(16), dp(10), dp(16), dp(10));
        styleButton(button, primary ? R.color.app_primary : R.color.app_panel,
            primary ? R.color.app_on_primary : R.color.app_ink,
            primary ? 0 : R.color.app_outline, 12, primary);
        return button;
    }

    Button choice(int title, int detail, int symbol, int tone, Runnable open) {
        String name = getString(title);
        SpannableString label = new SpannableString(getString(R.string.discovery_choice, name, getString(detail)));
        int titleEnd = label.toString().indexOf(name) + name.length();
        int titleStart = titleEnd - name.length();
        label.setSpan(new RelativeSizeSpan(18f / LABEL), titleStart, titleEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        label.setSpan(new StyleSpan(Typeface.BOLD), titleStart, titleEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        label.setSpan(new android.text.style.ForegroundColorSpan(getColor(R.color.app_secondary)),
            titleEnd, label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        Button choice = button("", false);
        choice.setText(label);
        choice.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        choice.setTypeface(Typeface.DEFAULT);
        choice.setPaddingRelative(dp(12), dp(12), dp(12), dp(12));
        choice.setCompoundDrawablePadding(dp(8));
        choice.setCompoundDrawablesRelativeWithIntrinsicBounds(
            icon(symbol, R.color.app_primary), null, null, null
        );
        styleButton(choice, tone, R.color.app_ink, R.color.app_divider, 18, false);
        choice.setOnClickListener(view -> open.run());
        return choice;
    }

    void navigation(LinearLayout parent, int[] labels, int[] symbols, int selected, Runnable[] actions) {
        LinearLayout row = new LinearLayout(this);
        parent.addView(row, new LinearLayout.LayoutParams(MATCH, WRAP));
        for (int i = 0; i < labels.length; i++) {
            Button item = button(getString(labels[i]), false);
            item.setTextSize(12);
            item.setCompoundDrawablePadding(dp(3));
            item.setPadding(dp(2), dp(6), dp(2), dp(6));
            int ink = selected == i ? R.color.app_primary : R.color.app_secondary;
            item.setCompoundDrawablesWithIntrinsicBounds(null, icon(symbols[i], ink), null, null);
            styleButton(item, selected == i ? R.color.app_primary_container : R.color.app_panel,
                ink, 0, 12, false);
            item.setSelected(selected == i);
            Runnable action = actions[i];
            item.setOnClickListener(view -> action.run());
            row.addView(item, new LinearLayout.LayoutParams(0, WRAP, 1));
        }
    }

    void leadingIcon(Button button, int symbol) {
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(icon(symbol, R.color.app_primary), null, null, null);
        button.setCompoundDrawablePadding(dp(10));
    }

    void makeRecipeTile(LinearLayout tile, Runnable open) {
        StateListDrawable surface = new StateListDrawable();
        surface.addState(new int[]{android.R.attr.state_focused}, shape(R.color.app_panel, 20, R.color.app_primary));
        surface.addState(new int[0], shape(R.color.app_panel, 20, R.color.app_divider));
        tile.setBackground(new RippleDrawable(ColorStateList.valueOf(getColor(R.color.app_ripple)), surface, null));
        tile.setPadding(dp(8), dp(8), dp(8), dp(12));
        tile.setOnClickListener(view -> open.run());
        tile.setFocusable(true);
        if (Build.VERSION.SDK_INT >= 28) {
            tile.setScreenReaderFocusable(true);
        }
        tile.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View view, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(view, info);
                info.setClassName(Button.class.getName());
            }
        });
    }

    int apiError(Exception error) {
        if (error instanceof ApiClient.HttpError http) {
            return switch (http.status) {
                case 400, 422 -> R.string.api_invalid;
                case 403 -> R.string.safety_blocked;
                case 404 -> R.string.recipe_unavailable;
                case 413 -> R.string.upload_invalid;
                case 429 -> R.string.api_busy;
                default -> R.string.api_unavailable;
            };
        }
        return R.string.api_unavailable;
    }

    void actionPair(LinearLayout parent, Button first, Button second) {
        boolean stack = getResources().getConfiguration().fontScale > 1.25f
            || getResources().getConfiguration().screenWidthDp < 360;
        if (stack) {
            for (Button control : new Button[]{first, second}) {
                LinearLayout.LayoutParams space = new LinearLayout.LayoutParams(MATCH, WRAP);
                space.topMargin = dp(8);
                parent.addView(control, space);
            }
            return;
        }
        LinearLayout row = new LinearLayout(this);
        LinearLayout.LayoutParams rowSpace = new LinearLayout.LayoutParams(MATCH, WRAP);
        rowSpace.topMargin = dp(8);
        parent.addView(row, rowSpace);
        LinearLayout.LayoutParams left = new LinearLayout.LayoutParams(0, MATCH, 1);
        left.setMarginEnd(dp(8));
        row.addView(first, left);
        row.addView(second, new LinearLayout.LayoutParams(0, MATCH, 1));
    }

    private void styleButton(Button button, int fill, int foreground, int border, int radius, boolean primary) {
        int[] disabled = {-android.R.attr.state_enabled};
        int[] focused = {android.R.attr.state_focused};
        StateListDrawable background = new StateListDrawable();
        background.addState(disabled, shape(R.color.app_divider, radius, 0));
        background.addState(focused, shape(fill, radius, primary ? R.color.app_on_primary : R.color.app_primary));
        background.addState(new int[0], shape(fill, radius, border));
        int ripple = primary ? R.color.app_on_primary_ripple : R.color.app_ripple;
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(getColor(ripple)),
            background, shape(R.color.app_on_primary, radius, 0)));
        button.setTextColor(new ColorStateList(new int[][]{disabled, new int[0]},
            new int[]{getColor(R.color.app_secondary), getColor(foreground)}));
        button.setStateListAnimator(null);
    }

    private GradientDrawable shape(int fill, int radius, int stroke) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(getColor(fill));
        shape.setCornerRadius(dp(radius));
        if (stroke != 0) {
            shape.setStroke(dp(1), getColor(stroke));
        }
        return shape;
    }

    private Drawable icon(int icon, int color) {
        Drawable drawable = getDrawable(icon).mutate();
        drawable.setTint(getColor(color));
        return drawable;
    }

    TextView heading(String value, int size) {
        TextView view = text(value, size);
        view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        if (Build.VERSION.SDK_INT >= 28) {
            view.setAccessibilityHeading(true);
        }
        return view;
    }

    TextView text(String value, int size) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(getColor(R.color.app_ink));
        return view;
    }

    int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
