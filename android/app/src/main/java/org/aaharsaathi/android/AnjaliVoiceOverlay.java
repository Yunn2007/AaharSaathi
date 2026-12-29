package org.aaharsaathi.android;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;

/**
 * Custom Siri/Bixby-inspired in-app "Hey Anjali" voice assistant bottom sheet
 * in the locked Basil & Oat Soft-Light theme.
 */
final class AnjaliVoiceOverlay extends FrameLayout {
    enum State { IDLE, LISTENING, THINKING, SPEAKING }

    interface Listener {
        void onSubmitAudio(File audioFile);
        void onQuickCommand(String commandText);
        void onRequestMicPermission();
        void onPickAudioFile();
        void onDismiss();
    }

    private final Context context;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final LinearLayout sheet;
    private final TextView statusText;
    private final LinearLayout transcriptBox;
    private final TextView transcriptText;
    private final TextView replyText;
    private final VoiceBarsView voiceBars;
    private final ImageButton micButton;
    private final File tempAudioFile;

    private MediaRecorder recorder;
    private State state = State.IDLE;
    private boolean dismissed;
    private long recordingStartMs;

    private final Runnable amplitudeTick = new Runnable() {
        @Override
        public void run() {
            if (dismissed) {
                return;
            }
            if (state == State.LISTENING) {
                float level = 0.25f;
                if (recorder != null) {
                    try {
                        int amp = recorder.getMaxAmplitude();
                        level = Math.max(0.18f, Math.min(1f, amp / 18000f));
                    } catch (IllegalStateException ignored) {
                        level = 0.22f;
                    }
                }
                voiceBars.pushAmplitude(level);
                handler.postDelayed(this, 60);
            } else if (state == State.THINKING || state == State.SPEAKING) {
                voiceBars.advancePhase();
                handler.postDelayed(this, 65);
            }
        }
    };

