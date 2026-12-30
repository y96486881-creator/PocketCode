package dev.spike.codex;

import java.io.*;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.json.*;

/** Adversarial persistence, restore and request-boundary regression cases for 1.7.3. */
public final class SmokeSafety172 {
    private static final List<String> checks=new ArrayList<>();
    private static final String ID="a".repeat(32), IMAGE="img-100-abcdef.png";
    private static void check(boolean ok,String label) {
        if(!ok || checks.contains(label))throw new AssertionError(label);
        checks.add(label);
    }
    interface Operation {void run() throws Exception;}
    static void reject(Operation action,String contains,String label) throws Exception {
        try {action.run();}
        catch(IOException blocked) {
            check(contains.isEmpty() || String.valueOf(blocked.getMessage()).contains(contains),label+" · "+contains);
            return;
        }
        throw new AssertionError(label);
    }
    static File write(File dir,String path,String text)throws Exception {
        File f=new File(dir,path);
        NativeKit.write(f,text);
        return f;
    }
    static String read(File f)throws Exception{return NativeKit.readFile(f,65536);}

    static void snapshots(NativeKit kit,Workspaces w)throws Exception {
        File root=kit.project("Rollback"), old=write(root,"draft.txt","before");
        File other=write(root,"unchanged.txt","target");
        ShadowGit repo=w.shadow(root);
        String commit=repo.save("old","");
        StopHook gate=new StopHook();
        gate.passed=true;
        String green=repo.verify(commit,gate);
        write(root,".gitignore","draft.txt\n");
        NativeKit.write(old,"private latest");
        NativeKit.write(other,"local");
        ProjectRules policy=new ProjectRules(root,false,"");
        reject(()->w.rewindTo(root,commit),"draft.txt","#01 ordinary restore blocked");
        reject(()->repo.restoreGreen(green,policy),"draft.txt","#01 green restore blocked");
        check(read(old).equals("private latest") && read(other).equals("local"),"#01 all changes preflight before checkout");
        check(!repo.git("ls-tree","-r",repo.list().get(0).ref).contains("draft.txt"),"#01 ignore stays private");
        File types=kit.project("Types");
        File node=write(types,"node","old");
        ShadowGit t=w.shadow(types);
        String baseline=t.save("file","");
        Files.delete(node.toPath());
        write(node,"sub/current","latest");
        write(types,".gitignore","node/extra\n");
        File extra=write(node,"extra","ignored");
        reject(()->t.restore(baseline),"文件与目录类型冲突 · node","#08 ignored child prevents conversion");
        check(read(extra).equals("ignored"),"#08 extra data intact");
        Files.delete(extra.toPath());
        String directory=t.save("directory","");
        t.restore(baseline);
        check(node.isFile() && read(node).equals("old"),"#08 protected subtree converts to file");
        t.restore(directory);
        check(read(new File(node,"sub/current")).equals("latest"),"#08 reverse conversion recovers nested file");

        File diff=kit.project("Review");
        write(diff,"build/tracked","compiled");
        write(diff,"ignore-me","secret history");
        write(diff,"gone","before");
        w.init(diff);
        NativeKit.write(new File(diff,"build/tracked"),"hidden on first review");
        String first=w.liveDiff(diff,"");
        check(first.contains("未纳入快照") && !first.contains("hidden on first review"),
                "#09 first live HEAD review applies same policy before any checkpoint");
        String base=w.autoCheckpoint(diff,"start");
        write(diff,".gitignore","ignore-me\n");
        write(diff,"added.txt","new file");
        write(diff,"hidden.key","private payload");
        Files.delete(new File(diff,"gone").toPath());
        String live=w.liveDiff(diff,base);
        String context=ContextInput.expand("inspect @diff",w,diff);
        check(live.contains("added.txt") && live.contains("new file") && live.contains("hidden.key")
                && context.contains("added.txt") && !context.contains("hidden.key") && !context.contains("private payload"),
                "#09 running diff includes untracked file and keeps excluded names local");
        NativeKit.write(new File(diff,"build/tracked"),"secret build output");
        String head=w.liveDiff(diff,"");
        check(head.contains("未纳入快照") && !head.contains("secret build output") && head.contains("added.txt"),
                "#09 running HEAD filter matches immutable review");
        w.autoCheckpoint(diff,"in progress");
        live=w.liveDiff(diff,base);
        check(live.split("diff --git a/added.txt ",-1).length==2,"#09 new path occurs once");
        FileReview review=new FileReview(w,diff,"",Collections.emptyMap());
        check(review.paths.contains("gone") && review.paths.contains("added.txt"),"#09 real addition and deletion retained");
        check(!review.paths.contains("build/tracked") && review.omitted.contains("build/tracked")
                && review.omitted.contains("ignore-me"),"#09 HEAD exclusions labeled");
        Files.delete(new File(diff,"ignore-me").toPath());
        check(new FileReview(w,diff,"",Collections.emptyMap()).omitted.contains("ignore-me"),"#09 removed but currently ignored path");
    }

