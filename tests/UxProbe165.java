package dev.spike.codex;

import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.UUID;
import org.json.*;

/** Only injected in a private D8 tree. All clicks, reductions and widgets use the app code. */
final class UxProbe165 {
    static BottomSheet dialog;
    static boolean started;
    static EditText query;
    static TextView drawerButton, settings;
    static Runnable closeDrawer;
    static UxProbe165 first;
    final MainActivity ui;
    final SessionRunner runner;
    final TextView badge, action, stop, clock;
    final LinearLayout line, idle;
    final Handler handler = new Handler(Looper.getMainLooper());
    JSONObject proof = new JSONObject();
    final File report;
    int idleHeight;
    String previous;

    static void display(MainActivity ui, int display, boolean focus) {
        if (display > 0 && !focus) return;
        try {
            new File(ui.getFilesDir(), display > 0 ? "secondary-focus" : "primary-leak").createNewFile();
        } catch (IOException ex) { throw new AssertionError("display latch"); }
    }

    static void run(MainActivity ui, TextView badge, TextView action, TextView stop, TextView clock,
                    LinearLayout line, LinearLayout idle, EditText search, TextView history,
                    TextView more, Runnable close) {
        if (!"dev.spike.codex.preview165".equals(ui.getPackageName())) return;
        if (started) {
            if (ui.tokens.dark && ui != first.ui) {
                UxProbe165 night=new UxProbe165(ui,badge,action,stop,clock,line,idle);
                night.proof=first.proof;
                night.later(20,1100);
            }
            return;
        }
        started = true;
        query=search; drawerButton=history; settings=more; closeDrawer=close;
        first=new UxProbe165(ui, badge, action, stop, clock, line, idle);
        first.later(0, 3100);
    }

    UxProbe165(MainActivity ui, TextView badge, TextView action, TextView stop, TextView clock,
               LinearLayout line, LinearLayout idle) {
        this.ui=ui; this.runner=ui.engine; this.badge=badge; this.action=action; this.stop=stop;
        this.clock=clock; this.line=line; this.idle=idle;
        report=new File(ui.getFilesDir(),"ux-report.json");
    }

    void later(int step, int ms) {
        handler.postDelayed(() -> {
            try { advance(step); }
            catch (Throwable e) {
                try { NativeKit.write(report,J.obj("failure",e.getClass().getSimpleName(),"step",step,
                        "detail",e instanceof AssertionError ? e.getMessage() : "").toString()); }
                catch (IOException ignored) {}
            }
        }, ms);
    }

    void ok(String name, boolean pass) throws Exception {
        if (!pass) throw new AssertionError(name);
        proof.put(name,true);
    }

    void frame(String name, int next) throws Exception {
        proof.put("frame",name);
        NativeKit.write(report,proof.toString());
        if (next>0) later(next,name.equals("running") ? 12500 : 5000);
    }

    TextView find(View root, String prefix) {
        if (!root.isShown()) return null;
        if (root instanceof TextView && ((TextView)root).getText().toString().startsWith(prefix)) return (TextView)root;
        if (root instanceof ViewGroup) {
            ViewGroup group=(ViewGroup)root;
            for(int i=0;i<group.getChildCount();i++){
                TextView found=find(group.getChildAt(i),prefix);
                if(found!=null)return found;
            }
        }
        return null;
    }

    void go(String label) {
        View target=find(dialog.body,label);
        while (!target.isClickable()) target=(View)target.getParent();
        target.performClick();
    }

    void item(String event, JSONObject item) {
        runner.s.event("item/"+event,J.obj("threadId","t","turnId","r","item",item));
    }
    void done(String id, String cmd) {
        item("completed",J.obj("type","commandExecution","id",id,"command",cmd,"durationMs",300,"exitCode",0));
    }
    void work() {
        SessionState s=runner.s;
        s.start("r");
        runner.busy=runner.engineBusy=true;
        runner.measure=new PerfTelemetry.Turn(System.nanoTime()-29_000_000_000L,true,false);
        runner.measure.first=runner.measure.start+1_400_000_000L;
        runner.measure.output=1800;
        Usage.setTurn(s,Usage.counts(12400,12152,1800,220));
        for(int i=1;i<=4;i++) done("read"+i,"cat app/config"+i+".json");
        done("search1","rg versionCode app");
        done("search2","rg minSdk app");
        item("completed",J.obj("type","fileChange","id","edit","status","completed","changes",
                J.arr(J.obj("path","build.sh"),J.obj("path","README.md"),J.obj("path","app/strings.xml"))));
        String plan=TurnTools.plan(J.arr(J.obj("step","检查构建脚本","status","completed"),
                J.obj("step","更新版本说明","status","completed"),J.obj("step","验证修改","status","inProgress")));
        SessionState.Row row=new SessionState.Row("计划",plan);
        row.turnId="r";
        s.rows.put("plan-r",row);
        StringBuilder output=new StringBuilder();
        output.append("tests/test_manifest.py    18 passed\ntests/test_release.py     30 passed");
        item("started",J.obj("type","commandExecution","id","test","command","python3 -m pytest -v",
                "aggregatedOutput",output.toString()));
        ui.render();
    }

