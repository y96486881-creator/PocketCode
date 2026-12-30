package dev.spike.codex;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.hardware.display.*;
import android.os.*;
import android.view.*;
import android.view.accessibility.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.json.*;
import static dev.spike.codex.InspectionPolicy.*;

/** Launched only by app_process. Private inherited stdio, one target and one display per process. */
public final class InspectionDaemon {
    private final AtomicReference<VirtualDisplay> display=new AtomicReference<>();
    private final AtomicBoolean closing=new AtomicBoolean();
    private final Fuse fuse=new Fuse();
    private final BlockingQueue<String> requests=new ArrayBlockingQueue<>(4);
    private volatile long beat=now(),busySince;
    private volatile int id;
    private Context context;
    private String target;
    private UiAutomation automation;
    private InspectionFrames frames;
    private Object wm;
    private Class<?> windowApi;
    private volatile long launched;
    private final Object launchLock=new Object();
    static final String START_FLAGS="0x18810000"; // NEW_TASK | MULTIPLE_TASK | NO_ANIMATION | EXCLUDE_FROM_RECENTS
    static final int STOP_LIMIT_MS=450;
    private boolean active;
    private int uid;
    private ComponentName entry;
    private static long now(){return SystemClock.elapsedRealtime();}

    interface Cleanup {
        void remove(String name,int screen) throws Exception;
        void force(String[] argv) throws Exception;
    }

    static void cleanup(long started,String name,int screen,Cleanup service) {
        if(started<=0 || screen<=0 || "dev.spike.codex".equals(name) || !allowed(name))return;
        // Some vendors omit excluded tasks entirely, or have already dropped the display.
        try {service.remove(name,screen);} catch(Throwable ignored){}
        try {service.force(new String[]{"/system/bin/cmd","activity","force-stop","--user","0",name});}
        catch(Throwable ignored){}
    }

    static boolean ownedTask(String name,String owner,int screen,int taskScreen,int user,int taskId) {
        return screen>0 && screen==taskScreen && user==0 && taskId>0 && name.equals(owner);
    }

    private static int screenOf(Object task) throws Exception {
        return task.getClass().getField("displayId").getInt(task);
    }

    private final Cleanup system=new Cleanup(){
        private int released;
        public void remove(String name,int screen) throws Exception {
            released=screen;
            Class<?> api=Class.forName("android.app.IActivityTaskManager");
            Object atm=Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
            Object slice=api.getMethod("getRecentTasks",int.class,int.class,int.class)
                    .invoke(atm,128,ActivityManager.RECENT_WITH_EXCLUDED,0);
            for(Object row:(List<?>)slice.getClass().getMethod("getList").invoke(slice)){
                ActivityManager.RecentTaskInfo task=(ActivityManager.RecentTaskInfo)row;
                ComponentName base=task.baseIntent==null?null:task.baseIntent.getComponent();
                if(base!=null && ownedTask(name,base.getPackageName(),screen,screenOf(task),
                        row.getClass().getField("userId").getInt(row),task.persistentId))
                    api.getMethod("removeTask",int.class).invoke(atm,task.persistentId);
            }
        }
        public void force(String[] argv) throws Exception {
            if(context.getPackageManager().getApplicationInfo(target,0).uid!=uid
                    || onOtherDisplay(released))return;
            java.lang.Process child=new ProcessBuilder(argv).redirectErrorStream(true).start();
            child.waitFor(300,TimeUnit.MILLISECONDS);
        }
    };

    private void stop() {
        if(!closing.compareAndSet(false,true))return;
        new Thread(()->{SystemClock.sleep(STOP_LIMIT_MS);Runtime.getRuntime().halt(1);},"release-limit").start();
        try {
            int screen;
            synchronized(launchLock) {
                screen=id;
                id=0;
                VirtualDisplay d=display.getAndSet(null);
                try {if(d!=null)d.release();} catch(Throwable ignored){}
            }
            cleanup(launched,target,screen,system);
            try {if(frames!=null)frames.close();} catch(Throwable ignored){}
            try {if(automation!=null)UiAutomation.class.getMethod("disconnect").invoke(automation);}
            catch(Throwable ignored){}
        } finally{Runtime.getRuntime().halt(0);}
    }

