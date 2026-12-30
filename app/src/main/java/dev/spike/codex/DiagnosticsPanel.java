package dev.spike.codex;

import android.widget.*;

import dev.spike.codex.GroupChecks.Group;

import org.json.JSONObject;

final class DiagnosticsPanel {
    private final MainActivity ui;
    private final SessionRunner engine;

    DiagnosticsPanel(MainActivity ui) {
        this.ui = ui;
        engine = ui.engine;
    }

    void group(Group group) {
        if (!ui.allow(Operation.DIAGNOSTICS) || engine != ui.engine) return;
        Profile selected = engine.preferences();
        String key = group.remote() ? engine.key : "";
        String owner = engine.projectKey();
        ProviderStore.Entry entry = engine.activeProvider();
        Profile base = entry == null ? null : entry.profile;
        GroupChecks.Local local = GroupChecks.local(engine);
        ui.toast("正在检查 · " + group.title);
        engine.readOnly(
                "本组检查",
                () -> GroupChecks.inspect(group, local, selected, key),
                plan -> {
                    if (!ui.live() || ui.engine != engine || !owner.equals(engine.projectKey()))
                        return;
                    GroupChecks.Report r =
                            group == Group.SECURITY
                                    ? GroupChecks.permissions(
                                            RootGate.current(engine),
                                            GroupChecks.notifications(ui),
                                            SettingsSheet.battery(ui),
                                            StorageAccess.granted(ui),
                                            GroupChecks.installs(ui))
                                    : GroupChecks.summary(plan);
                    showGroup(plan, r, selected, base, key, owner, plan.ready());
                });
    }

    private void showGroup(
            GroupChecks.Plan plan,
            GroupChecks.Report report,
            Profile selected,
            Profile base,
            String key,
            String owner,
            boolean consent) {
        if (!ui.live() || engine != ui.engine || !owner.equals(engine.projectKey())) return;
        Group group = plan.group;
        SettingsSheet settings = new SettingsSheet(ui);
        ScrollView scroll = new ScrollView(ui);
        LinearLayout box = ui.col();
        scroll.addView(box);
        ui.pad(box, ui.tokens.section, ui.tokens.gap);
        TextView result=ui.label(report.plain(),14,ui.tokens.TEXT,false);
        result.setBackground(ui.shape(ui.tokens.CARD,ui.tokens.radiusCard,ui.tokens.LINE));
        ui.pad(result,ui.tokens.inset,ui.tokens.inset);
        result.setTextIsSelectable(true);
        box.addView(result);
        BottomSheet dialog =
                ui.dialog(R.drawable.ic_usage)
                        .setTitle(group.title + " · 检测结果")
                        .setView(scroll)
                        .setNegativeButton("关闭", null)
                        .create();
        java.util.function.BiConsumer<String, Runnable> action =
                (label, fn) -> {
                    ui.spacer(box, ui.tokens.gap);
                    box.addView(
                            ui.chip(
                                    label,
                                    14,
                                    ui.tokens.ACCENT,
                                    ui.tokens.FIELD,
                                    () -> {
                                        dialog.dismiss();
                                        if (ui.live() && engine == ui.engine) fn.run();
                                    }));
                };
        if (!report.fixes.isEmpty())
            action.accept(
                    "一键关闭不生效项 · " + GroupChecks.names(report.fixes),
                    () -> {
                        if (!owner.equals(engine.projectKey())) {
                            ui.toast("项目已切换，请重新检测");
                            return;
                        }
                        if (report.fixes.contains(GroupChecks.Fix.ROOT)) {
                            RootGate gate = RootGate.current(engine);
                            if (!gate.on || gate.step == RootGate.Step.READY) {
                                ui.toast("权限已变化，请重新检测");
                                return;
                            }
                            engine.setAllowTermuxSu(false);
                        } else if (base == null
                                || engine.preferences() != selected
                                || !engine.key.equals(key)
                                || !engine.stageProfile(
                                        base, GroupChecks.disabled(base, report.fixes))) {
                            ui.toast("设置已变化，请重新检测");
                            return;
                        }
                        ui.toast(
                                "已关闭 "
                                        + GroupChecks.names(report.fixes)
                                        + (engine.busyNow() ? "，将在下一轮生效" : ""));
                    });
        if (!consent
                && group == Group.EXTENSIONS
                && selected != null
                && selected.imageGeneration
                && !report.fixes.contains(GroupChecks.Fix.IMAGE)
                && report.drawingUnverified) {
            action.accept(
                    "暂时关闭绘图",
                    () -> {
                        if (owner.equals(engine.projectKey())
                                && engine.preferences() == selected
                                && base != null
                                && engine.stageProfile(
                                        base,
                                        GroupChecks.disabled(
                                                base, java.util.EnumSet.of(GroupChecks.Fix.IMAGE))))
                            ui.toast("已关闭绘图" + (engine.busyNow() ? "，将在下一轮生效" : ""));
                        else ui.toast("设置已变化，请重新检测");
                    });
        }
        if (group == Group.SECURITY) {
            if (!GroupChecks.notifications(ui)) action.accept("去开启通知", settings::notifications);
            if (!SettingsSheet.battery(ui)) action.accept("电池优化与后台运行", settings::batteryGuide);
            if (!StorageAccess.granted(ui)) action.accept("管理公共文件权限", settings::filePermission);
            if (!GroupChecks.installs(ui))
                action.accept(
                        "管理安装来源",
                        () ->
                                settings.systemPage(
                                        android.provider.Settings
                                                .ACTION_MANAGE_UNKNOWN_APP_SOURCES));
            RootGate gate = RootGate.current(engine);
            if (gate.on && gate.step != RootGate.Step.READY)
                action.accept(gate.action(), () -> settings.repair(gate));
        }
        if (consent) {
            ui.spacer(box, ui.tokens.inset);
            box.addView(ui.label(plan.consent(), 13, ui.tokens.MUTED, false));
            action.accept(
                    "发送短请求",
                    () -> {
                        if (engine.preferences() != selected
                                || !key.equals(engine.key)
                                || !owner.equals(engine.projectKey())) {
                            ui.toast("配置已变化，请重新检测");
                            return;
                        }
                        BottomSheet progress =
                                ui.dialog(R.drawable.ic_usage)
                                        .setTitle("正在验证").setMessage(group.title)
                                        .setCancelable(false)
                                        .setNegativeButton("停止", (a, b) -> engine.cancelGroup())
                                        .show();
                        engine.confirmGroup(
                                plan,
                                r -> {
                                    if (!ui.live()) return;
                                    progress.dismiss();
                                    showGroup(plan, r, selected, base, key, owner, false);
                                });
                    });
        }
        action.accept(
                "一键去设置",
                () -> {
                    if (group == Group.WORKSPACE) settings.storage();
                    else if (group.remote() && !engine.configured())
                        ui.editProvider(
                                engine.activeProvider() == null
                                        ? null
                                        : engine.activeProvider().id);
                    else settings.open(group);
                });
        if (!consent) action.accept("重新检测", () -> group(group));
        if (group == Group.TOOLS)
            action.accept("查看工具明细", () -> ui.showText("本机工具", plan.text, false));
        dialog.show();
    }

