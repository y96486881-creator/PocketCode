package dev.spike.codex;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.os.*;

import java.io.*;
import java.nio.file.*;

/** Separate QA application. No model access, no session commit, no settings changes. */
public final class DeviceProbe extends Activity {
    private File result;

    void note(String s) {
        try (FileWriter w = new FileWriter(result, true)) {
            w.write(s + "\n");
        } catch (Exception ignored) {
        }
    }

    public void onCreate(Bundle b) {
        super.onCreate(b);
        result = new File(getFilesDir(), "qa.txt");
        if (b != null) return;
        note("API=" + Build.VERSION.SDK_INT + " target=" + getApplicationInfo().targetSdkVersion);
        try {
            PackageManager pm = getPackageManager();
            File root = getExternalFilesDir(null);
            File f = new File(root, "out/qa.apk");
            f.getParentFile().mkdirs();
            Files.copy(
                    Paths.get(getApplicationInfo().sourceDir),
                    f.toPath(),
                    StandardCopyOption.REPLACE_EXISTING);
            note(
                    "fixture bytes="
                            + f.length()
                            + " canRequestPackageInstalls="
                            + pm.canRequestPackageInstalls());
            PackageInstaller pi = pm.getPackageInstaller();
            long t = SystemClock.elapsedRealtime();
            int id =
                    pi.createSession(
                            new PackageInstaller.SessionParams(
                                    PackageInstaller.SessionParams.MODE_FULL_INSTALL));
            try (PackageInstaller.Session s = pi.openSession(id)) {
                try (OutputStream out = s.openWrite("base.apk", 0, f.length())) {
                    Files.copy(f.toPath(), out);
                    s.fsync(out);
                }
            } finally {
                pi.abandonSession(id);
            }
            note("Session write, fsync, abandon ms=" + (SystemClock.elapsedRealtime() - t));
        } catch (Exception ex) {
            note("session error " + ex.getClass().getName());
        }
        try {
            long t = SystemClock.elapsedRealtime();
            Intent i = ApkInstallProvider.view(this, getExternalFilesDir(null), "out/qa.apk");
            try (ParcelFileDescriptor p =
                    getContentResolver().openFileDescriptor(i.getData(), "r")) {
                note(
                        "VIEW local read size="
                                + p.getStatSize()
                                + " ms="
                                + (SystemClock.elapsedRealtime() - t));
            }
            try {
                getContentResolver().openFileDescriptor(i.getData(), "rw");
                note("unexpected write");
            } catch (FileNotFoundException correct) {
                note("write denied");
            }
            ResolveInfo target =
                    getPackageManager()
                            .resolveActivity(
                                    i,
                                    PackageManager.MATCH_DEFAULT_ONLY
                                            | PackageManager.MATCH_SYSTEM_ONLY);
            int uid = target.activityInfo.applicationInfo.uid;
            note("VIEW target=" + target.activityInfo.packageName);
            i.setPackage(target.activityInfo.packageName);
            startActivityForResult(i, 1);
            new Handler(Looper.getMainLooper())
                    .postDelayed(
                            () -> {
                                note(
                                        "installer URI read="
                                                + (checkUriPermission(
                                                                i.getData(),
                                                                -1,
                                                                uid,
                                                                Intent
                                                                        .FLAG_GRANT_READ_URI_PERMISSION)
                                                        == 0)
                                                + " write="
                                                + (checkUriPermission(
                                                                i.getData(),
                                                                -1,
                                                                uid,
                                                                Intent
                                                                        .FLAG_GRANT_WRITE_URI_PERMISSION)
                                                        == 0));
                            },
                            650);
        } catch (Exception ex) {
            note("VIEW error " + ex.getClass().getName());
        }
    }
}
