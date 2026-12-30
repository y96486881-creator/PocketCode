package dev.spike.codex;

import android.os.Build;
import android.view.*;

/** The shell consumes IME and cutout padding. The backdrop runs underneath both bars. */
final class SystemBars {
    static void apply(Window w, ThemeTokens t) {
        w.setStatusBarColor(t.systemBar);
        w.setNavigationBarColor(t.systemBar);
        if (Build.VERSION.SDK_INT >= 29) {
            w.setNavigationBarContrastEnforced(false);
            w.setStatusBarContrastEnforced(false);
        }
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
            w.getDecorView();
            WindowInsetsController ic = w.getInsetsController();
            int mask =
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            if (ic != null) ic.setSystemBarsAppearance(t.darkBarIcons ? mask : 0, mask);
        } else {
            int flags =
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            if (t.darkBarIcons)
                flags |=
                        View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                                | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            w.getDecorView().setSystemUiVisibility(flags);
        }
    }
}
