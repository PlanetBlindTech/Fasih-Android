package org.pbt.fasih;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Keeps the downloads of voice packages that were sent to the background going when the app is left, as
 * {@link VoiceDownloadService} does for single voices: a notification for each, with its progress and a button that
 * cancels it, then one that says how it ended. The downloads themselves run in the packages' own threads
 * ({@link VoicePackage#download}). Everything here is on the main thread.
 */
public final class PackageDownloadService extends Service {
    private static final String TAG = "Fasih.PackageSvc";
    private static final String CHANNEL_ID = "fasih_voice_downloads";
    private static final String EXTRA_PACKAGE = "package";
    private static final long MIN_UPDATE_MS = 500L;

    /** The packages in the background and how far each is, by id. */
    private static final Map<String, Integer> PACKAGES = new LinkedHashMap<>();
    private static final Map<String, Long> SHOWN_AT = new LinkedHashMap<>();
    private static PackageDownloadService instance;
    private static Context app;

    private int lastStartId;
    /** The package whose notification is the service's own, or null. */
    private String foreground;
    private PowerManager.WakeLock wakeLock;

    /** The cancel button of a notification. */
    public static final class CancelReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            VoicePackage pack = intent == null ? null : VoicePackage.of(intent.getStringExtra(EXTRA_PACKAGE));
            if (context != null && pack != null) {
                cancel(context, pack);
            }
        }
    }

    static boolean isInBackground(VoicePackage pack) {
        return PACKAGES.containsKey(pack.id());
    }

    /** Sends the running download of {@code pack} to the background. */
    static void sendToBackground(Context context, VoicePackage pack) {
        if (!pack.isDownloading() || isInBackground(pack)) {
            return;
        }
        app = context.getApplicationContext();
        PACKAGES.put(pack.id(), pack.progress());
        notifications(app).cancel(endIdOf(pack.id()));
        Intent i = new Intent(app, PackageDownloadService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                app.startForegroundService(i);
            } else {
                app.startService(i);
            }
        } catch (RuntimeException e) {
            // Android 12 and later refuse it while the app is in the background; the download itself goes on.
            Log.w(TAG, "The download could not be sent to the background", e);
        }
    }

    static void cancel(Context context, VoicePackage pack) {
        pack.cancel();
        leave(context.getApplicationContext(), pack.id());
    }

    /** From {@link VoicePackage}: a download moved on. */
    static void onProgress(String id, int percent) {
        if (!PACKAGES.containsKey(id)) {
            return;
        }
        PACKAGES.put(id, percent);
        PackageDownloadService s = instance;
        Long last = SHOWN_AT.get(id);
        long now = android.os.SystemClock.elapsedRealtime();
        if (s != null && (last == null || now - last >= MIN_UPDATE_MS)) {
            s.show(id);
        }
    }

    /** From {@link VoicePackage}: a download ended ({@code failure} is 0 when cancelled). True when a notification says it. */
    static boolean onFinished(String id, boolean installed, int failure) {
        if (!PACKAGES.containsKey(id)) {
            return false;
        }
        leave(app, id);
        VoicePackage pack = VoicePackage.of(id);
        if (pack == null || !installed && failure == 0) {
            return false;
        }
        notifications(app).notify(endIdOf(id), endNotification(app, pack, installed, failure));
        return Build.VERSION.SDK_INT < 24 || notifications(app).areNotificationsEnabled();
    }

    /** The package's page is open: it says itself how the download ended. */
    static void clearEnd(Context context, VoicePackage pack) {
        notifications(context).cancel(endIdOf(pack.id()));
    }

    private static void leave(Context context, String id) {
        if (PACKAGES.remove(id) == null) {
            return;
        }
        SHOWN_AT.remove(id);
        PackageDownloadService s = instance;
        if (s != null) {
            s.settle(id);
        }
        notifications(context).cancel(idOf(id));
    }

    /** The service's own notification passes to another package, or the service ends with the last one. */
    private void settle(String gone) {
        if (PACKAGES.isEmpty()) {
            foreground = null;
            stopForegroundCompat();
            releaseWakeLock();
            stopSelf(lastStartId);                          // not when it was asked for again meanwhile
        } else if (gone.equals(foreground)) {
            foreground = PACKAGES.keySet().iterator().next();
            startForegroundCompat(foreground);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        app = getApplicationContext();
        if (Build.VERSION.SDK_INT >= 26 && notifications(this).getNotificationChannel(CHANNEL_ID) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                    getString(R.string.notif_channel_voice_downloads), NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            ch.setSound(null, null);
            notifications(this).createNotificationChannel(ch);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        lastStartId = startId;
        if (PACKAGES.isEmpty()) {
            // The download ended before the service was up: Android still wants it in the foreground first.
            startForegroundCompat(null);
            stopForegroundCompat();
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        if (foreground == null || !PACKAGES.containsKey(foreground)) {
            foreground = PACKAGES.keySet().iterator().next();
        }
        startForegroundCompat(foreground);
        for (String id : PACKAGES.keySet()) {
            if (!id.equals(foreground)) {
                show(id);
            }
        }
        acquireWakeLock();
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        if (instance == this) {
            instance = null;
        }
        releaseWakeLock();
        super.onDestroy();
    }

    /** Android 15 gives such a service six hours a day; past them it must stop at once, or the app is closed. */
    @Override
    public void onTimeout(int startId, int fgsType) {
        foreground = null;
        stopForegroundCompat();
        stopSelf();
    }

    private void show(String id) {
        SHOWN_AT.put(id, android.os.SystemClock.elapsedRealtime());
        VoicePackage pack = VoicePackage.of(id);
        if (pack != null) {
            notifications(this).notify(idOf(id), progressNotification(pack));
        }
    }

    private Notification progressNotification(VoicePackage pack) {
        Integer known = PACKAGES.get(pack.id());
        int percent = known == null ? 0 : known;
        Intent cancel = new Intent(this, CancelReceiver.class)
                .setData(Uri.parse("fasih://cancel-package/" + pack.id())).putExtra(EXTRA_PACKAGE, pack.id());
        PendingIntent cancelPi = PendingIntent.getBroadcast(this, idOf(pack.id()), cancel, immutableFlags());
        Notification.Builder nb = builder(this)
                .setSmallIcon(R.drawable.ic_download)
                .setContentTitle(getString(R.string.notif_downloading_package, pack.fullName(this), percent))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setProgress(100, percent, false)
                .setContentIntent(pageIntent(this, pack, idOf(pack.id())))
                .addAction(R.drawable.ic_m3_chip_close, getString(R.string.cancel_download_btn), cancelPi);
        if (Build.VERSION.SDK_INT >= 31) {
            nb.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        }
        return nb.build();
    }

    private static Notification endNotification(Context context, VoicePackage pack, boolean installed, int failure) {
        return builder(context)
                .setSmallIcon(installed ? R.drawable.ic_check_circle : R.drawable.ic_download)
                .setContentTitle(context.getString(installed ? R.string.notif_package_downloaded : R.string.notif_package_failed,
                        pack.fullName(context)))
                .setContentText(installed ? null : context.getString(failure == VoiceManagerHelper.FAIL_NO_SPACE
                        ? R.string.voice_pack_no_space : R.string.cadence_download_failed))
                .setAutoCancel(true)
                .setContentIntent(pageIntent(context, pack, endIdOf(pack.id())))
                .build();
    }

    private static PendingIntent pageIntent(Context context, VoicePackage pack, int code) {
        Intent open = VoicePackageActivity.intent(context, pack)
                .setData(Uri.parse("fasih://package/" + pack.id()))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(context, code, open, immutableFlags());
    }

    /** Apart from the numbers of {@link VoiceDownloadService} (10000 to 159999). */
    private static int idOf(String id) {
        return 200000 + (id.toLowerCase(Locale.ROOT).hashCode() & 0xFFFF);
    }

    private static int endIdOf(String id) {
        return idOf(id) + 100000;
    }

    private static NotificationManager notifications(Context context) {
        return (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
    }

    @SuppressWarnings("deprecation")
    private static Notification.Builder builder(Context context) {
        return Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(context, CHANNEL_ID) : new Notification.Builder(context);
    }

    private static int immutableFlags() {
        return PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
    }

    /** {@code id}: the package it shows, or null for a service that ends at once. */
    private void startForegroundCompat(String id) {
        VoicePackage pack = id == null ? null : VoicePackage.of(id);
        Notification n = pack != null ? progressNotification(pack) : builder(this).setSmallIcon(R.drawable.ic_download)
                .setContentTitle(getString(R.string.voice_downloading_generic)).build();
        int number = pack != null ? idOf(id) : 199999;
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(number, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(number, n);
            }
        } catch (RuntimeException e) {
            // Android 12 and later refuse it while the app is in the background; the download itself goes on.
            Log.w(TAG, "The download could not be shown as a foreground service", e);
        }
    }

    @SuppressWarnings("deprecation")
    private void stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= 24) {
            stopForeground(Service.STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }
    }

    private void acquireWakeLock() {
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Fasih:PackageDownload");
                wakeLock.setReferenceCounted(false);
            }
            wakeLock.acquire(60 * 60 * 1000L);              // each download starts the hour again
        } catch (RuntimeException e) {
            Log.w(TAG, "No wake lock", e);
        }
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "The wake lock was gone", e);
        }
    }
}