    AnjaliVoiceOverlay(Context context, int stepNumber, int totalSteps, Listener listener) {
        super(context);
        this.context = context;
        this.listener = listener;
        this.tempAudioFile = new File(context.getCacheDir(), "anjali_cmd.m4a");

        // Dimmed scrim; tapping outside sheet dismisses cleanly.
        View scrim = new View(context);
        scrim.setBackgroundColor(0x781C241E);
        scrim.setOnClickListener(v -> dismiss());
        addView(scrim, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // Bottom-anchored Soft Cream sheet.
        sheet = new LinearLayout(context);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(20), dp(16), dp(20), dp(24));
        sheet.setClickable(true);
        sheet.setElevation(dp(12));
        applySheetBorder(false);

        // Header row: Anjali badge + Step X of Y pill + ic_close dismiss (48x48dp)
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView badge = new TextView(context);
        badge.setText(R.string.anjali_badge);
        badge.setTextSize(12);
        badge.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        badge.setTextColor(context.getColor(R.color.app_primary));
        badge.setBackground(pillShape(R.color.app_primary_container, 14, 0, 0));
        badge.setPadding(dp(12), dp(5), dp(12), dp(5));
        header.addView(badge, new LinearLayout.LayoutParams(
            LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        TextView stepPill = new TextView(context);
        stepPill.setText(context.getString(R.string.step_count, stepNumber, totalSteps));
        stepPill.setTextSize(12);
        stepPill.setTextColor(context.getColor(R.color.app_secondary));
        stepPill.setBackground(pillShape(R.color.app_surface, 14, R.color.app_divider, 1));
        stepPill.setPadding(dp(10), dp(5), dp(10), dp(5));
        LinearLayout.LayoutParams stepLp = new LinearLayout.LayoutParams(
            LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        stepLp.setMarginStart(dp(8));
        header.addView(stepPill, stepLp);

        header.addView(new View(context), new LinearLayout.LayoutParams(0, 0, 1));

        ImageButton close = new ImageButton(context);
        Drawable closeIcon = context.getDrawable(R.drawable.ic_close).mutate();
        closeIcon.setTint(context.getColor(R.color.app_secondary));
        close.setImageDrawable(closeIcon);
        close.setContentDescription(context.getString(R.string.anjali_dismiss));
        close.setBackground(new RippleDrawable(
            ColorStateList.valueOf(context.getColor(R.color.app_ripple)),
            null,
            pillShape(R.color.app_on_primary, 24, 0, 0)
        ));
        close.setOnClickListener(v -> dismiss());
        header.addView(close, new LinearLayout.LayoutParams(dp(48), dp(48)));
        sheet.addView(header, new LinearLayout.LayoutParams(
            LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        // Animated 9-bar strip
        voiceBars = new VoiceBarsView(context);
        LinearLayout.LayoutParams barsLp = new LinearLayout.LayoutParams(
            LayoutParams.MATCH_PARENT, dp(56));
        barsLp.topMargin = dp(8);
        sheet.addView(voiceBars, barsLp);

        // Status prompt
        statusText = new TextView(context);
        statusText.setText(R.string.anjali_idle_hint);
        statusText.setTextSize(14);
        statusText.setGravity(Gravity.CENTER);
        statusText.setTextColor(context.getColor(R.color.app_secondary));
        statusText.setPadding(dp(8), dp(4), dp(8), dp(10));
        sheet.addView(statusText, new LinearLayout.LayoutParams(
            LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        // Rounded transcript + reply bubble
        transcriptBox = new LinearLayout(context);
        transcriptBox.setOrientation(LinearLayout.VERTICAL);
        transcriptBox.setPadding(dp(14), dp(12), dp(14), dp(12));
        transcriptBox.setBackground(pillShape(R.color.app_surface, 16, R.color.app_divider, 1));
        transcriptBox.setVisibility(View.GONE);

        transcriptText = new TextView(context);
        transcriptText.setTextSize(13);
        transcriptText.setTextColor(context.getColor(R.color.app_secondary));
        transcriptText.setVisibility(View.GONE);
        transcriptBox.addView(transcriptText);

        replyText = new TextView(context);
        replyText.setTextSize(15);
        replyText.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        replyText.setTextColor(context.getColor(R.color.app_ink));
        replyText.setPadding(0, dp(2), 0, 0);
        transcriptBox.addView(replyText);

        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(
            LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        boxLp.bottomMargin = dp(12);
        sheet.addView(transcriptBox, boxLp);

        // 64x64dp wet-hand-friendly circular Mic button
        micButton = new ImageButton(context);
        Drawable micIcon = context.getDrawable(R.drawable.ic_mic).mutate();
        micIcon.setTint(context.getColor(R.color.app_on_primary));
        micButton.setImageDrawable(micIcon);
        micButton.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        micButton.setContentDescription(context.getString(R.string.hey_anjali));
        applyMicStyle(false);
        micButton.setOnClickListener(v -> {
            if (state == State.LISTENING) {
                stopRecordingAndSubmit();
            } else if (state != State.THINKING) {
                listener.onRequestMicPermission();
            }
        });
        LinearLayout.LayoutParams micLp = new LinearLayout.LayoutParams(dp(64), dp(64));
        micLp.gravity = Gravity.CENTER_HORIZONTAL;
        micLp.topMargin = dp(4);
        micLp.bottomMargin = dp(14);
        sheet.addView(micButton, micLp);

        // Quick-tap command chips (crucial for noisy demo rooms / mic-denied devices)
        LinearLayout chipRow = new LinearLayout(context);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        chipRow.setGravity(Gravity.CENTER);
        String[] commands = {
            context.getString(R.string.anjali_cmd_next),
            context.getString(R.string.anjali_cmd_repeat),
            context.getString(R.string.anjali_cmd_timer)
        };
        for (int i = 0; i < commands.length; i++) {
            final String cmd = commands[i];
            Button chip = new Button(context);
            chip.setText(cmd);
            chip.setAllCaps(false);
            chip.setLetterSpacing(0);
            chip.setTextSize(12);
            chip.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            chip.setTextColor(context.getColor(R.color.app_primary));
            chip.setMinimumHeight(dp(44));
            chip.setMinHeight(dp(44));
            chip.setMinimumWidth(0);
            chip.setMinWidth(0);
            chip.setPadding(dp(10), dp(6), dp(10), dp(6));
            chip.setStateListAnimator(null);
            chip.setBackground(new RippleDrawable(
                ColorStateList.valueOf(context.getColor(R.color.app_ripple)),
                pillShape(R.color.app_primary_container, 20, R.color.app_primary, 1),
                pillShape(R.color.app_on_primary, 20, 0, 0)
            ));
            chip.setOnClickListener(v -> {
                if (state == State.LISTENING) {
                    releaseRecorder();
                }
                listener.onQuickCommand(cmd);
            });
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            if (i > 0) {
                cLp.setMarginStart(dp(8));
            }
            chipRow.addView(chip, cLp);
        }
        sheet.addView(chipRow, new LinearLayout.LayoutParams(
            LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        // Secondary "Send audio file" link for pre-recorded regional clips
        Button uploadLink = new Button(context);
        uploadLink.setText(R.string.anjali_send_audio);
        uploadLink.setAllCaps(false);
        uploadLink.setLetterSpacing(0);
        uploadLink.setTextSize(13);
        uploadLink.setTextColor(context.getColor(R.color.app_secondary));
        uploadLink.setMinimumHeight(dp(44));
        uploadLink.setStateListAnimator(null);
        uploadLink.setBackground(new RippleDrawable(
            ColorStateList.valueOf(context.getColor(R.color.app_ripple)),
            null,
            pillShape(R.color.app_on_primary, 20, 0, 0)
        ));
        uploadLink.setOnClickListener(v -> {
            if (state == State.LISTENING) {
                releaseRecorder();
            }
            listener.onPickAudioFile();
        });
        LinearLayout.LayoutParams uLp = new LinearLayout.LayoutParams(
            LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        uLp.gravity = Gravity.CENTER_HORIZONTAL;
        uLp.topMargin = dp(4);
        sheet.addView(uploadLink, uLp);

        LayoutParams sheetLp = new LayoutParams(
            LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        addView(sheet, sheetLp);
    }

    void startRecording() {
        releaseRecorder();
        deleteTempFile();
        try {
            MediaRecorder mr = Build.VERSION.SDK_INT >= 31
                ? new MediaRecorder(context)
                : new MediaRecorder();
            mr.setAudioSource(MediaRecorder.AudioSource.MIC);
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            mr.setAudioSamplingRate(16000);
            mr.setAudioEncodingBitRate(64000);
            mr.setOutputFile(tempAudioFile.getAbsolutePath());
            mr.prepare();
            mr.start();
            recorder = mr;
            recordingStartMs = System.currentTimeMillis();
            setState(State.LISTENING, context.getString(R.string.anjali_listening));
        } catch (IOException | RuntimeException e) {
            releaseRecorder();
            showError(context.getString(R.string.anjali_recorder_error));
        }
    }

    void stopRecordingAndSubmit() {
        if (recorder == null) {
            return;
        }
        long elapsed = System.currentTimeMillis() - recordingStartMs;
        boolean saved = false;
        try {
            recorder.stop();
            saved = tempAudioFile.isFile() && tempAudioFile.length() > 0 && elapsed > 300;
        } catch (RuntimeException ignored) {
            saved = false;
        } finally {
            releaseRecorder();
        }
        if (!saved) {
            deleteTempFile();
            showError(context.getString(R.string.anjali_recorder_error));
            return;
        }
        setState(State.THINKING, context.getString(R.string.anjali_thinking));
        listener.onSubmitAudio(tempAudioFile);
    }

    void setThinking(String transcript) {
        if (transcript != null && !transcript.isEmpty()) {
            transcriptBox.setVisibility(View.VISIBLE);
            transcriptText.setVisibility(View.VISIBLE);
            transcriptText.setText(context.getString(R.string.anjali_you_said, transcript));
            replyText.setText(R.string.anjali_thinking);
        }
        setState(State.THINKING, context.getString(R.string.anjali_thinking));
    }

    void showReply(String transcript, String reply) {
        transcriptBox.setVisibility(View.VISIBLE);
        if (transcript != null && !transcript.isEmpty()) {
            transcriptText.setVisibility(View.VISIBLE);
            transcriptText.setText(context.getString(R.string.anjali_you_said, transcript));
        } else {
            transcriptText.setVisibility(View.GONE);
        }
        replyText.setText(reply);
        replyText.setTextColor(context.getColor(R.color.app_ink));
        setState(State.SPEAKING, context.getString(R.string.anjali_idle_hint));
    }

    void showError(String message) {
        transcriptBox.setVisibility(View.VISIBLE);
        transcriptText.setVisibility(View.GONE);
        replyText.setText(message);
        replyText.setTextColor(context.getColor(R.color.app_on_warning));
        setState(State.IDLE, context.getString(R.string.anjali_idle_hint));
    }

    private void setState(State next, String status) {
        state = next;
        statusText.setText(status);
        boolean listening = next == State.LISTENING;
        applySheetBorder(listening);
        applyMicStyle(listening);
        voiceBars.setMode(next);
        handler.removeCallbacks(amplitudeTick);
        if (next == State.LISTENING || next == State.THINKING || next == State.SPEAKING) {
            handler.post(amplitudeTick);
        }
    }

    private void applySheetBorder(boolean listening) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(context.getColor(R.color.app_panel));
        float r = dp(24);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        bg.setStroke(dp(2), context.getColor(listening ? R.color.app_accent : R.color.app_primary));
        sheet.setBackground(bg);
    }

    private void applyMicStyle(boolean listening) {
        int fill = listening ? R.color.app_accent : R.color.app_primary;
        GradientDrawable bg = pillShape(fill, 32, 0, 0);
        micButton.setBackground(new RippleDrawable(
            ColorStateList.valueOf(context.getColor(R.color.app_on_primary_ripple)),
            bg, pillShape(R.color.app_on_primary, 32, 0, 0)
        ));
    }

    void releaseRecorder() {
        handler.removeCallbacks(amplitudeTick);
        if (recorder != null) {
            try {
                recorder.release();
            } catch (RuntimeException ignored) {
                // Already released.
            }
            recorder = null;
        }
        if (state == State.LISTENING) {
            state = State.IDLE;
            applySheetBorder(false);
            applyMicStyle(false);
            voiceBars.setMode(State.IDLE);
        }
    }

    void deleteTempFile() {
        if (tempAudioFile.exists()) {
            //noinspection ResultOfMethodCallIgnored
            tempAudioFile.delete();
        }
    }

    void dismiss() {
        if (dismissed) {
            return;
        }
        dismissed = true;
        releaseRecorder();
        deleteTempFile();
        ViewGroup parent = (ViewGroup) getParent();
        if (parent != null) {
            parent.removeView(this);
        }
        listener.onDismiss();
    }

    static byte[] readBytes(File file) throws IOException {
        try (FileInputStream in = new FileInputStream(file);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    private GradientDrawable pillShape(int fillRes, int radiusDp, int strokeRes, int strokeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(context.getColor(fillRes));
        d.setCornerRadius(dp(radiusDp));
        if (strokeRes != 0 && strokeDp > 0) {
            d.setStroke(dp(strokeDp), context.getColor(strokeRes));
        }
        return d;
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    /** 9 rounded vertical bars driven by live microphone amplitude or smooth wave phases. */
    private static final class VoiceBarsView extends View {
        private static final int BAR_COUNT = 9;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final float[] heights = {0.22f, 0.30f, 0.42f, 0.56f, 0.65f, 0.56f, 0.42f, 0.30f, 0.22f};
        private State mode = State.IDLE;
        private float phase;
        private final int accentColor;
        private final int primaryColor;

        VoiceBarsView(Context context) {
            super(context);
            accentColor = context.getColor(R.color.app_accent);
            primaryColor = context.getColor(R.color.app_primary);
        }

        void setMode(State next) {
            this.mode = next;
            if (next == State.IDLE) {
                for (int i = 0; i < BAR_COUNT; i++) {
                    float dist = Math.abs(i - 4) / 4f;
                    heights[i] = 0.20f + (1f - dist) * 0.12f;
                }
            }
            invalidate();
        }

        void pushAmplitude(float level) {
            phase += 0.55f;
            for (int i = 0; i < BAR_COUNT; i++) {
                float dist = Math.abs(i - 4) / 4f;
                float env = 1f - dist * 0.52f;
                float wave = (float) (0.5 + 0.5 * Math.sin(phase + i * 0.85));
                float target = Math.max(0.18f, Math.min(1f, (0.28f + 0.72f * level) * env * (0.65f + 0.35f * wave)));
                heights[i] = heights[i] * 0.45f + target * 0.55f;
            }
            invalidate();
        }

        void advancePhase() {
            phase += 0.48f;
            for (int i = 0; i < BAR_COUNT; i++) {
                float wave = (float) (0.5 + 0.5 * Math.sin(phase - i * 0.65));
                float target = mode == State.THINKING
                    ? (0.22f + 0.68f * wave)
                    : (0.24f + 0.28f * wave);
                heights[i] = heights[i] * 0.5f + target * 0.5f;
            }
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            float density = getResources().getDisplayMetrics().density;
            float barW = 7f * density;
            float gap = 8f * density;
            float totalW = BAR_COUNT * barW + (BAR_COUNT - 1) * gap;
            float startX = (w - totalW) / 2f;
            float maxBarH = h - 8f * density;
            float centerY = h / 2f;
            paint.setColor(mode == State.LISTENING ? accentColor : primaryColor);
            for (int i = 0; i < BAR_COUNT; i++) {
                float bh = Math.max(barW, heights[i] * maxBarH);
                float left = startX + i * (barW + gap);
                rect.set(left, centerY - bh / 2f, left + barW, centerY + bh / 2f);
                canvas.drawRoundRect(rect, barW / 2f, barW / 2f, paint);
            }
        }
    }
}
