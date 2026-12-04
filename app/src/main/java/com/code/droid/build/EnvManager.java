package com.code.droid.build;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Build;
import android.os.StatFs;
import android.system.Os;

import java.io.File;
import java.nio.file.Files;

/** Paths, constants and device checks for the on-device Linux build environment. */
public final class EnvManager {
    public static final String ROOTFS_URL =
            "https://github.com/termux/proot-distro/releases/download/v4.18.0/ubuntu-noble-aarch64-pd-v4.18.0.tar.xz";
    public static final String ROOTFS_SHA256 =
            "91acaa786b8e2fbba56a9fd0f8a1188cee482b5c7baeed707b29ddaa9a294daa";
    public static final long ROOTFS_SIZE = 64133552L;
    public static final String ROOTFS_PREFIX = "ubuntu-noble-aarch64/";

    public interface Listener {
        void log(String text, int level);

        void progress(int percent, String label);
    }

    private EnvManager() {}

    public static File base(Context c) { return new File(c.getFilesDir(), "env"); }
    public static File prootDir(Context c) { return new File(base(c), "proot"); }
    public static File rootfs(Context c) { return new File(base(c), "rootfs"); }
    public static File tmp(Context c) { return new File(base(c), "tmp"); }
    public static File fakeProc(Context c) { return new File(base(c), "fake"); }

    public static File gradleCache(Context c) { return new File(rootfs(c), "root/.gradle"); }

    /** Total size of a folder, not following symlinks. */
    public static long dirSize(File dir) {
        final long[] total = {0};
        try {
            if (!dir.exists()) return 0;
            Files.walkFileTree(dir.toPath(), new java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
                @Override
                public java.nio.file.FileVisitResult visitFile(java.nio.file.Path f,
                        java.nio.file.attribute.BasicFileAttributes a) {
                    total[0] += a.size();
                    return java.nio.file.FileVisitResult.CONTINUE;
                }

                @Override
                public java.nio.file.FileVisitResult visitFileFailed(java.nio.file.Path f, java.io.IOException e) {
                    return java.nio.file.FileVisitResult.CONTINUE;
                }
            });
        } catch (Exception ignored) {
        }
        return total[0];
    }

    public static String formatSize(long bytes) {
        if (bytes >= 1073741824L) return String.format(java.util.Locale.US, "%.2f GB", bytes / 1073741824.0);
        return String.format(java.util.Locale.US, "%.0f MB", bytes / 1048576.0);
    }

    public static boolean isReady(Context c) { return new File(rootfs(c), "opt/.ready").exists(); }
    public static boolean isExtracted(Context c) { return new File(rootfs(c), ".extracted").exists(); }

    public static String statusText(Context c) {
        if (isReady(c)) return "Installed and ready";
        if (isExtracted(c)) return "Partially installed (tools missing)";
        return "Not installed";
    }

    public static boolean checkDevice(Context c, Listener l) {
        boolean ok = true;
        boolean arm64 = false;
        for (String abi : Build.SUPPORTED_64_BIT_ABIS) {
            if ("arm64-v8a".equals(abi)) arm64 = true;
        }
        if (arm64) l.log("CPU: arm64-v8a OK", ZipChecker.OK);
        else { l.log("CPU: arm64-v8a is required on this version.", ZipChecker.ERROR); ok = false; }

        ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        double ramGb = mi.totalMem / 1073741824.0;
        String ram = String.format(java.util.Locale.US, "RAM: %.1f GB", ramGb);
        if (ramGb < 3.0) { l.log(ram + " (minimum 3 GB)", ZipChecker.ERROR); ok = false; }
        else if (ramGb < 5.0) l.log(ram + " (works, but big projects may fail)", ZipChecker.WARN);
        else l.log(ram + " OK", ZipChecker.OK);

        StatFs sf = new StatFs(c.getFilesDir().getPath());
        double freeGb = sf.getAvailableBytes() / 1073741824.0;
        String fr = String.format(java.util.Locale.US, "Free storage: %.1f GB", freeGb);
        if (freeGb < 4.0) { l.log(fr + " (minimum 4 GB)", ZipChecker.ERROR); ok = false; }
        else if (freeGb < 8.0) l.log(fr + " (8 GB+ recommended)", ZipChecker.WARN);
        else l.log(fr + " OK", ZipChecker.OK);

        l.log("Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")", ZipChecker.INFO);
        return ok;
    }

    public static void deleteRecursive(File f) {
        try {
            if (Files.isSymbolicLink(f.toPath())) {
                f.delete();
                return;
            }
            if (f.isDirectory()) {
                try { Os.chmod(f.getPath(), 0700); } catch (Exception ignored) { }
                File[] kids = f.listFiles();
                if (kids != null) for (File k : kids) deleteRecursive(k);
            }
            f.delete();
        } catch (Exception ignored) {
        }
    }
}
