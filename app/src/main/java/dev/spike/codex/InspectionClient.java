package dev.spike.codex;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import org.json.*;

/** One private pipe per review. No listening endpoint, shared secret or writable dex path. */
final class InspectionClient implements AutoCloseable {
    private final ScheduledExecutorService timer=Executors.newSingleThreadScheduledExecutor();
    private final Object lock=new Object();
    private volatile Process process;
    private volatile boolean closed;
    private InputStream in;
    private OutputStream out;
    private volatile int id;
    private String target;
    private final TemporaryApk temporary=new TemporaryApk();

    void install(File snapshot,String name) throws Exception {
        if(closed)throw new IOException();
        temporary.install(snapshot,name);
    }


    static final String[] SU_PATHS={"/system/bin/su","/system/xbin/su","/sbin/su","/su/bin/su",
                "/data/adb/ksu/bin/su","/data/adb/ap/bin/su","/debug_ramdisk/su"};
    static String su() throws IOException {
        for(String file:SU_PATHS)
            if(new File(file).canExecute())return file;
        throw new IOException();
    }

    JSONObject start(String apk,String name) throws Exception {
        if(closed || !InspectionPolicy.allowed(name) || !apk.matches("/data/app/[a-zA-Z0-9._~=/+-]+/base\\.apk")
                || !new File(apk).getCanonicalPath().equals(apk))throw new SecurityException();
        target=name;
        ProcessBuilder b=new ProcessBuilder(su(),"-c",
                "if [ -z \"$DEX2OATBOOTCLASSPATH\" ]; then "
                +"while read -r op key val; do case \"$key\" in BOOTCLASSPATH|DEX2OATBOOTCLASSPATH) "
                +"export \"$key=$val\";; esac; done </data/system/environ/classpath; fi; "
                +"CLASSPATH="+apk+" exec /system/bin/app_process / dev.spike.codex.InspectionDaemon");
        b.environment().clear();
        b.environment().put("PATH","/system/bin:/system/xbin");
        for(String key:new String[]{"ANDROID_DATA","ANDROID_ROOT","ANDROID_ART_ROOT","ANDROID_I18N_ROOT",
                "ANDROID_TZDATA_ROOT","BOOTCLASSPATH","DEX2OATBOOTCLASSPATH"}) {
            String v=System.getenv(key);
            if(v!=null)b.environment().put(key,v);
        }
        b.redirectError(ProcessBuilder.Redirect.to(new File("/dev/null")));
        Process proc=b.start();
        process=proc;
        if(closed){proc.destroyForcibly();throw new IOException();}
        in=new BufferedInputStream(proc.getInputStream());
        out=proc.getOutputStream();
        timer.scheduleAtFixedRate(()->{try{write("");}catch(IOException lost){close();}},1,1,TimeUnit.SECONDS);
        JSONObject created=call(J.obj("cmd","create_display","package",name));
        id=InspectionPolicy.number(created,"displayId");
        return call(J.obj("cmd","launch_app","displayId",id,"package",name));
    }

    private void write(String line) throws IOException {
        synchronized(lock){
            if(closed)throw new IOException();
            out.write((line+"\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
        }
    }

    private JSONObject call(JSONObject req) throws Exception {
        InspectionPolicy.validate(req,id,target);
        ScheduledFuture<?> budget=timer.schedule(this::close,id==0?18:6,TimeUnit.SECONDS);
        try {
            write(req.toString());
            String line=InspectionPolicy.line(in,512*1024);
            if(line==null)throw new EOFException();
            JSONObject response=new JSONObject(line);
            String status=J.s(response,"status");
            if(status.equals("DENIED"))throw new SecurityException();
            if(!status.equals("OK")&&!status.equals("UNCHANGED")&&!status.equals("FUSED"))throw new IOException();
            if(id!=0 && response.optInt("displayId")!=id)throw new SecurityException();
            return response;
        } finally{budget.cancel(false);}
    }
    JSONObject tree() throws Exception {return call(J.obj("cmd","dump_tree","displayId",id));}
    JSONObject frame(boolean som) throws Exception {
        return call(J.obj("cmd","capture_frame","displayId",id,"som",som));
    }
    JSONObject action(int node,String hash,String text) throws Exception {
        JSONObject request=J.obj("cmd","inject_action","displayId",id,"node",node,
                "action",text==null?"click":"set_text","hash",hash);
        if(text!=null)J.put(request,"text",text);
        return call(request);
    }
    @Override public void close(){
        if(closed)return;
        closed=true;
        timer.shutdownNow();
        Process p=process;
        new Thread(()->{
            try{
                if(p==null)return;
                synchronized(lock){
                    if(id>0 && out!=null) {
                        out.write((J.obj("cmd","destroy_display","displayId",id)+"\n").getBytes(StandardCharsets.UTF_8));
                        out.flush();
                    }
                    p.getOutputStream().close();
                }
                if(!p.waitFor(550,TimeUnit.MILLISECONDS))p.destroyForcibly();
            }catch(Exception ignored){if(p!=null)p.destroyForcibly();}
            finally{temporary.close();}
        },"inspection-stop").start();
    }
}
