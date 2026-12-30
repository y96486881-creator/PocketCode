package dev.spike.codex;

import android.graphics.*;
import android.text.*;
import android.text.style.*;
import android.view.*;
import android.widget.*;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.regex.Pattern;

final class MarkdownRenderer {
    private final MainActivity ui;
    private static final Pattern DELIVERY = Pattern.compile(
            "\\.(zip|7z|tar|tar\\.gz|tgz|gz|apk|aab|pdf|md|txt|csv|tsv|xlsx?|docx?|pptx?|odt|ods|odp)$",
            Pattern.CASE_INSENSITIVE);

    static boolean deliveryFile(File root, String path) {
        if (root == null || !DELIVERY.matcher(path).find()) return false;
        try {
            WorkspaceFiles.resolve(root, path);
            return true;
        } catch (IOException invalid) {
            return false;
        }
    }

    MarkdownRenderer(MainActivity ui) {
        this.ui = ui;
    }

    void renderMarkdownBlocks(LinearLayout target, List<MarkdownLite.Block> blocks) {
        for (MarkdownLite.Block b : blocks) {
            switch (b.type) {
                case MarkdownLite.HEADING:
                    {
                        int sp = b.level == 1 ? 21 : b.level == 2 ? 18 : 16;
                        TextView h =
                                ui.label(
                                        "",
                                        sp,
                                        ui.tokens.TEXT,
                                        true);
                        applyInline(h, b.text, null);
                        target.addView(h);
                        ui.spacer(target, ui.tokens.tiny);
                        break;
                    }
                case MarkdownLite.CODE:
                    {
                        LinearLayout card = ui.col();
                        card.setBackground(
                                ui.shape(ui.tokens.CARD, ui.tokens.radiusSmall, ui.tokens.LINE));
                        ui.pad(card, ui.tokens.inset, ui.tokens.gap);
                        LinearLayout ch = ui.row();
                        card.addView(ch);
                        TextView lang =
                                ui.label(
                                        b.lang.isEmpty()
                                                ? ui.getString(
                                                        R.string.markdown_render_markdown_blocks_01)
                                                : b.lang,
                                        11,
                                        ui.tokens.MUTED,
                                        true);
                        ui.decorate(lang,R.drawable.ic_code,ui.tokens.ACCENT,16);
                        ui.weight(ch, lang);
                        TextView cp =
                                ui.chip(
                                        ui.getString(R.string.timeline_on_scroll_02),
                                        11,
                                        ui.tokens.ACCENT,
                                        ui.tokens.FIELD,
                                        () ->
                                                ui.copyText(
                                                        b.text,
                                                        ui.getString(
                                                                R.string
                                                                        .markdown_render_markdown_blocks_02)));
                        cp.setMinHeight(ui.dp(26));
                        ui.pad(cp, ui.tokens.gap, ui.tokens.inline);
                        ch.addView(cp);
                        ui.spacer(card, ui.tokens.tiny);
                        HorizontalScrollView hsc = new HorizontalScrollView(ui);
                        TextView code = ui.label(b.text, 13, ui.tokens.TEXT, false);
                        code.setTypeface(Typeface.MONOSPACE);
                        code.setTextIsSelectable(true);
                        code.setLineSpacing(ui.dp(ui.tokens.inline), 1f);
                        ui.pad(hsc,0,ui.tokens.small);
                        hsc.addView(code);
                        card.addView(hsc);
                        target.addView(card, new LinearLayout.LayoutParams(-1, -2));
                        ui.spacer(target, ui.tokens.small);
                        break;
                    }
                case MarkdownLite.TABLE:
                    {
                        HorizontalScrollView hsc = new HorizontalScrollView(ui);
                        hsc.setBackground(
                                ui.shape(ui.tokens.CARD, ui.tokens.radiusSmall, ui.tokens.LINE));
                        ui.pad(hsc, ui.tokens.small, ui.tokens.small);
                        TableLayout tbl = new TableLayout(ui);
                        for (int r = 0; r < b.rows.size(); r++) {
                            TableRow tr = new TableRow(ui);
                            if (r == 0) tr.setBackgroundColor(ui.tokens.ACCENTBG);
                            else if(r%2==0)tr.setBackgroundColor(ui.tokens.FIELD);
                            String[] cols = b.rows.get(r);
                            for (String cell : cols) {
                                TextView tv =
                                        ui.label(
                                                "",
                                                12,
                                                r == 0 ? ui.tokens.ACCENT : ui.tokens.TEXT,
                                                r == 0);
                                applyInline(tv, cell, null);
                                ui.pad(tv, ui.tokens.gap, ui.tokens.tiny);
                                tr.addView(tv);
                            }
                            tbl.addView(tr);
                        }
                        hsc.addView(tbl);
                        target.addView(hsc, new LinearLayout.LayoutParams(-1, -2));
                        ui.spacer(target, ui.tokens.small);
                        break;
                    }
                case MarkdownLite.QUOTE:
                    {
                        LinearLayout q = ui.row();
                        q.setBackground(ui.shape(ui.tokens.BLUEBG, ui.tokens.radiusSmall, 0));
                        ui.pad(q, ui.tokens.gap, ui.tokens.small);
                        View bar = new View(ui);
                        bar.setBackgroundColor(ui.tokens.ACCENT);
                        q.addView(bar, new LinearLayout.LayoutParams(ui.dp(ui.tokens.tiny), -1));
                        q.addView(new View(ui), ui.lp(ui.tokens.gap, 1));
                        TextView qt = ui.label("", 14, ui.tokens.MUTED, false);
                        applyInline(qt, b.text, null);
                        ui.weight(q, qt);
                        target.addView(q, new LinearLayout.LayoutParams(-1, -2));
                        ui.spacer(target, ui.tokens.small);
                        break;
                    }
                default:
                    {
                        List<String> localMedia = new ArrayList<>();
                        TextView p = ui.label("", 15, ui.tokens.TEXT, false);
                        applyInline(p, b.text, localMedia);
                        p.setLineSpacing(ui.dp(ui.tokens.tiny), 1f);
                        target.addView(p);
                        ui.spacer(target, ui.tokens.tiny);
                        if (!localMedia.isEmpty()) {
                            for (String relPath : localMedia) {
                                String name = relPath.substring(relPath.lastIndexOf('/') + 1);
                                boolean image = MarkdownLite.isRenderableMedia(relPath);
                                TextView btn = ui.chip(name + "   ›",14,ui.tokens.TEXT,ui.tokens.CARD,
                                        () -> ui.preview.openDeliverableTarget(relPath));
                                btn.setContentDescription("应用内预览" + (image ? "图片 " : "文件 ") + relPath);
                                btn.setSingleLine(true);
                                btn.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                                btn.setMinHeight(ui.dp(42));
                                btn.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                                ui.decorate(btn,image ? R.drawable.ic_picture : R.drawable.ic_file,ui.tokens.accentInk,18);
                                ui.pad(btn,ui.tokens.inset,ui.tokens.small);
                                target.addView(btn, new LinearLayout.LayoutParams(-2,-2));
                                ui.spacer(target, ui.tokens.small);
                            }
                        }
                        break;
                    }
            }
        }
    }

