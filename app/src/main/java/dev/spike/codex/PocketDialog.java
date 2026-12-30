package dev.spike.codex;

import android.view.View;
import static android.content.DialogInterface.*;

/** Configure a sheet before showing it. Validation may replace any action listener. */
final class PocketDialog {
    private final BottomSheet sheet;
    private final int symbol;

    PocketDialog(MainActivity ui, int icon) {
        symbol = icon;
        sheet = new BottomSheet(ui, "提示", "关闭", false);
    }

    PocketDialog setTitle(String title) {
        sheet.title(title, symbol);
        return this;
    }

    PocketDialog setCustomTitle(View view) {
        sheet.customTitle(view);
        return this;
    }

    PocketDialog setView(View view) {
        sheet.setView(view);
        return this;
    }

    PocketDialog setMessage(String message) {
        sheet.message(message);
        return this;
    }

    PocketDialog setCancelable(boolean enabled) {
        sheet.setCancelable(enabled);
        return this;
    }

    PocketDialog setPositiveButton(String label, OnClickListener listener) {
        sheet.setButton(BUTTON_POSITIVE, label, listener);
        return this;
    }

    PocketDialog setNegativeButton(String label, OnClickListener listener) {
        if (listener == null && ("关闭".equals(label) || "完成".equals(label) || "返回".equals(label)))
            sheet.exit.setText("完成".equals(label) ? label : "关闭");
        else sheet.setButton(BUTTON_NEGATIVE, label, listener);
        return this;
    }

    PocketDialog setNeutralButton(String label, OnClickListener listener) {
        if (listener == null && "收起".equals(label)) sheet.exit.setText("收起");
        else sheet.setButton(BUTTON_NEUTRAL, label, listener);
        return this;
    }

    PocketDialog setItems(String[] items, OnClickListener select) {
        return setView(new SheetChoices(sheet, items, select, null, null));
    }

    PocketDialog setMultiChoiceItems(String[] items, boolean[] state, OnMultiChoiceClickListener select) {
        return setView(new SheetChoices(sheet, items, null, state, select));
    }

    BottomSheet create() { return sheet; }

    BottomSheet show() {
        sheet.show();
        return sheet;
    }
}
