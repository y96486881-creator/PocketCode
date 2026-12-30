package dev.spike.codex;

import static org.junit.Assert.*;

import android.app.*;
import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.view.*;
import android.widget.*;

import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.*;

import java.io.*;
import java.lang.reflect.Method;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w360dp-h760dp-xxhdpi")
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class ExperienceTest {
    static void idle(long ms) {
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS);
    }

    static TextView find(View v, String text) {
        if (v instanceof TextView && ((TextView) v).getText().toString().contains(text))
            return (TextView) v;
        if (v instanceof ViewGroup)
            for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
                TextView t = find(((ViewGroup) v).getChildAt(i), text);
                if (t != null) return t;
            }
        return null;
    }

    @Test
    public void cardAndService() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        app.getApplicationInfo().nativeLibraryDir = app.getDir("lib", 0).getAbsolutePath();
        var sc = Robolectric.buildService(EngineService.class).create();
        SessionRunner e = sc.get().selected;
        Shadows.shadowOf(app)
                .setComponentNameAndServiceForBindService(
                        new ComponentName(e, EngineService.class), e.host.onBind(new Intent()));
        var ac = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity ui = ac.get();
        idle(150);
        try {
            Profile cfg =
                    new Profile(
                                    "https://pocketcode.local/v1",
                                    "gpt-5.4",
                                    "medium",
                                    true,
                                    false,
                                    false)
                            .features(true, true);
            e.saveProvider(null, "Fixture", cfg, OfflineCheck.DUMMY, false, true);
            e.autoHealth(false);
            idle(160);
            assertEquals(WorkspaceBinding.PRIVATE, e.kit.storage);
            e.s.thread = "thread130";
            e.s.ready = true;
            List<String> wire = new ArrayList<>();
            e.rpc = new RpcPeer(wire::add, e::event, "test");
            Method begin =
                    SessionRunner.class.getDeclaredMethod("begin", String.class, boolean.class);
            begin.setAccessible(true);
            assertEquals(true, begin.invoke(e, "运行", true));
            e.s.start("turn130");
            e.s.active = true;
            assertTrue(e.host.awake());
            assertTrue(ui.allow(Operation.BROWSE));
            assertTrue(ui.allow(Operation.EXPORT));
            assertFalse(ui.allow(Operation.REVERT));
            ui.insertReference("草稿");
            assertTrue(e.setEffort("high"));
            assertEquals("medium", e.profile.effort);
            assertEquals("high", e.preferences().effort);
            JSONObject q =
                    J.obj(
                            "id",
                            "theme",
                            "header",
                            "外观",
                            "question",
                            "选哪个？",
                            "isOther",
                            true,
                            "options",
                            J.arr(
                                    J.obj("label", "黑色", "description", "深色界面"),
                                    J.obj("label", "白色", "description", "浅色界面")));
            e.event(
                    0,
                    UserQuestion.METHOD,
                    J.obj(
                            "threadId",
                            e.s.thread,
                            "turnId",
                            e.s.turn,
                            "itemId",
                            "it",
                            "questions",
                            J.arr(q),
                            "isBlocking",
                            false));
            idle(160);
            LinearLayout entry = (LinearLayout) WorkbenchTest.get(ui, "quickBar");
            BottomSheet popup=((BottomSheet) ShadowDialog.getLatestDialog());
            assertTrue(popup.isShowing());
            popup.exit.performClick();
            idle(120);
            assertFalse(popup.isShowing());
            find(entry,"查看问题").performClick();
            View card=((BottomSheet) ShadowDialog.getLatestDialog()).getWindow().getDecorView();
            assertNotNull(find(card, "选哪个"));
            find(card, "深色界面").performClick();
            find(card, "多选").performClick();
            find(card, "浅色界面").performClick();
            find(card, "确定发送").performClick();
            find(card, "确定发送").performClick();
            assertEquals(1, wire.size());
            assertEquals(
                    2,
                    new JSONObject(wire.get(0))
                            .getJSONObject("result")
                            .getJSONObject("answers")
                            .getJSONObject("theme")
                            .getJSONArray("answers")
                            .length());
            assertTrue(e.engineBusy);
            assertTrue(e.draft.contains("草稿"));
            e.event(null, "serverRequest/resolved", J.obj("threadId", e.s.thread, "requestId", 0));
            idle(160);
            assertEquals(0, entry.getChildCount());
            e.autoHealth(true);
            e.health(true);
            assertEquals("thread/turns/list", new JSONObject(wire.get(1)).getString("method"));
            JSONObject last =
                    J.obj(
                            "id",
                            "turn130",
                            "status",
                            "completed",
                            "items",
                            J.arr(
                                    J.obj(
                                            "type",
                                            "agentMessage",
                                            "text",
                                            "请选择：\n1. 明亮\n2. 暗色",
                                            "id",
                                            "ans")));
            for (int i = 1; i <= 2; i++)
                e.rpc.accept(
                        J.obj(
                                "id",
                                new JSONObject(wire.get(i)).get("id"),
                                "result",
                                J.obj("data", J.arr(last))));
            idle(180);
            assertFalse(e.busy);
            assertFalse(e.host.awake());
            assertEquals("high", e.profile.effort);
            EditText input = (EditText) WorkbenchTest.get(ui, "input");
            input.setText("");
            TextView pick = find(((BottomSheet) ShadowDialog.getLatestDialog()).getWindow().getDecorView(), "明亮");
            assertNotNull(pick);
            pick.performClick();
            assertTrue(pick.isSelected());
            assertEquals("", input.getText().toString().trim());
            assertEquals(3, wire.size());
            System.out.println(
                    "PASS card, double tap, draft, staged settings, foreground sync and lease"
                        + " release");
        } finally {
            ac.destroy();
            sc.destroy();
        }
    }

    @Test
    @Config(sdk = 26)
    public void renewalAndStop() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        app.getApplicationInfo().nativeLibraryDir = app.getDir("lib", 0).getAbsolutePath();
        var sc = Robolectric.buildService(EngineService.class).create();
        SessionRunner e = sc.get().selected;
        try {
            e.autoHealth(false);
            Method begin =
                    SessionRunner.class.getDeclaredMethod("begin", String.class, boolean.class);
            begin.setAccessible(true);
            assertEquals(true, begin.invoke(e, "任务", true));
            for (int i = 0; i < 6; i++) {
                idle(91000);
                assertTrue(e.host.awake());
            }
            e.stop();
            idle(181000);
            assertFalse(e.host.awake());
            assertFalse(e.busy);
            System.out.println("PASS API 26 sleep clock >9 min, stop and stale renewal");
        } finally {
            sc.destroy();
        }
    }

    public static class Media extends ContentProvider {
        File file;
        boolean pending, removed, bad;
        String path;

        public boolean onCreate() {
            return true;
        }

        public String getType(Uri u) {
            return "application/zip";
        }

        public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
            return ParcelFileDescriptor.open(
                    file,
                    ParcelFileDescriptor.MODE_WRITE_ONLY | ParcelFileDescriptor.MODE_TRUNCATE);
        }

        public Cursor query(Uri uri, String[] columns, String w, String[] a, String o) {
            MatrixCursor c = new MatrixCursor(columns);
            c.addRow(new Object[] {"app (1).zip", bad ? "Download/else/" : path});
            return c;
        }

        public Uri insert(Uri uri, ContentValues v) {
            assertEquals(MediaStore.Downloads.EXTERNAL_CONTENT_URI, uri);
            path = v.getAsString("relative_path");
            pending = v.getAsInteger("is_pending") == 1;
            assertTrue(pending);
            return Uri.withAppendedPath(uri, "35");
        }

        public int update(Uri uri, ContentValues v, String w, String[] a) {
            assertTrue(pending);
            pending = v.getAsInteger("is_pending") == 1;
            return 1;
        }

        public int delete(Uri uri, String w, String[] a) {
            removed = true;
            return 1;
        }
    }

    @Test
    @Config(sdk = {29, 36})
    public void scopedExport() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        Media m = Robolectric.buildContentProvider(Media.class).create("media").get();
        File root = Files.createTempDirectory("downloads130").toFile().getCanonicalFile();
        try {
            m.file = new File(root, "exported");
            NativeKit.write(m.file, "old");
            NativeKit.write(new File(root, "app.zip"), "done");
            Downloads.Saved receipt =
                    Downloads.publish(app, root, root, "app.zip", Collections.emptySet());
            assertEquals("Download/PocketCode/", m.path);
            assertEquals("/sdcard/" + m.path + "app (1).zip", receipt.path);
            assertEquals("done", NativeKit.readFile(m.file, 8));
            assertFalse(m.pending);
            assertFalse(m.removed);
            assertEquals(Intent.ACTION_CHOOSER, receipt.action(false).getAction());
            assertEquals(Intent.ACTION_VIEW, receipt.action(true).getAction());
            m.bad = true;
            try {
                Downloads.publish(app, root, root, "app.zip", Collections.emptySet());
                fail();
            } catch (IOException ex) {
                assertTrue(m.removed);
            }
            assertEquals(2, root.list().length);
            System.out.println(
                    "PASS API "
                            + Build.VERSION.SDK_INT
                            + " scoped Downloads publish, renamed output and rollback");
        } finally {
            Workspaces.purgeStage(root);
        }
    }
}