    static JSONObject history(int bytes,String unit) {
        JSONObject record=J.obj("id",ID,"scope","s","project","P","pinned",false,
                "rows",J.arr(J.obj("text","可查找正文")),"data","");
        int left=bytes-record.toString().getBytes(StandardCharsets.UTF_8).length;
        int width=unit.getBytes(StandardCharsets.UTF_8).length;
        return J.put(record,"data",unit.repeat(left/width)+"x".repeat(left%width));
    }
    static void histories(NativeKit kit)throws Exception {
        File dir=NativeKit.dir(kit.history), f=new File(dir,ID+".json");
        int limit=HistoryStore.MAX_BYTES;
        HistoryStore.persist(dir,history(limit-1,"a"));
        check(f.length()==limit-1 && HistoryStore.read(f).has("data"),"#02 readable at 32 MiB minus one");
        HistoryStore.persist(dir,history(limit,"界"));
        check(f.length()==limit && HistoryStore.read(f).getString("data").startsWith("界"),"#02 Chinese exact UTF-8 limit");
        reject(()->HistoryStore.persist(dir,history(limit+1,"界")),"导出","#02 Chinese plus one byte refused");
        reject(()->HistoryStore.persist(dir,history(limit+1,"a")),"精简","#02 ASCII plus one byte refused");
        check(f.length()==limit && HistoryStore.read(f).getString("data").startsWith("界")
                && HistorySearch.find(f,"正文",true).contains("正文"),"#02 last readable body survives and is searchable");
        Files.write(f.toPath(),(" "+IMAGE).getBytes(StandardCharsets.UTF_8),StandardOpenOption.APPEND);
        write(dir,"b".repeat(32)+".json","{bad");
        String other="img-200-fedcba.jpg";
        write(dir,"c".repeat(32)+".json",J.obj("images121",J.arr(other)).toString());
        File imgs=NativeKit.dir(new File(kit.temp,"imgs"));
        File kept=write(imgs,IMAGE,"p"),good=write(imgs,other,"g"),junk=write(imgs,"img-300-fedcba.jpg","x");
        Set<String> draft=new HashSet<>();
        WorkspaceCleanup.preserveDrafts(dir,"active",draft,kit.temp);
        WorkspaceCleanup.clear(new ProjectRules(kit.project("Clean"),false,""),kit.temp,draft);
        check(kept.exists() && good.exists() && !junk.exists(),"#02 malformed legacy session does not block independent cleanup");
        SessionState state=new SessionState();
        for(int i=0;i<300;i++) state.rows.put("c"+i,new SessionState.Row("命令","x".repeat(19000)+"tail"));
        JSONObject saved=PhoneEvents.save(state,ID,"s","P","t",false);
        check(saved.toString().length()<5<<20 && saved.getJSONArray("rows").getJSONObject(299).getString("text").endsWith("tail"),
                "#02 bounded command history preserves recent diagnostics");
    }

