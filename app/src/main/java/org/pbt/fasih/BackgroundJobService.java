package org.pbt.fasih;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Long work that may go on in the background: learning a voice network and converting text to audio. Each runs in
 * this foreground service, with a notification that shows its progress and can cancel it; the page that started it
 * follows it through {@link Listener}. When the person sent it to the background (or left its page), a notification
 * says when it is done and opens the page.
 */
public class BackgroundJobService extends Service {
    static final String KIND_LEARN = "learn";
    static final String KIND_CONVERT = "convert";

    private static final String CHANNEL_ID = "fasih_background_jobs";
    private static final String ACTION_RUN = "org.pbt.fasih.job.RUN";
    private static final String ACTION_CANCEL = "org.pbt.fasih.job.CANCEL";
    private static final String EXTRA_KIND = "kind";
    static final String EXTRA_FROM_NOTIFICATION = "org.pbt.fasih.job.FROM_NOTIFICATION";

    /** The work itself, on its own thread; true when it was done. */
    interface Work {
        boolean run(Job job) throws Exception;
    }

    /** Told on the main thread whenever a job moves on or ends. */
    interface Listener {
        void onJobChanged(Job job);
    }

    static final class Job {
        final String kind;
        final String title;
        final String key;
        final String shown;
        final Class<? extends Activity> page;
        final Work work;
        final String doneText;
        final String failedText;
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        /** Set when its thread starts: a job runs once, whatever happens. */
        final AtomicBoolean started = new AtomicBoolean(false);
        volatile int percent;
        volatile boolean finished;
        volatile boolean ok;
        /** True once the person sent it to the background or left its page: its end is then notified. */
        volatile boolean background;
        /** Stopped by Android's time limit, not by the person, who is told. */
        volatile boolean timedOut;
        /** Run when it is cancelled, to stop what it is waiting for. */
        volatile Runnable onCancel;

        Job(String kind, String title, String key, Class<? extends Activity> page, String doneText, String failedText,
            Work work) {
            this(kind, title, key, key, page, doneText, failedText, work);
        }

        /** {@code shown}: what the end notification names (the job's key can be a folder path). */
        Job(String kind, String title, String key, String shown, Class<? extends Activity> page, String doneText,
            String failedText, Work work) {
            this.kind = kind;
            this.title = title;
            this.key = key;
            this.shown = shown;
            this.page = page;
            this.doneText = doneText;
            this.failedText = failedText;
            this.work = work;
        }

        boolean isCancelled() {
            return cancelled.get();
        }

        /** Progress from 0 to 1. */
        void progress(double fraction) {
            int p = (int) Math.round(Math.max(0, Math.min(1, fraction)) * 100);
            if (p != percent) {
                percent = p;
                changed(this);
            }
        }

        void cancel() {
            if (cancelled.getAndSet(true)) {
                return;
            }
            Runnable r = onCancel;
            if (r != null) {
                try {
                    r.run();
                } catch (Throwable ignored) {
                }
            }
            changed(this);
        }
    }

    private static final Map<String, Job> JOBS = new HashMap<>();
    private static final List<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static BackgroundJobService instance;

    private PowerManager.WakeLock wakeLock;

    /** The job of this kind that is still running, or null. */
    static synchronized Job running(String kind) {
        Job j = JOBS.get(kind);
        return j != null && !j.finished ? j : null;
    }

