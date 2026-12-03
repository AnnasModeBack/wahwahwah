package com.annas.stealth;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;

public class UserSessionIsolationStore {

    private static final String AUTH_PREFS = "AnnasStealthPrefs";
    private static final String WORKSPACE_PREFS_PREFIX = "WABotWorkspace_";

    public static class AuthSession {
        public final boolean loggedIn;
        public final String username;
        public final String userId;
        public final String authToken;

        public AuthSession(boolean loggedIn, String username, String userId, String authToken) {
            this.loggedIn = loggedIn;
            this.username = username;
            this.userId = userId;
            this.authToken = authToken;
        }
    }

    public static String deriveUserId(String username) {
        String clean = username == null ? "guest" : username.trim().toLowerCase(Locale.ROOT);
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(("wabot_uid:" + clean).getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 8; i++) {
                hex.append(String.format(Locale.US, "%02x", digest[i]));
            }
            return "usr_" + hex;
        } catch (Exception e) {
            return "usr_" + Integer.toHexString(clean.hashCode());
        }
    }

    public static AuthSession createAuthenticatedSession(Context context, String username) {
        String cleanUser = username.trim();
        String userId = deriveUserId(cleanUser);
        String token = "tok_" + userId + "_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);

        SharedPreferences prefs = context.getSharedPreferences(AUTH_PREFS, Context.MODE_PRIVATE);
        prefs.edit()
                .putBoolean("logged_in", true)
                .putString("username", cleanUser)
                .putString("user_id", userId)
                .putString("auth_token", token)
                .apply();

        ensureDefaultUserWorkspace(context, userId, cleanUser);
        appendActivityLog(context, userId, "AUTH", "Ruang kerja terisolasi aktif untuk @" + cleanUser + " (" + userId + ")", "INFO");
        return new AuthSession(true, cleanUser, userId, token);
    }

    public static AuthSession getActiveSession(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(AUTH_PREFS, Context.MODE_PRIVATE);
        boolean loggedIn = prefs.getBoolean("logged_in", false);
        String username = prefs.getString("username", "");
        String userId = prefs.getString("user_id", "");
        String token = prefs.getString("auth_token", "");

        if (!loggedIn || username == null || username.trim().isEmpty()
                || userId == null || userId.trim().isEmpty()
                || token == null || token.trim().isEmpty()) {
            return new AuthSession(false, "", "", "");
        }
        return new AuthSession(true, username, userId, token);
    }

    public static void clearActiveSession(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(AUTH_PREFS, Context.MODE_PRIVATE);
        prefs.edit()
                .remove("logged_in")
                .remove("username")
                .remove("user_id")
                .remove("auth_token")
                .apply();
    }

    public static SharedPreferences getUserWorkspacePrefs(Context context, String userId) {
        String safeUid = (userId == null || userId.trim().isEmpty()) ? "usr_unknown" : userId.trim();
        return context.getSharedPreferences(WORKSPACE_PREFS_PREFIX + safeUid, Context.MODE_PRIVATE);
    }

    public static void ensureDefaultUserWorkspace(Context context, String userId, String username) {
        SharedPreferences ws = getUserWorkspacePrefs(context, userId);
        SharedPreferences.Editor ed = ws.edit();
        boolean changed = false;
        if (!ws.contains("bot_server_url")) {
            ed.putString("bot_server_url", BuildConfig.DEFAULT_BOT_SERVER_URL);
            changed = true;
        }
        if (!ws.contains("bot_js_script")) {
            ed.putString("bot_js_script", getDefaultBotEngineScript(userId, username));
            ed.putString("sessions_json", "[]");
            ed.putString("logs_json", "[]");
            ed.putString("server_status", "CHECKING");
            ed.putBoolean("auto_exec_on_connect", true);
            ed.putBoolean("strict_prefix_only", true);
            changed = true;
        }
        if (changed) ed.apply();
    }

    public static String getUserServerUrl(Context context, String userId) {
        SharedPreferences ws = getUserWorkspacePrefs(context, userId);
        String url = ws.getString("bot_server_url", BuildConfig.DEFAULT_BOT_SERVER_URL);
        if (url == null || url.trim().isEmpty()) return BuildConfig.DEFAULT_BOT_SERVER_URL;
        return url.trim().replaceAll("/+$", "");
    }

    public static void setUserServerUrl(Context context, String userId, String rawUrl) {
        String clean = (rawUrl == null || rawUrl.trim().isEmpty())
                ? BuildConfig.DEFAULT_BOT_SERVER_URL
                : rawUrl.trim().replaceAll("/+$", "");
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) {
            clean = "http://" + clean;
        }
        getUserWorkspacePrefs(context, userId).edit().putString("bot_server_url", clean).apply();
    }

    public static String getDefaultBotEngineScript(String userId, String username) {
        return "// WA Bot Engine Module — Isolated Workspace: " + userId + " (@" + username + ")
"
                + "// Endpoint Backend: " + BuildConfig.DEFAULT_BOT_SERVER_URL + "
"
                + "// Mode: STRICT PREFIX ONLY (Dilarang membalas chat biasa)
"
                + "const REGISTERED_PREFIXES = ['.sc', '.addsender'];
"
                + "const ENGINE_CONFIG = {
"
                + "  ownerUserId: '" + userId + "',
"
                + "  backendUrl: '" + BuildConfig.DEFAULT_BOT_SERVER_URL + "',
"
                + "  autoStartOnConnect: true,
"
                + "  silentNonCommandChat: true,
"
                + "  stickerResolution: '512x512',
"
                + "  maxStickerBytes: 480000,
"
                + "  autoReconnect: true
"
                + "};

"
                + "async function onIncomingMessage(sock, m) {
"
                + "  if (!m.body || !m.body.startsWith('.')) return; // Diam 100% pada chat biasa
"
                + "  const cmd = m.body.slice(1).trim().split(/\s+/)[0].toLowerCase();
"
                + "  if (!REGISTERED_PREFIXES.includes('.' + cmd)) return;
"
                + "  if (cmd === 'sc') return await executeAudioStickerPipeline(sock, m);
"
                + "  if (cmd === 'addsender') return await executeAddSenderPairing(sock, m);
"
                + "}
";
    }

    public static synchronized void appendActivityLog(Context context, String userId, String category, String message, String level) {
        try {
            SharedPreferences ws = getUserWorkspacePrefs(context, userId);
            JSONArray arr = new JSONArray(ws.getString("logs_json", "[]"));
            JSONObject item = new JSONObject();
            String ts = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
            item.put("id", UUID.randomUUID().toString().substring(0, 8));
            item.put("time", ts);
            item.put("category", category);
            item.put("message", message);
            item.put("level", level);

            JSONArray next = new JSONArray();
            next.put(item);
            for (int i = 0; i < Math.min(arr.length(), 149); i++) {
                next.put(arr.get(i));
            }
            ws.edit().putString("logs_json", next.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public static synchronized void clearActivityLogs(Context context, String userId) {
        SharedPreferences ws = getUserWorkspacePrefs(context, userId);
        ws.edit().putString("logs_json", "[]").apply();
    }

    public static String getWorkspaceSnapshotJson(Context context, AuthSession session) {
        try {
            ensureDefaultUserWorkspace(context, session.userId, session.username);
            SharedPreferences ws = getUserWorkspacePrefs(context, session.userId);
            JSONObject root = new JSONObject();
            root.put("userId", session.userId);
            root.put("username", session.username);
            root.put("serverUrl", getUserServerUrl(context, session.userId));
            root.put("serverStatus", ws.getString("server_status", "CHECKING"));
            root.put("lastPhone", ws.getString("last_phone", ""));
            root.put("lastPairingCode", ws.getString("last_pairing_code", ""));
            root.put("lastPairingPhone", ws.getString("last_pairing_phone", ""));
            root.put("botJsScript", ws.getString("bot_js_script", ""));
            root.put("sessions", new JSONArray(ws.getString("sessions_json", "[]")));
            root.put("logs", new JSONArray(ws.getString("logs_json", "[]")));
            return root.toString();
        } catch (Exception e) {
            return "{}";
        }
    }
}
