package dev.spike.codex;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.json.*;
import java.util.concurrent.*;
import java.net.InetSocketAddress;
import com.sun.net.httpserver.HttpServer;

/** Run with a private scratch directory. No remote provider, Termux process or root bridge. */
public final class Smoke140 {
    static final List<String> names=new ArrayList<>();
    static final JSONObject metrics=new JSONObject();
    static void ok(boolean value,String label) {
        if (!value || names.contains(label)) throw new AssertionError(label);
        names.add(label);
    }
    static long ms(long start) { return (System.nanoTime()-start)/1000000; }
    static File put(File f,String name,String text) throws Exception {
        File file=new File(f,name);
        NativeKit.write(file,text);
        return file;
    }

    static void checkpoint(NativeKit kit,Workspaces work,File root) throws Exception {
        File a=put(root,"a.txt","original");
        File staged=put(root,"index.txt","base");
        work.git(root,"init","-q","-b","main");
        work.git(root,"add","-A");
        work.git(root,"commit","-qm","real");
        NativeKit.write(staged,"uncommitted");
        work.git(root,"add","index.txt");
        String head=work.git(root,"log","--oneline");
        String index=RuntimeLayer.hash(new File(root,".git/index"));
        for (String name:Arrays.asList(".venv","node_modules","build","out","src/out","src/build"))
            put(root,name+"/ignore","excluded");
        put(root,".env","private");
        put(root,".gitignore","skip.me\n");
        put(root,"skip.me","ignored");
        try (RandomAccessFile big=new RandomAccessFile(new File(root,"big.bin"),"rw")) {
            big.setLength(ShadowGit.MAX_FILE+1);
        }
        Random random=new Random(140);
        byte[] data=new byte[4096];
        for (int i=0;i<1200;i++) {
            random.nextBytes(data);
            Files.write(new File(root,"data"+i).toPath(),data);
        }
        String status=work.git(root,"--no-optional-locks","status","--porcelain");
        ShadowGit git=work.shadow(root);
        long start=System.nanoTime();
        String first=git.save("initial","");
        J.put(metrics,"firstMs",ms(start));
        J.put(metrics,"initialBytes",ShadowGit.bytes(git.dir));
        ok(!git.dir.toPath().startsWith(root.toPath()),"private database");
        ok(status.equals(work.git(root,"--no-optional-locks","status","--porcelain")),"same status after snapshot");
        String listing=git.git("ls-tree","-r","--name-only",first);
        ok(listing.contains("data1199") && !listing.contains("big.bin") && !listing.contains("ignore\nignore")
                && !listing.contains("/ignore") && !listing.contains(".env")
                && !listing.contains("skip.me") && !listing.contains(".git/"),"exclusions and large binary");
        JSONArray times=new JSONArray();
        String[] refs=new String[6];
        File bytes=new File(root,"binary.dat");
        byte[] expected=null;
        File deleted=new File(root,"中文 name.txt");
        for (int i=1;i<=5;i++) {
            NativeKit.write(a,"round "+i+"\r\n");
            random.nextBytes(data);
            Files.write(bytes.toPath(),data);
            if (i==2) {expected=data.clone();NativeKit.write(deleted,"restored");}
            if (i==3) {Files.delete(deleted.toPath());put(root,"later.txt","added");}
            start=System.nanoTime();
            refs[i]=git.save("round "+i,"");
            times.put(ms(start));
        }
        J.put(metrics,"updatesMs",times);
        J.put(metrics,"afterFiveBytes",ShadowGit.bytes(git.dir));
        start=System.nanoTime();
        String diff=git.diff(refs[2],refs[5]);
        J.put(metrics,"diffMs",ms(start));
        ok(diff.contains("-round 2")&&diff.contains("+round 5")&&SessionState.splitDiff(diff).size()>=4,"per-file immutable diff");
        start=System.nanoTime();
        git.restore(refs[2]);
        J.put(metrics,"restoreMs",ms(start));
        ok(Arrays.equals(expected,Files.readAllBytes(bytes.toPath())) && Files.readString(a.toPath()).equals("round 2\r\n"),"round two byte exact");
        ok(Files.readString(deleted.toPath()).equals("restored")&&!new File(root,"later.txt").exists(),"deleted restored and added removed");
        ok(git.capture().equals(git.git("rev-parse",refs[2]+"^{tree}").trim()),"all 1200+ paths match");
        ok(head.equals(work.git(root,"log","--oneline"))&&work.git(root,"for-each-ref","refs/pocketcode").isEmpty(),"zero real log or checkpoint refs");
        ok(index.equals(RuntimeLayer.hash(new File(root,".git/index"))),"real staged index byte identical");
        ok(new File(root,"big.bin").length()==ShadowGit.MAX_FILE+1 && new File(root,"out/ignore").exists(),"ignored files untouched");
        start=System.nanoTime();
        git.gc();
        J.put(metrics,"gcMs",ms(start));
        J.put(metrics,"packedBytes",ShadowGit.bytes(git.dir));
        ok(git.revision(refs[2]).length()==40 && git.list().size()==7,"GC keeps live protection");
        put(root,"hidden.key","sensitive-content");
        work.git(root,"add","-f","hidden.key");
        String expanded=ContextInput.expand("inspect @diff",work,root);
        ok(!expanded.contains("hidden.key")&&!expanded.contains("sensitive-content")
                && !expanded.contains("big.bin")&&!expanded.contains("out/ignore"),"diff excludes sensitive staged and ignored additions");
        ok(expanded.contains("round 2")&&expanded.contains("uncommitted")&&!expanded.contains("private"),"diff unstaged and staged");
    }

