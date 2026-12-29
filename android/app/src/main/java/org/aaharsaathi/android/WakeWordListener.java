package org.aaharsaathi.android;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Log;

import java.util.ArrayList;
import java.util.Locale;

/**
 * Pure-SDK SpeechRecognizer wake-word listener scoped strictly to active Page.COOKING.
 * Includes anti-truncation partial debounce (650ms with command / 850ms bare),
 * per-session double-fire guard, and strict 250ms mic-release handoff before AudioRecord.
 */
final class WakeWordListener {
    private static final String TAG = "AaharWakeWord";
    private static final long RESTART_SOFT_MS = 700L;
    private static final long RESTART_HARD_MS = 1_500L;
    private static final long HANDOFF_RELEASE_MS = 250L;
    private static final long DEBOUNCE_WITH_CMD_MS = 650L;
    private static final long DEBOUNCE_BARE_MS = 850L;
    private static final int MAX_CONSECUTIVE_HARD_ERRORS = 3;

    private static final String[] WAKE_VARIANTS = {
        "hey anjali", "hi anjali", "ok anjali", "okay anjali",
        "hey angeli", "anjali", "anjalee", "anjli", "angeli", "aajali"
    };

    interface Listener {
        void onWakeDetected(String trailingCommand);
        void onPausedError(String message);
        void onUnavailable(String reason);
    }

    private final Context context;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private SpeechRecognizer recognizer;
    private boolean active;
    private boolean destroyed;
    private boolean wakeDispatched;
    private String pendingTrailingCommand = "";
    private int consecutiveHardErrors;

    private final Runnable startRunnable = this::startSession;
    private final Runnable debounceDispatchRunnable = () -> {
        if (!active || destroyed || wakeDispatched) return;
        dispatchWake(pendingTrailingCommand);
    };

    WakeWordListener(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    static boolean isAvailable(Context context) {
        boolean available = SpeechRecognizer.isRecognitionAvailable(context);
        Log.i(TAG, "SpeechRecognizer.isRecognitionAvailable=" + available);
        return available;
    }

    void start() {
        if (destroyed) return;
        if (!isAvailable(context)) {
            listener.onUnavailable("Recognition service unavailable.");
            return;
        }
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) {
            listener.onUnavailable("Microphone permission required.");
            return;
        }
        if (active) return;
        active = true;
        consecutiveHardErrors = 0;
        handler.removeCallbacks(startRunnable);
        startSession();
    }

    void pause() {
        active = false;
        wakeDispatched = false;
        pendingTrailingCommand = "";
        handler.removeCallbacks(startRunnable);
        handler.removeCallbacks(debounceDispatchRunnable);
        releaseRecognizer();
        Log.i(TAG, "Wake word paused and SpeechRecognizer released.");
    }

    void destroy() {
        destroyed = true;
        active = false;
        wakeDispatched = false;
        pendingTrailingCommand = "";
        handler.removeCallbacksAndMessages(null);
        releaseRecognizer();
        Log.i(TAG, "Wake word destroyed.");
    }