    static byte[] archive(File tree) throws Exception {
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        Workspaces.export(tree,out);
        return out.toByteArray();
    }
    static int locate(byte[] data,byte sig) {
        for(int i=0;i<data.length-3;i++)if(data[i]==80 && data[i+1]==75 && data[i+2]==sig)return i;
        throw new AssertionError("zip signature");
    }
    static void zip(NativeKit k,Workspaces w)throws Exception {
        File tree=k.project("Zip"),scratch=NativeKit.dir(new File(k.temp,"stage"));
        write(tree,"src/main.py","print(1)");
        String marker="local-value-173";
        File bad=write(tree,"src/last.txt","a".repeat(32767)+marker);
        ByteArrayOutputStream sink=new ByteArrayOutputStream();
        reject(()->Workspaces.export(tree,sink,Collections.singleton(marker)),"凭据","#03 credential spanning block");
        check(sink.size()==0,"#03 no ZIP prefix committed on credential failure");
        File target=new File(scratch,"never.zip");
        reject(()->Workspaces.publish(tree,scratch,Collections.singleton(marker),()->new FileOutputStream(target)),
                "凭据","#03 unopened target");
        check(scratch.list().length==0,"#03 zero temporary and destination residue");
        Files.delete(bad.toPath());
        reject(()->Workspaces.publish(tree,scratch,Collections.emptySet(),()->new OutputStream(){
            public void write(int b)throws IOException{throw new IOException("write failure");}
        }),"write failure","#03 destination I/O failure propagated");
        check(scratch.list().length==0,"#03 private staging removed on sink failure");
        reject(()->Workspaces.publish(tree,scratch,Collections.emptySet(),new Workspaces.Destination(){
            public OutputStream open() throws IOException {
                return new FileOutputStream(target) {
                    public void write(byte[] b,int off,int n) throws IOException {
                        super.write(b,off,Math.min(15,n));
                        throw new IOException("partial write");
                    }
                };
            }
            public void discard() throws IOException { Files.deleteIfExists(target.toPath()); }
        }),"partial write","#03 new target cleanup after partial sink write");
        check(!target.exists() && scratch.list().length==0,"#03 partial file removed");
        NativeKit.dir(new File(tree,"src/empty"));
        byte[] data=archive(tree);
        File verified=new File(k.temp,"private.zip");
        NativeKit.put(verified,data);
        ProjectArchive.verifyCopy(verified,new ByteArrayInputStream(data));
        reject(()->ProjectArchive.verifyCopy(verified,new ByteArrayInputStream(Arrays.copyOf(data,data.length-1))),
                "","#03 silent destination truncation detected");
        File imported=w.imported(new ByteArrayInputStream(data),"Copy");
        check(read(new File(imported,"src/main.py")).equals("print(1)") && !new File(imported,"main.py").exists(),
                "#07 own unique top folder survives");
        check(new File(imported,"src/empty").isDirectory(),"#07 nested empty directory survives");
        check(!new File(imported,ProjectArchive.MANIFEST).exists(),"#07 manifest never enters workspace");
        File external=w.imported(Smoke080.archive("package/src/run.py","hi"),"External");
        check(new File(external,"src/run.py").isFile(),"#07 external wrapper stripped once");
        byte[] truncated=Arrays.copyOf(data,locate(data,(byte)1));
        reject(()->w.imported(new ByteArrayInputStream(truncated),"Broken"),"","#04 missing central directory");
        reject(()->w.imported(new ByteArrayInputStream(Arrays.copyOf(data,data.length-1)),"Short"),"","#04 truncated EOCD comment");
        byte[] wrong=data.clone();
        wrong[locate(data,(byte)1)+16]^=1;
        reject(()->w.imported(new ByteArrayInputStream(wrong),"CRC"),"","#04 wrong central CRC");
        byte[] size=data.clone();
        size[locate(data,(byte)1)+24]^=1;
        reject(()->w.imported(new ByteArrayInputStream(size),"Size"),"","#04 mismatched central size");
        ByteArrayOutputStream fake=new ByteArrayOutputStream();
        try(ZipOutputStream z=new ZipOutputStream(fake)){
            z.setComment(ProjectArchive.MARK);
            z.putNextEntry(new ZipEntry("valid.txt"));
            z.write(65);
        }
        reject(()->w.imported(new ByteArrayInputStream(fake.toByteArray()),"Missing"),"","#04 missing own manifest");
        byte[] offset=data.clone();
        offset[locate(data,(byte)1)+42]^=1;
        reject(()->w.imported(new ByteArrayInputStream(offset),"Offset"),"","#04 wrong central local offset");
        byte[] local=data.clone();
        local[30]^=1;
        reject(()->w.imported(new ByteArrayInputStream(local),"Local"),"","#04 mismatched local name");
        ByteArrayOutputStream altered=new ByteArrayOutputStream();
        try(ZipOutputStream z=new ZipOutputStream(altered)){
            z.setComment(ProjectArchive.MARK);
            z.putNextEntry(new ZipEntry("src/main.py"));
            z.write(65);
            z.putNextEntry(new ZipEntry(ProjectArchive.MANIFEST));
            z.write((ProjectArchive.MARK+"\n1\ninvalid").getBytes(StandardCharsets.US_ASCII));
        }
        reject(()->w.imported(new ByteArrayInputStream(altered.toByteArray()),"Altered"),"","#04 valid CRC with incorrect manifest");
        for(String name:Arrays.asList("Broken","Short","CRC","Size","Missing","Offset","Local","Altered"))
            if(new File(k.projects,name).exists())throw new AssertionError(name);
        check(k.projects.list((d,n)->n.startsWith(".incoming-")).length==0,"#04 no damaged project published or left staged");
        String path=tree.getCanonicalPath();
        check(Workspaces.sameExport("scope/A",path,"scope/A",path),"#06 rebound picker same identity");
        check(!Workspaces.sameExport("scope/A",path,"scope/B",path)
                && !Workspaces.sameExport("scope/A",path,"scope/A",path+"2")
                && !Workspaces.sameExport("",path,"",path),"#06 stale project root or lost identity rejected");
    }