    /** Starts a job; false when one of its kind is already running. */
    static boolean start(Context context, Job job) {
        synchronized (BackgroundJobService.class) {
            if (running(job.kind) != null) {
                return false;
            }
            JOBS.put(job.kind, job);
        }
        Context app = context.getApplicationContext();
        Intent i = new Intent(app, BackgroundJobService.class).setAction(ACTION_RUN).putExtra(EXTRA_KIND, job.kind);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                app.startForegroundService(i);
            } else {
                app.startService(i);
            }
        } catch (Throwable t) {
            synchronized (BackgroundJobService.class) {
                JOBS.remove(job.kind);
            }
            return false;
        }
        return true;
    }

    static void addListener(Listener l) {
        LISTENERS.add(l);
    }

    static void removeListener(Listener l) {
        LISTENERS.remove(l);
    }

    private static void changed(Job job) {
        MAIN.post(() -> {
            BackgroundJobService s = instance;
            if (s != null && !job.finished) {
                s.showProgress(job);
            }
            for (Listener l : LISTENERS) {
                try {
                    l.onJobChanged(job);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    /** Asks once for permission to show notifications (Android 13 and later), so a job's end can be told. */
    static void askForNotifications(Activity activity) {
        if (Build.VERSION.SDK_INT >= 33
                && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            try {
                activity.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 9101);
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        ensureChannel();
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
        stopForegroundCompat();
        stopSelf();
        // Without the service Android would close the app sooner or later in the middle of the work.
        List<Job> running = new java.util.ArrayList<>();
        synchronized (BackgroundJobService.class) {
            for (Job j : JOBS.values()) {
                if (!j.finished) {
                    running.add(j);
                }
            }
        }
        for (Job j : running) {
            j.timedOut = !j.isCancelled();
            j.cancel();
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String kind = intent != null ? intent.getStringExtra(EXTRA_KIND) : null;
        Job job;
        synchronized (BackgroundJobService.class) {
            job = kind != null ? JOBS.get(kind) : null;
        }
        if (intent != null && ACTION_CANCEL.equals(intent.getAction())) {
            if (job != null && !job.finished) {
                job.background = true;
                job.cancel();
            }
            if (!anyRunning()) {
                stopForegroundCompat();
                stopSelf();
            }
            return START_NOT_STICKY;
        }
        if (job == null || job.finished) {
            if (!anyRunning()) {
                // Started for a job that is gone: Android still wants the service in the foreground first.
                startForegroundCompat(idOf(KIND_LEARN), builder().setSmallIcon(R.drawable.ic_notif_job).build());
                stopForegroundCompat();
                stopSelf();
            }
            return START_NOT_STICKY;
        }
        startForegroundCompat(idOf(job.kind), progressNotification(job));
        acquireWakeLock();
        if (!job.started.compareAndSet(false, true)) {
            // Started again for a job already running (Android may deliver the start twice): never a second run.
            return START_NOT_STICKY;
        }
        final Job j = job;
        new Thread(() -> {
            boolean ok = false;
            try {
                ok = j.work.run(j) && !j.isCancelled();
            } catch (Throwable t) {
                android.util.Log.w("Fasih.BackgroundJobService", "The job failed", t);
            }
            j.ok = ok;
            j.finished = true;
            MAIN.post(() -> ended(j));
        }, "Fasih-Job-" + j.kind).start();
        return START_NOT_STICKY;
    }

    private static synchronized boolean anyRunning() {
        for (Job j : JOBS.values()) {
            if (!j.finished) {
                return true;
            }
        }
        return false;
    }

    private static synchronized Job anotherRunning(Job job) {
        for (Job j : JOBS.values()) {
            if (j != job && !j.finished) {
                return j;
            }
        }
        return null;
    }

    private void ended(Job job) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        Job other = anotherRunning(job);
        if (other != null) {
            startForegroundCompat(idOf(other.kind), progressNotification(other));
            if (nm != null) {
                nm.cancel(idOf(job.kind));
            }
        } else {
            stopForegroundCompat();
            if (nm != null) {
                nm.cancel(idOf(job.kind));
            }
            releaseWakeLock();
            stopSelf();
        }
        if ((job.timedOut || job.background && !job.isCancelled()) && nm != null) {
            try {
                nm.notify(idOf(job.kind) + 1, endNotification(job));
            } catch (Throwable ignored) {
            }
        }
        for (Listener l : LISTENERS) {
            try {
                l.onJobChanged(job);
            } catch (Throwable ignored) {
            }
        }
    }

    /** Clears the "done" notification of a kind once its page shows the result. */
    static void clearEnd(Context context, String kind) {
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.cancel(idOf(kind) + 1);
        }
    }

    private static int idOf(String kind) {
        return KIND_CONVERT.equals(kind) ? 7300 : 7200;
    }

    private void showProgress(Job job) {
        if (job.finished || job.isCancelled()) {
            return;
        }
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            try {
                nm.notify(idOf(job.kind), progressNotification(job));
            } catch (Throwable ignored) {
            }
        }
    }

    private PendingIntent pageIntent(Job job, int code) {
        Intent open = new Intent(this, job.page);
        open.putExtra(EXTRA_FROM_NOTIFICATION, true);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(this, code, open, immutableFlags());
    }

    private Notification progressNotification(Job job) {
        Intent cancel = new Intent(this, BackgroundJobService.class).setAction(ACTION_CANCEL)
                .setData(Uri.parse("fasih://job-cancel/" + job.kind)).putExtra(EXTRA_KIND, job.kind);
        PendingIntent cancelPi = PendingIntent.getService(this, idOf(job.kind) + 2, cancel, immutableFlags());
        Notification.Builder nb = builder()
                .setSmallIcon(R.drawable.ic_notif_job)
                .setContentTitle(job.title)
                .setContentText(getString(R.string.voice_networks_percent, job.percent))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setProgress(100, job.percent, false)
                .setContentIntent(pageIntent(job, idOf(job.kind)))
                .addAction(R.drawable.ic_m3_chip_close, getString(R.string.cancel), cancelPi);
        if (Build.VERSION.SDK_INT >= 31) {
            nb.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        }
        return nb.build();
    }

    private Notification endNotification(Job job) {
        return builder()
                .setSmallIcon(job.ok ? R.drawable.ic_check_circle : R.drawable.ic_notif_job)
                .setContentTitle(job.ok ? job.doneText : job.failedText)
                .setContentText(job.shown)
                .setAutoCancel(true)
                .setContentIntent(pageIntent(job, idOf(job.kind) + 1))
                .build();
    }

    @SuppressWarnings("deprecation")
    private Notification.Builder builder() {
        if (Build.VERSION.SDK_INT >= 26) {
            return new Notification.Builder(this, CHANNEL_ID);
        }
        return new Notification.Builder(this);
    }

    private static int immutableFlags() {
        int f = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            f |= PendingIntent.FLAG_IMMUTABLE;
        }
        return f;
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                        getString(R.string.notif_channel_background_jobs), NotificationManager.IMPORTANCE_LOW);
                ch.setShowBadge(false);
                ch.setSound(null, null);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private void startForegroundCompat(int id, Notification n) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(id, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(id, n);
            }
        } catch (Throwable ignored) {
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
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Fasih:BackgroundJob");
                wakeLock.setReferenceCounted(false);
            }
            if (!wakeLock.isHeld()) {
                wakeLock.acquire(6 * 60 * 60 * 1000L);
            }
        } catch (Throwable ignored) {
        }
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Throwable ignored) {
        }
    }
}
