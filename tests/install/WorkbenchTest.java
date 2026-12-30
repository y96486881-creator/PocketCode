package dev.spike.codex;

import static org.junit.Assert.*;

import android.app.*;
import android.content.*;
import android.os.*;
import android.view.*;
import android.widget.*;

import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.*;

import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;

@RunWith(RobolectricTestRunner.class)
@Config(
        sdk = {34, 35, 36},
        qualifiers = "w393dp-h830dp-xxhdpi")
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class WorkbenchTest {
    static Object get(Object target, String key) throws Exception {
        Field f = target.getClass().getDeclaredField(key);
        f.setAccessible(true);
        return f.get(target);
    }

    @Test
    public void controls() throws Exception {
        RuntimeEnvironment.getApplication().getApplicationInfo().nativeLibraryDir =
                RuntimeEnvironment.getApplication().getDir("lib", 0).getAbsolutePath();
        var sc = Robolectric.buildService(EngineService.class).create();
        SessionRunner engine = sc.get().selected;
        Shadows.shadowOf(RuntimeEnvironment.getApplication())
                .setComponentNameAndServiceForBindService(
                        new ComponentName(engine, EngineService.class),
                        engine.host.onBind(new Intent()));
        var ac = Robolectric.buildActivity(MainActivity.class).create();
        MainActivity ui = ac.get();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertSame(engine, ui.engine);
        LinearLayout shortcuts = (LinearLayout) get(ui, "shortcuts");
        assertTrue(shortcuts.getChildCount() >= 5);
        shortcuts.getChildAt(1).performClick();
        EditText ed = (EditText) get(ui, "input");
        assertTrue(ed.getText().toString().contains("先出方案"));
        ui.editChips();
        BottomSheet d = ((BottomSheet) ShadowDialog.getLatestDialog());
        assertTrue(d.isShowing());
        d.dismiss();
        ui.mcpManager();
        d = ((BottomSheet) ShadowDialog.getLatestDialog());
        assertTrue(d.isShowing());
        d.getButton(-1).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        d = ((BottomSheet) ShadowDialog.getLatestDialog());
        assertTrue(d.isShowing());
        assertEquals("校验", d.getButton(-3).getText().toString());
        d.dismiss();
        Notification n = engine.notification(false);
        assertTrue(n.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE));
        assertTrue((n.flags & Notification.FLAG_ONGOING_EVENT) != 0);
        Intent open = Shadows.shadowOf(engine.notification(true).contentIntent).getSavedIntent();
        assertEquals(engine.local, open.getStringExtra("local"));
        assertTrue(open.getBooleanExtra("approval", false));
        assertEquals(engine.scope, open.getStringExtra("scope"));
        assertTrue(engine.isNotice(open));
        assertFalse(engine.isNotice(new Intent()));
        ac.destroy();
        sc.destroy();
        System.out.println(
                "SDK "
                        + Build.VERSION.SDK_INT
                        + " composer, shortcut settings, MCP dialog, progress and approval intent"
                        + " PASS");
    }
}
