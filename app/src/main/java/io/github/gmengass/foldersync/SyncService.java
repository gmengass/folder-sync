package io.github.gmengass.foldersync;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import io.github.gmengass.foldersync.core.ImmichClient;
import io.github.gmengass.foldersync.core.SyncEngine;

/** Runs a sync with a notification, so it carries on when the app is closed or the screen is off. */
public final class SyncService extends Service {
    private static final String CHANNEL = "progress";
    private static final int NOTIFICATION = 1;
    private static final String ACTION_STOP = "stop";

    /** What the main screen shows. Written by the sync thread, read by the screen. */
    static volatile boolean running;
    static volatile String status = "";
    /** Goes up after every sync, so the screen notices even one that ends between two looks. */
    static volatile int finished;
    private static volatile boolean cancelled;

    private final Handler main = new Handler(Looper.getMainLooper());

    static void start(Context c) {
        c.startForegroundService(new Intent(c, SyncService.class));
    }

    static void stop() {
        cancelled = true;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            cancelled = true;
            if (!running) stopSelf();
            return START_NOT_STICKY;
        }
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, "Sync progress", NotificationManager.IMPORTANCE_LOW));
        Notification n = notification("Starting…", 0, 0);
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIFICATION, n);
        }
        if (!running) {
            running = true;
            cancelled = false;
            status = "Starting…";
            new Thread(this::run, "sync").start();
        }
        return START_NOT_STICKY;
    }

    private void run() {
        PowerManager.WakeLock awake = getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "foldersync:sync");
        awake.acquire(6 * 60 * 60 * 1000L);
        try {
            SyncEngine engine = new SyncEngine(new ImmichClient(Config.url(this), Config.apiKey(this)));
            for (Folder folder : Config.folders(this)) {
                if (cancelled) break;
                sync(engine, folder);
            }
        } finally {
            awake.release();
            main.post(() -> {
                running = false;
                finished++;
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
            });
        }
    }

    private void sync(SyncEngine engine, Folder folder) {
        String result;
        try {
            result = engine.sync(new FolderSource(getContentResolver(), folder),
                    HistoryDb.get(this).forFolder(folder.tree), new Reporter(folder.name),
                    System.currentTimeMillis()).summary();
        } catch (RuntimeException e) {
            // One broken folder shouldn't stop the others, or the app.
            android.util.Log.e("FolderSync", "Sync failed", e);
            result = "Unexpected problem: " + e;
        }
        String text = result;
        Config.editFolder(this, folder.tree, f -> {
            f.lastRun = System.currentTimeMillis();
            f.lastResult = text;
        });
    }

    private final class Reporter implements SyncEngine.Progress {
        private final String folder;
        private long lastShown;

        Reporter(String folder) {
            this.folder = folder;
            status = "Checking " + folder + "…";
        }

        @Override
        public void update(int done, int total, String fileName) {
            status = folder + ": " + done + " of " + total + (fileName.isEmpty() ? "" : "\n" + fileName);
            long now = SystemClock.elapsedRealtime();
            if (now - lastShown < 1000) return; // Android drops notifications that change too often
            lastShown = now;
            getSystemService(NotificationManager.class)
                    .notify(NOTIFICATION, notification(folder + ": " + done + " of " + total, done, total));
        }

        @Override
        public boolean isCancelled() {
            return cancelled;
        }
    }

    private Notification notification(String text, int done, int total) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, SyncService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_sync)
                .setContentTitle("Uploading to Immich").setContentText(text).setContentIntent(open)
                .setProgress(total, done, total == 0).setOngoing(true).setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(null, "Stop", stop).build()).build();
    }
}
