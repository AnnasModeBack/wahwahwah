package com.annas.stealth;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.resource.bitmap.RoundedCorners;

public class LoginActivity extends AppCompatActivity {

    private EditText etUsername, etPassword;
    private Button btnLogin, btnGoRegister;
    private TextView tvStatus;
    private ProgressBar progressBar;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        UserSessionIsolationStore.AuthSession existing = UserSessionIsolationStore.getActiveSession(this);
        if (existing.loggedIn) {
            startActivity(new Intent(this, MainActivity.class));
            finish();
            return;
        }

        setContentView(R.layout.activity_login);

        etUsername = findViewById(R.id.etLoginUsername);
        etPassword = findViewById(R.id.etLoginPassword);
        btnLogin = findViewById(R.id.btnLoginSubmit);
        btnGoRegister = findViewById(R.id.btnGoToRegister);
        tvStatus = findViewById(R.id.tvLoginStatus);
        progressBar = findViewById(R.id.pbLogin);

        ImageView ivAnime = findViewById(R.id.ivLoginAnimeGif);
        if (ivAnime != null) {
            Glide.with(this)
                    .asGif()
                    .load(R.raw.p)
                    .transform(new RoundedCorners(28))
                    .into(ivAnime);
        }

        String prefill = getIntent().getStringExtra("registered_username");
        if (prefill != null && !prefill.isEmpty()) {
            etUsername.setText(prefill);
            tvStatus.setText("Akun berhasil didaftarkan. Silakan masuk.");
            tvStatus.setTextColor(getColor(R.color.emerald_primary));
        }

        btnLogin.setOnClickListener(v -> attemptLogin());
        btnGoRegister.setOnClickListener(v -> startActivity(new Intent(LoginActivity.this, RegisterActivity.class)));
    }

    private void attemptLogin() {
        String user = etUsername.getText().toString().trim();
        String pass = etPassword.getText().toString().trim();

        if (user.isEmpty() || pass.isEmpty()) {
            tvStatus.setText("Username dan password wajib diisi.");
            tvStatus.setTextColor(getColor(R.color.danger_rose));
            return;
        }

        if (!NetworkStatusHelper.isOnline(this)) {
            tvStatus.setText("Tidak ada koneksi internet.");
            tvStatus.setTextColor(getColor(R.color.danger_rose));
            return;
        }

        setLoading(true);
        tvStatus.setText("Memverifikasi akun ke server autentikasi...");
        tvStatus.setTextColor(getColor(R.color.text_slate_muted));

        GitHubAuthClient.login(user, pass, new GitHubAuthClient.AuthCallback() {
            @Override
            public void onSuccess(String message) {
                setLoading(false);
                UserSessionIsolationStore.createAuthenticatedSession(LoginActivity.this, user);
                Intent intent = new Intent(LoginActivity.this, MainActivity.class);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                startActivity(intent);
                finish();
            }

            @Override
            public void onError(String error) {
                setLoading(false);
                tvStatus.setText(error);
                tvStatus.setTextColor(getColor(R.color.danger_rose));
            }
        });
    }

    private void setLoading(boolean loading) {
        progressBar.setVisibility(loading ? View.VISIBLE : View.GONE);
        btnLogin.setEnabled(!loading);
        btnGoRegister.setEnabled(!loading);
    }
}
