package com.code.droid.build;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.PowerManager;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runs one Gradle build at a time. State lives here (not in an Activity) so a build survives
 * leaving the screen. BuildService keeps the process alive as a foreground service.
 */
public final class BuildManager {
    public static final int RING_LINES = 5000;
    public static final String CH_PROGRESS = "build_progress", CH_RESULT = "build_result";

    public interface Listener {
        /** Called from the build thread. */
        void onLine(LogStore.Line line);

        /** Called from the build thread when status/task/apk changed. */
        void onState();
    }

    public static final class State {
        public long projectId = -1;
        public String projectName = "";
        public String status = "";       // one of Project.* or "" when idle
        public long startTime;
        public String task = "";
        public String apkPath;           // chosen APK copy
        public List<String> apkCandidates = new ArrayList<>(); // set when the user must choose
        public boolean running;
    }

    private static final BuildManager I = new BuildManager();

    public static BuildManager get() { return I; }

    private final Object lock = new Object();
    private final ArrayDeque<LogStore.Line> ring = new ArrayDeque<>();
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final State state = new State();
    private final AtomicBoolean cancel = new AtomicBoolean();
    private final SimpleDateFormat time = new SimpleDateFormat("HH:mm:ss", Locale.US);
    private volatile Process process;
    private volatile int visibleActivities;
    private BufferedWriter logWriter;
    private long lastFlush;

    private BuildManager() {}

    // ---------- public API ----------

    public boolean isRunning() { synchronized (lock) { return state.running; } }

    public long runningProjectId() { synchronized (lock) { return state.running ? state.projectId : -1; } }

    public State snapshot() {
        synchronized (lock) {
            State s = new State();
            s.projectId = state.projectId;
            s.projectName = state.projectName;
            s.status = state.status;
            s.startTime = state.startTime;
            s.task = state.task;
            s.apkPath = state.apkPath;
            s.apkCandidates = new ArrayList<>(state.apkCandidates);
            s.running = state.running;
            return s;
        }
    }

    /** Registers a listener and returns the buffered lines atomically (no gaps, no duplicates). */
    public List<LogStore.Line> attach(Listener l) {
        synchronized (lock) {
            listeners.add(l);
            return new ArrayList<>(ring);
        }
    }

    public void detach(Listener l) { listeners.remove(l); }

    public void activityVisible(boolean v) { visibleActivities += v ? 1 : -1; }

    /** @return false when another build is running. */
    public boolean start(Context ctx, long projectId) {
        final Context app = ctx.getApplicationContext();
        synchronized (lock) {
            if (state.running) return false;
            state.running = true;
            state.projectId = projectId;
            state.projectName = "";
            state.status = Project.EXTRACTING;
            state.startTime = System.currentTimeMillis();
            state.task = "";
            state.apkPath = null;
            state.apkCandidates = new ArrayList<>();
            ring.clear();
            cancel.set(false);
        }
        try {
            ContextCompat.startForegroundService(app, new Intent(app, BuildService.class));
        } catch (Exception ignored) {
        }
        Thread t = new Thread(() -> runBuild(app, projectId), "build-thread");
        t.start();
        return true;
    }

    public void cancel() {
        if (!isRunning()) return;
        cancel.set(true);
        Process p = process;
        if (p != null) {
            int pid = ProcTools.pidOf(p);
            p.destroy();
            new Thread(() -> {
                try { Thread.sleep(1500); } catch (InterruptedException ignored) { }
                Process q = process;
                if (q != null) {
                    q.destroyForcibly();
                    if (pid > 1) ProcTools.killTree(pid);
                }
            }, "build-cancel").start();
        }
    }

    // ---------- internals ----------

    private void notifyState() {
        for (Listener l : listeners) l.onState();
    }