    private void applyInline(TextView tv, String text, List<String> localMediaOut) {
        CharSequence rendered = renderInline(text, localMediaOut);
        tv.setText(rendered);
        tv.setTextIsSelectable(true);
        tv.setHighlightColor(ui.tokens.highlight);
        if (!(rendered instanceof Spanned) ||
                ((Spanned)rendered).getSpans(0,rendered.length(),ClickableSpan.class).length==0) return;
        // ArrowKeyMovementMethod retains native selection. Dispatch only an unambiguous
        // short tap, once, after the text editor has seen the complete gesture.
        tv.setLinksClickable(false);
        tv.setOnTouchListener(new View.OnTouchListener() {
            ClickableSpan pressed;
            float x,y;
            final int slop=ViewConfiguration.get(ui).getScaledTouchSlop();
            public boolean onTouch(View v,MotionEvent event) {
                int action=event.getActionMasked();
                if(action==MotionEvent.ACTION_DOWN){
                    x=event.getX();y=event.getY();
                    pressed=tv.hasSelection()?null:linkAt(tv,x,y);
                } else if(action==MotionEvent.ACTION_CANCEL || action==MotionEvent.ACTION_POINTER_DOWN ||
                        Math.abs(event.getX()-x)>slop || Math.abs(event.getY()-y)>slop) {
                    pressed=null;
                } else if(action==MotionEvent.ACTION_UP){
                    ClickableSpan span=pressed;
                    pressed=null;
                    if(span!=null && span==linkAt(tv,event.getX(),event.getY())
                            && MessageSelection.tap(false,false,tv.hasSelection(),
                            event.getEventTime()-event.getDownTime(),ViewConfiguration.getLongPressTimeout()))
                        tv.post(()->{ if(tv.isShown() && !tv.hasSelection()) span.onClick(tv); });
                }
                return false;
            }
        });
    }

