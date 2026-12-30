package dev.spike.codex;

import android.content.Intent;
import android.net.Uri;
import android.view.*;
import android.widget.*;

import dev.spike.codex.GroupChecks.Group;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Supplier;

/** Only the current page is built. Diagnostics and permissions require explicit navigation. */
final class SettingsSheet {
    final MainActivity ui;
    final SessionRunner engine;
    final ThemeTokens t;
    private LinearLayout column;
    private BottomSheet dialog;

    SettingsSheet(MainActivity activity) {
        ui = activity;
        engine = activity.engine;
        t = activity.tokens;
    }

    private void start(String title) {
        dialog=new BottomSheet(ui,title);
        scroll=dialog.scroll;
        column=dialog.body;
    }

    private void confirm(String title,String message,Runnable accept) {
        BottomSheet.confirm(ui,title,message,"确认",true,accept);
    }

    private void card(int icon, String title, String body, Runnable action) {
        LinearLayout outer = ui.row();
        ui.pad(outer,t.inset,t.inset);
        outer.setBackground(ui.shape(t.CARD, t.radiusCard, t.LINE));
        ImageView mark=ui.vector(icon,t.ACCENT,21);
        mark.setBackground(ui.shape(t.ACCENTBG,t.radiusSmall,0));
        ui.pad(mark, t.gap, t.gap);
        outer.addView(mark, ui.lp(40,40));
        LinearLayout text = ui.col();
        ui.pad(text, t.inset, 0);
        ui.weight(outer, text);
        text.addView(ui.label(title, 16, t.TEXT, true));
        ui.spacer(text, t.tiny);
        text.addView(ui.label(body, 13, t.MUTED, false));
        if (action != null) {
            outer.addView(ui.vector(R.drawable.ic_arrow, t.MUTED, 16), ui.lp(16, 16));
            ui.ripple(outer, t.radiusCard);
            outer.setFocusable(true);
            outer.setOnClickListener(
                    v -> {
                        dialog.dismiss();
                        if (ui.live()) action.run();
                    });
        }
        column.addView(outer, new LinearLayout.LayoutParams(-1, -2));
        ui.spacer(column, t.gap);
    }

    private void form(int section) {
        ui.editProviderAt(
                engine.activeProvider() == null ? null : engine.activeProvider().id, section);
    }

    private void runtime() {
        start("运行库校验与管理");
        RuntimeLayer layer = engine.kit.layer;
        card(
                R.drawable.ic_privacy,
                "核验完整性",
                "逐项核对原生文件、证书、脚本和已登记工具的摘要。原生解释器随新版安装包覆盖升级。",
                () -> runtimeAction(-1, ""));
        card(
                R.drawable.ic_controls,
                "恢复出厂快照",
                "从安装包恢复管理器与共享脚本。保留项目的隔离 Python 包、对话和服务商配置。原生文件损坏需重新安装。",
                this::restoreRuntime);
        card(
                R.drawable.ic_connection,
                layer.domestic() ? "当前使用国内镜像" : "当前使用官方源",
                layer.domestic()
                        ? "清华大学镜像、腾讯 Android SDK 镜像和 npmmirror。点按切回官方源。"
                        : "点按切到国内镜像。下载时会向所选站点发送包名和版本。",
                () -> runtimeAction(5, ""));
        card(R.drawable.ic_capability, "独立升级脚本工具", "在备用槽位安装并自检，成功后原子切换，失败保留当前版本。仅安装可信工具。", null);
        card(
                R.drawable.ic_code,
                "升级 Python 包管理器",
                "将 pip 升级到适配当前解释器的版本。",
                () -> runtimeAction(1, ""));
        card(
                R.drawable.ic_code,
                "升级 JavaScript 包管理器",
                "将 npm 升级到最新版本。版本不兼容时自动回退。",
                () -> runtimeAction(2, ""));
        card(
                R.drawable.ic_guide,
                "公共工作区运行说明",
                "公共目录不能直接执行文件或建立软链接。请用 python3 -m <mod>、node <script>，或在项目里运行 npm"
                        + " test。默认不生成命令软链接，安装时跳过生命周期脚本。"
                        + RuntimeLayer.SUPPORT,
                null);
        dialog.show();
    }

    private void packageEntry(boolean python) {
        EditText input = new EditText(ui);
        ui.styleField(input);
        input.setSingleLine(true);
        input.setHint(python ? "包名或包名==版本" : "包名或包名@版本");
        BottomSheet form=new BottomSheet(ui,"安装或升级私有工具包","取消",false);
        form.body.addView(input);
        form.action("安装并自检",t.ACCENT,()->{
            String name=input.getText().toString().trim();
            if (!RuntimeLayer.packageName(name,python)) {
                ui.toast("包名或版本格式有误");
                return;
            }
            runtimeAction(python?3:4,name);
        });
        form.show();
    }

    private void restoreRuntime() {
        confirm(
                "恢复出厂快照", "共享工具包和管理器升级将被替换。保留项目文件、隔离 Python 包和服务商配置。", () -> runtimeAction(0, ""));
    }