    private void mainLoop() {
        PrintStream replies=System.out;
        new Thread(()->{
            while(!closing.get()){
                long t=now(),busy=busySince;
                if(t-beat>3800 || busy>0 && t-busy>3900) {stop();return;}
                SystemClock.sleep(50);
            }
        },"lease").start();
        new Thread(()->{
            try {
                InputStream in=new BufferedInputStream(System.in);
                for(String line;(line=line(in,4096))!=null;){
                    // Empty transport lines are heartbeats. They never execute a command.
                    if(line.isEmpty()){beat=now();continue;}
                    if(!requests.offer(line))break;
                }
            } catch(IOException ignored){}finally{stop();}
        },"parent").start();
        try {
            while(!closing.get()){
                String line=requests.take();
                busySince=now();
                JSONObject result;
                boolean end=false;
                try {
                    JSONObject req=new JSONObject(line);
                    String cmd=validate(req,id,target);
                    beat=now();
                    result=execute(cmd,req);
                    end=cmd.equals("destroy_display");
                }catch(SecurityException|JSONException denied){
                    result=J.obj("status","DENIED");
                    if((target!=null && id==0) || (launched>0&&!active))end=true;
                }
                catch(Throwable fail){result=J.obj("status","UNAVAILABLE","reason",fail.getClass().getSimpleName());end=true;}
                replies.println(result);
                replies.flush();
                busySince=0;
                if(end || replies.checkError())break;
            }
        } catch(Throwable ignored){}finally{stop();}
    }

    static JSONObject immediateReply(String cmd,int id,boolean active,Fuse fuse) {
        if(cmd.equals("destroy_display"))return J.obj("status","OK","displayId",id);
        if(!active)throw new SecurityException();
        if(cmd.equals("inject_action")&&fuse.open())return J.obj("status","FUSED","displayId",id);
        return null;
    }

    private JSONObject execute(String cmd,JSONObject req) throws Exception {
        if(cmd.equals("create_display")) {
            target=J.s(req,"package");
            create();
            return J.obj("status","OK","displayId",id,"ime","hide");
        }
        verify();
        if(cmd.equals("destroy_display"))return immediateReply(cmd,id,active,fuse);
        frames.window(true);
        try {return observe(cmd,req);}
        finally {frames.window(false);}
    }