    void report(boolean cli) {
        String data = cli ? engine.cliReport : engine.report;
        if (data.isEmpty()) ui.toast(ui.getString(R.string.diagnose_open_09));
        else ui.showText(cli ? "原生连接报告" : "回声报告", data, true);
    }

    private boolean readyForCheck() {
        if (!ui.allow(Operation.PROBE) || engine != ui.engine) return false;
        if (engine.configured()) return true;
        ui.editProvider(engine.activeProvider() != null ? engine.activeProvider().id : null);
        return false;
    }

    void checkConnection() {
        if (!readyForCheck()) return;
        Profile selected = engine.profile;
        String text =
                selected.labelHost()
                        + "\n"
                        + selected.model
                        + ui.getString(R.string.diagnose_check_connection_01);
        ui.dialog(R.drawable.ic_usage)
                .setTitle(ui.getString(R.string.diagnose_check_connection_02))
                .setMessage(text)
                .setNegativeButton(ui.getString(R.string.cancel), null)
                .setPositiveButton(
                        ui.getString(R.string.diagnose_check_connection_03),
                        (d, w) -> {
                            if (ui.allow(Operation.PROBE) && engine.profile == selected)
                                engine.checkConnection(
                                        v -> {
                                            if (ui.live() && ui.hasWindowFocus())
                                                ui.showText(
                                                        ui.getString(R.string.diagnose_open_10),
                                                        v,
                                                        true);
                                        });
                        })
                .show();
    }

    void doctor() {doctor(false);}