    private void runtimeAction(int action, String name) {
        if (!ui.allow(action == 5 ? Operation.NEXT : Operation.RUNTIME)) return;
        if (action == 5) {
            NativeKit chosen = engine.kit;
            engine.readOnly(
                    "切换镜像",
                    () -> {
                        chosen.layer.mirror(!chosen.layer.domestic());
                        return chosen.layer.domestic() ? "已切到国内镜像" : "已恢复官方源";
                    },
                    msg -> {
                        if (ui.live()) ui.toast(msg + (engine.busyNow() ? "，将在下一轮生效" : ""));
                    });
            return;
        }
        NativeKit kit = engine.kit;
        String project = engine.project;
        if (action >= 0) engine.closeEngine();
        engine.runtime(
                action < 0 ? "正在逐项核验" : "正在更新运行库",
                () -> {
                    try {
                        if (action == 0) kit.repair();
                        else {
                            kit.prepare();
                            if (action < 0) {
                                kit.layer.sdk.validate(kit);
                                return kit.layer.verify() + "\n" + kit.layer.sdk.label();
                            }
                            if (action == 3)
                                kit.layer.installPython(kit, kit.project(project), name);
                            else kit.layer.change(kit, action, name);
                        }
                        return action == 0 ? "出厂快照已恢复，自检通过。" : "安装和自检通过，已切换到新版本。";
                    } catch (Exception ex) {
                        if (action < 0) return "核验未通过。可恢复出厂快照，若原生文件损坏，请使用同签名安装包覆盖安装。";
                        return "未切换脚本版本。请检查网络、存储空间、包名及兼容性。原生文件损坏时请覆盖安装。";
                    }
                },
                message -> {
                    engine.refreshContract();
                    if (!ui.live()) return;
                    BottomSheet result=new BottomSheet(ui,"运行库校验与管理");
                    result.message(message);
                    if (message.startsWith("核验未通过"))
                        result.action("恢复出厂快照",t.RED,this::restoreRuntime);
                    result.show();
                });
    }

    private ScrollView scroll;
    private Group selected;
    private final Map<Group, View> headings = new EnumMap<>(Group.class);
    private final List<Runnable> refreshers = new ArrayList<>();

    private LinearLayout group(String name) {
        if (column.getChildCount() > 0) ui.spacer(column, t.tiny);
        TextView heading = ui.label(name, 12, t.MUTED, true);
        ui.pad(heading, t.gap, t.inline);
        column.addView(heading);
        LinearLayout rows = ui.col();
        rows.setBackground(ui.shape(t.CARD, t.radiusCard, t.LINE));
        column.addView(rows);
        return rows;
    }

    private void entry(LinearLayout rows, int icon, String title, String summary, Runnable tap) {
        LinearLayout line = ui.row();
        line.setMinimumHeight(ui.dp(48));
        ui.pad(line, t.inset, t.tiny);
        line.addView(ui.vector(icon, t.ACCENT, 19), ui.lp(20,20));
        LinearLayout copy = ui.col();
        ui.pad(copy, t.inset, 0);
        TextView name = ui.label(title, 15, t.TEXT, true);
        copy.addView(name);
        TextView hint = ui.label(summary, 12, t.MUTED, false);
        hint.setSingleLine(true);
        hint.setEllipsize(android.text.TextUtils.TruncateAt.END);
        ui.spacer(copy, t.inline);
        copy.addView(hint);
        ui.weight(line, copy);
        line.addView(ui.vector(R.drawable.ic_arrow, t.MUTED, 15), ui.lp(16,16));
        line.setFocusable(true);
        line.setOnClickListener(v -> launch(tap));
        ui.ripple(line, t.radiusSmall);
        rows.addView(line);
    }

    void open() {
        dialog = BottomSheet.directory(ui, ui.getString(R.string.settings_title));
        column = dialog.body;
        scroll = dialog.scroll;
        ProviderStore.Entry account = engine.activeProvider();
        Profile p = engine.preferences();
        boolean connected = engine.configured() && account != null && p != null;
        String absent = "先连接服务商";
        LinearLayout network = group("连接与模型");
        entry(network, R.drawable.ic_connection, "服务商与账号",
                account == null ? "添加第一个账号" : account.label, ui::providerManager);
        entry(network, R.drawable.ic_capability, "默认模型与思考深度",
                connected ? p.model + " · " + UiOptions.effort(ui, p.effort) : absent,
                connected ? ui::openModelPicker : ui::providerManager);
        entry(network, R.drawable.ic_forward, "连接加速",
                connected ? "Fast " + (p.fastMode ? "已开" : "已关")
                        + " · WebSocket " + (p.websocket ? "已开" : "已关") : absent, () -> form(4));

        LinearLayout workspace = group("工作区与权限");
        entry(workspace, R.drawable.ic_folder, "项目目录与规则", summary(Group.WORKSPACE), this::projectPage);
        entry(workspace, R.drawable.ic_privacy, "权限与审批偏好",
                connected ? UiOptions.scope(ui, p.scope) + " · " + engine.permissionSource() : absent,
                connected ? ui::permissionDialog : ui::providerManager);
        entry(workspace, R.drawable.ic_key, "Root 工具开关",
                engine.allowTermuxSu() ? "已开启 · 查看转接条件" : "已关闭 · 仅手动授权",
                () -> open(Group.SECURITY));

        String mode = engine.settings.text("appearance", "system");
        String palette = "custom".equals(mode) ? "自定义" :
                ThemeTokens.Palette.from(engine.settings.text(ThemeTokens.Palette.PREF, "")).label
                        + (t.dark ? " · 夜间" : " · 日间");
        int visible = Integer.bitCount(Usage.selection(engine.settings.text(Usage.PREF, "")));
        LinearLayout look = group("外观与交互");
        entry(look, R.drawable.ic_palette, "主题风格",
                ("system".equals(mode) ? "跟随系统 · " : "") + palette, this::theme);
        entry(look, R.drawable.ic_usage, "实时用量条指标",
                visible == 0 ? "仅显示用量入口" : "已显示 " + visible + " / " + Usage.LABELS.length + " 项",
                ui::showContextSheet);
        entry(look, R.drawable.ic_export, "导出与清理策略",
                DeliveryPanel.auto(engine) ? "导出后删除原产物" : "导出后保留原产物", this::exportPage);

        LinearLayout support = group("维护与诊断");
        entry(support, R.drawable.ic_branch, "检查点与交付物",
                engine.project + " · out/", () -> exportPage(true));
        entry(support, R.drawable.ic_terminal, "运行环境与离线诊断",
                "本机体检 · 工具管理 · 高级设置", this::maintenance);
        dialog.show();
    }

