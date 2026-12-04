package com.code.droid.build;

import android.content.Context;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Builds a proot process that runs a bash command inside the Ubuntu rootfs. */
public final class ProotRunner {
    private ProotRunner() {}

    public static ProcessBuilder builder(Context c, String bashCommand) {
        return builder(c, bashCommand, null, null);
    }

    /**
     * @param binds    extra bind mounts as "hostPath:guestPath" (may be null)
     * @param guestEnv extra environment variables for the guest (may be null)
     */
    public static ProcessBuilder builder(Context c, String bashCommand, List<String> binds,
                                         Map<String, String> guestEnv) {
        File proot = EnvManager.prootDir(c);
        File rootfs = EnvManager.rootfs(c);
        File fake = EnvManager.fakeProc(c);
        File tmp = EnvManager.tmp(c);
        tmp.mkdirs();

        List<String> cmd = new ArrayList<>();
        cmd.add(new File(proot, "proot").getPath());
        cmd.add("--mute-setxid");
        cmd.add("--link2symlink");
        cmd.add("--kill-on-exit");
        cmd.add("-0");
        cmd.add("--kernel-release=6.2.1-CodeDroid");
        cmd.add("-r");
        cmd.add(rootfs.getPath());
        for (String b : new String[]{"/dev", "/proc", "/sys"}) {
            cmd.add("-b");
            cmd.add(b);
        }
        for (String n : new String[]{"stat", "loadavg", "uptime", "version"}) {
            File f = new File(fake, n);
            if (f.exists()) {
                cmd.add("-b");
                cmd.add(f.getPath() + ":/proc/" + n);
            }
        }
        if (binds != null) {
            for (String b : binds) {
                cmd.add("-b");
                cmd.add(b);
            }
        }
        cmd.add("-w");
        cmd.add("/root");
        cmd.add("/usr/bin/env");
        cmd.add("-i");
        cmd.add("HOME=/root");
        cmd.add("USER=root");
        cmd.add("LANG=C.UTF-8");
        cmd.add("TERM=xterm");
        cmd.add("TMPDIR=/tmp");
        cmd.add("JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64");
        cmd.add("ANDROID_HOME=/opt/android-sdk");
        cmd.add("ANDROID_SDK_ROOT=/opt/android-sdk");
        cmd.add("GRADLE_USER_HOME=/root/.gradle");
        cmd.add("PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:/opt/gradle/bin:/opt/aapt2");
        if (guestEnv != null) {
            for (Map.Entry<String, String> e : guestEnv.entrySet()) {
                cmd.add(e.getKey() + "=" + e.getValue());
            }
        }
        cmd.add("/bin/bash");
        cmd.add("-c");
        cmd.add(bashCommand);

        ProcessBuilder pb = new ProcessBuilder(cmd);
        Map<String, String> env = pb.environment();
        env.remove("LD_PRELOAD");
        env.put("PROOT_TMP_DIR", tmp.getPath());
        env.put("PROOT_LOADER", new File(proot, "loader").getPath());
        env.put("PROOT_LOADER_32", new File(proot, "loader32").getPath());
        pb.redirectErrorStream(true);
        return pb;
    }
}