    private void startSession() {
        if (!active || destroyed) return;
        wakeDispatched = false;
        pendingTrailingCommand = "";
        handler.removeCallbacks(debounceDispatchRunnable);
        releaseRecognizer();
        try {
            SpeechRecognizer sr = SpeechRecognizer.createSpeechRecognizer(context);
            recognizer = sr;
            sr.setRecognitionListener(recognitionListener);
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            intent.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
            intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault());
            sr.startListening(intent);
            Log.i(TAG, "Wake word session started.");
        } catch (RuntimeException e) {
            Log.w(TAG, "Failed to start SpeechRecognizer: " + e.getMessage());
            scheduleRestart(RESTART_HARD_MS, true);
        }
    }

    private void releaseRecognizer() {
        if (recognizer != null) {
            SpeechRecognizer sr = recognizer;
            recognizer = null;
            try {
                sr.cancel();
            } catch (RuntimeException ignored) { }
            try {
                sr.destroy();
            } catch (RuntimeException ignored) { }
        }
    }

    private void scheduleRestart(long delayMs, boolean hardError) {
        if (!active || destroyed) return;
        handler.removeCallbacks(debounceDispatchRunnable);
        releaseRecognizer();
        if (hardError) {
            consecutiveHardErrors++;
            if (consecutiveHardErrors >= MAX_CONSECUTIVE_HARD_ERRORS) {
                active = false;
                Log.w(TAG, "Wake word paused after " + consecutiveHardErrors + " consecutive hard errors.");
                listener.onPausedError("Wake word paused — tap to retry");
                return;
            }
        } else {
            consecutiveHardErrors = 0;
        }
        handler.removeCallbacks(startRunnable);
        handler.postDelayed(startRunnable, delayMs);
    }

    private void dispatchWake(String trailingCommand) {
        if (wakeDispatched || destroyed) return;
        wakeDispatched = true;
        active = false;
        handler.removeCallbacks(startRunnable);
        handler.removeCallbacks(debounceDispatchRunnable);
        releaseRecognizer();
        final String cmd = trailingCommand == null ? "" : trailingCommand.trim();
        Log.i(TAG, "Wake dispatched! trailing='" + cmd + "' — waiting " + HANDOFF_RELEASE_MS + "ms for mic release.");
        handler.postDelayed(() -> {
            if (!destroyed) {
                listener.onWakeDetected(cmd);
            }
        }, HANDOFF_RELEASE_MS);
    }

    private void checkMatches(Bundle bundle, boolean isFinal) {
        if (!active || destroyed || wakeDispatched || bundle == null) return;
        ArrayList<String> matches = bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (matches == null || matches.isEmpty()) {
            if (isFinal) scheduleRestart(RESTART_SOFT_MS, false);
            return;
        }
        for (String raw : matches) {
            String normalized = normalize(raw);
            for (String variant : WAKE_VARIANTS) {
                int idx = normalized.indexOf(variant);
                if (idx >= 0) {
                    String trailing = normalized.substring(idx + variant.length()).trim();
                    if (isFinal) {
                        handler.removeCallbacks(debounceDispatchRunnable);
                        dispatchWake(trailing);
                    } else {
                        pendingTrailingCommand = trailing;
                        long debounceMs = trailing.isEmpty() ? DEBOUNCE_BARE_MS : DEBOUNCE_WITH_CMD_MS;
                        handler.removeCallbacks(debounceDispatchRunnable);
                        handler.postDelayed(debounceDispatchRunnable, debounceMs);
                        Log.d(TAG, "Partial wake match='" + variant + "' trailing='" + trailing
                            + "' debounce=" + debounceMs + "ms");
                    }
                    return;
                }
            }
        }
        if (isFinal) {
            scheduleRestart(RESTART_SOFT_MS, false);
        }
    }

    private static String normalize(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.ROOT)
            .replaceAll("[^a-z0-9\\s]", " ")
            .replaceAll("\\s+", " ")
            .trim();
    }

    private final RecognitionListener recognitionListener = new RecognitionListener() {
        @Override public void onReadyForSpeech(Bundle params) { }
        @Override public void onBeginningOfSpeech() { }
        @Override public void onRmsChanged(float rmsdB) { }
        @Override public void onBufferReceived(byte[] buffer) { }
        @Override public void onEndOfSpeech() { }
        @Override public void onEvent(int eventType, Bundle params) { }

        @Override
        public void onPartialResults(Bundle partialResults) {
            checkMatches(partialResults, false);
        }

        @Override
        public void onResults(Bundle results) {
            checkMatches(results, true);
        }

        @Override
        public void onError(int error) {
            if (!active || destroyed || wakeDispatched) return;
            Log.d(TAG, "SpeechRecognizer error code=" + error);
            switch (error) {
                case SpeechRecognizer.ERROR_NO_MATCH,
                     SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> scheduleRestart(RESTART_SOFT_MS, false);
                case SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                     SpeechRecognizer.ERROR_AUDIO,
                     SpeechRecognizer.ERROR_CLIENT -> scheduleRestart(RESTART_HARD_MS, true);
                case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS,
                     SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> {
                    active = false;
                    releaseRecognizer();
                    listener.onUnavailable("Error " + error);
                }
                default -> scheduleRestart(RESTART_HARD_MS, true);
            }
        }
    };
}