    private void projectPage() {
        start("项目目录与规则");
        card(R.drawable.ic_folder, "存储目录", summary(Group.WORKSPACE), this::storage);
        card(R.drawable.ic_file, "项目规则与会话偏好", engine.project, ui::ruleDialog);
        card(R.drawable.ic_import, "从 Git 私库导入", "只读取默认分支快照", this::gitImport);
        dialog.show();
    }

    private void exportPage() {
        exportPage(false);
    }

    private void exportPage(boolean checkpoints) {
        start(checkpoints ? "检查点与交付物" : "导出与清理策略");
        DeliveryPanel delivery = new DeliveryPanel(ui, dialog);
        if (checkpoints) {
            card(R.drawable.ic_branch, "检查点与占用", engine.project, ui::openCheckpoints);
            delivery.addTo(column);
        } else {
            delivery.addPreference(column);
            ui.spacer(column, t.inset);
            card(R.drawable.ic_archive, "彻底清理", "分别确认清理范围", delivery::cleanup);
        }
        dialog.show();
    }

    private void maintenance() {
        start("运行环境与离线诊断");
        card(R.drawable.ic_scan, "一键体检", "只在本机检查，不花额度", new DiagnosticsPanel(ui)::doctor);
        card(R.drawable.ic_terminal, "工具与运行库", summary(Group.TOOLS), () -> open(Group.TOOLS));
        card(R.drawable.ic_controls, "常用偏好", "通知、确认、常用语与发送方式", this::preferences);
        card(R.drawable.ic_code, "高级设置", "分组检查、扩展能力与连接排障", () -> open(null));
        dialog.show();
    }

    private void preferences() {
        start("常用偏好");
        card(R.drawable.ic_privacy, "显示与确认", "显示速度或恢复风险提醒", ui::preferences);
        card(R.drawable.ic_connection, "运行中发送",
                engine.queueMode() ? "当前排队，点此更换" : "当前补充指令，点此更换", ui::sendMode);
        card(R.drawable.ic_clipboard, "常用语", "编辑项目菜单里的短句", ui::editChips);
        card(R.drawable.ic_capability, "任务通知", "接收进度和完成提醒", this::notifications);
        card(R.drawable.ic_guide, "上手指南", "了解如何开始和导出", this::guide);
        dialog.show();
    }

    void open(Group focus) {
        start("高级设置");
        selected = focus;
        populate();
        dialog.show();
        scroll.getViewTreeObserver()
                .addOnWindowFocusChangeListener(
                        focused -> {
                            if (focused && dialog.isShowing() && engine == ui.engine) refresh();
                        });
        position(focus);
    }

    private void position(Group focus) {
        if (focus != null)
            scroll.post(
                    () -> {
                        View header = headings.get(focus);
                        if (header != null) scroll.scrollTo(0, header.getTop());
                    });
    }

    private void refresh() {
        for (Runnable r : refreshers) r.run();
    }

    private void populate() {
        headings.clear();
        refreshers.clear();
        column.removeAllViews();
        for (Group g : Group.values()) {
            LinearLayout header = ui.row();
            ui.pad(header,t.inset,t.gutter);
            boolean active = selected == g;
            header.setBackground(
                    ui.shape(
                            active ? t.ACCENTBG : t.CARD,
                            t.radiusCard,
                            t.LINE));
            int symbol=g==Group.SECURITY?R.drawable.ic_privacy:g==Group.MODEL?R.drawable.ic_capability:
                    g==Group.EXTENSIONS?R.drawable.ic_stack:g==Group.TOOLS?R.drawable.ic_terminal:R.drawable.ic_folder;
            header.addView(ui.vector(symbol,active?t.ACCENT:t.MUTED,21),ui.lp(22,22));
            header.addView(new View(ui),ui.lp(t.inset,1));
            LinearLayout title = ui.col();
            ui.weight(header, title);
            title.addView(ui.label(g.title, 16, active ? t.ACCENT : t.TEXT, true));
            ui.spacer(title, t.tiny);
            TextView summary = ui.label("", 12, t.MUTED, false);
            title.addView(summary);
            refreshers.add(() -> summary.setText(summary(g)));
            TextView expand = ui.label(active ? "−" : "＋", 20, t.ACCENT, true);
            header.addView(expand);
            header.setFocusable(true);
            ui.ripple(header, t.radiusCard);
            header.setOnClickListener(
                    v -> {
                        selected = active ? null : g;
                        populate();
                        position(g);
                    });
            headings.put(g, header);
            column.addView(header);
            ui.spacer(column, t.gap);
            if (!active) continue;
            if (g == Group.SECURITY) rootCard();
            TextView test =
                    ui.chip(
                            "一键检测本组",
                            14,
                            t.BG,
                            t.ACCENT,
                            () -> {
                                if (!ui.allow(Operation.DIAGNOSTICS)) return;
                                dialog.dismiss();
                                new DiagnosticsPanel(ui).group(g);
                            });
            test.setContentDescription(g.title + " · 一键检测本组");
            column.addView(test);
            ui.spacer(column, t.tiny);
            column.addView(
                    ui.label(
                            g.remote() ? "先做本地校验，确认后再发送短请求。" : "仅在本机检查，不联网，不消耗 token。",
                            12,
                            t.MUTED,
                            false));
            ui.spacer(column, t.inset);
            switch (g) {
                case SECURITY:
                    security();
                    break;
                case MODEL:
                    model();
                    break;
                case EXTENSIONS:
                    extensions();
                    break;
                case TOOLS:
                    tools();
                    break;
                case WORKSPACE:
                    workspace();
                    break;
            }
            ui.spacer(column, t.inset);
        }
        refresh();
    }

