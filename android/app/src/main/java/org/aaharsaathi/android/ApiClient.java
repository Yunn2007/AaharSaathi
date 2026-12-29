package org.aaharsaathi.android;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.json.JSONException;
import org.json.JSONObject;

final class ApiClient {
    static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final String API = "/api/v1";
    private static final int MAX_JSON_CHARS = 4_500_000;

    record Upload(String field, String name, String contentType, byte[] bytes) {}

    static final class HttpError extends IOException {
        final int status;
        final String detail;

        HttpError(int status) {
            this(status, "");
        }

        HttpError(int status, String detail) {
            super(detail == null || detail.isEmpty() ? "HTTP " + status : "HTTP " + status + ": " + detail);
            this.status = status;
            this.detail = detail == null ? "" : detail;
        }
    }

    private final String baseUrl;

    ApiClient(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    JSONObject health() throws IOException, JSONException {
        return get("/health");
    }

    JSONObject search(String query, String userId, int limit, boolean verifiedOnly)
            throws IOException, JSONException {
        return get(API + "/recipes/search?q=" + encode(query) + "&user_id=" + encode(userId)
            + "&limit=" + limit + "&include_unverified=" + !verifiedOnly);
    }

    JSONObject browse(String userId, int limit, boolean verifiedOnly)
            throws IOException, JSONException {
        return get(API + "/recipes/search?user_id=" + encode(userId)
            + "&limit=" + limit + "&include_unverified=" + !verifiedOnly);
    }

    JSONObject recipe(long id, String userId) throws IOException, JSONException {
        return get(API + "/recipes/" + id + "?user_id=" + encode(userId));
    }

    void savePreferences(JSONObject profile) throws IOException, JSONException {
        request("PUT", API + "/users/preferences", "application/json",
            profile.toString().getBytes(StandardCharsets.UTF_8), 12_000);
    }

    JSONObject personalize(long recipeId, String userId, Preferences preferences)
            throws IOException, JSONException {
        JSONObject payload = new JSONObject()
            .put("user_id", userId)
            .put("health_goal", preferences.goal)
            .put("spice_level", preferences.spice)
            .put("sweetness_level", preferences.sweetness);
        if ("high_protein".equals(preferences.goal) && preferences.proteinTargetGrams > 0) {
            payload.put("protein_target_grams", preferences.proteinTargetGrams);
        }
        return postJson(API + "/recipes/" + recipeId + "/personalize", payload);
    }

    JSONObject prefetch(long recipeId, String userId, String language) throws IOException, JSONException {
        return postJson(API + "/cook/prefetch", new JSONObject()
            .put("recipe_id", recipeId)
            .put("user_id", userId)
            .put("lang", language)
            .put("health_goal", "none")
            .put("include_audio", true)
            .put("audio_format", "mp3"));
    }

    private JSONObject postJson(String path, JSONObject payload) throws IOException, JSONException {
        return request("POST", path, "application/json",
            payload.toString().getBytes(StandardCharsets.UTF_8), 45_000);
    }

    JSONObject preferences(String userId) throws IOException, JSONException {
        return get(API + "/users/preferences?user_id=" + encode(userId));
    }

    JSONObject discover(boolean ingredients, String query, String userId, String language, Upload upload)
            throws IOException, JSONException {
        String boundary = "AaharSaathi-" + UUID.randomUUID();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("user_id", userId);
        fields.put("lang", language);
        if (!query.isEmpty()) {
            fields.put(ingredients ? "text" : "query", query);
        }
        for (Map.Entry<String, String> field : fields.entrySet()) {
            write(body, "--" + boundary + "\r\nContent-Disposition: form-data; name=\""
                + field.getKey() + "\"\r\n\r\n" + field.getValue() + "\r\n");
        }
        if (upload != null) {
            write(body, "--" + boundary + "\r\nContent-Disposition: form-data; name=\""
                + upload.field() + "\"; filename=\"" + upload.name() + "\"\r\nContent-Type: "
                + upload.contentType() + "\r\n\r\n");
            body.write(upload.bytes(), 0, upload.bytes().length);
            write(body, "\r\n");
        }
        write(body, "--" + boundary + "--\r\n");
        return request("POST", API + "/discover/" + (ingredients ? "fridge" : "dish"),
            "multipart/form-data; boundary=" + boundary, body.toByteArray(), 45_000);
    }

    JSONObject voiceCommand(long recipeId, int currentStep, String userId, String language, Upload audio, String text)
            throws IOException, JSONException {
        String boundary = "AaharSaathi-" + UUID.randomUUID();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("recipe_id", String.valueOf(recipeId));
        fields.put("current_step", String.valueOf(currentStep));
        fields.put("user_id", userId);
        fields.put("lang", language);
        if (text != null && !text.isEmpty()) {
            fields.put("text", text);
        }
        for (Map.Entry<String, String> field : fields.entrySet()) {
            write(body, "--" + boundary + "\r\nContent-Disposition: form-data; name=\""
                + field.getKey() + "\"\r\n\r\n" + field.getValue() + "\r\n");
        }
        if (audio != null) {
            write(body, "--" + boundary + "\r\nContent-Disposition: form-data; name=\""
                + audio.field() + "\"; filename=\"" + audio.name() + "\"\r\nContent-Type: "
                + audio.contentType() + "\r\n\r\n");
            body.write(audio.bytes(), 0, audio.bytes().length);
            write(body, "\r\n");
        }
        write(body, "--" + boundary + "--\r\n");
        return request("POST", API + "/cook/voice-command",
            "multipart/form-data; boundary=" + boundary, body.toByteArray(), 30_000);
    }

    private JSONObject get(String path) throws IOException, JSONException {
        return request("GET", path, null, null, 12_000);
    }

    private JSONObject request(String method, String path, String contentType, byte[] payload, int timeout)
            throws IOException, JSONException {
        HttpURLConnection connection = (HttpURLConnection) new URL(baseUrl + path).openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod(method);
            connection.setRequestProperty("Accept", "application/json");
            connection.setConnectTimeout(6_000);
            connection.setReadTimeout(timeout);
            if (payload != null) {
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", contentType);
                connection.setFixedLengthStreamingMode(payload.length);
                try (var output = connection.getOutputStream()) {
                    output.write(payload);
                }
            }
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                throw new HttpError(status, readErrorDetail(connection));
            }
            try (var reader = new BufferedReader(new InputStreamReader(
                connection.getInputStream(), StandardCharsets.UTF_8
            ))) {
                StringBuilder json = new StringBuilder();
                char[] chunk = new char[4096];
                int count;
                while ((count = reader.read(chunk)) != -1) {
                    json.append(chunk, 0, count);
                    if (json.length() > MAX_JSON_CHARS) {
                        throw new IOException("API response is too large.");
                    }
                }
                return new JSONObject(json.toString());
            }
        } finally {
            connection.disconnect();
        }
    }

    private static String readErrorDetail(HttpURLConnection connection) {
        var stream = connection.getErrorStream();
        if (stream == null) {
            return "";
        }
        try (var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            StringBuilder raw = new StringBuilder();
            char[] chunk = new char[1024];
            int count;
            while ((count = reader.read(chunk)) != -1) {
                raw.append(chunk, 0, count);
                if (raw.length() > 16_384) {
                    break;
                }
            }
            JSONObject obj = new JSONObject(raw.toString());
            return obj.optString("detail", "");
        } catch (IOException | JSONException ignored) {
            return "";
        }
    }

    private static String encode(String value) throws IOException {
        return URLEncoder.encode(value, StandardCharsets.UTF_8.name());
    }

    private static void write(ByteArrayOutputStream output, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        output.write(bytes, 0, bytes.length);
    }
}
