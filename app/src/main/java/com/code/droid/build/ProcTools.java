package com.code.droid.build;

import android.content.Context;
import android.system.Os;
import android.system.OsConstants;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Process helpers: pid lookup, killing process trees, cleaning stale proot processes. */
public final class ProcTools {
    private ProcTools() {}

    public static int pidOf(Process p) {
        try {
            Field f = p.getClass().getDeclaredField("pid");
            f.setAccessible(true);
            return f.getInt(p);
        } catch (Throwable t) {
            return -1;
        }
    }

    private static Map<Integer, Integer> parentMap() {
        Map<Integer, Integer> m = new HashMap<>();
        File[] procs = new File("/proc").listFiles();
        if (procs == null) return m;
        for (File f : procs) {
            String n = f.getName();
            if (n.isEmpty() || !Character.isDigit(n.charAt(0))) continue;
            try (BufferedReader r = new BufferedReader(new InputStreamReader(
                    new FileInputStream(new File(f, "stat")), StandardCharsets.UTF_8))) {
                String s = r.readLine();
                if (s == null) continue;
                int close = s.lastIndexOf(')');
                String[] parts = s.substring(close + 2).split(" ");
                m.put(Integer.parseInt(n), Integer.parseInt(parts[1]));
            } catch (Exception ignored) {
            }
        }
        return m;
    }

    private static String cmdline(int pid) {
        try (FileInputStream is = new FileInputStream("/proc/" + pid + "/cmdline")) {
            byte[] b = new byte[4096];
            int n = is.read(b);
            return n <= 0 ? "" : new String(b, 0, n, StandardCharsets.UTF_8).replace('\0', ' ');
        } catch (Exception e) {
            return "";
        }
    }

    private static void collect(int root, Map<Integer, Integer> parents, List<Integer> out) {
        out.add(root);
        for (Map.Entry<Integer, Integer> e : parents.entrySet()) {
            if (e.getValue() == root && !out.contains(e.getKey())) collect(e.getKey(), parents, out);
        }
    }

    /** Kills a process and all its descendants (own uid only). */
    public static void killTree(int pid) {
        if (pid <= 1) return;
        List<Integer> all = new ArrayList<>();
        collect(pid, parentMap(), all);
        for (int i = all.size() - 1; i >= 0; i--) kill(all.get(i));
    }

    private static void kill(int pid) {
        try {
            Os.kill(pid, OsConstants.SIGKILL);
        } catch (Exception ignored) {
        }
    }

    /** Kills proot processes (and their children) left over from an earlier run of this app. */
    public static int killStaleProot(Context c) {
        String marker = new File(EnvManager.prootDir(c), "proot").getPath();
        int self = android.os.Process.myPid();
        int killed = 0;
        File[] procs = new File("/proc").listFiles();
        if (procs == null) return 0;
        for (File f : procs) {
            String n = f.getName();
            if (n.isEmpty() || !Character.isDigit(n.charAt(0))) continue;
            int pid;
            try { pid = Integer.parseInt(n); } catch (NumberFormatException e) { continue; }
            if (pid == self) continue;
            if (cmdline(pid).contains(marker)) {
                killTree(pid);
                killed++;
            }
        }
        return killed;
    }
}
