package dev.spike.codex;

import android.app.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import org.json.*;

/** Isolated D8 fixture. All widgets, callbacks and storage are the production implementations. */
final class UxProbe163 {
    private static boolean entered;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final MainActivity ui;
    private final SessionRunner runner;
    private final EditText input;
    private final TextView expand,stop,count;
    private final ReadingScroll suggestions;
    private final JSONObject proof=new JSONObject();
    private final String message="请帮我整理这次发布的变更说明。\n\n一、输入与键盘\n说明如何展开长消息，并演示如何选择项目里的文件。\n\n二、阅读命令输出\n保留对话上下文，附一段输出示例。\n\n三、交付检查\n列出版本号、签名验证和回归结果。";
    private final File report;
    private File picture;
    private String original;

    static void run(MainActivity ui,EditText field,TextView expand,TextView stop,ReadingScroll list,TextView count){
        if(entered || !"dev.spike.codex.preview163".equals(ui.getPackageName()))return;
        entered=true;
        new UxProbe163(ui,field,expand,stop,list,count).later(0,650);
    }

    UxProbe163(MainActivity ui,EditText field,TextView expand,TextView stop,ReadingScroll list,TextView count){
        this.ui=ui;this.runner=ui.engine;this.input=field;this.expand=expand;this.stop=stop;
        this.suggestions=list;this.count=count;report=new File(ui.getFilesDir(),"ux-report.json");
    }
    void later(int step,int millis){
        main.postDelayed(()->{
            try{advance(step);}catch(Throwable error){
                try{NativeKit.write(report,J.obj("failure",error.getClass().getSimpleName(),"step",step,
                        "detail",error instanceof AssertionError?error.getMessage():"").toString());}
                catch(IOException ignored){}
            }
        },millis);
    }
    void ok(String name,boolean value)throws Exception{
        if(!value)throw new AssertionError(name);
        proof.put(name,true);
    }
    void frame(String name,int next)throws Exception{
        proof.put("frame",name);
        NativeKit.write(report,proof.toString());
        if(next>0)later(next,4200);
    }
    View find(View v,String text){
        if(v instanceof TextView && text.contentEquals(((TextView)v).getText()))return v;
        if(v instanceof ViewGroup){
            ViewGroup group=(ViewGroup)v;
            for(int i=0;i<group.getChildCount();i++){
                View match=find(group.getChildAt(i),text);
                if(match!=null)return match;
            }
        }
        return null;
    }

