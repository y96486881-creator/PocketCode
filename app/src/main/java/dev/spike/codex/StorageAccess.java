package dev.spike.codex;

import android.Manifest;
import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;

import java.io.File;

final class StorageAccess {
    private StorageAccess() {}

    static boolean granted(Context ctx) {
        try {
            if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
            return (Build.VERSION.SDK_INT < 29 || Environment.isExternalStorageLegacy())
                    && ctx.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                            == PackageManager.PERMISSION_GRANTED;
        } catch (RuntimeException denied) {
            return false;
        }
    }

    static File downloads() {
        try {
            return Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        } catch (RuntimeException denied) {
            return null;
        }
    }

    static boolean request(Activity host) {
        Uri app = Uri.parse("package:" + host.getPackageName());
        try {
            if (Build.VERSION.SDK_INT < 30) {
                if (!granted(host)) {
                    host.requestPermissions(
                            new String[] {
                                Manifest.permission.READ_EXTERNAL_STORAGE,
                                Manifest.permission.WRITE_EXTERNAL_STORAGE
                            },
                            80);
                    return true;
                }
                host.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app));
                return true;
            }
            try {
                host.startActivity(
                        new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, app));
            } catch (RuntimeException unavailable) {
                host.startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            }
            return true;
        } catch (RuntimeException denied) {
            return false;
        }
    }
}
