package dev.spike.codex;

import android.text.*;
import android.view.*;
import android.widget.*;

import java.util.*;
import java.util.function.*;

/** One window per tap. Changing an option never opens another dialog. */
final class QuickSheet {
    private final MainActivity ui;
    private final SessionRunner engine;
    private final ThemeTokens t;
    private final String local, project;
    private final ProviderStore.Entry account;
    private final BottomSheet dialog;
    private LinearLayout body;

    QuickSheet(MainActivity ui) {
        this.ui = ui;
        engine = ui.engine;
        t = ui.tokens;
        local = engine.local;
        project = engine.projectKey();
        account = engine.activeProvider();
        dialog = new BottomSheet(ui, "");
        body = dialog.body;
    }

    private boolean current() {
        return ui.live() && engine == ui.engine && local.equals(engine.local)
                && account == engine.activeProvider() && project.equals(engine.projectKey());
    }

    private void title(String name) {
        dialog.title(name, 0);
    }

    private void show() {
        if (!current()) return;
        dialog.show();
    }

    private void caption(String text) {
        ui.spacer(body, t.inset);
        body.addView(ui.label(text, 13, t.TEXT, true));
        ui.spacer(body, t.small);
    }

    private TextView button(String text, boolean on, Runnable action) {
        TextView b = ui.chip(text, 14, on ? t.accentInk : t.TEXT, on ? t.ACCENTBG : t.CARD, () -> {
            if (current() && dialog.isShowing()) action.run();
        });
        b.setSelected(on);
        b.setBackground(ui.shape(on?t.ACCENTBG:t.CARD,t.radiusSmall,on?t.accentInk:t.LINE));
        if (on) ui.decorate(b,R.drawable.ic_check,t.accentInk,14);
        b.setMinHeight(ui.dp(46));
        ui.pad(b, t.tiny, t.small);
        return b;
    }

    private void grid(LinearLayout box, String[] names, String[] help, int columns, boolean subtitles,
            int selected, IntConsumer tap) {
        LinearLayout row = null;
        for (int i = 0; i < names.length; i++) {
            if (i % columns == 0) {
                row = ui.row();
                box.addView(row);
                ui.spacer(box, t.small);
            } else row.addView(new View(ui), ui.lp(t.small, 1));
            int n = i;
            TextView action = button(names[i], i == selected, () -> tap.accept(n));
            action.setTooltipText(help[i]);
            action.setContentDescription(names[i] + "，" + help[i]);
            if(subtitles){
                LinearLayout cell=ui.col();
                cell.setBackground(ui.shape(i==selected?t.ACCENTBG:t.CARD,t.radiusSmall,i==selected?t.accentInk:t.LINE));
                action.setBackground(ui.shape(0,t.radiusSmall,0));
                action.setMinHeight(ui.dp(35));
                if (columns==3) action.setTextSize(13);
                cell.addView(action);
                TextView hint=ui.label(help[i],12,t.MUTED,false);
                hint.setGravity(Gravity.CENTER);
                ui.pad(hint,3,5);
                cell.addView(hint);
                cell.setOnClickListener(v-> { if(current() && dialog.isShowing())tap.accept(n); });
                ui.weight(row,cell);
            }else ui.weight(row, action);
        }
    }

    private void leave(Runnable task) {
        dialog.dismiss();
        if (current()) task.run();
    }

    private TextView item(String name,int icon,Runnable action) {
        TextView button=button(name,false,action);
        ui.decorate(button,icon,t.ACCENT,18);
        ui.pad(button,t.inset,t.gap);
        button.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        return button;
    }

    private void pair(TextView left,TextView right){
        LinearLayout line=ui.row();
        ui.weight(line,left);
        line.addView(new View(ui),ui.lp(t.gap,1));
        ui.weight(line,right);
        body.addView(line);
        ui.spacer(body,t.gap);
    }

    private TextView capsule(String text,Runnable action) {
        TextView chip=button(text,false,action);
        chip.setTextColor(t.accentInk);
        chip.setTextSize(13);
        chip.setBackground(ui.shape(t.ACCENTBG,t.radiusSmall,0));
        chip.setMinHeight(ui.dp(38));
        return chip;
    }