    static void policy(File root) throws Exception {
        ProjectRules plan=new ProjectRules(root,true,"");
        String raw=ProjectRules.encode("git status\nrm\ncat","rm\ncat secret","**/.env\n**/*.key\nprivate/**","");
        ProjectRules guarded=new ProjectRules(root,false,raw);
        ok(guarded.paths.contains("private/"),"rules round trip");
        for (String path:Arrays.asList(".env","src/.env","config/a.key","file.key","../test","private/data","/outside"))
            ok(!guarded.writable(path),"deny "+path);
        ok(guarded.writable("src/main.py")&&!plan.writable("src/main.py"),"Act only write");
        for (String cmd:Arrays.asList("rm -rf out","touch test","cat a > x","echo ok; touch x",
                "printf x | tee file","cat $(touch x)","sh -c true","chmod +x x","python3 -c pass",
                "cat a\nrm file","git reset --hard","apply_patch","ls && rm x","sed -i x file"))
            ok(plan.command(cmd)==ProjectRules.Decision.DENY,"Plan deny "+cmd);
        ok(plan.command("cat a.txt")==ProjectRules.Decision.ACCEPT,"Plan read");
        ok(guarded.command("rm test")==ProjectRules.Decision.DENY
                &&guarded.command("cat secret x")==ProjectRules.Decision.DENY,"deny precedes allow");
        ok(guarded.command("cat README")==ProjectRules.Decision.ACCEPT,"trusted prefix");
        ProjectRules allowed=new ProjectRules(root,false,ProjectRules.encode("git status","","",""));
        ok(allowed.command("git status -s")==ProjectRules.Decision.ACCEPT &&
                allowed.command("git statusx")==ProjectRules.Decision.ASK &&
                allowed.command("git status; echo hi")!=ProjectRules.Decision.ACCEPT,"allow token boundary");
        SessionState.Approval file=new SessionState.Approval(1,"item/fileChange/requestApproval",J.obj());
        List<SessionState.Patch> patches=Arrays.asList(new SessionState.Patch("src/a","add","+x"),
                new SessionState.Patch("src/.env","update","+y"));
        ok(guarded.approval(file,patches)==ProjectRules.Decision.DENY &&
                plan.approval(file,patches.subList(0,1))==ProjectRules.Decision.DENY,"file approval atomic rejection");
        for (String cmd:Arrays.asList("rm","rm  target","cat secret","cat secret nested",
                "rm\tfile","sh -c rm","/system/bin/rm file","echo hi && rm x")) {
            SessionState.Approval request=new SessionState.Approval(2,"item/commandExecution/requestApproval",
                    J.obj("command",cmd,"cwd",root.getPath()));
            ok(guarded.approval(request,Collections.emptyList())==ProjectRules.Decision.DENY,"deny approval "+cmd);
        }
        for (SessionState.Patch p:Arrays.asList(
                new SessionState.Patch("ok.txt","update","x","private/stolen",true),
                new SessionState.Patch("ok.txt","update","x","",false)))
            ok(guarded.approval(file,Collections.singletonList(p))==ProjectRules.Decision.DENY,
                    "reject move or incomplete batch "+p.complete);
        ok(guarded.approval(file,patches.subList(0,1))==ProjectRules.Decision.ASK,"legitimate change still needs user");
        Profile cfg=new Profile("https://pocketcode.local/v1","gpt-5.4","medium",false,true,false);
        Profile bound=plan.profile(cfg,true);
        ok(bound.interactive && bound.scope.equals("read-only")&&bound.approval.equals("untrusted"),"Plan binds real read-only RPC");
        ok(J.s(bound.turn("t","test"),"effort").equals("xhigh")&&
                J.s(plan.profile(cfg,false).turn("t","test"),"effort").equals("medium"),"Oracle next turn resets");
        StopHook stop=new StopHook();
        ok(stop.retry("one",false)&&stop.retry("two",false)&&!stop.retry("three",false),"third failed check opens circuit");
        ok(!new StopHook().retry("timeout",true),"timeout opens circuit immediately");
    }

