package org.aaharsaathi.android;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

import org.json.JSONException;
import org.json.JSONObject;

final class ApiClient {
    private final String baseUrl;

    ApiClient(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    boolean isHealthy() throws IOException, JSONException {
        HttpURLConnection connection = (HttpURLConnection) new URL(baseUrl + "/health")
            .openConnection();
        try {
            connection.setRequestProperty("Accept", "application/json");
            connection.setConnectTimeout(5_000);
            connection.setReadTimeout(5_000);
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                return false;
            }
            try (var body = new BufferedReader(new InputStreamReader(
                connection.getInputStream(), StandardCharsets.UTF_8
            ))) {
                StringBuilder json = new StringBuilder();
                String line;
                while ((line = body.readLine()) != null) {
                    json.append(line);
                }
                return "ok".equals(new JSONObject(json.toString()).optString("status"));
            }
        } finally {
            connection.disconnect();
        }
    }
}
