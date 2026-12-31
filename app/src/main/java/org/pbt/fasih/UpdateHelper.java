package org.pbt.fasih;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.preference.PreferenceManager;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * App updates: checked on start (unless switched off) or when asked. How they are found and offered
 * is in StoreUpdates: it reads update.json on the Fasih repository, shows the version and its
 * changes in its own dialog and installs the APK from the releases.
 */
public final class UpdateHelper {
    public static final long AUTO_CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L;
    public static final String PREF_AUTO_CHECK_UPDATES = "auto_check_updates";
    public static final String PREF_IGNORED_VERSION_CODE = "ignored_update_version_code";
    public static final String PREF_LAST_AUTO_CHECK_MS = "last_auto_update_check_ms";
    public static final String PREF_SNOOZED_VERSION_CODE = "snoozed_update_version_code";
    public static final String PREF_SNOOZE_UNTIL_MS = "snooze_update_until_ms";
    public static final String UPDATE_JSON_URL = "https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/update.json";

    private static final int CONNECT_TIMEOUT_MS = 10000;
    private static final int READ_TIMEOUT_MS = 15000;
    private static final int MAX_REDIRECTS = 5;
    private static final int MAX_UPDATE_JSON_BYTES = 256 * 1024;

    static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final AtomicBoolean AUTO_CHECK_RUNNING = new AtomicBoolean(false);

    // Main-thread state of the update flow.
    private static AlertDialog sActiveDialog;
    static WeakReference<Activity> sActivityRef = new WeakReference<>(null);
    static boolean sIsResumed;

    /** The contents of update.json. */
    public static final class UpdateInfo {
        public final long versionCode;
        public final String versionName;
        public final String apkUrl;
        public final String sha256;
        public final long sizeBytes;
        public final String changelogAr;
        public final String changelogEn;

        public UpdateInfo(long versionCode, String versionName, String apkUrl, String sha256, long sizeBytes,
                          String changelogAr, String changelogEn) {
            this.versionCode = versionCode;
            this.versionName = versionName;
            this.apkUrl = apkUrl;
            this.sha256 = sha256;
            this.sizeBytes = sizeBytes;
            this.changelogAr = changelogAr;
            this.changelogEn = changelogEn;
        }
    }

    private UpdateHelper() {
    }

    // Main activity life cycle

    /** Removes old downloads and, when automatic checks are on and online, checks for an update. */
    public static void onMainActivityCreate(Activity activity) {
        if (activity == null) {
            return;
        }
        sActivityRef = new WeakReference<>(activity);
        final Context appContext = activity.getApplicationContext();
        StoreUpdates.onCreate(appContext);
        if (!PreferenceManager.getDefaultSharedPreferences(appContext).getBoolean(PREF_AUTO_CHECK_UPDATES, true)
                || !FasihCompat.isNetworkAvailable(appContext)
                || !AUTO_CHECK_RUNNING.compareAndSet(false, true)) {
            return;
        }
        new Thread(() -> {
            try {
                final UpdateInfo info = StoreUpdates.check(appContext, null);
                if (info != null && info.versionCode > 0 && shouldOfferAutomatically(appContext, info)) {
                    MAIN_HANDLER.post(() -> {
                        Activity current = sActivityRef.get();
                        if (isActivityUsable(current)) {
                            StoreUpdates.offerUpdate(current, info, false);
                        }
                    });
                }
            } catch (Throwable ignored) {
                // Offline or the server is unreachable: try again next time.
            } finally {
                AUTO_CHECK_RUNNING.set(false);
            }
        }, "Fasih-AutoUpdateCheck").start();
    }

    /** Newer than installed, not ignored, not snoozed, and installable. Records the check time. */
    private static boolean shouldOfferAutomatically(Context context, UpdateInfo info) {
        long now = System.currentTimeMillis();
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        prefs.edit().putLong(PREF_LAST_AUTO_CHECK_MS, now).apply();
        if (info.versionCode <= getInstalledVersionCode(context)) {
            return false;
        }
        if (info.versionCode == prefs.getLong(PREF_IGNORED_VERSION_CODE, -1L)) {
            return false;
        }
        boolean snoozed = info.versionCode == prefs.getLong(PREF_SNOOZED_VERSION_CODE, -1L)
                && now < prefs.getLong(PREF_SNOOZE_UNTIL_MS, 0L);
        return !snoozed && StoreUpdates.canOffer(info);
    }