    static void conversation(File root,Workspaces work) throws Exception {
        SessionState s=new SessionState();
        s.plan=true;
        s.rows.put("u",new SessionState.Row("你","goal"));
        SessionState.Row r=new SessionState.Row("回复","result");
        r.turnId="t2";r.before=ShadowGit.PREFIX+"1234567890123";r.prompt="edit me";s.rows.put("r",r);
        s.rows.put("local",new SessionState.Row("本机","only-user"));
        JSONObject persisted=PhoneEvents.save(s,"l","s","p","t",false);
        SessionState next=new SessionState();
        PhoneEvents.restore(next,persisted);
        ok(next.rows.get("r").before.equals(r.before)&&next.rows.get("r").prompt.equals("edit me")&&next.plan,"rewind draft survives history");
        JSONArray turns=J.arr(J.obj("id","t1"),J.obj("id","t2"));
        ok(NativeRpc.previous(turns,"r",r).equals("t1"),"native fork strictly before selected turn");
        ok(NativeRpc.previous(J.arr(J.obj("id","t2")),"r",r).isEmpty(),"first round blank thread");
        String handoff=TurnTools.handoff(next,"demo").replace("goal","edited");
        ok(handoff.contains("edited")&&handoff.contains("result")&&!handoff.contains("only-user"),"editable handoff without private output");
        ok(ContextInput.prepare("quoted @terminal @diff",work,root,"private-output",true)
                .equals("quoted @terminal @diff"),"literal handoff cannot expand old references");
        s.inputTokens=849;s.contextWindow=1000;
        ok(!TurnTools.remind(s,85),"below 85");
        s.inputTokens++;
        ok(TurnTools.remind(s,85),"85 reminder");
        ok(TurnTools.local(" ! echo hi")&&!TurnTools.local("talk !"),"bang routed before model");
        ok(!ContextInput.expand("go",work,root,TurnTools.terminal(next)).contains("only-user")
                &&ContextInput.expand("@terminal",work,root,TurnTools.terminal(next)).contains("only-user"),"explicit terminal context");
        String memory=TurnTools.memory(root.getParentFile(),root,new ProjectRules(root,false,""),"AGENTS.md instructions for "+root);
        ok(SlashCommands.parse("/memory show").arg.equals("show") && memory.contains("项目/AGENTS.md · 原生记录已确认"),"memory show source evidence");
        ok(SlashCommands.parse("/handoff")!=null && ContextInput.choices(Collections.emptyList()).containsAll(Arrays.asList("terminal","diff")),"composer shortcuts");
        ok(LocalCommand.output(new ByteArrayInputStream(new byte[65537])).contains("64 KiB"),"terminal truncation");
    }

