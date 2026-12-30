package dev.spike.codex;

import android.graphics.drawable.ColorDrawable;

import android.text.*;
import android.view.*;
import android.widget.*;

import java.io.File;
import java.util.*;

final class WorkspacePanel extends BaseAdapter {
    private final MainActivity ui;
    private final SessionRunner engine;
    private final BottomSheet dialog;
    private final EditText search;
    private final TextView status;
    private final TextView[] tabs = new TextView[4];
    private ImportLog imports;
    private final Set<String> present = new HashSet<>();
    private final List<String> imported = new ArrayList<>();
    private boolean limited, incomplete;
    private final NativeKit selected;
    private final Set<String> expanded = new HashSet<>(), outputs = new HashSet<>();
    private List<String> all = Collections.emptyList(), shown = all;
    private int tab;
    private boolean loaded;
    private final String local, project;
    private final Runnable refresh = this::filter;
    private final DeliveryPanel delivery;

    static void recent(MainActivity ui, BottomSheet sheet, LinearLayout files) {
        SessionRunner e = ui.engine;
        String session = e.local, project = e.projectKey();
        files.addView(ui.label("正在读取项目文件…",13,ui.tokens.MUTED,false));
        e.projectPaths(false,(paths,media)->{
            if (!sheet.isShowing() || !ui.live() || ui.engine!=e || !session.equals(e.local)
                    || !project.equals(e.projectKey())) return;
            files.removeAllViews();
            for (String path : paths) {
                if (path.startsWith("out/") || path.endsWith("/")) continue;
                LinearLayout row=ui.row();
                TextView file=ui.label(path,14,ui.tokens.TEXT,false);
                file.setSingleLine(true);
                file.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                ui.decorate(file,media.contains(path)?R.drawable.ic_picture:R.drawable.ic_file,ui.tokens.MUTED,17);
                ui.weight(row,file);
                row.setOnClickListener(v->{
                    if (ui.live() && ui.engine==e && session.equals(e.local) && project.equals(e.projectKey()))
                        ui.preview.previewProjectFile(path,sheet,false);
                });
                ui.ripple(row,ui.tokens.radiusSmall);
                TextView ref=ui.chip("@",15,ui.tokens.accentInk,0,()->{
                    if (ui.live() && ui.engine==e && session.equals(e.local) && project.equals(e.projectKey())) {
                        sheet.dismiss();
                        ui.insertReference(ContextInput.token(path));
                    }
                });
                ref.setContentDescription("引用 "+path);
                row.addView(ref,ui.lp(44,40));
                files.addView(row);
                if (files.getChildCount()==4) break;
            }
            if (files.getChildCount()==0) files.addView(ui.label("暂无项目文件，可从上方添加",13,ui.tokens.MUTED,false));
        });
    }

    WorkspacePanel(MainActivity ui) { this(ui,false); }
    private boolean referenceMode;
    WorkspacePanel(MainActivity ui,boolean showImports,boolean referenceMode) {
        this(ui,showImports);
        this.referenceMode=referenceMode;
        if(referenceMode)dialog.title("@ 引用项目文件",R.drawable.ic_file);
    }

