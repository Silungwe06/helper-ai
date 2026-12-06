package com.silungwe.helperai.permissions;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.Settings;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

/** Runtime microphone-permission handling (RECORD_AUDIO), including permanent-denial detection. */
public class PermissionManager {
    public static final int REQUEST_RECORD_AUDIO = 1001;

    private static final String PERMISSION = Manifest.permission.RECORD_AUDIO;
    private static final String PREFS = "helper_ai_permissions";
    private static final String KEY_REQUESTED = "mic_requested";

    private final Activity activity;
    private final SharedPreferences prefs;

    public PermissionManager(Activity activity) {
        this.activity = activity;
        this.prefs = activity.getSharedPreferences(PREFS, Activity.MODE_PRIVATE);
    }

    public boolean hasMicPermission() {
        return ContextCompat.checkSelfPermission(activity, PERMISSION) == PackageManager.PERMISSION_GRANTED;
    }

    /** True after the user denied once: we should explain why before asking again. */
    public boolean shouldShowRationale() {
        return ActivityCompat.shouldShowRequestPermissionRationale(activity, PERMISSION);
    }

    /** True when the system will no longer show the dialog ("Don't ask again" / repeated denial). */
    public boolean isPermanentlyDenied() {
        return !hasMicPermission()
                && prefs.getBoolean(KEY_REQUESTED, false)
                && !shouldShowRationale();
    }

    public void requestMicPermission() {
        prefs.edit().putBoolean(KEY_REQUESTED, true).apply();
        ActivityCompat.requestPermissions(activity, new String[]{PERMISSION}, REQUEST_RECORD_AUDIO);
    }

    public boolean isMicGranted(int requestCode, int[] grantResults) {
        return requestCode == REQUEST_RECORD_AUDIO
                && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
    }

    public void openAppSettings() {
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", activity.getPackageName(), null));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        activity.startActivity(intent);
    }
}
