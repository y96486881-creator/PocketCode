package dev.spike.codex;
import android.os.*;
import java.io.*;
import java.lang.reflect.*;
import java.util.*;
import org.json.*;

/** Inject only into the disposable d8 QA tree, never into a production APK. */
final class RunnerProbe {
    private final MainActivity ui;
    private final EngineService host;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final JSONObject record=new JSONObject();
    private SessionRunner first,second;
    private long start;
    private static boolean entered;
    static void run(MainActivity ui) {
        if(entered || !"dev.spike.codex.preview1629".equals(ui.getPackageName()))return;
        entered=true;
        new RunnerProbe(ui).setup();
    }
    private RunnerProbe(MainActivity ui){this.ui=ui;host=ui.engine.host;}
    void check(String label,boolean value) throws Exception {
        record.put(label,value);
        NativeKit.write(new File(ui.getFilesDir(),"runner-probe.json"),record.toString());
        if(!value)throw new AssertionError(label);
    }
    void setup(){
        try{
            first=host.selected;
            Profile cfg=new Profile("https://"+WorkspaceFiles.HOST+"/v1","model","default",true,false,false);
            first.saveProvider(null,"离线验证",cfg,UUID.randomUUID().toString(),false,true);
            first.newChat("文档项目");
            first.jobs.execute(()->main.post(this::launch));
        }catch(Throwable failure){failed(failure);}
    }
    void failed(Throwable failure){
        try{check(failure.getClass().getSimpleName(),false);}catch(Throwable ignored){}
    }
    int owners(String name)throws Exception {
        Field f=EngineService.class.getDeclaredField(name);f.setAccessible(true);
        return ((Set<?>)f.get(host)).size();
    }
    boolean awake() throws Exception {
        Field f=EngineService.class.getDeclaredField("wake");f.setAccessible(true);
        return ((PowerManager.WakeLock)f.get(host)).isHeld();
    }
    void launch(){
        try {
            start=SystemClock.elapsedRealtime();
            check("firstAdmitted",first.runLocal("sleep 7"));
            String active=first.providers.activeId;
            Profile cfg=first.profile;
            String fixture=UUID.randomUUID().toString();
            first.saveProvider(null,"备用",cfg,fixture,false,false);
            String added=first.lastSavedProvider;
            check("inactiveCreated",!added.equals(active)&&first.providers.activeId.equals(active));
            first.saveProvider(added,"备用二",cfg,fixture,false,false);
            check("inactiveEdited",first.providers.byId(added).label.equals("备用二"));
            check("copiedAndDeleted",first.duplicateProvider(added)&&first.deleteProvider(added));
            check("activeProtected",!first.deleteProvider(active));
            first.newChat("编译项目");
            second=host.selected;
            check("separateSession",second!=first && first.s!=second.s && first.busy && !second.busy);
            check("secondAdmitted",second.runLocal("sleep 13"));
            check("twoPowerAndForegroundOwners",owners("foreground")==2 && owners("power")==2 && awake());
            second.newChat("第三项目");
            SessionRunner other=host.selected;
            other.editDraft("保留文本");
            check("limitPreservesDraft",!other.runLocal("echo refused") && other.draft.equals("保留文本"));
            check("protectedDirectory",other.projectBusy(first.project)&&!other.projectBusy(other.project));
            other.loadFromWorkspace(first.local,first.scope);
            check("switchBack",host.selected==first&&first.busy&&second.busy&&host.runs.all().size()==2);
            first.loadFromWorkspace(second.local,second.scope);
            ui.render();
            main.postDelayed(this::poll,250);
        } catch(Throwable failure){failed(failure);}
    }
    void poll(){
        try{
            if(SystemClock.elapsedRealtime()-start>70000){check("timeout",false);return;}
            if(!first.busy&&!record.has("oneRemaining")){
                check("firstSuccess",TurnTools.terminal(first.s).contains("退出码 0"));
                check("oneRemaining",second.busy && owners("foreground")==1 && owners("power")==1 && awake());
            }
            if(first.busy||second.busy){main.postDelayed(this::poll,250);return;}
            check("secondSuccess",TurnTools.terminal(second.s).contains("退出码 0"));
            check("lastReleased",!awake()&&owners("power")==0&&owners("foreground")==0&&!host.runs.occupied());
            check("noCrossTalk",!TurnTools.terminal(second.s).contains("sleep 7")&&!TurnTools.terminal(first.s).contains("sleep 13"));
            second.s.rows.put("test",new SessionState.Row("回复",ChoiceBench.FOUR));
            ui.render();
            check("done",true);
        } catch(Throwable failure){failed(failure);}
    }
}
