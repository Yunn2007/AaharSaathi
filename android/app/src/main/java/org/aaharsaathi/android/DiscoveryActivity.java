package org.aaharsaathi.android;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.MediaPlayer;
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
import android.util.Base64;
import android.view.View;
import android.view.ViewGroup;
import android.view.Gravity;
import android.view.Window;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.window.OnBackInvokedDispatcher;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.Locale;
import java.util.Set;

import org.json.JSONArray;
import org.json.JSONObject;

public final class DiscoveryActivity extends AppActivity {
    static final String EXTRA_INGREDIENT_MODE = "ingredient_mode";
    static final String EXTRA_RECIPE_ID = "recipe_id";
    static final String EXTRA_INPUT_ACTION = "input_action";
    static final String EXTRA_AUTO_AUDIO_PATH = "auto_audio_path";
    static final String EXTRA_AUTO_QUERY = "auto_query";
    static final String LAST_RECIPE = "last_recipe_id:" + BuildConfig.API_BASE_URL;
    static final String LAST_RECIPE_TITLE = "last_recipe_title:" + BuildConfig.API_BASE_URL;
    static final int TAKE_PHOTO = 1;
    static final int VOICE_PICKER = 5;
    private static final int PICK_PHOTO = 2;
    private static final int PICK_AUDIO = 4;
    private static final int REQ_RECORD_AUDIO_PERM = 101;
    private static final int PICK_ANJALI_AUDIO = 102;

