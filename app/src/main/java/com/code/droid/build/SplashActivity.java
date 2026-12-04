package com.code.droid.build;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import androidx.appcompat.app.AppCompatActivity;

public class SplashActivity extends AppCompatActivity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeManager.apply(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_splash);
        final android.content.Context app = getApplicationContext();
        if (!BuildManager.get().isRunning()) {
            AppDatabase.IO.execute(() -> {
                try {
                    ProcTools.killStaleProot(app);
                    AppDatabase.get(app).projectDao().fixStale();
                } catch (Exception ignored) {
                }
            });
        }
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            startActivity(new Intent(this, MainActivity.class));
            finish();
        }, 900);
    }
}