    static void nativeChecks(NativeKit kit,File root) throws Exception {
        File archive=new File(kit.base,"pytest.zip");
        J.put(metrics,"pytestBytes",archive.length());
        ok(archive.length()<3*1024*1024 && RuntimeLayer.hash(archive).equals(RuntimeEnv.PYTEST_SHA),"verified pure Python under 3 MiB");
        put(root,"test_answer.py","import os,pytest\n"+
                "def test_answer():\n assert 6*7==42\n assert os.getuid()!=0\n"+
                " assert 'pytest.zip' in pytest.__file__\n assert os.environ.get('POCKETCODE_SHIM_NO_SU')=='1'\n"+
                " assert 'com.termux' not in os.environ['PATH']\n");
        NativeKit.Result result=kit.runEnv(root,ToolchainProbe.SAFE,"python3","-m","pytest","-q","test_answer.py");
        J.put(metrics,"pytestExit",result.code);
        J.put(metrics,"pytestResult",result.output.trim());
        ok(result.code==0 && result.output.contains("1 passed"),"isolated real pytest exit 0");
        NativeKit.Result venv=kit.runEnv(root,ToolchainProbe.SAFE,"bash","-c",
                "python3 -m venv \"$PC_VENV\" && . \"$PC_VENV/bin/activate\" && pytest -q test_answer.py");
        J.put(metrics,"venvExit",venv.code);
        ok(venv.code==0 && venv.output.contains("1 passed"),"pytest in private venv");
        try (LocalCommand job=new LocalCommand()) {
            String out=job.run(kit,root,"echo local-only",4);
            ok(out.contains("退出码 0") && out.contains("local-only"),"real isolated bang command");
        }
        ProjectRules act=new ProjectRules(root,false,"");
        StopHook checks=new StopHook();
        Set<String> py=Collections.singleton("bad.py");
        put(root,"bad.py","def foo(:\n pass\n");
        long t=System.nanoTime();
        ok(checks.check(kit,root,py,act)&&checks.error.contains("line 1"),"py syntax line guard");
        J.put(metrics,"pythonMs",ms(t));
        ok(checks.check(kit,root,Collections.emptySet(),act)&&!checks.check(kit,root,py,act)&&checks.failures==3,"unchanged syntax failure bounded");
        put(root,"broken.js","const x = ;");
        t=System.nanoTime();
        StopHook js=new StopHook();
        ok(js.check(kit,root,Collections.singleton("broken.js"),act)&&js.error.contains("broken.js:1"),"real node check line guard");
        J.put(metrics,"nodeMs",ms(t));
        ProjectRules fail=new ProjectRules(root,false,ProjectRules.encode("","","","false"));
        ok(new StopHook().check(kit,root,pySubset(),fail),"custom test failure enters repair loop");
        try (LocalCommand job=new LocalCommand()) {
            t=System.nanoTime();
            ok(job.run(kit,root,"sleep 5",1).startsWith("超时") && ms(t)<4500,"real process timeout");
        }
    }