    void advance(int step) throws Exception {
        SessionState s=runner.s;
        View root=ui.getWindow().getDecorView();
        switch(step){
        case 0:
            Profile cfg=new Profile("https://"+WorkspaceFiles.HOST+"/v1","gpt-5.4","high",true,false,false);
            runner.saveProvider(null,"离线示例",cfg,UUID.randomUUID().toString(),false,true);
            runner.newChat("发布检查",false);
            String[] titles={"版本发布前的最后检查","优化项目首页","自动化测试报告"};
            String[] excerpts={"检查构建配置和签名，确认安装包可直接升级。","精简首页布局，保留上次构建的状态与耗时。","构建完成后，生成一份可分享的测试摘要。"};
            for (int n=0;n<titles.length;n++) {
                SessionState record=new SessionState();
                record.rows.put("note",new SessionState.Row("回复",excerpts[n]));
                JSONObject row=PhoneEvents.save(record,UUID.randomUUID().toString().replace("-",""),
                    runner.activeProvider().scope, runner.project,titles[n],false);
                row.put("time",System.currentTimeMillis()-(n+1)*7200000L);
                HistoryStore.persist(runner.kit.history,row);
            }
            ok("day",ui.tokens.BG==0xfff7f5f0);
            s.clear("t");
            s.rows.put("intro",new SessionState.Row("你","检查构建配置，更新发布说明并跑一轮测试。"));
            item("completed",J.obj("id","note","type","agentMessage","phase","commentary",
                    "text","我会先核对版本号和 SDK 配置，再验证改动。"));
            s.contextWindow=380000;
            Usage.setLast(s,Usage.counts(178600,156000,1800,220));
            Usage.setTurn(s,Usage.counts(12400,12152,1800,220));
            Usage.setTotal(s,Usage.counts(14190800,13000000,1800,220));
            s.recentStats=J.obj("ttftMs",1400,"tps",62,"e2eMs",29000);
            runner.status="就绪";
            ui.render();
            later(1,400);
            break;
        case 1:
            ok("defaults","上下文 47% · 缓存 98% · 62 t/s".contentEquals(badge.getText()));
            badge.performClick();
            later(2,450);
            break;
        case 2:
            View panel=dialog.getWindow().getDecorView();
            int[] left=new int[2], right=new int[2];
            find(panel,"已用上下文").getLocationOnScreen(left);
            find(panel,"输入").getLocationOnScreen(right);
            ok("aligned",left[1]==right[1] && left[0]<right[0]);
            for (String name:Usage.LABELS) ok(name,find(panel,name) instanceof CheckBox);
            ok("bottom",dialog.getWindow().getAttributes().gravity==Gravity.BOTTOM);
            proof.put("columnTops",J.arr(left[1],right[1]));
            idleHeight=idle.getHeight();
            frame("metrics",3);
            break;
        case 3:
            dialog.exit.performClick();
            settings.performClick();
            later(4,700);
            break;
        case 4:
            for (String name:new String[]{"连接与模型","工作区与权限","外观与交互","维护与诊断"})
                ok(name, find(dialog.body,name)!=null);
            proof.put("settingsContent",dialog.body.getHeight()).put("settingsViewport",dialog.scroll.getHeight());
            frame("settings",5);
            break;
        case 5:
            ok("allSettingsVisible",dialog.body.getHeight()<=dialog.scroll.getHeight());
            go("运行环境与离线诊断");
            later(6,650);
            break;
        case 6:
            frame("maintenance",15);
            break;
        case 15:
            dialog.exit.performClick();
            settings.performClick();
            later(21,560);
            break;
        case 21:
            go("默认模型与思考深度");
            later(16,700);
            break;
        case 16:
            ok("modelPicker",find(dialog.body,"思考深度")!=null && find(dialog.body,"high").isSelected());
            frame("model",17);
            break;
        case 17:
            dialog.exit.performClick();
            drawerButton.performClick();
            query.setText("构建");
            later(18,1250);
            break;
        case 18:
            TextView hit=find(root,"检查构建配置和签名");
            if (hit==null) hit=find(root,"精简首页布局");
            ok("highlight",hit!=null && hit.getText() instanceof android.text.Spanned &&
                ((android.text.Spanned)hit.getText()).getSpans(0,hit.length(),android.text.style.BackgroundColorSpan.class).length>0);
            frame("drawer",7);
            break;
        case 7:
            closeDrawer.run();
            work();
            later(8,875);
            break;
        case 8:
            ok("singleRunRow",stop.isShown() && action.isShown() && action.getLineCount()==1 &&
                    stop.getParent()==line && action.getParent().getParent()==line && line.getHeight()==idleHeight);
            ok("topUsage",badge.isShown() && !idle.isShown() && find(root,"看改动")!=null);
            TextView button=find(root,"全屏查看");
            ok("automaticOutput",button!=null && find(root,"复制输出")!=null);
            View output=((ViewGroup)button.getParent().getParent()).getChildAt(1);
            int screen=ui.getResources().getDisplayMetrics().heightPixels;
            ok("bounded",output.getHeight()>0 && output.getHeight()<=screen*.35f+1);
            proof.put("outputPx",output.getHeight()).put("screenPx",screen).put("barPx",idleHeight);
            previous=clock.getText().toString();
            ok("tabular","tnum".equals(badge.getFontFeatureSettings()) && "tnum".equals(clock.getFontFeatureSettings()));
            frame("running",9);
            break;
        case 9:
            ok("ticker",!previous.contentEquals(clock.getText()));
            ((View)action.getParent()).performClick();
            later(10,450);
            break;
        case 10:
            ok("livePlan",dialog.isShowing() && find(dialog.getWindow().getDecorView(),"执行命令 · 已结束 7 / 8 步")!=null);
            frame("plan",11);
            break;
        case 11:
            dialog.dismiss();
            done("test","python3 -m pytest -v");
            item("completed",J.obj("id","answer","type","agentMessage","phase","final_answer",
                    "text","已更新构建配置和发布说明。48 项测试全部通过。"));
            s.event("turn/completed",J.obj("threadId","t","turn",J.obj("id","r","status","completed","durationMs",42000)));
            runner.busy=runner.engineBusy=false;
            runner.measure=null;
            ui.render();
            later(12,450);
            break;
        case 12:
            ok("folded",find(root,"已完成 8 步")!=null && find(root,"查看 4 个文件")==null &&
                    find(root,"全屏查看")==null && !stop.isShown() && badge.isShown());
            later(13,350);
            break;
        case 13:
            ((View)find(root,"已完成 8 步").getParent()).performClick();
            later(14,450);
            break;
        case 14:
            ok("expanded",find(root,"查看 4 个文件")!=null && find(root,"搜索 2 次")!=null);
            ok("translated",s.rows.get("edit").value.contains("已完成"));
            frame("expanded",19);
            break;
        case 19:
            runner.save(false);
            runner.settings.put("appearance","dark");
            ui.recreate();
            break;
        case 20:
            ok("night",ui.tokens.dark && ui.tokens.BG==0xff1b1917 && badge.isShown());
            // The service can be recreated while the theme changes. Seed a separate
            // local example rather than assuming that its last in-memory turn survived.
            runner.newChat("发布检查",false);
            s=runner.s;
            s.clear("t");
            s.rows.put("intro",new SessionState.Row("你","请检查构建配置，整理一份发布摘要。"));
            s.start("r");
            done("manifest","cat app/AndroidManifest.xml");
            done("script","cat build.sh");
            done("test","python3 -m pytest");
            item("completed",J.obj("id","answer","type","agentMessage","phase","final_answer",
                    "text","已核对构建配置，48 项测试全部通过。\n\n- 最低支持 Android 8.0\n- 目标平台为 API 36\n- 安装包已通过签名检查"));
            s.event("turn/completed",J.obj("threadId","t","turn",J.obj("id","r","status","completed","durationMs",42000)));
            s.contextWindow=380000;
            Usage.setLast(s,Usage.counts(178600,156000,1800,220));
            Usage.setTurn(s,Usage.counts(12400,12152,1800,220));
            s.recentStats=J.obj("ttftMs",1400,"tps",62,"e2eMs",29000);
            runner.status="就绪";
            runner.busy=runner.engineBusy=false;
            ui.render();
            later(22,1100);
            break;
        case 22:
            ok("nightHome",ui.tokens.dark && find(root,"发布检查")!=null && find(root,"看改动")!=null);
            frame("night",0);
            break;
        default: throw new AssertionError("unexpected frame");
        }
    }
}
