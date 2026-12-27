package org.pbt.fasih;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.security.MessageDigest;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * GitHub build: update.json on the Fasih repository says which version is current; the update is
 * downloaded from the repository's releases into the app's own files, its size and SHA-256 are
 * checked, and it is handed to the package installer.
 */
final class StoreUpdates {

    private static final String FILE_PROVIDER_AUTHORITY = "org.pbt.fasih.fileprovider";
    private static final int DOWNLOAD_READ_TIMEOUT_MS = 30000;

    /** A downloaded APK waiting for the activity to come back (it finished while in the background). */
    private static File sPendingApkFile;
    private static boolean sLaunchInstallerOnResume;
    /** The installer was opened to ask for the "install unknown apps" permission. */
    private static boolean sAwaitingPermissionReturn;

    // The update being downloaded (set on the main thread): one at a time, whatever happens to the screen meanwhile.
    private static volatile AtomicBoolean sDownloading;
    private static int sPercent;
    private static AlertDialog sProgressDialog;
    private static ProgressBar sProgressBar;
    private static TextView sProgressText;

    private interface DownloadProgress {
        void onProgress(int percent);
    }

    private StoreUpdates() {
    }

    /** Removes unfinished downloads and APKs that are not newer than the installed version. */
    static void onCreate(final Context appContext) {
        new Thread(() -> cleanupOldApks(appContext), "Fasih-UpdateCleanup").start();
    }

    /** The current version from update.json (null when cancelled). */
    static UpdateHelper.UpdateInfo check(Context appContext, AtomicBoolean cancelled) throws Exception {
        return UpdateHelper.fetchUpdateInfo(cancelled);
    }

    /** Only APKs served over HTTPS are offered. */
    static boolean canOffer(UpdateHelper.UpdateInfo info) {
        return UpdateHelper.isHttpsUrl(info.apkUrl);
    }

    /** The version and its changes in Fasih's dialog: download, cancel (snoozes), ignore. */
    static void offerUpdate(Activity activity, UpdateHelper.UpdateInfo info, boolean manual) {
        UpdateHelper.showUpdateAvailableDialog(activity, info, manual);
    }

    static void startUpdate(Activity activity, UpdateHelper.UpdateInfo info) {
        startDownload(activity, info);
    }

    /** Opens the installer for an APK that finished downloading, or after the permission screen. */
    static void onResume(final Activity activity) {
        if (sDownloading != null && (sProgressDialog == null || !sProgressDialog.isShowing())) {
            showProgress(activity);         // the screen was made again (the phone was turned): its window comes back
        }
        final File apk = sPendingApkFile;
        if (sLaunchInstallerOnResume && apk != null && apk.isFile()) {
            sLaunchInstallerOnResume = false;
            launchWhenReady(activity, apk);
        } else if (sAwaitingPermissionReturn) {
            sAwaitingPermissionReturn = false;
            if (apk != null && apk.isFile() && canInstallPackages(activity)) {
                launchWhenReady(activity, apk);
            } else {
                sPendingApkFile = null;
            }
        }
    }

    static boolean onActivityResult(Activity activity, int requestCode, int resultCode) {
        return false;
    }

    private static void launchWhenReady(final Activity activity, final File apk) {
        activity.getWindow().getDecorView().post(() -> {
            if (UpdateHelper.isActivityUsable(activity)) {
                launchPackageInstaller(activity, apk);
            }
        });
    }

    /** Downloads the update with a progress dialog (or reuses a valid earlier download) and installs it. */
    static void startDownload(Activity activity, final UpdateHelper.UpdateInfo info) {
        if (!UpdateHelper.isActivityUsable(activity)) {
            return;
        }
        if (sDownloading != null) {
            showProgress(activity);
            return;
        }
        final File updatesDir = new File(activity.getApplicationContext().getFilesDir(), "updates");
        if (!updatesDir.exists()) {
            updatesDir.mkdirs();
        }
        final File apk = new File(updatesDir, "update_" + info.versionCode + ".apk");
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        sDownloading = cancelled;
        sPercent = -1;
        showProgress(activity);

        final File partFile = new File(updatesDir, "update_" + info.versionCode + ".apk." + System.currentTimeMillis() + ".part");
        new Thread(() -> {
            // One downloaded before is used again (checked here: its SHA-256 takes a while).
            final boolean ok = apk.isFile() && isDownloadedApkValid(apk, info) || downloadApk(info, updatesDir, apk, partFile, cancelled,
                    percent -> UpdateHelper.MAIN_HANDLER.post(() -> {
                        if (sDownloading == cancelled) {
                            sPercent = percent;
                            updateProgress();
                        }
                    }));
            UpdateHelper.MAIN_HANDLER.post(() -> {
                if (sDownloading == cancelled) {
                    sDownloading = null;
                    dismissProgress();
                }
                if (cancelled.get()) {
                    return;
                }
                Activity current = UpdateHelper.sActivityRef.get();
                boolean usable = UpdateHelper.isActivityUsable(current);
                if (!ok || !apk.isFile()) {
                    if (usable) {
                        UpdateHelper.showMessageDialog(current, current.getString(R.string.update_download_failed));
                    }
                } else if (usable && UpdateHelper.sIsResumed) {
                    launchPackageInstaller(current, apk);
                } else {
                    sPendingApkFile = apk;
                    sLaunchInstallerOnResume = true;
                }
            });
        }, "Fasih-UpdateDownload").start();
    }

