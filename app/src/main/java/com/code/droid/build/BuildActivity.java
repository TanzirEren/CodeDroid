package com.code.droid.build;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class BuildActivity extends AppCompatActivity {
    public static final String EXTRA_ID = "project_id";

    private TextView logView, titleView, statusView;
    private ScrollView scroll;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat time = new SimpleDateFormat("HH:mm:ss", Locale.US);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeManager.apply(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_build);
        logView = findViewById(R.id.tv_log);
        titleView = findViewById(R.id.tv_title);
        statusView = findViewById(R.id.tv_status);
        scroll = findViewById(R.id.scroll_log);
        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        findViewById(R.id.btn_copy).setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("build log", logView.getText().toString()));
            Toast.makeText(this, "Log copied", Toast.LENGTH_SHORT).show();
        });
        long id = getIntent().getLongExtra(EXTRA_ID, -1);
        AppDatabase.IO.execute(() -> run(id));
    }

    private void run(long id) {
        ProjectDao dao = AppDatabase.get(this).projectDao();
        Project p = dao.get(id);
        if (p == null) {
            log("Project not found.", ZipChecker.ERROR);
            setStatus("Error");
            return;
        }
        ui.post(() -> titleView.setText(p.name));
        setStatus("Checking...");
        log("Project: " + p.name, ZipChecker.INFO);
        log("Checking project zip...", ZipChecker.INFO);
        boolean ok = ZipChecker.check(new File(p.zipPath), this::log);
        if (ok) {
            dao.setStatus(id, "Ready");
            log("Gradle build engine is added in the next steps.", ZipChecker.INFO);
            setStatus("Ready");
        } else {
            dao.setStatus(id, "Unsupported");
            log("Build stopped.", ZipChecker.ERROR);
            setStatus("Stopped");
        }
    }

    private void setStatus(String s) {
        ui.post(() -> statusView.setText(s));
    }

    private void log(String text, int level) {
        int color;
        switch (level) {
            case ZipChecker.WARN: color = Color.parseColor("#FFB74D"); break;
            case ZipChecker.ERROR: color = Color.parseColor("#FF6B6B"); break;
            case ZipChecker.OK: color = Color.parseColor("#69DB7C"); break;
            default: color = Color.parseColor("#D6DEE6");
        }
        final int c = color;
        final String line = time.format(new Date()) + "  " + text + "\n";
        ui.post(() -> {
            SpannableString ss = new SpannableString(line);
            ss.setSpan(new ForegroundColorSpan(c), 0, ss.length(), 0);
            logView.append(ss);
            scroll.post(() -> scroll.fullScroll(ScrollView.FOCUS_DOWN));
        });
    }
}
