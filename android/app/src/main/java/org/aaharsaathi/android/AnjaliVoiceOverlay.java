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
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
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
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Custom Siri/Bixby-inspired in-app "Hey Anjali" voice assistant bottom sheet.
 * Captures 16 kHz mono 16-bit PCM WAV directly via AudioRecord for 100% Sarvam Saaras v4
 * compatibility, paired with frame-accurate RMS Auto-VAD and optional hands-free loop.
 */
final class AnjaliVoiceOverlay extends FrameLayout {
    enum State { IDLE, CALIBRATING, WAITING_FOR_SPEECH, SPEAKING, THINKING, REPLIED }
    enum Mode { COOKING, DISCOVERY }

    private static final int SAMPLE_RATE = 16_000;
    private static final int CHANNELS = 1;
    private static final int BITS_PER_SAMPLE = 16;
    private static final int CALIBRATE_MS = 360;
    private static final long NO_SPEECH_TIMEOUT_MS = 7_000L;
    private static final long SILENCE_SUBMIT_MS = 1_400L;
    private static final long MAX_UTTERANCE_MS = 12_000L;
    private static final long REARM_ECHO_GUARD_MS = 500L;

    interface Listener {
        void onSubmitAudio(File audioFile);
        void onQuickCommand(String commandText);
        void onRequestMicPermission();
        void onPickAudioFile();
        void onDismiss();
    }

    private final Context context;
    private final Mode mode;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final LinearLayout sheet;
    private final TextView statusText;
    private final LinearLayout transcriptBox;
    private final TextView transcriptText;
    private final TextView replyText;
    private final VoiceBarsView voiceBars;
    private final ImageButton micButton;
    private final Button handsFreeToggle;
    private final File tempAudioFile;
    private final Runnable rearmRunnable;

    private final AtomicBoolean recording = new AtomicBoolean(false);
    private final AtomicBoolean stopAndSubmit = new AtomicBoolean(false);
    private Thread captureThread;
    private State state = State.IDLE;
    private boolean dismissed;
    private boolean handsFreeLoop = true;

    private final Runnable idleWaveTick = new Runnable() {
        @Override
        public void run() {
            if (dismissed) return;
            if (state == State.THINKING || state == State.REPLIED) {
                voiceBars.advancePhase(state == State.THINKING);
                handler.postDelayed(this, 65);
            }
        }
    };

    AnjaliVoiceOverlay(Context context, int stepNumber, int totalSteps, Listener listener) {
        this(context, Mode.COOKING, stepNumber, totalSteps, listener);
    }

    static AnjaliVoiceOverlay forDiscovery(Context context, Listener listener) {
        return new AnjaliVoiceOverlay(context, Mode.DISCOVERY, 0, 0, listener);
    }

