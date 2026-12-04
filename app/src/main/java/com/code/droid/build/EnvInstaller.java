package com.code.droid.build;

import android.content.Context;
import android.system.Os;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;

/** Installs proot + Ubuntu rootfs + JDK/Gradle/Android SDK. Every step is resumable. */
public class EnvInstaller {
    private final Context ctx;
    private final EnvManager.Listener l;
    private volatile boolean cancelled;
    private volatile Process process;

    public EnvInstaller(Context c, EnvManager.Listener listener) {
        this.ctx = c.getApplicationContext();
        this.l = listener;
    }

    public void cancel() {
        cancelled = true;
        Process p = process;
        if (p != null) p.destroy();
    }

    /** @return true when the whole environment is ready. */
    public boolean run() {
        try {
            l.log("Checking device...", ZipChecker.INFO);
            if (!EnvManager.checkDevice(ctx, l)) {
                l.log("Device does not meet the requirements.", ZipChecker.ERROR);
                return false;
            }
            File base = EnvManager.base(ctx);
            base.mkdirs();

            l.progress(1, "Installing proot");
            installProot();
            checkCancel();

            if (!EnvManager.isExtracted(ctx)) {
                File tar = new File(base, "rootfs.tar.xz");
                if (!tar.exists()) {
                    l.log("Downloading Ubuntu 24.04 arm64 rootfs (~61 MB)...", ZipChecker.INFO);
                    download(tar, EnvManager.ROOTFS_URL, 2, 25);
                }
                checkCancel();
                l.progress(26, "Verifying download");
                l.log("Verifying checksum...", ZipChecker.INFO);
                String sum = sha256(tar);
                if (!sum.equalsIgnoreCase(EnvManager.ROOTFS_SHA256)) {
                    tar.delete();
                    throw new IOException("Checksum mismatch. The file was deleted, please try again.");
                }
                l.log("Checksum OK", ZipChecker.OK);
                extract(tar, 27, 45);
                tar.delete();
            } else {
                l.log("Rootfs already extracted, skipping.", ZipChecker.INFO);
            }
            checkCancel();

            writeFakeProc();
            l.log("Installing tools inside Linux (JDK, Gradle, Android SDK)...", ZipChecker.INFO);
            runSetupScript();
            if (!EnvManager.isReady(ctx)) {
                throw new IOException("Setup script did not finish. Press Install again to resume.");
            }
            l.progress(100, "Environment ready");
            l.log("Build environment is ready.", ZipChecker.OK);
            return true;
        } catch (CancelledException e) {
            l.log("Cancelled. Press Install to resume later.", ZipChecker.WARN);
            return false;
        } catch (Exception e) {
            l.log("Error: " + e.getMessage(), ZipChecker.ERROR);
            return false;
        }
    }

    private static class CancelledException extends Exception { }

    private void checkCancel() throws CancelledException {
        if (cancelled) throw new CancelledException();
    }

    // ---------- proot ----------
    private void installProot() throws IOException {
        File dir = EnvManager.prootDir(ctx);
        dir.mkdirs();
        for (String n : new String[]{"proot", "loader", "loader32"}) {
            File out = new File(dir, n);
            try (InputStream in = ctx.getAssets().open("proot/" + n);
                 OutputStream os = new FileOutputStream(out)) {
                copy(in, os);
            }
            try { Os.chmod(out.getPath(), 0755); } catch (Exception e) { out.setExecutable(true, false); }
        }
        l.log("proot installed.", ZipChecker.OK);
    }

