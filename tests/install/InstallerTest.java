package dev.spike.codex;

import static org.junit.Assert.*;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;

import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;

import java.io.*;
import java.nio.file.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {34, 35, 36})
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
public class InstallerTest {
    @Test
    public void compare() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        File root = Files.createTempDirectory("install").toFile();
        File file = new File(root, "out/sample.apk");
        file.getParentFile().mkdirs();
        byte[] b = new byte[65536];
        Files.write(file.toPath(), b);
        ApkInstallProvider p = new ApkInstallProvider();
        Intent view = ApkInstallProvider.view(c, root, "out/sample.apk");
        Uri u = view.getData();
        assertEquals(u, view.getClipData().getItemAt(0).getUri());
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, view.getFlags());
        assertEquals(Intent.ACTION_VIEW, view.getAction());
        assertEquals(p.getType(u), view.getType());
        assertEquals("dev.spike.codex.install", u.getAuthority());
        try (Cursor cursor = p.query(u, null, null, null, null)) {
            assertTrue(cursor.moveToFirst());
            assertEquals(file.getName(), cursor.getString(0));
            assertEquals(b.length, cursor.getLong(1));
        }
        assertNull(p.query(Uri.parse(u + "%2F.."), null, null, null, null));
        assertThrows(FileNotFoundException.class, () -> p.openFile(u, "rw"));
        ApkInstallProvider.clear();
        assertThrows(FileNotFoundException.class, () -> p.openFile(u, "r"));
        PackageInstaller pi = c.getPackageManager().getPackageInstaller();
        int id =
                pi.createSession(
                        new PackageInstaller.SessionParams(
                                PackageInstaller.SessionParams.MODE_FULL_INSTALL));
        try (PackageInstaller.Session s = pi.openSession(id)) {
            try (OutputStream out = s.openWrite("base.apk", 0, b.length)) {
                out.write(b);
                s.fsync(out);
            }
            assertNotNull(pi.getSessionInfo(id));
        } finally {
            pi.abandonSession(id);
        }
        assertNull(pi.getSessionInfo(id));
        System.out.println(
                "SDK "
                        + Build.VERSION.SDK_INT
                        + " VIEW action, MIME, clip, read-only flag, query, invalid URI, write"
                        + " denial, expiry by clear PASS; session create/write 65536/fsync/abandon"
                        + " PASS");
        Workspaces.purgeStage(root);
    }
}
