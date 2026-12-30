package dev.spike.codex;

import java.util.*;
import org.json.*;
import android.view.Gravity;

public class Framework160 {
    static List<String> passed=new ArrayList<>();
    static void ok(boolean condition,String name) {
        if(!condition)throw new AssertionError(name);
        passed.add(name);
    }
    static View sheet(String name) {
        Dialog d=Dialog.active;
        ok(d!=null && d.window.gravity==Gravity.BOTTOM && d.content.find(name)!=null,name);
        return d.content;
    }
    static int visits;
    static View advanced(MainActivity ui, GroupChecks.Group group) {
        ui.settingsMenu();
        View page=Dialog.active.content;
        ok(page.find(group.title)==null,"default closed "+group+" "+(++visits));
        page.click("运行环境与离线诊断");
        Dialog.active.content.click("高级设置");
        View expert=Dialog.active.content;
        expert.click(group.title);
        return expert;
    }
    public static void main(String[] args){
        Values.load();
        new ReplyRows().check();
        MainActivity ui=new MainActivity();
        TextView sender=new TextView(ui);
        ui.decorateSender(sender,R.drawable.ic_person,true);
        ok(sender.startIcon==null && sender.endIcon==R.drawable.ic_person
                && sender.gravity==(Gravity.END|Gravity.CENTER_VERTICAL) && sender.drawablePadding==ui.dp(5),
                "user label and avatar at end");
        ui.decorateSender(sender,R.drawable.ic_sender,false);
        ok(sender.startIcon==R.drawable.ic_sender && sender.endIcon==null
                && sender.gravity==(Gravity.START|Gravity.CENTER_VERTICAL),
                "assistant avatar stays at start");
        SessionRunner e=ui.engine;
        ui.compose();
        ui.start();
        ui.ready();
        ok(!ui.submit.enabled,"connect first");
        List<EditText> fields=new ArrayList<>();
        for(View v:ui.messages.visible())if(v instanceof EditText)fields.add((EditText)v);
        ok(fields.size()==2,"only address and secret");
        fields.get(0).setText("https://"+WorkspaceFiles.HOST+"/v1");
        fields.get(1).setText(UUID.randomUUID().toString());
        ui.messages.click("连接并开始");
        ok(e.configured() && e.profile.model.equals("chat-a"),"auto pick chat");
        ok(fields.get(1).text.isEmpty(),"forget form input");
        ui.input.setText("请检查项目");
        ui.ready();
        ok(ui.submit.enabled,"submit enabled after connection");
        ui.controls.click("发送");
        ok(Dialog.shows==0 && "请检查项目".equals(e.sent) && e.engineBusy,"no dialog before first dispatch");
        ok(ui.input.text.isEmpty(),"sent draft cleared");
        e.engineBusy=false;
        ui.controls.click("模型");
        View model=sheet("模型与思考");
        Dialog one=Dialog.active;
        LinearLayout panel=(LinearLayout)model;
        panel.onMeasure(320,600);
        ok(panel.maxHeight==540,"space for outside tap");
        panel.onMeasure(320,340);
        ok(panel.maxHeight==340,"small keyboard viewport");
        model.click("chat-b");
        ok(model.find("high")==null && model.find("思考深度")!=null,"depth hidden until requested");
        model.click("思考深度");
        ok(model.find("chat-b")==null && model.find("思考深度").selected,"depth tab replaces model rows");
        model.click("调试");
        ok(e.s.routing==2,"debug route at turn boundary");
        model.click("执行");
        ok(e.s.routing==3,"execute route at turn boundary");
        model.click("手动");
        ok(e.s.routing==0,"manual route restored");
        model.click("high");
        model.click("模型");
        ok(model.find("chat-b").selected,"model remains selected on return");
        model.click("思考深度");
        model.click("仅下次深入思考");
        ok(Dialog.active==one && Dialog.shows==1,"one model dialog");
        one.outsideTap();
        Profile after=ProviderStore.fromJson(e.settings.text("profiles_v1","")).active().profile;
        ok(after.model.equals("chat-b") && after.effort.equals("high") && e.oracleNext,"outside keeps all choices");
        ui.controls.click("模式");
        View mode=sheet("模式与权限");
        mode.click("只出方案");
        mode.click("只读文件");
        mode.click("陌生命令先问");
        ok(Dialog.shows==2 && mode.find("仅当前会话").selected,"session is default");
        Dialog.active.outsideTap();
        ok("true".equals(e.settings.text("plan/session","")) && e.s.plan,"plan saved");
        PermissionDefaults session=new PermissionDefaults(e.project,e.local,k->e.settings.text(k,""),e.settings::put);
        ok(session.resolve(after).approval.equals("untrusted") &&
           session.resolve(after).scope.equals("read-only"),"session scope saved");
        ui.controls.click("模式");
        mode=Dialog.active.content;
        mode.click("动手修改");
        mode.click("允许修改项目");
        mode.click("设为默认");
        mode.click("完成");
        PermissionDefaults next=new PermissionDefaults(e.project,"other",k->e.settings.text(k,""),e.settings::put);
        ok(!e.s.plan && "0".equals(e.settings.text("defaultPlan140","")) &&
                next.level()==2 && next.resolve(after).scope.equals("workspace-write"),"inherit act and permission");
        ui.controls.click("模式");
        mode=Dialog.active.content;
        mode.click("完全访问");
        mode.click("从不询问");
        Dialog.active.outsideTap();
        ok(!e.profile.fullTrust(),"outside does not consent to high risk");
        ui.controls.click("模式");
        mode=Dialog.active.content;
        mode.click("只出方案");
        e.local="different";
        Dialog.active.outsideTap();
        ok(!e.s.plan,"stale dismissal ignored");
        ui.controls.click("项目");
        View work=sheet("工作区与文件");
        ok(work.find("新建项目")!=null && work.find("导入文件")!=null,"workspace actions");
        work.click("导出到下载");
        ok("outputs".equals(ui.outcome) && Dialog.active==null,"close before export");
        ui.controls.click("项目");
        Dialog.active.content.click("导入记录");
        ok("imports".equals(ui.outcome) && Dialog.active==null,"open project receipts");
        ui.controls.click("项目");
        Dialog.active.content.click("工作区位置");
        ok("location".equals(ui.outcome) && Dialog.active==null,"show workspace path");
        ui.controls.click("项目");
        View project=Dialog.active.content;
        ok(project.find("发送外部文件 / 图片给模型")!=null && project.find("@ 引用项目文件")!=null,"attach and reference shortcuts");
        ok(project.visible().indexOf(project.find("切换项目")) < project.visible().indexOf(project.find("README.md")),"switch precedes files");
        project.click("切换项目");
        ok(Dialog.active.content.find("sample").selected && Dialog.active.content.find("切换并新建对话")!=null,"selected project and consequence");
        Dialog.active.content.click("second");
        ok(e.project.equals("second") && Dialog.active==null,"switch closes first");
        ui.settingsMenu();
        ok(Dialog.active instanceof BottomSheet && Dialog.active.window.gravity==Gravity.BOTTOM,"settings bottom sheet");
        View home=((BottomSheet)Dialog.active).body;
        int actions=0;
        for(View v:home.visible())if(v.tap!=null)actions++;
        ok(actions==11 && home.find("连接与模型")!=null && home.find("工作区与权限")!=null
                && home.find("外观与交互")!=null && home.find("维护与诊断")!=null
                && home.find("一键体检")==null && home.find("高级设置")==null, "four settings cards");
        home.click("服务商与账号");
        ok("accounts".equals(ui.outcome) && Dialog.active==null,"account opens directly");
        View tools=advanced(ui,GroupChecks.Group.TOOLS);
        ok(tools.find("运行库与镜像")!=null && tools.find("编辑 AGENTS.md")!=null,"tool group populated");
        tools.click("管理 SDK");
        ok("sdk".equals(ui.outcome),"SDK handler reached");
        advanced(ui,GroupChecks.Group.TOOLS).click("运行库与镜像");
        ok("runtime".equals(ui.outcome),"runtime handler reached");
        advanced(ui,GroupChecks.Group.WORKSPACE).click("检查点");
        ok("checkpoints".equals(ui.outcome),"checkpoint handler reached");
        View security=advanced(ui,GroupChecks.Group.SECURITY);
        ok(!e.allowTermuxSu() && security.find("允许 Root 转接")!=null,"root hidden until advanced");
        security.click("允许 Root 转接");
        ok(ui.outcome.equals("explicit root review") && !e.allowTermuxSu(),"no automatic root grant");
        ok(e.autoHealth(),"automatic health default");
        security.click("网络恢复或返回前台时检查进度");
        ok(!e.autoHealth(),"advanced override writes preference");
        security.click("项目规则、测试和交接提醒");
        ok("rules".equals(ui.outcome),"rules handler reached");
        e.kit.absent.addAll(Arrays.asList("python3","npm","su"));
        View degraded=advanced(ui,GroupChecks.Group.TOOLS);
        ok(!degraded.find("为当前项目安装包").enabled && !degraded.find("安装私有 JS 工具").enabled
                && degraded.find("管理 SDK").enabled,"missing interpreters disable only dependent actions");
        Dialog.active.outsideTap();
        ok(!advanced(ui,GroupChecks.Group.SECURITY).find("允许 Root 转接").enabled,"missing su disables switch");
        Dialog.active.outsideTap();
        e.kit.absent.clear();
        boolean available=advanced(ui,GroupChecks.Group.SECURITY).find("允许 Root 转接").enabled;
        Dialog.active.outsideTap();
        ok(available && advanced(ui,GroupChecks.Group.TOOLS).find("为当前项目安装包").enabled,"retest unlocks options");
        Dialog.active.outsideTap();
        View connection=advanced(ui,GroupChecks.Group.MODEL);
        ok(connection.find("高级回声测试")!=null,"diagnostics still available");
        connection.click("连接、加速与服务商默认权限");
        ok("form4".equals(ui.outcome),"expert connection section");
        advanced(ui,GroupChecks.Group.EXTENSIONS).click("技能");
        ok("skills".equals(ui.outcome),"skill handler reached");
        ui.settingsMenu();
        Dialog.active.content.click("运行环境与离线诊断");
        Dialog.active.content.click("常用偏好");
        Dialog.active.content.click("任务通知");
        ok("notify".equals(ui.outcome),"notification remains optional");
        ui.controls.click("模式");
        mode=Dialog.active.content;
        mode.click("完全访问");
        mode.click("从不询问");
        for (View v:mode.visible())
            if (v.text.startsWith("确认允许读写")) v.tap.accept(v);
        mode.click("完成");
        ok(e.profile.fullTrust(),"explicit grant retained");
        ui.controls.click("模式");
        Dialog.active.content.click("只出方案");
        Dialog.active.outsideTap();
        ok(e.s.plan,"plan mode remains available without privilege confirmation");
        ui.controls.click("模式");
        Dialog.active.content.click("动手修改");
        Dialog.active.outsideTap();
        ok(e.s.plan,"exiting plan with full access still requires consent");
        ui.controls.click("模型");
        View deeper=Dialog.active.content;
        deeper.click("思考深度");
        deeper.click("persistent");
        ok(!e.profile.persistent(),"persistent requires inline confirmation");
        deeper.click("长任务会持续计费，确认启用");
        ok(e.profile.persistent(),"persistent explicit confirmation");
        Dialog.active.outsideTap();
        MainActivity meter = new MainActivity();
        LinearLayout choices = meter.col();
        meter.options(choices);
        for (int i=0;i<Usage.LABELS.length;i++) {
            CheckBox option = (CheckBox) choices.find(Usage.LABELS[i]);
            ok(option.glyph!=null && !((LinearLayout)option.parent.parent).aligned,"top-aligned metric card "+i);
            ok(option.isChecked()==((Usage.DEFAULT & (1<<i))!=0), "metric default "+i);
            if (option.isChecked()) choices.click(Usage.LABELS[i]);
        }
        ok(Usage.preference(0).equals(meter.engine.settings.text(Usage.PREF,"")) && meter.updates==3,"all off persists immediately");
        for(String label:Usage.LABELS) choices.click(label);
        ok(Usage.preference(511).equals(meter.engine.settings.text(Usage.PREF,"")) && meter.updates==12,"independent checks refresh badge");
        MainActivity restoredMeter = new MainActivity();
        restoredMeter.engine.settings.store.putAll(meter.engine.settings.store);
        LinearLayout restoredOptions = restoredMeter.col();
        restoredMeter.options(restoredOptions);
        for (String label:Usage.LABELS) ok(((CheckBox)restoredOptions.find(label)).isChecked(),"restored "+label);
        new CommandCard().check(0);
        new CommandCard().check(17);
        MainActivity writer=new MainActivity();
        writer.input.setText("1\n2\n3");
        writer.updateComposerCounter();
        ok(writer.expand.visibility==View.GONE,"no expand at three lines");
        writer.input.setText("1\n2\n3\n🧪");
        writer.updateComposerCounter();
        ok(writer.expand.visibility==View.VISIBLE && writer.count.text.startsWith("7 /") && writer.compactCount.text.equals("7"),"four lines and Unicode counter");
        writer.composing=true;
        writer.updateComposerCounter();
        ok(writer.expand.visibility==View.GONE,"expanded hides toggle");
        writer.engine.busy=writer.engine.engineBusy=true;
        writer.engine.profile=new Profile("https://pocketcode.local/v1","model","default",true,false,false);
        writer.engine.rpc=new Object();
        writer.engine.s.ready=true;
        writer.engine.s.start("turn");
        writer.engine.pendingImages.add("img-163-abcdef.png");
        ok(writer.engine.runningMode()==Outbox.Mode.QUEUE,"attachment shows queue even during an interactive turn");
        writer.engine.pendingImages.clear();
        ok(writer.engine.runningMode()==Outbox.Mode.STEER,"removing the last image restores steer");
        int beforeNotice=Dialog.shows;
        writer.confirmStop("old-job");
        ok(Dialog.shows==beforeNotice && writer.engine.stops==0,"stale notification cannot open a confirmation for another job");
        writer.confirmStop(writer.engine.token);
        ok(Dialog.shows==beforeNotice+1 && writer.engine.stops==0,"matching notification requires confirmation");
        Dialog.active.content.click("取消");
        writer.confirmStop();
        ok(writer.engine.stops==0 && Dialog.active.content.visible().stream().anyMatch(v->v.text.contains(writer.engine.title)),"stop shows task name and waits");
        Dialog.active.content.click("取消");
        ok(writer.engine.stops==0,"cancel stop keeps task");
        writer.confirmStop();
        writer.engine.token="next";
        Dialog.active.content.click("确认停止");
        ok(writer.engine.stops==0,"stale stop cannot cancel successor");
        writer.confirmStop();
        Dialog.active.content.click("确认停止");
        ok(writer.engine.stops==1,"confirm stops exact task");
        ProviderUi.check();
        MainActivity answers=new MainActivity();
        SessionState state=answers.engine.s;
        state.rows.put("final",new SessionState.Row("回复",
                "1. 选哪种主题？\n• 浅色\n• 深色\n2. 用哪个目录？\n• 内部\n• 公共\n3. 如何处理超限？\n• 提示\n• 排队\n4. 你希望怎么展示？\n• 摘要\n• 全文"));
        QuestionCard card=new QuestionCard(answers);
        LinearLayout bar=answers.col();
        card.update(bar,state,true,false);
        ok(bar.find("查看问题 · 4 题")!=null,"four question entry");
        BottomSheet questions=(BottomSheet)Dialog.active;
        View body=questions.content;
        body.click("○  深色");
        body.click("○  内部");
        body.click("○  提示");
        questions.content.click("确定发送");
        ok(answers.engine.sent.isEmpty() && questions.isShowing(),"incomplete stays open");
        List<EditText> edits=new ArrayList<>();
        for(View v:body.visible())if(v instanceof EditText)edits.add((EditText)v);
        ok(edits.size()==4,"custom answer for every prompt");
        edits.get(3).setText("自定义样式");
        card.dismiss();
        bar.click("查看问题 · 4 题");
        questions=(BottomSheet)Dialog.active;
        ok(questions.content.find("✓  深色")!=null && questions.content.find("自定义样式")!=null,"reopen retains all answers");
        questions.content.click("确定发送");
        String result=answers.engine.sent;
        ok(Dialog.active==null && result.startsWith("1. ") && result.contains("深色")
                && result.contains("2. ") && result.contains("内部") && result.contains("3. ")
                && result.contains("提示") && result.contains("4. ") && result.endsWith("自定义样式"),"one numbered message for all prompts");
        MainActivity paper=new MainActivity();
        paper.settingsMenu();
        Dialog.active.content.click("实时用量条指标");
        ok("metrics".equals(paper.outcome) && Dialog.active==null, "usage preference shortcut");
        paper.settingsMenu();
        Dialog.active.content.click("项目目录与规则");
        Dialog.active.content.click("项目规则与会话偏好");
        ok("rules".equals(paper.outcome) && Dialog.active==null,"directory rules shortcut");
        paper.settingsMenu();
        Dialog.active.content.click("检查点与交付物");
        Dialog.active.content.click("检查点与占用");
        ok("checkpoints".equals(paper.outcome) && Dialog.active==null,"delivery shortcut");
        paper.settingsMenu();
        Dialog.active.content.click("连接加速");
        ok("form4".equals(paper.outcome),"acceleration opens connection form");
        paper.settingsMenu();
        Dialog.active.content.click("Root 工具开关");
        ok(Dialog.active.content.find("允许 Root 转接")!=null && !paper.engine.allowTermuxSu(),
                "root shortcut does not grant access");
        Dialog.active.outsideTap();
        int[] reply = {0};
        BottomSheet tri=paper.dialog(0).setTitle("确认").setMessage("消息")
                .setNegativeButton("拒绝",(d,i)->reply[0]=i)
                .setNeutralButton("查看",(d,i)->reply[0]=i)
                .setPositiveButton("允许一次",(d,i)->reply[0]=i).show();
        ok(tri.getButton(-1).getParent()==tri.getButton(-2).getParent()
                && tri.getButton(-3).getParent()!=tri.getButton(-1).getParent(), "third command outside equal pair");
        tri.content.click("查看");
        ok(reply[0]==-3 && Dialog.active==null,"auxiliary command receives original id");
        BottomSheet busy=paper.dialog(0).setCancelable(false).setMessage("验证中")
                .setNegativeButton("停止",(d,i)->reply[0]=i).show();
        ok(!busy.canDrag() && !busy.outside && busy.exit.getVisibility()==View.GONE,"progress requires explicit stop");
        busy.content.click("停止");
        ok(reply[0]==-2 && Dialog.active==null,"stop callback survives disabled cancellation");
        InspectionRetry.checkRetry();
        ok(true,"retry wrong package and timeout in same inspection panel");
        ok(new HashSet<>(passed).size()==passed.size(),"unique checks");
        System.out.println(J.obj("checks",passed.size(),"names",new JSONArray(passed),"providerTraffic",false));
    }
}