    private void emit(String text, int level) {
        LogStore.Line line = new LogStore.Line(time.format(new Date()), text, level);
        synchronized (lock) {
            ring.addLast(line);
            if (ring.size() > RING_LINES) ring.removeFirst();
            if (logWriter != null) {
                try {
                    logWriter.write(LogStore.format(line));
                    logWriter.newLine();
                    long now = System.currentTimeMillis();
                    if (now - lastFlush > 300) {
                        logWriter.flush();
                        lastFlush = now;
                    }
                } catch (IOException ignored) {
                }
            }
        }
        for (Listener l : listeners) l.onLine(line);
    }

    private void setStatus(String s) {
        synchronized (lock) { state.status = s; }
        notifyState();
    }

    private void runBuild(Context app, long id) {
        ProjectDao dao = AppDatabase.get(app).projectDao();
        PowerManager.WakeLock wl = null;
        long start = System.currentTimeMillis();
        String finalStatus = Project.FAILED;
        String apkPath = null;
        File logFile = null;
        LogProcessor proc = null;
        try {
            PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "codedroid:build");
                wl.acquire(2 * 60 * 60 * 1000L);
            }
            Project p = dao.get(id);
            if (p == null) {
                emit("Project not found.", ZipChecker.ERROR);
                return;
            }
            synchronized (lock) { state.projectName = p.name; }
            logFile = openLog(app, id);
            dao.setLog(id, logFile.getPath());
            dao.setStatus(id, Project.EXTRACTING);
            notifyState();
            emit("Project: " + p.name, ZipChecker.INFO);

            ZipChecker.Log clog = this::emit;
            if (!EnvManager.isReady(app)) {
                emit("Build environment is not installed. Open Settings > Build environment > Install.", ZipChecker.ERROR);
                finalStatus = Project.FAILED;
                return;
            }
            ProcTools.killStaleProot(app);

            // ---- workspace
            File ws = p.workspacePath == null ? null : new File(p.workspacePath);
            if (WorkspaceManager.isValidWorkspace(ws)) {
                emit("Using existing workspace.", ZipChecker.INFO);
            } else {
                File zip = new File(p.zipPath);
                if (!zip.isFile()) throw new IOException("Source zip not found: " + p.zipPath);
                emit("Checking project zip...", ZipChecker.INFO);
                if (!ProjectChecker.quickZipScan(zip, clog)) {
                    finalStatus = Project.UNSUPPORTED;
                    emit("Build stopped. Gradle was not started.", ZipChecker.ERROR);
                    return;
                }
                ws = WorkspaceManager.extract(app, zip, id, clog, cancel);
                dao.setWorkspace(id, ws.getPath());
            }
            if (cancel.get()) { finalStatus = Project.CANCELLED; return; }

            emit("Checking project...", ZipChecker.INFO);
            ProjectChecker.Info info = ProjectChecker.check(ws, clog);
            if (!info.ok) {
                finalStatus = Project.UNSUPPORTED;
                emit("Build stopped. Gradle was not started.", ZipChecker.ERROR);
                return;
            }

            // ---- build script
            File codedroid = new File(ws, ".codedroid");
            codedroid.mkdirs();
            File script = new File(codedroid, "build.sh");
            try (InputStream in = app.getAssets().open("build.sh"); OutputStream os = new FileOutputStream(script)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            }
            script.setExecutable(true, true);

            java.util.Map<String, String> env = new java.util.HashMap<>();
            env.put("MEM_MB", String.valueOf(BuildOptions.memoryMb(app)));
            env.put("WORKERS", String.valueOf(BuildOptions.workers(app)));
            env.put("OFFLINE", BuildOptions.offline(app) ? "1" : "0");
            env.put("NEED_GRADLE", info.hasWrapper && info.hasWrapperJar ? "" : needGradle(info));
            env.put("DEFAULT_BT", defaultBuildTools(info));
            List<String> binds = Collections.singletonList(ws.getPath() + ":/workspace");

