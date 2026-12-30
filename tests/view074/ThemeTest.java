package dev.spike.codex;

import static org.junit.Assert.*;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.graphics.drawable.VectorDrawable;
import android.os.*;
import android.view.*;
import android.widget.*;

import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.*;

import java.io.*;
import java.util.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, qualifiers = "w360dp-h780dp-xxhdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class ThemeTest {
    Application app;
    SessionRunner engine;
    MainActivity ui;

    @Before
    public void start() {
        app = RuntimeEnvironment.getApplication();
        app.getApplicationInfo().nativeLibraryDir = app.getDir("native-libs", 0).getAbsolutePath();
        Shadows.shadowOf(app)
                .denyPermissions(
                        Manifest.permission.WRITE_EXTERNAL_STORAGE,
                        Manifest.permission.READ_EXTERNAL_STORAGE);
        new LocalSettings(app).put("appearance", "light");
        engine = Robolectric.buildService(EngineService.class).create().get().selected;
        Shadows.shadowOf(app)
                .setComponentNameAndServiceForBindService(
                        new ComponentName(app, EngineService.class), engine.host.onBind(new Intent()));
        ui = Robolectric.buildActivity(MainActivity.class).setup().get();
        idle();
        assertSame(engine, ui.engine);
    }

    static void idle() {
        Shadows.shadowOf(Looper.getMainLooper())
                .idleFor(200, java.util.concurrent.TimeUnit.MILLISECONDS);
    }

    @After
    public void done() {
        if (engine != null) engine.host.onDestroy();
    }

    static void texts(View v, List<String> out) {
        if (v instanceof TextView) out.add(((TextView) v).getText().toString());
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); i++) texts(group.getChildAt(i), out);
        }
    }

    static List<String> labels(View root) {
        List<String> list = new ArrayList<>();
        texts(root, list);
        return list;
    }

    static BottomSheet latest() {
        return ((BottomSheet) ShadowDialog.getLatestDialog());
    }

    static TextView find(View v, String text) {
        if (v instanceof TextView && text.contentEquals(((TextView) v).getText()))
            return (TextView) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                TextView item = find(g.getChildAt(i), text);
                if (item != null) return item;
            }
        }
        return null;
    }

    @Test
    public void settingsGroups() {
        ui.settingsMenu();
        idle();
        View home = latest().getWindow().getDecorView();
        assertNull(find(home, "允许 Root 转接"));
        ((View) find(home, "运行环境与离线诊断").getParent().getParent()).performClick();
        idle();
        home = latest().getWindow().getDecorView();
        ((View) find(home, "高级设置").getParent().getParent()).performClick();
        idle();
        View root = latest().getWindow().getDecorView();
        for (GroupChecks.Group g : GroupChecks.Group.values()) {
            View header = (View) find(root, g.title).getParent().getParent();
            header.performClick();
            idle();
            assertEquals(1, Collections.frequency(labels(root), "一键检测本组"));
            assertEquals(g.title + " · 一键检测本组", find(root, "一键检测本组").getContentDescription());
            TextView help = find(root, "使用方式");
            assertNotNull(help);
            ViewGroup details = (ViewGroup) help.getParent();
            assertEquals(View.GONE, details.getVisibility());
            ((ViewGroup) details.getParent()).getChildAt(0).performClick();
            assertEquals(View.VISIBLE, details.getVisibility());
            assertNotNull(find(details, "适用场景"));
            assertNotNull(find(details, "注意事项"));
            if (g == GroupChecks.Group.SECURITY) {
                assertTrue(labels(root).toString().contains("NoNewPrivs"));
                Switch toggle = (Switch) find(root, "允许 Root 转接");
                assertFalse(toggle.isChecked());
                toggle.performClick();
                idle();
                assertFalse(engine.allowTermuxSu());
                latest().getButton(-2).performClick();
                idle();
                assertFalse(toggle.isChecked());
                assertFalse(engine.allowTermuxSu());
                toggle.performClick();
                idle();
                assertFalse(engine.allowTermuxSu());
                latest().getButton(-1).performClick();
                idle();
                assertTrue(toggle.isChecked());
                assertTrue(engine.allowTermuxSu());
                toggle.performClick();
                idle();
                assertFalse(engine.allowTermuxSu());
            }
            if (g == GroupChecks.Group.EXTENSIONS) {
                assertNotNull(find(root, "暂不支持"));
                assertNotNull(find(root, "实时语音"));
            }
        }
    }

    @Test
    public void permissionsAreLocalAndRefresh() throws Exception {
        new SettingsSheet(ui).open(GroupChecks.Group.SECURITY);
        idle();
        View root = latest().getWindow().getDecorView();
        View fileRow = (View) find(root, "公共文件").getParent();
        assertNotNull(find(fileRow, "未授权"));
        assertNull(find(root, "任务通知"));
        assertNotNull(find(root, "管理安装来源"));
        GroupChecks.Local checks = GroupChecks.local(engine);
        int[] requests = {0};
        SecurityManager prior = System.getSecurityManager();
        try {
            System.setSecurityManager(
                    new SecurityManager() {
                        public void checkPermission(java.security.Permission permission) {}

                        public void checkConnect(String host, int port) {
                            requests[0]++;
                            throw new AssertionError("network");
                        }

                        public void checkListen(int port) {
                            requests[0]++;
                            throw new AssertionError("listener");
                        }
                    });
            GroupChecks.Plan security =
                    GroupChecks.inspect(GroupChecks.Group.SECURITY, checks, null, null);
            assertEquals(security.text, GroupChecks.Status.LOCAL, security.status);
            assertTrue(security.text, security.text.contains("文件权限 · 未授权"));
            assertTrue(security.text.contains("NoNewPrivs"));
            assertTrue(security.text.contains("安装来源"));
            assertTrue(security.tests.isEmpty());
            GroupChecks.Plan workspace =
                    GroupChecks.inspect(GroupChecks.Group.WORKSPACE, checks, null, null);
            assertEquals(workspace.text, GroupChecks.Status.LOCAL, workspace.status);
            assertTrue(workspace.tests.isEmpty());
        } finally {
            System.setSecurityManager(prior);
        }
        assertEquals(0, requests[0]);
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE);
        java.lang.reflect.Method focus =
                ViewTreeObserver.class.getDeclaredMethod(
                        "dispatchOnWindowFocusChange", boolean.class);
        focus.setAccessible(true);
        focus.invoke(root.getViewTreeObserver(), true);
        assertNotNull(find(fileRow, "已授权"));
        System.out.println(
                "PASS security + workspace with denied connect/listen, refreshed file permission after focus");
    }

    @Test
    public void screens() {
        assertSame(ThemeTokens.LIGHT, ui.tokens);
        assertTrue(labels(ui.getWindow().getDecorView()).contains("30 秒上手"));
        int total = 0;
        for (java.lang.reflect.Field f : R.drawable.class.getDeclaredFields())
            try {
                assertTrue(ui.getDrawable(f.getInt(null)) instanceof VectorDrawable);
                total++;
            } catch (Exception ex) {
                throw new AssertionError(ex);
            }
        assertTrue(total >= 16);
        assertEquals("允许修改项目", UiOptions.scope(ui, "workspace-write"));
        assertEquals("必要时询问", UiOptions.approval(ui, "on-request"));
        ui.settingsMenu();
        idle();
        List<String> groups = labels(latest().getWindow().getDecorView());
        assertTrue(
                groups.toString(),
                groups.containsAll(
                        Arrays.asList("连接与模型", "工作区与权限", "外观与交互", "维护与诊断")));
        latest().dismiss();
        new SettingsSheet(ui).guide();
        idle();
        assertTrue(labels(latest().getWindow().getDecorView()).toString().contains("普通中转站建议关闭"));
        latest().dismiss();
        new SettingsSheet(ui).storage();
        idle();
        assertTrue(labels(latest().getWindow().getDecorView()).contains("开启所有文件访问权限"));
        latest().dismiss();
        ui.editProviderAt(null, 1);
        idle();
        String form = labels(latest().getWindow().getDecorView()).toString();
        assertTrue(
                form,
                form.contains("实时搜索")
                        && form.contains("自动压缩阈值")
                        && form.contains("什么时候问我")
                        && form.contains("思考深度"));
        for (String forbidden :
                new String[] {
                    "on-request",
                    "sandbox_mode",
                    "workspace-write",
                    "approval_policy",
                    "Build",
                    "Plan",
                    "effort"
                }) assertFalse(form.contains(forbidden));
        System.out.println(
                "PASS light launch, native vector inflation x"
                        + total
                        + ", 4 settings cards, quick guide, permission action, translated provider"
                        + " form");
    }

    @Test
    public void providerRoots() throws Exception {
        Profile p =
                new Profile(
                        "https://" + WorkspaceFiles.HOST + "/v1",
                        "model",
                        "medium",
                        true,
                        true,
                        false);
        String token = UUID.randomUUID().toString();
        engine.saveProvider(null, "测试/目录", p, token, false, true);
        assertFalse(engine.kit.shared());
        File original = engine.kit.project("同名项目");
        NativeKit.write(new File(original, "only-private"), "local");
        String a = engine.activeProvider().id;
        String scope = engine.scope;
        ShadowEnvironment.setExternalStorageState(Environment.MEDIA_MOUNTED);
        Shadows.shadowOf(app)
                .grantPermissions(
                        Manifest.permission.WRITE_EXTERNAL_STORAGE,
                        Manifest.permission.READ_EXTERNAL_STORAGE);
        engine.refreshStorage();
        idle();
        assertFalse(engine.kit.shared());
        engine.chooseStorage(WorkspaceBinding.PUBLIC);
        assertTrue(engine.kit.shared());
        File first = engine.kit.project("同名项目");
        assertFalse(new File(first, "only-private").exists());
        assertFalse(first.equals(original));
        NativeKit.write(new File(first, "shared"), "content");
        engine.saveProvider(a, "改名", p, token, false, true);
        assertEquals(first, engine.kit.project("同名项目"));
        engine.saveProvider(null, "测试:目录", p, token, false, true);
        assertNotEquals(scope, engine.scope);
        assertNotEquals(first, engine.kit.project("同名项目"));
        assertTrue(engine.switchProvider(a));
        assertEquals(first, engine.kit.project("同名项目"));
        engine.busy = true;
        Shadows.shadowOf(app).denyPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE);
        engine.refreshStorage();
        assertTrue(engine.kit.shared());
        engine.busy = false;
        engine.change();
        idle();
        assertFalse(engine.kit.shared());
        assertEquals(original, engine.kit.project("同名项目"));
        assertTrue(new File(first, "shared").isFile());
        assertTrue(new File(original, "only-private").isFile());
        assertFalse(engine.settings.text("profiles_v1", "").contains(token));
        System.out.println(
                "PASS grant, same project across providers, rename, busy deferred revoke, untouched"
                        + " private/public files, no serialized token");
    }

    @Test
    public void importedAndCorruptSkin() {
        LocalSettings prefs = new LocalSettings(app);
        prefs.put("appearance", "custom");
        prefs.put("skin", "{\"base\":\"dark\",\"radius\":23,\"accent\":\"#92F9DB\"}");
        MainActivity dark = Robolectric.buildActivity(MainActivity.class).setup().get();
        idle();
        assertTrue(dark.tokens.dark);
        assertEquals(23, dark.tokens.radiusCard);
        assertEquals(0xff92f9db, dark.tokens.ACCENT);
        assertEquals(dark.tokens.TEXT, dark.previewHeading("预览").getCurrentTextColor());
        assertEquals(
                dark.tokens.CARD,
                ((android.graphics.drawable.ColorDrawable)
                                dark.previewHeading("预览").getBackground())
                        .getColor());
        prefs.put("skin", "{\"base\":\"light\",\"text\":\"#FFFFFF\"}");
        MainActivity bad = Robolectric.buildActivity(MainActivity.class).setup().get();
        idle();
        assertSame(bad.systemDark() ? ThemeTokens.DARK : ThemeTokens.LIGHT, bad.tokens);
        System.out.println(
                "PASS persisted custom JSON, themed preview heading, unsafe palette fallback at launch");
    }

    @Test
    public void legacyHistoryAndFolder() throws Exception {
        engine.host.onDestroy();
        LocalSettings prefs = new LocalSettings(app);
        NativeKit old = new NativeKit(app);
        File folder = old.project("旧版项目");
        NativeKit.write(new File(folder, "memo"), "only here");
        ProviderStore providers = new ProviderStore();
        Profile profile =
                new Profile(
                        "https://" + WorkspaceFiles.HOST + "/v1",
                        "model",
                        "low",
                        true,
                        true,
                        false);
        ProviderStore.Entry active = providers.upsert(null, "原先的服务商", profile, true);
        org.json.JSONObject raw = new org.json.JSONObject(providers.toJson());
        raw.put("version", 1);
        org.json.JSONObject item = raw.getJSONArray("entries").getJSONObject(0);
        item.remove("directory");
        item.remove("bound");
        prefs.remove("storage_version");
        prefs.put("profiles_v1", raw.toString());
        prefs.put("project", "旧版项目");
        String id = ProviderStore.uid();
        prefs.put("last", id);
        SessionState previous = new SessionState();
        previous.rows.put("answer", new SessionState.Row("回复", "保留的回复"));
        HistoryStore.persist(
                old.history, PhoneEvents.save(previous, id, active.scope, "旧版项目", "旧会话", false));
        engine = Robolectric.buildService(EngineService.class).create().get().selected;
        for (int i = 0; engine.s.resuming && i < 80; i++) {
            Thread.sleep(10);
            idle();
        }
        assertEquals(id, engine.local);
        assertTrue(engine.hasLegacy());
        assertEquals("保留的回复", engine.s.rows.get("answer").value);
        assertEquals(folder, engine.kit.project(engine.project));
        assertEquals("only here", NativeKit.readFile(new File(folder, "memo"), 32));
        assertTrue(engine.settings.text("profiles_v1", "").contains("directory"));
        System.out.println(
                "PASS v1 provider + private history and project restored at original path with directory upgrade");
    }
}