    static ClickableSpan linkAt(TextView tv,float x,float y) {
        if (!(tv.getText() instanceof Spanned) || tv.getLayout()==null) return null;
        Layout layout=tv.getLayout();
        float localX=x-tv.getTotalPaddingLeft()+tv.getScrollX();
        int line=layout.getLineForVertical((int)y-tv.getTotalPaddingTop()+tv.getScrollY());
        if (localX<layout.getLineLeft(line) || localX>layout.getLineRight(line)) return null;
        int offset=tv.getOffsetForPosition(x,y);
        if(offset<0)return null;
        ClickableSpan[] spans=((Spanned)tv.getText()).getSpans(offset,offset,ClickableSpan.class);
        return spans.length==1 ? spans[0] : null;
    }

    private CharSequence renderInline(String text, List<String> localMediaOut) {
        MarkdownLite.InlineResult ir = MarkdownLite.parseInline(text);
        if (ir.spans.isEmpty()) return ir.plain;
        SpannableStringBuilder sb = new SpannableStringBuilder(ir.plain);
        for (MarkdownLite.Span sp : ir.spans) {
            if (sp.start < 0 || sp.end > sb.length() || sp.start >= sp.end) continue;
            if (sp.kind == MarkdownLite.Span.BOLD) {
                sb.setSpan(
                        new StyleSpan(Typeface.BOLD),
                        sp.start,
                        sp.end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (sp.kind == MarkdownLite.Span.CODE) {
                sb.setSpan(
                        new TypefaceSpan("monospace"),
                        sp.start,
                        sp.end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(
                        new BackgroundColorSpan(ui.tokens.FIELD),
                        sp.start,
                        sp.end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(
                        new ForegroundColorSpan(ui.tokens.accentInk),
                        sp.start,
                        sp.end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                String codeTok = ir.plain.substring(sp.start, sp.end).trim();
                String lp = ui.preview.resolveProjectRelPath(codeTok);
                if ((MarkdownLite.isRenderableMedia(lp) && ui.hasProjectMedia(lp))
                        || (lp.startsWith("out/") && lp.endsWith(".apk"))) {
                    final String targetPath = lp;
                    sb.setSpan(
                            new ClickableSpan() {
                                @Override
                                public void onClick(View widget) {
                                    ui.preview.openDeliverableTarget(targetPath);
                                }

                                @Override
                                public void updateDrawState(TextPaint ds) {
                                    ds.setColor(ui.tokens.accentInk);
                                    ds.setUnderlineText(true);
                                }
                            },
                            sp.start,
                            sp.end,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    if (localMediaOut != null
                            && !lp.endsWith(".apk")
                            && !localMediaOut.contains(lp)) localMediaOut.add(lp);
                }
            } else if (sp.kind == MarkdownLite.Span.LINK || sp.kind == MarkdownLite.Span.IMAGE) {
                final String target = sp.target;
                sb.setSpan(
                        new ClickableSpan() {
                            @Override
                            public void onClick(View widget) {
                                ui.preview.openDeliverableTarget(target);
                            }

                            @Override
                            public void updateDrawState(TextPaint ds) {
                                ds.setColor(ui.tokens.BLUE);
                                ds.setUnderlineText(true);
                            }
                        },
                        sp.start,
                        sp.end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (localMediaOut != null) {
                    String lp = ui.preview.resolveProjectRelPath(target);
                    if (!lp.isEmpty()
                            && (sp.kind == MarkdownLite.Span.IMAGE
                                    || MarkdownLite.isRenderableMedia(lp) || lp.startsWith("out/")
                                    || ui.engine != null && deliveryFile(
                                            new File(ui.engine.kit.projects, ui.engine.project), lp))
                            && !localMediaOut.contains(lp)) localMediaOut.add(lp);
                }
            }
        }
        return sb;
    }
}
