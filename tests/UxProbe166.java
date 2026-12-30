package dev.spike.codex;

import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.UUID;
import org.json.*;

/** Only injected in a private D8 tree. All clicks, reductions and widgets use the app code. */
final class UxProbe166 {
    static BottomSheet dialog;
    static boolean started;
    static EditText query;
    static TextView drawerButton, settings;
    static Runnable closeDrawer;
    static UxProbe166 first;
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
        if (!"dev.spike.codex.preview166".equals(ui.getPackageName())) return;
        if (started) {
            if (ui.tokens.dark && ui != first.ui) {
                UxProbe166 night=new UxProbe166(ui,badge,action,stop,clock,line,idle);
                night.proof=first.proof;
                night.later(20,1100);
            }
            return;
        }
        started = true;
        query=search; drawerButton=history; settings=more; closeDrawer=close;
        first=new UxProbe166(ui, badge, action, stop, clock, line, idle);
        first.later(0, 3100);
    }

    UxProbe166(MainActivity ui, TextView badge, TextView action, TextView stop, TextView clock,
               LinearLayout line, LinearLayout idle) {
        this.ui=ui; this.runner=ui.engine; this.badge=badge; this.action=action; this.stop=stop;
        this.clock=clock; this.line=line; this.idle=idle;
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
        proof.put(name,pass);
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
    static int opens;
    static boolean observeTarget(String target) {
        if (!target.equals("out/发布摘要.md")) return false;
        opens++;
        return true;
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
    void sample(boolean active) throws Exception {
        SessionState s=runner.s;
        s.clear("t");
        s.rows.put("intro",new SessionState.Row("你","跑一轮测试，再把发布摘要发给我。"));
        s.start("r");
        item("completed",J.obj("id","note","type","agentMessage","phase","commentary",
                "text","我核对了构建配置，正在验证改动。"));
        done("read1","cat app/AndroidManifest.xml");
        done("read2","cat README.md");
        item("completed",J.obj("id","note2","type","agentMessage","phase","commentary",
                "text","已整理好[发布说明](out/发布摘要.md)，可以先看。"));
        JSONObject cmd=J.obj("type","commandExecution","command","python3 -m pytest -q","id","cmd",
                "aggregatedOutput","test_manifest.py    18 passed\ntest_release.py     30 passed");
        item("started",cmd);
        if (!active) {
            item("completed",J.put(cmd,"exitCode",0));
            item("completed",J.obj("id","answer","type","agentMessage","phase","final_answer",
                    "text","48 项测试全部通过。版本号和适配范围都已写进摘要。"));
            s.event("turn/completed",J.obj("threadId","t","turn",J.obj("id","r","status","completed","durationMs",72000)));
        }
        s.contextWindow=380000;
        Usage.setLast(s,Usage.counts(178600,156000,1800,220));
        Usage.setTurn(s,Usage.counts(12400,12152,1800,220));
        Usage.setTotal(s,Usage.counts(14190800,13000000,1800,220));
        s.recentStats=J.obj("ttftMs",1400,"tps",62,"e2eMs",72000,"toolCalls",3);
        runner.settings.put(Usage.PREF,Usage.preference(511));
        runner.busy=runner.engineBusy=active;
        runner.measure=active?new PerfTelemetry.Turn(System.nanoTime()-29_000_000_000L,true,false):null;
        if (active) {
            runner.measure.first=runner.measure.start+1_400_000_000L;
            runner.measure.output=1800;
        }
        runner.status="就绪";
        ui.render();
    }

    String original, image;
    int[] pressed;
    long pressTime;
    int singleHeight;
    TextView pressedText;
    void advance(int step) throws Exception {
        View root=ui.getWindow().getDecorView();
        View sheet=dialog==null?null:dialog.getWindow().getDecorView();
        switch(step){
        case 0:
            Profile cfg=new Profile("https://"+WorkspaceFiles.HOST+"/v1","gpt-5.4","high",true,false,false);
            runner.saveProvider(null,"本地示例",cfg,UUID.randomUUID().toString(),false,true);
            runner.saveProvider(null,"工作账号",cfg,UUID.randomUUID().toString(),false,false);
            runner.activeProvider().cachedModels.add("gpt-5.3-codex");
            runner.activeProvider().cachedModels.add("gpt-5.4-mini");
            runner.newChat("发布检查",false);
            original=runner.local;
            runner.title="核对版本与测试结果";
            File dir=runner.kit.project(runner.project);
            NativeKit.write(new File(dir,"README.md"),"PocketCode");
            NativeKit.write(new File(dir,"build.sh"),"echo sample");
            NativeKit.write(new File(dir,"notes.md"),"Release");
            File out=NativeKit.dir(new File(dir,"out"));
            for (String path:new String[]{"发布摘要.md","测试日志.txt","版本说明.md"}) NativeKit.write(new File(out,path),"Sample");
            ok("day",!ui.tokens.dark);
            sample(true);
            runner.settings.put(Usage.PREF,Usage.preference(Usage.DEFAULT));
            ui.render();
            later(1,700); break;
        case 1:
            singleHeight=badge.getHeight();
            ok("defaults",badge.getLineCount()==1);
            runner.settings.put(Usage.PREF,Usage.preference(511));
            ui.render();
            later(2,700); break;
        case 2:
            ok("nine",badge.getLineCount()==2 && badge.getText().toString().contains("耗时"));
            ok("tabular","tnum".equals(badge.getFontFeatureSettings()) && "tnum".equals(clock.getFontFeatureSettings()));
            int width=badge.getWidth()-badge.getPaddingLeft()-badge.getPaddingRight();
            for(int i=0;i<2;i++)ok("fits"+i,badge.getLayout().getLineWidth(i)<=width);
            TextView send=find(root,"排队");
            if(send==null)send=find(root,"补充");
            if(send==null)send=find(root,"发送");
            ok("sendVisible",send!=null);
            proof.put("badge",badge.getText().toString()).put("sizePx",badge.getTextSize()).put("scale",badge.getTextScaleX())
                .put("usablePx",width).put("heightPx",badge.getHeight()).put("oneLinePx",singleHeight)
                .put("line1",badge.getLayout().getLineWidth(0)).put("line2",badge.getLayout().getLineWidth(1))
                .put("widthPx",root.getWidth()).put("inputHeight",send.getHeight());
            ok("composer",badge.getHeight()<=singleHeight+ui.dp(4) && send.isShown());
            android.text.TextPaint measure=new android.text.TextPaint(badge.getPaint());
            String dense=Usage.badge(runner.s,47,runner.measure.task(System.nanoTime()),511);
            proof.put("singleWidth",measure.measureText(dense));
            previous=clock.getText().toString();
            frame("running",3); break;
        case 3:
            ok("ticker",!previous.contentEquals(clock.getText()));
            tap(find(root,"已整理好"),5);
            later(4,380);break;
        case 4:
            proof.put("linkOpens",opens);
            ok("linkOnly",opens==1 && find(root,"选词")==null);
            tap(find(root,"发布摘要.md"),1);
            later(5,350);break;
        case 5:
            proof.put("attachmentOpens",opens);
            ok("attachmentOnly",opens==2 && find(root,"选词")==null);
            tap(find(root,"已整理好"),1);
            later(6,450);break;
        case 6:
            ok("tapOpens",find(root,"选词")!=null);
            frame("actions",7);break;
        case 7:
            int[] pos={root.getWidth()-6,root.getHeight()/2};
            long now=SystemClock.uptimeMillis();
            event(pos,now,0);
            event(pos,now,1);
            later(8,400);break;
        case 8:
            ok("blankCloses",find(root,"选词")==null);
            sample(false);
            badge.performClick();
            later(9,750);break;
        case 9:
            int[] left=new int[2],right=new int[2];
            for(String label:Usage.LABELS)ok("checked "+label,((CheckBox)find(sheet,label)).isChecked());
            find(sheet,"已用上下文").getLocationOnScreen(left);
            find(sheet,"输入").getLocationOnScreen(right);
            ok("aligned",left[1]==right[1] && left[0]<right[0]);
            ok("twoButtons",find(sheet,"精简对话").getLineCount()==1 && find(sheet,"累计与工具").getLineCount()==1);
            proof.put("columnTops",J.arr(left[1],right[1]));
            frame("metrics",10);break;
        case 10:
            dialog.dismiss();
            ui.projects();
            later(11,1050);break;
        case 11:
            ok("collapsed",find(sheet,"交付产物箱 · 3")!=null && find(sheet,"导出后自动删除")==null);
            frame("workspace",12);break;
        case 12:
            click(sheet,"交付产物箱");
            ok("expands",find(sheet,"导出后自动删除")!=null);
            click(sheet,"交付产物箱");
            ok("recloses",find(sheet,"导出后自动删除")==null);
            dialog.dismiss();
            ui.openModelPicker();
            later(13,700);break;
        case 13:
            ok("modelTab",find(dialog.fixed,"模型").isSelected());
            frame("model",14);break;
        case 14:
            click(dialog.fixed,"思考深度");
            later(15,540);break;
        case 15:
            ok("effortTab",find(dialog.fixed,"思考深度").isSelected() && find(sheet,"high").isSelected());
            frame("depth",16);break;
        case 16:
            dialog.dismiss();
            String[] titles={"常用发布流程",runner.title,"校验资源路径","整理项目文档"};
            for(int n=0;n<titles.length;n++){
                String id=n==1?original:ProviderStore.uid();
                JSONObject row=PhoneEvents.save(runner.s,id,runner.activeProvider().scope,runner.project,titles[n],false);
                java.util.Calendar day=java.util.Calendar.getInstance();
                day.add(java.util.Calendar.DATE,n==0?-7:1-n);
                row.put("time",day.getTimeInMillis());
                HistoryStore.persist(runner.kit.history,row);
                if (n==0) HistoryStore.togglePin(runner.kit.history,id);
            }
            drawerButton.performClick();
            later(17,1200);break;
        case 17:
            ok("grouped",find(root,"更早")!=null && find(root,"昨天")!=null);
            frame("drawer",18);break;
        case 18:
            closeDrawer.run();
            ui.providerManager();
            later(19,720);break;
        case 19:
            frame("accounts",21);break;
        case 21:
            click(sheet,"工作账号");
            later(22,700);break;
        case 22:
            frame("provider",23);break;
        case 23:
            click(sheet,"仅筛选该账号历史");
            later(24,850);break;
        case 24:
            ok("filterOnly",original.equals(runner.local) && runner.activeProvider().label.equals("本地示例")
                && find(root,"工作账号")!=null);
            closeDrawer.run();
            runner.editDraft("待发送的草稿");
            File staged=new File(NativeKit.dir(runner.imageDir()),"img-1734567891234-abcdef.png");
            try(FileOutputStream output=new FileOutputStream(staged)){
                android.graphics.Bitmap.createBitmap(6,6,android.graphics.Bitmap.Config.ARGB_8888)
                    .compress(android.graphics.Bitmap.CompressFormat.PNG,100,output);
            }
            image=staged.getCanonicalPath();
            runner.pendingImages.add(image);
            ui.providerManager();
            later(25,700);break;
        case 25:
            click(sheet,"工作账号");
            later(26,600);break;
        case 26:
            click(sheet,"切到此服务商并新建对话");
            later(27,950);break;
        case 27:
            ok("switchPreservesDraft",!original.equals(runner.local) && runner.activeProvider().label.equals("工作账号")
                    && runner.draft.equals("待发送的草稿") && runner.pendingImages.size()==1
                    && runner.pendingImages.contains(image) && new File(image).isFile() && runner.s.rows.isEmpty());
            runner.settings.put("appearance","dark");
            ui.recreate();break;
        case 20:
            if (!runner.configured()) {
                Profile nightConfig=new Profile("https://"+WorkspaceFiles.HOST+"/v1","gpt-5.4","high",true,false,false);
                runner.saveProvider(null,"夜间示例",nightConfig,UUID.randomUUID().toString(),false,true);
            }
            runner.newChat("发布检查",false);
            sample(false);
            later(28,1000);break;
        case 28:
            pressedText=find(root,"我核对了");
            pressed=xy(pressedText,2);
            pressTime=SystemClock.uptimeMillis();
            event(pressed,pressTime,0);
            later(29,ViewConfiguration.getLongPressTimeout()+400);break;
        case 29:
            event(pressed,pressTime,1);
            later(30,450);break;
        case 30:
            proof.put("longPressMs",SystemClock.uptimeMillis()-pressTime-450);
            ok("selectedText",pressedText.hasSelection());
            ok("noActionsOnLongPress",find(root,"选词")==null);
            tap(pressedText,3);
            later(31,820);break;
        case 31:
            ok("night",ui.tokens.dark && find(root,"48 项测试")!=null);
            frame("night",0);break;
        }
    }
}