    static void queue(NativeKit kit,Workspaces work)throws Exception {
        Outbox q=new Outbox();
        File images=new File(kit.temp,"imgs"), image=write(images,IMAGE,"kept");
        Outbox.Message first=q.offer("pic",Collections.singletonList(IMAGE),Outbox.Mode.QUEUE);
        q.offer("later",Outbox.Mode.QUEUE);
        check(q.stage(first) && q.busy() && q.next()==null && q.attachments().contains(IMAGE),"#05 dispatch keeps image ownership");
        Outbox restored=new Outbox();
        restored.restore(new JSONArray(q.freeze().toString()));
        check(restored.needsReview() && restored.next()==null && restored.attachments().contains(IMAGE),"#05 persisted in-flight never auto-replayed");
        q.failedStart(first,false);
        check(q.paused && q.items().get(0)==first && !q.needsReview() && first.resolve(images).get(0).equals(image.getPath()),
                "#05 preflight failure restores head and file");
        q.paused=false;
        q.stage(first);
        q.failedStart(first,true);
        check(q.needsReview() && q.next()==null && q.size()==2,"#05 unknown submission requires review");
        q.paused=false;
        check(q.stage(first) && q.resolve(first,true) && q.next().text.equals("later"),"#05 confirmed acceptance commits once");
        String emoji="😀".repeat(28001);
        File root=kit.project("Unicode");
        check(q.offer(emoji,Outbox.Mode.QUEUE)!=null && ContextInput.prepare(emoji,work,root,"",false).equals(emoji),
                "#11 28001 emoji queue and prepare");
        String exact="😀".repeat(32000);
        check(ContextInput.expand(exact,work,root).equals(exact) && q.offer(exact+"a",Outbox.Mode.QUEUE)==null,
                "#11 32000 code points inclusive");
        reject(()->ContextInput.prepare(exact+"a",work,root,"",false),"正文","#11 body segment");
        check(ContextInput.prepareMessage(exact,work,root,"status",null,true).endsWith("status"),
                "#11 automatic terminal extension does not consume body quota");
        String text=emoji+" @terminal";
        check(ContextInput.prepare(text,work,root,"😀".repeat(18000),false).startsWith(text),"#11 supplementary reference code points");
        reject(()->ContextInput.prepare(text,work,root,"x".repeat(24000),false),"引用扩展","#11 terminal segment");
    }

