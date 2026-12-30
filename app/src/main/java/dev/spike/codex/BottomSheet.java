package dev.spike.codex;

import android.app.Dialog;
import android.content.DialogInterface;
import android.graphics.drawable.ColorDrawable;
import android.view.*;
import android.widget.*;
import java.util.List;
import java.util.function.IntConsumer;

/** The handle, heading and actions stay reachable while only the middle pane resizes. */
final class BottomSheet extends Dialog {
    final MainActivity ui;
    final ThemeTokens t;
    final LinearLayout body, fixed;
    final ScrollView scroll;
    final TextView exit;
    private final LinearLayout pane, heading, footer;
    private final TextView[] buttons = new TextView[3];
    private boolean cancellable = true;

    BottomSheet(MainActivity ui, String title) {
        this(ui, title, "完成", false);
    }

    BottomSheet(MainActivity ui, String title, String close, boolean emergency) {
        this(ui, title, close, emergency, false);
    }

    static BottomSheet directory(MainActivity ui, String title) {
        return new BottomSheet(ui, title, "完成", false, true);
    }

    private BottomSheet(MainActivity ui, String title, String close, boolean emergency, boolean directory) {
        super(ui);
        this.ui = ui;
        t = ui.tokens;
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setCanceledOnTouchOutside(true);
        LinearLayout shell = new LinearLayout(ui) {
            @Override protected void onMeasure(int width, int height) {
                int cap = Math.round(ui.getResources().getDisplayMetrics().heightPixels * (directory ? .96f : .90f));
                if (MeasureSpec.getMode(height) != MeasureSpec.UNSPECIFIED)
                    cap = Math.min(cap, MeasureSpec.getSize(height));
                super.onMeasure(width, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST));
            }
        };
        shell.setOrientation(LinearLayout.VERTICAL);
        ui.pad(shell, t.gutter, directory ? t.small : t.gap);
        LinearLayout grip = ui.col();
        ui.handle(grip);
        shell.addView(grip);
        LinearLayout header = ui.row();
        heading = ui.row();
        ui.weight(header, heading);
        title(title, 0);
        exit = ui.chip(close, 14, emergency ? t.BG : t.ACCENT,
                emergency ? t.RED : t.ACCENTBG, this::dismiss);
        header.addView(exit);
        shell.addView(header);
        ui.spacer(shell, directory ? t.small : t.inset);

        fixed = ui.col();
        shell.addView(fixed);
        pane = ui.col();
        scroll = new ScrollView(ui);
        scroll.setVerticalScrollBarEnabled(false);
        body = ui.col();
        scroll.addView(body);
        content(scroll, false);
        shell.addView(pane, new LinearLayout.LayoutParams(-1, -2, 1f));
        footer = ui.row();
        footer.setVisibility(View.GONE);
        shell.addView(footer);
        setContentView(shell);
        Window w = getWindow();
        w.setGravity(Gravity.BOTTOM);
        w.setBackgroundDrawable(new ColorDrawable(0));
        w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        grip.setMinimumHeight(ui.dp(directory ? 16 : 22));
        PaperMotion.sheet(this, shell, grip);
    }

    void title(String name, int icon) {
        TextView label = ui.label(name, 20, t.TEXT, true);
        label.setMaxLines(2);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        if (icon != 0) ui.decorate(label, icon, t.ACCENT, 20);
        customTitle(label);
    }

    void customTitle(View view) {
        heading.removeAllViews();
        ui.weight(heading, view);
        heading.addView(new View(ui), ui.lp(t.gap, 1));
    }

    @Override public void show() {
        super.show();
        PaperMotion.width(this);
    }

    @Override public void setCancelable(boolean enabled) {
        super.setCancelable(enabled);
        cancellable = enabled;
        if (exit != null) exit.setVisibility(enabled ? View.VISIBLE : View.GONE);
    }

    boolean canDrag() { return cancellable; }

    // Keep a supplied scroll host intact. Provider fields and diff paging scroll it directly.
    void content(View view, boolean fill) {
        pane.removeAllViews();
        pane.addView(view, new LinearLayout.LayoutParams(-1, fill ? -1 : -2));
    }

    void setView(View view) {
        if (view instanceof ScrollView || view instanceof ListView) {
            content(view, false);
        } else {
            if (body.getChildCount() > 0) ui.spacer(body, t.gap);
            body.addView(view);
        }
        if (!"sections".equals(view.getTag())) PaperMotion.card(ui, view);
    }

    void message(String text) {
        TextView msg = ui.label(text, 15, t.TEXT, false);
        ui.pad(msg, t.gutter, t.inset);
        setView(msg);
    }

    TextView getButton(int id) { return buttons[-id - 1]; }

    void setButton(int id, String name, DialogInterface.OnClickListener listener) {
        boolean primary = id == BUTTON_POSITIVE;
        boolean danger = name.startsWith("删除") || name.startsWith("清空")
                || name.contains("停止") || name.equals("拒绝") || name.startsWith("永久");
        TextView button = ui.chip(name, 14, primary ? t.BG : danger ? t.RED : t.TEXT,
                primary ? (danger ? t.RED : t.ACCENT) : t.CARD, () -> {
                    dismiss();
                    if (listener != null) listener.onClick(this, id);
                });
        button.setMinHeight(ui.dp(46));
        if (name.equals("累计与工具") || name.equals("精简对话")) {
            button.setSingleLine(true);
            button.setMinHeight(ui.dp(44));
            button.setTextSize(13);
            ui.pad(button,4,5);
        }
        buttons[-id-1] = button;
        footer.removeAllViews();
        footer.setVisibility(View.VISIBLE);
        ui.pad(footer, 0, t.gap);
        // A third, auxiliary command (e.g. inspect changes) stays with the content.
        if (buttons[0] != null && buttons[1] != null && buttons[2] != null) {
            pane.addView(buttons[2], 0);
        }
        for (int index : new int[]{1, 2, 0}) {
            TextView item = buttons[index];
            if (item == null || item.getParent() != null) continue;
            if (footer.getChildCount() > 0) footer.addView(new View(ui), ui.lp(t.gap, 1));
            ui.weight(footer, item);
        }
    }

    TextView action(String name, int color, Runnable task) {
        if (color != t.CARD && buttons[0] == null) {
            setButton(BUTTON_POSITIVE, name, (d, i) -> { if (ui.live()) task.run(); });
            TextView b = buttons[0];
            b.setBackground(ui.shape(t.ink(color), t.radiusSmall, 0));
            return b;
        }
        ui.spacer(body, t.gap);
        TextView button = ui.chip(name, 15, color == t.CARD ? t.TEXT : t.BG, color, () -> {
            dismiss();
            if (ui.live()) task.run();
        });
        button.setMinHeight(ui.dp(46));
        body.addView(button);
        return button;
    }

    static void confirm(MainActivity ui, String title, String message, String label, boolean danger, Runnable yes) {
        BottomSheet sheet = new BottomSheet(ui, title, "关闭", false);
        sheet.message(message);
        sheet.setButton(BUTTON_NEGATIVE, "取消", null);
        sheet.action(label, danger ? ui.tokens.RED : ui.tokens.ACCENT, yes);
        sheet.show();
    }

    static void choose(MainActivity ui, String title, List<String> names, IntConsumer pick) {
        new PocketDialog(ui, 0).setTitle(title).setItems(names.toArray(new String[0]),
                (d, i) -> pick.accept(i)).show();
    }
}