    /** Continues an update that was waiting for the app to come back. */
    public static void onMainActivityResume(final Activity activity) {
        if (activity == null) {
            return;
        }
        sActivityRef = new WeakReference<>(activity);
        sIsResumed = true;
        StoreUpdates.onResume(activity);
    }

    public static void onMainActivityPause(Activity activity) {
        Activity current = sActivityRef.get();
        if (current == null || current == activity) {
            sIsResumed = false;
        }
    }

    public static void onMainActivityDestroy(Activity activity) {
        if (sActivityRef.get() == activity) {
            sIsResumed = false;
            dismissActiveDialog();
            sActivityRef = new WeakReference<>(null);
        }
    }

    /** The result of the store's update screen; true when it was one. */
    public static boolean onActivityResult(Activity activity, int requestCode, int resultCode) {
        return StoreUpdates.onActivityResult(activity, requestCode, resultCode);
    }

    /** "Check for updates": always answers, also when up to date or when the check fails. */
    public static void checkManually(Activity activity) {
        if (!isActivityUsable(activity)) {
            return;
        }
        sActivityRef = new WeakReference<>(activity);
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        showCheckingDialog(activity, cancelled);
        final Context appContext = activity.getApplicationContext();
        new Thread(() -> {
            UpdateInfo fetched = null;
            try {
                fetched = StoreUpdates.check(appContext, cancelled);
            } catch (Throwable t) {
                android.util.Log.w("Fasih.UpdateHelper", "The check for an update failed", t);
            }
            final UpdateInfo info = fetched != null && fetched.versionCode > 0 ? fetched : null;
            MAIN_HANDLER.post(() -> {
                if (cancelled.get()) {
                    return;
                }
                dismissActiveDialog();
                Activity current = sActivityRef.get();
                if (!isActivityUsable(current)) {
                    return;
                }
                if (info == null) {
                    showMessageDialog(current, current.getString(R.string.update_check_failed));
                } else if (info.versionCode <= getInstalledVersionCode(appContext) || !StoreUpdates.canOffer(info)) {
                    showMessageDialog(current, current.getString(R.string.update_up_to_date));
                } else {
                    StoreUpdates.offerUpdate(current, info, true);
                }
            });
        }, "Fasih-ManualUpdateCheck").start();
    }

