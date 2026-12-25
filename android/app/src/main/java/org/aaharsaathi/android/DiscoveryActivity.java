package org.aaharsaathi.android;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.window.OnBackInvokedDispatcher;

import java.util.Locale;
import java.util.Set;

public final class DiscoveryActivity extends AppActivity {
    static final String EXTRA_INGREDIENT_MODE = "ingredient_mode";
    private static final int TAKE_PHOTO = 1;
    private static final int PICK_PHOTO = 2;
    private static final int RECORD_AUDIO = 3;
    private static final int PICK_AUDIO = 4;

    private enum Page { INPUT, RESULTS, RECIPE, COOKING, FINISHED }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable timerTick = this::updateTimer;
    private boolean ingredientMode;
    private Page currentPage = Page.INPUT;
    private int recipeIndex;
    private int stepIndex;
    private long[] deadlines;
    private String draft = "";
    private Uri attachmentUri;
    private Bitmap cameraPreview;
    private int attachmentLabel;
    private EditText input;
    private TextView timerText;
    private Button timerButton;
    private TextView feedback;
    private TextToSpeech speech;
    private boolean speechReady;
    private String pendingSpeech;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ingredientMode = getIntent().getBooleanExtra(EXTRA_INGREDIENT_MODE, false);
        if (state != null) {
            currentPage = Page.values()[state.getInt("page")];
            recipeIndex = state.getInt("recipe");
            stepIndex = state.getInt("step");
            deadlines = state.getLongArray("timers");
            draft = state.getString("draft", "");
            attachmentLabel = state.getInt("attachment_label");
            String uri = state.getString("attachment_uri");
            attachmentUri = uri == null ? null : Uri.parse(uri);
            cameraPreview = state.getParcelable("camera_preview");
        }
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::goBack
            );
        }
        render(currentPage);
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        captureDraft();
        state.putInt("page", currentPage.ordinal());
        state.putInt("recipe", recipeIndex);
        state.putInt("step", stepIndex);
        state.putLongArray("timers", deadlines);
        state.putString("draft", draft);
        state.putInt("attachment_label", attachmentLabel);
        if (attachmentUri != null) {
            state.putString("attachment_uri", attachmentUri.toString());
        }
        state.putParcelable("camera_preview", cameraPreview);
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateTimer();
    }

    @Override
    protected void onPause() {
        captureDraft();
        stopSpeech();
        handler.removeCallbacks(timerTick);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (speech != null) {
            speech.shutdown();
        }
        super.onDestroy();
    }

    @Override
    @SuppressLint("GestureBackNavigation") // Android 13+ uses the dispatcher registered in onCreate.
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (Build.VERSION.SDK_INT < 33) {
            goBack();
        }
    }

    private void goBack() {
        switch (currentPage) {
            case INPUT, FINISHED -> finish();
            case RESULTS -> render(Page.INPUT);
            case RECIPE -> render(Page.RESULTS);
            case COOKING -> render(Page.RECIPE);
        }
    }

    private void render(Page page) {
        captureDraft();
        handler.removeCallbacks(timerTick);
        stopSpeech();
        input = null;
        timerText = null;
        feedback = null;
        currentPage = page;
        switch (page) {
            case INPUT -> showInput();
            case RESULTS -> showResults();
            case RECIPE -> showRecipe();
            case COOKING -> showCooking();
            case FINISHED -> showFinished();
        }
    }

    private void showInput() {
        LinearLayout content = page(ingredientMode ? R.string.mode_ingredients : R.string.mode_dish, this::goBack);
        content.setFocusableInTouchMode(true);
        content.requestFocus();
        content.addView(text(getString(ingredientMode ? R.string.ingredients_intro : R.string.dish_intro), BODY));
        input = new EditText(this);
        input.setHint(ingredientMode ? R.string.ingredients_hint : R.string.dish_hint);
        input.setHintTextColor(getColor(R.color.app_secondary));
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(2_000)});
        input.setMinLines(2);
        input.setTextSize(BODY);
        input.setText(draft);
        content.addView(input, new LinearLayout.LayoutParams(-1, -2));
        addButton(content, R.string.sample_input).setOnClickListener(view ->
            input.setText(ingredientMode ? "moong dal, rice, cumin" : "tomato poha")
        );

        LinearLayout media = group(content, R.string.media_input);
        Button camera = button(getString(R.string.camera), false);
        Button gallery = button(getString(R.string.gallery), false);
        camera.setOnClickListener(view -> launch(
            new Intent(MediaStore.ACTION_IMAGE_CAPTURE), TAKE_PHOTO, R.string.camera_unavailable
        ));
        gallery.setOnClickListener(view -> pickFile("image/*", PICK_PHOTO));
        actionPair(media, camera, gallery);
        addButton(media, R.string.voice_note).setOnClickListener(view -> chooseVoiceNote());
        attachFeedback(media);

        if (attachmentLabel != 0) {
            LinearLayout attachment = panel(content, getString(attachmentLabel),
                R.color.app_primary_container, R.color.app_ink);
            if (cameraPreview != null) {
                ImageView image = new ImageView(this);
                image.setImageBitmap(cameraPreview);
                image.setAdjustViewBounds(true);
                image.setMaxHeight(dp(112));
                image.setScaleType(ImageView.ScaleType.FIT_START);
                image.setImportantForAccessibility(ImageView.IMPORTANT_FOR_ACCESSIBILITY_NO);
                attachment.addView(image, new LinearLayout.LayoutParams(-1, -2));
            }
            addButton(attachment, R.string.clear_attachment).setOnClickListener(view -> {
                attachmentUri = null;
                cameraPreview = null;
                attachmentLabel = 0;
                render(Page.INPUT);
            });
        }

        addButton(actionArea(), R.string.sample_results, true).setOnClickListener(view -> render(Page.RESULTS));
    }

    private void captureDraft() {
        if (input != null) {
            draft = input.getText().toString();
        }
    }

    private void chooseVoiceNote() {
        new AlertDialog.Builder(this)
            .setTitle(R.string.voice_note)
            .setPositiveButton(R.string.record_voice_note, (dialog, which) -> {
                Intent record = new Intent(MediaStore.Audio.Media.RECORD_SOUND_ACTION);
                if (!launch(record, RECORD_AUDIO, R.string.recorder_unavailable)) {
                    pickFile("audio/*", PICK_AUDIO);
                }
            })
            .setNegativeButton(R.string.attach_voice_note, (dialog, which) -> pickFile("audio/*", PICK_AUDIO))
            .show();
    }

    private void pickFile(String mime, int request) {
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType(mime);
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        launch(picker, request, R.string.picker_unavailable);
    }

    @SuppressWarnings("deprecation")
    private boolean launch(Intent intent, int request, int failure) {
        try {
            startActivityForResult(intent, request);
            return true;
        } catch (ActivityNotFoundException | SecurityException error) {
            showFeedback(failure);
            return false;
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK) {
            return;
        }
        Uri uri = data == null ? null : data.getData();
        Bundle extras = data == null ? null : data.getExtras();
        Object thumbnail = request == TAKE_PHOTO && extras != null ? extras.get("data") : null;
        Bitmap photo = thumbnail instanceof Bitmap bitmap ? bitmap : null;
        if (uri == null && photo == null) {
            showFeedback(R.string.attachment_failed);
            return;
        }
        attachmentUri = uri;
        cameraPreview = photo == null ? null : thumbnail(photo);
        attachmentLabel = switch (request) {
            case TAKE_PHOTO -> R.string.camera_photo_selected;
            case PICK_PHOTO -> R.string.gallery_photo_selected;
            default -> R.string.audio_selected;
        };
        render(Page.INPUT);
    }

    private static Bitmap thumbnail(Bitmap photo) {
        int maxSide = Math.max(photo.getWidth(), photo.getHeight());
        if (maxSide <= 192) {
            return photo;
        }
        float scale = 192f / maxSide;
        return Bitmap.createScaledBitmap(photo, Math.max(1, Math.round(photo.getWidth() * scale)),
            Math.max(1, Math.round(photo.getHeight() * scale)), true);
    }

    private void showResults() {
        LinearLayout content = page(R.string.results_title, this::goBack);
        TextView notice = text(getString(R.string.results_notice), LABEL);
        notice.setTextColor(getColor(R.color.app_secondary));
        content.addView(notice);
        resultCard(content, 0, ingredientMode ? R.string.cook_now : R.string.curated_example);
        resultCard(content, 1, ingredientMode ? R.string.upgrade : R.string.unverified_example);
    }

    private void resultCard(LinearLayout content, int index, int label) {
        PreviewCatalog.Recipe result = PreviewCatalog.recipe(ingredientMode, index);
        LinearLayout card = panel(content, result.title(), R.color.app_panel, R.color.app_ink);
        if (result.verified()) {
            card.addView(text(getString(label), LABEL));
        } else {
            TextView warning = text(getString(label), LABEL);
            warning.setTextColor(getColor(R.color.app_on_warning));
            card.addView(warning);
            card.addView(text(getString(R.string.unverified_body), LABEL));
        }
        if (result.missingIngredient() != null) {
            card.addView(text(getString(R.string.missing_ingredient, result.missingIngredient()), LABEL));
        }
        Button viewRecipe = addButton(card, R.string.view_recipe);
        viewRecipe.setText(getString(R.string.view_recipe, result.title()));
        viewRecipe.setOnClickListener(view -> {
            if (recipeIndex != index) {
                deadlines = null;
                stepIndex = 0;
            }
            recipeIndex = index;
            render(Page.RECIPE);
        });
    }

    private PreviewCatalog.Recipe recipe() {
        return PreviewCatalog.recipe(ingredientMode, recipeIndex);
    }

    private void showRecipe() {
        PreviewCatalog.Recipe recipe = recipe();
        LinearLayout content = page(recipe.title(), this::goBack);
        addCaution(content, recipe);
        LinearLayout ingredients = group(content, R.string.recipe_ingredients);
        for (String ingredient : recipe.ingredients()) {
            ingredients.addView(text(ingredient, BODY));
        }
        if (recipe.sampleSwap() != null) {
            panel(content, getString(R.string.sample_swap), R.color.app_primary_container, R.color.app_ink)
                .addView(text(recipe.sampleSwap(), BODY));
        }
        LinearLayout steps = group(content, R.string.recipe_steps);
        for (int i = 0; i < recipe.steps().length; i++) {
            steps.addView(text(getString(R.string.step_preview, i + 1, recipe.steps()[i].title()), BODY));
        }
        int action = deadlines == null ? R.string.start_cooking : R.string.resume_cooking;
        addButton(actionArea(), action, true).setOnClickListener(view -> {
            if (deadlines == null) {
                deadlines = new long[recipe.steps().length];
                stepIndex = 0;
            }
            render(Page.COOKING);
        });
    }

    private void addCaution(LinearLayout parent, PreviewCatalog.Recipe recipe) {
        if (!recipe.verified()) {
            LinearLayout warning = panel(parent, getString(R.string.unverified_title),
                R.color.app_warning, R.color.app_on_warning);
            TextView message = text(getString(R.string.unverified_body), BODY);
            message.setTextColor(getColor(R.color.app_on_warning));
            warning.addView(message);
        }
    }

    private void showCooking() {
        PreviewCatalog.Recipe recipe = recipe();
        PreviewCatalog.Step step = recipe.steps()[stepIndex];
        LinearLayout content = page(getString(R.string.step_count, stepIndex + 1, recipe.steps().length), this::goBack);
        ProgressBar progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(recipe.steps().length);
        progress.setProgress(stepIndex + 1);
        progress.setProgressTintList(ColorStateList.valueOf(getColor(R.color.app_primary)));
        progress.setProgressBackgroundTintList(ColorStateList.valueOf(getColor(R.color.app_divider)));
        progress.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        content.addView(progress, new LinearLayout.LayoutParams(-1, dp(8)));
        addCaution(content, recipe);
        TextView instructionTitle = heading(step.title(), TITLE);
        instructionTitle.setPadding(0, dp(24), 0, dp(4));
        content.addView(instructionTitle);
        content.addView(text(step.instruction(), TITLE));
        addButton(content, R.string.read_step).setOnClickListener(view -> readAloud(step.instruction()));
        attachFeedback(content);
        if (step.timerSeconds() > 0) {
            LinearLayout timer = panel(content, getString(R.string.timer_title),
                R.color.app_primary_container, R.color.app_ink);
            timerText = text("", TIMER);
            timerText.setFontFeatureSettings("tnum");
            timer.addView(timerText);
            timerButton = addButton(timer, R.string.timer_start);
            timerButton.setOnClickListener(view -> {
                deadlines[stepIndex] = SystemClock.elapsedRealtime() + step.timerSeconds() * 1000L;
                updateTimer();
            });
            addButton(timer, R.string.timer_reset).setOnClickListener(view -> {
                deadlines[stepIndex] = 0;
                updateTimer();
            });
        }
        boolean last = stepIndex == recipe.steps().length - 1;
        Button next = button(getString(last ? R.string.finish_cooking : R.string.next_step), true);
        next.setOnClickListener(view -> {
                if (last) {
                    deadlines = null;
                    render(Page.FINISHED);
                } else {
                    stepIndex++;
                    render(Page.COOKING);
                }
            });
        Button previous = button(getString(R.string.previous_step), false);
        previous.setEnabled(stepIndex > 0);
        previous.setOnClickListener(view -> {
            stepIndex--;
            render(Page.COOKING);
        });
        actionPair(actionArea(), previous, next);
        updateTimer();
    }

    private void updateTimer() {
        handler.removeCallbacks(timerTick);
        if (timerText == null || deadlines == null) {
            return;
        }
        long deadline = deadlines[stepIndex];
        long millis = Math.max(0, deadline - SystemClock.elapsedRealtime());
        long seconds = deadline == 0 ? recipe().steps()[stepIndex].timerSeconds() : (millis + 999) / 1000;
        timerText.setText(seconds == 0 ? getString(R.string.timer_done)
            : getString(R.string.timer_time, seconds / 60, seconds % 60));
        int label = R.string.timer_start;
        if (deadline != 0) {
            label = millis > 0 ? R.string.timer_running : R.string.timer_restart;
        }
        timerButton.setText(label);
        timerButton.setEnabled(millis == 0);
        if (millis > 0) {
            handler.postDelayed(timerTick, (millis - 1) % 1000 + 1);
        }
    }

    private void showFinished() {
        LinearLayout content = page(R.string.cooking_done);
        content.addView(text(getString(R.string.done_body, recipe().title()), BODY));
        addCaution(content, recipe());
        addButton(actionArea(), R.string.back_home, true).setOnClickListener(view -> finish());
    }

    private void readAloud(String instruction) {
        if (speechReady) {
            speak(instruction);
            return;
        }
        pendingSpeech = instruction;
        if (speech == null) {
            showFeedback(R.string.speech_loading);
            speech = new TextToSpeech(this, status -> handler.post(() -> configureSpeech(status)));
        }
    }

    private void configureSpeech(int status) {
        if (isDestroyed()) {
            return;
        }
        if (status == TextToSpeech.SUCCESS) {
            Set<Voice> voices = speech.getVoices();
            if (voices != null) {
                for (Voice voice : voices) {
                    if (Locale.ENGLISH.getLanguage().equals(voice.getLocale().getLanguage())
                        && !voice.isNetworkConnectionRequired()
                        && !voice.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)
                        && speech.setVoice(voice) == TextToSpeech.SUCCESS) {
                        speechReady = true;
                        break;
                    }
                }
            }
        }
        String instruction = pendingSpeech;
        pendingSpeech = null;
        if (!speechReady) {
            speech.shutdown();
            speech = null;
            if (instruction != null) {
                showFeedback(R.string.speech_unavailable);
            }
        } else if (instruction != null) {
            speak(instruction);
        }
    }

    private void speak(String instruction) {
        if (speech.speak(instruction, TextToSpeech.QUEUE_FLUSH, null, "recipe-step") == TextToSpeech.ERROR) {
            showFeedback(R.string.speech_unavailable);
        } else if (feedback != null) {
            feedback.setVisibility(View.GONE);
        }
    }

    private void attachFeedback(LinearLayout parent) {
        feedback = text("", LABEL);
        feedback.setTextColor(getColor(R.color.app_secondary));
        feedback.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        feedback.setPadding(0, dp(8), 0, 0);
        feedback.setVisibility(View.GONE);
        parent.addView(feedback);
    }

    private void showFeedback(int message) {
        if (feedback != null) {
            feedback.setText(message);
            feedback.setVisibility(View.VISIBLE);
        }
    }

    private void stopSpeech() {
        pendingSpeech = null;
        if (speechReady) {
            speech.stop();
        }
    }
}
