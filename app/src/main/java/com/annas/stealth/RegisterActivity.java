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

public class RegisterActivity extends AppCompatActivity {

    private EditText etUsername, etPassword, etConfirmPassword;
    private Button btnRegister, btnBackLogin;
    private TextView tvStatus;
    private ProgressBar progressBar;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_register);

        etUsername = findViewById(R.id.etRegUsername);
        etPassword = findViewById(R.id.etRegPassword);
        etConfirmPassword = findViewById(R.id.etRegConfirmPassword);
        btnRegister = findViewById(R.id.btnRegisterSubmit);
        btnBackLogin = findViewById(R.id.btnBackToLogin);
        tvStatus = findViewById(R.id.tvRegisterStatus);
        progressBar = findViewById(R.id.pbRegister);

        ImageView ivAnime = findViewById(R.id.ivRegisterAnimeGif);
        if (ivAnime != null) {
            Glide.with(this)
                    .asGif()
                    .load(R.raw.p)
                    .transform(new RoundedCorners(26))
                    .into(ivAnime);
        }

        btnRegister.setOnClickListener(v -> attemptRegister());
        btnBackLogin.setOnClickListener(v -> finish());
    }

    private void attemptRegister() {
        String user = etUsername.getText().toString().trim();
        String pass = etPassword.getText().toString().trim();
        String confirm = etConfirmPassword.getText().toString().trim();

        if (user.length() < 3) {
            tvStatus.setText("Username minimal 3 karakter.");
            tvStatus.setTextColor(getColor(R.color.danger_rose));
            return;
        }
        if (pass.length() < 4) {
            tvStatus.setText("Password minimal 4 karakter.");
            tvStatus.setTextColor(getColor(R.color.danger_rose));
            return;
        }
        if (!pass.equals(confirm)) {
            tvStatus.setText("Konfirmasi password tidak cocok.");
            tvStatus.setTextColor(getColor(R.color.danger_rose));
            return;
        }
        if (!NetworkStatusHelper.isOnline(this)) {
            tvStatus.setText("Tidak ada koneksi internet.");
            tvStatus.setTextColor(getColor(R.color.danger_rose));
            return;
        }

        setLoading(true);
        tvStatus.setText("Mendaftarkan akun ke server...");
        tvStatus.setTextColor(getColor(R.color.text_slate_muted));

        GitHubAuthClient.register(user, pass, new GitHubAuthClient.AuthCallback() {
            @Override
            public void onSuccess(String message) {
                setLoading(false);
                Intent intent = new Intent(RegisterActivity.this, LoginActivity.class);
                intent.putExtra("registered_username", user);
                intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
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
        btnRegister.setEnabled(!loading);
        btnBackLogin.setEnabled(!loading);
    }
}