    WorkspacePanel(MainActivity ui, boolean showImports) {
        this.ui = ui;
        tab = showImports ? 3 : 0;
        engine = ui.engine;
        selected = engine.kit;
        local = engine.local;
        project = engine.project;
        dialog = new BottomSheet(ui, project, "关闭", false);
        delivery = new DeliveryPanel(ui, dialog);
        LinearLayout box = ui.col();
        String place = selected.shared() ? "公共工作区" : "应用内部 · 仅本应用可见";
        TextView location = ui.chip(place + "  ·  查看路径", 12, ui.tokens.ACCENT,
                ui.tokens.BG, () -> {
                    if (valid()) { dialog.dismiss(); ui.workspaceLocation(); }
                });
        location.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        box.addView(location);
        ui.spacer(box, ui.tokens.gap);
        search = new EditText(ui);
        search.setHint(ui.getString(R.string.files_03));
        search.setSingleLine(true);
        search.setSaveEnabled(false);
        search.setTextColor(ui.tokens.TEXT);
        search.setHintTextColor(ui.tokens.mutedInk);
        search.setTextSize(14);
        ui.styleField(search);
        ui.decorate(search,R.drawable.ic_search,ui.tokens.MUTED,18);
        ui.pad(search, ui.tokens.inset, ui.tokens.inset);
        box.addView(search);
        ui.spacer(box, ui.tokens.inset);
        LinearLayout bar = ui.row();
        bar.setBackground(ui.shape(ui.tokens.CARD,ui.tokens.radiusCard,ui.tokens.LINE));
        ui.pad(bar,4,4);
        box.addView(bar);
        String[] labels = {"全部", "成品", "可预览", "已导入"};
        for (int i = 0; i < tabs.length; i++) {
            final int k = i;
            TextView t =
                    tabs[i] =
                            ui.chip(
                                    labels[i],
                                    12,
                                    ui.tokens.ACCENT,
                                    ui.tokens.FIELD,
                                    () -> {
                                        tab = k;
                                        filter();
                                    });
            t.setMinHeight(ui.dp(36));
            ui.pad(t,ui.tokens.hairline,ui.tokens.small);
            ui.weight(bar, t);
        }
        status = ui.label(ui.getString(R.string.files_07), 12, ui.tokens.MUTED, false);
        ui.pad(status, ui.tokens.tiny, ui.tokens.inset);
        box.addView(status);
        ListView list = new ListView(ui);
        list.setDivider(new ColorDrawable(ui.tokens.LINE));
        list.setDividerHeight(1);
        list.setSelector(ui.shape(ui.tokens.ACCENTBG,ui.tokens.radiusSmall,0));
        list.setAdapter(this);
        box.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        list.setOnItemClickListener(
                (v, row, i, id) -> {
                    String path = getItem(i);
                    if (!valid()) return;
                    if (referenceMode && !path.endsWith("/") && (tab!=3 || present.contains(path))) {
                        reference(ContextInput.token(path));
                    } else if (tab == 3) {
                        details(path);
                    } else if (path.endsWith("/")) {
                        if (!expanded.remove(path)) expanded.add(path);
                        filter();
                    } else if (path.startsWith("out/")) {
                        boolean apk = path.toLowerCase(Locale.ROOT).endsWith(".apk");
                        ui.menu(
                                path,
                                Arrays.asList(
                                        "一键导出到 Download",
                                        "分享产物",
                                        "另存到…",
                                        apk ? "安装 APK" : "预览",
                                        "查看文本与编辑"),
                                choice -> {
                                    if (!valid()) return;
                                    if (choice == 0) ui.download(path,()->{if(valid())reload();});
                                    if (choice == 1) ui.shareFile(path);
                                    if (choice == 2) ui.exportFile(path);
                                    if (choice == 3)
                                        ui.preview.previewProjectFile(path, dialog, false);
                                    if (choice == 4)
                                        ui.preview.previewProjectFile(path, dialog, true);
                                });
                    } else if (path.toLowerCase(Locale.ROOT).endsWith(".apk"))
                        ui.menu(
                                path,
                                Collections.singletonList("导出到下载并选择安装或分享"),
                                choice -> {
                                    if (valid()) ui.download(path);
                                });
                    else ui.preview.previewProjectFile(path, dialog, false);
                });
        list.setOnItemLongClickListener(
                (v, row, i, id) -> {
                    String path = getItem(i);
                    if (tab == 3 && !present.contains(path)) details(path);
                    else reference(ContextInput.token(path));
                    return true;
                });
        search.addTextChangedListener(
                new TextWatcher() {
                    public void beforeTextChanged(CharSequence t, int i, int n, int a) {}

                    public void onTextChanged(CharSequence t, int i, int n, int a) {
                        search.removeCallbacks(refresh);
                        search.postDelayed(refresh, 120);
                    }

                    public void afterTextChanged(Editable t) {}
                });
        dialog.content(box, true);
        dialog.setOnDismissListener(d -> search.removeCallbacks(refresh));
        dialog.show();
        reload();
    }

