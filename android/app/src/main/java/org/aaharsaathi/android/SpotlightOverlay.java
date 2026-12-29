package org.aaharsaathi.android;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/**
 * Pure-Android Clash-of-Clans style spotlight tutorial overlay with a rounded-rect cutout,
 * accent glow ring, and floating Anjali speech-bubble card.
 */
final class SpotlightOverlay extends FrameLayout {
    record Step(View target, String title, String message) {}

    private final Activity activity;
    private final ScrollView scroller;
    private final List<Step> steps;
    private final Runnable onFinish;
    private final BackdropView backdrop;
    private final LinearLayout bubble;
    private final TextView stepBadge;
    private final TextView titleView;
    private final TextView bodyView;
    private final Button skipButton;
    private final Button nextButton;
    private int index;
    private boolean dismissed;

    SpotlightOverlay(Activity activity, ScrollView scroller, List<Step> steps, Runnable onFinish) {
        super(activity);
        this.activity = activity;
        this.scroller = scroller;
        this.steps = steps;
        this.onFinish = onFinish;

        setClickable(true);
        setFocusable(true);
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);

        backdrop = new BackdropView();
        addView(backdrop, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        bubble = new LinearLayout(activity);
        bubble.setOrientation(LinearLayout.VERTICAL);
        bubble.setPadding(dp(18), dp(16), dp(18), dp(14));
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(activity.getColor(R.color.app_panel));
        cardBg.setCornerRadius(dp(20));
        cardBg.setStroke(dp(2), activity.getColor(R.color.app_primary));
        bubble.setBackground(cardBg);
        bubble.setElevation(dp(8));

        stepBadge = new TextView(activity);
        stepBadge.setTextSize(11);
        stepBadge.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        stepBadge.setTextColor(activity.getColor(R.color.app_primary));
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setColor(activity.getColor(R.color.app_primary_container));
        badgeBg.setCornerRadius(dp(12));
        stepBadge.setBackground(badgeBg);
        stepBadge.setPadding(dp(10), dp(4), dp(10), dp(4));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
            LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        badgeLp.bottomMargin = dp(8);
        bubble.addView(stepBadge, badgeLp);

        titleView = new TextView(activity);
        titleView.setTextSize(18);
        titleView.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        titleView.setTextColor(activity.getColor(R.color.app_ink));
        bubble.addView(titleView);

        bodyView = new TextView(activity);
        bodyView.setTextSize(14);
        bodyView.setTextColor(activity.getColor(R.color.app_secondary));
        bodyView.setLineSpacing(0f, 1.25f);
        bodyView.setPadding(0, dp(4), 0, dp(12));
        bubble.addView(bodyView);

        LinearLayout actions = new LinearLayout(activity);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);