    private JSONObject observe(String cmd,JSONObject req) throws Exception {
        if(cmd.equals("launch_app")) {
            if(launched!=0)throw new SecurityException();
            launch();
            Snapshot page=stable(launched);
            active=true;
            return page.output("OK");
        }
        JSONObject reply=immediateReply(cmd,id,active,fuse);
        if(reply!=null)return reply;
        Snapshot page=stable(now());
        if(cmd.equals("dump_tree"))return page.output("OK");
        if(cmd.equals("capture_frame")){
            Bitmap b=frames.copy(id,launched);
            try {
                verify();
                Snapshot last=read();
                if(last==null || !page.hash.equals(last.hash))throw new SecurityException();
                if(!page.secrets.isEmpty()) {
                    Canvas c=new Canvas(b);
                    for(Rect r:page.secrets) {
                        c.save();
                        c.clipRect(r);
                        c.drawColor(Color.DKGRAY);
                        c.restore();
                    }
                }
            } catch(Exception e) {b.recycle();throw e;}
            frames.window(false);
            String image=InspectionFrames.encode(b,page.nodes,req.getBoolean("som"));
            return J.obj("status","OK","displayId",id,"trust",WARNING,"hash",page.hash,
                    "mime","image/webp","image",image,"som",req.getBoolean("som"));
        }
        if(!cmd.equals("inject_action")||!page.hash.equals(req.opt("hash")))throw new SecurityException();
        int index=number(req,"node")-1;
        if(index>=page.refs.size())throw new SecurityException();
        AccessibilityNodeInfo node=page.refs.get(index);
        verify();
        Snapshot check=read();
        if (check==null || !page.hash.equals(check.hash) || !node.refresh() || !owned(node)
                || node.isPassword() || !node.isEnabled() || !node.isVisibleToUser())throw new SecurityException();
        Rect bounds=new Rect();
        node.getBoundsInScreen(bounds);
        if(!bounds.intersect(0,0,WIDTH,HEIGHT))throw new SecurityException();
        long start=now();
        if(req.getString("action").equals("click")){
            if(!node.isClickable())throw new SecurityException();
            node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        }else{
            if(!node.isEditable() || !node.isFocused())throw new SecurityException();
            Bundle text=new Bundle();
            text.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,req.getString("text"));
            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,text);
        }
        Snapshot after=stable(start);
        if(after.hash.equals(page.hash))after=stable(now());
        return J.put(after.output(fuse.update(page.hash,after.hash)),"before",page.hash);
    }

    private void resolve() throws Exception {
        PackageManager pm=context.getPackageManager();
        Intent query=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(target);
        ResolveInfo match=pm.resolveActivity(query,0);
        if(match==null || match.activityInfo==null)throw new SecurityException();
        ActivityInfo a=match.activityInfo;
        ApplicationInfo app=a.applicationInfo;
        if(!target.equals(a.packageName)||!a.exported||!a.enabled||!app.enabled||app.uid<10000
                || (app.flags&ApplicationInfo.FLAG_SYSTEM)!=0
                || ((app.flags&ApplicationInfo.FLAG_DEBUGGABLE)==0 && !preview(target))
                || a.launchMode>=ActivityInfo.LAUNCH_SINGLE_TASK
                || !target.equals(a.taskAffinity))throw new SecurityException();
        uid=app.uid;
        entry=new ComponentName(target,a.name);
    }

    private void create() throws Exception {
        if(Build.VERSION.SDK_INT<34||Build.VERSION.SDK_INT>36 || closing.get())throw new SecurityException();
        resolve();
        HandlerThread worker=new HandlerThread("ui-observer");
        worker.start();
        Class<?> conn=Class.forName("android.app.IUiAutomationConnection");
        automation=UiAutomation.class.getConstructor(Looper.class,conn).newInstance(
                worker.getLooper(),Class.forName("android.app.UiAutomationConnection").getConstructor().newInstance());
        UiAutomation.class.getMethod("connect",int.class).invoke(automation,UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        AccessibilityServiceInfo info=automation.getServiceInfo();
        info.flags|=AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS|AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
        automation.setServiceInfo(info);
        frames=new InspectionFrames();
        int flags=DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC|DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY;
        for(String field:new String[]{"DESTROY_CONTENT_ON_REMOVAL","TRUSTED","OWN_FOCUS","STEAL_TOP_FOCUS_DISABLED",
                "SUPPORTS_TOUCH","TOUCH_FEEDBACK_DISABLED"})
            flags|=DisplayManager.class.getField("VIRTUAL_DISPLAY_FLAG_"+field).getInt(null);
        VirtualDisplay d=context.getSystemService(DisplayManager.class).createVirtualDisplay(
                "PocketCode-UI-"+android.os.Process.myPid(),WIDTH,HEIGHT,320,frames.reader.getSurface(),flags);
        if(d==null)throw new IllegalStateException();
        display.set(d);
        id=d.getDisplay().getDisplayId();
        if(id<=0 || closing.get())throw new IllegalStateException();
        for(String f:new String[]{"FLAG_OWN_FOCUS","FLAG_STEAL_TOP_FOCUS_DISABLED"})
            if((d.getDisplay().getFlags()&Display.class.getField(f).getInt(null))==0)throw new IllegalStateException();
        wm=Class.forName("android.view.WindowManagerGlobal").getMethod("getWindowManagerService").invoke(null);
        windowApi=Class.forName("android.view.IWindowManager");
        windowApi.getMethod("setDisplayImePolicy",int.class,int.class).invoke(wm,id,2);
        verify();
        frames.start(id,new Handler(worker.getLooper()));
    }

    private void verify() throws Exception {
        VirtualDisplay d=display.get();
        if(closing.get() || id<=0 || d==null || d.getDisplay().getDisplayId()!=id || !d.getDisplay().isValid()
                || !Integer.valueOf(2).equals(windowApi.getMethod("getDisplayImePolicy",int.class).invoke(wm,id))
                || !allowed(target) || context.getPackageManager().getApplicationInfo(target,0).uid!=uid)
            throw new SecurityException();
    }

    // Recheck at shutdown as well. A new task may have appeared on the main display.
    private boolean onOtherDisplay(int screen) throws Exception {
        for(ActivityManager.RunningTaskInfo task:context.getSystemService(ActivityManager.class).getRunningTasks(128)){
            if((task.topActivity!=null && target.equals(task.topActivity.getPackageName())
                    || task.baseActivity!=null && target.equals(task.baseActivity.getPackageName()))
                    && screenOf(task)!=screen && task.getClass().getField("isVisible").getBoolean(task))
                return true;
        }
        return false;
    }

    private void launch() throws Exception {
        verify();
        if(onOtherDisplay(id))throw new SecurityException();
        synchronized(launchLock){
            verify();
            long start=now();
            // Fixed Android activity service argv. Never interpret shell text from stdio.
            java.lang.Process am=new ProcessBuilder("/system/bin/cmd","activity","start-activity",
                    "--user","0","--display",Integer.toString(id),"-f",START_FLAGS,
                    "-n",entry.flattenToString()).redirectErrorStream(true).start();
            try(InputStream input=am.getInputStream()) {
                byte[] b=new byte[4096];
                int n=input.read(b);
                if(n<=0 || new String(b,0,n,java.nio.charset.StandardCharsets.UTF_8).contains("Error")
                        || !am.waitFor(1500,TimeUnit.MILLISECONDS)||am.exitValue()!=0)throw new IOException();
                launched=start;
            }finally{am.destroy();}
        }
    }

    private boolean owned(AccessibilityNodeInfo n) {
        if(n==null||id<=0||!target.contentEquals(String.valueOf(n.getPackageName())))return false;
        AccessibilityWindowInfo w=n.getWindow();
        return w!=null&&w.getDisplayId()==id&&w.getType()==AccessibilityWindowInfo.TYPE_APPLICATION;
    }

    private final class Snapshot {
        final JSONArray nodes=J.arr();
        final List<AccessibilityNodeInfo> refs=new ArrayList<>();
        final List<Rect> secrets=new ArrayList<>();
        String hash;
        int seen;
        void add(AccessibilityNodeInfo n,int parent,int depth,int win) {
            if(n==null)return;
            if(++seen>500 || depth>40 || n.getWindowId()!=win || !owned(n))throw new SecurityException();
            int ancestor=parent;
            if(n.isVisibleToUser()){
                if(refs.size()>=220)throw new IllegalStateException();
                Rect r=new Rect();
                n.getBoundsInScreen(r);
                if(n.isPassword()){
                    if(r.isEmpty())throw new SecurityException();
                    secrets.add(r);
                    return;
                }
                CharSequence value=n.getText()!=null?n.getText():n.getContentDescription();
                String raw=value==null?"":J.clean(value.toString());
                String text=raw.length()>200?raw.substring(0,199)+"…":raw;
                boolean clipped=false;
                if(n.getText()!=null && !n.isEditable() && !text.isEmpty() && r.height()>0) {
                    int estimate=0;
                    for(int cp:text.codePoints().toArray()) estimate+=cp<128?11:22;
                    clipped=estimate>r.width()*Math.max(1,r.height()/26)*1.12f;
                }
                refs.add(n);
                ancestor=refs.size();
                nodes.put(J.obj("node",ancestor,"parent",parent,"displayId",id,"package",target,"window",win,
                    "text",text,"l",r.left,"t",r.top,"r",r.right,"b",r.bottom,"click",n.isClickable()&&n.isEnabled(),
                    "edit",n.isEditable(),"focus",n.isFocused(),"checked",n.isChecked(),"selected",n.isSelected(),"clipped",clipped));
            }
            for(int i=0;i<n.getChildCount();i++)add(n.getChild(i),ancestor,depth+1,win);
        }
        JSONObject output(String status){
            return J.obj("status",status,"displayId",id,"package",target,"trust",WARNING,"hash",hash,
                    "nodes",nodes,"layout",layout(nodes));
        }
    }

    private Snapshot read() throws Exception {
        if(id<=0||closing.get())throw new SecurityException();
        List<AccessibilityWindowInfo> windows=automation.getWindowsOnAllDisplays().get(id);
        if(windows==null||windows.isEmpty())return null;
        AccessibilityWindowInfo top=null;
        AccessibilityNodeInfo root=null;
        for(AccessibilityWindowInfo w:windows) {
            if(w.getDisplayId()!=id || w.getType()!=AccessibilityWindowInfo.TYPE_APPLICATION) throw new SecurityException();
            AccessibilityNodeInfo n=w.getRoot();
            if(n==null)return null;
            if(!owned(n))throw new SecurityException();
            if(top==null||w.getLayer()>top.getLayer()){top=w;root=n;}
        }
        Snapshot page=new Snapshot();
        page.add(root,0,0,top.getId());
        // A translucent dialog may expose a password field in a lower window.
        for(AccessibilityWindowInfo w:windows)if(w.getId()!=top.getId()){
            Snapshot lower=new Snapshot();
            lower.add(w.getRoot(),0,0,w.getId());
            page.secrets.addAll(lower.secrets);
        }
        if(page.nodes.length()==0)return null;
        page.hash=digest(page.nodes.toString()+(page.secrets.isEmpty()?"":page.secrets.toString()));
        return page;
    }

    private Snapshot stable(long start) throws Exception {
        long since=now();
        String last="";
        do {
            verify();
            Snapshot s=read();
            if(s==null || !s.hash.equals(last)){
                since=now();
                last=s==null?"":s.hash;
            }else if(now()-since>=240 && frames.ready(id,launched))return s;
            SystemClock.sleep(65);
        }while(now()-start<2700);
        throw new IllegalStateException();
    }

    public static void main(String[] args) throws Exception {
        if(android.os.Process.myUid()!=0||args.length!=0)return;
        Looper.prepareMainLooper();
        Class<?> at=Class.forName("android.app.ActivityThread");
        Object thread=at.getMethod("systemMain").invoke(null);
        InspectionDaemon d=new InspectionDaemon();
        d.context=(Context)at.getMethod("getSystemContext").invoke(thread);
        new Thread(d::mainLoop,"inspection").start();
        Looper.loop();
    }
}