    private void doctor(boolean deep) {
        if(!ui.allow(Operation.PROBE) || engine!=ui.engine)return;
        String owner=engine.projectKey();
        long start=System.nanoTime();
        engine.doctor(deep,report->{
            if(!ui.live() || engine!=ui.engine || !owner.equals(engine.projectKey()))return;
            BottomSheet sheet=new BottomSheet(ui,deep?"深度实测":"本机快检");
            int passed=0,paths=0;
            StringBuilder problems=new StringBuilder();
            boolean sdkReported=false;
            for(ToolchainProbe.Row row:report.rows){
                if(row.status==ToolchainProbe.Status.PASS)passed++;
                if(row.status==ToolchainProbe.Status.PATH_ONLY)paths++;
                if(row.hardMissing() && ToolchainProbe.SDK.equals(row.source)){
                    if(!sdkReported)problems.append("Android SDK 36 · 组件缺失或损坏\n影响 APK 构建和验签。在工具链中导入 SDK 36 后重测。\n\n");
                    sdkReported=true;
                    continue;
                }
                String hint=row.guidance();
                if(!hint.isEmpty())problems.append(hint).append("\n\n");
            }
            sheet.message("用时 "+Usage.duration((System.nanoTime()-start)/1000000)+" · 通过 "+passed
                    +" 项"+(paths==0?"":" · 仅核对路径 "+paths+" 项")+"。未联系服务商。");
            if(!deep)sheet.message("快检只核对版本、权限和关键文件。需要验证编译、签名或单元测试时，请选择深度实测。");
            if(problems.length()>0)sheet.message(problems.toString().trim());
            sheet.action("重新快检",ui.tokens.ACCENT,this::doctor);
            if(!deep)sheet.action("深度实测 · 编译验签和单元测试",ui.tokens.CARD,()->doctor(true));
            sheet.action("排障详情",ui.tokens.CARD,()->{
                if(owner.equals(engine.projectKey()))showDoctor(report);
            });
            sheet.show();
        });
    }

    private void showDoctor(ToolchainProbe.Report report) {
        if (!ui.live() || engine != ui.engine) return;
        String entry = report.projectEntry;
        if (entry.isEmpty()) {
            ui.showText(ui.getString(R.string.diagnose_show_doctor_01), engine.check, true);
            return;
        }
        String project = engine.project;
        ui.textDialog(
                        ui.getString(R.string.diagnose_show_doctor_02),
                        engine.safeText(engine.check),
                        true)
                .setNeutralButton(
                        ui.getString(R.string.diagnose_show_doctor_03),
                        (d, w) ->
                                ui.confirm(
                                        ui.getString(R.string.diagnose_show_doctor_04)
                                                + entry
                                                + "？",
                                        ui.getString(R.string.diagnose_show_doctor_05)
                                                + project
                                                + ui.getString(R.string.diagnose_show_doctor_06),
                                        () -> {
                                            if (ui.allow(Operation.PROBE)
                                                    && project.equals(engine.project))
                                                engine.testProject(report, this::showDoctor);
                                        }))
                .show();
    }

    void probe() {
        if (!readyForCheck()) return;
        LinearLayout box = ui.col();
        ui.pad(box, ui.tokens.section, ui.tokens.inset);
        box.addView(ui.label(ui.getString(R.string.diagnose_probe_01), 14, ui.tokens.AMBER, false));
        Spinner kind =
                ui.picker(
                        box,
                        ui.getString(R.string.diagnose_probe_02),
                        new String[] {
                            ui.getString(R.string.diagnose_probe_03),
                            ui.getString(R.string.diagnose_probe_04),
                            ui.getString(R.string.diagnose_probe_05)
                        },
                        0);
        Spinner n =
                ui.picker(
                        box,
                        ui.getString(R.string.diagnose_probe_06),
                        new String[] {
                            ui.getString(R.string.diagnose_probe_07),
                            ui.getString(R.string.diagnose_probe_08)
                        },
                        0);
        ui.dialog(R.drawable.ic_usage)
                .setTitle(ui.getString(R.string.diagnose_open_11))
                .setView(box)
                .setNegativeButton(ui.getString(R.string.cancel), null)
                .setPositiveButton(
                        ui.getString(R.string.diagnose_probe_09),
                        (d, w) -> {
                            if (ui.allow(Operation.PROBE))
                                try {
                                    engine.runProbe(
                                            new String[] {"sse", "ws", "both"}
                                                    [kind.getSelectedItemPosition()],
                                            n.getSelectedItemPosition() == 0 ? 1 : 10);
                                } catch (IllegalArgumentException e) {
                                    ui.toast(e.getMessage());
                                }
                        })
                .show();
    }

    void telemetry() {
        if (!ui.live() || engine != ui.engine) return;

        engine.archive.execute(
                () -> {
                    JSONObject data = engine.perf.snapshot();
                    String report = PerfTelemetry.panel(data);
                    ui.runOnUiThread(
                            () -> {
                                if (!ui.live() || engine != ui.engine) return;
                                ui.textDialog(
                                                ui.getString(R.string.diagnose_telemetry_01),
                                                report,
                                                false)
                                        .setNeutralButton(
                                                ui.getString(R.string.diagnose_telemetry_02),
                                                (d, w) -> ui.preferences())
                                        .setPositiveButton(
                                                ui.getString(R.string.diagnose_telemetry_03),
                                                (d, w) ->
                                                        ui.showText(
                                                                ui.getString(
                                                                        R.string
                                                                                .diagnose_telemetry_04),
                                                                data.toString(),
                                                                true))
                                        .show();
                            });
                });
    }
}