    /** The window with the progress of the running download, and "Cancel". */
    private static void showProgress(Activity activity) {
        final AtomicBoolean cancelled = sDownloading;
        if (cancelled == null || !UpdateHelper.isActivityUsable(activity)) {
            return;
        }
        UpdateHelper.dismissActiveDialog();
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        int side = UpdateHelper.dp(activity, 24);
        content.setPadding(side, UpdateHelper.dp(activity, 16), side, UpdateHelper.dp(activity, 8));
        final ProgressBar bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setIndeterminate(true);
        content.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final TextView percentText = new TextView(activity);
        percentText.setText("0%");
        percentText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        textParams.topMargin = UpdateHelper.dp(activity, 10);
        content.addView(percentText, textParams);
        final AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.update_downloading_title)
                .setView(content)
                .setCancelable(false)
                .setNegativeButton(R.string.update_cancel_btn, (d, which) -> {
                    cancelled.set(true);
                    if (sDownloading == cancelled) {
                        sDownloading = null;
                    }
                    dismissProgress();
                })
                .create();
        sProgressDialog = dialog;
        sProgressBar = bar;
        sProgressText = percentText;
        updateProgress();
        UpdateHelper.setActiveDialog(dialog);
        dialog.show();
    }

    private static void updateProgress() {
        if (sPercent >= 0 && sProgressBar != null) {
            sProgressBar.setIndeterminate(false);
            sProgressBar.setProgress(sPercent);
            sProgressText.setText(sPercent + "%");
        }
    }

    private static void dismissProgress() {
        AlertDialog dialog = sProgressDialog;
        sProgressDialog = null;
        sProgressBar = null;
        sProgressText = null;
        if (dialog != null) {
            try {
                dialog.dismiss();
            } catch (Throwable ignored) {
                // its screen is gone
            }
        }
    }

    /**
     * Downloads the APK into {@code partFile}, checks size and SHA-256, and moves it to
     * {@code apkFile}. Progress is reported at most every 150 ms.
     */
    private static boolean downloadApk(UpdateHelper.UpdateInfo info, File updatesDir, File apkFile, File partFile,
                                       AtomicBoolean cancelled, DownloadProgress progress) {
        HttpURLConnection connection = null;
        InputStream in = null;
        FileOutputStream out = null;
        boolean ok = false;
        try {
            if (partFile.exists()) {
                partFile.delete();
            }
            connection = UpdateHelper.openWithRedirects(info.apkUrl, cancelled, DOWNLOAD_READ_TIMEOUT_MS);
            long contentLength = getConnectionContentLength(connection);
            if (contentLength <= 0 && info.sizeBytes > 0) {
                contentLength = info.sizeBytes;
            }
            in = new BufferedInputStream(connection.getInputStream(), 16384);
            out = new FileOutputStream(partFile);
            MessageDigest digest = TextUtils.isEmpty(info.sha256) ? null : MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[16384];
            long total = 0;
            long lastReportMs = 0;
            int lastPercent = -1;
            int read;
            while ((read = in.read(buffer)) != -1 && !cancelled.get()) {
                out.write(buffer, 0, read);
                if (digest != null) {
                    digest.update(buffer, 0, read);
                }
                total += read;
                if (contentLength > 0) {
                    int percent = (int) Math.min(100L, total * 100 / contentLength);
                    long now = System.currentTimeMillis();
                    if (percent != lastPercent && (now - lastReportMs >= 150 || percent == 100)) {
                        progress.onProgress(percent);
                        lastPercent = percent;
                        lastReportMs = now;
                    }
                }
            }
            out.close();
            out = null;
            in.close();
            in = null;
            if (!cancelled.get() && total > 0) {
                boolean sizeOk = info.sizeBytes <= 0 || total == info.sizeBytes;
                boolean hashOk = digest == null || bytesToHex(digest.digest()).equalsIgnoreCase(info.sha256.trim());
                if (sizeOk && hashOk) {
                    cleanupOtherApks(updatesDir, apkFile.getName());
                    if (apkFile.exists()) {
                        apkFile.delete();
                    }
                    ok = partFile.renameTo(apkFile);
                }
            }
        } catch (Throwable ignored) {
            ok = false;
        } finally {
            UpdateHelper.closeQuietly(out);
            UpdateHelper.closeQuietly(in);
            if (connection != null) {
                try {
                    connection.disconnect();
                } catch (Throwable ignored) {
                }
            }
            if (!ok && partFile.exists()) {
                partFile.delete();
            }
        }
        return ok;
    }

    /**
     * Opens the package installer for {@code apk}. Without the "install unknown apps" permission,
     * Android shows its permission screen first; the install continues on return.
     */
    static void launchPackageInstaller(Activity activity, File apk) {
        if (!UpdateHelper.isActivityUsable(activity) || apk == null || !apk.isFile()) {
            return;
        }
        try {
            sPendingApkFile = apk;
            sAwaitingPermissionReturn = !canInstallPackages(activity);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(buildUpdateFileUri(apk), "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            activity.startActivity(intent);
        } catch (Throwable viewFailed) {
            try {
                Intent intent = new Intent(Intent.ACTION_INSTALL_PACKAGE);
                intent.setData(buildUpdateFileUri(apk));
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                activity.startActivity(intent);
            } catch (Throwable installFailed) {
                sAwaitingPermissionReturn = false;
                sPendingApkFile = null;
                UpdateHelper.showMessageDialog(activity, activity.getString(R.string.update_download_failed));
            }
        }
    }

    private static Uri buildUpdateFileUri(File apk) {
        return new Uri.Builder()
                .scheme("content")
                .authority(FILE_PROVIDER_AUTHORITY)
                .encodedPath("/updates/" + Uri.encode(apk.getName()))
                .build();
    }

    private static boolean canInstallPackages(Context context) {
        if (Build.VERSION.SDK_INT < 26) {
            return true;
        }
        try {
            return context.getPackageManager().canRequestPackageInstalls();
        } catch (Throwable t) {
            return true;
        }
    }

    /** True when the downloaded APK has the announced size and, if one is announced, SHA-256. */
    private static boolean isDownloadedApkValid(File apk, UpdateHelper.UpdateInfo info) {
        try {
            if (info.sizeBytes > 0 && apk.length() != info.sizeBytes) {
                return false;
            }
            if (TextUtils.isEmpty(info.sha256)) {
                return apk.length() > 1024;
            }
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = new BufferedInputStream(new FileInputStream(apk), 16384)) {
                byte[] buffer = new byte[16384];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    digest.update(buffer, 0, read);
                }
            }
            return bytesToHex(digest.digest()).equalsIgnoreCase(info.sha256.trim());
        } catch (Throwable t) {
            return false;
        }
    }

    /** The response size from Content-Length, or -1 when unknown. */
    static long getConnectionContentLength(HttpURLConnection connection) {
        try {
            String header = connection.getHeaderField("Content-Length");
            if (!TextUtils.isEmpty(header)) {
                long length = Long.parseLong(header.trim());
                if (length > 0) {
                    return length;
                }
            }
        } catch (Throwable ignored) {
        }
        int length = connection.getContentLength();
        return length > 0 ? length : -1L;
    }

    /** Deletes every downloaded APK except {@code keepName}. */
    static void cleanupOtherApks(File updatesDir, String keepName) {
        File[] files = updatesDir.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            if (file != null && file.isFile() && file.getName().endsWith(".apk") && !file.getName().equals(keepName)) {
                file.delete();
            }
        }
    }

    /** Deletes unfinished downloads and APKs that are not newer than the installed version. */
    static void cleanupOldApks(Context context) {
        try {
            File[] files = new File(context.getFilesDir(), "updates").listFiles();
            if (files == null) {
                return;
            }
            long installed = UpdateHelper.getInstalledVersionCode(context);
            PackageManager packageManager = context.getPackageManager();
            for (File file : files) {
                if (file == null || !file.isFile()) {
                    continue;
                }
                String name = file.getName();
                if (name.endsWith(".part")) {
                    if (sPendingApkFile == null && sDownloading == null) {
                        file.delete();
                    }
                } else if (name.endsWith(".apk")) {
                    PackageInfo archive = packageManager.getPackageArchiveInfo(file.getAbsolutePath(), 0);
                    if (archive == null || UpdateHelper.versionCodeOf(archive) <= installed) {
                        file.delete();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    static String bytesToHex(byte[] bytes) {
        StringBuilder hex = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            hex.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
        }
        return hex.toString();
    }
}
