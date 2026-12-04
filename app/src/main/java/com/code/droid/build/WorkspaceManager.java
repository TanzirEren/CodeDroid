package com.code.droid.build;

import android.content.Context;
import android.system.Os;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Safe extraction of a project zip into a persistent workspace whose root is the project root. */
public final class WorkspaceManager {
    public static final long MAX_BYTES = 3L * 1024 * 1024 * 1024;
    public static final int MAX_ENTRIES = 100000;

    private WorkspaceManager() {}

    public static File workspaceDir(Context c, long id) {
        return new File(new File(c.getFilesDir(), "workspaces"), String.valueOf(id));
    }

    public static boolean isValidWorkspace(File ws) {
        return ws != null && (new File(ws, "settings.gradle").isFile() || new File(ws, "settings.gradle.kts").isFile());
    }

    public static void deleteWorkspace(Context c, long id) {
        File base = new File(c.getFilesDir(), "workspaces");
        EnvManager.deleteRecursive(new File(base, String.valueOf(id)));
        EnvManager.deleteRecursive(new File(base, id + ".tmp"));
    }

    /** Returns null when the entry must be rejected as unsafe; otherwise the cleaned relative path. */
    static String normalize(String raw) {
        String n = raw.replace('\\', '/');
        if (n.startsWith("/") || n.matches("^[A-Za-z]:.*")) return null;
        List<String> out = new ArrayList<>();
        for (String s : n.split("/")) {
            if (s.isEmpty() || s.equals(".")) continue;
            if (s.equals("..")) return null;
            if (s.indexOf('\0') >= 0) return null;
            out.add(s);
        }
        if (out.isEmpty()) return "";
        return String.join("/", out);
    }

    private static boolean skipped(String path, boolean isDir) {
        String[] segs = path.split("/");
        int dirs = isDir ? segs.length : segs.length - 1;
        boolean inSrc = false;
        for (int i = 0; i < dirs; i++) {
            String s = segs[i];
            if (s.equals("src")) inSrc = true;
            if (s.equals("__MACOSX") || s.equals(".idea") || s.equals(".gradle") || s.equals(".git")
                    || s.equals(".codedroid")) return true;
            if (s.equals("build") && !inSrc) return true;
        }
        String last = segs[segs.length - 1];
        return !isDir && (last.equals(".DS_Store"));
    }

    public static File extract(Context c, File zip, long id, ZipChecker.Log log, AtomicBoolean cancel) throws IOException {
        File base = new File(c.getFilesDir(), "workspaces");
        File tmp = new File(base, id + ".tmp");
        File ws = workspaceDir(c, id);
        EnvManager.deleteRecursive(tmp);
        if (!tmp.mkdirs()) throw new IOException("Cannot create workspace folder");
        String tmpCanon = tmp.getCanonicalPath() + File.separator;
        long total = 0;
        int count = 0, skippedCount = 0;
        log.line("Extracting project...", ZipChecker.INFO);
        try (ZipFile zf = new ZipFile(zip)) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            byte[] buf = new byte[32768];
            while (en.hasMoreElements()) {
                if (cancel.get()) throw new IOException("Cancelled");
                ZipEntry e = en.nextElement();
                if (++count > MAX_ENTRIES) throw new IOException("Zip has too many entries (limit " + MAX_ENTRIES + ")");
                String name = normalize(e.getName());
                if (name == null) throw new IOException("Unsafe path in zip rejected: " + e.getName());
                if (name.isEmpty()) continue;
                boolean isDir = e.isDirectory();
                if (skipped(name, isDir)) {
                    skippedCount++;
                    continue;
                }
                File target = new File(tmp, name);
                String canon = target.getCanonicalPath();
                if (!(canon + File.separator).startsWith(tmpCanon)) {
                    throw new IOException("Unsafe path in zip rejected: " + e.getName());
                }
                if (isDir) {
                    target.mkdirs();
                    chmod(target, 0700);
                    continue;
                }
                File parent = target.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                    throw new IOException("Cannot create folder for " + name);
                }
                try (InputStream in = zf.getInputStream(e); OutputStream os = new FileOutputStream(target)) {
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        total += n;
                        if (total > MAX_BYTES) throw new IOException("Zip is too large when extracted (limit 3 GB)");
                        os.write(buf, 0, n);
                    }
                }
                chmod(target, 0600);
            }
        } catch (IOException ex) {
            EnvManager.deleteRecursive(tmp);
            throw ex;
        }
        log.line(String.format(Locale.US, "Extracted %d entries (%d skipped), %.1f MB",
                count, skippedCount, total / 1048576.0), ZipChecker.INFO);

        File root = findRoot(tmp, log);
        EnvManager.deleteRecursive(ws);
        if (!root.renameTo(ws)) {
            EnvManager.deleteRecursive(tmp);
            throw new IOException("Cannot move project into workspace");
        }
        if (!root.equals(tmp)) EnvManager.deleteRecursive(tmp);
        if (!root.equals(tmp)) log.line("Project root: " + root.getName() + "/ (top folder removed)", ZipChecker.INFO);
        return ws;
    }

    private static void chmod(File f, int mode) {
        try { Os.chmod(f.getPath(), mode); } catch (Exception ignored) { }
    }

    private static File findRoot(File tmp, ZipChecker.Log log) throws IOException {
        List<File> level = new ArrayList<>();
        level.add(tmp);
        for (int depth = 0; depth <= 3; depth++) {
            List<File> hits = new ArrayList<>();
            List<File> next = new ArrayList<>();
            for (File d : level) {
                if (isValidWorkspace(d)) hits.add(d);
                File[] kids = d.listFiles();
                if (kids == null) continue;
                for (File k : kids) {
                    if (k.isDirectory() && !k.getName().startsWith(".")) next.add(k);
                }
            }
            if (hits.size() == 1) return hits.get(0);
            if (hits.size() > 1) {
                StringBuilder sb = new StringBuilder();
                for (File h : hits) sb.append(h.getName()).append(' ');
                EnvManager.deleteRecursive(tmp);
                throw new IOException("Several project roots found (" + sb.toString().trim()
                        + "). Zip only one Android Studio project.");
            }
            level = next;
        }
        EnvManager.deleteRecursive(tmp);
        throw new IOException("settings.gradle not found within 3 folder levels. Is this an Android Studio project zip?");
    }
}
