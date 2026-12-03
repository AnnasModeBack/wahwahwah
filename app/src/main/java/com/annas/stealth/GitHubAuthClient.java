package com.annas.stealth;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public class GitHubAuthClient {

    private static final String LOCAL_USERS_PREFS = "AnnasStealthLocalUsers";

    public static class AuthResult {
        public final boolean success;
        public final String role;
        public final String message;
        public final String rawUsersJson;
        public final String fileSha;

        public AuthResult(boolean success, String role, String message, String rawUsersJson, String fileSha) {
            this.success = success;
            this.role = role;
            this.message = message;
            this.rawUsersJson = rawUsersJson;
            this.fileSha = fileSha;
        }
    }

    private static String getContentsApiUrl() {
        return "https://api.github.com/repos/"
                + BuildConfig.GH_OWNER + "/"
                + BuildConfig.GH_REPO + "/contents/"
                + BuildConfig.GH_FILE_PATH
                + "?ref=" + BuildConfig.GH_BRANCH;
    }

    private static String getPutContentsApiUrl() {
        return "https://api.github.com/repos/"
                + BuildConfig.GH_OWNER + "/"
                + BuildConfig.GH_REPO + "/contents/"
                + BuildConfig.GH_FILE_PATH;
    }

    public static AuthResult fetchUsersFromGitHub() {
        try {
            URL url = new URL(getContentsApiUrl());
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            if (BuildConfig.GH_TOKEN != null && !BuildConfig.GH_TOKEN.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + BuildConfig.GH_TOKEN);
            }
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);

            if (conn.getResponseCode() == 200) {
                StringBuilder sb = new StringBuilder();
                try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        sb.append(line);
                    }
                }
                JSONObject apiObj = new JSONObject(sb.toString());
                String sha = apiObj.optString("sha", "");
                String encodedContent = apiObj.optString("content", "").replaceAll("\\n", "");
                String decodedJson = new String(Base64.decode(encodedContent, Base64.DEFAULT), StandardCharsets.UTF_8);
                return new AuthResult(true, "user", "OK", decodedJson, sha);
            }
        } catch (Exception ignored) {
        }

        if (BuildConfig.GH_RAW_URL != null && !BuildConfig.GH_RAW_URL.isEmpty()) {
            try {
                URL rawUrl = new URL(BuildConfig.GH_RAW_URL);
                HttpURLConnection rawConn = (HttpURLConnection) rawUrl.openConnection();
                rawConn.setRequestMethod("GET");
                rawConn.setRequestProperty("Cache-Control", "no-cache");
                rawConn.setConnectTimeout(10000);
                rawConn.setReadTimeout(10000);
                if (rawConn.getResponseCode() == 200) {
                    StringBuilder sb = new StringBuilder();
                    try (BufferedReader br = new BufferedReader(new InputStreamReader(rawConn.getInputStream(), StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = br.readLine()) != null) {
                            sb.append(line);
                        }
                    }
                    return new AuthResult(true, "user", "OK", sb.toString(), "");
                }
            } catch (Exception ignored) {
            }
        }

        return new AuthResult(false, "user", "Offline", "{\"users\":[]}", "");
    }

    public static AuthResult authenticate(Context context, String username, String password) {
        SharedPreferences localPrefs = context.getSharedPreferences(LOCAL_USERS_PREFS, Context.MODE_PRIVATE);
        String savedPass = localPrefs.getString("user_" + username, null);
        if (savedPass != null && savedPass.equals(password)) {
            return new AuthResult(true, "user", "Login berhasil. Selamat datang, " + username + "!", "", "");
        }

        AuthResult fetched = fetchUsersFromGitHub();
        String sourceJson = (fetched.rawUsersJson == null || fetched.rawUsersJson.trim().isEmpty())
                ? "{\"users\":[]}"
                : fetched.rawUsersJson.trim();

        try {
            JSONArray usersArray = extractUsersArray(sourceJson);
            for (int i = 0; i < usersArray.length(); i++) {
                JSONObject user = usersArray.optJSONObject(i);
                if (user == null) continue;
                String u = user.optString("username", "");
                String p = user.optString("password", "");
                boolean active = user.optBoolean("active", true);
                if (u.equals(username) && p.equals(password)) {
                    if (!active) {
                        return new AuthResult(false, "user", "Akun sedang dinonaktifkan.", sourceJson, fetched.fileSha);
                    }
                    localPrefs.edit().putString("user_" + username, password).apply();
                    return new AuthResult(true, "user", "Login berhasil. Selamat datang, " + username + "!", sourceJson, fetched.fileSha);
                }
            }
            return new AuthResult(false, "user", "Username atau password salah. Silakan daftar akun baru.", sourceJson, fetched.fileSha);
        } catch (Exception e) {
            return new AuthResult(false, "user", "Gagal memverifikasi akun. Coba lagi.", sourceJson, fetched.fileSha);
        }
    }

    public static AuthResult registerNewAccount(Context context, String newUsername, String newPassword) {
        SharedPreferences localPrefs = context.getSharedPreferences(LOCAL_USERS_PREFS, Context.MODE_PRIVATE);
        if (localPrefs.contains("user_" + newUsername)) {
            return new AuthResult(false, "user", "Username '" + newUsername + "' sudah terdaftar.", "", "");
        }

        localPrefs.edit().putString("user_" + newUsername, newPassword).apply();

        try {
            AuthResult current = fetchUsersFromGitHub();
            String raw = (current.rawUsersJson == null || current.rawUsersJson.trim().isEmpty())
                    ? "{\"users\":[]}"
                    : current.rawUsersJson.trim();

            JSONArray usersArray;
            boolean isWrappedObject = false;
            JSONObject rootObj = null;

            if (raw.startsWith("{")) {
                isWrappedObject = true;
                rootObj = new JSONObject(raw);
                usersArray = rootObj.optJSONArray("users");
                if (usersArray == null) {
                    usersArray = new JSONArray();
                    rootObj.put("users", usersArray);
                }
            } else {
                usersArray = new JSONArray(raw);
            }

            for (int i = 0; i < usersArray.length(); i++) {
                JSONObject existing = usersArray.optJSONObject(i);
                if (existing != null && newUsername.equalsIgnoreCase(existing.optString("username", ""))) {
                    return new AuthResult(false, "user", "Username '" + newUsername + "' sudah digunakan.", raw, current.fileSha);
                }
            }

            JSONObject newUser = new JSONObject();
            newUser.put("username", newUsername);
            newUser.put("password", newPassword);
            newUser.put("role", "user");
            newUser.put("active", true);
            usersArray.put(newUser);

            String updatedContent = isWrappedObject ? rootObj.toString(2) : usersArray.toString(2);
            String base64Payload = Base64.encodeToString(updatedContent.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);

            JSONObject body = new JSONObject();
            body.put("message", "Register user " + newUsername);
            body.put("content", base64Payload);
            body.put("branch", BuildConfig.GH_BRANCH);
            if (current.fileSha != null && !current.fileSha.isEmpty()) {
                body.put("sha", current.fileSha);
            }

            URL url = new URL(getPutContentsApiUrl());
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("PUT");
            conn.setDoOutput(true);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            if (BuildConfig.GH_TOKEN != null && !BuildConfig.GH_TOKEN.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + BuildConfig.GH_TOKEN);
            }
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);

            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            conn.getResponseCode();
        } catch (Exception ignored) {
        }

        return new AuthResult(true, "user", "Akun '" + newUsername + "' berhasil dibuat! Silakan masuk.", "", "");
    }

    private static JSONArray extractUsersArray(String rawJson) throws Exception {
        String trimmed = rawJson.trim();
        if (trimmed.startsWith("{")) {
            JSONObject root = new JSONObject(trimmed);
            JSONArray arr = root.optJSONArray("users");
            return arr != null ? arr : new JSONArray();
        }
        return new JSONArray(trimmed);
    }
}