    void workspace() {
        title("工作区与文件");
        DeliveryPanel delivery=new DeliveryPanel(ui,dialog);
        TextView attach=item("发送外部文件 / 图片给模型",R.drawable.ic_clip,()->leave(ui::attachExternal));
        attach.setBackground(ui.shape(t.ACCENTBG,t.radiusCard,0));
        attach.setTextColor(t.accentInk);
        body.addView(attach);
        ui.spacer(body,t.small);
        pair(item("@ 引用项目文件",R.drawable.ic_file,()->leave(ui::referenceProject)),
                item("切换项目",R.drawable.ic_folder,()->{
                    if(current()) projectPicker();
                }));
        caption("项目文件");
        LinearLayout files=ui.col();
        ui.pad(files,t.inset,t.tiny);
        files.setBackground(ui.shape(t.CARD,t.radiusCard,t.LINE));
        body.addView(files);
        WorkspacePanel.recent(ui,dialog,files);
        ui.spacer(body,t.small);
        delivery.addTo(body);
        ui.spacer(body,t.gap);
        pair(item("浏览文件",R.drawable.ic_file,()->leave(ui::openFileExplorer)),
                item("导入文件",R.drawable.ic_import,()->leave(ui::importFile)));
        pair(item("导入压缩包",R.drawable.ic_archive,()->leave(ui::pickZip)),
                item("导出到下载",R.drawable.ic_export,()->leave(ui::chooseOutputs)));
        caption("调试与清理");
        TextView inspect=button("离屏 UI 自检",false,()->leave(ui::openInspection));
        ui.decorate(inspect,R.drawable.ic_scan,t.accentInk,18);
        body.addView(inspect);
        ui.spacer(body,t.gap);
        TextView clean=item("彻底清理",R.drawable.ic_controls,()->leave(delivery::cleanup));
        clean.setTextColor(t.RED);
        pair(clean,item("检查点与占用",R.drawable.ic_branch,()->leave(ui::openCheckpoints)));
        caption("添加到消息");
        String[] refs={"@terminal","@diff","@map"};
        String[] labels={"命令结果","本次改动","项目结构"};
        LinearLayout shortcuts=ui.row();
        for(int i=0;i<labels.length;i++){
            int k=i;
            if(i>0)shortcuts.addView(new View(ui),ui.lp(t.tiny,1));
            ui.weight(shortcuts,capsule(labels[i],()->leave(()->{
                ui.insertReference(refs[k]);
            })));
        }
        body.addView(shortcuts);
        ui.spacer(body,t.gap);
        LinearLayout phrases=null;
        int index=0;
        for (String line : engine.settings.text("workflow100", MainActivity.DEFAULT_CHIPS).split("\n")) {
            String value=line.trim();
            if(value.isEmpty())continue;
            if(index++%2==0){
                phrases=ui.row();
                body.addView(phrases);
                ui.spacer(body,t.small);
            } else phrases.addView(new View(ui),ui.lp(t.small,1));
            TextView phrase=capsule(value,()->leave(()->ui.insertReference(value)));
            phrase.setTooltipText("填入消息，发送前可修改");
            ui.weight(phrases,phrase);
        }
        caption("项目管理");
        TextView location=item(engine.project + (engine.kit.shared()?" · 公共目录":" · 应用内部"),
                R.drawable.ic_folder,()->leave(ui::workspaceLocation));
        location.setContentDescription("工作区位置");
        location.setTooltipText("工作区位置");
        location.setBackground(ui.shape(t.BLUEBG,t.radiusSmall,0));
        location.setTextColor(t.BLUE);
        body.addView(location);
        ui.spacer(body,t.small);
        pair(capsule("新建项目",()->leave(()->ui.requestName(false))),
                capsule("备份整个项目",()->leave(ui::exportZip)));
        body.addView(capsule("导入记录",()->leave(ui::openImports)));
        ui.spacer(body,t.gap);
        show();
    }

    private void projectPicker() {
        engine.projects(names->{
            if (!current() || !dialog.isShowing()) return;
            dialog.dismiss();
            BottomSheet picker = new BottomSheet(ui,"切换项目");
            for(String name : names) {
                boolean active=name.equals(engine.project);
                LinearLayout cell=ui.col();
                cell.setBackground(ui.shape(active?t.ACCENTBG:t.CARD,t.radiusCard,active?t.accentInk:t.LINE));
                ui.pad(cell,t.inset,t.inset);
                TextView label=ui.label(name,15,active?t.ACCENT:t.TEXT,true);
                label.setSelected(active);
                ui.decorate(label,active?R.drawable.ic_check:R.drawable.ic_folder,t.accentInk,17);
                cell.addView(label);
                ui.spacer(cell,t.tiny);
                cell.addView(ui.label(active?"当前项目":"切换并新建对话",12,t.MUTED,false));
                cell.setOnClickListener(v->{
                    picker.dismiss();
                    if(!active && current() && ui.allow(Operation.HISTORY)) engine.newChat(name);
                });
                picker.body.addView(cell);
                ui.spacer(picker.body,t.small);
            }
            picker.show();
        });
    }