    private AnjaliVoiceOverlay(Context context, Mode mode, int stepNumber, int totalSteps, Listener listener) {
        super(context);
        this.context = context;
        this.mode = mode;
        this.listener = listener;
        this.rearmRunnable = () -> {
            if (!dismissed && this.mode == Mode.COOKING && handsFreeLoop
                && (state == State.REPLIED || state == State.IDLE)) {
                this.listener.onRequestMicPermission();
            }
        };
        // Record directly to WAV (16 kHz mono PCM16) so Sarvam Saaras v4 STT always accepts it.
        this.tempAudioFile = new File(context.getCacheDir(),
            mode == Mode.DISCOVERY ? "anjali_discover.wav" : "anjali_cmd.wav");

        View scrim = new View(context);
        scrim.setBackgroundColor(0x781C241E);
        scrim.setOnClickListener(v -> dismiss());
        addView(scrim, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        sheet = new LinearLayout(context);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(20), dp(16), dp(20), dp(22));
        sheet.setClickable(true);
        sheet.setElevation(dp(12));
        applySheetBorder(false);

        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView badge = new TextView(context);
        badge.setText(mode == Mode.DISCOVERY ? R.string.anjali_discover_badge : R.string.anjali_badge);
        badge.setTextSize(12);
        badge.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        badge.setTextColor(context.getColor(R.color.app_primary));
        badge.setBackground(pillShape(R.color.app_primary_container, 14, 0, 0));
        badge.setPadding(dp(12), dp(5), dp(12), dp(5));
        header.addView(badge, new LinearLayout.LayoutParams(
            LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        if (mode == Mode.COOKING) {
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
        }

        header.addView(new View(context), new LinearLayout.LayoutParams(0, 0, 1));

        ImageButton close = new ImageButton(context);
        Drawable closeIcon = context.getDrawable(R.drawable.ic_close).mutate();
        closeIcon.setTint(context.getColor(R.color.app_secondary));
        close.setImageDrawable(closeIcon);
        close.setContentDescription(context.getString(R.string.anjali_dismiss));
        close.setBackground(new RippleDrawable(
            ColorStateList.valueOf(context.getColor(R.color.app_ripple)),
            null, pillShape(R.color.app_on_primary, 24, 0, 0)
        ));
        close.setOnClickListener(v -> dismiss());
        header.addView(close, new LinearLayout.LayoutParams(dp(48), dp(48)));
        sheet.addView(header, new LinearLayout.LayoutParams(
            LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        voiceBars = new VoiceBarsView(context);
        LinearLayout.LayoutParams barsLp = new LinearLayout.LayoutParams(
            LayoutParams.MATCH_PARENT, dp(56));
        barsLp.topMargin = dp(8);
        sheet.addView(voiceBars, barsLp);

        statusText = new TextView(context);
        statusText.setText(mode == Mode.DISCOVERY ? R.string.anjali_discover_hint : R.string.anjali_idle_hint);
        statusText.setTextSize(14);
        statusText.setGravity(Gravity.CENTER);
        statusText.setTextColor(context.getColor(R.color.app_secondary));
        statusText.setPadding(dp(8), dp(4), dp(8), dp(10));
        sheet.addView(statusText, new LinearLayout.LayoutParams(
            LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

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

        micButton = new ImageButton(context);
        Drawable micIcon = context.getDrawable(R.drawable.ic_mic).mutate();
        micIcon.setTint(context.getColor(R.color.app_on_primary));
        micButton.setImageDrawable(micIcon);
        micButton.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        micButton.setContentDescription(context.getString(R.string.hey_anjali));
        applyMicStyle(false);
        micButton.setOnClickListener(v -> {
            handler.removeCallbacks(rearmRunnable);
            if (recording.get()) {
                // Manual tap while listening stops & sends immediately!
                stopAndSubmit.set(true);
                recording.set(false);
            } else if (state != State.THINKING) {
                listener.onRequestMicPermission();
            }
        });
        LinearLayout.LayoutParams micLp = new LinearLayout.LayoutParams(dp(64), dp(64));
        micLp.gravity = Gravity.CENTER_HORIZONTAL;
        micLp.topMargin = dp(2);
        micLp.bottomMargin = dp(12);
        sheet.addView(micButton, micLp);

        if (mode == Mode.COOKING) {
            handsFreeToggle = new Button(context);
            handsFreeToggle.setAllCaps(false);
            handsFreeToggle.setLetterSpacing(0);
            handsFreeToggle.setTextSize(12);
            handsFreeToggle.setMinimumHeight(dp(36));
            handsFreeToggle.setMinHeight(dp(36));
            handsFreeToggle.setPadding(dp(14), dp(4), dp(14), dp(4));
            handsFreeToggle.setStateListAnimator(null);
            styleHandsFreeToggle();
            handsFreeToggle.setOnClickListener(v -> {
                handsFreeLoop = !handsFreeLoop;
                if (!handsFreeLoop) {
                    handler.removeCallbacks(rearmRunnable);
                }
                styleHandsFreeToggle();
            });
            LinearLayout.LayoutParams hfLp = new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            hfLp.gravity = Gravity.CENTER_HORIZONTAL;
            hfLp.bottomMargin = dp(12);
            sheet.addView(handsFreeToggle, hfLp);
        } else {
            handsFreeToggle = null;
        }

        String[] commands = mode == Mode.DISCOVERY
            ? new String[]{
                context.getString(R.string.anjali_discover_chip_1),
                context.getString(R.string.anjali_discover_chip_2),
                context.getString(R.string.anjali_discover_chip_3)
            }
            : new String[]{
                context.getString(R.string.anjali_cmd_next),
                context.getString(R.string.anjali_cmd_repeat),
                context.getString(R.string.anjali_cmd_timer)
            };

        AppActivity.FlowLayout chipFlow = new AppActivity.FlowLayout(context, dp(8), dp(8));
        for (String cmd : commands) {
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
            chip.setPadding(dp(12), dp(6), dp(12), dp(6));
            chip.setStateListAnimator(null);
            chip.setBackground(new RippleDrawable(
                ColorStateList.valueOf(context.getColor(R.color.app_ripple)),
                pillShape(R.color.app_primary_container, 20, R.color.app_primary, 1),
                pillShape(R.color.app_on_primary, 20, 0, 0)
            ));
            chip.setOnClickListener(v -> {
                handler.removeCallbacks(rearmRunnable);
                releaseRecorder();
                listener.onQuickCommand(cmd);
            });
            chipFlow.addView(chip, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        LinearLayout.LayoutParams flowWrapLp = new LinearLayout.LayoutParams(
            LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        flowWrapLp.gravity = Gravity.CENTER_HORIZONTAL;
        sheet.addView(chipFlow, flowWrapLp);

        Button uploadLink = new Button(context);
        uploadLink.setText(mode == Mode.DISCOVERY ? R.string.attach_voice_note : R.string.anjali_send_audio);
        uploadLink.setAllCaps(false);
        uploadLink.setLetterSpacing(0);
        uploadLink.setTextSize(13);
        uploadLink.setTextColor(context.getColor(R.color.app_secondary));
        uploadLink.setMinimumHeight(dp(44));
        uploadLink.setStateListAnimator(null);
        uploadLink.setBackground(new RippleDrawable(
            ColorStateList.valueOf(context.getColor(R.color.app_ripple)),
            null, pillShape(R.color.app_on_primary, 20, 0, 0)
        ));
        uploadLink.setOnClickListener(v -> {
            handler.removeCallbacks(rearmRunnable);
            releaseRecorder();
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

    private void styleHandsFreeToggle() {
        if (handsFreeToggle == null) return;
        String label = context.getString(R.string.anjali_handsfree_loop) + (handsFreeLoop ? " · ON" : " · OFF");
        handsFreeToggle.setText(label);
        handsFreeToggle.setTypeface(Typeface.DEFAULT, handsFreeLoop ? Typeface.BOLD : Typeface.NORMAL);
        handsFreeToggle.setTextColor(context.getColor(handsFreeLoop ? R.color.app_primary : R.color.app_secondary));
        handsFreeToggle.setBackground(new RippleDrawable(
            ColorStateList.valueOf(context.getColor(R.color.app_ripple)),
            pillShape(handsFreeLoop ? R.color.app_primary_container : R.color.app_surface,
                18, handsFreeLoop ? R.color.app_primary : R.color.app_divider, 1),
            pillShape(R.color.app_on_primary, 18, 0, 0)
        ));
    }

    boolean isHandsFreeLoopOn() {
        return mode == Mode.COOKING && handsFreeLoop;
    }

    void rearmListeningAfterSpeech() {
        if (dismissed || !isHandsFreeLoopOn()) return;
        handler.removeCallbacks(rearmRunnable);
        handler.postDelayed(rearmRunnable, REARM_ECHO_GUARD_MS);
    }

    void startRecording() {
        releaseRecorder();
        deleteTempFile();

        int minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minBuf <= 0) {
            showError(context.getString(R.string.anjali_recorder_error));
            return;
        }
        int bufSize = Math.max(minBuf * 2, 4096);
        final AudioRecord ar;
        try {
            ar = new AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufSize
            );
            if (ar.getState() != AudioRecord.STATE_INITIALIZED) {
                ar.release();
                showError(context.getString(R.string.anjali_recorder_error));
                return;
            }
            ar.startRecording();
        } catch (RuntimeException e) {
            showError(context.getString(R.string.anjali_recorder_error));
            return;
        }

        recording.set(true);
        stopAndSubmit.set(false);
        setState(State.CALIBRATING, context.getString(R.string.anjali_vad_waiting));

        captureThread = new Thread(() -> runPcmCaptureLoop(ar, bufSize), "anjali-wav-vad");
        captureThread.start();
    }

    private void runPcmCaptureLoop(AudioRecord ar, int bufSize) {
        short[] chunk = new short[bufSize / 2];
        ByteArrayOutputStream pcm = new ByteArrayOutputStream(SAMPLE_RATE * 2 * 4);
        long startMs = System.currentTimeMillis();
        long waitStartMs = startMs;
        long speechStartMs = 0L;
        long lastSpeechMs = 0L;
        double ambientSum = 0.0;
        int ambientFrames = 0;
        float speechThreshold = 700f;
        float silenceThreshold = 450f;
        int consecutiveSpeech = 0;
        State localState = State.CALIBRATING;
        boolean timedOut = false;

        try {
            while (recording.get() && !dismissed) {
                int read = ar.read(chunk, 0, chunk.length);
                if (read <= 0) {
                    continue;
                }
                long now = System.currentTimeMillis();

                // Append little-endian PCM16 samples
                for (int i = 0; i < read; i++) {
                    short s = chunk[i];
                    pcm.write(s & 0xFF);
                    pcm.write((s >> 8) & 0xFF);
                }

                // Compute RMS amplitude
                double sumSq = 0.0;
                for (int i = 0; i < read; i++) {
                    double v = chunk[i];
                    sumSq += v * v;
                }
                float rms = (float) Math.sqrt(sumSq / read);

                if (localState == State.CALIBRATING) {
                    ambientSum += rms;
                    ambientFrames++;
                    handler.post(() -> {
                        if (!dismissed) voiceBars.advancePhase(false);
                    });
                    if (now - startMs >= CALIBRATE_MS) {
                        float floor = (float) (ambientSum / Math.max(1, ambientFrames));
                        speechThreshold = clamp(floor * 2.2f, 450f, 3_500f);
                        silenceThreshold = speechThreshold * 0.65f;
                        waitStartMs = now;
                        localState = State.WAITING_FOR_SPEECH;
                        handler.post(() -> {
                            if (!dismissed && recording.get()) {
                                setState(State.WAITING_FOR_SPEECH, context.getString(R.string.anjali_vad_waiting));
                            }
                        });
                    }
                } else if (localState == State.WAITING_FOR_SPEECH) {
                    final float norm = Math.max(0.18f, Math.min(0.45f, rms / Math.max(1f, speechThreshold * 1.4f)));
                    handler.post(() -> {
                        if (!dismissed) voiceBars.pushAmplitude(norm, false);
                    });
                    if (rms >= speechThreshold) {
                        consecutiveSpeech++;
                        if (consecutiveSpeech >= 2) {
                            localState = State.SPEAKING;
                            speechStartMs = now;
                            lastSpeechMs = now;
                            handler.post(() -> {
                                if (!dismissed && recording.get()) {
                                    setState(State.SPEAKING, context.getString(R.string.anjali_vad_speaking));
                                }
                            });
                        }
                    } else {
                        consecutiveSpeech = 0;
                    }
                    if (now - waitStartMs >= NO_SPEECH_TIMEOUT_MS) {
                        timedOut = true;
                        break;
                    }
                } else {
                    // SPEAKING
                    final float level = Math.max(0.24f, Math.min(1f, rms / Math.max(1f, speechThreshold * 2.6f)));
                    handler.post(() -> {
                        if (!dismissed) voiceBars.pushAmplitude(level, true);
                    });
                    if (rms >= silenceThreshold) {
                        lastSpeechMs = now;
                    }
                    if (now - lastSpeechMs >= SILENCE_SUBMIT_MS || now - speechStartMs >= MAX_UTTERANCE_MS) {
                        stopAndSubmit.set(true);
                        break;
                    }
                }
            }
        } finally {
            recording.set(false);
            try {
                ar.stop();
            } catch (RuntimeException ignored) { }
            ar.release();
        }

        if (dismissed) {
            return;
        }
        if (timedOut || (!stopAndSubmit.get() && pcm.size() < SAMPLE_RATE)) {
            handler.post(() -> {
                if (!dismissed) {
                    deleteTempFile();
                    setState(State.IDLE, context.getString(R.string.anjali_vad_timeout));
                }
            });
            return;
        }

        byte[] pcmBytes = pcm.toByteArray();
        if (pcmBytes.length < 3200) { // < 0.1s
            handler.post(() -> {
                if (!dismissed) {
                    deleteTempFile();
                    setState(State.IDLE, context.getString(R.string.anjali_vad_timeout));
                }
            });
            return;
        }

        try {
            writeWavFile(tempAudioFile, pcmBytes, SAMPLE_RATE, CHANNELS, BITS_PER_SAMPLE);
        } catch (IOException e) {
            handler.post(() -> {
                if (!dismissed) showError(context.getString(R.string.anjali_recorder_error));
            });
            return;
        }

        handler.post(() -> {
            if (!dismissed) {
                setState(State.THINKING, context.getString(
                    mode == Mode.DISCOVERY ? R.string.anjali_finding : R.string.anjali_thinking));
                listener.onSubmitAudio(tempAudioFile);
            }
        });
    }

    private static void writeWavFile(File file, byte[] pcmData, int sampleRate, int channels, int bitsPerSample)
            throws IOException {
        int byteRate = sampleRate * channels * bitsPerSample / 8;
        int totalDataLen = pcmData.length + 36;
        byte[] header = new byte[44];
        header[0] = 'R'; header[1] = 'I'; header[2] = 'F'; header[3] = 'F';
        header[4] = (byte) (totalDataLen & 0xff);
        header[5] = (byte) ((totalDataLen >> 8) & 0xff);
        header[6] = (byte) ((totalDataLen >> 16) & 0xff);
        header[7] = (byte) ((totalDataLen >> 24) & 0xff);
        header[8] = 'W'; header[9] = 'A'; header[10] = 'V'; header[11] = 'E';
        header[12] = 'f'; header[13] = 'm'; header[14] = 't'; header[15] = ' ';
        header[16] = 16; header[17] = 0; header[18] = 0; header[19] = 0;
        header[20] = 1; header[21] = 0; // PCM
        header[22] = (byte) channels; header[23] = 0;
        header[24] = (byte) (sampleRate & 0xff);
        header[25] = (byte) ((sampleRate >> 8) & 0xff);
        header[26] = (byte) ((sampleRate >> 16) & 0xff);
        header[27] = (byte) ((sampleRate >> 24) & 0xff);
        header[28] = (byte) (byteRate & 0xff);
        header[29] = (byte) ((byteRate >> 8) & 0xff);
        header[30] = (byte) ((byteRate >> 16) & 0xff);
        header[31] = (byte) ((byteRate >> 24) & 0xff);
        header[32] = (byte) (channels * bitsPerSample / 8); header[33] = 0;
        header[34] = (byte) bitsPerSample; header[35] = 0;
        header[36] = 'd'; header[37] = 'a'; header[38] = 't'; header[39] = 'a';
        header[40] = (byte) (pcmData.length & 0xff);
        header[41] = (byte) ((pcmData.length >> 8) & 0xff);
        header[42] = (byte) ((pcmData.length >> 16) & 0xff);
        header[43] = (byte) ((pcmData.length >> 24) & 0xff);
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(header);
            out.write(pcmData);
        }
    }

    void setThinking(String transcript) {
        if (transcript != null && !transcript.isEmpty()) {
            transcriptBox.setVisibility(View.VISIBLE);
            transcriptText.setVisibility(View.VISIBLE);
            transcriptText.setText(context.getString(R.string.anjali_you_said, transcript));
            replyText.setText(mode == Mode.DISCOVERY ? R.string.anjali_finding : R.string.anjali_thinking);
        }
        setState(State.THINKING, context.getString(
            mode == Mode.DISCOVERY ? R.string.anjali_finding : R.string.anjali_thinking));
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
        setState(State.REPLIED, context.getString(
            mode == Mode.DISCOVERY ? R.string.anjali_discover_hint : R.string.anjali_idle_hint));
    }

    void showError(String message) {
        transcriptBox.setVisibility(View.VISIBLE);
        transcriptText.setVisibility(View.GONE);
        replyText.setText(message);
        replyText.setTextColor(context.getColor(R.color.app_on_warning));
        setState(State.IDLE, context.getString(
            mode == Mode.DISCOVERY ? R.string.anjali_discover_hint : R.string.anjali_idle_hint));
    }

    private void setState(State next, String status) {
        state = next;
        statusText.setText(status);
        boolean activeVoice = next == State.SPEAKING;
        applySheetBorder(activeVoice);
        applyMicStyle(activeVoice);
        voiceBars.setMode(next);
        handler.removeCallbacks(idleWaveTick);
        if (next == State.THINKING || next == State.REPLIED) {
            handler.post(idleWaveTick);
        }
    }

    private void applySheetBorder(boolean orange) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(context.getColor(R.color.app_panel));
        float r = dp(24);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        bg.setStroke(dp(2), context.getColor(orange ? R.color.app_accent : R.color.app_primary));
        sheet.setBackground(bg);
    }

    private void applyMicStyle(boolean orange) {
        int fill = orange ? R.color.app_accent : R.color.app_primary;
        GradientDrawable bg = pillShape(fill, 32, 0, 0);
        micButton.setBackground(new RippleDrawable(
            ColorStateList.valueOf(context.getColor(R.color.app_on_primary_ripple)),
            bg, pillShape(R.color.app_on_primary, 32, 0, 0)
        ));
    }

    void releaseRecorder() {
        handler.removeCallbacks(idleWaveTick);
        handler.removeCallbacks(rearmRunnable);
        stopAndSubmit.set(false);
        recording.set(false);
        captureThread = null;
        if (state == State.CALIBRATING || state == State.WAITING_FOR_SPEECH || state == State.SPEAKING) {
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
        if (dismissed) return;
        dismissed = true;
        releaseRecorder();
        if (mode != Mode.DISCOVERY) {
            deleteTempFile();
        }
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

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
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

        void pushAmplitude(float level, boolean speaking) {
            phase += speaking ? 0.58f : 0.32f;
            for (int i = 0; i < BAR_COUNT; i++) {
                float dist = Math.abs(i - 4) / 4f;
                float env = 1f - dist * 0.52f;
                float wave = (float) (0.5 + 0.5 * Math.sin(phase + i * 0.85));
                float target = Math.max(0.18f, Math.min(1f, (0.24f + 0.76f * level) * env * (0.65f + 0.35f * wave)));
                heights[i] = heights[i] * 0.45f + target * 0.55f;
            }
            invalidate();
        }

        void advancePhase(boolean traveling) {
            phase += traveling ? 0.48f : 0.30f;
            for (int i = 0; i < BAR_COUNT; i++) {
                float wave = (float) (0.5 + 0.5 * Math.sin(phase - i * 0.65));
                float target = traveling
                    ? (0.22f + 0.68f * wave)
                    : (0.22f + 0.26f * wave);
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
            paint.setColor(mode == State.SPEAKING ? accentColor : primaryColor);
            for (int i = 0; i < BAR_COUNT; i++) {
                float bh = Math.max(barW, heights[i] * maxBarH);
                float left = startX + i * (barW + gap);
                rect.set(left, centerY - bh / 2f, left + barW, centerY + bh / 2f);
                canvas.drawRoundRect(rect, barW / 2f, barW / 2f, paint);
            }
        }
    }
}
