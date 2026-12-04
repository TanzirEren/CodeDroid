package com.code.droid.build;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.style.ForegroundColorSpan;
import android.view.WindowManager;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class SetupActivity extends AppCompatActivity implements EnvManager.Listener {
    public static final String EXTRA_REPAIR = "repair";
    private TextView statusView, progressLabel, logView;
    private LinearProgressIndicator progress;
    private ScrollView scroll;
    private MaterialButton installBtn, resetBtn;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat time = new SimpleDateFormat("HH:mm:ss", Locale.US);
    private final SpannableStringBuilder pending = new SpannableStringBuilder();
    private boolean flushScheduled;
    private EnvInstaller installer;
    private Thread worker;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeManager.apply(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_setup);
        statusView = findViewById(R.id.tv_env_status);
        progressLabel = findViewById(R.id.tv_progress_label);
        logView = findViewById(R.id.tv_log);
        progress = findViewById(R.id.progress);
        scroll = findViewById(R.id.scroll_log);
        installBtn = findViewById(R.id.btn_install);
        resetBtn = findViewById(R.id.btn_reset);
        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        findViewById(R.id.btn_copy).setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("setup log", logView.getText().toString()));
            Toast.makeText(this, "Log copied", Toast.LENGTH_SHORT).show();
        });
        installBtn.setOnClickListener(v -> {
            if (worker != null && worker.isAlive()) installer.cancel();
            else startInstall();
        });
        resetBtn.setOnClickListener(v -> new MaterialAlertDialogBuilder(this)
                .setTitle("Reset environment?")
                .setMessage("This deletes the Linux rootfs, JDK, Gradle and SDK. You can install again later.")
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Reset", (d, w) -> resetEnv())
                .show());
        refreshStatus();
        if (getIntent().getBooleanExtra(EXTRA_REPAIR, false) && savedInstanceState == null) startRepair();
    }

    private void startRepair() {
        if (worker != null && worker.isAlive()) return;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        installer = new EnvInstaller(this, this);
        worker = new Thread(() -> {
            boolean ok = installer.repair();
            ui.post(() -> {
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                refreshStatus();
                if (ok) Toast.makeText(this, "Repair finished", Toast.LENGTH_LONG).show();
            });
        }, "env-repair");
        worker.start();
        refreshStatus();
    }

    private void refreshStatus() {
        boolean running = worker != null && worker.isAlive();
        statusView.setText("Status: " + EnvManager.statusText(this));
        installBtn.setText(running ? "Cancel" : (EnvManager.isReady(this) ? "Re-check" : "Install"));
        resetBtn.setEnabled(!running);
    }

    private void startInstall() {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        installer = new EnvInstaller(this, this);
        worker = new Thread(() -> {
            boolean ok = installer.run();
            ui.post(() -> {
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                refreshStatus();
                if (ok) Toast.makeText(this, "Build environment ready", Toast.LENGTH_LONG).show();
            });
        }, "env-installer");
        worker.start();
        refreshStatus();
    }

    private void resetEnv() {
        new Thread(() -> {
            EnvManager.deleteRecursive(EnvManager.base(this));
            ui.post(() -> {
                logView.setText("");
                progress.setProgressCompat(0, false);
                progressLabel.setText("");
                log("Environment deleted.", ZipChecker.INFO);
                refreshStatus();
            });
        }).start();
    }

    @Override
    public void progress(int percent, String label) {
        ui.post(() -> {
            progress.setProgressCompat(percent, true);
            progressLabel.setText(percent + "%  " + label);
        });
    }

    @Override
    public void log(String text, int level) {
        int color;
        switch (level) {
            case ZipChecker.WARN: color = Color.parseColor("#FFB74D"); break;
            case ZipChecker.ERROR: color = Color.parseColor("#FF6B6B"); break;
            case ZipChecker.OK: color = Color.parseColor("#69DB7C"); break;
            default: color = Color.parseColor("#D6DEE6");
        }
        SpannableString ss = new SpannableString(time.format(new Date()) + "  " + text + "\n");
        ss.setSpan(new ForegroundColorSpan(color), 0, ss.length(), 0);
        ui.post(() -> {
            pending.append(ss);
            if (!flushScheduled) {
                flushScheduled = true;
                ui.postDelayed(this::flush, 250);
            }
        });
    }

    private void flush() {
        flushScheduled = false;
        if (pending.length() == 0) return;
        logView.append(pending);
        pending.clear();
        if (logView.length() > 400000) {
            CharSequence t = logView.getText();
            logView.setText(t.subSequence(t.length() - 300000, t.length()));
        }
        scroll.post(() -> scroll.fullScroll(ScrollView.FOCUS_DOWN));
    }
}