            long buildStart = System.currentTimeMillis();
            setStatus(Project.BUILDING);
            dao.setStatus(id, Project.BUILDING);
            emit("Starting build (memory " + env.get("MEM_MB") + " MB, workers " + env.get("WORKERS")
                    + (BuildOptions.offline(app) ? ", offline" : "") + ")", ZipChecker.INFO);
            emit("The first build is slow: Gradle and all dependencies are downloaded. Later builds use the cache.", ZipChecker.INFO);

            final LogProcessor[] holder = new LogProcessor[1];
            proc = new LogProcessor((text, level) -> {
                emit(text, level);
                String t = holder[0] == null ? "" : holder[0].currentTask();
                synchronized (lock) {
                    if (!t.equals(state.task)) {
                        state.task = t;
                        notifyState();
                    }
                }
                if (text.contains("single-use Daemon process will be forked")) {
                    emit("Note: Gradle started a second JVM. If memory is tight, use the Low preset.", ZipChecker.WARN);
                }
            });
            holder[0] = proc;

            ProcessBuilder pb = ProotRunner.builder(app, "bash /workspace/.codedroid/build.sh", binds, env);
            Process pr = pb.start();
            process = pr;
            if (cancel.get()) pr.destroy();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(pr.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) proc.feed(line);
            }
            proc.flush();
            int code = pr.waitFor();
            process = null;

            if (cancel.get()) {
                finalStatus = Project.CANCELLED;
                emit("Build cancelled.", ZipChecker.WARN);
            } else if (code == 0) {
                apkPath = findAndCopyApk(app, p, ws, buildStart);
                if (apkPath != null || !state.apkCandidates.isEmpty()) {
                    finalStatus = Project.SUCCESS;
                } else {
                    finalStatus = Project.FAILED;
                }
            } else {
                finalStatus = Project.FAILED;
                emit("Build failed (exit code " + code + ").", ZipChecker.ERROR);
            }
        } catch (Exception e) {
            if (cancel.get()) {
                finalStatus = Project.CANCELLED;
                emit("Build cancelled.", ZipChecker.WARN);
            } else {
                finalStatus = Project.FAILED;
                emit("Error: " + e.getMessage(), ZipChecker.ERROR);
            }
        } finally {
            if (proc != null) proc.flush();
            Process pr = process;
            if (pr != null) {
                pr.destroyForcibly();
                process = null;
            }
            long dur = System.currentTimeMillis() - start;
            String finishedLog = logFile == null ? null : logFile.getPath();
            if (Project.FAILED.equals(finalStatus) && logFile != null) {
                postFailureHelp(app, id, logFile);
            }
            synchronized (lock) {
                if (logWriter != null) {
                    try { logWriter.flush(); logWriter.close(); } catch (IOException ignored) { }
                    logWriter = null;
                }
            }
            try {
                String keepApk = apkPath;
                if (keepApk == null) {
                    Project cur = dao.get(id);
                    if (cur != null && Project.SUCCESS.equals(finalStatus)) keepApk = cur.apkPath;
                    else if (cur != null && cur.apkPath != null && !Project.SUCCESS.equals(finalStatus)) keepApk = cur.apkPath;
                }
                dao.setResult(id, finalStatus, System.currentTimeMillis(), dur, keepApk, finishedLog);
            } catch (Exception ignored) {
            }
            if (wl != null && wl.isHeld()) wl.release();
            final String fs = finalStatus;
            synchronized (lock) {
                state.running = false;
                state.status = fs;
                state.apkPath = apkPath;
            }
            notifyState();
            postResultNotification(app, id, fs);
        }
    }

    private File openLog(Context app, long id) throws IOException {
        File dir = new File(new File(app.getFilesDir(), "logs"), String.valueOf(id));
        dir.mkdirs();
        File[] old = dir.listFiles();
        if (old != null && old.length > 20) {
            java.util.Arrays.sort(old);
            for (int i = 0; i < old.length - 20; i++) old[i].delete();
        }
        String name = "build-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + ".log";
        File f = new File(dir, name);
        synchronized (lock) {
            logWriter = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8));
            lastFlush = 0;
        }
        return f;
    }

    /** After a failure: auto-accept licenses if that was the problem. */
    private void postFailureHelp(Context app, long id, File logFile) {
        try {
            synchronized (lock) {
                if (logWriter != null) logWriter.flush();
            }
            ErrorAnalyzer.Result r = ErrorAnalyzer.analyze(LogStore.readTail(logFile, 20000));
            if (ErrorAnalyzer.ACTION_LICENSES.equals(r.action)) {
                emit("Accepting Android SDK licenses...", ZipChecker.INFO);
                boolean ok = EnvInstaller.acceptLicenses(app, this::emit);
                emit(ok ? "Licenses accepted. Tap Rebuild." : "Could not accept licenses. Tap Repair tools in Settings.",
                        ok ? ZipChecker.OK : ZipChecker.ERROR);
            }
        } catch (Exception ignored) {
        }
    }

    // ---------- APK ----------

    private String findAndCopyApk(Context app, Project p, File ws, long buildStart) throws IOException {
        List<File> found = new ArrayList<>();
        collectApks(ws, false, buildStart - 2000, found);
        if (found.isEmpty()) {
            emit("Build finished but no APK was found.", ZipChecker.ERROR);
            emit("Looked for: <module>/build/outputs/apk/debug/*.apk (newer than this build) in " + ws.getPath(), ZipChecker.ERROR);
            return null;
        }
        File chosen = null;
        if (found.size() == 1) {
            chosen = found.get(0);
        } else {
            List<File> apps = new ArrayList<>();
            for (File f : found) if (isApplicationModule(moduleDir(f))) apps.add(f);
            if (apps.size() == 1) chosen = apps.get(0);
            else if (!apps.isEmpty()) found = apps;
        }
        if (chosen == null) {
            List<String> paths = new ArrayList<>();
            for (File f : found) paths.add(f.getPath());
            synchronized (lock) { state.apkCandidates = paths; }
            emit("Several APKs were built. Choose which one to use.", ZipChecker.WARN);
            return null;
        }
        return copyApk(app, p, chosen);
    }

    /** Copies the APK to the project's output folder and stores the path. Also used after the chooser. */
    public String copyApk(Context app, Project p, File apk) throws IOException {
        File projDir = new File(p.zipPath).getParentFile();
        File outDir = new File(projDir, "output");
        outDir.mkdirs();
        File[] old = outDir.listFiles();
        if (old != null) for (File o : old) o.delete();
        String safe = p.name.replaceAll("[^A-Za-z0-9._-]", "_");
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date());
        File out = new File(outDir, safe + "-debug-" + stamp + ".apk");
        try (InputStream in = new java.io.FileInputStream(apk); OutputStream os = new FileOutputStream(out)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        }
        AppDatabase.get(app).projectDao().setApk(p.id, out.getPath());
        synchronized (lock) {
            state.apkPath = out.getPath();
            state.apkCandidates = new ArrayList<>();
        }
        PackageInfo pi = app.getPackageManager().getPackageArchiveInfo(out.getPath(), 0);
        emit("APK: " + out.getName() + " (" + out.length() / 1024 + " KB)"
                + (pi != null ? " | " + pi.packageName + " " + pi.versionName : ""), ZipChecker.OK);
        notifyState();
        return out.getPath();
    }

    /** User picked one of several candidate APKs. */
    public void chooseApk(Context ctx, long projectId, String path) {
        final Context app = ctx.getApplicationContext();
        AppDatabase.IO.execute(() -> {
            try {
                Project p = AppDatabase.get(app).projectDao().get(projectId);
                if (p != null) copyApk(app, p, new File(path));
            } catch (Exception e) {
                emit("Cannot copy APK: " + e.getMessage(), ZipChecker.ERROR);
            }
        });
    }

    private static void collectApks(File dir, boolean inSrc, long minTime, List<File> out) {
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File f : kids) {
            try {
                if (java.nio.file.Files.isSymbolicLink(f.toPath())) continue;
            } catch (Exception ignored) {
            }
            String n = f.getName();
            if (f.isDirectory()) {
                if (n.equals(".gradle") || n.equals(".git") || n.equals(".codedroid") || n.equals(".idea")) continue;
                collectApks(f, inSrc || n.equals("src"), minTime, out);
            } else if (n.endsWith(".apk") && !inSrc && f.lastModified() >= minTime) {
                String path = f.getPath().replace('\\', '/');
                if (path.contains("/build/outputs/apk/debug/")) out.add(f);
            }
        }
    }

    private static File moduleDir(File apk) {
        // <module>/build/outputs/apk/debug/x.apk
        File f = apk.getParentFile();
        for (int i = 0; i < 4 && f != null; i++) f = f.getParentFile();
        return f;
    }

    private static boolean isApplicationModule(File dir) {
        if (dir == null) return false;
        for (String n : new String[]{"build.gradle", "build.gradle.kts"}) {
            File f = new File(dir, n);
            if (f.isFile()) {
                try (java.io.FileInputStream is = new java.io.FileInputStream(f)) {
                    byte[] b = new byte[(int) Math.min(f.length(), 256 * 1024)];
                    int len = is.read(b);
                    if (len > 0 && new String(b, 0, len, StandardCharsets.UTF_8).contains("com.android.application")) return true;
                } catch (IOException ignored) {
                }
            }
        }
        return false;
    }

    // ---------- Gradle / build-tools versions for AGP ----------

    static String needGradle(ProjectChecker.Info i) {
        if (i.agpMajor == 7 && i.agpMinor == 3) return "7.4";
        if (i.agpMajor == 7 && i.agpMinor == 4) return "7.5";
        if (i.agpMajor == 8) {
            switch (i.agpMinor) {
                case 0: case 1: return "8.0";
                case 2: return "8.2";
                case 3: return "8.4";
                case 4: return "8.6";
                case 5: case 6: return "8.7";
                case 7: return "8.9";
                case 8: return "8.10.2";
                default: return "8.11.1";
            }
        }
        return "";
    }

    static String defaultBuildTools(ProjectChecker.Info i) {
        if (i.agpMajor == 7) return "30.0.3";
        if (i.agpMajor == 8) {
            if (i.agpMinor <= 0) return "30.0.3";
            if (i.agpMinor == 1) return "33.0.1";
            if (i.agpMinor <= 6) return "34.0.0";
            return "35.0.0";
        }
        return "";
    }

    // ---------- notifications ----------

    public static void ensureChannels(Context c) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel a = new NotificationChannel(CH_PROGRESS, "Build progress", NotificationManager.IMPORTANCE_LOW);
        NotificationChannel b = new NotificationChannel(CH_RESULT, "Build result", NotificationManager.IMPORTANCE_DEFAULT);
        nm.createNotificationChannel(a);
        nm.createNotificationChannel(b);
    }

    private void postResultNotification(Context app, long id, String status) {
        if (visibleActivities > 0) return;
        try {
            ensureChannels(app);
            Intent i = new Intent(app, BuildActivity.class);
            i.putExtra(BuildActivity.EXTRA_ID, id);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pi = PendingIntent.getActivity(app, (int) id, i, PendingIntent.FLAG_UPDATE_CURRENT);
            String name;
            synchronized (lock) { name = state.projectName; }
            NotificationCompat.Builder b = new NotificationCompat.Builder(app, CH_RESULT)
                    .setSmallIcon(R.drawable.ic_file)
                    .setContentTitle(Project.SUCCESS.equals(status) ? "Build succeeded" : "Build " + status.toLowerCase(Locale.ROOT))
                    .setContentText(name)
                    .setContentIntent(pi)
                    .setAutoCancel(true);
            NotificationManager nm = (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(2000 + (int) (id % 1000), b.build());
        } catch (Exception ignored) {
        }
    }
}