    private static void showCheckingDialog(Activity activity, final AtomicBoolean cancelled) {
        dismissActiveDialog();
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.HORIZONTAL);
        content.setGravity(Gravity.CENTER_VERTICAL);
        int side = dp(activity, 24);
        content.setPadding(side, dp(activity, 20), side, dp(activity, 12));
        ProgressBar spinner = new ProgressBar(activity);
        spinner.setIndeterminate(true);
        LinearLayout.LayoutParams spinnerParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        spinnerParams.setMarginEnd(dp(activity, 16));
        content.addView(spinner, spinnerParams);
        TextView message = new TextView(activity);
        message.setText(R.string.update_checking_msg);
        message.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        content.addView(message);
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setView(content)
                .setNegativeButton(R.string.update_cancel_btn, (d, which) -> {
                    cancelled.set(true);
                    d.dismiss();
                })
                .setOnCancelListener(d -> cancelled.set(true))
                .create();
        sActiveDialog = dialog;
        dialog.show();
    }

    public static void showMessageDialog(Activity activity, String message) {
        dismissActiveDialog();
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setMessage(message)
                .setPositiveButton(R.string.update_ok_btn, null)
                .create();
        sActiveDialog = dialog;
        dialog.show();
    }

    /**
     * The new version and its changes. Offered automatically ({@code manual} false), "cancel"
     * snoozes the version and "ignore" hides it for good; asked for, "cancel" only closes.
     */
    public static void showUpdateAvailableDialog(final Activity activity, final UpdateInfo info, final boolean manual) {
        dismissActiveDialog();
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        int side = dp(activity, 24);
        int top = dp(activity, 12);
        content.setPadding(side, top, side, top);

        // Without a version name (update.json lacks one) the dialog only says that an update is available.
        boolean hasVersion = !TextUtils.isEmpty(info.versionName);
        if (hasVersion) {
            TextView version = new TextView(activity);
            version.setText(activity.getString(R.string.update_version_label, info.versionName));
            version.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            version.setTypeface(null, Typeface.BOLD);
            content.addView(version);
        }

        String changelog = selectLocalizedChangelog(activity, info);
        if (!TextUtils.isEmpty(changelog)) {
            TextView heading = new TextView(activity);
            heading.setText(R.string.update_whats_new_label);
            heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            heading.setTypeface(null, Typeface.BOLD);
            LinearLayout.LayoutParams headingParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            headingParams.topMargin = hasVersion ? dp(activity, 12) : 0;
            headingParams.bottomMargin = dp(activity, 6);
            content.addView(heading, headingParams);
            TextView changes = new TextView(activity);
            changes.setText(changelog);
            changes.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            changes.setLineSpacing(0, 1.25f);
            content.addView(changes);
        }
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                .setTitle(R.string.update_available_title)
                .setView(scroll)
                .setPositiveButton(R.string.update_download_btn, (d, which) -> {
                    d.dismiss();
                    StoreUpdates.startUpdate(activity, info);
                })
                .setNegativeButton(R.string.update_cancel_btn, (d, which) -> {
                    if (!manual) {
                        snoozeVersion(activity, info.versionCode);
                    }
                    d.dismiss();
                });
        if (!manual) {
            builder.setOnCancelListener(d -> snoozeVersion(activity, info.versionCode));
            builder.setNeutralButton(R.string.update_ignore_btn, (d, which) -> {
                PreferenceManager.getDefaultSharedPreferences(activity.getApplicationContext()).edit()
                        .putLong(PREF_IGNORED_VERSION_CODE, info.versionCode).apply();
                d.dismiss();
            });
        }
        AlertDialog dialog = builder.create();
        sActiveDialog = dialog;
        dialog.show();
    }

    /** "Later": the automatic check stays quiet about this version for a while. */
    public static void snoozeVersion(Context context, long versionCode) {
        if (context == null || versionCode <= 0) {
            return;
        }
        PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext()).edit()
                .putLong(PREF_SNOOZED_VERSION_CODE, versionCode)
                .putLong(PREF_SNOOZE_UNTIL_MS, System.currentTimeMillis() + AUTO_CHECK_INTERVAL_MS)
                .apply();
    }

    /** Downloads and parses update.json (bypassing caches); null when cancelled. */
    public static UpdateInfo fetchUpdateInfo(AtomicBoolean cancelled) throws Exception {
        HttpURLConnection connection = null;
        InputStream in = null;
        try {
            connection = openWithRedirects(UPDATE_JSON_URL + "?t=" + System.currentTimeMillis(), cancelled, READ_TIMEOUT_MS);
            in = new BufferedInputStream(connection.getInputStream(), 8192);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int total = 0;
            int read;
            while ((read = in.read(buffer)) != -1) {
                if (cancelled != null && cancelled.get()) {
                    return null;
                }
                total += read;
                if (total > MAX_UPDATE_JSON_BYTES) {
                    throw new IllegalStateException("update.json too large");
                }
                out.write(buffer, 0, read);
            }
            return parseUpdateJson(new String(out.toByteArray(), StandardCharsets.UTF_8));
        } finally {
            closeQuietly(in);
            if (connection != null) {
                try {
                    connection.disconnect();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    static void closeQuietly(Closeable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (Throwable ignored) {
            }
        }
    }

    public static UpdateInfo parseUpdateJson(String json) throws Exception {
        JSONObject root = new JSONObject(json);
        return new UpdateInfo(root.optLong("versionCode", 0L), text(root, "versionName"), text(root, "apkUrl"),
                text(root, "sha256"), root.optLong("sizeBytes", 0L), text(root, "changelogAr"), text(root, "changelogEn"));
    }

    /** A trimmed text field; missing or JSON null gives "" (Android's optString would give "null"). */
    private static String text(JSONObject object, String name) {
        return object.isNull(name) ? "" : object.optString(name, "").trim();
    }

    /** Opens an HTTPS URL, following up to five redirects (HTTPS only); only 2xx responses are returned. */
    public static HttpURLConnection openWithRedirects(String url, AtomicBoolean cancelled, int readTimeoutMs) throws Exception {
        for (int redirects = 0; redirects <= MAX_REDIRECTS; redirects++) {
            if (cancelled != null && cancelled.get()) {
                throw new InterruptedException("Cancelled");
            }
            if (!isHttpsUrl(url)) {
                throw new SecurityException("Only HTTPS URLs are allowed");
            }
            URL current = new URL(url);
            HttpURLConnection connection = (HttpURLConnection) current.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(readTimeoutMs);
            connection.setUseCaches(false);
            connection.setRequestProperty("Cache-Control", "no-cache");
            connection.setRequestProperty("User-Agent", "Fasih-Android");
            int code = connection.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String location = connection.getHeaderField("Location");
                connection.disconnect();
                if (TextUtils.isEmpty(location)) {
                    throw new IllegalStateException("Redirect missing Location");
                }
                url = new URL(current, location).toString();
            } else if (code < 200 || code >= 300) {
                connection.disconnect();
                throw new IllegalStateException("HTTP " + code);
            } else {
                return connection;
            }
        }
        throw new IllegalStateException("Too many redirects");
    }

    public static long getInstalledVersionCode(Context context) {
        try {
            return versionCodeOf(context.getPackageManager().getPackageInfo(context.getPackageName(), 0));
        } catch (Throwable t) {
            return 0L;
        }
    }

    @SuppressWarnings("deprecation")
    static long versionCodeOf(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    /** The changes in the interface's language (Arabic or English), else in the other one. */
    public static String selectLocalizedChangelog(Context context, UpdateInfo info) {
        if (info == null) {
            return "";
        }
        boolean arabic = isArabicAppLocale(context);
        String preferred = arabic ? info.changelogAr : info.changelogEn;
        if (TextUtils.isEmpty(preferred)) {
            return arabic ? info.changelogEn : info.changelogAr;
        }
        return preferred;
    }

    @SuppressWarnings("deprecation")
    public static boolean isArabicAppLocale(Context context) {
        try {
            Configuration configuration = context.getResources().getConfiguration();
            String language;
            if (Build.VERSION.SDK_INT >= 24 && !configuration.getLocales().isEmpty()) {
                language = configuration.getLocales().get(0).getLanguage();
            } else {
                language = configuration.locale != null ? configuration.locale.getLanguage() : null;
            }
            if (TextUtils.isEmpty(language)) {
                language = Locale.getDefault().getLanguage();
            }
            return "ar".equalsIgnoreCase(language);
        } catch (Throwable t) {
            return "ar".equalsIgnoreCase(Locale.getDefault().getLanguage());
        }
    }

    public static boolean isHttpsUrl(String url) {
        return url != null && url.toLowerCase(Locale.US).startsWith("https://");
    }

    public static boolean isActivityUsable(Activity activity) {
        return activity != null && !activity.isFinishing() && !activity.isDestroyed();
    }

    /** The dialog that {@link #dismissActiveDialog()} closes (download progress in the GitHub build). */
    static void setActiveDialog(AlertDialog dialog) {
        sActiveDialog = dialog;
    }

    public static void dismissActiveDialog() {
        try {
            if (sActiveDialog != null && sActiveDialog.isShowing()) {
                sActiveDialog.dismiss();
            }
        } catch (Throwable ignored) {
        }
        sActiveDialog = null;
    }

    static int dp(Context context, int dp) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp,
                context.getResources().getDisplayMetrics()));
    }
}