    static void logs(NativeKit kit)throws Exception {
        File root=ToolSwap.logs(kit.temp);
        File oldest=write(root,ID+"/tool-old.log",""), next=write(root,"b".repeat(32)+"/tool-next.log","");
        File active=write(root,ID+"/tool-active.log",""), fresh=write(root,ID+"/tool-fresh.log","");
        for(File f:new File[]{active,oldest,next,fresh})try(RandomAccessFile file=new RandomAccessFile(f,"rw")){file.setLength(40L<<20);}
        long now=System.currentTimeMillis();
        active.setLastModified(now-50000);
        oldest.setLastModified(now-40000);
        next.setLastModified(now-30000);
        try(FileChannel c=FileChannel.open(active.toPath(),StandardOpenOption.WRITE);FileLock held=c.lock()) {
            check(kit.toolLogBytes()==120L<<20 && !oldest.exists() && next.exists() && active.exists(),"#10 global LRU across slots skips active writer");
            next.setLastModified(now-ToolSwap.AGE-1000);
            check(kit.toolLogBytes()==80L<<20 && !next.exists(),"#10 stale logs rotate");
            long n=WorkspaceCleanup.clear(new ProjectRules(kit.project("Clean"),false,""),kit.temp,Collections.emptyList());
            check(n>=40L<<20 && !fresh.exists() && active.exists(),"#10 cleanup excludes active log");
        }
        check(ToolSwap.maintain(kit.temp,true)==40L<<20 && kit.toolLogBytes()==0,"#10 closed writer becomes reclaimable");
    }

    static void timeline()throws Exception {
        SessionState s=new SessionState();s.thread="t";s.start("r");
        JSONObject item=J.obj("type","commandExecution","id","cmd","command","false");
        JSONObject p=J.obj("threadId","t","turnId","r","item",item);
        s.event("item/started",p);
        J.put(item,"exitCode",7);
        J.put(item,"aggregatedOutput","failed\n".repeat(100));
        s.event("item/completed",p);
        TimelineWindow w=new TimelineWindow(true);w.sync(s,false);
        check(!w.detail("cmd") && !w.commandVisible("cmd") && TurnTrace.failureLabel(s.rows.get("cmd").exitCode).contains("退出 7"),
                "#12 failed command collapsed with exit badge");
        w.toggleDetail("cmd");
        check(w.commandVisible("cmd"),"#12 explicit expand restores output");
        w.toggleDetail("cmd");
        s.event("item/completed",J.put(p,"item",J.obj("id","next","type","agentMessage","phase","commentary","text","next")));
        w.sync(s,false);
        check(!w.commandVisible("cmd"),"#12 later progress does not reopen output");
    }

