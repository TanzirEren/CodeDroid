package com.code.droid.build;

import android.content.Context;
import android.content.SharedPreferences;

/** User-selectable build settings (Settings -> Build options). */
public final class BuildOptions {
    public static final int[] MEMORY_MB = {768, 1024, 1536};

    private BuildOptions() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences("codedroid_build", Context.MODE_PRIVATE);
    }

    public static int memoryPreset(Context c) {
        int v = sp(c).getInt("mem_preset", 1);
        return v < 0 || v >= MEMORY_MB.length ? 1 : v;
    }

    public static void setMemoryPreset(Context c, int v) { sp(c).edit().putInt("mem_preset", v).apply(); }

    public static int memoryMb(Context c) { return MEMORY_MB[memoryPreset(c)]; }

    public static int workers(Context c) {
        int w = sp(c).getInt("workers", 2);
        return w == 1 || w == 4 ? w : 2;
    }

    public static void setWorkers(Context c, int w) { sp(c).edit().putInt("workers", w).apply(); }

    public static boolean offline(Context c) { return sp(c).getBoolean("offline", false); }

    public static void setOffline(Context c, boolean v) { sp(c).edit().putBoolean("offline", v).apply(); }

    public static boolean wifiWarning(Context c) { return sp(c).getBoolean("wifi_warn", true); }

    public static void setWifiWarning(Context c, boolean v) { sp(c).edit().putBoolean("wifi_warn", v).apply(); }
}