    private void reload() {
        loaded=false;
        shown=Collections.emptyList();
        notifyDataSetChanged();
        outputs.clear();
        imported.clear();
        present.clear();
        filter();
        engine.net.execute(
                () -> {
                    try {
                        File root = selected.project(project);
                        FileMentions.Scan scan = FileMentions.scan(root, Workspaces.MAX_FILES);
                        List<String> files = new ArrayList<>(scan.files);
                        files.addAll(scan.emptyDirs);
                        files.sort(String.CASE_INSENSITIVE_ORDER);
                        ImportLog receipt = null;
                        try { receipt = ImportLog.read(selected,root); }
                        catch (Exception unavailable) { /* Browsing remains available. */ }
                        ImportLog log = receipt;
                        Set<String> found = log == null ? Collections.emptySet() : log.existing(root,files);
                        ui.runOnUiThread(
                                () -> {
                                    if (!valid()) return;
                                    all = files;
                                    limited = scan.limited;
                                    incomplete = scan.incomplete;
                                    imports = log;
                                    if (log != null) {
                                        imported.addAll(log.sizes.keySet());
                                        present.addAll(found);
                                    }
                                    for (String path : files)
                                        if (path.startsWith("out/")) outputs.add(path);
                                    loaded = true;
                                    TurnTrace t = engine.s.traces.get(engine.s.latest);
                                    if (t != null)
                                        for (String path : t.files)
                                            outputs.add(WorkspaceFiles.relative(root, path));
                                    filter();
                                });
                    } catch (Exception e) {
                        ui.runOnUiThread(
                                () -> {
                                    if (valid()) status.setText(ui.getString(R.string.files_08));
                                });
                    }
                });
    }

    private boolean valid() {
        return dialog.isShowing()
                && ui.live()
                && engine == ui.engine
                && selected == engine.kit
                && local.equals(engine.local)
                && project.equals(engine.project);
    }

    private void details(String path) {
        if (!valid() || imports == null) return;
        boolean available = present.contains(path);
        String origin = imports.singles.contains(path) ? "单文件" : imports.archive;
        String info = origin + " · " + java.text.DateFormat.getDateTimeInstance().format(
                new Date(imports.date(path))) + "\n" + path + "\n导入时 " + imports.sizes.get(path) + " 字节";
        if (!available) info += "\n当前路径不可用。文件可能已移动、删除或受访问限制。";
        else if (path.toLowerCase(Locale.ROOT).endsWith(".zip"))
            info += "\n这是压缩包原件。可引用路径，或用「导入压缩包」解压为新项目。";
        PocketDialog details = ui.dialog(R.drawable.ic_folder)
                .setTitle(available ? "导入详情" : "原路径不可用")
                .setMessage(info)
                .setNeutralButton("复制路径", (d,i) -> {
                    if (valid()) ui.copyText(path,"已复制相对路径");
                })
                .setPositiveButton(available ? "引用路径" : "查找文件", (d,i) -> {
                    if (!valid()) return;
                    if (!available) {
                        tab=0;
                        search.setText(new File(path).getName());
                        filter();
                    } else reference(ContextInput.pathOnly(path));
                });
        boolean archive = path.toLowerCase(Locale.ROOT).endsWith(".zip");
        if (available) details.setNegativeButton(archive ? "导出到下载" : "预览", (d,i) -> {
            if (!valid()) return;
            if (archive) ui.download(path);
            else ui.preview.previewProjectFile(path,dialog,false);
        });
        else details.setNegativeButton("关闭",null);
        details.show();
    }

    private void reference(String text) {
        if (valid()) {
            ui.insertReference(text);
            dialog.dismiss();
        }
    }

