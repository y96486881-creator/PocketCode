package dev.spike.codex;

import static org.junit.Assert.*;

import android.app.*;
import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;

import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36})
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class ReliabilityTest {
    @Test
    public void frameworkNotification() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        int api = Build.VERSION.SDK_INT;
        PendingIntent click =
                PendingIntent.getActivity(
                        app, 1, new Intent(app, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        for (boolean alert : new boolean[] {false, true}) {
            Notification n =
                    TaskNotification.build(
                            app, api, "Demo", "执行命令", 42000, alert, true, click, click, click);
            assertTrue(
                    n.extras
                            .getCharSequence(Notification.EXTRA_TITLE)
                            .toString()
                            .startsWith("Demo"));
            assertEquals("执行命令", n.extras.getCharSequence(Notification.EXTRA_TEXT));
            assertEquals(42000, n.when);
            assertTrue(n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER));
            assertEquals(2, n.actions.length);
            assertEquals(!alert, (n.flags & Notification.FLAG_ONGOING_EVENT) != 0);
            assertEquals(!alert && api >= 36, n.extras.getBoolean(TaskNotification.PROMOTE));
            if (!alert) {
                assertTrue(n.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE));
                assertEquals(
                        api >= 36,
                        n.extras
                                .getString(Notification.EXTRA_TEMPLATE, "")
                                .endsWith("ProgressStyle"));
            }
        }
        System.out.println("API " + api + " notification PASS");
    }

    void flush(SessionRunner e) throws Exception {
        e.jobs.submit(() -> {}).get(5, TimeUnit.SECONDS);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(150, TimeUnit.MILLISECONDS);
    }

    @Test
    @Config(sdk = 28)
    public void interruptContinue() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        app.getApplicationInfo().nativeLibraryDir = app.getDir("native-libs", 0).getAbsolutePath();
        var sc = Robolectric.buildService(EngineService.class).create();
        SessionRunner e = sc.get().selected;
        try {
            e.profile =
                    new Profile(
                            "https://pocketcode.local/v1", "gpt-5.4", "medium", true, true, false);
            e.key = OfflineCheck.DUMMY;
            e.work =
                    new Workspaces(
                            e.kit,
                            (cwd, env, args) -> {
                                throw new IOException("fatal: index.lock busy");
                            });
            e.s.ready = true;
            e.s.thread = "thread121";
            e.s.start("interrupted");
            List<String> wire = new ArrayList<>();
            e.rpc = new RpcPeer(wire::add, e::event, "fixture");
            e.busy = e.engineBusy = true;
            e.stop();
            assertEquals("turn/interrupt", new JSONObject(wire.get(0)).getString("method"));
            e.event(
                    null,
                    "turn/completed",
                    J.obj(
                            "threadId",
                            e.s.thread,
                            "turn",
                            J.obj("id", "interrupted", "status", "interrupted")));
            assertFalse(e.busy);
            e.send("继续", false);
            flush(e);
            assertTrue(e.s.transcript(), e.s.transcript().contains("index.lock busy"));
            assertEquals("turn/start", new JSONObject(wire.get(1)).getString("method"));
            assertTrue(e.engineBusy);
            e.rpc.accept(J.obj("id", "fixture-2", "result", J.obj("turn", J.obj("id", "turn-b"))));
            assertTrue(e.follow("追加"));
            flush(e);
            assertEquals("turn/steer", new JSONObject(wire.get(2)).getString("method"));
            e.rpc.accept(J.obj("id", "fixture-3", "result", J.obj("turnId", "turn-b")));
            e.settings.put("send_mode121", "queue");
            assertTrue(e.follow("第二条"));
            assertTrue(e.follow("第三条"));
            e.editDraft("未发送");
            e.flushDraft();
            e.event(
                    null,
                    "turn/completed",
                    J.obj(
                            "threadId",
                            e.s.thread,
                            "turn",
                            J.obj("id", "turn-b", "status", "completed")));
            flush(e);
            flush(e);
            assertTrue(wire.toString(), wire.get(3).contains("第二条"));
            assertTrue(e.foreground);
            assertEquals(1, e.s.outbox.size());
            assertEquals("未发送", e.draft);
            e.rpc.accept(J.obj("id", "fixture-4", "result", J.obj("turn", J.obj("id", "turn-c"))));
            e.event(
                    null,
                    "turn/completed",
                    J.obj(
                            "threadId",
                            e.s.thread,
                            "turn",
                            J.obj("id", "turn-c", "status", "completed")));
            flush(e);
            flush(e);
            assertTrue(wire.get(4).contains("第三条"));
            assertEquals(0, e.s.outbox.size());
            e.archive.submit(() -> {}).get(5, TimeUnit.SECONDS);
            assertEquals("未发送", HistoryStore.read(e.historyFile(e.local)).getString("draft"));
            e.rpc.accept(J.obj("id", "fixture-5", "result", J.obj("turn", J.obj("id", "turn-d"))));
            assertTrue(e.follow("暂停后保留"));
            e.stop();
            e.event(
                    null,
                    "turn/completed",
                    J.obj(
                            "threadId",
                            e.s.thread,
                            "turn",
                            J.obj("id", "turn-d", "status", "interrupted")));
            flush(e);
            assertTrue(e.s.outbox.paused);
            assertEquals(1, e.s.outbox.size());
            assertFalse(e.busy);
            assertFalse(e.foreground);
            e.revoke(e.s.outbox.items().get(0));
            assertEquals(0, e.s.outbox.size());
            System.out.println(
                    "interrupt, failed Git checkpoint, reuse, steer, FIFO, draft, stop and revoke"
                        + " PASS");
        } finally {
            sc.destroy();
        }
    }

    public static class Documents extends ContentProvider {
        File file;
        String label = "plain.dat";

        public boolean onCreate() {
            return true;
        }

        public String getType(Uri u) {
            return "application/octet-stream";
        }

        public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
        }

        public Cursor query(Uri u, String[] p, String w, String[] a, String o) {
            MatrixCursor c = new MatrixCursor(new String[] {OpenableColumns.DISPLAY_NAME});
            c.addRow(new Object[] {label});
            return c;
        }

        public Uri insert(Uri u, ContentValues v) {
            throw new UnsupportedOperationException();
        }

        public int update(Uri u, ContentValues v, String w, String[] a) {
            throw new UnsupportedOperationException();
        }

        public int delete(Uri u, String w, String[] a) {
            throw new UnsupportedOperationException();
        }
    }

    @Test
    @Config(sdk = 34)
    public void safAndShare() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        app.getApplicationInfo().nativeLibraryDir = app.getDir("native-libs", 0).getAbsolutePath();
        var sc = Robolectric.buildService(EngineService.class).create();
        SessionRunner e = sc.get().selected;
        try {
            e.project = "Files121";
            File project = e.kit.project(e.project);
            Uri uri = Uri.parse("content://test.documents/selected");
            Documents source =
                    Robolectric.buildContentProvider(Documents.class)
                            .create("test.documents")
                            .get();
            source.file = File.createTempFile("saf", ".dat", app.getCacheDir());
            byte[] data = {0, 1, 2, 3, -1};
            Files.write(source.file.toPath(), data);
            List<String> names = new ArrayList<>();
            e.importDocument(uri, names::add);
            flush(e);
            assertEquals(e.status, Collections.singletonList("plain.dat"), names);
            assertArrayEquals(data, Files.readAllBytes(new File(project, "plain.dat").toPath()));
            for (String name : new String[] {".env", "../escape", "duplicate/key"}) {
                source.label = name;
                e.importDocument(uri, names::add);
                flush(e);
                assertEquals(1, names.size());
                assertFalse(new File(project, name).exists());
            }
            source.label = "secret.txt";
            e.key = "mock-value";
            Files.write(source.file.toPath(), e.key.getBytes());
            e.importDocument(uri, names::add);
            flush(e);
            assertFalse(new File(project, source.label).exists());
            File artifact = new File(NativeKit.dir(new File(project, "out")), "page.html");
            Files.write(artifact.toPath(), data);
            File snap =
                    SingleFile.snapshot(
                            project, e.kit.temp, "out/page.html", Collections.emptySet());
            Intent send = OutputProvider.share(app, snap).getParcelableExtra(Intent.EXTRA_INTENT);
            assertEquals(Intent.ACTION_SEND, send.getAction());
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, send.getFlags());
            Uri grant = send.getParcelableExtra(Intent.EXTRA_STREAM);
            OutputProvider provider = new OutputProvider();
            assertEquals("text/html", provider.getType(grant));
            assertEquals(grant, send.getClipData().getItemAt(0).getUri());
            assertThrows(FileNotFoundException.class, () -> provider.openFile(grant, "rw"));
            assertNull(provider.getType(Uri.parse(grant + "/extra")));
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(601, TimeUnit.SECONDS);
            assertFalse(snap.exists());
            assertNull(provider.getType(grant));
            System.out.println(
                    "SAF stream, path and credential denial, read-only share and expiry PASS");
        } finally {
            sc.destroy();
        }
    }
}