    // ---------- download ----------
    private void download(File out, String url, int p0, int p1) throws Exception {
        File part = new File(out.getPath() + ".part");
        long have = part.exists() ? part.length() : 0;
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(20000);
        c.setReadTimeout(30000);
        c.setInstanceFollowRedirects(true);
        if (have > 0) c.setRequestProperty("Range", "bytes=" + have + "-");
        int code = c.getResponseCode();
        if (code == 416) {
            part.delete();
            c.disconnect();
            download(out, url, p0, p1);
            return;
        }
        boolean append = code == 206;
        if (!append && code != 200) throw new IOException("Download failed: HTTP " + code);
        if (!append) have = 0;
        long len = c.getContentLengthLong();
        long total = len > 0 ? have + len : EnvManager.ROOTFS_SIZE;
        long done = have;
        int lastPct = -1;
        try (InputStream in = new BufferedInputStream(c.getInputStream());
             OutputStream os = new FileOutputStream(part, append)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                os.write(buf, 0, n);
                done += n;
                int pct = (int) (done * 100 / total);
                if (pct != lastPct) {
                    lastPct = pct;
                    l.progress(p0 + (p1 - p0) * pct / 100,
                            "Downloading rootfs " + (done >> 20) + " / " + (total >> 20) + " MB");
                }
                checkCancel();
            }
        } finally {
            c.disconnect();
        }
        if (!part.renameTo(out)) throw new IOException("Cannot save downloaded file");
        l.log("Download finished.", ZipChecker.OK);
    }

    private String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    // ---------- extract ----------
    private static class CountingStream extends FilterInputStream {
        long count;

        CountingStream(InputStream in) { super(in); }

        @Override
        public int read() throws IOException {
            int r = super.read();
            if (r >= 0) count++;
            return r;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int r = super.read(b, off, len);
            if (r > 0) count += r;
            return r;
        }
    }

    private void extract(File tar, int p0, int p1) throws Exception {
        File root = EnvManager.rootfs(ctx);
        EnvManager.deleteRecursive(root);
        root.mkdirs();
        l.log("Extracting rootfs (several minutes)...", ZipChecker.INFO);
        long totalBytes = tar.length();
        int lastPct = -1, entries = 0, skipped = 0;
        try (CountingStream cs = new CountingStream(new BufferedInputStream(new FileInputStream(tar), 1 << 16));
             XZCompressorInputStream xz = new XZCompressorInputStream(cs);
             TarArchiveInputStream tin = new TarArchiveInputStream(xz)) {
            TarArchiveEntry e;
            byte[] buf = new byte[65536];
            while ((e = (TarArchiveEntry) tin.getNextEntry()) != null) {
                checkCancel();
                String name = e.getName();
                if (name.startsWith("./")) name = name.substring(2);
                if (name.startsWith(EnvManager.ROOTFS_PREFIX)) name = name.substring(EnvManager.ROOTFS_PREFIX.length());
                while (name.endsWith("/")) name = name.substring(0, name.length() - 1);
                if (name.isEmpty()) continue;
                if (name.equals("..") || name.startsWith("../") || name.contains("/../")) { skipped++; continue; }
                File t = new File(root, name);
                int mode = e.getMode() & 07777;
                if (e.isDirectory()) {
                    t.mkdirs();
                    chmod(t, mode | 0700);
                } else if (e.isSymbolicLink()) {
                    makeParent(t);
                    t.delete();
                    try { Os.symlink(e.getLinkName(), t.getPath()); } catch (Exception ex) { skipped++; }
                } else if (e.isLink()) {
                    String src = e.getLinkName();
                    if (src.startsWith(EnvManager.ROOTFS_PREFIX)) src = src.substring(EnvManager.ROOTFS_PREFIX.length());
                    makeParent(t);
                    try {
                        Files.copy(new File(root, src).toPath(), t.toPath(), StandardCopyOption.REPLACE_EXISTING);
                        chmod(t, mode | 0600);
                    } catch (Exception ex) { skipped++; }
                } else if (e.isFile()) {
                    makeParent(t);
                    t.delete();
                    try (OutputStream os = new FileOutputStream(t)) {
                        int n;
                        while ((n = tin.read(buf)) > 0) os.write(buf, 0, n);
                    }
                    chmod(t, mode | 0600);
                } else {
                    skipped++; // device nodes, fifos
                }
                entries++;
                int pct = (int) (cs.count * 100 / Math.max(1, totalBytes));
                if (pct != lastPct) {
                    lastPct = pct;
                    l.progress(p0 + (p1 - p0) * pct / 100, "Extracting rootfs " + pct + "%");
                }
            }
        }
        l.log("Extracted " + entries + " entries (" + skipped + " skipped).", ZipChecker.OK);
        configureRootfs(root);
        new File(root, ".extracted").createNewFile();
    }

    private void makeParent(File t) {
        File p = t.getParentFile();
        if (p != null && !p.exists()) p.mkdirs();
    }

    private void chmod(File f, int mode) {
        try { Os.chmod(f.getPath(), mode); } catch (Exception ignored) { }
    }

    private void configureRootfs(File root) throws Exception {
        for (String d : new String[]{"tmp", "proc", "sys", "dev", "root", "opt", "mnt", "etc/apt/apt.conf.d"}) {
            new File(root, d).mkdirs();
        }
        chmod(new File(root, "tmp"), 01777);
        writeText(new File(root, "etc/resolv.conf"), "nameserver 8.8.8.8\nnameserver 1.1.1.1\n");
        writeText(new File(root, "etc/hosts"), "127.0.0.1 localhost\n::1 localhost\n");
        writeText(new File(root, "etc/apt/apt.conf.d/99codedroid"),
                "APT::Sandbox::User \"root\";\nAcquire::Retries \"3\";\n");
        File script = new File(root, "root/codedroid-setup.sh");
        try (InputStream in = ctx.getAssets().open("setup.sh"); OutputStream os = new FileOutputStream(script)) {
            copy(in, os);
        }
        chmod(script, 0755);
    }

    private void writeText(File f, String s) throws IOException {
        makeParent(f);
        f.delete();
        try (OutputStream os = new FileOutputStream(f)) {
            os.write(s.getBytes(StandardCharsets.UTF_8));
        }
    }

    private void writeFakeProc() throws IOException {
        File d = EnvManager.fakeProc(ctx);
        d.mkdirs();
        int cpus = Math.max(1, Runtime.getRuntime().availableProcessors());
        StringBuilder st = new StringBuilder("cpu  1957 0 2877 93280 262 342 254 87 0 0\n");
        for (int i = 0; i < cpus; i++) st.append("cpu").append(i).append(" 1957 0 2877 93280 262 342 254 87 0 0\n");
        st.append("intr 0\nctxt 0\nbtime 1700000000\nprocesses 1\nprocs_running 1\nprocs_blocked 0\nsoftirq 0 0 0 0 0 0 0 0 0 0 0\n");
        writeText(new File(d, "stat"), st.toString());
        writeText(new File(d, "loadavg"), "0.12 0.07 0.02 2/165 765\n");
        writeText(new File(d, "uptime"), "284684.56 513853.46\n");
        writeText(new File(d, "version"),
                "Linux version 6.2.1-CodeDroid (proot@codedroid) (gcc 12.3) #1 SMP PREEMPT_DYNAMIC Fri Nov 10 00:00:00 UTC 2023\n");
    }

    // ---------- setup script ----------
    private void runSetupScript() throws Exception {
        runSetupScript("", 45);
    }

    private void runSetupScript(String arg, int base) throws Exception {
        ProcessBuilder pb = ProotRunner.builder(ctx, "/root/codedroid-setup.sh" + (arg.isEmpty() ? "" : " " + arg));
        process = pb.start();
        LogProcessor lp = new LogProcessor((text, level) -> l.log(text, level));
        try (BufferedReader r = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                checkCancel();
                if (line.startsWith("@@P ")) {
                    String[] parts = line.split(" ", 3);
                    try {
                        int p = Integer.parseInt(parts[1]);
                        String msg = parts.length > 2 ? parts[2] : "";
                        l.progress(base + p * (100 - base) / 100, msg);
                        l.log(msg, ZipChecker.INFO);
                    } catch (NumberFormatException ignored) { }
                } else {
                    lp.feed(line);
                }
            }
            lp.flush();
        }
        int code = process.waitFor();
        l.log("Setup script exit code: " + code, code == 0 ? ZipChecker.OK : ZipChecker.ERROR);
        if (code != 0) throw new IOException("Setup script failed (exit " + code + "). Copy the log and send it for help.");
    }

    private void installSetupScript() throws IOException {
        File script = new File(EnvManager.rootfs(ctx), "root/codedroid-setup.sh");
        makeParent(script);
        try (InputStream in = ctx.getAssets().open("setup.sh"); OutputStream os = new FileOutputStream(script)) {
            copy(in, os);
        }
        chmod(script, 0755);
    }

    /** Re-runs the idempotent setup in repair mode: fresh tools, ARM64 binaries everywhere, licenses. */
    public boolean repair() {
        try {
            if (!EnvManager.isExtracted(ctx)) {
                l.log("Build environment is not installed. Use Install first.", ZipChecker.ERROR);
                return false;
            }
            if (BuildManager.get().isRunning()) {
                l.log("A build is running. Wait or cancel it first.", ZipChecker.ERROR);
                return false;
            }
            l.progress(1, "Repairing");
            installProot();
            writeFakeProc();
            installSetupScript();
            l.log("Repairing tools (ARM64 binaries, licenses, Gradle check)...", ZipChecker.INFO);
            runSetupScript("repair", 5);
            l.progress(100, "Repair finished");
            l.log("Repair finished.", ZipChecker.OK);
            return true;
        } catch (Exception e) {
            l.log("Error: " + e.getMessage(), ZipChecker.ERROR);
            return false;
        }
    }

    /** Accepts all Android SDK licenses inside the environment. */
    public static boolean acceptLicenses(Context ctx, ZipChecker.Log log) {
        try {
            String cmd = "yes 2>/dev/null | /opt/android-sdk/cmdline-tools/latest/bin/sdkmanager "
                    + "--sdk_root=/opt/android-sdk --licenses 2>&1 | tail -n 3";
            Process p = ProotRunner.builder(ctx, cmd).start();
            LogProcessor lp = new LogProcessor(log::line);
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String s;
                while ((s = r.readLine()) != null) lp.feed(s);
            }
            lp.flush();
            return p.waitFor() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private static void copy(InputStream in, OutputStream os) throws IOException {
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
    }
}
