package dev.spike.codex;

import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.UUID;
import org.json.*;

/** Only injected in a private D8 tree. All clicks, reductions and widgets use the app code. */
final class UxProbe164 {
    static BottomSheet dialog;
    static boolean started;
    final MainActivity ui;
    final SessionRunner runner;
    final TextView badge, action, stop, clock;
    final LinearLayout line, idle;
    final Handler handler = new Handler(Looper.getMainLooper());
    final JSONObject proof = new JSONObject();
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
                    LinearLayout line, LinearLayout idle) {
        if (started || !"dev.spike.codex.preview164".equals(ui.getPackageName())) return;
        started = true;
        new UxProbe164(ui, badge, action, stop, clock, line, idle).later(0, 3300);
    }

    UxProbe164(MainActivity ui, TextView badge, TextView action, TextView stop, TextView clock,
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
        if (next>0) later(next,5600);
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
        for(int i=1;i<=48;i++)output.append("PASS   test_release_").append(i).append('\n');
        item("started",J.obj("type","commandExecution","id","test","command","python3 -m pytest -v",
                "aggregatedOutput",output.toString()));
        ui.render();
    }

    void advance(int step) throws Exception {
        SessionState s=runner.s;
        View root=ui.getWindow().getDecorView();
        switch(step){
        case 0:
            Profile cfg=new Profile("https://"+WorkspaceFiles.HOST+"/v1","model","default",true,false,false);
            runner.saveProvider(null,"离线验证",cfg,UUID.randomUUID().toString(),false,true);
            runner.newChat("发布检查",false);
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
            for(String label:Usage.LABELS) {
                CheckBox box=(CheckBox)find(panel,label);
                if(box.isChecked())box.performClick();
            }
            ok("allOff","用量".contentEquals(badge.getText()));
            for(String label:Usage.LABELS)find(panel,label).performClick();
            ok("sevenSelected",runner.settings.text(Usage.PREF,"").equals("127"));
            dialog.dismiss();
            later(3,550);
            break;
        case 3:
            View strip=(View)badge.getParent();
            proof.put("badgePx",badge.getWidth()).put("stripPx",strip.getWidth());
            if(badge.getLineCount()!=1 || !strip.canScrollHorizontally(1))
                throw new AssertionError("scroll "+badge.getLineCount()+" "+badge.getWidth()+" "+strip.getWidth()+" "+badge.getText().length());
            ok("scrollable",badge.getWidth()>strip.getWidth());
            badge.performClick();
            later(15,450);
            break;
        case 15:
            for(String label:new String[]{"输入","输出","首字延迟"})find(dialog.getWindow().getDecorView(),label).performClick();
            dialog.dismiss();
            later(4,440);
            break;
        case 4:
            ok("preference",new LocalSettings(ui).text(Usage.PREF,"").equals("89"));
            ok("idle",idle.isShown() && !line.isShown() && badge.getLineCount()==1 && find(root,"看改动")!=null);
            idleHeight=idle.getHeight();
            frame("usage",5);
            break;
        case 5:
            badge.performClick();
            later(6,410);
            break;
        case 6:
            ok("reopened",((CheckBox)find(dialog.getWindow().getDecorView(),"总计")).isChecked());
            frame("metrics",7);
            break;
        case 7:
            dialog.dismiss();
            work();
            later(8,590);
            break;
        case 8:
            ok("singleRunRow",stop.isShown() && action.isShown() && action.getLineCount()==1 &&
                    stop.getParent()==line && action.getParent().getParent()==line && line.getHeight()==idleHeight);
            ok("topUsage",badge.isShown() && !idle.isShown() && find(root,"看改动")!=null);
            TextView button=find(root,"全屏查看");
            ok("automaticOutput",button!=null && find(root,"复制输出")!=null);
            View output=((ViewGroup)button.getParent().getParent()).getChildAt(1);
            int screen=ui.getResources().getDisplayMetrics().heightPixels;
            ok("bounded",output.canScrollVertically(1) && Math.abs(output.getHeight()-screen*.35f)<=1);
            proof.put("outputPx",output.getHeight()).put("screenPx",screen).put("barPx",idleHeight);
            previous=clock.getText().toString();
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
            frame("folded",13);
            break;
        case 13:
            ((View)find(root,"已完成 8 步").getParent()).performClick();
            later(14,450);
            break;
        case 14:
            ok("expanded",find(root,"查看 4 个文件")!=null && find(root,"搜索 2 次")!=null);
            frame("expanded",0);
            break;
        default: throw new AssertionError("unexpected frame");
        }
    }
}