    @SuppressWarnings("deprecation")
    void advance(int step)throws Exception{
        SessionState state=runner.s;
        switch(step){
        case 0:
            Profile cfg=new Profile("https://"+WorkspaceFiles.HOST+"/v1","model","default",true,false,false);
            runner.saveProvider(null,"离线验证",cfg,UUID.randomUUID().toString(),false,true);
            runner.newChat("移动端验收",false);
            ui.render();
            runner.engineBusy=true;
            state.clear("t");state.start("r");
            runner.event(0,UserQuestion.METHOD,J.obj("threadId","t","turnId","r","itemId","a","isBlocking",true,
                    "questions",J.arr(J.obj("id","q","question","需要输出报告吗？"))));
            ok("channelHigh",runner.notes.getNotificationChannel("human").getImportance()==NotificationManager.IMPORTANCE_HIGH);
            ok("alertUsesHuman","human".equals(runner.notification(true).getChannelId()));
            Notification.Action[] actions=runner.notification(false).actions;
            ok("stopOpensActivity",actions!=null && actions.length==1 && "停止".contentEquals(actions[0].title)
                    && actions[0].actionIntent.isActivity());
            // Read after the immediately submitted write, before any answer or subsequent save.
            String local=runner.local;
            runner.archive.execute(()->{
                boolean saved=false;
                try{JSONObject obj=HistoryStore.read(new File(runner.kit.history,local+".json"));
                    saved=obj.optBoolean("running") && J.array(obj,"waiting163").length()==1;}
                catch(Exception ignored){}
                later(saved?1:-1,1);
            });
            state.clearQuestions();
            runner.engineBusy=false;
            runner.change();
            break;
        case 1:
            ok("immediateQuestionOnDisk",true);
            state.clear("");
            state.rows.put("intro",new SessionState.Row("你","请检查最近的构建结果，列出各模块状态。"));
            runner.status="就绪";
            ui.render();
            input.setText("第一行\n第二行\n第三行");
            later(2,180);
            break;
        case 2:
            ok("threeLinesHidden",expand.getVisibility()==View.GONE);
            picture=new File(NativeKit.dir(runner.imageDir()),"img-163-abcdef.png");
            android.graphics.Bitmap sample=android.graphics.Bitmap.createBitmap(48,48,android.graphics.Bitmap.Config.ARGB_8888);
            sample.eraseColor(ui.tokens.ACCENT);
            try(OutputStream out=new FileOutputStream(picture)){
                sample.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out);
            }
            runner.pendingImages.add(picture.getCanonicalPath());
            ui.render();
            input.setText(message);
            input.setSelection(4,9);
            later(3,220);
            break;
        case 3:
            ok("expandVisible",expand.isShown());
            expand.performClick();
            later(4,300);
            break;
        case 4:
            ok("sameSelection",input.getSelectionStart()==4 && input.getSelectionEnd()==9);
            ok("sameDraft",runner.draft.equals(message) && count.getText().toString().startsWith(""+Handoff.count(message)));
            ok("expandedHeight",input.getHeight()>ui.getResources().getDisplayMetrics().heightPixels*.5f);
            ok("keptAttachment",picture.isFile() && runner.pendingImages.contains(picture.getCanonicalPath()));
            frame("composer",5);
            break;
        case 5:
            ui.onBackPressed();
            ok("collapseSelection",message.contentEquals(input.getText()) && input.getSelectionEnd()==9);
            runner.engineBusy=runner.busy=true;
            runner.measure=new PerfTelemetry.Turn(System.nanoTime(),true,false);
            ui.render();
            ok("photoShowsQueue",find(ui.getWindow().getDecorView(),"排队")!=null);
            ok("acceptedPhoto",runner.follow(message));
            Outbox.Message queued=state.outbox.next();
            ok("queuedPhoto",runner.pendingImages.isEmpty() && queued.images.size()==1 && queued.resolve(runner.imageDir()).size()==1);
            runner.revoke(queued);
            runner.engineBusy=runner.busy=false;
            runner.measure=null;
            ui.render();
            input.setText("/");input.setSelection(1);
            later(6,300);
            break;
        case 6:
            ok("revokedPhoto",!picture.exists());
            ok("listScroll",suggestions.isShown() && suggestions.canScrollVertically(1));
            frame("suggestions",7);
            break;
        case 7:
            ui.onBackPressed();
            ok("candidateBack",!suggestions.isShown() && "/".contentEquals(input.getText()));
            input.setText("");
            String cmd="python3 -m pytest -v";
            StringBuilder result=new StringBuilder(cmd).append('\n');
            for(int i=1;i<=180;i++)result.append("tests/test_ui.py::test_case_").append(i).append("  PASSED\n");
            SessionState.Row row=new SessionState.Row("命令",result.toString());
            row.title=cmd;row.exitCode=0;
            state.rows.put("build",row);state.focus.toggle("build",false);
            ui.render();
            later(8,550);
            break;
        case 8:
            View button=find(ui.getWindow().getDecorView(),"全屏查看");
            ok("commandActions",button!=null && button.isShown());
            ViewGroup card=(ViewGroup)button.getParent().getParent();
            int pixels=card.getChildAt(1).getHeight(),height=ui.getResources().getDisplayMetrics().heightPixels;
            proof.put("outputPx",pixels);proof.put("screenPx",height);
            ok("nestedScroll",card.getChildAt(1).canScrollVertically(1) && Math.abs(pixels-height*.35f)<=1);
            frame("command",9);
            break;
        case 9:
            find(ui.getWindow().getDecorView(),"全屏查看").performClick();
            later(10,300);
            break;
        case 10:
            ok("readonlyLog",find(ui.getWindow().getDecorView(),"命令输出 · 只读").isShown());
            frame("log",11);
            break;
        case 11:
            ui.onBackPressed();
            ok("logBack",find(ui.getWindow().getDecorView(),"命令输出 · 只读")==null);
            original=runner.local;
            runner.browseNew("示例项目");
            ui.render();
            ok("historyVisible",runner.page!=null && !input.isShown());
            ui.onBackPressed();
            ui.render();
            ok("historyBack",runner.page==null && runner.local.equals(original) && input.isShown());
            ok("passiveInputUnfocused",!input.hasFocus());
            ok("running",runner.runLocal("sleep 15"));
            later(12,550);
            break;
        case 12:
            ok("stopVisible",stop.isShown());
            stop.performClick();
            later(13,520);
            break;
        case 13:
            ok("noSingleTapStop",runner.busy && runner.terminal!=null);
            frame("stop",0);
            break;
        default: throw new AssertionError("question missing from disk");
        }
    }
}