    private final List<Runnable> updates = new ArrayList<>();

    private void refresh() {
        if (current()) for (Runnable update : updates) update.run();
    }

    private void choices(String caption, String[] names, String[] help, int columns,
            IntSupplier selected, IntConsumer tap) {
        caption(caption);
        LinearLayout box = ui.col();
        body.addView(box);
        updates.add(() -> {
            box.removeAllViews();
            grid(box, names, help, columns, true, selected.getAsInt(), i -> {
                tap.accept(i);
                refresh();
            });
        });
    }

    void models() {
        title("模型与思考");
        TextView summary = ui.label("", 14, t.ACCENT, true);
        ui.pad(summary,t.inset,t.inset);
        summary.setBackground(ui.shape(t.ACCENTBG,t.radiusSmall,0));
        ui.decorate(summary,R.drawable.ic_capability,t.ACCENT,17);
        summary.setSingleLine(true);
        summary.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        dialog.fixed.addView(summary);
        ui.spacer(dialog.fixed,t.gap);
        LinearLayout segments=ui.row();
        ui.pad(segments,3,3);
        segments.setBackground(ui.shape(t.FIELD,t.radiusCard,0));
        dialog.fixed.addView(segments);
        ui.spacer(dialog.fixed,t.gap);
        LinearLayout models=ui.col(), efforts=ui.col();
        dialog.body.addView(models);
        dialog.body.addView(efforts);
        boolean[] thinking={false};
        TextView modelTab=button("模型",false,()->{thinking[0]=false;refresh();dialog.scroll.scrollTo(0,0);});
        TextView effortTab=button("思考深度",false,()->{thinking[0]=true;refresh();dialog.scroll.scrollTo(0,0);});
        ui.weight(segments,modelTab);
        ui.weight(segments,effortTab);
        updates.add(()->{
            models.setVisibility(thinking[0]?View.GONE:View.VISIBLE);
            efforts.setVisibility(thinking[0]?View.VISIBLE:View.GONE);
            for(TextView tab:new TextView[]{modelTab,effortTab}) {
                boolean on=(tab==effortTab)==thinking[0];
                tab.setSelected(on);
                tab.setMinHeight(ui.dp(39));
                tab.setBackground(ui.shape(on?t.CARD:0,t.radiusSmall,on?t.LINE:0));
                tab.setTextColor(on?t.accentInk:t.mutedInk);
            }
        });
        body=models;
        updates.add(() -> summary.setText(account.profile.model + " · "
                + UiOptions.effort(ui, account.profile.effort)
                + (engine.busyNow() ? " · 下轮生效" : "")));
        LinearLayout list = ui.col();
        body.addView(list);
        LinearLayout searchLine = ui.row();
        body.addView(searchLine);
        EditText search = new EditText(ui);
        search.setSaveEnabled(false);
        search.setSingleLine(true);
        search.setTextSize(14);
        search.setTextColor(t.TEXT);
        search.setHintTextColor(t.mutedInk);
        search.setHint("搜索或填写模型名");
        ui.styleField(search);
        ui.weight(searchLine, search);
        searchLine.addView(new View(ui),ui.lp(5,1));
        searchLine.addView(button("使用", false, () -> chooseModel(ui.val(search))));
        searchLine.addView(new View(ui),ui.lp(5,1));
        searchLine.addView(button("刷新", false, () -> {
            ui.toast("正在查询可用模型");
            engine.fetchModels(account.id, account.profile.base, "", result -> {
                if (!current() || !dialog.isShowing()) return;
                if (result.ok) refresh();
                else ui.toast("暂时查不到，请手填模型名");
            });
        }));
        CheckBox all = new CheckBox(ui);
        all.setText("也显示其他类型的模型");
        all.setTextColor(t.mutedInk);
        body.addView(all);
        Runnable rebuild = () -> {
            if (!current()) return;
            list.removeAllViews();
            List<String> pool = new ArrayList<>(account.cachedModels);
            pool.remove(account.profile.model);
            pool.add(0, account.profile.model);
            List<String> shown = ModelCatalog.filterModels(pool, ui.val(search),
                    all.isChecked(), account.pinnedModels);
            int limit = Math.min(shown.size(), displayLimit);
            for (int i = 0; i < limit; i++) {
                String name = shown.get(i);
                LinearLayout row = ui.row();
                boolean pinned = account.pinnedModels.contains(name);
                TextView pick = button(name, account.profile.model.equals(name), () -> chooseModel(name));
                pick.setSingleLine(true);
                pick.setMinHeight(ui.dp(46));
                pick.setTooltipText("选为当前模型");
                pick.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout cell=ui.col();
                boolean chosen=account.profile.model.equals(name);
                cell.setBackground(ui.shape(chosen?t.ACCENTBG:t.CARD,t.radiusCard,chosen?t.accentInk:t.LINE));
                pick.setBackground(ui.shape(0,t.radiusCard,0));
                pick.setMinHeight(ui.dp(34));
                pick.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
                ui.pad(cell,t.inset,t.tiny);
                cell.addView(pick);
                cell.addView(ui.label(chosen?"当前模型":pinned?"已置顶 · 点按切换":"可用模型 · 点按切换",12,t.MUTED,false));
                cell.setOnClickListener(v->{if(current() && dialog.isShowing())chooseModel(name);});
                ui.weight(row, cell);
                TextView star = button(pinned ? "★" : "☆", false, () -> {
                    engine.togglePinModel(name);
                    refresh();
                });
                star.setContentDescription((pinned ? "取消置顶 " : "置顶 ") + name);
                row.addView(new View(ui),ui.lp(6,1));
                row.addView(star, ui.lp(46,46));
                list.addView(row);
                ui.spacer(list, t.tiny);
            }
            if (shown.isEmpty()) list.addView(ui.label("未找到，可手填后点使用", 12, t.MUTED, false));
            if (shown.size() > limit)
                list.addView(button("查看更多模型", false, () -> { displayLimit += 20; refresh(); }));
        };
        updates.add(rebuild);
        all.setOnCheckedChangeListener((v, on) -> rebuild.run());
        search.addTextChangedListener(new TextWatcher() {
            public void onTextChanged(CharSequence s, int a, int b, int c) { rebuild.run(); }
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable e) {}
        });
        body=efforts;
        choices(ui.getString(R.string.effort_label), UiOptions.labels(ui, UiOptions.EFFORT),
                new String[]{"模型默认", "不额外耗时", "用量极少", "用量较少", "耗时适中",
                        "耗时较长", "用量较高", "用量很高", "可能更耗时", "持续计费"}, 3,
                () -> Arrays.asList(Profile.EFFORTS).indexOf(account.profile.effort), i -> {
                    if (Profile.PERSISTENT.equals(Profile.EFFORTS[i])) {
                        persistent.setVisibility(View.VISIBLE);
                    } else {
                        persistent.setVisibility(View.GONE);
                        if (ui.allow(Operation.NEXT)) engine.setEffort(Profile.EFFORTS[i]);
                    }
                });
        persistent = button("长任务会持续计费，确认启用", false, () -> {
            if (ui.allow(Operation.NEXT)) engine.setEffort(Profile.PERSISTENT);
            persistent.setVisibility(View.GONE);
            refresh();
        });
        persistent.setVisibility(View.GONE);
        body.addView(persistent);
        choices("阶段路由 · 同模型，下一轮生效",new String[]{"手动","自动","调试","执行"},
                new String[]{"沿用所选深度","计划与修复高，执行中","高思考","中思考"},2,
                ()->engine.s.routing,i->{if(ui.allow(Operation.ENGINE))engine.route(i);});
        body.addView(ui.label("分档开启时只读 Plan 和自动修复用高思考。长任务档仍遵从引擎。",12,t.MUTED,false));
        LinearLayout single = ui.col();
        body.addView(single);
        updates.add(() -> {
            single.removeAllViews();
            single.addView(button(engine.oracleNext ? "✓ 仅下次深入思考" : "仅下次深入思考",
                    engine.oracleNext, () -> { ui.toggleOracle(); refresh(); }));
        });
        body.addView(ui.label("可能多花费，用完自动恢复", 12, t.MUTED, false));
        refresh();
        show();
    }

    private TextView persistent;
    private int displayLimit = 4;

    private void chooseModel(String name) {
        if (!ui.allow(Operation.NEXT)) return;
        try {
            if (engine.switchModel(name)) { displayLimit = 4; refresh(); }
        } catch (IllegalArgumentException bad) {
            ui.toast("请检查模型名");
        }
    }

    void access() {
        title("模式与权限");
        UiOptions.Access value = new UiOptions.Access(engine.profile, engine.s.plan);
        TextView hint = ui.label("", 13, t.MUTED, false);
        ui.decorate(hint,R.drawable.ic_privacy,t.ACCENT,17);
        hint.setBackground(ui.shape(t.ACCENTBG,t.radiusSmall,0));
        ui.pad(hint,t.inset,t.inset);
        body.addView(hint);
        updates.add(() -> hint.setText(value.plan ? "只看不改，权限留到动手时" :
                value.scope == 2 ? "可读写项目外文件，请谨慎" : "当前使用" + engine.permissionSource()));
        choices("希望助手怎么做", new String[]{"只出方案", "动手修改"},
                new String[]{"先分析，暂不动文件", "按下面的权限执行"}, 2,
                () -> value.plan ? 0 : 1, i -> value.mode(i == 0));
        choices("动手时能访问哪些文件", UiOptions.labels(ui, UiOptions.SCOPE),
                new String[]{"只查看内容", "可更改项目文件", "可访问项目外文件"}, 3,
                () -> value.scope, i -> value.scope = i);
        if (engine.profile.interactive)
            choices("什么时候问我", UiOptions.labels(ui, UiOptions.APPROVAL),
                    new String[]{"需要授权时再问", "不熟悉的操作先问", "允许的操作直接执行"}, 3,
                    () -> value.approval, i -> value.approval = i);
        else body.addView(ui.label("当前连接不支持逐项询问", 13, t.AMBER, false));
        choices("收起时保存到", new String[]{"仅当前会话", "设为默认"},
                new String[]{"不影响其他对话", "新对话沿用本次选择"}, 2,
                () -> value.level == 0 ? 0 : value.level == 2 ? 1 : -1,
                i -> value.level = i == 0 ? PermissionDefaults.SESSION : PermissionDefaults.GLOBAL);
        TextView scope = ui.label("", 12, t.MUTED, false);
        body.addView(scope);
        updates.add(() -> scope.setText(value.level == 2 ? "新对话都用此模式，项目权限优先"
                : value.level == 1 ? "只更改此项目的权限" : "其他对话保持不变"));
        CheckBox consent = new CheckBox(ui);
        consent.setText("确认允许读写项目外文件、联网且不再询问。已开启的外部高权限也可能生效。");
        consent.setTextColor(t.AMBER);
        body.addView(consent);
        CheckBox silent = new CheckBox(ui);
        silent.setText("下次启用时不再提醒");
        silent.setTextColor(t.mutedInk);
        body.addView(silent);
        updates.add(() -> {
            consent.setChecked(false);
            silent.setChecked(false);
            boolean warn = value.needsTrust()
                    && !"1".equals(engine.settings.text("trust_silent", "0"));
            consent.setVisibility(warn ? View.VISIBLE : View.GONE);
            silent.setVisibility(consent.getVisibility());
        });
        LinearLayout extra = ui.col();
        ui.spacer(body,t.inset);
        body.addView(button("更多保存选项", false, () ->
                extra.setVisibility(extra.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE)));
        extra.setVisibility(View.GONE);
        ui.spacer(extra,t.gap);
        extra.addView(button("设为本项目默认权限", false, () -> { value.level = 1; refresh(); }));
        ui.spacer(extra,t.gap);
        extra.addView(button("清除所选范围的权限，恢复继承", false, () -> {
            if (!ui.allow(Operation.ENGINE)) return;
            value.discard = true;
            leave(() -> ui.resetPermissions(value.level));
        }));
        body.addView(extra);
        dialog.setOnDismissListener(d -> {
            if (!current() || !value.changed() || !ui.allow(Operation.ENGINE)) return;
            if (engine.profile != value.base || engine.s.plan != value.initialPlan) {
                ui.toast("权限已变化，请重新选择");
                return;
            }
            if (consent.getVisibility() == View.VISIBLE) {
                if (!consent.isChecked()) {
                    ui.toast("未经确认，保留原权限和模式");
                    return;
                }
                if (silent.isChecked()) engine.settings.put("trust_silent", "1");
            }
            if (value.plan != value.initialPlan) engine.setPlan(value.plan);
            if (value.saveAccess()) engine.savePermissions(value.level, value.choice());
            if (value.level == PermissionDefaults.GLOBAL) {
                engine.settings.put("defaultPlan140", value.plan ? "1" : "0");
                if (!engine.profile.scope.equals(value.choice().scope)
                        || !engine.profile.approval.equals(value.choice().approval))
                    ui.toast("默认已保存，此项目仍按项目权限执行");
            }
        });
        refresh();
        show();
    }
}