    // Exercise the installed app-server, its native approval protocol and real thread boundaries.
    // The HTTP fixture produces synthetic events only. No upstream connection is involved.
    static void nativePlan(NativeKit kit,File root) throws Exception {
        File home=kit.profile("14014014014014014014014014014014");
        File marker=put(root,"marker.txt","protected");
        ProjectRules plan=new ProjectRules(root,true,"");
        Profile cfg=plan.profile(new Profile("https://pocketcode.local/v1","gpt-6.3-astra","medium",true,false,false),true);
        HttpServer http=HttpServer.create(new InetSocketAddress("127.0.0.1",0),4);
        List<JSONObject> requests=new CopyOnWriteArrayList<>();
        try (OfflineToolCall101.Fixture call=new OfflineToolCall101.Fixture(true,"echo changed > marker.txt")) {
            http.createContext("/v1/responses",x->{
                try {
                    requests.add(new JSONObject(new String(x.getRequestBody().readAllBytes(),StandardCharsets.UTF_8)));
                    byte[] b=(requests.size()==1 ? call.call() : OfflineCheck.Fixture.sse()).getBytes(StandardCharsets.UTF_8);
                    x.getResponseHeaders().set("Content-Type","text/event-stream");
                    x.sendResponseHeaders(200,b.length);
                    x.getResponseBody().write(b);
                } finally {x.close();}
            });
            http.start();
            NativeKit.write(new File(home,"config.toml"),plan.restrictedConfig(cfg)
                    .replace(cfg.base,"http://127.0.0.1:"+http.getAddress().getPort()+"/v1"));
            Process child=kit.start("codex",Arrays.asList("app-server","--stdio","--strict-config"),
                    root,home,OfflineCheck.DUMMY,false,ToolchainProbe.SAFE);
            ScheduledExecutorService timer=Executors.newSingleThreadScheduledExecutor();
            timer.schedule(child::destroyForcibly,30,TimeUnit.SECONDS);
            String id="",first="",second="";
            int approvals=0,done=0;
            try (BufferedReader in=new BufferedReader(new InputStreamReader(child.getInputStream(),StandardCharsets.UTF_8));
                    PrintWriter out=new PrintWriter(child.getOutputStream(),true)) {
                out.println(J.obj("id",101,"method","initialize","params",NativeRpc.identity()));
                String line;
                while ((line=NativeRpc.boundedLine(in,2000000))!=null) {
                    if (!line.startsWith("{")) continue;
                    JSONObject msg=new JSONObject(line),p=J.object(msg,"params"),result=J.object(msg,"result");
                    String method=J.s(msg,"method");
                    if (msg.has("error")) throw new AssertionError("native RPC "+msg.optInt("id"));
                    if (msg.has("id") && method.endsWith("/requestApproval")) {
                        SessionState.Approval req=new SessionState.Approval(msg.opt("id"),method,p);
                        ProjectRules.Decision decision=plan.approval(req,Collections.emptyList());
                        if (decision!=ProjectRules.Decision.DENY) throw new AssertionError("Plan allowed real write");
                        approvals++;
                        out.println(J.obj("id",req.id,"result",J.obj("decision","decline")));
                    } else if (msg.optInt("id")==101) {
                        out.println(J.obj("method","initialized"));
                        out.println(J.obj("id",102,"method","thread/start","params",cfg.attachment(root,"")));
                    } else if (msg.optInt("id")==102) {
                        id=J.s(J.object(result,"thread"),"id");
                        ok(cfg.approval.equals(J.s(result,"approvalPolicy")) &&
                                cfg.sandboxReport().equals(J.s(J.object(result,"sandbox"),"type")),"native readonly and untrusted echoed");
                        out.println(J.obj("id",103,"method","turn/start","params",cfg.turn(id,"diagnose")));
                    } else if (method.equals("turn/completed")) {
                        JSONObject turn=J.object(p,"turn");
                        if (!"completed".equals(J.s(turn,"status"))) throw new AssertionError("native plan turn failed");
                        if (++done==2) {second=J.s(turn,"id");break;}
                        first=J.s(turn,"id");
                        out.println(J.obj("id",104,"method","turn/start","params",cfg.withEffort("medium").turn(id,"follow up")));
                    }
                }
            } finally {
                timer.shutdownNow();
                if (!child.waitFor(3,TimeUnit.SECONDS)) child.destroyForcibly();
            }
            J.put(metrics,"nativeDenied",approvals);
            ok(approvals==1 && done==2 && requests.size()==3 && Files.readString(marker.toPath()).equals("protected"),
                    "real app-server Plan leaves user file intact");
            ok("xhigh".equals(J.s(J.object(requests.get(0),"reasoning"),"effort")) &&
                    "medium".equals(J.s(J.object(requests.get(2),"reasoning"),"effort")),"native Oracle effort rolls back");
            SessionState.Row row=new SessionState.Row("回复","POCKET_OFFLINE_OK");
            row.turnId=second;
            try (NativeRpc peer=NativeRpc.inspect(kit,root,home)) {
                JSONObject branch=peer.before(cfg,root,id,"",row);
                JSONArray turns=J.array(J.object(branch,"thread"),"turns");
                ok(turns.length()==1 && first.equals(J.s(turns.optJSONObject(0),"id")),
                        "native rewind forks before second turn");
                row.turnId=first;
                ok(peer.before(cfg,root,id,"",row)==null,"native first turn uses empty context");
            }
        } finally { http.stop(0); }
    }

    static Set<String> pySubset() {return Collections.singleton("test_answer.py");}

    public static void main(String[] args) throws Exception {
        File d=Files.createTempDirectory("pc140-").toFile().getCanonicalFile();
        try {
            boolean nativeKit=args.length>0 && !args[0].isEmpty();
            File runtime=nativeKit?new File(args[0]):d;
            NativeKit kit=new NativeKit(d,d,new File(runtime,"arm64-v8a"),n->new FileInputStream(new File(runtime,n)));
            Workspaces w=nativeKit?new Workspaces(kit):new Workspaces(kit,Smoke100::git);
            if (nativeKit) kit.prepare();
            File root=kit.project("Real");
            policy(root);
            put(root,"AGENTS.md","test");
            conversation(root,w);
            checkpoint(kit,w,root);
            if (nativeKit) {
                nativeChecks(kit,kit.project("Isolated"));
                nativePlan(kit,kit.project("Plan"));
            }
            System.out.println(J.obj("checks",names.size(),"names",new JSONArray(names),"arm64",nativeKit,
                    "metrics",metrics,"providerTraffic",false).toString(2));
        } finally {Workspaces.purgeStage(d);}
    }
}