    static void requests()throws Exception {
        SessionState s=new SessionState();s.thread="test";s.start("one");
        int warning=0;
        JSONObject p=null;
        for(int i=1;i<=92;i++) {
            p=J.obj("threadId","test","turnId","one","tokenUsage",J.obj("total",J.obj("inputTokens",i*10,"outputTokens",i),
                    "last",J.obj("inputTokens",10,"outputTokens",1)));
            if(!Usage.settled(s,p))throw new AssertionError("missed "+i);
            Usage.rpc(s,p);
            if(s.budget.started(100))warning=i;
            if(Usage.settled(s,p) || s.budget.due(100)!=(i==92))throw new AssertionError("duplicate or threshold "+i);
        }
        check(s.budget.turns==92 && warning==80,"#13 one task 92 responses with duplicate events and warning at 80");
        check(!Usage.settled(s,J.put(p,"turnId","old")),"#13 stale turn rejected");
        PerfTelemetry.Turn meter=new PerfTelemetry.Turn(1,true,false);
        JSONObject tool=J.obj("id","a","type","commandExecution");
        meter.tool(tool,false,1);
        check(!s.budget.interruptible(100,meter.activeTools(),false,false),"#13 let running tool finish");
        meter.tool(tool,true,2);
        check(s.budget.interruptible(100,meter.activeTools(),false,false) && !s.budget.interruptible(100,false,true,false)
                && !s.budget.interruptible(100,false,false,true),"#13 safe interrupt only outside pending input and final answer");
        s.outbox.offer("keep",Outbox.Mode.QUEUE);
        check(s.budget.prepare(100,s,"P",x->x) && !s.budget.draft.isEmpty() && s.outbox.paused,"#13 structured handoff and queue pause");
        SessionState restored=new SessionState();
        PhoneEvents.restore(restored,PhoneEvents.save(s,ID,"scope","P","title",false));
        check(restored.budget.turns==92 && restored.budget.tokens==1012,"#13 settlement and counter persisted");
        restored.clear("");
        check(restored.budget.turns==0 && restored.budget.draft.isEmpty(),"#13 fresh session budget");
        SessionState tools=new SessionState();tools.thread="tools";tools.start("parallel");
        JSONObject charge=J.obj("threadId","tools","turnId","parallel","tokenUsage",
                J.obj("total",J.obj("totalTokens",100),"last",J.obj("totalTokens",100)));
        tools.budget.item="command-1";
        boolean once=Usage.settled(tools,charge);
        tools.budget.item="command-2";
        check(once && !Usage.settled(tools,charge),"#13 two tools in one response charge once");
        JSONObject empty=J.obj("threadId","tools","turnId","parallel","tokenUsage",J.obj("last",J.obj("totalTokens",0)));
        check(!Usage.settled(tools,empty),"#13 empty context notification is not a response");
        tools.start("later");
        check(Usage.settled(tools,J.put(charge,"turnId","later")),"#13 identical fresh usage after turn counter reset");
        Profile cli=new Profile("https://pocketcode.local/v1","gpt-5.4","medium",false,true,false);
        Profile charged=ProviderStore.Entry.metered(cli,100);
        check(charged.interactive && charged.scope.equals(cli.scope) && charged.approval.equals(cli.approval)
                && ProviderStore.Entry.metered(cli,0)==cli,"#13 capped CLI exposes step settlements without permission change");
    }

