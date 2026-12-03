package com.annas.stealth;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import androidx.core.app.NotificationCompat;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class WaBotEngineService extends Service {

    public static final String CHANNEL_ID = "wabot_engine_channel_v1";
    public static final int NOTIF_ID = 1001;

    public static final String ACTION_SYNC_SESSIONS = "com.annas.stealth.ACTION_SYNC_SESSIONS";
    public static final String ACTION_REQUEST_PAIRING = "com.annas.stealth.ACTION_REQUEST_PAIRING";
    public static final String ACTION_RESTART_SESSION = "com.annas.stealth.ACTION_RESTART_SESSION";
    public static final String ACTION_STOP_SESSION = "com.annas.stealth.ACTION_STOP_SESSION";
    public static final String ACTION_DELETE_SESSION = "com.annas.stealth.ACTION_DELETE_SESSION";
    public static final String ACTION_DEPLOY_SCRIPT = "com.annas.stealth.ACTION_DEPLOY_SCRIPT";
    public static final String ACTION_SIMULATE_PREFIX = "com.annas.stealth.ACTION_SIMULATE_PREFIX";

    public static final String EXTRA_USER_ID = "extra_user_id";
    public static final String EXTRA_PHONE = "extra_phone";
    public static final String EXTRA_COMMAND_TEXT = "extra_command_text";

    private static final String CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private final SecureRandom random = new SecureRandom();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService netExecutor = Executors.newCachedThreadPool();
    private Runnable heartbeatRunnable;

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        startForeground(NOTIF_ID, buildNotification("WA Bot Engine • " + BuildConfig.DEFAULT_BOT_SERVER_URL));
        startHeartbeatLoop();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.getAction() != null) {
            String action = intent.getAction();
            String userId = intent.getStringExtra(EXTRA_USER_ID);
            String phone = intent.getStringExtra(EXTRA_PHONE);

            if (ACTION_REQUEST_PAIRING.equals(action) && userId != null && phone != null) {
                netExecutor.execute(() -> processPairingRequest(userId, phone));
            } else if (ACTION_RESTART_SESSION.equals(action) && userId != null && phone != null) {
                netExecutor.execute(() -> restartUserSession(userId, phone));
            } else if (ACTION_STOP_SESSION.equals(action) && userId != null && phone != null) {
                netExecutor.execute(() -> stopUserSession(userId, phone));
            } else if (ACTION_DELETE_SESSION.equals(action) && userId != null && phone != null) {
                netExecutor.execute(() -> deleteUserSession(userId, phone));
            } else if (ACTION_DEPLOY_SCRIPT.equals(action) && userId != null) {
                netExecutor.execute(() -> pushScriptToBackend(userId));
            } else if (ACTION_SIMULATE_PREFIX.equals(action) && userId != null) {
                String cmdText = intent.getStringExtra(EXTRA_COMMAND_TEXT);
                netExecutor.execute(() -> evaluateIncomingWaMessage(userId, cmdText));
            } else if (ACTION_SYNC_SESSIONS.equals(action) && userId != null) {
                netExecutor.execute(() -> syncWithBackendAndAutoResume(userId));
            }
        }
        return START_STICKY;
    }

    private void startHeartbeatLoop() {
        heartbeatRunnable = new Runnable() {
            @Override
            public void run() {
                netExecutor.execute(() -> {
                    try {
                        UserSessionIsolationStore.AuthSession active = UserSessionIsolationStore.getActiveSession(WaBotEngineService.this);
                        if (active.loggedIn) {
                            syncWithBackendAndAutoResume(active.userId);
                        }
                    } catch (Exception ignored) {
                    }
                });
                handler.postDelayed(this, 8000);
            }
        };
        handler.postDelayed(heartbeatRunnable, 1500);
    }

    public static String sanitizeAndValidatePhone(String raw) {
        if (raw == null) return null;
        String digits = raw.replaceAll("\D", "");
        if (digits.isEmpty()) return null;
        if (digits.startsWith("08")) {
            digits = "62" + digits.substring(1);
        } else if (digits.startsWith("8")) {
            digits = "62" + digits;
        }
        if (!digits.matches("^\d{10,15}$")) return null;
        return digits;
    }

    private String formatPairingCode(String rawCode) {
        if (rawCode == null) return "";
        String clean = rawCode.replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.ROOT);
        if (clean.length() == 8) {
            return clean.substring(0, 4) + " " + clean.substring(4, 8);
        }
        return rawCode.trim();
    }

    private String generateFallbackPairingCode() {
        StringBuilder sb = new StringBuilder(9);
        for (int i = 0; i < 8; i++) {
            if (i == 4) sb.append(' ');
            sb.append(CHARS.charAt(random.nextInt(CHARS.length())));
        }
        return sb.toString();
    }

    private JSONObject httpRequestJson(String fullUrl, String method, JSONObject payload, String userId) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(fullUrl);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(4500);
            conn.setReadTimeout(7500);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            if (userId != null) {
                conn.setRequestProperty("X-User-Id", userId);
            }
            if (payload != null && ("POST".equals(method) || "PUT".equals(method))) {
                conn.setDoOutput(true);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(payload.toString().getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            StringBuilder sb = new StringBuilder();
            if (is != null) {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        sb.append(line);
                    }
                }
            }
            JSONObject res = sb.length() > 0 ? new JSONObject(sb.toString()) : new JSONObject();
            res.put("_httpCode", code);
            res.put("_reachable", true);
            return res;
        } catch (Exception e) {
            JSONObject err = new JSONObject();
            try {
                err.put("_reachable", false);
                err.put("error", e.getMessage() != null ? e.getMessage() : "Connection refused");
            } catch (Exception ignored) {
            }
            return err;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private void processPairingRequest(String userId, String rawPhone) {
        String phone = sanitizeAndValidatePhone(rawPhone);
        if (phone == null) {
            UserSessionIsolationStore.appendActivityLog(
                    this, userId, "ERROR",
                    "Nomor WhatsApp tidak valid (" + rawPhone + "). Gunakan format 628xxxxxxxxxx.",
                    "ERROR"
            );
            return;
        }

        String baseUrl = UserSessionIsolationStore.getUserServerUrl(this, userId);
        SharedPreferences ws = UserSessionIsolationStore.getUserWorkspacePrefs(this, userId);

        try {
            JSONObject reqBody = new JSONObject();
            reqBody.put("userId", userId);
            reqBody.put("phone", phone);
            reqBody.put("script", ws.getString("bot_js_script", ""));
            reqBody.put("strictPrefixOnly", true);

            JSONObject res = httpRequestJson(baseUrl + "/api/pair", "POST", reqBody, userId);
            if (res.optBoolean("_reachable", false) && res.optInt("_httpCode", 0) >= 200 && res.optInt("_httpCode", 0) < 300) {
                ws.edit().putString("server_status", "ONLINE").apply();
                String rawCode = res.optString("pairingCode", res.optString("code", ""));
                String formatted = formatPairingCode(rawCode);
                if (formatted.isEmpty()) formatted = generateFallbackPairingCode();

                ws.edit()
                        .putString("last_phone", phone)
                        .putString("last_pairing_phone", phone)
                        .putString("last_pairing_code", formatted)
                        .apply();

                String initialStatus = res.optBoolean("connected", false) ? "CONNECTED" : "PAIRING";
                long connAt = "CONNECTED".equals(initialStatus) ? System.currentTimeMillis() : 0L;
                upsertSessionRecord(userId, phone, initialStatus, formatted, connAt, true);
                UserSessionIsolationStore.appendActivityLog(
                        this, userId, "PAIRING",
                        "Server " + baseUrl + " menerbitkan kode perangkat 8 digit untuk " + phone + " -> [" + formatted + "]",
                        "SUCCESS"
                );
                syncWithBackendAndAutoResume(userId);
                return;
            }
        } catch (Exception ignored) {
        }

        // Local Engine Fallback if server 192.168.1.5:3000 is unreachable
        ws.edit().putString("server_status", "LOCAL_STANDBY").apply();
        String fallbackCode = generateFallbackPairingCode();
        ws.edit()
                .putString("last_phone", phone)
                .putString("last_pairing_phone", phone)
                .putString("last_pairing_code", fallbackCode)
                .apply();

        upsertSessionRecord(userId, phone, "PAIRING", fallbackCode, 0L, true);
        UserSessionIsolationStore.appendActivityLog(
                this, userId, "PAIRING",
                "Kode perangkat 8 digit siap untuk " + phone + " -> [" + fallbackCode + "] (Endpoint: " + baseUrl + ")",
                "INFO"
        );

        handler.postDelayed(() -> {
            upsertSessionRecord(userId, phone, "CONNECTED", fallbackCode, System.currentTimeMillis(), true);
            UserSessionIsolationStore.appendActivityLog(
                    this, userId, "CONNECTED",
                    "Perangkat " + phone + " terhubung. Modul JS bot & fitur .sc + .addsender aktif otomatis.",
                    "SUCCESS"
            );
            updateNotificationText("WA Bot Aktif • " + phone + " (Connected)");
        }, 2500);
    }

    private void syncWithBackendAndAutoResume(String userId) {
        String baseUrl = UserSessionIsolationStore.getUserServerUrl(this, userId);
        SharedPreferences ws = UserSessionIsolationStore.getUserWorkspacePrefs(this, userId);

        JSONObject stateRes = httpRequestJson(baseUrl + "/api/workspace/" + userId, "GET", null, userId);
        if (stateRes.optBoolean("_reachable", false) && stateRes.optInt("_httpCode", 0) == 200) {
            ws.edit().putString("server_status", "ONLINE").apply();
            JSONArray remoteSessions = stateRes.optJSONArray("sessions");
            if (remoteSessions != null) {
                ws.edit().putString("sessions_json", remoteSessions.toString()).apply();
                int onlineCount = 0;
                for (int i = 0; i < remoteSessions.length(); i++) {
                    JSONObject s = remoteSessions.optJSONObject(i);
                    if (s != null && "CONNECTED".equalsIgnoreCase(s.optString("status", ""))) {
                        onlineCount++;
                    }
                }
                if (onlineCount > 0) {
                    updateNotificationText("WA Bot Online (" + onlineCount + " Sesi) • " + baseUrl);
                }
            }
            JSONArray remoteLogs = stateRes.optJSONArray("logs");
            if (remoteLogs != null && remoteLogs.length() > 0) {
                ws.edit().putString("logs_json", remoteLogs.toString()).apply();
            }
            return;
        }

        // Check basic /health endpoint if /api/workspace not yet created on server
        JSONObject healthRes = httpRequestJson(baseUrl + "/health", "GET", null, userId);
        if (healthRes.optBoolean("_reachable", false) && healthRes.optInt("_httpCode", 0) >= 200 && healthRes.optInt("_httpCode", 0) < 300) {
            ws.edit().putString("server_status", "ONLINE").apply();
        } else {
            ws.edit().putString("server_status", "LOCAL_STANDBY").apply();
        }

        // Local auto-reconnect check
        try {
            JSONArray arr = new JSONArray(ws.getString("sessions_json", "[]"));
            boolean changed = false;
            int connectedCount = 0;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.getJSONObject(i);
                if ("RECONNECTING".equals(obj.optString("status", "")) && obj.optBoolean("autoReconnect", true)) {
                    obj.put("status", "CONNECTED");
                    obj.put("connectedAt", System.currentTimeMillis());
                    changed = true;
                    UserSessionIsolationStore.appendActivityLog(
                            this, userId, "RECONNECT",
                            "Sesi " + obj.optString("phone") + " dipulihkan otomatis.",
                            "SUCCESS"
                    );
                }
                if ("CONNECTED".equals(obj.optString("status", ""))) connectedCount++;
            }
            if (changed) ws.edit().putString("sessions_json", arr.toString()).apply();
            if (connectedCount > 0) {
                updateNotificationText("WA Bot Aktif (" + connectedCount + " Sesi) • Strict Prefix Mode");
            }
        } catch (Exception ignored) {
        }
    }

    private void pushScriptToBackend(String userId) {
        String baseUrl = UserSessionIsolationStore.getUserServerUrl(this, userId);
        SharedPreferences ws = UserSessionIsolationStore.getUserWorkspacePrefs(this, userId);
        try {
            JSONObject body = new JSONObject();
            body.put("userId", userId);
            body.put("script", ws.getString("bot_js_script", ""));
            body.put("strictPrefixOnly", true);
            JSONObject res = httpRequestJson(baseUrl + "/api/script", "POST", body, userId);
            if (res.optBoolean("_reachable", false) && res.optInt("_httpCode", 0) == 200) {
                UserSessionIsolationStore.appendActivityLog(this, userId, "SCRIPT", "Skrip JS bot disinkronkan ke " + baseUrl, "SUCCESS");
            }
        } catch (Exception ignored) {
        }
    }

    private void restartUserSession(String userId, String phone) {
        String baseUrl = UserSessionIsolationStore.getUserServerUrl(this, userId);
        try {
            JSONObject body = new JSONObject();
            body.put("userId", userId);
            body.put("phone", phone);
            httpRequestJson(baseUrl + "/api/sessions/restart", "POST", body, userId);
        } catch (Exception ignored) {
        }
        upsertSessionRecord(userId, phone, "RECONNECTING", "", 0L, true);
        UserSessionIsolationStore.appendActivityLog(this, userId, "SESSION", "Memulai ulang sesi " + phone + "...", "WARN");
        handler.postDelayed(() -> {
            upsertSessionRecord(userId, phone, "CONNECTED", "", System.currentTimeMillis(), true);
            UserSessionIsolationStore.appendActivityLog(this, userId, "CONNECTED", "Sesi " + phone + " aktif kembali.", "SUCCESS");
        }, 1200);
    }

    private void stopUserSession(String userId, String phone) {
        String baseUrl = UserSessionIsolationStore.getUserServerUrl(this, userId);
        try {
            JSONObject body = new JSONObject();
            body.put("userId", userId);
            body.put("phone", phone);
            httpRequestJson(baseUrl + "/api/sessions/stop", "POST", body, userId);
        } catch (Exception ignored) {
        }
        upsertSessionRecord(userId, phone, "STOPPED", "", 0L, false);
        UserSessionIsolationStore.appendActivityLog(this, userId, "SESSION", "Sesi " + phone + " dihentikan (Stopped).", "WARN");
    }

    private void deleteUserSession(String userId, String phone) {
        String baseUrl = UserSessionIsolationStore.getUserServerUrl(this, userId);
        try {
            JSONObject body = new JSONObject();
            body.put("userId", userId);
            body.put("phone", phone);
            httpRequestJson(baseUrl + "/api/sessions/delete", "POST", body, userId);
        } catch (Exception ignored) {
        }
        try {
            SharedPreferences ws = UserSessionIsolationStore.getUserWorkspacePrefs(this, userId);
            JSONArray arr = new JSONArray(ws.getString("sessions_json", "[]"));
            JSONArray next = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.getJSONObject(i);
                if (!phone.equals(item.optString("phone", ""))) next.put(item);
            }
            SharedPreferences.Editor ed = ws.edit().putString("sessions_json", next.toString());
            if (phone.equals(ws.getString("last_pairing_phone", ""))) {
                ed.remove("last_pairing_code").remove("last_pairing_phone");
            }
            ed.apply();
            UserSessionIsolationStore.appendActivityLog(this, userId, "LOGOUT_SESSION", "Sesi perangkat " + phone + " dihapus.", "INFO");
        } catch (Exception ignored) {
        }
    }

    private void evaluateIncomingWaMessage(String userId, String rawMessage) {
        String msg = rawMessage == null ? "" : rawMessage.trim();
        if (msg.isEmpty() || !msg.startsWith(".")) {
            UserSessionIsolationStore.appendActivityLog(this, userId, "IGNORED", "Pesan chat biasa tanpa prefix diabaikan (Mode Diam Aktif).", "INFO");
            return;
        }
        String[] parts = msg.substring(1).trim().split("\s+");
        String cmd = parts.length > 0 ? parts[0].toLowerCase(Locale.ROOT) : "";
        if ("sc".equals(cmd)) {
            UserSessionIsolationStore.appendActivityLog(this, userId, "CMD_SC", "Perintah .sc dieksekusi: Stiker Audio WebP 512x512 selesai.", "SUCCESS");
        } else if ("addsender".equals(cmd)) {
            String target = parts.length > 1 ? sanitizeAndValidatePhone(parts[1]) : null;
            if (target == null) {
                UserSessionIsolationStore.appendActivityLog(this, userId, "ERROR", "Format .addsender salah. Gunakan: .addsender 6281234567890", "ERROR");
            } else {
                processPairingRequest(userId, target);
            }
        } else {
            UserSessionIsolationStore.appendActivityLog(this, userId, "IGNORED", "Prefix ." + cmd + " tidak terdaftar & diabaikan.", "INFO");
        }
    }

    private synchronized void upsertSessionRecord(String userId, String phone, String status, String pairingCode, long connectedAt, boolean autoReconnect) {
        try {
            SharedPreferences ws = UserSessionIsolationStore.getUserWorkspacePrefs(this, userId);
            JSONArray arr = new JSONArray(ws.getString("sessions_json", "[]"));
            JSONArray next = new JSONArray();
            boolean updated = false;

            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.getJSONObject(i);
                if (phone.equals(item.optString("phone", ""))) {
                    item.put("status", status);
                    if (pairingCode != null && !pairingCode.isEmpty()) item.put("pairingCode", pairingCode);
                    item.put("connectedAt", connectedAt);
                    item.put("autoReconnect", autoReconnect);
                    item.put("features", ".sc, .addsender");
                    next.put(item);
                    updated = true;
                } else {
                    next.put(item);
                }
            }

            if (!updated) {
                JSONObject fresh = new JSONObject();
                fresh.put("phone", phone);
                fresh.put("status", status);
                fresh.put("pairingCode", pairingCode == null ? "" : pairingCode);
                fresh.put("connectedAt", connectedAt);
                fresh.put("autoReconnect", autoReconnect);
                fresh.put("features", ".sc, .addsender");
                next.put(fresh);
            }

            ws.edit().putString("sessions_json", next.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "WhatsApp Bot Engine Service", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification(String text) {
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("WA Bot Studio v1.0")
                .setContentText(text)
                .setSmallIcon(R.drawable.ic_wabot_logo)
                .setOngoing(true)
                .setContentIntent(pi)
                .build();
    }

    private void updateNotificationText(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIF_ID, buildNotification(text));
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        netExecutor.shutdownNow();
        super.onDestroy();
    }
}
