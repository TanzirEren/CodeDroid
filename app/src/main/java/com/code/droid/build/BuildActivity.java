package com.code.droid.build;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.net.ConnectivityManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class BuildActivity extends AppCompatActivity implements BuildManager.Listener {
    public static final String EXTRA_ID = "project_id";
    public static final String EXTRA_AUTO_START = "auto_start";
    private static final int MAX_LINES = 6000, TRIM_LINES = 1000;

    private long id;
    private Project project;
    private boolean autoStart, autoStartDone, attached, wasRunning, chooserShown;
    private TextView logView, titleView, statusView, elapsedView, taskView, hintView;
    private TextView errSummary, errHint, resultView;
    private View cardError, cardResult, rowApk;
    private MaterialButton btnBuild, btnCancel, btnErrAction;
    private LinearProgressIndicator progress;
    private ScrollView scroll;
    private ErrorAnalyzer.Result lastError;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<LogStore.Line> pending = new ArrayList<>();
    private boolean flushScheduled;
    private int lineCount;
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            updateElapsed();
            ui.postDelayed(this, 1000);
        }
    };

    private final ActivityResultLauncher<Intent> saveLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), r -> {
                if (r.getResultCode() != Activity.RESULT_OK || r.getData() == null || r.getData().getData() == null) return;
                if (project == null || project.apkPath == null) return;
                File apk = new File(project.apkPath);
                android.net.Uri dst = r.getData().getData();
                AppDatabase.IO.execute(() -> {
                    boolean ok = ApkTools.copyTo(this, apk, dst);
                    runOnUiThread(() -> Toast.makeText(this, ok ? "APK saved" : "Could not save APK", Toast.LENGTH_SHORT).show());
                });
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeManager.apply(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_build);
        id = getIntent().getLongExtra(EXTRA_ID, -1);
        autoStart = getIntent().getBooleanExtra(EXTRA_AUTO_START, false) && savedInstanceState == null;
        logView = findViewById(R.id.tv_log);
        titleView = findViewById(R.id.tv_title);
        statusView = findViewById(R.id.tv_status);
        elapsedView = findViewById(R.id.tv_elapsed);
        taskView = findViewById(R.id.tv_task);
        hintView = findViewById(R.id.tv_hint);
        errSummary = findViewById(R.id.tv_error_summary);
        errHint = findViewById(R.id.tv_error_hint);
        resultView = findViewById(R.id.tv_result);
        cardError = findViewById(R.id.card_error);
        cardResult = findViewById(R.id.card_result);
        rowApk = findViewById(R.id.row_apk);
        btnBuild = findViewById(R.id.btn_build);
        btnCancel = findViewById(R.id.btn_cancel);
        btnErrAction = findViewById(R.id.btn_error_action);
        progress = findViewById(R.id.progress);
        scroll = findViewById(R.id.scroll_log);

        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        findViewById(R.id.btn_copy).setOnClickListener(v -> copyLog());
        findViewById(R.id.btn_share_log).setOnClickListener(v -> shareLog());
        btnBuild.setOnClickListener(v -> requestBuild());
        btnCancel.setOnClickListener(v -> BuildManager.get().cancel());
        findViewById(R.id.btn_copy_error).setOnClickListener(v -> {
            if (lastError != null) copyText("build error", lastError.summary + "\n" + lastError.hint);
        });
        btnErrAction.setOnClickListener(v -> {
            if (lastError == null) return;
            if (ErrorAnalyzer.ACTION_REPAIR.equals(lastError.action)) {
                Intent i = new Intent(this, SetupActivity.class);
                i.putExtra(SetupActivity.EXTRA_REPAIR, true);
                startActivity(i);
            } else {
                requestBuild();
            }
        });
        findViewById(R.id.btn_install).setOnClickListener(v -> {
            File f = apkFile();
            if (f != null) ApkTools.install(this, f);
        });
        findViewById(R.id.btn_share_apk).setOnClickListener(v -> {
            File f = apkFile();
            if (f != null) ApkTools.share(this, f, ApkTools.APK_MIME, "Share APK");
        });
        findViewById(R.id.btn_save_apk).setOnClickListener(v -> {
            File f = apkFile();
            if (f != null) saveLauncher.launch(ApkTools.saveIntent(f.getName()));
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        BuildManager.get().activityVisible(true);
        loadProject(true);
        ui.post(ticker);
    }

    @Override
    protected void onStop() {
        super.onStop();
        BuildManager.get().activityVisible(false);
        BuildManager.get().detach(this);
        attached = false;
        ui.removeCallbacks(ticker);
    }

    // ---------- project / state ----------

    private void loadProject(boolean replay) {
        AppDatabase.IO.execute(() -> {
            Project p = AppDatabase.get(this).projectDao().get(id);
            ErrorAnalyzer.Result err = null;
            if (p != null && Project.FAILED.equals(p.status) && p.lastLogPath != null) {
                err = ErrorAnalyzer.analyze(LogStore.readTail(new File(p.lastLogPath), 20000));
            }
            final ErrorAnalyzer.Result fe = err;
            runOnUiThread(() -> bind(p, fe, replay));
        });
    }

    private void bind(Project p, ErrorAnalyzer.Result err, boolean replay) {
        if (isFinishing() || isDestroyed()) return;
        if (p == null) {
            titleView.setText("Project not found");
            return;
        }
        project = p;
        titleView.setText(p.name);
        if (replay) {
            if (attached) BuildManager.get().detach(this);
            BuildManager.State s = BuildManager.get().snapshot();
            List<LogStore.Line> ring = BuildManager.get().attach(this);
            attached = true;
            logView.setText("");
            lineCount = 0;
            synchronized (pending) { pending.clear(); }
            List<LogStore.Line> lines = s.running && s.projectId == id
                    ? ring : LogStore.readTail(p.lastLogPath == null ? null : new File(p.lastLogPath), MAX_LINES - 1000);
            enqueue(lines);
        }
        lastError = err;
        updateUi();
        if (autoStart && !autoStartDone) {
            autoStartDone = true;
            requestBuild();
        }
    }

    @Override
    public void onLine(LogStore.Line line) {
        if (BuildManager.get().runningProjectId() != id) return;
        List<LogStore.Line> one = new ArrayList<>(1);
        one.add(line);
        enqueue(one);
    }

    @Override
    public void onState() {
        ui.post(this::updateUi);
    }

    private void updateUi() {
        if (project == null) return;
        BuildManager.State s = BuildManager.get().snapshot();
        boolean running = s.running && s.projectId == id;
        boolean otherRunning = s.running && s.projectId != id;
        if (wasRunning && !running) {
            wasRunning = false;
            loadProject(false);
        }
        wasRunning = running;

        StatusChip.apply(statusView, running ? s.status : project.status);
        progress.setVisibility(running ? View.VISIBLE : View.GONE);
        hintView.setVisibility(running ? View.VISIBLE : View.GONE);
        taskView.setVisibility(running && s.task != null && !s.task.isEmpty() ? View.VISIBLE : View.GONE);
        taskView.setText(s.task);
        btnCancel.setVisibility(running ? View.VISIBLE : View.GONE);
        btnBuild.setVisibility(running ? View.GONE : View.VISIBLE);
        btnBuild.setEnabled(!otherRunning);
        btnBuild.setText(project.lastBuildAt == 0 && Project.NEW.equals(project.status) ? "Build" : "Rebuild");

        File apk = apkFile();
        boolean showApk = !running && apk != null;
        rowApk.setVisibility(showApk ? View.VISIBLE : View.GONE);
        cardResult.setVisibility(showApk && Project.SUCCESS.equals(project.status) ? View.VISIBLE : View.GONE);
        if (showApk) {
            PackageInfo pi = getPackageManager().getPackageArchiveInfo(apk.getPath(), 0);
            resultView.setText(String.format(Locale.US, "File: %s\nSize: %.1f MB\nPackage: %s\nVersion: %s",
                    apk.getName(), apk.length() / 1048576.0,
                    pi == null ? "?" : pi.packageName, pi == null ? "?" : pi.versionName));
        }

        boolean showErr = !running && lastError != null && Project.FAILED.equals(project.status);
        cardError.setVisibility(showErr ? View.VISIBLE : View.GONE);
        if (showErr) {
            errSummary.setText(lastError.summary.isEmpty() ? "No error details found. See the log below." : lastError.summary);
            errHint.setText(lastError.hint);
            errHint.setVisibility(lastError.hint.isEmpty() ? View.GONE : View.VISIBLE);
            boolean act = ErrorAnalyzer.ACTION_REPAIR.equals(lastError.action);
            btnErrAction.setVisibility(act ? View.VISIBLE : View.GONE);
        }
        updateElapsed();

        if (!running && !s.apkCandidates.isEmpty() && s.projectId == id && !chooserShown) {
            chooserShown = true;
            showApkChooser(s.apkCandidates);
        }
    }

    private void updateElapsed() {
        BuildManager.State s = BuildManager.get().snapshot();
        if (s.running && s.projectId == id) {
            long sec = Math.max(0, (System.currentTimeMillis() - s.startTime) / 1000);
            elapsedView.setText(String.format(Locale.US, "%02d:%02d", sec / 60, sec % 60));
        } else if (project != null && project.lastDurationMs > 0) {
            long sec = project.lastDurationMs / 1000;
            elapsedView.setText(String.format(Locale.US, "Last build: %02d:%02d", sec / 60, sec % 60));
        } else {
            elapsedView.setText("");
        }
    }

    private File apkFile() {
        if (project == null || project.apkPath == null) return null;
        File f = new File(project.apkPath);
        return f.isFile() ? f : null;
    }

    private void showApkChooser(List<String> paths) {
        String[] items = new String[paths.size()];
        for (int i = 0; i < items.length; i++) {
            String p = paths.get(i);
            items[i] = p.contains("/") ? p.substring(p.lastIndexOf('/') + 1) + "\n" + shorten(p) : p;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle("Several APKs were built")
                .setItems(items, (d, which) -> {
                    BuildManager.get().chooseApk(this, id, paths.get(which));
                    ui.postDelayed(() -> loadProject(false), 1500);
                })
                .setCancelable(false)
                .show();
    }

    private static String shorten(String p) {
        int i = p.indexOf("/workspaces/");
        return i >= 0 ? p.substring(i + 12) : p;
    }

    // ---------- build ----------

    private void requestBuild() {
        if (BuildManager.get().isRunning()) {
            Toast.makeText(this, "Another build is running", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!EnvManager.isReady(this)) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle("Build environment not installed")
                    .setMessage("Builds need the Linux build environment. Set it up now?")
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton("Set up", (d, w) -> startActivity(new Intent(this, SetupActivity.class)))
                    .show();
            return;
        }
        boolean firstBuild = !new File(EnvManager.gradleCache(this), "caches").isDirectory();
        if (firstBuild && BuildOptions.wifiWarning(this) && !BuildOptions.offline(this) && isMetered()) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle("Mobile data in use")
                    .setMessage("The first build downloads Gradle and all dependencies (hundreds of MB). "
                            + "Wi-Fi is recommended. Continue on mobile data?")
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton("Continue", (d, w) -> startBuild())
                    .show();
            return;
        }
        startBuild();
    }

    private boolean isMetered() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            return cm != null && cm.isActiveNetworkMetered();
        } catch (Exception e) {
            return false;
        }
    }

    private void startBuild() {
        logView.setText("");
        lineCount = 0;
        synchronized (pending) { pending.clear(); }
        chooserShown = false;
        lastError = null;
        if (!BuildManager.get().start(this, id)) {
            Toast.makeText(this, "Another build is running", Toast.LENGTH_SHORT).show();
            return;
        }
        updateUi();
    }

    // ---------- log view ----------

    private void enqueue(List<LogStore.Line> lines) {
        if (lines.isEmpty()) return;
        synchronized (pending) {
            pending.addAll(lines);
            if (flushScheduled) return;
            flushScheduled = true;
        }
        ui.postDelayed(this::flush, 220);
    }

    private static int colorOf(int level) {
        switch (level) {
            case ZipChecker.WARN: return Color.parseColor("#FFB74D");
            case ZipChecker.ERROR: return Color.parseColor("#FF6B6B");
            case ZipChecker.OK: return Color.parseColor("#69DB7C");
            default: return Color.parseColor("#D6DEE6");
        }
    }

    private void flush() {
        List<LogStore.Line> batch;
        synchronized (pending) {
            flushScheduled = false;
            batch = new ArrayList<>(pending);
            pending.clear();
        }
        if (batch.isEmpty()) return;
        View child = scroll.getChildAt(0);
        float dp = getResources().getDisplayMetrics().density;
        boolean atBottom = child == null
                || child.getBottom() - (scroll.getHeight() + scroll.getScrollY()) < 80 * dp;
        SpannableStringBuilder sb = new SpannableStringBuilder();
        for (LogStore.Line l : batch) {
            SpannableString ss = new SpannableString(l.time + "  " + l.text + "\n");
            ss.setSpan(new ForegroundColorSpan(colorOf(l.level)), 0, ss.length(), 0);
            sb.append(ss);
        }
        logView.append(sb);
        lineCount += batch.size();
        if (lineCount > MAX_LINES && logView.getText() instanceof Editable) {
            Editable e = (Editable) logView.getText();
            int cut = 0;
            for (int i = 0; i < TRIM_LINES; i++) {
                int nl = e.toString().indexOf('\n', cut);
                if (nl < 0) break;
                cut = nl + 1;
            }
            e.delete(0, cut);
            lineCount -= TRIM_LINES;
        }
        if (atBottom) scroll.post(() -> scroll.fullScroll(ScrollView.FOCUS_DOWN));
    }

    // ---------- copy / share ----------

    private void copyText(String label, String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText(label, text));
        Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
    }

    private void copyLog() {
        AppDatabase.IO.execute(() -> {
            Project p = AppDatabase.get(this).projectDao().get(id);
            String text = p == null || p.lastLogPath == null ? "" : LogStore.readClean(new File(p.lastLogPath), 1024 * 1024);
            runOnUiThread(() -> {
                if (text.isEmpty()) copyText("build log", logView.getText().toString());
                else copyText("build log", text);
            });
        });
    }

    private void shareLog() {
        AppDatabase.IO.execute(() -> {
            Project p = AppDatabase.get(this).projectDao().get(id);
            if (p == null || p.lastLogPath == null) {
                runOnUiThread(() -> Toast.makeText(this, "No log yet", Toast.LENGTH_SHORT).show());
                return;
            }
            File out = new File(new File(new File(getFilesDir(), "logs"), String.valueOf(id)), "share-log.txt");
            boolean ok = LogStore.exportClean(new File(p.lastLogPath), out);
            runOnUiThread(() -> {
                if (ok) ApkTools.share(this, out, "text/plain", "Share log");
                else Toast.makeText(this, "Cannot export log", Toast.LENGTH_SHORT).show();
            });
        });
    }
}
