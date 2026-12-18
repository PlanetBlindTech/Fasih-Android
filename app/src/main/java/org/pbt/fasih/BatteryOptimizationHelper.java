package org.pbt.fasih;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.widget.Toast;
import androidx.core.content.ContextCompat;

/**
 * "Stop battery optimization" in the general settings: some devices stop background apps, so the
 * engine may go silent. A tap shows the system's own dialog for excluding Fasih; when Fasih is
 * already excluded (or the system has no such optimization) a toast says so.
 */
final class BatteryOptimizationHelper {
    private BatteryOptimizationHelper() {
    }

    static void bind(final Activity activity) {
        if (activity == null) {
            return;
        }
        android.view.View card = activity.findViewById(R.id.card_battery_optimization);
        if (card != null) {
            card.setOnClickListener(v -> request(activity));
        }
    }

    static boolean isIgnoring(Context context) {
        if (Build.VERSION.SDK_INT < 23) {
            return true;
        }
        PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        try {
            return pm == null || pm.isIgnoringBatteryOptimizations(context.getPackageName());
        } catch (RuntimeException e) {
            return false;
        }
    }

    static void request(Activity activity) {
        if (Build.VERSION.SDK_INT < 23 || isIgnoring(activity)) {
            Toast.makeText(activity, R.string.battery_optimization_already_off, Toast.LENGTH_SHORT).show();
            return;
        }
        // The direct dialog needs the permission (GitHub build); otherwise, or if a device lacks the
        // dialog, the system list of apps where the user picks Fasih.
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                == PackageManager.PERMISSION_GRANTED) {
            try {
                activity.startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + activity.getPackageName())));
                return;
            } catch (ActivityNotFoundException | SecurityException e) {
                // fall through to the list
            }
        }
        try {
            activity.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        } catch (ActivityNotFoundException | SecurityException e) {
            try {
                activity.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + activity.getPackageName())));
            } catch (RuntimeException ignored) {
                // nothing to open
            }
        }
    }
}