    private enum Page { INPUT, RESULTS, RECIPE, COOKING, FINISHED }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable timerTick = this::updateTimer;
    private final ApiClient api = new ApiClient(BuildConfig.API_BASE_URL);
    private SharedPreferences store;
    private JSONObject liveResults;
    private JSONObject liveDetail;
    private PreviewCatalog.Recipe activeRecipe;
    private JSONObject personalizedDetail;
    private PreviewCatalog.Recipe personalizedRecipe;
    private JSONObject cookingDetail;
    private PreviewCatalog.Recipe cookingRecipe;
    private String[] downloadedAudio;
    private String cookingLanguage;
    private MediaPlayer player;
    private int cookingNotice;
    private boolean directRecipe;
    private boolean ingredientMode;
    private Page currentPage = Page.INPUT;
    private int recipeIndex;
    private int stepIndex;
    // Positive entries are elapsed-realtime deadlines. Negative entries hold paused milliseconds.
    private long[] deadlines;
    private String draft = "";
    private String alternateDraft = "";
    private Uri attachmentUri;
    private File localAudioFile;
    private Bitmap cameraPreview;
    private int attachmentLabel;
    private EditText input;
    private TextView timerText;
    private Button timerButton;
    private LinearLayout stepContent;
    private TextView feedback;
    private static final String AUTO_READ_PREF = "auto_read_steps";
    private static final String WAKE_WORD_PREF = "wake_word_enabled";
    private TextToSpeech speech;
    private boolean speechReady;
    private boolean autoReadEnabled;
    private boolean wakeWordEnabled;
    private boolean wakeWordUnavailable;
    private boolean wakeWordPausedError;
    private boolean isSpeaking;
    private Button readAloudButton;
    private Button wakeWordButton;
    private String pendingSpeech;
    private AnjaliVoiceOverlay anjaliOverlay;
    private WakeWordListener wakeWordListener;
    private File lastTtsReplyFile;
    private final Runnable wakeResumeRunnable = this::maybeStartWakeWord;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = getSharedPreferences(Preferences.STORE, MODE_PRIVATE);
        autoReadEnabled = state != null
            ? state.getBoolean(AUTO_READ_PREF, store.getBoolean(AUTO_READ_PREF, false))
            : store.getBoolean(AUTO_READ_PREF, false);
        boolean recogAvailable = WakeWordListener.isAvailable(this);
        wakeWordUnavailable = !recogAvailable;
        wakeWordEnabled = store.contains(WAKE_WORD_PREF)
            ? store.getBoolean(WAKE_WORD_PREF, recogAvailable) && recogAvailable
            : recogAvailable;
        ingredientMode = getIntent().getBooleanExtra(EXTRA_INGREDIENT_MODE, false);
        directRecipe = getIntent().hasExtra(EXTRA_RECIPE_ID);
        if (state != null) {
            currentPage = Page.values()[state.getInt("page")];
            recipeIndex = state.getInt("recipe");
            stepIndex = state.getInt("step");
            deadlines = state.getLongArray("timers");
            draft = state.getString("draft", "");
            alternateDraft = state.getString("alternate_draft", "");
            ingredientMode = state.getBoolean("ingredient_mode", ingredientMode);
            attachmentLabel = state.getInt("attachment_label");
            String uri = state.getString("attachment_uri");
            attachmentUri = uri == null ? null : Uri.parse(uri);
            cameraPreview = state.getParcelable("camera_preview");
            try {
                String json = state.getString("live_results");
                liveResults = json == null ? null : new JSONObject(json);
                json = state.getString("live_recipe");
                if (json != null) {
                    liveDetail = new JSONObject(json);
                    activeRecipe = RecipePayload.detail(liveDetail);
                }
                json = state.getString("personalized_recipe");
                if (json != null) {
                    personalizedDetail = new JSONObject(json);
                    personalizedRecipe = RecipePayload.detail(personalizedDetail);
                }
                json = state.getString("cooking_recipe");
                if (json != null) {
                    cookingDetail = new JSONObject(json);
                    cookingRecipe = RecipePayload.detail(cookingDetail);
                    downloadedAudio = state.getStringArray("downloaded_audio");
                    cookingLanguage = state.getString("cooking_language");
                }
                cookingNotice = state.getInt("cooking_notice");
            } catch (org.json.JSONException invalidState) {
                currentPage = Page.INPUT;
                liveResults = null;
                resetRecipe();
            }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::goBack
            );
        }
        if (directRecipe && getIntent().getLongExtra(EXTRA_RECIPE_ID, 0) > 0
            && (state == null || activeRecipe == null)) {
            showDirectRecipe(getIntent().getLongExtra(EXTRA_RECIPE_ID, 0));
        } else if (directRecipe && state == null) {
            render(Page.RECIPE);
        } else {
            render(currentPage);
            if (state == null) {
                String autoAudioPath = getIntent().getStringExtra(EXTRA_AUTO_AUDIO_PATH);
                String autoQuery = getIntent().getStringExtra(EXTRA_AUTO_QUERY);
                int action = getIntent().getIntExtra(EXTRA_INPUT_ACTION, 0);
                if (autoAudioPath != null && !autoAudioPath.isEmpty()) {
                    File f = new File(autoAudioPath);
                    if (f.isFile()) {
                        localAudioFile = f;
                        attachmentUri = null;
                        cameraPreview = null;
                        attachmentLabel = R.string.anjali_discover_audio_recorded;
                        render(Page.INPUT);
                        Button autoBtn = new Button(this);
                        requestDiscovery(autoBtn);
                    }
                } else if (autoQuery != null && !autoQuery.trim().isEmpty()) {
                    draft = autoQuery.trim();
                    render(Page.INPUT);
                    Button autoBtn = new Button(this);
                    requestDiscovery(autoBtn);
                } else if (action == TAKE_PHOTO) {
                    launch(new Intent(MediaStore.ACTION_IMAGE_CAPTURE), TAKE_PHOTO, R.string.camera_unavailable);
                } else if (action == VOICE_PICKER) {
                    chooseVoiceNote();
                }
            }
        }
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
        state.putString("alternate_draft", alternateDraft);
        state.putBoolean("ingredient_mode", ingredientMode);
        state.putInt("attachment_label", attachmentLabel);
        if (attachmentUri != null) {
            state.putString("attachment_uri", attachmentUri.toString());
        }
        state.putParcelable("camera_preview", cameraPreview);
        if (liveResults != null) {
            state.putString("live_results", liveResults.toString());
        }
        if (liveDetail != null) {
            state.putString("live_recipe", liveDetail.toString());
        }
        if (personalizedDetail != null) {
            state.putString("personalized_recipe", personalizedDetail.toString());
        }
        if (cookingDetail != null) {
            state.putString("cooking_recipe", cookingDetail.toString());
            state.putStringArray("downloaded_audio", downloadedAudio);
            state.putString("cooking_language", cookingLanguage);
        }
        state.putInt("cooking_notice", cookingNotice);
        state.putBoolean(AUTO_READ_PREF, autoReadEnabled);
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateTimer();
        if (currentPage == Page.COOKING && anjaliOverlay == null && !isSpeaking) {
            scheduleWakeWordResume();
        }
    }

    @Override
    protected void onPause() {
        captureDraft();
        stopSpeech();
        handler.removeCallbacks(wakeResumeRunnable);
        destroyWakeWord();
        if (anjaliOverlay != null) {
            anjaliOverlay.releaseRecorder();
        }
        handler.removeCallbacks(timerTick);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        destroyWakeWord();
        if (anjaliOverlay != null) {
            anjaliOverlay.releaseRecorder();
            anjaliOverlay.deleteTempFile();
            anjaliOverlay = null;
        }
        deleteTtsReplyFile();
        stopPlayback();
        if (isFinishing()) {
            CookingBundle.discard(downloadedAudio);
        }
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
        if (anjaliOverlay != null) {
            anjaliOverlay.dismiss();
            return;
        }
        switch (currentPage) {
            case INPUT, FINISHED -> finish();
            case RESULTS -> render(Page.INPUT);
            case RECIPE -> {
                if (directRecipe) {
                    finish();
                } else {
                    render(Page.RESULTS);
                }
            }
            case COOKING -> render(Page.RECIPE);
        }
    }

    private void render(Page page) {
        render(page, 0);
    }

    private void render(Page page, int stepDirection) {
        Page previous = currentPage;
        boolean keepOverlay = page == Page.COOKING && anjaliOverlay != null;
        AnjaliVoiceOverlay persistedOverlay = keepOverlay ? anjaliOverlay : null;
        if (persistedOverlay != null && persistedOverlay.getParent() instanceof ViewGroup oldParent) {
            oldParent.removeView(persistedOverlay);
        }
        captureDraft();
        handler.removeCallbacks(timerTick);
        stopSpeech();
        if (page != Page.COOKING) {
            handler.removeCallbacks(wakeResumeRunnable);
            destroyWakeWord();
            dismissAnjaliOverlay();
        }
        input = null;
        timerText = null;
        readAloudButton = null;
        wakeWordButton = null;
        stepContent = null;
        feedback = null;
        currentPage = page;
        switch (page) {
            case INPUT -> showInput();
            case RESULTS -> showResults();
            case RECIPE -> showRecipe();
            case COOKING -> showCooking();
            case FINISHED -> showFinished();
        }
        if (persistedOverlay != null) {
            ViewGroup host = findViewById(android.R.id.content);
            if (host != null) {
                host.addView(persistedOverlay, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                persistedOverlay.bringToFront();
            }
            PreviewCatalog.Recipe r = recipe();
            persistedOverlay.updateStepContext(stepIndex + 1, r.steps().length);
        }
        if (previous != page) {
            revealPage();
        } else if (stepDirection != 0 && stepContent != null) {
            reveal(stepContent, stepDirection * 6, 220);
        }
    }

    private void showInput() {
        LinearLayout content = editorialPage(getString(ingredientMode
            ? R.string.mode_ingredients : R.string.mode_dish), this::goBack);
        appBarTitle(getString(R.string.discover));
        content.setFocusableInTouchMode(true);
        content.requestFocus();
        Button ingredients = modeButton(R.string.ingredient_tab, ingredientMode);
        Button dish = modeButton(R.string.finished_dish_tab, !ingredientMode);
        ingredients.setOnClickListener(view -> selectMode(true));
        dish.setOnClickListener(view -> selectMode(false));
        actionPair(content, ingredients, dish);
        input = new EditText(this);
        input.setId(View.generateViewId());
        TextView label = heading(getString(ingredientMode ? R.string.kitchen_input : R.string.dish_input), LABEL);
        label.setLabelFor(input.getId());
        label.setPadding(0, dp(18), 0, 0);
        content.addView(label);
        input.setHint(ingredientMode ? R.string.ingredients_hint : R.string.dish_hint);
        input.setHintTextColor(getColor(R.color.app_secondary));
        input.setTextColor(getColor(R.color.app_ink));
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(2_000)});
        input.setMinLines(2);
        input.setGravity(Gravity.TOP | Gravity.START);
        outlineInput(input);
        input.setTextSize(BODY);
        input.setText(draft);
        LinearLayout.LayoutParams inputSpace = new LinearLayout.LayoutParams(-1, -2);
        inputSpace.topMargin = dp(12);
        content.addView(input, inputSpace);
        Button example = button(getString(R.string.sample_input), false);
        LinearLayout.LayoutParams exampleSpace = new LinearLayout.LayoutParams(-2, -2);
        exampleSpace.topMargin = dp(8);
        content.addView(example, exampleSpace);
        example.setOnClickListener(view ->
            input.setText(ingredientMode ? R.string.ingredients_example : R.string.dish_example)
        );

        LinearLayout media = panel(content, getString(R.string.media_input),
            R.color.app_primary_container, R.color.app_ink);
        Button camera = button(getString(R.string.camera), false);
        Button gallery = button(getString(R.string.gallery), false);
        camera.setOnClickListener(view -> launch(
            new Intent(MediaStore.ACTION_IMAGE_CAPTURE), TAKE_PHOTO, R.string.camera_unavailable
        ));
        gallery.setOnClickListener(view -> pickFile("image/*", PICK_PHOTO));
        leadingIcon(camera, R.drawable.ic_camera);
        leadingIcon(gallery, R.drawable.ic_gallery);
        actionPair(media, camera, gallery);
        Button voice = addButton(media, R.string.voice_note);
        leadingIcon(voice, R.drawable.ic_mic);
        voice.setOnClickListener(view -> chooseVoiceNote());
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
                if (localAudioFile != null && localAudioFile.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    localAudioFile.delete();
                }
                localAudioFile = null;
                cameraPreview = null;
                attachmentLabel = 0;
                render(Page.INPUT);
            });
        }

        addButton(content, R.string.offline_preview).setOnClickListener(view -> {
            liveResults = null;
            resetRecipe();
            render(Page.RESULTS);
        });
        Button search = addButton(actionArea(), R.string.find_recipes, true);
        search.setOnClickListener(view -> requestDiscovery(search));
    }

    private void selectMode(boolean ingredients) {
        if (ingredientMode == ingredients) {
            return;
        }
        captureDraft();
        String previous = draft;
        draft = alternateDraft;
        alternateDraft = previous;
        ingredientMode = ingredients;
        input = null;
        render(Page.INPUT);
    }

    private void requestDiscovery(Button search) {
        captureDraft();
        String query = draft.trim();
        Bitmap photo = cameraPreview;
        Uri uri = attachmentUri;
        File recorded = localAudioFile;
        boolean audio = attachmentLabel == R.string.audio_selected
            || attachmentLabel == R.string.anjali_discover_audio_recorded;
        boolean ingredients = ingredientMode;
        String language = Preferences.load(store).language;
        if (query.isEmpty() && photo == null && uri == null && (recorded == null || !recorded.isFile())) {
            showFeedback(R.string.discovery_input_required);
            return;
        }
        if (input != null && input.getWindowToken() != null) {
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(input.getWindowToken(), 0);
        }
        ScrollView origin = screen;
        search.setEnabled(false);
        showFeedback(R.string.searching);
        ApiClient.WORKER.execute(() -> {
            ApiClient.Upload upload;
            try {
                if (recorded != null && recorded.isFile()) {
                    String name = recorded.getName().toLowerCase(Locale.ROOT);
                    String mime = name.endsWith(".wav") ? "audio/wav"
                        : (name.endsWith(".mp3") ? "audio/mpeg"
                        : (name.endsWith(".ogg") ? "audio/ogg"
                        : (name.endsWith(".webm") ? "audio/webm" : "audio/mp4")));
                    upload = new ApiClient.Upload("audio", recorded.getName(), mime,
                        AnjaliVoiceOverlay.readBytes(recorded));
                } else {
                    upload = audio ? MediaUpload.audio(getContentResolver(), uri)
                        : (photo != null || uri != null ? MediaUpload.photo(getContentResolver(), uri, photo) : null);
                }
            } catch (Exception error) {
                runOnUiThread(() -> discoveryFailed(origin, search, R.string.upload_invalid));
                return;
            }
            try {
                String userId = Preferences.sync(api, store);
                JSONObject result = api.discover(ingredients, query, userId, language, upload);
                if (recorded != null && recorded.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    recorded.delete();
                }
                runOnUiThread(() -> {
                    if (active(origin)) {
                        localAudioFile = null;
                        liveResults = result;
                        resetRecipe();
                        render(Page.RESULTS);
                    }
                });
            } catch (Exception error) {
                runOnUiThread(() -> discoveryFailed(origin, search, apiErrorMessage(error)));
            }
        });
    }

    private void discoveryFailed(ScrollView origin, Button search, int message) {
        discoveryFailed(origin, search, getString(message));
    }

    private void discoveryFailed(ScrollView origin, Button search, String message) {
        if (active(origin)) {
            search.setEnabled(true);
            if (feedback != null) {
                feedback.setText(message);
                feedback.setVisibility(View.VISIBLE);
            }
        }
    }

    private boolean active(ScrollView origin) {
        return !isDestroyed() && !isFinishing() && screen == origin;
    }

    private void resetRecipe() {
        recipeIndex = 0;
        liveDetail = null;
        activeRecipe = null;
        personalizedDetail = null;
        personalizedRecipe = null;
        clearCooking();
    }

    private void clearCooking() {
        CookingBundle.discard(downloadedAudio);
        downloadedAudio = null;
        cookingLanguage = null;
        cookingDetail = null;
        cookingRecipe = null;
        cookingNotice = 0;
        deadlines = null;
        stepIndex = 0;
    }

    private void captureDraft() {
        if (input != null) {
            draft = input.getText().toString();
        }
    }

    private void chooseVoiceNote() {
        if (anjaliOverlay != null) {
            return;
        }
        ViewGroup host = findViewById(android.R.id.content);
        if (host == null) {
            return;
        }
        anjaliOverlay = AnjaliVoiceOverlay.forDiscovery(this, new AnjaliVoiceOverlay.Listener() {
            @Override
            public void onSubmitAudio(File audioFile) {
                dismissAnjaliOverlay();
                localAudioFile = audioFile;
                attachmentUri = null;
                cameraPreview = null;
                attachmentLabel = R.string.anjali_discover_audio_recorded;
                render(Page.INPUT);
            }

            @Override
            public void onQuickCommand(String commandText) {
                dismissAnjaliOverlay();
                draft = commandText;
                render(Page.INPUT);
                Button autoBtn = new Button(DiscoveryActivity.this);
                requestDiscovery(autoBtn);
            }

            @Override
            public void onRequestMicPermission() {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                    == PackageManager.PERMISSION_GRANTED) {
                    if (anjaliOverlay != null) {
                        anjaliOverlay.startRecording();
                    }
                } else {
                    requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_RECORD_AUDIO_PERM);
                }
            }

            @Override
            public void onPickAudioFile() {
                dismissAnjaliOverlay();
                pickFile("audio/*", PICK_AUDIO);
            }

            @Override
            public void onDismiss() {
                anjaliOverlay = null;
            }
        });
        host.addView(anjaliOverlay, new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        anjaliOverlay.setAlpha(0f);
        anjaliOverlay.animate().alpha(1f).setDuration(160).start();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            anjaliOverlay.startRecording();
        } else {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_RECORD_AUDIO_PERM);
        }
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
        if (request == PICK_ANJALI_AUDIO && uri != null) {
            if (anjaliOverlay != null) {
                anjaliOverlay.setThinking(getString(R.string.audio_selected));
            }
            sendPickedAudioUri(uri);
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
        if (liveResults != null) {
            showLiveResults();
            return;
        }
        LinearLayout content = page(R.string.results_title, this::goBack);
        TextView notice = text(getString(R.string.results_notice), LABEL);
        notice.setTextColor(getColor(R.color.app_secondary));
        content.addView(notice);
        resultCard(content, 0, ingredientMode ? R.string.cook_now : R.string.curated_example);
        resultCard(content, 1, ingredientMode ? R.string.upgrade : R.string.unverified_example);
    }

    private void showLiveResults() {
        LinearLayout content = page(R.string.live_results, this::goBack);
        appBarTitle(getString(R.string.discover));
        attachFeedback(content);
        if (ingredientMode) {
            JSONArray ready = liveResults.optJSONArray("immediately_cookable");
            JSONArray upgrades = liveResults.optJSONArray("upgrade_suggestions");
            if (!showLiveGroup(content, ready, R.string.cook_now)
                && (upgrades == null || upgrades.length() == 0)) {
                content.addView(text(getString(R.string.no_matches), BODY));
            }
            showLiveGroup(content, upgrades, R.string.upgrade_matches);
            String unmatched = RecipePayload.items(liveResults.optJSONArray("unmatched_tokens"));
            if (!unmatched.isEmpty()) {
                content.addView(text(getString(R.string.unmatched_tokens, unmatched), LABEL));
            }
        } else {
            JSONObject recipe = liveResults.optJSONObject("recipe");
            if (recipe == null) {
                content.addView(text(getString(R.string.no_matches), BODY));
            } else {
                liveCard(content, recipe, liveResults.optBoolean("show_caution_banner"));
            }
        }
    }

    private boolean showLiveGroup(LinearLayout content, JSONArray recipes, int title) {
        if (recipes == null || recipes.length() == 0) {
            return false;
        }
        LinearLayout group = group(content, title);
        for (int i = 0; i < recipes.length(); i++) {
            JSONObject recipe = recipes.optJSONObject(i);
            if (recipe != null) {
                liveCard(group, recipe, false);
            }
        }
        return true;
    }

    private void liveCard(LinearLayout parent, JSONObject model, boolean wrapperCaution) {
        boolean caution = wrapperCaution || RecipePayload.caution(model);
        String title = model.optString("title");
        LinearLayout card = panel(parent, title, caution ? R.color.app_warning : R.color.app_panel,
            caution ? R.color.app_on_warning : R.color.app_ink);
        remoteFoodPhoto(card, model.optString("image_url", ""), RecipePayload.photo(model), 148, 4);
        if (caution) {
            card.addView(text(getString(R.string.unverified_body), LABEL));
        }
        String missing = RecipePayload.items(model.optJSONArray("missing_ingredients"));
        if (!missing.isEmpty()) {
            card.addView(text(getString(R.string.missing_ingredient, missing), LABEL));
        }
        card.addView(text(getString(R.string.recipe_minutes, RecipePayload.minutes(model)), LABEL));
        Button open = addButton(card, R.string.view_recipe);
        open.setText(getString(R.string.view_recipe, title));
        open.setOnClickListener(view -> fetchRecipe(model.optLong("id"), caution, open));
    }

    private void showDirectRecipe(long id) {
        LinearLayout content = page(R.string.recipe_ideas, this::finish);
        attachFeedback(content);
        Button retry = addButton(content, R.string.retry);
        retry.setOnClickListener(view -> fetchRecipe(id, false, retry));
        fetchRecipe(id, false, retry);
    }

    private void fetchRecipe(long id, boolean caution, Button control) {
        ScrollView origin = screen;
        control.setEnabled(false);
        showFeedback(R.string.loading_recipes);
        ApiClient.WORKER.execute(() -> {
            try {
                JSONObject detail = api.recipe(id, Preferences.sync(api, store));
                if (caution) {
                    detail.put("show_caution_banner", true);
                }
                PreviewCatalog.Recipe parsed = RecipePayload.detail(detail);
                runOnUiThread(() -> {
                    if (active(origin)) {
                        if (liveDetail == null || liveDetail.optLong("id") != id) {
                            resetRecipe();
                        }
                        liveDetail = detail;
                        activeRecipe = parsed;
                        store.edit()
                            .putLong(LAST_RECIPE, id)
                            .putString(LAST_RECIPE_TITLE, parsed.title())
                            .apply();
                        render(Page.RECIPE);
                    }
                });
            } catch (Exception error) {
                runOnUiThread(() -> discoveryFailed(origin, control, apiError(error)));
            }
        });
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
        if ((currentPage == Page.COOKING || currentPage == Page.FINISHED) && cookingRecipe != null) {
            return cookingRecipe;
        }
        if (personalizedRecipe != null) {
            return personalizedRecipe;
        }
        return activeRecipe == null ? PreviewCatalog.recipe(ingredientMode, recipeIndex) : activeRecipe;
    }

    private void showRecipe() {
        PreviewCatalog.Recipe recipe = recipe();
        LinearLayout content = editorialPage(recipe.title(), this::goBack);
        appBarTitle(getString(R.string.recipe));
        addCaution(content, recipe);
        int photo = liveDetail == null
            ? (recipe == PreviewCatalog.KHICHDI ? R.drawable.moong_dal_khichdi : 0)
            : RecipePayload.photo(liveDetail);
        String heroUrl = liveDetail == null ? "" : liveDetail.optString("image_url", "");
        int heroHeight = Math.max(112, Math.min(232,
            Math.round((getResources().getConfiguration().screenWidthDp - 40) / 1.85f)));
        remoteFoodPhoto(content, heroUrl, photo, heroHeight, 8);
        if (liveDetail != null) {
            String meta = getString(R.string.recipe_minutes, RecipePayload.minutes(liveDetail));
            if (!liveDetail.isNull("est_cost_inr")) {
                meta += getString(R.string.recipe_cost, liveDetail.optDouble("est_cost_inr"));
            }
            TextView details = text(recipe.verified() ? getString(R.string.recipe_meta,
                getString(R.string.verified_recipe), meta) : meta, LABEL);
            details.setTextColor(getColor(R.color.app_secondary));
            details.setPadding(0, dp(10), 0, 0);
            content.addView(details);
        }
        boolean blocked = liveDetail != null && RecipePayload.blocked(liveDetail);
        if (blocked) {
            panel(content, getString(R.string.safety_blocked), R.color.app_warning, R.color.app_on_warning)
                .addView(text(getString(R.string.safety_blocked_description), BODY));
        }
        LinearLayout ingredients = group(content, personalizedRecipe == null
            ? R.string.recipe_ingredients : R.string.original_ingredients);
        JSONArray ingredientDetails = liveDetail == null ? null : liveDetail.optJSONArray("ingredients");
        if (ingredientDetails == null) {
            for (String ingredient : recipe.ingredients()) {
                recipeLine(ingredients, ingredient);
            }
        } else {
            for (int index = 0; index < ingredientDetails.length(); index++) {
                JSONObject ingredient = ingredientDetails.optJSONObject(index);
                if (ingredient != null) {
                    ingredientLine(ingredients, ingredient.optString("name"),
                        ingredient.optString("quantity", "").trim());
                }
            }
        }
        if (recipe.sampleSwap() != null) {
            panel(content, getString(R.string.sample_swap), R.color.app_primary_container, R.color.app_ink)
                .addView(text(recipe.sampleSwap(), BODY));
        }
        if (personalizedDetail != null) {
            LinearLayout changes = panel(content, getString(R.string.personalized_changes),
                R.color.app_primary_container, R.color.app_ink);
            changes.addView(text(personalizedDetail.optString("tweak_summary"), BODY));
            JSONArray swaps = personalizedDetail.optJSONArray("swaps");
            if (swaps != null) {
                for (int i = 0; i < swaps.length(); i++) {
                    JSONObject swap = swaps.optJSONObject(i);
                    if (swap != null) {
                        changes.addView(text(getString(R.string.swap_item, swap.optString("original"),
                            swap.optString("replacement")), LABEL));
                    }
                }
            }
        }
        LinearLayout steps = group(content, R.string.recipe_steps);
        for (int i = 0; i < recipe.steps().length; i++) {
            PreviewCatalog.Step step = recipe.steps()[i];
            recipeLine(steps, getString(R.string.step_preview, i + 1,
                step.title().isEmpty() ? step.instruction() : step.title()));
        }
        LinearLayout actions = actionArea();
        attachFeedback(actions);
        int action = deadlines == null ? R.string.start_cooking : R.string.resume_cooking;
        Button start = addButton(actions, action, true);
        start.setEnabled(!blocked && recipe.steps().length > 0);
        start.setOnClickListener(view -> prepareCooking(start));
        Preferences preferences = Preferences.load(store);
        if (!blocked && liveDetail != null && deadlines == null
            && (!"none".equals(preferences.goal) || preferences.spice != 3 || preferences.sweetness != 3)) {
            Button variant = addButton(actions, personalizedDetail == null
                ? R.string.personalize_recipe : R.string.use_original_recipe);
            variant.setOnClickListener(view -> {
                if (!start.isEnabled()) {
                    return;
                }
                if (personalizedDetail == null) {
                    personalize(preferences, variant, start);
                } else {
                    personalizedDetail = null;
                    personalizedRecipe = null;
                    render(Page.RECIPE);
                }
            });
        }
    }

    private void recipeLine(LinearLayout section, String label) {
        rowDivider(section);
        TextView line = text(label, BODY);
        line.setPadding(0, dp(9), 0, dp(9));
        section.addView(line);
    }

    private void ingredientLine(LinearLayout section, String name, String quantity) {
        if (quantity.isEmpty()) {
            recipeLine(section, name);
            return;
        }
        rowDivider(section);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(9), 0, dp(9));
        TextView label = text(name, BODY);
        TextView amount = text(quantity, LABEL);
        amount.setTextColor(getColor(R.color.app_secondary));
        amount.setGravity(Gravity.END);
        amount.setPaddingRelative(dp(10), 0, 0, 0);
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 3));
        row.addView(amount, new LinearLayout.LayoutParams(0, -2, 2));
        section.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private void rowDivider(LinearLayout section) {
        View divider = new View(this);
        divider.setBackgroundColor(getColor(R.color.app_divider));
        section.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
    }

    private void personalize(Preferences preferences, Button variant, Button start) {
        ScrollView origin = screen;
        JSONObject original = liveDetail;
        variant.setEnabled(false);
        start.setEnabled(false);
        showFeedback(R.string.personalizing);
        ApiClient.WORKER.execute(() -> {
            try {
                long id = original.getLong("id");
                JSONObject result = api.personalize(id, Preferences.sync(api, store), preferences);
                if (result.getLong("recipe_id") != id || !result.optBoolean("stage1_passed")
                    || !result.optBoolean("swap_validation_passed")) {
                    runOnUiThread(() -> {
                        if (active(origin)) {
                            variant.setEnabled(true);
                            start.setEnabled(true);
                            showFeedback(R.string.personalization_rejected);
                        }
                    });
                    return;
                }
                JSONObject adapted = new JSONObject(original.toString())
                    .put("steps", result.getJSONArray("steps"))
                    .put("swaps", result.optJSONArray("swaps"))
                    .put("tweak_summary", result.optString("tweak_summary"))
                    .put("show_caution_banner", RecipePayload.caution(original) || RecipePayload.caution(result));
                PreviewCatalog.Recipe parsed = RecipePayload.detail(adapted);
                if (parsed.steps().length == 0) {
                    throw new org.json.JSONException("Personalized recipe is missing directions.");
                }
                runOnUiThread(() -> {
                    if (active(origin)) {
                        personalizedDetail = adapted;
                        personalizedRecipe = parsed;
                        render(Page.RECIPE);
                    }
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (active(origin)) {
                        variant.setEnabled(true);
                        start.setEnabled(!(error instanceof ApiClient.HttpError http) || http.status != 403);
                        showFeedback(apiError(error));
                    }
                });
            }
        });
    }

    private void prepareCooking(Button start) {
        if (deadlines != null) {
            render(Page.COOKING);
            return;
        }
        if (liveDetail == null || personalizedDetail != null) {
            startSession(personalizedRecipe == null ? 0 : R.string.personalized_local_audio);
            return;
        }
        ScrollView origin = screen;
        JSONObject original = liveDetail;
        String language = Preferences.load(store).language;
        start.setEnabled(false);
        showFeedback(R.string.prefetch_loading);
        ApiClient.WORKER.execute(() -> {
            try {
                JSONObject response = api.prefetch(original.getLong("id"), Preferences.sync(api, store), language);
                CookingBundle bundle = CookingBundle.download(original, response, getCacheDir());
                PreviewCatalog.Recipe parsed = RecipePayload.detail(bundle.recipe());
                runOnUiThread(() -> {
                    if (active(origin)) {
                        CookingBundle.discard(downloadedAudio);
                        cookingDetail = bundle.recipe();
                        cookingRecipe = parsed;
                        downloadedAudio = bundle.audioPaths();
                        cookingLanguage = language;
                        startSession(R.string.prefetch_ready);
                    } else {
                        CookingBundle.discard(bundle.audioPaths());
                    }
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (active(origin)) {
                        if (error instanceof ApiClient.HttpError http && http.status == 403) {
                            showFeedback(R.string.safety_blocked);
                        } else {
                            startSession(R.string.prefetch_unavailable);
                        }
                    }
                });
            }
        });
    }

    private void startSession(int notice) {
        PreviewCatalog.Recipe prepared = cookingRecipe == null ? recipe() : cookingRecipe;
        deadlines = new long[prepared.steps().length];
        stepIndex = 0;
        cookingNotice = notice;
        render(Page.COOKING);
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
        appBarTitle(recipe.title());
        stepProgress(content, stepIndex + 1, recipe.steps().length);
        addCaution(content, recipe);
        stepContent = new LinearLayout(this);
        stepContent.setOrientation(LinearLayout.VERTICAL);
        stepContent.setPadding(0, dp(20), 0, 0);
        stepContent.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        content.addView(stepContent);
        TextView instruction = text(step.instruction(), 22);
        instruction.setLineSpacing(dp(4), 1);
        if (!step.title().isEmpty()) {
            TextView instructionTitle = heading(step.title(), 26);
            instructionTitle.setTypeface(android.graphics.Typeface.create("serif", android.graphics.Typeface.NORMAL));
            instructionTitle.setPadding(0, 0, 0, dp(6));
            stepContent.addView(instructionTitle);
        }
        stepContent.addView(instruction);
        readAloudButton = pillButton(getString(R.string.read_aloud_off), false);
        readAloudButton.setMinimumHeight(dp(52));
        styleReadAloudButton();
        LinearLayout.LayoutParams readSpace = new LinearLayout.LayoutParams(-1, -2);
        readSpace.topMargin = dp(14);
        content.addView(readAloudButton, readSpace);
        readAloudButton.setOnClickListener(view -> {
            autoReadEnabled = !autoReadEnabled;
            store.edit().putBoolean(AUTO_READ_PREF, autoReadEnabled).apply();
            if (autoReadEnabled) {
                styleReadAloudButton();
                readAloud(step.instruction());
            } else {
                stopSpeech();
                styleReadAloudButton();
            }
        });

        Button heyAnjali = pillButton(getString(R.string.hey_anjali), false);
        heyAnjali.setMinimumHeight(dp(52));
        heyAnjali.setTextColor(getColor(R.color.app_primary));
        GradientDrawable anjaliBg = new GradientDrawable();
        anjaliBg.setColor(getColor(R.color.app_primary_container));
        anjaliBg.setCornerRadius(dp(26));
        anjaliBg.setStroke(dp(2), getColor(R.color.app_primary));
        heyAnjali.setBackground(new RippleDrawable(
            ColorStateList.valueOf(getColor(R.color.app_ripple)),
            anjaliBg,
            shape(R.color.app_on_primary, 26, 0)
        ));
        android.graphics.drawable.Drawable micDrawable = icon(R.drawable.ic_mic, R.color.app_accent);
        heyAnjali.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, null, null);
        heyAnjali.setText(centeredIconLabel(micDrawable, getString(R.string.hey_anjali)));
        heyAnjali.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams anjaliSpace = new LinearLayout.LayoutParams(-1, -2);
        anjaliSpace.topMargin = dp(10);
        content.addView(heyAnjali, anjaliSpace);
        heyAnjali.setOnClickListener(view -> openAnjaliOverlay(null));

        wakeWordButton = pillButton(getString(R.string.wake_word_off), false);
        wakeWordButton.setMinimumHeight(dp(48));
        styleWakeWordButton();
        LinearLayout.LayoutParams wakeSpace = new LinearLayout.LayoutParams(-1, -2);
        wakeSpace.topMargin = dp(8);
        content.addView(wakeWordButton, wakeSpace);
        wakeWordButton.setOnClickListener(view -> {
            if (wakeWordUnavailable) {
                showFeedback(R.string.wake_word_unavailable);
                return;
            }
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_RECORD_AUDIO_PERM);
                return;
            }
            if (wakeWordPausedError) {
                wakeWordPausedError = false;
                wakeWordEnabled = true;
                styleWakeWordButton();
                maybeStartWakeWord();
                return;
            }
            wakeWordEnabled = !wakeWordEnabled;
            store.edit().putBoolean(WAKE_WORD_PREF, wakeWordEnabled).apply();
            styleWakeWordButton();
            if (wakeWordEnabled) {
                maybeStartWakeWord();
            } else {
                handler.removeCallbacks(wakeResumeRunnable);
                pauseWakeWord();
            }
        });
        if (anjaliOverlay == null && !autoReadEnabled) {
            scheduleWakeWordResume();
        }
        if (cookingNotice != 0) {
            TextView notice = text(getString(cookingNotice), LABEL);
            notice.setPadding(0, dp(8), 0, dp(4));
            notice.setTextColor(getColor(R.color.app_secondary));
            content.addView(notice);
        }
        attachFeedback(content);
        if (step.timerSeconds() > 0) {
            LinearLayout timer = panel(content, getString(R.string.timer_title),
                R.color.app_primary_container, R.color.app_ink);
            timerText = text("", 52);
            timerText.setTypeface(android.graphics.Typeface.create("serif", android.graphics.Typeface.NORMAL));
            timerText.setTextColor(getColor(R.color.app_primary));
            timerText.setFontFeatureSettings("tnum");
            timer.addView(timerText);
            timerButton = button(getString(R.string.timer_start), true);
            timerButton.setOnClickListener(view -> {
                long now = SystemClock.elapsedRealtime();
                long deadline = deadlines[stepIndex];
                if (deadline > now) {
                    deadlines[stepIndex] = now - deadline;
                } else {
                    long duration = deadline < 0 ? -deadline : step.timerSeconds() * 1000L;
                    deadlines[stepIndex] = now + duration;
                }
                updateTimer();
            });
            Button reset = button(getString(R.string.timer_reset), false);
            reset.setOnClickListener(view -> {
                deadlines[stepIndex] = 0;
                updateTimer();
            });
            actionPair(timer, timerButton, reset);
        }
        boolean last = stepIndex == recipe.steps().length - 1;
        if (!last) {
            PreviewCatalog.Step nextStep = recipe.steps()[stepIndex + 1];
            TextView nextPreview = text(getString(R.string.up_next,
                nextStep.title().isEmpty() ? nextStep.instruction() : nextStep.title()), LABEL);
            nextPreview.setMaxLines(2);
            nextPreview.setEllipsize(android.text.TextUtils.TruncateAt.END);
            nextPreview.setTextColor(getColor(R.color.app_secondary));
            nextPreview.setPadding(0, dp(20), 0, 0);
            content.addView(nextPreview);
        }
        Button next = button(getString(last ? R.string.finish_cooking : R.string.next_step), true);
        next.setOnClickListener(view -> {
                if (last) {
                    deadlines = null;
                    render(Page.FINISHED);
                } else {
                    stepIndex++;
                    render(Page.COOKING, 1);
                }
            });
        Button previous = button(getString(R.string.previous_step), false);
        previous.setEnabled(stepIndex > 0);
        previous.setOnClickListener(view -> {
            stepIndex--;
            render(Page.COOKING, -1);
        });
        actionPair(actionArea(), previous, next);
        updateTimer();
        if (autoReadEnabled) {
            content.post(() -> {
                if (currentPage == Page.COOKING && autoReadEnabled && !isDestroyed()) {
                    readAloud(step.instruction());
                }
            });
        }
    }

    private void styleReadAloudButton() {
        if (readAloudButton == null) {
            return;
        }
        int labelRes = !autoReadEnabled ? R.string.read_aloud_off
            : (isSpeaking ? R.string.read_aloud_speaking : R.string.read_aloud_on);
        int fillRes = autoReadEnabled ? R.color.app_primary_container : R.color.app_panel;
        int strokeRes = autoReadEnabled ? R.color.app_primary : R.color.app_outline;
        int strokeWidth = autoReadEnabled ? 2 : 1;
        int inkRes = autoReadEnabled ? R.color.app_primary : R.color.app_ink;

        readAloudButton.setText(labelRes);
        readAloudButton.setTextColor(getColor(inkRes));
        readAloudButton.setTypeface(android.graphics.Typeface.DEFAULT,
            autoReadEnabled ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(getColor(fillRes));
        bg.setCornerRadius(dp(26));
        bg.setStroke(dp(strokeWidth), getColor(strokeRes));
        readAloudButton.setBackground(new RippleDrawable(
            ColorStateList.valueOf(getColor(R.color.app_ripple)),
            bg,
            shape(R.color.app_on_primary, 26, 0)
        ));
        android.graphics.drawable.Drawable spk = icon(R.drawable.ic_speaker,
            autoReadEnabled ? R.color.app_primary : R.color.app_secondary);
        readAloudButton.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, null, null);
        readAloudButton.setText(centeredIconLabel(spk, getString(labelRes)));
        readAloudButton.setGravity(Gravity.CENTER);
    }

    private CharSequence centeredIconLabel(android.graphics.drawable.Drawable drawable, String label) {
        int size = dp(20);
        drawable.setBounds(0, 0, size, size);
        android.text.SpannableString span = new android.text.SpannableString("   " + label);
        android.text.style.ImageSpan imageSpan = Build.VERSION.SDK_INT >= 29
            ? new android.text.style.ImageSpan(drawable, android.text.style.ImageSpan.ALIGN_CENTER)
            : new android.text.style.ImageSpan(drawable, android.text.style.ImageSpan.ALIGN_BASELINE);
        span.setSpan(imageSpan, 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return span;
    }

    private void updateTimer() {
        handler.removeCallbacks(timerTick);
        if (timerText == null || deadlines == null) {
            return;
        }
        long deadline = deadlines[stepIndex];
        long millis = Math.max(0, deadline - SystemClock.elapsedRealtime());
        long remaining = deadline < 0 ? -deadline : millis;
        long seconds = deadline == 0 ? recipe().steps()[stepIndex].timerSeconds() : (remaining + 999) / 1000;
        timerText.setText(seconds == 0 ? getString(R.string.timer_done)
            : getString(R.string.timer_time, seconds / 60, seconds % 60));
        int label = R.string.timer_start;
        if (deadline < 0) {
            label = R.string.timer_resume;
        } else if (deadline != 0) {
            label = millis > 0 ? R.string.timer_pause : R.string.timer_restart;
        }
        timerButton.setText(label);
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
        String clip = downloadedAudio != null && stepIndex < downloadedAudio.length
            ? downloadedAudio[stepIndex] : null;
        if (clip != null && new File(clip).isFile()) {
            playDownloaded(clip);
            return;
        }
        if (cookingLanguage != null && !"en".equals(cookingLanguage)) {
            showFeedback(R.string.downloaded_audio_unavailable);
            return;
        }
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

    private void styleWakeWordButton() {
        if (wakeWordButton == null) return;
        int labelRes;
        int fillRes;
        int strokeRes;
        int inkRes;
        boolean bold = false;
        if (wakeWordUnavailable) {
            labelRes = R.string.wake_word_unavailable;
            fillRes = R.color.app_panel;
            strokeRes = R.color.app_outline;
            inkRes = R.color.app_secondary;
        } else if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            labelRes = R.string.wake_word_enable_mic;
            fillRes = R.color.app_panel;
            strokeRes = R.color.app_outline;
            inkRes = R.color.app_secondary;
        } else if (wakeWordPausedError) {
            labelRes = R.string.wake_word_paused;
            fillRes = R.color.app_warning;
            strokeRes = R.color.app_accent;
            inkRes = R.color.app_on_warning;
            bold = true;
        } else if (wakeWordEnabled) {
            labelRes = R.string.wake_word_on;
            fillRes = R.color.app_primary_container;
            strokeRes = R.color.app_primary;
            inkRes = R.color.app_primary;
            bold = true;
        } else {
            labelRes = R.string.wake_word_off;
            fillRes = R.color.app_panel;
            strokeRes = R.color.app_outline;
            inkRes = R.color.app_secondary;
        }
        wakeWordButton.setText(labelRes);
        wakeWordButton.setTextSize(13);
        wakeWordButton.setTextColor(getColor(inkRes));
        wakeWordButton.setTypeface(android.graphics.Typeface.DEFAULT,
            bold ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(getColor(fillRes));
        bg.setCornerRadius(dp(24));
        bg.setStroke(dp(bold ? 2 : 1), getColor(strokeRes));
        wakeWordButton.setBackground(new RippleDrawable(
            ColorStateList.valueOf(getColor(R.color.app_ripple)),
            bg, shape(R.color.app_on_primary, 24, 0)
        ));
    }

    private void scheduleWakeWordResume() {
        handler.removeCallbacks(wakeResumeRunnable);
        if (currentPage == Page.COOKING && wakeWordEnabled && !wakeWordUnavailable
            && anjaliOverlay == null && !isSpeaking) {
            handler.postDelayed(wakeResumeRunnable, 500L);
        }
    }

    private void maybeStartWakeWord() {
        if (isDestroyed() || currentPage != Page.COOKING || !wakeWordEnabled
            || wakeWordUnavailable || anjaliOverlay != null || isSpeaking) {
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        if (wakeWordListener == null) {
            wakeWordListener = new WakeWordListener(this, new WakeWordListener.Listener() {
                @Override
                public void onWakeDetected(String trailingCommand) {
                    if (!isDestroyed() && currentPage == Page.COOKING) {
                        openAnjaliOverlay(trailingCommand);
                    }
                }

                @Override
                public void onPausedError(String message) {
                    runOnUiThread(() -> {
                        wakeWordPausedError = true;
                        styleWakeWordButton();
                    });
                }

                @Override
                public void onUnavailable(String reason) {
                    runOnUiThread(() -> {
                        wakeWordUnavailable = true;
                        wakeWordEnabled = false;
                        styleWakeWordButton();
                    });
                }
            });
        }
        wakeWordListener.start();
    }

    private void pauseWakeWord() {
        handler.removeCallbacks(wakeResumeRunnable);
        if (wakeWordListener != null) {
            wakeWordListener.pause();
        }
    }

    private void destroyWakeWord() {
        handler.removeCallbacks(wakeResumeRunnable);
        if (wakeWordListener != null) {
            wakeWordListener.destroy();
            wakeWordListener = null;
        }
    }

    private void playDownloaded(String clip) {
        stopSpeech();
        pauseWakeWord();
        MediaPlayer playback = new MediaPlayer();
        player = playback;
        try (var audio = new FileInputStream(clip)) {
            playback.setDataSource(audio.getFD());
            playback.setOnPreparedListener(ready -> {
                if (player == ready) {
                    isSpeaking = true;
                    styleReadAloudButton();
                    ready.start();
                }
            });
            playback.setOnCompletionListener(finished -> {
                if (player == finished) {
                    stopPlayback();
                    isSpeaking = false;
                    styleReadAloudButton();
                    if (anjaliOverlay != null) {
                        anjaliOverlay.dismissAfterDelay(1_000L);
                    } else {
                        scheduleWakeWordResume();
                    }
                }
            });
            playback.setOnErrorListener((failed, what, extra) -> {
                if (player == failed) {
                    stopPlayback();
                    showFeedback(R.string.downloaded_audio_unavailable);
                }
                return true;
            });
            playback.prepareAsync();
        } catch (java.io.IOException | IllegalArgumentException | IllegalStateException error) {
            stopPlayback();
            showFeedback(R.string.downloaded_audio_unavailable);
        }
    }

    private void stopPlayback() {
        if (player != null) {
            player.release();
            player = null;
        }
    }

    private void configureSpeech(int status) {
        if (isDestroyed()) {
            return;
        }
        if (status == TextToSpeech.SUCCESS) {
            speech.setOnUtteranceProgressListener(new android.speech.tts.UtteranceProgressListener() {
                @Override public void onStart(String utteranceId) { }
                @Override public void onError(String utteranceId) { }
                @Override
                public void onDone(String utteranceId) {
                    handler.post(() -> {
                        isSpeaking = false;
                        styleReadAloudButton();
                        if (anjaliOverlay != null) {
                            anjaliOverlay.dismissAfterDelay(1_000L);
                        } else {
                            scheduleWakeWordResume();
                        }
                    });
                }
            });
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
            isSpeaking = false;
            styleReadAloudButton();
            showFeedback(R.string.speech_unavailable);
        } else {
            isSpeaking = true;
            styleReadAloudButton();
            if (feedback != null) {
                feedback.setVisibility(View.GONE);
            }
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

    private void openAnjaliOverlay(String trailingCommand) {
        if (anjaliOverlay != null) {
            return;
        }
        pauseWakeWord();
        stopSpeech();
        PreviewCatalog.Recipe current = recipe();
        ViewGroup host = findViewById(android.R.id.content);
        if (host == null) {
            return;
        }
        anjaliOverlay = new AnjaliVoiceOverlay(this, stepIndex + 1, current.steps().length,
            new AnjaliVoiceOverlay.Listener() {
                @Override
                public void onSubmitAudio(File audioFile) {
                    sendVoiceCommandAudio(audioFile, "audio/wav", audioFile.getName());
                }

                @Override
                public void onQuickCommand(String commandText) {
                    handleQuickCommand(commandText);
                }

                @Override
                public void onRequestMicPermission() {
                    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                        == PackageManager.PERMISSION_GRANTED) {
                        if (anjaliOverlay != null) {
                            anjaliOverlay.startRecording();
                        }
                    } else {
                        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_RECORD_AUDIO_PERM);
                    }
                }

                @Override
                public void onPickAudioFile() {
                    pickFile("audio/*", PICK_ANJALI_AUDIO);
                }

                @Override
                public void onDismiss() {
                    anjaliOverlay = null;
                    scheduleWakeWordResume();
                }
            });
        host.addView(anjaliOverlay, new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        anjaliOverlay.setAlpha(0f);
        anjaliOverlay.animate().alpha(1f).setDuration(160).start();
        if (trailingCommand != null && !trailingCommand.isEmpty()) {
            if (AnjaliVoiceOverlay.isWakeStopPhrase(trailingCommand)) {
                wakeWordEnabled = false;
                store.edit().putBoolean(WAKE_WORD_PREF, false).apply();
                styleWakeWordButton();
                anjaliOverlay.showReply(trailingCommand, getString(R.string.wake_word_turned_off));
                anjaliOverlay.dismissAfterDelay(1_200L);
                return;
            }
            anjaliOverlay.showCommandProcessing(trailingCommand);
            handleQuickCommand(trailingCommand);
        } else if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            anjaliOverlay.showListening();
        } else {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_RECORD_AUDIO_PERM);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_RECORD_AUDIO_PERM) {
            boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            styleWakeWordButton();
            if (anjaliOverlay != null) {
                if (granted) {
                    anjaliOverlay.startRecording();
                } else {
                    anjaliOverlay.showError(getString(R.string.anjali_mic_denied));
                }
            } else if (granted && currentPage == Page.COOKING && wakeWordEnabled) {
                maybeStartWakeWord();
            }
        }
    }

    private void sendPickedAudioUri(Uri uri) {
        long recipeId = liveDetail != null ? liveDetail.optLong("id", 0) : 0;
        if (recipeId <= 0) {
            if (anjaliOverlay != null) {
                anjaliOverlay.showError(getString(R.string.recipe_unavailable));
            }
            return;
        }
        String language = Preferences.load(store).language;
        int currentStepNum = stepIndex + 1;
        ApiClient.WORKER.execute(() -> {
            try (var in = getContentResolver().openInputStream(uri);
                 var out = new java.io.ByteArrayOutputStream()) {
                if (in == null) {
                    throw new java.io.IOException("Could not open audio file.");
                }
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    if (out.size() > 4_000_000) {
                        throw new java.io.IOException("Audio file is too large (max 4 MB).");
                    }
                }
                String mime = getContentResolver().getType(uri);
                if (mime == null || mime.isEmpty()) mime = "audio/wav";
                ApiClient.Upload upload = new ApiClient.Upload("audio", "voice_clip", mime, out.toByteArray());
                String userId = Preferences.sync(api, store);
                JSONObject res = api.voiceCommand(recipeId, currentStepNum, userId, language, upload, null);
                runOnUiThread(() -> applyVoiceResponse(res));
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (anjaliOverlay != null && !isDestroyed()) {
                        anjaliOverlay.showTransientError(apiErrorMessage(error));
                    }
                });
            }
        });
    }

    private void sendVoiceCommandAudio(File file, String mime, String filename) {
        long recipeId = liveDetail != null ? liveDetail.optLong("id", 0) : 0;
        if (recipeId <= 0) {
            if (anjaliOverlay != null) {
                anjaliOverlay.showError(getString(R.string.recipe_unavailable));
            }
            return;
        }
        String language = Preferences.load(store).language;
        int currentStepNum = stepIndex + 1;
        ApiClient.WORKER.execute(() -> {
            try {
                byte[] bytes = AnjaliVoiceOverlay.readBytes(file);
                ApiClient.Upload upload = new ApiClient.Upload("audio", filename, mime, bytes);
                String userId = Preferences.sync(api, store);
                JSONObject res = api.voiceCommand(recipeId, currentStepNum, userId, language, upload, null);
                runOnUiThread(() -> applyVoiceResponse(res));
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (anjaliOverlay != null && !isDestroyed()) {
                        anjaliOverlay.showTransientError(apiErrorMessage(error));
                    }
                });
            }
        });
    }

    private void handleQuickCommand(String commandText) {
        String lower = commandText == null ? "" : commandText.toLowerCase(Locale.ROOT).trim();
        // Execute deterministic built-in quick chips instantly (zero 422 latency or double-step race).
        if (lower.equals("next step") || lower.equals("repeat step") || lower.equals("set 2 min timer")) {
            applyLocalQuickCommand(commandText);
            return;
        }
        if (anjaliOverlay != null) {
            anjaliOverlay.setThinking(commandText);
        }
        long recipeId = liveDetail != null ? liveDetail.optLong("id", 0) : 0;
        String language = Preferences.load(store).language;
        int currentStepNum = stepIndex + 1;
        if (recipeId <= 0) {
            applyLocalQuickCommand(commandText);
            return;
        }
        ApiClient.WORKER.execute(() -> {
            try {
                String userId = Preferences.sync(api, store);
                JSONObject res = api.voiceCommand(recipeId, currentStepNum, userId, language, null, commandText);
                runOnUiThread(() -> applyVoiceResponse(res));
            } catch (ApiClient.HttpError http) {
                // Live backend currently requires multipart audio upload (HTTP 422 when text-only).
                runOnUiThread(() -> {
                    if (http.status == 422 || http.status == 400) {
                        applyLocalQuickCommand(commandText);
                    } else if (anjaliOverlay != null && !isDestroyed()) {
                        anjaliOverlay.showTransientError(apiErrorMessage(http));
                    }
                });
            } catch (Exception error) {
                runOnUiThread(() -> applyLocalQuickCommand(commandText));
            }
        });
    }

    private void applyLocalQuickCommand(String commandText) {
        String lower = commandText.toLowerCase(Locale.ROOT);
        if (lower.contains("next")) {
            executeVoiceAction("next_step", 0, commandText, getString(R.string.anjali_reply_next), null);
        } else if (lower.contains("repeat")) {
            executeVoiceAction("repeat_step", 0, commandText, getString(R.string.anjali_reply_repeat), null);
        } else if (lower.contains("timer")) {
            executeVoiceAction("set_timer", 120, commandText,
                getString(R.string.anjali_reply_timer, "2:00"), null);
        }
    }

    private void applyVoiceResponse(JSONObject res) {
        if (isDestroyed()) {
            return;
        }
        String intent = res.optString("intent", "cooking_qa");
        String transcript = res.optString("transcript", "");
        int timerSeconds = res.isNull("timer_seconds") ? 0 : res.optInt("timer_seconds", 0);
        String answerText = res.isNull("answer_text") ? "" : res.optString("answer_text", "");
        String audioBase64 = res.isNull("audio_base64") ? null : res.optString("audio_base64", null);
        executeVoiceAction(intent, timerSeconds, transcript, answerText, audioBase64);
    }

    private void executeVoiceAction(String intent, int timerSeconds, String transcript,
                                    String answerText, String audioBase64) {
        if (AnjaliVoiceOverlay.isWakeStopPhrase(transcript)) {
            wakeWordEnabled = false;
            store.edit().putBoolean(WAKE_WORD_PREF, false).apply();
            styleWakeWordButton();
            if (anjaliOverlay != null) {
                anjaliOverlay.showReply(transcript, getString(R.string.wake_word_turned_off));
                anjaliOverlay.dismissAfterDelay(1_200L);
            }
            return;
        }
        PreviewCatalog.Recipe current = recipe();
        String reply = answerText == null ? "" : answerText;
        switch (intent) {
            case "next_step" -> {
                if (stepIndex < current.steps().length - 1) {
                    stepIndex++;
                    render(Page.COOKING, 1);
                }
                if (reply.isEmpty()) reply = getString(R.string.anjali_reply_next);
                if (!autoReadEnabled) {
                    speakAnjaliReply(reply);
                }
            }
            case "prev_step", "previous_step" -> {
                if (stepIndex > 0) {
                    stepIndex--;
                    render(Page.COOKING, -1);
                }
                if (reply.isEmpty()) reply = getString(R.string.anjali_reply_prev);
                if (!autoReadEnabled) {
                    speakAnjaliReply(reply);
                }
            }
            case "repeat_step" -> {
                if (reply.isEmpty()) reply = getString(R.string.anjali_reply_repeat);
                readAloud(current.steps()[stepIndex].instruction());
            }
            case "set_timer" -> {
                int secs = timerSeconds > 0 ? timerSeconds : 120;
                if (deadlines != null && stepIndex < deadlines.length) {
                    deadlines[stepIndex] = SystemClock.elapsedRealtime() + secs * 1000L;
                    updateTimer();
                }
                String formatted = getString(R.string.timer_time, secs / 60, secs % 60);
                if (reply.isEmpty()) reply = getString(R.string.anjali_reply_timer, formatted);
                speakAnjaliReply(reply);
            }
            case "cancel_timer" -> {
                if (deadlines != null && stepIndex < deadlines.length) {
                    deadlines[stepIndex] = 0;
                    updateTimer();
                }
                if (reply.isEmpty()) reply = getString(R.string.anjali_reply_timer_cancel);
                speakAnjaliReply(reply);
            }
            case "pause" -> {
                long now = SystemClock.elapsedRealtime();
                if (deadlines != null && stepIndex < deadlines.length && deadlines[stepIndex] > now) {
                    deadlines[stepIndex] = now - deadlines[stepIndex];
                    updateTimer();
                }
                if (reply.isEmpty()) reply = getString(R.string.anjali_reply_pause);
                speakAnjaliReply(reply);
            }
            case "resume" -> {
                if (deadlines != null && stepIndex < deadlines.length && deadlines[stepIndex] < 0) {
                    deadlines[stepIndex] = SystemClock.elapsedRealtime() - deadlines[stepIndex];
                    updateTimer();
                }
                if (reply.isEmpty()) reply = getString(R.string.anjali_reply_resume);
                speakAnjaliReply(reply);
            }
            default -> {
                if (audioBase64 != null && !audioBase64.isEmpty()) {
                    playBase64Audio(audioBase64);
                } else if (!reply.isEmpty()) {
                    speakAnjaliReply(reply);
                }
            }
        }
        if (anjaliOverlay != null) {
            if (isSpeaking) {
                anjaliOverlay.showSpeakingOrReply(transcript, reply);
            } else {
                anjaliOverlay.showReply(transcript, reply, getString(R.string.anjali_done_status));
                // No active audio playback -> auto-dismiss smoothly after 1000ms.
                anjaliOverlay.dismissAfterDelay(1_000L);
            }
        }
    }

    private void speakAnjaliReply(String text) {
        if (speechReady && speech != null) {
            speech.speak(text, TextToSpeech.QUEUE_FLUSH, null, "anjali-reply");
        } else {
            readAloud(text);
        }
    }

    private void playBase64Audio(String base64) {
        try {
            deleteTtsReplyFile();
            byte[] decoded = Base64.decode(base64, Base64.DEFAULT);
            lastTtsReplyFile = new File(getCacheDir(), "anjali_reply.mp3");
            try (FileOutputStream out = new FileOutputStream(lastTtsReplyFile)) {
                out.write(decoded);
            }
            playDownloaded(lastTtsReplyFile.getAbsolutePath());
        } catch (Exception ignored) {
            // Fall back silently if audio decoding fails.
        }
    }

    private void dismissAnjaliOverlay() {
        if (anjaliOverlay != null) {
            AnjaliVoiceOverlay overlay = anjaliOverlay;
            anjaliOverlay = null;
            overlay.dismiss();
        }
    }

    private void deleteTtsReplyFile() {
        if (lastTtsReplyFile != null && lastTtsReplyFile.exists()) {
            //noinspection ResultOfMethodCallIgnored
            lastTtsReplyFile.delete();
        }
    }

    private void stopSpeech() {
        stopPlayback();
        pendingSpeech = null;
        isSpeaking = false;
        if (speechReady && speech != null) {
            speech.stop();
        }
        styleReadAloudButton();
    }
}
