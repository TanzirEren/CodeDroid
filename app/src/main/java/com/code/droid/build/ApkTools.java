package com.code.droid.build;

import android.app.Activity;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import androidx.core.content.FileProvider;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** Install / share / save helpers for APKs and logs. */
public final class ApkTools {
    public static final String AUTHORITY = "com.code.droid.build.fileprovider";
    public static final String APK_MIME = "application/vnd.android.package-archive";

    private ApkTools() {}

    public static Uri uri(Context c, File f) {
        return FileProvider.getUriForFile(c, AUTHORITY, f);
    }

    public static void install(Activity a, File apk) {
        if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
            new MaterialAlertDialogBuilder(a)
                    .setTitle("Allow installing apps")
                    .setMessage("Android needs your permission to let Code Droid install the APK it built. "
                            + "Turn on \"Allow from this source\", then come back and tap Install again.")
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton("Open settings", (d, w) -> {
                        Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + a.getPackageName()));
                        a.startActivity(i);
                    })
                    .show();
            return;
        }
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(uri(a, apk), APK_MIME);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            a.startActivity(i);
        } catch (Exception e) {
            android.widget.Toast.makeText(a, "Cannot open the installer: " + e.getMessage(),
                    android.widget.Toast.LENGTH_LONG).show();
        }
    }

    public static void share(Activity a, File f, String mime, String title) {
        Uri u = uri(a, f);
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType(mime);
        i.putExtra(Intent.EXTRA_STREAM, u);
        i.setClipData(ClipData.newRawUri(f.getName(), u));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        a.startActivity(Intent.createChooser(i, title));
    }

    public static Intent saveIntent(String fileName) {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType(APK_MIME);
        i.putExtra(Intent.EXTRA_TITLE, fileName);
        return i;
    }

    public static boolean copyTo(Context c, File src, Uri dst) {
        try (InputStream in = new FileInputStream(src); OutputStream os = c.getContentResolver().openOutputStream(dst)) {
            if (os == null) return false;
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
