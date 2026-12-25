package org.aaharsaathi.android;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

abstract class AppActivity extends Activity {
    static final int LABEL = 14;
    static final int BODY = 16;
    static final int TITLE = 20;
    static final int HEADLINE = 32;
    static final int TIMER = 40;
    private static final int MATCH = LinearLayout.LayoutParams.MATCH_PARENT;
    private static final int WRAP = LinearLayout.LayoutParams.WRAP_CONTENT;

    ScrollView screen;
    private LinearLayout root;
    private LinearLayout content;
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
        int extraWidth = Math.max(0, getResources().getConfiguration().screenWidthDp - 640);
        gutter = dp(20 + extraWidth / 2);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getColor(R.color.app_surface));
        root.addView(appBar(up), new LinearLayout.LayoutParams(MATCH, WRAP));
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

        TextView heading = heading(title, HEADLINE);
        heading.setPadding(0, 0, 0, dp(8));
        content.addView(heading);
        setContentView(root);
        return content;
    }

    private LinearLayout appBar(Runnable up) {
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setMinimumHeight(dp(56));
        bar.setPaddingRelative(up == null ? gutter : gutter - dp(12), 0, gutter, 0);
        if (up != null) {
            ImageButton button = new ImageButton(this);
            button.setImageDrawable(icon(R.drawable.ic_back, R.color.app_ink));
            button.setContentDescription(getString(R.string.navigate_up));
            button.setBackground(new RippleDrawable(ColorStateList.valueOf(getColor(R.color.app_ripple)),
                null, shape(R.color.app_on_primary, 24, 0)));
            button.setOnClickListener(view -> up.run());
            bar.addView(button, new LinearLayout.LayoutParams(dp(48), dp(48)));
        }
        TextView brand = heading(getString(R.string.app_name), TITLE);
        brand.setTextColor(getColor(R.color.app_primary));
        bar.addView(brand, new LinearLayout.LayoutParams(0, WRAP, 1));
        return bar;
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
        button.setAllCaps(false);
        button.setMinimumHeight(dp(48));
        button.setPaddingRelative(dp(16), dp(10), dp(16), dp(10));
        styleButton(button, primary ? R.color.app_primary : R.color.app_panel,
            primary ? R.color.app_on_primary : R.color.app_ink,
            primary ? 0 : R.color.app_outline, 24, primary);
        return button;
    }

    void choice(LinearLayout parent, int title, int detail, int symbol, boolean featured, Runnable open) {
        String name = getString(title);
        SpannableString label = new SpannableString(getString(R.string.discovery_choice, name, getString(detail)));
        int titleEnd = label.toString().indexOf(name) + name.length();
        int titleStart = titleEnd - name.length();
        label.setSpan(new RelativeSizeSpan((float) TITLE / LABEL), titleStart, titleEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        label.setSpan(new StyleSpan(Typeface.BOLD), titleStart, titleEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        Button choice = button("", false);
        choice.setText(label);
        choice.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        choice.setTypeface(Typeface.DEFAULT);
        choice.setPaddingRelative(dp(16), dp(18), dp(16), dp(18));
        choice.setCompoundDrawablePadding(dp(12));
        choice.setCompoundDrawablesRelativeWithIntrinsicBounds(
            icon(symbol, R.color.app_primary), null, icon(R.drawable.ic_forward, R.color.app_primary), null
        );
        styleButton(choice, featured ? R.color.app_primary_container : R.color.app_panel,
            R.color.app_ink, featured ? 0 : R.color.app_divider, 20, false);
        choice.setOnClickListener(view -> open.run());
        LinearLayout.LayoutParams space = new LinearLayout.LayoutParams(MATCH, WRAP);
        space.topMargin = dp(16);
        parent.addView(choice, space);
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
        LinearLayout.LayoutParams left = new LinearLayout.LayoutParams(0, WRAP, 1);
        left.setMarginEnd(dp(8));
        row.addView(first, left);
        row.addView(second, new LinearLayout.LayoutParams(0, WRAP, 1));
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