    private String summary(Group group) {
        Profile p = engine.preferences();
        switch (group) {
            case SECURITY:
                return (p == null ? "未配置" : UiOptions.scope(ui, p.scope))
                        + " · Root "
                        + (!engine.allowTermuxSu()
                                ? "已关"
                                : RootGate.current(engine).step == RootGate.Step.READY
                                        ? "条件满足"
                                        : "受限");
            case MODEL:
                return p == null
                        ? "连接服务商并选择模型"
                        : p.model
                                + " · "
                                + p.effort
                                + (p.fastMode ? " · Fast" : "")
                                + (p.websocket ? " · WSS" : " · SSE");
            case EXTENSIONS:
                return "搜索" + (p != null && p.liveSearch ? "已请求" : "已关") + " · 绘图、语音与插件";
            case TOOLS:
                return "Python、Node、Termux · " + engine.kit.layer.sdk.label();
            default:
                return engine.project + " · " + (engine.kit.shared() ? "公共目录" : "私有目录");
        }
    }

    private void launch(Runnable action) {
        if (!ui.live() || engine != ui.engine) return;
        dialog.dismiss();
        action.run();
    }

    private void link(String name, Runnable action) {
        TextView link=ui.chip(name,14,t.ACCENT,t.CARD,()->launch(action));
        ui.decorate(link,R.drawable.ic_arrow,t.ACCENT,14);
        link.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        column.addView(link);
        ui.spacer(column, t.gap);
    }

    private LinearLayout info(
            String title, String badge, String brief, String use, String when, String note) {
        return info(title, () -> badge, brief, use, when, note);
    }

    private LinearLayout info(
            String title,
            Supplier<String> badge,
            String brief,
            String use,
            String when,
            String note) {
        LinearLayout outer = ui.col();
        outer.setBackground(ui.shape(t.CARD, t.radiusCard, t.LINE));
        ui.pad(outer,t.inset,t.inset);
        LinearLayout tap = ui.col(), head = ui.row();
        TextView name = ui.label(title, 15, t.TEXT, true);
        ui.weight(head, name);
        TextView state = ui.label("", 12, t.ACCENT, true);
        refreshers.add(() -> state.setText(badge.get()));
        ui.pad(state, t.gap, t.tiny);
        state.setBackground(ui.shape(t.ACCENTBG, t.radiusSmall, 0));
        head.addView(state);
        TextView arrow = ui.label("  ⌄", 14, t.MUTED, true);
        head.addView(arrow);
        tap.addView(head);
        ui.spacer(tap, t.tiny);
        tap.addView(ui.label(brief, 13, t.MUTED, false));
        tap.setFocusable(true);
        ui.ripple(tap, t.radiusSmall);
        outer.addView(tap);
        LinearLayout more = ui.col();
        more.setVisibility(View.GONE);
        String[] titles = {"使用方式", "适用场景", "注意事项"}, values = {use, when, note};
        for (int i = 0; i < 3; i++) {
            ui.spacer(more,t.inset);
            more.addView(ui.label(titles[i], 12, t.ACCENT, true));
            more.addView(ui.label(values[i], 13, t.TEXT, false));
        }
        tap.setOnClickListener(
                v -> {
                    boolean show = more.getVisibility() == View.GONE;
                    more.setVisibility(show ? View.VISIBLE : View.GONE);
                    arrow.setText(show ? "  ⌃" : "  ⌄");
                });
        outer.addView(more);
        column.addView(outer);
        ui.spacer(column, t.gap);
        return outer;
    }

    private TextView action(LinearLayout card, String name, Runnable run) {
        ui.spacer(card, t.gap);
        TextView button=ui.chip(name,14,t.ACCENT,t.ACCENTBG,()->launch(run));
        card.addView(button);
        return button;
    }

    private void rootCard() {
        LinearLayout root =
                info(
                        "Root 转接",
                        () -> {
                            RootGate gate = RootGate.current(engine);
                            return !gate.on
                                    ? "已关闭"
                                    : gate.step == RootGate.Step.READY ? "条件满足" : "受限";
                        },
                        "允许可信任务通过 Termux 调用外部工具。",
                        "打开转接并核对下方三项，系统授权仍由你确认。",
                        "必须使用 Termux 中的外部工具时。",
                        "不改变内核限制。无需 Root 即可使用内置 Python、Node 和 SDK。");
        Switch toggle = new Switch(ui);
        DeliveryPanel.tint(toggle,t);
        toggle.setText("允许 Root 转接");
        toggle.setTextColor(t.TEXT);
        toggle.setMinHeight(ui.dp(48));
        root.addView(toggle);
        TextView detail = ui.label("", 13, t.TEXT, false), why = ui.label("", 13, t.AMBER, false);
        root.addView(detail);
        ui.spacer(root, t.gap);
        root.addView(why);
        ui.spacer(root, t.gap);
        TextView fix = ui.chip("", 13, t.ACCENT, t.FIELD, () -> repair(RootGate.current(engine)));
        root.addView(fix);
        refreshers.add(
                () -> {
                    RootGate gate = RootGate.current(engine);
                    boolean missing=engine.kit.missing("su");
                    toggle.setEnabled(!missing);
                    toggle.setChecked(gate.on);
                    detail.setText(gate.detail());
                    why.setText(missing?"未找到 su，无法转接。恢复 Root 环境后重新快检。":gate.reason());
                    why.setTextColor(gate.step == RootGate.Step.READY ? t.accentInk : t.AMBER);
                    fix.setText(gate.action());
                    fix.setVisibility(gate.step == RootGate.Step.ENABLE ? View.GONE : View.VISIBLE);
                });
        toggle.setOnCheckedChangeListener(
                (button, value) -> {
                    if (value == engine.allowTermuxSu()) return;
                    toggle.setChecked(engine.allowTermuxSu());
                    ui.toggleRoot(this::refresh);
                });
    }

