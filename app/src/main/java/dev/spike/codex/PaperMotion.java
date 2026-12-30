package dev.spike.codex;

import android.animation.*;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.view.animation.*;
import android.widget.LinearLayout;

/** Short state animations respect the system animator scale and never delay a callback. */
final class PaperMotion {
    private PaperMotion() {}

    static void press(View v) {
        StateListAnimator states = new StateListAnimator();
        states.addState(new int[]{android.R.attr.state_pressed, android.R.attr.state_enabled},
                scale(v, .97f, 85, new DecelerateInterpolator()));
        states.addState(new int[]{}, scale(v, 1f, 210, new OvershootInterpolator(.85f)));
        v.setStateListAnimator(states);
    }

    private static Animator scale(View v, float value, int ms, Interpolator curve) {
        ObjectAnimator a = ObjectAnimator.ofPropertyValuesHolder(v,
                PropertyValuesHolder.ofFloat(View.SCALE_X, value),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, value));
        a.setDuration(ms);
        a.setInterpolator(curve);
        return a;
    }

    static void width(BottomSheet sheet) {
        MainActivity ui = sheet.ui;
        int width = ui.getResources().getDisplayMetrics().widthPixels;
        sheet.getWindow().setLayout(width > ui.dp(620) ? ui.dp(620) : -1, -2);
    }

    static void card(MainActivity ui, View view) {
        if (view.getBackground() == null) {
            ThemeTokens t = ui.tokens;
            view.setBackground(ui.shape(t.CARD, t.radiusCard, t.LINE));
        }
    }

    static void sheet(BottomSheet sheet, LinearLayout shell, LinearLayout handle) {
        MainActivity ui = sheet.ui;
        float r = ui.dp(sheet.t.radiusSheet);
        GradientDrawable paper = ui.shape(sheet.t.BG, 0, 0);
        paper.setCornerRadii(new float[]{r,r,r,r,0,0,0,0});
        shell.setBackground(paper);
        Window w = sheet.getWindow();
        w.setWindowAnimations(R.style.PaperMotion);
        w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        float dim = sheet.t.dark ? .60f : .32f;
        w.setDimAmount(dim);
        handle.setGravity(Gravity.CENTER);
        handle.setOnTouchListener(new View.OnTouchListener() {
            float start;
            @Override public boolean onTouch(View grip, MotionEvent e) {
                if (!sheet.canDrag()) return false;
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        shell.animate().cancel();
                        start = e.getRawY() - shell.getTranslationY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float distance = Math.max(0, e.getRawY() - start);
                        shell.setTranslationY(distance);
                        w.setDimAmount(dim * Math.max(0, 1 - distance / Math.max(1, shell.getHeight())));
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (shell.getTranslationY() > Math.min(ui.dp(88), shell.getHeight() * .24f)) {
                            sheet.cancel();
                            return true;
                        }
                        // A short drag springs back just like an interrupted gesture.
                    case MotionEvent.ACTION_CANCEL:
                        w.setDimAmount(dim);
                        shell.animate().translationY(0).setDuration(230)
                                .setInterpolator(new DecelerateInterpolator(2f)).start();
                        return true;
                    default: return true;
                }
            }
        });
    }
}
