package dev.spike.codex;

import android.graphics.Typeface;
import android.widget.TextView;
import android.view.Gravity;
import android.util.TypedValue;

/** Measure actual shaped text, preserving indivisible fields and a two-line height budget. */
final class MeterBadge extends TextView {
    private String value = "用量", measured = "";
    private int lastWidth;
    private final MainActivity ui;

    MeterBadge(MainActivity ui, Runnable open) {
        super(ui);
        this.ui = ui;
        setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        setFontFeatureSettings("tnum");
        setIncludeFontPadding(false);
        setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        setHorizontallyScrolling(true);
        setMaxLines(2);
        setMinHeight(ui.dp(40));
        setLineSpacing(ui.dp(2),1f);
        setTooltipText("查看用量和精简对话");
        setOnClickListener(v -> open.run());
        ui.pad(this,6,3);
        ui.ripple(this,ui.tokens.radiusSmall);
    }

    void bind(String next) {
        if (next.equals(value) && getText().length() > 0) return;
        value = next;
        setContentDescription(next);
        requestLayout();
        invalidate();
    }

    @Override protected void onMeasure(int w, int h) {
        int width = Math.max(1,MeasureSpec.getSize(w)-getPaddingLeft()-getPaddingRight()-2);
        if (width != lastWidth || !measured.equals(value)) {
            lastWidth=width;
            measured=value;
            setTextScaleX(1f);
            String lines = value;
            float widest = 0;
            for (float sp : new float[]{12,11.5f,11,10.5f,10}) {
                setTextSize(TypedValue.COMPLEX_UNIT_SP,sp);
                lines = Usage.fit(value,width,getPaint()::measureText);
                widest = 0;
                for (String line: lines.split("\n")) widest=Math.max(widest,getPaint().measureText(line));
                if (widest <= width) break;
            }
            if (widest > width) setTextScaleX(width/widest);
            setText(lines);
        }
        super.onMeasure(w,h);
    }
}
