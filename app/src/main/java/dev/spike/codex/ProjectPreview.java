package dev.spike.codex;

import android.app.*;
import android.content.Intent;
import android.graphics.*;
import android.net.Uri;
import android.text.*;
import android.view.*;
import android.webkit.*;
import android.widget.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class ProjectPreview {
    private final MainActivity ui;

    private Dialog activeWeb;
    private PreviewServer server;

    private void stopServer() {
        if (server != null) {
            server.close();
            server = null;
        }
    }

    void close() {
        previewRequest++;
        stopServer();
        if (activeWeb != null) {
            Dialog d = activeWeb;
            activeWeb = null;
            d.dismiss();
        }
    }

    ProjectPreview(MainActivity ui) {
        this.ui = ui;
    }

    static String guessMime(String path) {
        String l = path == null ? "" : path.toLowerCase(Locale.ROOT);
        if (l.endsWith(".html") || l.endsWith(".htm")) return "text/html";
        if (l.endsWith(".css")) return "text/css";
        if (l.endsWith(".js") || l.endsWith(".mjs")) return "application/javascript";
        if (l.endsWith(".json")) return "application/json";
        if (l.endsWith(".svg")) return "image/svg+xml";
        if (l.endsWith(".png")) return "image/png";
        if (l.endsWith(".jpg") || l.endsWith(".jpeg")) return "image/jpeg";
        if (l.endsWith(".webp")) return "image/webp";
        if (l.endsWith(".gif")) return "image/gif";
        if (l.endsWith(".woff2")) return "font/woff2";
        if (l.endsWith(".woff")) return "font/woff";
        return "application/octet-stream";
    }

    String resolveProjectRelPath(String rawTarget) {
        String rel = MarkdownLite.localPath(rawTarget);
        if (rel.isEmpty()) return "";
        if (rel.startsWith("/") && ui.engine != null)
            return WorkspaceFiles.relative(
                    new File(ui.engine.kit.projects, ui.engine.project), rel);
        return rel;
    }

    void openDeliverableTarget(String target) {
        if (!ui.live() || target == null || target.trim().isEmpty()) return;
        String t = target.trim();
        String low = t.toLowerCase(Locale.ROOT);
        if (low.startsWith("http://") || low.startsWith("https://")) {
            try {
                ui.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(t)));
            } catch (Exception ex) {
                ui.toast(ui.getString(R.string.preview_open_deliverable_target_01));
            }
            return;
        }
        String rel = resolveProjectRelPath(t);
        if (rel.isEmpty()) {
            ui.toast(ui.getString(R.string.preview_open_deliverable_target_02));
            return;
        }
        previewProjectFile(rel, null, false);
    }

    private void edit(SingleFile source, String local, File root, Runnable saved) {
        EditText field = new EditText(ui);
        ui.styleField(field);
        field.setSaveEnabled(false);
        field.setTypeface(Typeface.MONOSPACE);
        field.setTextSize(14);
        field.setGravity(Gravity.TOP);
        field.setMinLines(8);
        field.setMaxLines(20);
        field.setInputType(
                InputType.TYPE_CLASS_TEXT
                        | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                        | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setText(source.original);
        BottomSheet dialog =
                ui.dialog(R.drawable.ic_preview)
                        .setTitle("编辑 · " + source.path)
                        .setView(field)
                        .setNegativeButton("取消", null)
                        .setPositiveButton("保存", null)
                        .create();
        dialog.show();
        dialog.getButton(-1)
                .setOnClickListener(
                        v -> {
                            if (!ui.allow(Operation.WRITE)) return;
                            if (!local.equals(ui.engine.local)) {
                                ui.toast("项目已切换或正在运行");
                                return;
                            }
                            Set<String> keys = ui.engine.exportKeys();
                            String text = field.getText().toString();
                            SessionRunner owner=ui.engine;
                            owner.local(
                                    "正在保存文件",
                                    () -> {
                                        try {
                                            if (!owner.rules().writable(source.path)) throw new IOException("项目规则禁止修改此文件");
                                            owner.work.autoCheckpoint(root,"编辑前保护");
                                            source.save(root, text, keys);
                                            return "";
                                        } catch (IOException e) {
                                            return e.getMessage() != null
                                                            && e.getMessage()
                                                                    .matches("^[一-龥].{1,80}$")
                                                    ? e.getMessage()
                                                    : "文件不可写或已变更";
                                        }
                                    },
                                    error -> {
                                        if (!ui.live()) return;
                                        if (!error.isEmpty()) {
                                            ui.toast(error);
                                            return;
                                        }
                                        dialog.dismiss();
                                        saved.run();
                                        ui.toast("已保存");
                                    });
                        });
    }

    private LinearLayout heading(String rel, String session, String label) {
        LinearLayout row = ui.row();
        ui.weight(row, ui.previewHeading(label));
        row.addView(
                ui.chip(
                        "导出到下载",
                        13,
                        ui.tokens.ACCENT,
                        ui.tokens.FIELD,
                        () -> {
                            if (ui.live() && session.equals(ui.engine.local)) ui.download(rel);
                        }));
        return row;
    }

    void previewProjectFile(String rel, Dialog parent, boolean forceText) {
        String session = ui.engine.local;
        final File projRoot, f;
        try {
            projRoot = ui.engine.kit.project(ui.engine.project);
            f = WorkspaceFiles.resolve(projRoot, rel);
        } catch (FileNotFoundException ex) {
            ui.toast(ui.getString(R.string.preview_preview_project_file_12) + rel);
            return;
        } catch (Exception ex) {
            ui.toast(ui.getString(R.string.preview_preview_project_file_13));
            return;
        }
        try {
            String low = rel.toLowerCase(Locale.ROOT);
            if (!forceText && low.endsWith(".apk")) {
                ui.installApk(rel);
                return;
            }
            if (!forceText
                    && (low.endsWith(".svg") || low.endsWith(".html") || low.endsWith(".htm"))) {
                final boolean isSvg = low.endsWith(".svg");
                final String normRel = rel.replace("\\", "/");
                final String svgHtml =
                        isSvg
                                ? MarkdownLite.wrapSvgHtml(NativeKit.readFile(f, 512000), ui.tokens)
                                : null;
                close();
                WebView wv = new WebView(ui);
                wv.setBackgroundColor(ui.tokens.BG);
                WebSettings ws = wv.getSettings();
                ws.setJavaScriptEnabled(!isSvg);
                ws.setBuiltInZoomControls(true);
                ws.setDisplayZoomControls(false);
                ws.setUseWideViewPort(!isSvg);
                ws.setLoadWithOverviewMode(!isSvg);
                ws.setAllowFileAccess(false);
                ws.setAllowContentAccess(false);
                // The HTTPS entry point is served locally by the origin checks below.
                ws.setBlockNetworkLoads(false);
                ws.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
                ws.setGeolocationEnabled(false);
                wv.setWebViewClient(
                        new WebViewClient() {
                            @Override
                            public boolean shouldOverrideUrlLoading(
                                    WebView view, WebResourceRequest req) {
                                Uri u = req != null ? req.getUrl() : null;
                                if (u != null
                                        && WorkspaceFiles.local(
                                                u.getScheme(), u.getEncodedAuthority())) {
                                    String path = u.getPath() == null ? "" : u.getPath();
                                    if (path.startsWith("/")) path = path.substring(1);
                                    if (!path.isEmpty()) {
                                        final String targetPath = path;
                                        ui.mainPost(
                                                () -> {
                                                    if (session.equals(ui.engine.local))
                                                        previewProjectFile(
                                                                targetPath, parent, false);
                                                });
                                    }
                                } else {
                                    ui.toast(
                                            ui.getString(R.string.preview_preview_project_file_01));
                                }
                                return true;
                            }

                            @Override
                            public WebResourceResponse shouldInterceptRequest(
                                    WebView view, WebResourceRequest req) {
                                Uri u = req != null ? req.getUrl() : null;
                                if (u == null
                                        || !WorkspaceFiles.local(
                                                u.getScheme(), u.getEncodedAuthority())) {
                                    return new WebResourceResponse(
                                            "text/plain",
                                            "UTF-8",
                                            403,
                                            "Blocked",
                                            Collections.emptyMap(),
                                            new ByteArrayInputStream(new byte[0]));
                                }
                                String path = u.getPath() == null ? "" : u.getPath();
                                if (path.startsWith("/")) path = path.substring(1);
                                if (isSvg
                                        && svgHtml != null
                                        && path.equals(normRel)
                                        && (req == null || req.isForMainFrame())) {
                                    return localResponse(
                                            "text/html",
                                            "UTF-8",
                                            new ByteArrayInputStream(
                                                    svgHtml.getBytes(StandardCharsets.UTF_8)));
                                }
                                try {
                                    File asset = WorkspaceFiles.resolve(projRoot, path);
                                    if (asset != null && asset.isFile()) {
                                        String mime = guessMime(path);
                                        String enc =
                                                mime.startsWith("text/")
                                                                || mime.contains("javascript")
                                                                || mime.contains("json")
                                                                || mime.contains("svg")
                                                        ? "UTF-8"
                                                        : null;
                                        return localResponse(
                                                mime,
                                                enc,
                                                java.nio.file.Files.newInputStream(
                                                        asset.toPath(),
                                                        java.nio.file.LinkOption.NOFOLLOW_LINKS));
                                    }
                                } catch (Exception ignored) {
                                }
                                return new WebResourceResponse(
                                        "text/plain",
                                        "UTF-8",
                                        404,
                                        "Not Found",
                                        Collections.emptyMap(),
                                        new ByteArrayInputStream(new byte[0]));
                            }
                        });
                Uri.Builder ub = new Uri.Builder().scheme("https").authority(WorkspaceFiles.HOST);
                for (String seg : normRel.split("/")) ub.appendPath(seg);
                wv.loadUrl(ub.build().toString());
                FrameLayout box = new FrameLayout(ui);
                box.setBackgroundColor(ui.tokens.BG);
                int previewH = (int) (ui.getResources().getDisplayMetrics().heightPixels * 0.58f);
                box.addView(wv, new FrameLayout.LayoutParams(-1, previewH));
                if (!isSvg) {
                    TextView browser =
                            ui.chip("浏览器预览", 12, ui.tokens.ACCENT, ui.tokens.FIELD, () -> {});
                    browser.setOnClickListener(
                            v -> {
                                if (!ui.live() || !session.equals(ui.engine.local)) return;
                                if (server != null) {
                                    stopServer();
                                    browser.setText("浏览器预览");
                                    return;
                                }
                                SessionRunner e = ui.engine;
                                e.net.execute(
                                        () -> {
                                            try {
                                                PreviewServer view =
                                                        new PreviewServer(projRoot, rel);
                                                ui.runOnUiThread(
                                                        () -> {
                                                            if (!ui.live()
                                                                    || !box.isAttachedToWindow()
                                                                    || !session.equals(e.local)) {
                                                                view.close();
                                                                return;
                                                            }
                                                            stopServer();
                                                            server = view;
                                                            try {
                                                                ui.startActivity(
                                                                        new Intent(
                                                                                Intent.ACTION_VIEW,
                                                                                Uri.parse(
                                                                                        view.url)));
                                                                browser.setText("停止预览服务");
                                                                ui.toast("仅本机 · 关闭预览或 15 分钟后停止");
                                                            } catch (Exception unavailable) {
                                                                stopServer();
                                                                ui.toast("无法打开浏览器");
                                                            }
                                                        });
                                            } catch (Exception failure) {
                                                ui.runOnUiThread(() -> ui.toast("本机预览服务不可用"));
                                            }
                                        });
                            });
                    box.addView(
                            browser,
                            new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.BOTTOM));
                }
                BottomSheet dlg =
                        ui.dialog(R.drawable.ic_preview)
                                .setCustomTitle(
                                        heading(
                                                rel,
                                                session,
                                                ui.getString(
                                                                R.string
                                                                        .preview_preview_project_file_02)
                                                        + rel))
                                .setView(box)
                                .setNegativeButton(ui.getString(R.string.close_action), null)
                                .setNeutralButton(
                                        ui.getString(R.string.preview_preview_project_file_03),
                                        (d, w) -> previewProjectFile(rel, parent, true))
                                .setPositiveButton(
                                        ui.getString(R.string.preview_preview_project_file_04),
                                        (d, w) -> {
                                            if (parent != null && parent.isShowing())
                                                parent.dismiss();
                                            ui.insertReference(ContextInput.token(rel));
                                        })
                                .create();
                activeWeb = dlg;
                dlg.setOnDismissListener(
                        d -> {
                            if (activeWeb == dlg) {
                                activeWeb = null;
                                stopServer();
                            }
                            wv.stopLoading();
                            box.removeView(wv);
                            wv.destroy();
                        });
                dlg.show();
                return;
            }
            if (!forceText
                    && (low.endsWith(".png")
                            || low.endsWith(".jpg")
                            || low.endsWith(".jpeg")
                            || low.endsWith(".webp")
                            || low.endsWith(".gif"))) {
                BitmapFactory.Options opt = new BitmapFactory.Options();
                opt.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(f.getAbsolutePath(), opt);
                int sample = 1;
                while (opt.outWidth / sample > 1600 || opt.outHeight / sample > 1600) sample *= 2;
                BitmapFactory.Options dec = new BitmapFactory.Options();
                dec.inSampleSize = sample;
                Bitmap bmp = BitmapFactory.decodeFile(f.getAbsolutePath(), dec);
                if (bmp != null) {
                    LinearLayout box = ui.col();
                    box.setBackgroundColor(ui.tokens.BG);
                    ui.pad(box, ui.tokens.inset, ui.tokens.inset);
                    ImageView iv = new ImageView(ui);
                    iv.setAdjustViewBounds(true);
                    iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    iv.setImageBitmap(bmp);
                    box.addView(iv, new LinearLayout.LayoutParams(-1, ui.dp(360)));
                    box.addView(
                            ui.label(
                                    opt.outWidth
                                            + " × "
                                            + opt.outHeight
                                            + " · "
                                            + (f.length() / 1024)
                                            + " KB",
                                    12,
                                    ui.tokens.MUTED,
                                    false));
                    ui.dialog(R.drawable.ic_preview)
                            .setCustomTitle(
                                    heading(
                                            rel,
                                            session,
                                            ui.getString(R.string.preview_preview_project_file_05)
                                                    + rel))
                            .setView(box)
                            .setNegativeButton(ui.getString(R.string.close_action), null)
                            .setPositiveButton(
                                    ui.getString(R.string.preview_preview_project_file_04),
                                    (d, w) -> {
                                        if (parent != null && parent.isShowing()) parent.dismiss();
                                        ui.insertReference(ContextInput.token(rel));
                                    })
                            .show();
                    return;
                }
            }
            SessionRunner owner=ui.engine;
            Set<String> keys=owner.exportKeys();
            int request=++previewRequest;
            owner.readOnly("读取文件",()->{
                try{return new TextPages(projRoot,rel,keys);}
                catch(IOException failure){return null;}
            },pages->{
                if(!ui.live() || ui.engine!=owner || !session.equals(owner.local) || request!=previewRequest)return;
                if(pages==null)unavailable(rel,session);
                else showPages(pages,parent,owner,session);
            });
        } catch (FileNotFoundException ex) {
            ui.toast(ui.getString(R.string.preview_preview_project_file_12) + rel);
        } catch (Exception ex) {
            unavailable(rel,session);
        }
    }

    private void unavailable(String rel,String owner){
            ui.dialog(R.drawable.ic_folder)
                    .setTitle("无法在这里预览")
                    .setMessage("如果是二进制或较大的文件，可以直接导出。")
                    .setPositiveButton(
                            "导出到下载",
                            (d, i) -> {
                                if (ui.live() && owner.equals(ui.engine.local)) ui.download(rel);
                            })
                    .setNegativeButton("取消", null)
                    .show();
    }

    private int previewRequest;

    private void showPages(TextPages pages,Dialog parent,SessionRunner owner,String session){
            String rel=pages.path;
            File projRoot=pages.root;
            SingleFile source=pages.small;
            ScrollView sc = new ScrollView(ui);
            sc.setBackground(ui.shape(ui.tokens.CARD,ui.tokens.radiusSmall,ui.tokens.LINE));
            ui.pad(sc, ui.tokens.gutter, ui.tokens.inset);
            HorizontalScrollView hsc = new HorizontalScrollView(ui);
            sc.addView(hsc);
            TextView tv = ui.label("", 13, ui.tokens.TEXT, false);
            tv.setTypeface(Typeface.MONOSPACE);
            tv.setTextIsSelectable(true);
            hsc.addView(tv);
            LinearLayout viewer = ui.col();
            TextView unlock = ui.chip("编辑",13,ui.tokens.ACCENT,ui.tokens.FIELD,()->{});
            TextView pageLabel=ui.label("",12,ui.tokens.MUTED,false);
            pageLabel.setGravity(Gravity.CENTER);
            LinearLayout navigation=ui.row();
            TextView prev=ui.chip("上一页",13,ui.tokens.ACCENT,ui.tokens.FIELD,()->{});
            TextView next=ui.chip("下一页",13,ui.tokens.ACCENT,ui.tokens.FIELD,()->{});
            navigation.addView(prev);
            ui.weight(navigation,pageLabel);
            navigation.addView(next);
            class Reader {
                final Deque<TextPages.Cursor> history=new ArrayDeque<>();
                TextPages.Page current;
                void show(TextPages.Page page){
                    current=page;
                    tv.setText(page.numbered);
                    sc.scrollTo(0,0);
                    hsc.scrollTo(0,0);
                    prev.setEnabled(!history.isEmpty());
                    next.setEnabled(page.next!=null);
                    prev.setAlpha(prev.isEnabled()?1f:.45f);
                    next.setAlpha(next.isEnabled()?1f:.45f);
                    pageLabel.setText("只读 · 第 "+(history.size()+1)+" 页\n"+page.start.line+"–"+page.last+" 行");
                }
                void move(boolean forward){
                    TextPages.Cursor cursor=forward?current.next:history.peek();
                    if(cursor==null || ui.engine!=owner || !session.equals(owner.local))return;
                    prev.setEnabled(false);
                    next.setEnabled(false);
                    owner.readOnly("读取下一页",()->{
                        try{return pages.read(cursor);}catch(IOException failure){return null;}
                    },page->{
                        if(!ui.live() || !viewer.isAttachedToWindow() || ui.engine!=owner || !session.equals(owner.local))return;
                        if(page==null){ui.toast("无法继续预览，请检查文件是否已变更并重新打开");show(current);return;}
                        if(forward)history.push(current.start);else history.pop();
                        show(page);
                    });
                }
            }
            Reader reader=new Reader();
            prev.setOnClickListener(v->reader.move(false));
            next.setOnClickListener(v->reader.move(true));
            reader.show(pages.first);
            LinearLayout actions = ui.row();
            ui.pad(viewer,ui.tokens.inset,ui.tokens.tiny);
            viewer.addView(actions);
            ui.spacer(viewer,ui.tokens.gap);
            ui.decorate(unlock,R.drawable.ic_new_chat,ui.tokens.ACCENT,16);
            ui.weight(actions, unlock);
            actions.addView(new View(ui),ui.lp(8,1));
            actions.addView(
                    ui.chip(
                            source==null?"复制本页":"复制原文",
                            13,
                            ui.tokens.ACCENT,
                            ui.tokens.FIELD,
                            () -> ui.copyText(source==null?reader.current.raw:source.original,
                                    source==null?"已复制本页原文":"已复制完整原文，不含行号")));
            viewer.addView(
                    sc,
                    new LinearLayout.LayoutParams(
                            -1,
                            (int) (ui.getResources().getDisplayMetrics().heightPixels * 0.48f)));
            if(pages.first.next!=null)viewer.addView(navigation);
            unlock.setOnClickListener(
                    v -> {
                        if (!ui.allow(Operation.WRITE) || !session.equals(ui.engine.local)) return;
                        if(source==null){ui.toast("微编辑仅支持 120 KB 以内的文本，可继续只读翻页");return;}
                        edit(
                                source,
                                session,
                                projRoot,
                                () -> {
                                    tv.setText("已保存，请重新打开预览。");
                                    unlock.setEnabled(false);
                                    navigation.setVisibility(View.GONE);
                                });
                    });
            ui.dialog(R.drawable.ic_history)
                    .setCustomTitle(heading(rel, session, rel))
                    .setView(viewer)
                    .setNegativeButton(ui.getString(R.string.close_action), null)
                    .setNeutralButton(
                            ui.getString(R.string.preview_preview_project_file_06),
                            (d, w) -> {
                                int available=source==null?reader.current.last:pages.lines;
                                LinearLayout range = ui.col();
                                ui.pad(range, ui.tokens.gutter, ui.tokens.gap);
                                EditText
                                        a =
                                                ui.field(
                                                        range,
                                                        ui.getString(
                                                                R.string
                                                                        .preview_preview_project_file_07),
                                                        String.valueOf(reader.current.start.line),
                                                        "",
                                                        false),
                                        z =
                                                ui.field(
                                                        range,
                                                        ui.getString(
                                                                R.string
                                                                        .preview_preview_project_file_08),
                                                        String.valueOf(available),
                                                        "",
                                                        false);
                                a.setInputType(InputType.TYPE_CLASS_NUMBER);
                                z.setInputType(InputType.TYPE_CLASS_NUMBER);
                                ui.dialog(R.drawable.ic_preview)
                                        .setTitle(
                                                rel
                                                        + " · "
                                                        + available
                                                        + ui.getString(
                                                                R.string
                                                                        .preview_preview_project_file_09))
                                        .setView(range)
                                        .setNegativeButton(ui.getString(R.string.cancel), null)
                                        .setPositiveButton(
                                                ui.getString(
                                                        R.string.preview_preview_project_file_10),
                                                (x, y) -> {
                                                    try {
                                                        ui.insertReference(
                                                                ContextInput.range(
                                                                        rel,
                                                                        Integer.parseInt(ui.val(a)),
                                                                        Integer.parseInt(ui.val(z)),
                                                                        available));
                                                        if (parent != null) parent.dismiss();
                                                    } catch (IllegalArgumentException ex) {
                                                        ui.toast(
                                                                ui.getString(
                                                                        R.string
                                                                                .preview_preview_project_file_11));
                                                    }
                                                })
                                        .show();
                            })
                    .setPositiveButton(
                            ui.getString(R.string.preview_preview_project_file_04),
                            (d, w) -> {
                                if (parent != null && parent.isShowing()) parent.dismiss();
                                ui.insertReference(ContextInput.token(rel));
                            })
                    .show();
    }

    private static WebResourceResponse localResponse(
            String mime, String encoding, InputStream data) {
        String policy =
                "default-src 'self' data: blob:; script-src 'self' 'unsafe-inline' blob:; style-src"
                    + " 'self' 'unsafe-inline'; connect-src 'self'; frame-src 'none'; worker-src"
                    + " 'none'; object-src 'none'; form-action 'none'; base-uri 'none'";
        return new WebResourceResponse(
                mime,
                encoding,
                200,
                "OK",
                Collections.singletonMap("Content-Security-Policy", policy),
                data);
    }
}