        Button skip = new Button(activity);
        skip.setText(R.string.spotlight_skip);
        skip.setAllCaps(false);
        skip.setLetterSpacing(0);
        skip.setTextSize(14);
        skip.setTextColor(activity.getColor(R.color.app_secondary));
        skip.setMinimumHeight(dp(44));
        skip.setMinimumWidth(0);
        skip.setPadding(dp(12), dp(8), dp(12), dp(8));
        skip.setStateListAnimator(null);
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(dp(20));
        skip.setBackground(new RippleDrawable(
            ColorStateList.valueOf(activity.getColor(R.color.app_ripple)), null, mask));
        skip.setOnClickListener(v -> finish());
        skipButton = skip;
        actions.addView(skip, new LinearLayout.LayoutParams(
            LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        actions.addView(new View(activity), new LinearLayout.LayoutParams(0, 0, 1));

        nextButton = new Button(activity);
        nextButton.setAllCaps(false);
        nextButton.setLetterSpacing(0);
        nextButton.setTextSize(14);
        nextButton.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        nextButton.setTextColor(activity.getColor(R.color.app_on_primary));
        nextButton.setMinimumHeight(dp(44));
        nextButton.setPadding(dp(20), dp(8), dp(20), dp(8));
        nextButton.setStateListAnimator(null);
        GradientDrawable nextBg = new GradientDrawable();
        nextBg.setColor(activity.getColor(R.color.app_primary));
        nextBg.setCornerRadius(dp(22));
        nextButton.setBackground(new RippleDrawable(
            ColorStateList.valueOf(activity.getColor(R.color.app_on_primary_ripple)), nextBg, nextBg));
        nextButton.setOnClickListener(v -> advance());
        actions.addView(nextButton, new LinearLayout.LayoutParams(
            LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        bubble.addView(actions, new LinearLayout.LayoutParams(
            LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        int bubbleWidth = Math.min(dp(360), activity.getResources().getDisplayMetrics().widthPixels - dp(32));
        addView(bubble, new LayoutParams(bubbleWidth, LayoutParams.WRAP_CONTENT));
    }

    static SpotlightOverlay show(Activity activity, ScrollView scroller, List<Step> steps, Runnable onFinish) {
        if (steps == null || steps.isEmpty()) {
            if (onFinish != null) {
                onFinish.run();
            }
            return null;
        }
        ViewGroup host = activity.findViewById(android.R.id.content);
        if (host == null) {
            return null;
        }
        // Remove any existing overlay before attaching a new one.
        for (int i = host.getChildCount() - 1; i >= 0; i--) {
            if (host.getChildAt(i) instanceof SpotlightOverlay existing) {
                host.removeViewAt(i);
            }
        }
        SpotlightOverlay overlay = new SpotlightOverlay(activity, scroller, steps, onFinish);
        host.addView(overlay, new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlay.setAlpha(0f);
        overlay.animate().alpha(1f).setDuration(180).start();
        overlay.renderStep();
        return overlay;
    }

    private void advance() {
        if (index + 1 >= steps.size()) {
            finish();
        } else {
            index++;
            renderStep();
        }
    }

    void finish() {
        if (dismissed) {
            return;
        }
        dismissed = true;
        ViewGroup parent = (ViewGroup) getParent();
        if (parent != null) {
            parent.removeView(this);
        }
        if (onFinish != null) {
            onFinish.run();
        }
    }

    private void renderStep() {
        Step step = steps.get(index);
        stepBadge.setText(activity.getString(R.string.spotlight_step, index + 1, steps.size()));
        titleView.setText(step.title());
        bodyView.setText(step.message());
        boolean isLast = index == steps.size() - 1;
        nextButton.setText(isLast ? R.string.spotlight_done : R.string.spotlight_next);
        skipButton.setVisibility(isLast ? View.GONE : View.VISIBLE);

        View target = step.target();
        if (target == null) {
            backdrop.setCutout(null);
            positionBubble(null);
            return;
        }
        if (scroller != null && isDescendant(scroller, target)) {
            int[] targetLoc = new int[2];
            int[] scrollLoc = new int[2];
            target.getLocationInWindow(targetLoc);
            scroller.getLocationInWindow(scrollLoc);
            int relTop = targetLoc[1] - scrollLoc[1] + scroller.getScrollY();
            int desiredScroll = Math.max(0, relTop - dp(88));
            scroller.smoothScrollTo(0, desiredScroll);
            postDelayed(() -> measureAndPlace(target), 220);
        } else {
            post(() -> measureAndPlace(target));
        }
    }

    private void measureAndPlace(View target) {
        if (dismissed || !isAttachedToWindow()) {
            return;
        }
        int[] overlayLoc = new int[2];
        int[] targetLoc = new int[2];
        getLocationInWindow(overlayLoc);
        target.getLocationInWindow(targetLoc);

        float pad = dp(6);
        float left = Math.max(dp(4), targetLoc[0] - overlayLoc[0] - pad);
        float top = Math.max(dp(4), targetLoc[1] - overlayLoc[1] - pad);
        float right = Math.min(getWidth() - dp(4), targetLoc[0] - overlayLoc[0] + target.getWidth() + pad);
        float bottom = Math.min(getHeight() - dp(4), targetLoc[1] - overlayLoc[1] + target.getHeight() + pad);

        RectF cutout = new RectF(left, top, right, bottom);
        backdrop.setCutout(cutout);
        positionBubble(cutout);
    }

    private void positionBubble(RectF cutout) {
        bubble.measure(
            MeasureSpec.makeMeasureSpec(bubble.getLayoutParams().width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        );
        int bw = bubble.getMeasuredWidth();
        int bh = bubble.getMeasuredHeight();
        int w = getWidth() > 0 ? getWidth() : activity.getResources().getDisplayMetrics().widthPixels;
        int h = getHeight() > 0 ? getHeight() : activity.getResources().getDisplayMetrics().heightPixels;
        int safeTop = dp(52);
        int safeBottom = dp(56);

        float x = (w - bw) / 2f;
        float y;
        if (cutout == null) {
            y = (h - bh) / 2f;
        } else {
            float centerY = cutout.centerY();
            if (centerY < h * 0.52f) {
                // Target in upper half -> place bubble BELOW.
                y = cutout.bottom + dp(14);
                if (y + bh > h - safeBottom) {
                    y = Math.max(safeTop, cutout.top - bh - dp(14));
                }
            } else {
                // Target in lower half -> place bubble ABOVE.
                y = cutout.top - bh - dp(14);
                if (y < safeTop) {
                    y = Math.min(h - safeBottom - bh, cutout.bottom + dp(14));
                }
            }
        }
        x = Math.max(dp(16), Math.min(x, w - bw - dp(16)));
        y = Math.max(safeTop, Math.min(y, h - bh - safeBottom));
        bubble.setX(x);
        bubble.setY(y);
    }

    private static boolean isDescendant(ViewGroup parent, View view) {
        View current = view;
        while (current != null) {
            if (current == parent) {
                return true;
            }
            if (current.getParent() instanceof View p) {
                current = p;
            } else {
                return false;
            }
        }
        return false;
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private final class BackdropView extends View {
        private final Paint dimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint clearPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private RectF cutout;

        BackdropView() {
            super(activity);
            setLayerType(LAYER_TYPE_SOFTWARE, null);
            dimPaint.setColor(0xCC0B140F);
            clearPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
            ringPaint.setStyle(Paint.Style.STROKE);
            ringPaint.setStrokeWidth(dp(3));
            ringPaint.setColor(activity.getColor(R.color.app_accent));
        }

        void setCutout(RectF rect) {
            this.cutout = rect;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            canvas.drawRect(0, 0, getWidth(), getHeight(), dimPaint);
            if (cutout != null) {
                float radius = dp(16);
                canvas.drawRoundRect(cutout, radius, radius, clearPaint);
                canvas.drawRoundRect(cutout, radius, radius, ringPaint);
            }
        }
    }
}