    private void filter() {
        for (int i = 0; i < tabs.length; i++) {
            tabs[i].setSelected(tab==i);
            tabs[i].setTextColor(tab == i ? ui.tokens.accentInk : ui.tokens.mutedInk);
            tabs[i].setBackground(
                    ui.shape(
                            tab == i ? ui.tokens.ACCENTBG : ui.tokens.CARD,
                            ui.tokens.radiusSmall,
                            0));
        }
        if (!loaded) return;
        String query = search.getText().toString();
        if (tab == 3) {
            shown = FileMentions.filter(imported, query, imported.size());
            status.setText(imports==null ? "导入记录读取失败，请在全部文件中核对"
                    : imports.summary() + (shown.isEmpty() && !imported.isEmpty() ? " · 无匹配" : ""));
        } else {
            shown = WorkspaceFiles.visible(all, outputs, expanded, tab, query);
            status.setText(referenceMode ? "点文件加入草稿，点目录展开" : (limited ? ui.getString(R.string.files_filter_02) : "")
                    + (incomplete ? "部分目录无法读取或层级过深 · " : "")
                    + (shown.isEmpty() ? ui.getString(R.string.files_filter_01)
                            : "已扫描 "+all.size()+" 个文件 · 点按打开，长按引用"));
        }
        notifyDataSetChanged();
    }

    public int getCount() {
        return shown.size();
    }

    public String getItem(int i) {
        return shown.get(i);
    }

    public long getItemId(int i) {
        return i;
    }

    public View getView(int i, View old, ViewGroup parent) {
        LinearLayout row=old==null?ui.row():(LinearLayout)old;
        if(old==null){
            ui.weight(row,ui.label("",14,ui.tokens.TEXT,false));
            TextView delete=ui.chip("删除",13,ui.tokens.RED,ui.tokens.BG,()->{});
            delete.setFocusable(false);
            row.addView(delete);
        }
        TextView label=(TextView)row.getChildAt(0);
        TextView delete=(TextView)row.getChildAt(1);
        String path=getItem(i);
        delete.setVisibility(referenceMode || tab==3 && !present.contains(path)?View.GONE:View.VISIBLE);
        delete.setContentDescription("删除 "+path);
        delete.setOnClickListener(v->{if(valid())delivery.delete(path,this::reload);});
        boolean dir = path.endsWith("/");
        String name = dir ? path.substring(0, path.length() - 1) : path;
        boolean tree = tab == 0 && search.getText().toString().trim().isEmpty();
        int depth = tree ? Math.min(8, name.split("/").length - 1) : 0;
        label.setPadding(
                ui.dp(ui.tokens.small + depth * ui.tokens.gutter),
                ui.dp(ui.tokens.gutter),
                ui.dp(ui.tokens.tiny),
                ui.dp(ui.tokens.gutter));
        ui.decorate(label,dir?R.drawable.ic_folder:MarkdownLite.isRenderableMedia(path)?
                R.drawable.ic_picture:R.drawable.ic_file,dir?ui.tokens.ACCENT:ui.tokens.MUTED,18);
        label.setSingleLine(tab != 3);
        if (tab == 3) {
            label.setMaxLines(3);
            label.setEllipsize(TextUtils.TruncateAt.END);
            label.setTextColor(present.contains(path) ? ui.tokens.TEXT : ui.tokens.RED);
            label.setText((present.contains(path) ? "" : "找不到 · ") + path + "\n"
                    + (imports.singles.contains(path) ? "单文件" : "已解压")
                    + " · " + imports.sizes.get(path) + " 字节");
            return row;
        }
        label.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        label.setTextColor(
                dir
                        ? ui.tokens.BLUE
                        : MarkdownLite.isRenderableMedia(path) ? ui.tokens.ACCENT : ui.tokens.TEXT);
        label.setText(
                (dir
                                ? (expanded.contains(path) ? "▾  " : "▸  ")
                                : "")
                        + (tree ? name.substring(name.lastIndexOf('/') + 1) : path));
        return row;
    }
}
