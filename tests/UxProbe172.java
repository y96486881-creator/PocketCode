package dev.spike.codex;

import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.UUID;
import org.json.*;

/** Only injected in a private D8 tree. All clicks, reductions and widgets use the app code. */
final class UxProbe172 {
    static BottomSheet dialog;
    static int resume;
    static final JSONObject proof=new JSONObject();
    static volatile String art="";
    final MainActivity ui;
    final SessionRunner runner;
    final ListView list;
    final LinearLayout tabs;
    final TextView status;
    final TextView[] buttons;
    final Handler handler = new Handler(Looper.getMainLooper());
    final File report;
    TextView pressed;
    int[] point;
    long down;
    String anchor;

    static void display(MainActivity ui, int display, boolean focus) {
        if (display > 0 && !focus) return;
        try {
            new File(ui.getFilesDir(), display > 0 ? "secondary-focus" : "primary-leak").createNewFile();
        } catch (IOException ex) { throw new AssertionError("display latch"); }
    }

    static void run(MainActivity ui,ListView list,LinearLayout tabs,TextView status,TextView... buttons) {
        if (!"dev.spike.codex.preview172".equals(ui.getPackageName()) || resume<0) return;
        int step=resume;
        resume=-1;
        UxProbe172 p=new UxProbe172(ui,list,tabs,status,buttons);
        if (step==0) new Thread(()->{
            try {
                File base=new File(ui.getFilesDir(),"test-only");
                ArtToml171.verify(new NativeKit(new File(base,"files"),new File(base,"cache"),
                        new File(ui.getApplicationInfo().nativeLibraryDir),ui.getAssets()::open),false);
                art="strict startup and thread/start";
            } catch(Throwable t){ art=t.getClass().getSimpleName()+" at "+t.getStackTrace()[0].getLineNumber(); }
        }).start();
        p.later(step,step==0?2900:1150);
    }

    UxProbe172(MainActivity ui,ListView list,LinearLayout tabs,TextView status,TextView[] buttons) {
        this.ui=ui; runner=ui.engine;this.list=list;this.tabs=tabs;this.status=status;this.buttons=buttons;
        report=new File(ui.getFilesDir(),"ux-report.json");
    }

    void later(int step, int ms) {
        handler.postDelayed(() -> {
            try { advance(step); }
            catch (Throwable e) {
                try { NativeKit.write(report,J.obj("failure",e.getClass().getSimpleName(),"step",step,"line",e.getStackTrace()[0].getLineNumber(),
                        "detail",e instanceof AssertionError ? e.getMessage() : "").toString()); }
                catch (IOException ignored) {}
            }
        }, ms);
    }

    void ok(String name, boolean pass) throws Exception {
        if(!pass) throw new AssertionError(name);
        proof.put(name,true);
    }