    // Run real app-server events against a local synthetic Responses stream. Start
    // before the warning threshold and cross both thresholds in a single task.
    static void nativeBudget(File runtime,File base)throws Exception {
        NativeKit kit=new NativeKit(new File(base,"nativefiles"),new File(base,"cache"),
                new File(runtime,"arm64-v8a"),n->new FileInputStream(new File(runtime,n)));
        kit.prepare();
        File root=kit.project("Real"),home=kit.profile(ProviderStore.uid());
        Profile profile=new Profile("https://pocketcode.local/v1","gpt-6.3-astra","low",true,"danger-full-access",
                false,"phone","Phone",Profile.DIRECT,Profile.FAST,false,false,false,"never",0,0,false,false);
        com.sun.net.httpserver.HttpServer server=com.sun.net.httpserver.HttpServer.create(
                new java.net.InetSocketAddress("127.0.0.1",0),4);
        java.util.concurrent.atomic.AtomicInteger posts=new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicBoolean resumed=new java.util.concurrent.atomic.AtomicBoolean();
        try(OfflineToolCall101.Fixture fixture=new OfflineToolCall101.Fixture(true,"echo step >> result.txt")) {
            server.createContext("/v1/responses",x->{
                try {
                    String payload=new String(NativeKit.read(x.getRequestBody(),2<<20),StandardCharsets.UTF_8);
                    int n=posts.incrementAndGet();
                    String body;
                    if(n<=14) body=fixture.call().replace("host-101","boundary-"+n);
                    else {
                        if(payload.contains("## 当前目标"))resumed.set(true);
                        else try{Thread.sleep(850);}catch(InterruptedException ignored){}
                        body=OfflineCheck.Fixture.sse();
                    }
                    byte[] bytes=body.getBytes(StandardCharsets.UTF_8);
                    x.getResponseHeaders().set("Content-Type","text/event-stream");
                    x.sendResponseHeaders(200,bytes.length);
                    x.getResponseBody().write(bytes);
                } finally {x.close();}
            });
            server.start();
            String address="http://127.0.0.1:"+server.getAddress().getPort()+"/v1";
            write(home,"config.toml",profile.toml().replace(profile.base,address)+ToolSwap.config(kit,home));
            Process child=kit.start("codex",Arrays.asList("app-server","--stdio","--strict-config"),
                    root,home,OfflineCheck.DUMMY,false,SmokeHarness170.env(kit));
            java.util.concurrent.ScheduledExecutorService timer=java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
            timer.schedule(()->child.destroyForcibly(),45,java.util.concurrent.TimeUnit.SECONDS);
            Thread errors=new Thread(()->{try{while(child.getErrorStream().read()!=-1){}}
                catch(IOException ignored){}});
            errors.setDaemon(true);
            errors.start();
            SessionState state=new SessionState();
            state.budget.turns=78;
            int warnedAt=0;
            String first="";
            boolean stopped=false;
            try(PrintWriter out=new PrintWriter(new OutputStreamWriter(child.getOutputStream(),StandardCharsets.UTF_8),true);
                BufferedReader in=new BufferedReader(new InputStreamReader(child.getInputStream(),StandardCharsets.UTF_8))) {
                out.println(J.obj("id",1,"method","initialize","params",NativeRpc.identity()));
                String line;
                while((line=NativeRpc.boundedLine(in,16000000))!=null) {
                    if(!line.startsWith("{"))continue;
                    JSONObject event=new JSONObject(line),params=J.object(event,"params");
                    if(event.has("error"))throw new AssertionError("native rpc "+event.optInt("id"));
                    if(event.optInt("id")==1) {
                        out.println(J.obj("method","initialized"));
                        out.println(J.obj("id",2,"method","thread/start","params",profile.attachment(root,"")));
                    } else if(event.optInt("id")==2) {
                        first=state.thread=event.getJSONObject("result").getJSONObject("thread").getString("id");
                        out.println(J.obj("id",3,"method","turn/start","params",profile.turn(first,"continue local work")));
                    }
                    if(!state.same(params))continue;
                    String method=J.s(event,"method");
                    boolean charged=method.equals("thread/tokenUsage/updated") && Usage.settled(state,params);
                    state.event(method,params);
                    if(charged) {
                        if(state.budget.started(100))warnedAt=state.budget.turns;
                        if(state.budget.interruptible(100,!state.focus.current().isEmpty(),false,false))
                            out.println(J.obj("id",4,"method","turn/interrupt","params",J.obj("threadId",first,"turnId",state.turn)));
                    }
                    if(method.equals("turn/completed")){
                        stopped="interrupted".equals(J.s(J.object(params,"turn"),"status"));
                        break;
                    }
                }
            } finally {child.destroyForcibly();timer.shutdownNow();}
            check(warnedAt==80,"#13 native response warning at 80 inside one task");
            check(stopped && state.budget.turns==92 && read(new File(root,"result.txt")).equals("step\n".repeat(14)),
                    "#13 native tool loop confirmed interruption after fourteen completed tools");
            state.budget.prepare(100,state,"Real",x->x);
            File next=kit.profile(ProviderStore.uid());
            write(next,"config.toml",profile.toml().replace(profile.base,address)+ToolSwap.config(kit,next));
            try(NativeRpc rpc=new NativeRpc(kit,root,next,OfflineCheck.DUMMY,SmokeHarness170.env(kit))){
                String second=rpc.call("thread/start",profile.attachment(root,"")).getJSONObject("thread").getString("id");
                String turn=rpc.call("turn/start",profile.turn(second,state.budget.draft)).getJSONObject("turn").getString("id");
                SmokeHarness170.waitFor(rpc,second,turn);
                check(!first.equals(second) && resumed.get(),"#13 native fresh thread receives handoff and completes");
            }
        } finally {server.stop(0);}
    }

    public static void main(String[] args)throws Exception {
        File base=Files.createTempDirectory("pc-safety173-").toFile().getCanonicalFile();
        try {
            NativeKit kit=new NativeKit(base,base,base,null);
            Workspaces work=new Workspaces(kit,Smoke100::git);
            NativeKit.dir(kit.temp);
            snapshots(kit,work);
            zip(kit,work);
            queue(kit,work);
            timeline();
            requests();
            logs(kit);
            histories(kit);
            if(args.length>0 && !args[0].isEmpty())nativeBudget(new File(args[0]),base);
            System.out.println(J.obj("checks",checks.size(),"names",new JSONArray(checks),"providerTraffic",false).toString(2));
        } finally { Workspaces.purgeStage(base); }
    }
}
