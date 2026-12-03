package com.annas.stealth;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

public class MainActivity extends AppCompatActivity {

    private WebView webView;
    private TextView tvAccountHeader;
    private UserSessionIsolationStore.AuthSession activeSession;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private Runnable refreshTicker;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        activeSession = UserSessionIsolationStore.getActiveSession(this);
        if (!activeSession.loggedIn) {
            redirectToLogin();
            return;
        }

        setContentView(R.layout.activity_main);

        tvAccountHeader = findViewById(R.id.tvActiveAccountHeader);
        Button btnLogout = findViewById(R.id.btnLogoutAccount);
        webView = findViewById(R.id.webViewDashboard);

        tvAccountHeader.setText("@" + activeSession.username + " • " + activeSession.userId);
        btnLogout.setOnClickListener(v -> performAccountLogout());

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.POST_NOTIFICATIONS}, 201);
            }
        }

        startBotForegroundService(WaBotEngineService.ACTION_SYNC_SESSIONS, null, null);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);

        webView.setWebChromeClient(new WebChromeClient());
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                pushSnapshotToWeb();
            }
        });
        webView.addJavascriptInterface(new WaBotAndroidBridge(), "AndroidBridge");
        webView.loadUrl("file:///android_asset/wabot_dashboard.html");

        refreshTicker = new Runnable() {
            @Override
            public void run() {
                pushSnapshotToWeb();
                uiHandler.postDelayed(this, 1500);
            }
        };
        uiHandler.postDelayed(refreshTicker, 1500);
    }

    private void pushSnapshotToWeb() {
        if (webView == null || activeSession == null) return;
        String json = UserSessionIsolationStore.getWorkspaceSnapshotJson(this, activeSession);
        String escaped = json.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n").replace("\r", "");
        webView.evaluateJavascript("if(window.onAndroidStateUpdate){window.onAndroidStateUpdate('" + escaped + "');}", null);
    }

    private void startBotForegroundService(String action, String phone, String extraCmd) {
        if (activeSession == null || !activeSession.loggedIn) return;
        Intent svc = new Intent(this, WaBotEngineService.class);
        svc.setAction(action);
        svc.putExtra(WaBotEngineService.EXTRA_USER_ID, activeSession.userId);
        if (phone != null) svc.putExtra(WaBotEngineService.EXTRA_PHONE, phone);
        if (extraCmd != null) svc.putExtra(WaBotEngineService.EXTRA_COMMAND_TEXT, extraCmd);
        ContextCompat.startForegroundService(this, svc);
    }

    private void performAccountLogout() {
        UserSessionIsolationStore.clearActiveSession(this);
        redirectToLogin();
    }

    private void redirectToLogin() {
        Intent intent = new Intent(this, LoginActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
        finish();
    }

    @Override
    protected void onResume() {
        super.onResume();
        UserSessionIsolationStore.AuthSession check = UserSessionIsolationStore.getActiveSession(this);
        if (!check.loggedIn) {
            redirectToLogin();
            return;
        }
        activeSession = check;
        pushSnapshotToWeb();
    }

    @Override
    protected void onDestroy() {
        uiHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    public class WaBotAndroidBridge {

        @JavascriptInterface
        public String getSnapshot() {
            if (activeSession == null || !activeSession.loggedIn) return "{}";
            return UserSessionIsolationStore.getWorkspaceSnapshotJson(MainActivity.this, activeSession);
        }

        @JavascriptInterface
        public void updateServerUrl(String url) {
            if (activeSession == null || !activeSession.loggedIn) return;
            UserSessionIsolationStore.setUserServerUrl(MainActivity.this, activeSession.userId, url);
            String saved = UserSessionIsolationStore.getUserServerUrl(MainActivity.this, activeSession.userId);
            UserSessionIsolationStore.appendActivityLog(
                    MainActivity.this, activeSession.userId, "SERVER",
                    "Endpoint backend diatur ke " + saved, "INFO"
            );
            startBotForegroundService(WaBotEngineService.ACTION_SYNC_SESSIONS, null, null);
            runOnUiThread(() -> {
                Toast.makeText(MainActivity.this, "Endpoint disimpan: " + saved, Toast.LENGTH_SHORT).show();
                pushSnapshotToWeb();
            });
        }

        @JavascriptInterface
        public void requestPairing(String phoneInput) {
            if (activeSession == null || !activeSession.loggedIn) return;
            String clean = WaBotEngineService.sanitizeAndValidatePhone(phoneInput);
            if (clean == null) {
                UserSessionIsolationStore.appendActivityLog(
                        MainActivity.this, activeSession.userId, "ERROR",
                        "Nomor telepon tidak valid. Masukkan format 628xxxxxxxxxx (10-15 digit).",
                        "ERROR"
                );
                runOnUiThread(MainActivity.this::pushSnapshotToWeb);
                return;
            }
            startBotForegroundService(WaBotEngineService.ACTION_REQUEST_PAIRING, clean, null);
            runOnUiThread(() -> {
                Toast.makeText(MainActivity.this, "Meminta kode pairing 8 digit ke server...", Toast.LENGTH_SHORT).show();
                pushSnapshotToWeb();
            });
        }

        @JavascriptInterface
        public void copyPairingCode(String code) {
            if (code == null || code.trim().isEmpty()) return;
            runOnUiThread(() -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("WA_PAIRING_CODE", code.trim()));
                }
                Toast.makeText(MainActivity.this, "Kode pairing disalin: " + code.trim(), Toast.LENGTH_SHORT).show();
            });
        }

        @JavascriptInterface
        public void saveBotScript(String scriptContent) {
            if (activeSession == null || !activeSession.loggedIn) return;
            UserSessionIsolationStore.getUserWorkspacePrefs(MainActivity.this, activeSession.userId)
                    .edit()
                    .putString("bot_js_script", scriptContent == null ? "" : scriptContent)
                    .apply();
            UserSessionIsolationStore.appendActivityLog(
                    MainActivity.this, activeSession.userId, "SCRIPT",
                    "Skrip JS bot disimpan & didaftarkan pada ruang kerja " + activeSession.userId,
                    "SUCCESS"
            );
            startBotForegroundService(WaBotEngineService.ACTION_DEPLOY_SCRIPT, null, null);
            runOnUiThread(() -> {
                Toast.makeText(MainActivity.this, "Skrip JS tersimpan & aktif", Toast.LENGTH_SHORT).show();
                pushSnapshotToWeb();
            });
        }

        @JavascriptInterface
        public void resetBotScript() {
            if (activeSession == null || !activeSession.loggedIn) return;
            String def = UserSessionIsolationStore.getDefaultBotEngineScript(activeSession.userId, activeSession.username);
            saveBotScript(def);
        }

        @JavascriptInterface
        public void restartSession(String phone) {
            if (activeSession == null || !activeSession.loggedIn) return;
            startBotForegroundService(WaBotEngineService.ACTION_RESTART_SESSION, phone, null);
            runOnUiThread(MainActivity.this::pushSnapshotToWeb);
        }

        @JavascriptInterface
        public void stopSession(String phone) {
            if (activeSession == null || !activeSession.loggedIn) return;
            startBotForegroundService(WaBotEngineService.ACTION_STOP_SESSION, phone, null);
            runOnUiThread(MainActivity.this::pushSnapshotToWeb);
        }

        @JavascriptInterface
        public void deleteSession(String phone) {
            if (activeSession == null || !activeSession.loggedIn) return;
            startBotForegroundService(WaBotEngineService.ACTION_DELETE_SESSION, phone, null);
            runOnUiThread(() -> {
                Toast.makeText(MainActivity.this, "Sesi " + phone + " dihapus", Toast.LENGTH_SHORT).show();
                pushSnapshotToWeb();
            });
        }

        @JavascriptInterface
        public void simulateIncomingMessage(String messageText) {
            if (activeSession == null || !activeSession.loggedIn) return;
            startBotForegroundService(WaBotEngineService.ACTION_SIMULATE_PREFIX, null, messageText);
            runOnUiThread(MainActivity.this::pushSnapshotToWeb);
        }

        @JavascriptInterface
        public void clearLogs() {
            if (activeSession == null || !activeSession.loggedIn) return;
            UserSessionIsolationStore.clearActivityLogs(MainActivity.this, activeSession.userId);
            runOnUiThread(MainActivity.this::pushSnapshotToWeb);
        }
    }
}