    void frame(String name, int next) throws Exception {
        if (next==0) {
            java.util.Iterator<String> fields=proof.keys();
            while(fields.hasNext()) {
                String key=fields.next();
                if(Boolean.FALSE.equals(proof.opt(key)))throw new AssertionError(key);
            }
        }
        proof.put("frame",name);
        NativeKit.write(report,proof.toString());
        if (next>0) later(next,3200);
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
    int[] xy(TextView v,int offset) {
        int[] point=new int[2];
        v.getLocationOnScreen(point);
        point[0]+=v.getTotalPaddingLeft()+(int)v.getLayout().getPrimaryHorizontal(offset)+2;
        point[1]+=v.getTotalPaddingTop()+v.getLineHeight()/2;
        return point;
    }
    void event(int[] xy,long down,int what) {
        MotionEvent event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),what,xy[0],xy[1],0);
        ui.dispatchTouchEvent(event);
        event.recycle();
    }
    void tap(TextView v,int offset){
        int[] xy=xy(v,offset);
        long now=SystemClock.uptimeMillis();
        event(xy,now,MotionEvent.ACTION_DOWN);
        event(xy,now,MotionEvent.ACTION_UP);
    }
    void click(View root,String label) {
        View target=find(root,label);
        if(target==null) throw new AssertionError("missing "+label);
        while (!target.isClickable()) target=(View)target.getParent();
        target.performClick();
    }
    void note(int n,String text){
        item("completed",J.obj("id","note"+n,"type","agentMessage","phase","commentary","text",text));
    }
    void sample(boolean active) throws Exception {
        SessionState s=runner.s;
        s.clear("t");
        s.rows.put("intro",new SessionState.Row("你","帮我检查发布包，跑完测试后汇报结果。"));
        s.start("r");
        note(1,"我先核对清单和依赖版本。");
        for(int i=0;i<40;i++)done("read"+i,"cat config/module"+i+".json");
        note(2,"版本一致，正在检查各模块的兼容性。");
        for(int i=0;i<79;i++)done("test"+i,"python3 -m pytest tests/test_module_"+i+".py");
        note(3,"模块检查通过了，最后验证安装包。");
        StringBuilder output=new StringBuilder();
        for(int i=1;i<221;i++)output.append("PASS  module-").append(i).append("   16 KiB\n");
        JSONObject cmd=J.obj("type","commandExecution","command","python3 tools/verify.py","id","cmd",
                "aggregatedOutput",active?"Checking APK signature…":output.toString());
        item("started",cmd);
        if(!active) {
            item("completed",J.put(cmd,"exitCode",0));
            item("completed",J.obj("id","answer","type","agentMessage","phase","final_answer",
                    "text","120 项检查全部通过，签名和对齐均正常。"));
            s.event("turn/completed",J.obj("threadId","t","turn",J.obj("id","r","status","completed","durationMs",72000)));
        }
        s.contextWindow=380000;
        Usage.setLast(s,Usage.counts(178600,156000,1800,220));
        Usage.setTurn(s,Usage.counts(12400,12152,1800,220));
        Usage.setTotal(s,Usage.counts(14190800,13000000,1800,220));
        s.recentStats=J.obj("ttftMs",1400,"tps",62,"e2eMs",72000,"toolCalls",120);
        runner.busy=runner.engineBusy=active;
        runner.measure=active?new PerfTelemetry.Turn(System.nanoTime()-29_000_000_000L,true,false):null;
        if(active) {runner.measure.first=runner.measure.start+1_400_000_000L;runner.measure.output=1800;}
        runner.status="就绪";
        ui.render();
    }
    void sizes(String name) throws Exception {
        JSONArray metrics=new JSONArray();
        for(TextView b:buttons){
            ok(name+b.getText(), b.getTop()==buttons[0].getTop() && b.getHeight()==buttons[0].getHeight()
                    && b.getHeight()==ui.dp(42) && b.getLineCount()==1);
            metrics.put(J.obj("label",b.getText().toString(),"top",b.getTop(),"height",b.getHeight(),
                    "bottom",b.getBottom(),"baseline",b.getBaseline()));
        }
        proof.put(name,metrics);
    }
    void heads(int expected)throws Exception{
        int n=0;
        for(int i=0;i<list.getChildCount();i++){
            TextView v=find(list.getChildAt(i),"编程助手");
            if(v!=null && v.getCompoundDrawablesRelative()[0]!=null
                    && v.getCompoundDrawablesRelative()[2]==null)n++;
        }
        proof.put("heads"+expected,n);
        ok("sender icons "+expected,n==expected);
    }
    int position(String key){
        for(int i=0;i<list.getCount();i++)if(key.equals(list.getItemAtPosition(i)))return i;
        throw new AssertionError("row absent "+key);
    }
    View row(String key){
        View v=list.getChildAt(position(key)-list.getFirstVisiblePosition());
        if(v==null)throw new AssertionError("not visible "+key);
        return v;
    }
    void visible(String key)throws Exception{
        View v=row(key);
        proof.put("anchor "+key,v.getTop());
        ok("anchor in viewport "+key,v.getTop()>=0 && v.getBottom()<=list.getHeight());
    }
    void actions(boolean retry)throws Exception{
        TextView copy=find(list,"复制");
        ok("actions "+retry,copy!=null && find(list,"分叉")!=null && (find(list,"重试")!=null)==retry
                && find(list,"选词")==null && find(list,"分享")==null
                && ((View)copy.getParent()).getWidth()<list.getWidth()*0.6);
    }
    void advance(int step) throws Exception {
        String outer=TimelineWindow.summary("r"),batch="\0reads:read0",end="\0close:";
        switch(step){
        case 0:
            Profile cfg=new Profile("https://"+WorkspaceFiles.HOST+"/v1","gpt-5.4","high",true,false,false);
            runner.saveProvider(null,"本地示例",cfg,UUID.randomUUID().toString(),false,true);
            runner.newChat("发布检查",false);
            runner.title="检查发布包";
            sample(true);
            later(1,900);break;
        case 1:
            sizes("busy");
            heads(3);
            ok("single light status",tabs.getVisibility()==View.GONE && status.getText().toString().startsWith("● 运行中"));
            ok("120 steps",runner.s.trace("r").count()==120);
            frame("running",2);break;
        case 2:
            tap(find(list,"版本一致"),1);later(3,520);break;
        case 3:
            actions(false);frame("actions",4);break;
        case 4:
            tap(find(list,"版本一致"),1);later(5,350);break;
        case 5:
            sample(false);later(6,600);break;
        case 6:
            sizes("idle");
            heads(4);
            tap(find(list,"120 项检查"),2);later(7,460);break;
        case 7:
            actions(true);frame("final",8);break;
        case 8:
            tap(find(list,"120 项检查"),2);later(9,380);break;
        case 9:
            click(row("\0segment:cmd"),"查看过程");later(10,500);break;
        case 10:
            click(row("cmd"),"▸");later(11,520);break;
        case 11:
            list.setSelectionFromTop(position("cmd"),0);later(12,380);break;
        case 12:
            TextView output=find(row("cmd"),"PASS");
            ((ScrollView)output.getParent()).fullScroll(View.FOCUS_DOWN);
            later(13,530);break;
        case 13:
            frame("terminal",14);break;
        case 14:
            click(row("cmd"),"收起 ▲");later(15,540);break;
        case 15:
            visible("cmd");
            ok("terminal closed",find(row("cmd"),"复制输出")==null);
            click(row("\0segment:cmd"),"收起过程");later(16,530);break;
        case 16:
            list.setSelection(0);later(17,360);break;
        case 17:
            click(row(outer),"查看过程");later(18,470);break;
        case 18:
            click(row(batch),"查看 40");later(19,450);break;
        case 19:
            list.setSelectionFromTop(position(end+batch),list.getHeight()/2);
            later(20,580);break;
        case 20:
            frame("batch",21);break;
        case 21:
            click(row(end+batch),"收起 ▲");later(22,550);break;
        case 22:
            visible(batch);
            ok("nested batch closed",list.getCount()<20 && row(end+outer)!=null);
            click(row(end+outer),"收起过程 ▲");later(23,520);break;
        case 23:
            visible(outer);
            ok("section closed",list.getCount()==8);
            frame("folded",24);break;
        case 24:
            TextView user=find(row("intro"),"你");
            ok("user avatar on right",user!=null && user.getCompoundDrawables()[0]==null
                    && user.getCompoundDrawables()[2]!=null
                    && (Gravity.getAbsoluteGravity(user.getGravity(),user.getLayoutDirection())
                        & Gravity.HORIZONTAL_GRAVITY_MASK)==Gravity.RIGHT);
            tap(find(list,"帮我检查"),1);later(25,420);break;
        case 25:
            actions(true);
            ok("user retry",find(list,"重试")!=null);
            tap(find(list,"帮我检查"),1);later(26,380);break;
        case 26:
            pressed=find(list,"版本一致");point=xy(pressed,2);down=SystemClock.uptimeMillis();
            event(point,down,0);later(27,ViewConfiguration.getLongPressTimeout()+300);break;
        case 27:
            event(point,down,1);later(28,400);break;
        case 28:
            ok("native selection",pressed.hasSelection() && find(list,"分叉")==null);
            tap(pressed,3);later(29,740);break;
        case 29:
            ui.settingsMenu();later(30,540);break;
        case 30:
            go("主题风格");later(31,600);break;
        case 31:
            frame("themes",32);break;
        case 32:
            resume=33;go("松烟青黛");break;
        case 33:
            ok("persisted pine",ui.tokens.ACCENT==0xff1e665e && "pine".equals(runner.settings.text("accent_palette","")));
            ui.settingsMenu();later(34,500);break;
        case 34:
            go("主题风格");later(35,580);break;
        case 35:
            resume=36;go("夜间");break;
        case 36:
            ok("persisted night",ui.tokens.ACCENT==0xff6ec8bc && ui.tokens.dark);
            runner.newChat("发布检查",false);
            sample(false);later(37,800);break;
        case 37:
            proof.put("ART",art);
            ok("ART 171",art.startsWith("strict"));
            frame("night",0);break;
        }
    }
}
