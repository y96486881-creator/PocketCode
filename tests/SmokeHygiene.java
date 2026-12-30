package dev.spike.codex;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.json.*;
import static dev.spike.codex.ToolchainProbe.*;

public final class SmokeHygiene {
    private static final List<String> checks=new ArrayList<>();
    private static void check(boolean ok,String name){
        if(!ok || checks.contains(name))throw new AssertionError(name);
        checks.add(name);
    }

    static void command(int code) throws Exception {
        SessionState s=new SessionState();
        s.clear("thread");
        s.start("turn");
        TimelineWindow window=new TimelineWindow(true);
        JSONObject event=J.obj("threadId","thread","turnId","turn","itemId","cmd");
        JSONObject progress=J.obj("type","agentMessage","id","notice","phase","commentary","text","正在核对进度");
        s.event("item/completed",J.put(event,"item",progress));
        JSONObject item=J.obj("type","commandExecution","id","cmd","command","print 200 lines");
        s.event("item/started",J.put(event,"item",item));
        Process process=new ProcessBuilder("bash","-c",
                "for ((i=1;i<=200;i++)); do echo output-$i; done; read -r done; exit "+code).start();
        String id="exit "+code+" ";
        try(BufferedReader lines=new BufferedReader(new InputStreamReader(process.getInputStream()))){
            for(int i=1;i<=200;i++){
                String line=lines.readLine();
                if(!("output-"+i).equals(line))throw new AssertionError("command output");
                s.event("item/commandExecution/outputDelta",J.put(event,"delta",line+"\n"));
                window.sync(s,false);
                if(window.commandLines("cmd")!=2 || window.position("notice")<0)
                    throw new AssertionError("lost progress or unbounded preview");
            }
            SessionState.Row row=s.rows.get("cmd");
            check(process.isAlive() && row.commandTail(2).equals("output-199\noutput-200"),id+"200 stdout lines, running 1+2");
            check(!s.rows.get("notice").step() && window.position("notice")==0,id+"progress visible outside folded steps");
            check(s.focus.seconds("cmd",System.nanoTime()+2000000000L)>=2,id+"live elapsed time");
            if(!window.detail("cmd"))throw new AssertionError("current step did not open");
            window.toggleDetail("cmd");
            if(window.detail("cmd"))throw new AssertionError("manual collapse");
            window.toggleDetail("cmd");
            if(!window.detail("cmd"))throw new AssertionError("running expansion");
            process.getOutputStream().close();
            check(process.waitFor()==code,id+"actual child status");
            s.event("item/completed",J.put(event,"item",J.put(item,"exitCode",code)));
            window.sync(s,false);
            row=s.rows.get("cmd");
            int limit=window.commandLines("cmd");
            String tail=row.commandTail(limit);
            check(window.position("cmd")>=0 && (code==0?limit==0 && tail.isEmpty():
                    limit==20 && tail.split("\n").length==20 && tail.startsWith("output-181\n")
                    && tail.endsWith("output-200")),id+"automatic line budget");
            window.toggleDetail("cmd");
            check(window.detail("cmd") && row.value.split("\n").length==201
                    && row.value.contains("output-1\n"),id+"manual full output");
            window.toggleDetail("cmd");
            check(window.commandLines("cmd")==0,id+"manual collapse");
            SessionState restored=new SessionState();
            PhoneEvents.restore(restored,PhoneEvents.save(s,"l","scope","p","t",false));
            window.sync(restored,true);
            check(window.commandLines("cmd")==limit && window.position("cmd")>=0,id+"restore exit and tail");
        } finally {process.destroyForcibly();}
    }

    private static void diagnostics() throws Exception {
        File dir=Files.createTempDirectory("quick-test-").toFile();
        try {
            NativeKit kit=new NativeKit(dir,dir,dir,n->{throw new IOException();});
            NativeKit.dir(kit.bin);
            ToolRunner runner=(cwd,env,timeout,exe,argv)->{
                if(!exe.equals("python3") || !Arrays.equals(argv,new String[]{"--version"}))
                    throw new AssertionError("unexpected quick check");
                return new NativeKit.Result(0,"Python 3.14.11");
            };
            QuickProbe quick=new QuickProbe(kit,runner,dir);
            kit.layer.capabilities=quick.run(dir);
            String advice=kit.layer.capabilities.find("python3").guidance();
            check(kit.missing("python3") && advice.contains("python3") && advice.contains("影响")
                    && advice.contains("恢复"),"missing interpreter disables option with actionable fix");
            check(kit.missing("android.jar") && !kit.layer.capabilities.usable("d8"),"missing SDK not promoted");
            File exe=new File(kit.bin,"python3");
            Files.writeString(exe.toPath(),"version fixture");
            exe.setExecutable(false);
            kit.layer.capabilities=quick.run(dir);
            check(!kit.missing("python3") && kit.layer.capabilities.find("python3").guidance().contains("授权"),
                    "temporary permission denial leaves switch available");
            if(!exe.setExecutable(true))throw new AssertionError();
            kit.layer.capabilities=quick.run(dir);
            check(!kit.missing("python3") && kit.layer.capabilities.usable("python3"),"retest restores feature");
            check(kit.layer.capabilities.rows.stream().noneMatch(r->r.name.contains("unittest") || r.name.contains("最小 APK")),
                    "fast path skips build and tests");
            for(String pkg:List.of("dev.spike.codex","x.y.preview;id","android.app.preview")){
                try {TemporaryApk.script(pkg,"0".repeat(64),1);throw new AssertionError();}
                catch(SecurityException ok){check(true,"protect "+pkg);}
            }
        } finally {Workspaces.purgeStage(dir);}
    }

    public static void main(String[] args) throws Exception {
        command(0);
        command(17);
        diagnostics();
        System.out.println(J.obj("checks",checks.size(),"names",new JSONArray(checks),"providerTraffic",false));
    }
}
