package com.code.droid.build;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.core.app.NotificationCompat;

import java.util.Locale;

/** Foreground service that keeps the process alive during a build and shows progress + Cancel. */
public class BuildService extends Service {
    public static final String ACTION_CANCEL = "com.code.droid.build.CANCEL";
    private static final int NOTIF_ID = 1001;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            BuildManager.State s = BuildManager.get().snapshot();
            if (!s.running) {
                stopForeground(true);
                stopSelf();
                return;
            }
            android.app.NotificationManager nm = (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIF_ID, build(s));
            h.postDelayed(this, 1000);
        }
    };

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_CANCEL.equals(intent.getAction())) {
            BuildManager.get().cancel();
        }
        BuildManager.ensureChannels(this);
        startForeground(NOTIF_ID, build(BuildManager.get().snapshot()));
        h.removeCallbacks(tick);
        h.postDelayed(tick, 1000);
        return START_NOT_STICKY;
    }

    private Notification build(BuildManager.State s) {
        Intent open = new Intent(this, BuildActivity.class);
        open.putExtra(BuildActivity.EXTRA_ID, s.projectId);
        open.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT);
        Intent cancel = new Intent(this, BuildService.class).setAction(ACTION_CANCEL);
        PendingIntent cpi = PendingIntent.getService(this, 1, cancel, PendingIntent.FLAG_UPDATE_CURRENT);
        long sec = Math.max(0, (System.currentTimeMillis() - s.startTime) / 1000);
        String t = String.format(Locale.US, "%02d:%02d", sec / 60, sec % 60);
        String task = s.task == null || s.task.isEmpty() ? s.status : s.task;
        return new NotificationCompat.Builder(this, BuildManager.CH_PROGRESS)
                .setSmallIcon(R.drawable.ic_file)
                .setContentTitle("Building " + (s.projectName == null ? "" : s.projectName))
                .setContentText(t + "  " + task)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(pi)
                .setProgress(0, 0, true)
                .addAction(0, "Cancel", cpi)
                .build();
    }

    @Override
    public void onDestroy() {
        h.removeCallbacks(tick);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