    void repair(RootGate gate) {
        switch (gate.step) {
            case ENABLE:
                ui.toggleRoot(
                        () -> {
                            if (dialog != null && dialog.isShowing()) refresh();
                            else new SettingsSheet(ui).open(Group.SECURITY);
                        });
                break;
            case SESSION:
                if (engine.profile == null) form(0);
                else ui.permissionDialog();
                break;
            default:
                if (dialog != null) dialog.dismiss();
                new SettingsSheet(ui).open(Group.TOOLS);
        }
    }

    static boolean battery(android.content.Context context) {
        try {
            android.os.PowerManager pm = context.getSystemService(android.os.PowerManager.class);
            return pm != null && pm.isIgnoringBatteryOptimizations(context.getPackageName());
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    void notifications() {
        systemPage(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS);
    }

    void batteryGuide() {
        BottomSheet guide=new BottomSheet(ui,"允许 PocketCode 后台运行","返回",false);
        guide.message(
                        "在电池优化里选择全部应用，找到 PocketCode，按需选择不优化。长任务可能增加耗电。\n\n"
                            + "ColorOS 可在应用耗电管理允许后台活动。HyperOS 可选省电策略无限制。OriginOS 可查看后台高耗电。\n\n"
                            + "如有自启动管理，可允许自启动，在最近任务里锁定应用。菜单名随系统版本变化。");
        guide.action("打开电池优化",t.ACCENT,()->{
                            try {
                                ui.startActivity(
                                        new Intent(
                                                android.provider.Settings
                                                        .ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                            } catch (RuntimeException e) {
                                systemPage(
                                        android.provider.Settings
                                                .ACTION_APPLICATION_DETAILS_SETTINGS);
                            }
        });
        guide.action("应用信息",t.CARD,()->systemPage(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS));
        guide.show();
    }

    private void longTasks() {
        LinearLayout card =
                info(
                        "后台保活与长任务",
                        () -> battery(ui) ? "已豁免电池优化" : "受系统电池策略管理",
                        "运行时续期，停止或完成后释放。",
                        "长任务可按需调整后台限制。",
                        "熄屏运行和网络切换。",
                        "厂商可能暂停应用。检查状态不会自动重发任务。");
        action(card, "电池优化与自启动指引", this::batteryGuide);
        Switch toggle = new Switch(ui);
        DeliveryPanel.tint(toggle,t);
        toggle.setText("网络恢复或返回前台时检查进度");
        toggle.setTextColor(t.TEXT);
        toggle.setMinHeight(ui.dp(48));
        toggle.setChecked(engine.autoHealth());
        toggle.setOnCheckedChangeListener((button, on) -> engine.autoHealth(on));
        card.addView(toggle);
    }

    private void security() {
        longTasks();
        link("项目规则、测试和交接提醒", ui::ruleDialog);
        info(
                "公共文件",
                () -> StorageAccess.granted(ui) ? "已授权" : "未授权",
                "控制对共享下载目录的访问。",
                "在存储目录中按需授权。",
                "与文件管理器共用项目。",
                "其他应用也可能访问这些文件，私有模式无需授权。");
        LinearLayout installs =
                info(
                        "安装来源", () -> GroupChecks.installs(ui) ? "已允许" : "未授权",
                        "允许把项目构建的 APK 交给系统安装器。", "前往系统页按需允许此来源。",
                        "在本机试用自己的构建产物。", "请仅安装可信文件，安装仍需你确认。");
        action(
                installs,
                "管理安装来源",
                () -> systemPage(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES));
        LinearLayout keys =
                info(
                        "清除当前密钥",
                        engine.configured() ? "已配置" : "未配置",
                        "移除本机保存的密钥。",
                        "在服务商编辑页替换密钥，或清除已保存的密钥。",
                        "不再使用此账号时。",
                        "清除后需重新填写，密钥不会写进项目。 ");
        action(
                keys,
                "清除密钥",
                () ->
                        confirm(
                                ui.getString(R.string.erase_confirm),
                                ui.getString(R.string.erase_hint),
                                () -> {
                                    if(engine.providerBusy(engine.providers.activeId))ui.toast("密钥正在使用，请先结束该服务商的任务");
                                    else if (ui.allow(Operation.ENGINE)) engine.eraseKey();
                                }));
    }

    void filePermission() {
        if (!StorageAccess.request(ui)) ui.toast("请在系统应用设置中开启文件访问，或改用私有工作区。");
    }

    void systemPage(String name) {
        try {
            Intent i = new Intent(name);
            if (android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS.equals(name))
                i.putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ui.getPackageName());
            else i.setData(Uri.parse("package:" + ui.getPackageName()));
            ui.startActivity(i);
        } catch (RuntimeException unavailable) {
            ui.toast("请打开系统应用信息，选择 PocketCode 管理授权。");
        }
    }

    private String enabled(boolean value) {
        return value ? "已请求" : "已关闭";
    }

    private void model() {
        link("连接、加速与服务商默认权限", () -> form(4));
        DiagnosticsPanel d = new DiagnosticsPanel(ui);
        LinearLayout advanced =
                info(
                        "高级连接诊断",
                        "需确认",
                        "单独运行原有原生连接检查或多轮回声测试。",
                        "选好测试类型，确认费用后启动。",
                        "定位兼容性或缓存问题。",
                        "比本组短请求消耗更高。诊断数据在本机查看。");
        action(advanced, "原生连接检查", d::checkConnection);
        action(advanced, "高级回声测试", d::probe);
        action(advanced, "查看原生报告", () -> d.report(true));
        action(advanced, "查看回声报告", () -> d.report(false));
    }

    private void extensions() {
        Profile p = engine.preferences();
        LinearLayout web = info("联网搜索与绘图",
                "搜索" + enabled(p != null && p.liveSearch) + " · 绘图" + enabled(p != null && p.imageGeneration),
                "能力由服务商决定，可能额外计费。", "在下方配置扩展请求。",
                "需要外部资料或生成图片时。", Profile.IMAGE_LIMIT);
        action(web, "配置搜索、绘图与审查工具", () -> form(1));
        info("实时语音", "暂不支持", "尚未接入录音与播放。", "可使用系统输入法听写文字。", "语音输入草稿。", Profile.VOICE_LIMIT);
        LinearLayout tools =
                info(
                        "技能、插件与审查",
                        "按项目",
                        "管理技能、MCP 服务器和审查配置。",
                        "选择技能或编辑项目插件。",
                        "为可信项目提供额外工具。",
                        "第三方服务可能读取项目内容。本组检测只校验配置。");
        action(tools, "技能", ui::skillPanel);
        action(tools, "插件与 MCP", ui::mcpManager);
    }

    private void tools() {
        LinearLayout py =
                info(
                        "Python 与 pip",
                        engine.kit.missing("python3","pip","pip3")?"依赖缺失 · 修复后重新快检":"项目隔离",
                        "普通安装保存在本项目对应的私有目录。",
                        "用 python3 -m pip install 安装纯 Python 包。用 python3 -m venv \"$PC_VENV\""
                                + " 创建私有环境，再用 . \"$PC_VENV/bin/activate\" 激活。",
                        "不同项目需要同名包的不同版本。",
                        "公共目录不建软链。旧共享包不自动导入，可用本地 wheel 离线安装。");
        action(py, "为当前项目安装包", () -> packageEntry(true))
                .setEnabled(!engine.kit.missing("python3","pip","pip3"));
        LinearLayout node =
                info(
                        "Node 与 npm",
                        engine.kit.missing("node","npm")?"依赖缺失 · 修复后重新快检":"内置",
                        "运行脚本和管理纯 JS 依赖。",
                        "用 node 或 npm test 启动。",
                        "前端与脚本项目。",
                        "公共目录禁用命令软链，默认跳过生命周期脚本。");
        action(node, "安装私有 JS 工具", () -> packageEntry(false))
                .setEnabled(!engine.kit.missing("node","npm"));
        LinearLayout sdk =
                info(
                        "Android SDK 36",
                        engine.kit.layer.sdk.label(),
                        "提供 JDK 17 和本地构建验签。",
                        "在线下载或导入离线组件。",
                        "构建原生 Android APK。",
                        "使用已验签的内置工具，组件与平台通过构建检查后才标为就绪。");
        action(sdk, "管理 SDK", ui::sdkMenu);
        LinearLayout term =
                info(
                        "Termux",
                        engine.kit.absentTermux() ? "未安装" : "待复核",
                        "仅在需要外部工具时使用。",
                        "在权限与安全中核对三项转接条件。",
                        "需要额外编译器时。",
                        "本组检测不请求 Root。单独复核可能需要授权。");
        action(term, "复核并更新项目环境说明", ui::initAgents)
                .setEnabled(!engine.kit.missing("Termux"));
        LinearLayout ops =
                info(
                        "运行库维护",
                        "本机",
                        "核验安装、切换镜像或更新工具。",
                        "从快照恢复，或独立更新管理器。",
                        "修复组件或更新脚本。",
                        "安装和更新可能联网，恢复前请核对提示。");
        action(ops, "运行库与镜像", this::runtime);
        action(ops, "编辑 AGENTS.md", ui::editAgentsMd);
        action(ops, "导入崩溃日志", ui::crashMenu);
    }

    private void gitImport() {
        if (!ui.allow(Operation.BROWSE)) return;
        LinearLayout box = ui.col();
        ui.pad(box, t.inset, t.inset);
        box.addView(
                ui.label(
                        "读取默认分支最新快照，导入新项目。不会同步历史或保存令牌。仅向你填写的 HTTPS 主机发送一次性凭据，请使用只读令牌。",
                        13,
                        t.MUTED,
                        false));
        EditText url = ui.field(box, "仓库 HTTPS 地址", "", "https://…", false);
        EditText name = ui.field(box, "新项目名", "", "", false);
        EditText account = ui.field(box, "Git 用户名", "", "", false);
        EditText token = ui.field(box, "个人访问令牌", "", "", true);
        token.setSaveEnabled(false);
        token.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        BottomSheet prompt=new BottomSheet(ui,"私有仓库 · 一次性导入","取消",false);
        prompt.body.addView(box);
        TextView connect=prompt.action("连接并导入",t.ACCENT,()->{});
        prompt.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        prompt.setOnDismissListener(d -> token.getText().clear());
        prompt.show();
        connect
                .setOnClickListener(
                        v -> {
                            if (engine!=ui.engine || !ui.canCreateProject()) return;
                            String project = ui.val(name),
                                    address = ui.val(url),
                                    user = ui.val(account),
                                    secret = ui.val(token);
                            if (!engine.safeProjectText(project)
                                    || secret.isEmpty()
                                    || !engine.safeProjectText(address)) {
                                ui.toast("请检查项目名和 Git 专用令牌");
                                return;
                            }
                            try {
                                GitImport.remote(address);
                            } catch (Exception invalid) {
                                ui.toast(invalid.getMessage());
                                return;
                            }
                            Set<String> keys = engine.exportKeys();
                            if (keys.contains(secret)) {
                                ui.toast("请勿使用模型密钥");
                                return;
                            }
                            prompt.dismiss();
                            dialog.dismiss();
                            NativeKit dest = engine.creationRoot(false);
                            engine.createProject(dest,project,
                                    "正在导入私库快照",
                                    () ->
                                            GitImport.fetch(
                                                    new Workspaces(dest),
                                                    project,
                                                    address,
                                                    user,
                                                    secret,
                                                    keys),
                                    created -> {},ui::toast);
                        });
    }

    private void workspace() {
        LinearLayout space =
                info(
                        "工作区",
                        engine.kit.shared() ? "公共下载 · 兼容" : "内部原生 · 推荐",
                        "管理项目、存储与历史文件。",
                        "切换目录前先保存工作。",
                        "管理多个项目或恢复历史版本。",
                        "切换目录保留原文件，导出前请检查隐私。");
        action(space, "切换存储目录", this::storage);
        action(space, "从 Git 私库导入", this::gitImport);
        action(space, "检查点", ui::openCheckpoints);
        LinearLayout usage =
                info(
                        "上下文与用量",
                        engine.s.totalInputTokens >= 0 ? "已有记录" : "暂无记录",
                        "查看回合统计和压缩阈值。",
                        "点对话页的用量数字查看详情，或在此修改预算。",
                        "长对话接近模型窗口时。",
                        "手动压缩需要请求服务商，可能计费。");
        action(usage, "上下文预算", () -> form(2));
        action(usage, "性能记录", () -> new DiagnosticsPanel(ui).telemetry());
        link("本机诊断记录", () -> ui.showText("本机诊断记录",
                engine.safeText(engine.status) + "\n" + engine.diagnostics(), true));
    }

    void guide() {
        start(ui.getString(R.string.getting_started));
        card(
                R.drawable.ic_connection,
                ui.getString(R.string.settings_guide_01),
                ui.getString(R.string.settings_guide_02),
                null);
        card(
                R.drawable.ic_clip,
                ui.getString(R.string.settings_guide_03),
                ui.getString(R.string.settings_guide_04),
                null);
        card(
                R.drawable.ic_privacy,
                ui.getString(R.string.settings_guide_05),
                ui.getString(R.string.settings_guide_06),
                null);
        card(
                R.drawable.ic_folder,
                ui.getString(R.string.settings_guide_07),
                ui.getString(R.string.settings_guide_08),
                this::storage);
        dialog.show();
    }

    private void theme() {
        start("主题风格");
        String selected = engine.settings.text("appearance", "system");
        ThemeTokens.Palette current = ThemeTokens.Palette.from(engine.settings.text(ThemeTokens.Palette.PREF, ""));
        LinearLayout colors = group("内置主色");
        for (ThemeTokens.Palette p : ThemeTokens.Palette.values()) {
            ThemeTokens sample = p.tokens(t.dark);
            boolean active = !"custom".equals(selected) && current == p;
            LinearLayout line = ui.row();
            ui.pad(line, t.inset, t.tiny);
            line.setMinimumHeight(ui.dp(48));
            View swatch = new View(ui);
            swatch.setBackground(ui.shape(sample.ACCENT, 12, 0));
            line.addView(swatch, ui.lp(22,22));
            TextView name = ui.label(p.label, 15, active ? t.accentInk : t.TEXT, active);
            ui.pad(name, t.inset, 0);
            ui.weight(line, name);
            if (active) {
                line.setBackground(ui.shape(sample.ACCENTBG, t.radiusSmall, 0));
                line.addView(ui.vector(R.drawable.ic_check, sample.accentInk, 18), ui.lp(20,20));
            }
            line.setSelected(active);
            line.setContentDescription(p.label + (active ? "，使用中" : ""));
            line.setFocusable(true);
            ui.ripple(line, t.radiusSmall);
            line.setOnClickListener(v -> {
                if (active || !ui.live()) return;
                dialog.dismiss();
                engine.settings.put(ThemeTokens.Palette.PREF, p.id);
                apply("custom".equals(selected) ? "system" : selected, null);
            });
            colors.addView(line);
        }
        LinearLayout modes = group("明暗模式");
        String[] labels = {ui.getString(R.string.system_mode), ui.getString(R.string.light_mode),
                ui.getString(R.string.dark_mode)};
        String[] ids = {"system", "light", "dark"};
        String[] hints = {ui.getString(R.string.settings_theme_01), ui.getString(R.string.settings_theme_03),
                ui.getString(R.string.settings_theme_02)};
        for (int i = 0; i < ids.length; i++) {
            String mode = ids[i];
            entry(modes, R.drawable.ic_palette, labels[i] + (mode.equals(selected)
                    ? ui.getString(R.string.settings_theme_04) : ""), hints[i], () -> apply(mode, null));
        }
        ui.spacer(column, t.gap);
        card(
                R.drawable.ic_folder,
                ui.getString(R.string.custom_mode)
                        + (selected.equals("custom")
                                ? ui.getString(R.string.settings_theme_04)
                                : ""),
                ui.getString(R.string.settings_theme_05),
                () -> {
                    try {
                        ui.startActivityForResult(
                                new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                        .addCategory(Intent.CATEGORY_OPENABLE)
                                        .setType("*/*"),
                                80);
                    } catch (RuntimeException ex) {
                        ui.toast(ui.getString(R.string.main_request_name_11));
                    }
                });
        card(R.drawable.ic_controls, "常用偏好", "通知、确认、常用语与发送方式", this::preferences);
        dialog.show();
    }

    private void apply(String mode, String json) {
        if (json != null) engine.settings.put("skin", json);
        engine.settings.put("appearance", mode);
        engine.flushDraft();
        ui.recreate();
    }

    void importSkin(Uri uri) {
        engine.net.execute(
                () -> {
                    String json = null;
                    try (InputStream in = ui.getContentResolver().openInputStream(uri)) {
                        String raw = new String(NativeKit.read(in, 8192), StandardCharsets.UTF_8);
                        ThemeTokens.parse(raw, ui.systemDark());
                        json = raw;
                    } catch (Exception ignored) {
                    }
                    String accepted = json;
                    ui.mainPost(
                            () -> {
                                if (accepted == null) {
                                    ui.toast(ui.getString(R.string.settings_import_skin_01));
                                    apply("system", "");
                                } else apply("custom", accepted);
                            });
                });
    }

    private void chooseStorage(String kind) {
        if (ui.allow(Operation.STORAGE)) {
            engine.chooseStorage(kind);
            dialog.dismiss();
        }
    }

    private void migrate() {
        if (!ui.allow(Operation.STORAGE)) return;
        String owner = engine.projectKey();
        confirm(
                "复制「" + engine.project + "」到内部？",
                "原件和历史对话保留。复制项目文件，不带外部 Git 仓库、钩子、提交历史和 .codex 配置。同名时自动另起项目名，含链接或文件变化时取消。只迁移你信任的项目。",
                () -> {
                    if (ui.allow(Operation.STORAGE) && owner.equals(engine.projectKey())) {
                        dialog.dismiss();
                        engine.migrate();
                    }
                });
    }

    void storage() {
        if (!ui.allow(Operation.BROWSE)) return;
        engine.refreshStorage();
        start(ui.getString(R.string.workspace_title));
        boolean allowed = StorageAccess.granted(ui);
        ProviderStore.Entry entry = engine.activeProvider();
        String path =
                "Download/PocketCode/"
                        + (entry == null
                                ? ui.getString(R.string.settings_storage_01)
                                : entry.directory)
                        + "/";
        String current =
                engine.kit.shared()
                        ? ui.getString(R.string.settings_storage_02) + path
                        : engine.kit.storage.equals(WorkspaceBinding.LEGACY)
                                ? ui.getString(R.string.settings_storage_03)
                                : ui.getString(R.string.files_02);
        column.addView(
                ui.label(ui.getString(R.string.settings_storage_04) + current, 15, t.ACCENT, true));
        ui.spacer(column, t.gap);
        column.addView(ui.label(ui.getString(R.string.settings_storage_05), 13, t.MUTED, false));
        ui.spacer(column, t.inset);
        card(
                R.drawable.ic_privacy,
                allowed
                        ? ui.getString(R.string.settings_storage_06)
                        : ui.getString(R.string.permission_action),
                allowed
                        ? ui.getString(R.string.settings_storage_07)
                        : ui.getString(R.string.settings_storage_08),
                () -> {
                    // A permission grant alone never selects a different workspace.
                    if (!StorageAccess.request(ui))
                        ui.toast(ui.getString(R.string.settings_storage_09));
                });
        if (entry != null)
            card(
                    R.drawable.ic_folder,
                    ui.getString(R.string.public_action),
                    path + ui.getString(R.string.settings_storage_10),
                    () -> {
                        if (allowed) chooseStorage(WorkspaceBinding.PUBLIC);
                        else {
                            ui.toast("请先授权，再选择公共下载目录");
                            filePermission();
                        }
                    });
        if (entry == null)
            card(
                    R.drawable.ic_connection,
                    ui.getString(R.string.settings_storage_11),
                    ui.getString(R.string.settings_storage_12),
                    () -> form(0));
        card(
                R.drawable.ic_privacy,
                ui.getString(R.string.private_action),
                ui.getString(R.string.settings_storage_13),
                () -> chooseStorage(WorkspaceBinding.PRIVATE));
        if (engine.kit.shared())
            card(R.drawable.ic_folder, "一键迁移到内部工作区", "复制当前项目，保留公共原件。", this::migrate);
        if (engine.hasLegacy())
            card(
                    R.drawable.ic_history,
                    ui.getString(R.string.legacy_action),
                    ui.getString(R.string.settings_storage_14),
                    () -> chooseStorage(WorkspaceBinding.LEGACY));
        if (entry != null && allowed)
            card(
                    R.drawable.ic_history,
                    ui.getString(R.string.attach_action),
                    ui.getString(R.string.settings_storage_15),
                    () -> {
                        List<String> names = engine.unboundFolders();
                        if (names.isEmpty()) {
                            ui.toast(ui.getString(R.string.settings_storage_16));
                            return;
                        }
                        BottomSheet.choose(ui,
                                ui.getString(R.string.attach_action),
                                names,
                                i -> {
                                    String name = names.get(i);
                                    confirm(
                                            ui.getString(R.string.settings_storage_17)
                                                    + name
                                                    + "」？",
                                            ui.getString(R.string.settings_storage_18),
                                            () -> {
                                                if (!ui.allow(Operation.STORAGE)) return;
                                                if (!engine.recoverFolder(name))
                                                    ui.toast(
                                                            ui.getString(
                                                                    R.string.settings_storage_19));
                                                else ui.projects();
                                            });
                                });
                    });
        dialog.show();
    }
}
