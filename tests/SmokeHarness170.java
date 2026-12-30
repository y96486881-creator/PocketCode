package dev.spike.codex;

import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import org.json.*;

/** Real installed arm64 CLI / git / shell. The loopback responder never forwards a request. */
public final class SmokeHarness170 {
    static final List<String> names=new ArrayList<>();
    static final JSONObject result=J.obj("providerTraffic",false);
    static void ok(boolean valid,String name) {
        if(!valid || names.contains(name))throw new AssertionError(name);
        names.add(name);
    }
    static String sha(String s)throws Exception{return RuntimeLayer.hash(s.getBytes(StandardCharsets.UTF_8));}
    static void write(File root,String name,String text)throws Exception{
        NativeKit.write(new File(root,name),text);
    }
    // Extract the exact wire bytes of a top-level array/string. No JSON reserialization.
    static String raw(String body,String key) {
        String token="\""+key+"\":";
        int from=body.indexOf(token);
        if(from<0)throw new AssertionError(key);
        from+=token.length();
        boolean quote=false;
        int nesting=0;
        for(int i=from;i<body.length();i++){
            char c=body.charAt(i);
            if(quote && c=='\\'){i++;continue;}
            if(c=='"')quote=!quote;
            if(!quote){
                if(c=='[' || c=='{')nesting++;
                if(c==']' || c=='}')nesting--;
                if(nesting==0)return body.substring(from,i+1);
            }
        }
        throw new AssertionError(key);
    }
    static void waitFor(NativeRpc peer,String id,String turn)throws Exception{
        for(int n=0;n<120;n++) {
            Thread.sleep(70);
            JSONObject latest=TurnGuard.matching(peer.call("thread/turns/list",TurnGuard.params(id,false)),turn);
            if(latest!=null && TurnGuard.terminal(latest)) {
                if("completed".equals(latest.optString("status")))return;
                // A just-created turn can appear interrupted in the first persisted list
                // snapshot. Poll that same ID again. Never restart a turn or accept a failure.
                if ("interrupted".equals(latest.optString("status")) && n < 3) continue;
                throw new AssertionError("native turn failed: "+latest.optString("status"));
            }
        }
        throw new AssertionError("native timeout");
    }
    static Map<String,String> env(NativeKit kit){
        Map<String,String> env=new HashMap<>(ToolchainProbe.SAFE);
        env.put("SHELL",new File(kit.bin,"bash").getAbsolutePath());
        return env;
    }
    static void prefix(NativeKit kit,File root,Workspaces work)throws Exception{
        File home=kit.profile(ProviderStore.uid());
        Profile cfg=new Profile("https://pocketcode.local/v1","gpt-5.4","medium",true,true,false);
        List<String> wire=Collections.synchronizedList(new ArrayList<>());
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),4);
        server.createContext("/v1/responses",x->{
            try {
                wire.add(new String(NativeKit.read(x.getRequestBody(),2000000),StandardCharsets.UTF_8));
                byte[] b=OfflineCheck.Fixture.sse().getBytes(StandardCharsets.UTF_8);
                x.getResponseHeaders().set("Content-Type","text/event-stream");
                x.sendResponseHeaders(200,b.length);
                x.getResponseBody().write(b);
            } finally { x.close(); }
        });
        server.start();
        RepoMap.Cache map=new RepoMap.Cache();
        try {
            write(root,"AGENTS.md","stable-project-rule-170");
            write(root,"main.py","def initial(): pass");
            write(root,"helper.py","def stable(): pass");
            for(String folder:new String[]{"out","node_modules","build","target","vendor","dist","coverage","obj","bin","generated","Pods",".gradle","__pycache__"})
                for(int i=0;i<20;i++)write(root,folder+"/"+i+".py","def ignored(): pass");
            for(int i=0;i<5;i++)ContextInput.prepare("ordinary",work,root,"volatile",false,map);
            ok(map.scans==0 && map.reads==0,"five ordinary turns zero map IO");
            String url="http://127.0.0.1:"+server.getAddress().getPort()+"/v1";
            String swap=ToolSwap.config(kit,home);
            String path=new File(kit.temp,"tool-logs/"+home.getName()+"/bash-env").getPath();
            ok(!swap.contains("\\/") && swap.equals("\n[shell_environment_policy.set]\nBASH_ENV = "
                    +Registry.quote(path)+"\n"),"ToolSwap preserves TOML path separators");
            File config=new File(home,"config.toml");
            String toml=cfg.toml().replace(cfg.base,url)+new SkillCatalog(kit,root,home).config()+swap;
            NativeKit.putIfChanged(config,toml.getBytes(StandardCharsets.UTF_8));
            String saved=NativeKit.readFile(config,65536);
            ok(saved.equals(toml) && !saved.contains("\\/") && saved.contains(url),
                    "config.toml on disk preserves URL and BASH_ENV before strict startup");
            String[] efforts={"medium","high","medium","high","medium"};
            try(NativeRpc peer=new NativeRpc(kit,root,home,OfflineCheck.DUMMY,env(kit))) {
                String id=peer.call("thread/start",cfg.attachment(root,"")).getJSONObject("thread").getString("id");
                for(int i=0;i<5;i++) {
                    if(i==1)write(root,"main.py","def changed_after_first_turn(): pass");
                    String suffix="terminal-"+i;
                    String text=ContextInput.prepare("goal "+i+" @terminal @map",work,root,suffix,false,map);
                    ok(text.endsWith(suffix) && text.contains("initial") && !text.contains("ignored"),"pinned map and dynamic suffix "+i);
                    Profile phase=cfg.route(i%2==1?2:3,false,false);
                    String tid=peer.call("turn/start",phase.turn(id,text)).getJSONObject("turn").getString("id");
                    waitFor(peer,id,tid);
                }
            }
            ok(wire.size()==5,"five requests in one native process and thread");
            String first=raw(wire.get(0),"input");
            first=first.substring(0,first.length()-1);
            ok(first.contains("stable-project-rule-170") && first.contains("initial") && first.contains("terminal-0"),"first history includes contract and user context");
            JSONArray hashes=new JSONArray(),bytes=new JSONArray();
            String expected="",previous="";
            for(int i=0;i<5;i++) {
                String body=wire.get(i),input=raw(body,"input");
                JSONObject request=new JSONObject(body);
                if(i==0) {
                    J.put(result,"tools",request.getJSONArray("tools").length());
                    J.put(result,"instructionsField",request.has("instructions"));
                    J.put(result,"roles",new JSONArray());
                    JSONArray items=request.getJSONArray("input");
                    for(int j=0;j<items.length();j++)
                        result.getJSONArray("roles").put(items.getJSONObject(j).optString("role","other"));
                }
                String stable=(request.has("instructions")?raw(body,"instructions"):"")+"\n"
                        +raw(body,"tools")+"\n"+raw(body,"prompt_cache_key")+"\n";
                String digest=sha(stable+input.substring(0,first.length()));
                if(i==0)expected=digest;
                hashes.put(digest);
                bytes.put(RepoMap.bytes(input));
                ok(expected.equals(digest) && input.startsWith(previous) && input.contains("terminal-"+i),"raw SHA and all prior input bytes "+i);
                previous=input.substring(0,input.length()-1);
                ok(efforts[i].equals(new JSONObject(body).getJSONObject("reasoning").getString("effort")),"wire effort "+i);
            }
            J.put(result,"prefixSHA256",hashes);
            J.put(result,"inputBytes",bytes);
            J.put(result,"effort",new JSONArray(Arrays.asList(efforts)));
            J.put(result,"cached_input_tokens",JSONObject.NULL);
            ok(map.scans==1 && map.reads==2,"one scan two source reads excluding 260 generated files");
            map.boundary();
            String fresh=map.get(kit,root);
            ok(map.scans==2 && map.reads==3 && fresh.contains("changed_after_first_turn"),"boundary refresh reads one changed source");
            write(root,"new.py","def added():pass");
            Files.delete(new File(root,"main.py").toPath());
            map.boundary();
            fresh=map.get(kit,root);
            ok(fresh.contains("added") && !fresh.contains("main.py") && map.reads==4,"map additions deletions and metadata reuse");
        } finally {server.stop(0);}
    }

    static final String JAVA="Main.java:31: error: cannot find symbol\n    r.a()\n     ^\n  symbol: method a()\n  location: class Main";
    static final String PYTHON="Traceback (most recent call last):\n  File \"test.py\", line 80\n    call()\nValueError: bad parameter";
    static final String RUST="error[E0308]: mismatched types\n   --> src/main.rs:17:6\n   |\n17 | let x: u8 = foo;\n   |             ^^^ expected u8, found &str";
    static void swap(NativeKit kit,File root)throws Exception {
        String filler="0123456789abcde\n".repeat(2250);
        String raw=OfflineToolCall101.MARKER+"\n"+filler+JAVA+"\n"+filler+PYTHON+"\n"+filler+RUST+"\n"+filler+"tail170\n";
        write(root,"fixture.txt",raw);
        File home=kit.profile(ProviderStore.uid());
        Profile p=new Profile("https://pocketcode.local/v1","gpt-6.3-astra","low",true,"danger-full-access",
                false,"phone","Phone",Profile.DIRECT,Profile.FAST,false,false,false,"never",0,0,false,false);
        try(OfflineToolCall101.Fixture f=new OfflineToolCall101.Fixture(true,"cat fixture.txt; exit 7")){
            write(home,"config.toml",p.toml().replace(p.base,f.url())+ToolSwap.config(kit,home));
            try(NativeRpc rpc=new NativeRpc(kit,root,home,OfflineCheck.DUMMY,env(kit))){
                String id=rpc.call("thread/start",p.attachment(root,"")).getJSONObject("thread").getString("id");
                String tid=rpc.call("turn/start",p.turn(id,"tool probe")).getJSONObject("turn").getString("id");
                waitFor(rpc,id,tid);
            }
            ok(f.requests.size()==2 && f.failures.isEmpty(),"real code-mode host sends exactly one tool result");
            StringBuilder body=new StringBuilder();
            JSONArray output=new JSONArray(f.returned);
            for(int i=0;i<output.length();i++)body.append(output.getJSONObject(i).optString("text"));
            String text=body.toString();
            ok(text.contains(OfflineToolCall101.MARKER) && text.contains("tail170") && text.contains("exit 7"),"head tail exit retained on wire");
            ok(text.contains(JAVA) && text.contains(PYTHON) && text.contains(RUST),"Java Python Rust diagnostic blocks intact");
            ok(RepoMap.bytes(raw)>65536 && RepoMap.bytes(text)<12288,"native loopback context within 12 KiB");
            Matcher m=Pattern.compile("full log: ([^\\]\\n]+)").matcher(text);
            ok(m.find() && Arrays.equals(raw.getBytes(StandardCharsets.UTF_8),Files.readAllBytes(Paths.get(m.group(1)))),"disk bytes match whole original");
            J.put(result,"rawBytes",RepoMap.bytes(raw));
            J.put(result,"previewBytes",RepoMap.bytes(text));
            J.put(result,"diskSHA256",sha(raw));
        }
        try(LocalCommand local=new LocalCommand()){
            String text=local.run(kit,root,"cat fixture.txt; exit 9",10);
            ok(text.startsWith("退出码 9") && text.contains(PYTHON) && text.contains("full log:") && text.contains("tail170"),"isolated terminal same pre-truncation");
        }
        try(LocalCommand local=new LocalCommand()){
            write(root,"lines.txt","ab\n".repeat(241));
            String text=local.run(kit,root,"cat lines.txt",10);
            ok(text.contains("full log:") && text.length()<740,"241 short lines trigger spill");
        }
    }
    static void gate(NativeKit kit,File root,Workspaces work)throws Exception {
        ProjectRules fail=new ProjectRules(root,false,ProjectRules.encode("","","","echo 'error: FIX ME'; exit 4",8));
        ProjectRules pass=new ProjectRules(root,false,ProjectRules.encode("","","","true",8));
        ShadowGit repo=work.shadow(root);
        byte[] bytes={0,1,2,3,4,10,13,-1};
        NativeKit.put(new File(root,"data.bin"),bytes);
        String checkpoint=repo.saveAutomatic("first");
        StopHook hook=new StopHook();
        ok(!hook.check(kit,root,Collections.emptySet(),pass) && hook.passed,"real custom command pass");
        String first=repo.verify(checkpoint,hook);
        write(root,"test.py","print('green')\n");
        checkpoint=repo.saveAutomatic("second");
        ok(!hook.check(kit,root,Collections.singleton("test.py"),pass) && hook.passed,"syntax and acceptance both pass");
        String last=repo.verify(checkpoint,hook);
        ok(ShadowGit.green(last) && !last.equals(first) && repo.latestVerified().equals(last),"distinct verified references");
        write(root,"test.py","broken");
        write(root,"data.bin","lost");
        write(root,"new.txt","new");
        repo.saveAutomatic("bad state");
        repo.compact();
        boolean blocked=false;
        try{repo.restoreGreen(first,pass);}catch(IOException expected){blocked=true;}
        ok(blocked,"stale verification cannot override latest");
        FileReview review=new FileReview(work,root,"",Collections.emptyMap());
        ok(last.equals(review.verified) && last.equals(review.ref),"verified review available without a project HEAD");
        repo.restoreGreen(last,pass);
        ok(Arrays.equals(bytes,Files.readAllBytes(new File(root,"data.bin").toPath()))
                && NativeKit.readFile(new File(root,"test.py"),80).equals("print('green')\n")
                && !new File(root,"new.txt").exists(),"byte exact verified rollback including create delete after gc");
        StopHook failing=new StopHook();
        TurnGuard.Thrash sequence=new TurnGuard.Thrash();
        int retries=0;
        for(int i=1;i<=3;i++){
            boolean again=failing.check(kit,root,Collections.emptySet(),fail);
            if(again)retries++;
            ok(again==(i<3) && !failing.passed && failing.error.contains("FIX ME"),"permanent failure decision "+i);
            String message=sequence.observe("t"+i,"12:01:0"+i+" Main.java:"+(i+1)+": error: FIX ME "+i+"ms",repo.capture());
            ok((i==3)==message.contains("FIX ME"),"normalized failure no net progress "+i);
        }
        ok(retries==2 && failing.failures==3 && !failing.check(kit,root,Collections.emptySet(),pass)
                && !failing.passed && failing.failures==3,"repair ceiling cannot reopen");
        ok(repo.latestVerified().equals(last),"failure keeps latest green");
        sequence.reset();
        for(int i=0;i<3;i++)
            ok(sequence.observe("d"+i,"error: missing symbol "+i,repo.capture()).isEmpty(),"different diagnostic "+i);
        for(int i=0;i<3;i++){
            write(root,"progress.txt","step "+i);
            ok(sequence.observe("p"+i,JAVA,repo.capture()).isEmpty(),"same diagnostic but advancing diff "+i);
        }
        ok(sequence.observe("done","",repo.capture()).isEmpty(),"success resets failure sequence");
        boolean rejected=false;
        try{new ProjectRules(root,false,ProjectRules.encode("","","","true",301));}catch(IllegalArgumentException valid){rejected=true;}
        ok(rejected,"timeout above 300 refused");
        StopHook limited=new StopHook();
        long t=System.nanoTime();
        ok(!limited.check(kit,root,Collections.emptySet(),new ProjectRules(root,false,ProjectRules.encode("","","","sleep 8",1)))
                && limited.timedOut && (System.nanoTime()-t)<5000000000L,"real timeout no automatic retries");
        J.put(result,"autoRepairs",retries);
        J.put(result,"greenBytes",bytes.length);
    }

    static void budget()throws Exception {
        Profile profile=new Profile("https://pocketcode.local/v1","gpt-5.4","medium",true,true,false);
        ProviderStore store=new ProviderStore();
        ProviderStore.Entry entry=store.upsert(null,"demo",profile,true);
        SessionState s=new SessionState();
        for(int i=0;i<200;i++)if(s.budget.started(entry.maxTurns) || s.budget.due(entry.maxTurns))throw new AssertionError();
        ok(entry.maxTurns==0 && s.budget.draft.isEmpty() && !s.outbox.paused,"unlimited silent for 200 turns");
        entry.maxTurns=50;
        ok(ProviderStore.fromJson(store.toJson()).active().maxTurns==50 && store.duplicate(entry.id).maxTurns==50,"provider migration and copy");
        s.clear("");
        s.rows.put("q",new SessionState.Row("你","goal"+"🧩".repeat(28000)));
        s.rows.put("r",new SessionState.Row("回复","answer".repeat(12000)));
        s.rows.put("p",new SessionState.Row("计划","✓  done\n○  remaining"));
        s.trace("t").add("src/main.java");
        s.verification="PASS";
        s.greenRef=ShadowGit.VERIFIED+"1234567890123";
        s.outbox.offer("queued",Collections.emptyList(),Outbox.Mode.QUEUE);
        for(int i=1;i<=46;i++) {
            if(s.budget.started(50)!=(i==40))throw new AssertionError("warning "+i);
            if(s.budget.prepare(50,s,"project",x->x)!=(i==46))throw new AssertionError("handoff "+i);
        }
        String doc=s.budget.draft;
        ok(s.outbox.paused && doc.contains("goal") && doc.contains("src/main.java")
                && doc.contains("PASS") && doc.contains("remaining") && doc.contains(s.greenRef)
                && !doc.contains("✓  done") && Handoff.count(doc)<=Handoff.LIMIT,"40 warn 46 handoff bounded and structured");
        J.put(result,"handoffCodePoints",Handoff.count(doc));
        SessionState restored=new SessionState();
        PhoneEvents.restore(restored,PhoneEvents.save(s,"id","scope","project","title",false));
        ok(restored.budget.turns==46 && restored.budget.draft.equals(doc) && restored.budget.due(50),"budget and handoff persist");
        restored.clear("");
        ok(restored.budget.turns==0 && restored.budget.draft.isEmpty(),"new thread fresh budget");
        ok(profile.hotEffort(profile.withEffort("high")) && !profile.hotEffort(profile.withEffort("default"))
                && !profile.hotEffort(profile.withModel("alternative")),"effort reuse with explicit reset boundary");
        ok(profile.route(1,true,false).effort.equals("high") && profile.route(1,false,true).effort.equals("high")
                && profile.route(1,false,false).effort.equals("medium"),"plan debug execute routing");
        ok(profile.options("workspace-write","on-request",200000,0).toml().contains("model_auto_compact_token_limit = 136000"),"known context 68 percent native compaction");
    }

    public static void main(String[] args)throws Exception{
        File runtime=new File(args[0]), base=Files.createTempDirectory("pc170-").toFile();
        try {
            NativeKit kit=new NativeKit(new File(base,"files"),new File(base,"cache"),new File(runtime,"arm64-v8a"),
                    name->new FileInputStream(new File(runtime,name.equals("cert.pem")?"cacerts.pem":name)));
            kit.prepare();
            Workspaces work=new Workspaces(kit);
            budget();
            PerfTelemetry perf=new PerfTelemetry(new File(base,"perf.json"));
            for(boolean switched:new boolean[]{false,true}){
                PerfTelemetry.Turn sample=new PerfTelemetry.Turn(1,true,true);
                sample.usage(Usage.counts(100,switched?75:60,5,0),true);
                perf.add(J.put(sample.finish(1000,true),"changedEffort",switched));
            }
            JSONObject telemetry=perf.snapshot();
            ok(telemetry.getJSONObject("effortKept").getDouble("weightedCachePct")==60
                    && telemetry.getJSONObject("effortChanged").getDouble("weightedCachePct")==75,
                    "synthetic counter separation by effort change");
            prefix(kit,kit.project("prefix"),work);
            swap(kit,kit.project("swap"));
            gate(kit,kit.project("gate"),work);
            J.put(result,"names",new JSONArray(names));
            J.put(result,"checks",names.size());
            System.out.println(result.toString(2));
        } finally {Workspaces.purgeStage(base);}
    }
}
