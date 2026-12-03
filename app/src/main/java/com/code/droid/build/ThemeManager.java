package com.code.droid.build;

import android.app.Activity;
import android.content.Context;

public final class ThemeManager {
    private static final String PREFS = "codedroid_prefs";
    private static final String KEY = "theme_index";
    public static final int DEFAULT_INDEX = 1;

    public static final String[] NAMES = {
        "Emerald - Light", "Emerald - Dark", "Ocean - Light", "Ocean - Dark", "Violet - Light", "Violet - Dark", "Rose - Light", "Rose - Dark", "Amber - Light", "Amber - Dark", "Teal - Light", "Teal - Dark", "Crimson - Light", "Crimson - Dark", "Indigo - Light", "Indigo - Dark", "Lime - Light", "Lime - Dark", "Slate - Light", "Slate - Dark"
    };
    public static final int[] SWATCH = {
        0xFF1B9E4B, 0xFF82CA9C, 0xFF1976D2, 0xFF80B4E6, 0xFF7E57C2, 0xFFB8A3DD, 0xFFD81B60, 0xFFEA82A8, 0xFFF59E0B, 0xFFFACA79, 0xFF00897B, 0xFF73BEB6, 0xFFD32F2F, 0xFFE78D8D, 0xFF3949AB, 0xFF929BD1, 0xFF7CB342, 0xFFB7D597, 0xFF546E7A, 0xFFA1AFB6
    };
    public static final int[] STYLES = {
        R.style.Theme_CodeDroid_T00, R.style.Theme_CodeDroid_T01, R.style.Theme_CodeDroid_T02, R.style.Theme_CodeDroid_T03, R.style.Theme_CodeDroid_T04, R.style.Theme_CodeDroid_T05, R.style.Theme_CodeDroid_T06, R.style.Theme_CodeDroid_T07, R.style.Theme_CodeDroid_T08, R.style.Theme_CodeDroid_T09, R.style.Theme_CodeDroid_T10, R.style.Theme_CodeDroid_T11, R.style.Theme_CodeDroid_T12, R.style.Theme_CodeDroid_T13, R.style.Theme_CodeDroid_T14, R.style.Theme_CodeDroid_T15, R.style.Theme_CodeDroid_T16, R.style.Theme_CodeDroid_T17, R.style.Theme_CodeDroid_T18, R.style.Theme_CodeDroid_T19
    };

    private ThemeManager() {}

    public static int getIndex(Context c) {
        int i = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY, DEFAULT_INDEX);
        return (i >= 0 && i < STYLES.length) ? i : DEFAULT_INDEX;
    }

    public static void setIndex(Context c, int i) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY, i).apply();
    }

    /** Call BEFORE super.onCreate() in every Activity. */
    public static void apply(Activity a) {
        a.setTheme(STYLES[getIndex(a)]);
    }
}
