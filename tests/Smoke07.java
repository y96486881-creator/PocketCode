package dev.spike.codex;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.json.*;

/** Android independent checks for 0.7.0. No changes to PhoneSmoke or ProbeSmoke. */
public final class Smoke07 {
    static List<String> names=new ArrayList<>();
    static void ok(boolean pass,String label){if(!pass)throw new AssertionError(label);names.add(label);}
    interface Action{void run()throws Exception;}
    static void denied(Action act,String label)throws Exception{try{act.run();throw new AssertionError(label);}catch(IllegalArgumentException|IOException expected){names.add(label);}}
    static final String scope="11111111111111111111111111111111",a="22222222222222222222222222222222",b="33333333333333333333333333333333";
    static final Profile p=new Profile("https://192.0.2.6/v1","gpt-5.4","low",true,false,false);
    static void config()throws Exception{
        for(String m:Profile.SANDBOX)for(String v:Profile.APPROVAL){
            Profile x=p.options(m,v,123456,90000),y=Profile.read(x.withModel("gpt-5.4").withEffort("high").data());
            JSONObject attach=y.attachment(new File("/tmp"),a);
            ok(y.scope.equals(m)&&m.equals(J.s(attach,"sandbox"))&&v.equals(J.s(attach,"approvalPolicy"))&&y.approval.equals(v),m+" / "+v);
            ok(y.fullTrust()==(m.equals("danger-full-access")&&v.equals("never")),"full access predicate "+m+" "+v);
            ok(y.toml().contains("model_context_window = 123456")&&y.toml().contains("model_auto_compact_token_limit = 90000")&&!y.toml().contains("untrusted")&&!y.toml().contains("max_output_tokens"),"strict budget "+m+" "+v);
        }
        ok(!p.toml().contains("model_context_window")&&Profile.budget("")==0,"unset leaves native policy");
        denied(()->Profile.budget("0"),"zero budget refused");denied(()->p.options("workspace-write","never",5,6),"compact exceeds window");
        denied(()->p.options("read-only","on-failure",0,0),"no silent on-failure normalization");
        denied(()->new Profile(p.base,p.model,p.effort,false,false,false).options("read-only","untrusted",0,0),"no fake CLI prompt");
        String k="sk-"+UUID.randomUUID();String mixed="\nAPI_KEY = "+k+"\nbase: https://192.0.2.4/v1/responses/\r\n";
        ok(Credentials.extract(mixed,true).equals(k)&&Credentials.extract(mixed,false).equals("https://192.0.2.4/v1"),"paste detects and separates URL and key");
        ok(Credentials.extract(" \tcustom-token \n",true).equals("custom-token"),"custom providers trimmed");
        denied(()->Credentials.extract("http://192.0.2.7",false),"plain HTTP not accepted");
        denied(()->Credentials.extract(mixed+mixed,true),"ambiguous clipboard refused");
        denied(()->Credentials.extract(p.base,true),"URL cannot become API key");
        ok(!Credentials.redact(mixed+"external-secret","external-secret").contains(k),"credential redaction");
        ok(!p.data().contains(k)&&!p.toml().contains(k),"no secret in serialized profile");
        ok(SlashCommands.parse("/skill example do it").arg.equals("example do it")&&SlashCommands.match("/ski").size()==1,"skill invocation and completion");
    }
    static void registry()throws Exception{
        Registry.Server entry=new Registry.Server();entry.name="docs";entry.command="node";entry.env.put("LANG","en");entry.args.add("a b");entry.args.add("quoted\" # note");
        String raw=new Registry("# head").replace(null,entry);Registry r=new Registry(raw);Registry.Server read=r.entries.get(entry.key());
        ok(read.command.equals("node")&&read.args.equals(entry.args)&&read.env.equals(entry.env),"command/env/args round trip");
        Registry.Server plugin=new Registry.Server();plugin.plugin=true;plugin.name="tools@fixture";raw=r.replace(null,plugin);
        ok(raw.contains("[plugins.\"tools@fixture\"]")&&raw.contains("# head"),"plugin registration preserves unrelated text");
        Registry rr=new Registry(raw);String off=rr.toggle(entry);ok(!new Registry(off).entries.get(entry.key()).enabled&&off.contains("LANG = \"en\""),"toggle preserves env");
        Registry.Server url=new Registry.Server();url.name="host";url.url="https://192.0.2.4/mcp";String changed=rr.replace(entry.key(),url);
        ok(changed.contains(url.url)&&!changed.contains("LANG =")&&changed.contains(plugin.name),"rename stdio to URL preserves plugin");
        ok(!new Registry(changed).replace(plugin.key(),null).contains(plugin.name),"delete registration");
        denied(()->rr.replace(null,entry),"duplicate registration refused");
        denied(()->Profile.validateExtraToml("[features]\ncode_mode_host=false"),"raw cannot override engine");
        denied(()->Profile.validateExtraToml("[mcp_servers.x]\ncommand=\"x\"\n[mcp_servers.x.env]\nAPI_KEY=\"no\""),"sensitive environment refused");
        denied(()->Profile.validateExtraToml("[mcp_servers.x]\nurl=\"http://127.0.0.1/\""),"proxy refused");
        String advanced=entry.render()+"\n[mcp_servers.y]\ncommand=\"y\"\nstartup_timeout_sec=4";
        ok(new Registry(advanced).toggle(entry).contains("startup_timeout_sec=4"),"advanced table preserved");
    }
    static void probe(File f)throws Exception{
        PhoneSmoke.FakeRunner fake=new PhoneSmoke.FakeRunner();int[] called={0};
        ToolchainProbe probe=new ToolchainProbe((dir,env,ms,exe,args)->{
            boolean external=ToolchainProbe.TOOLS.contains(exe);
            if(!env.equals(external?ToolchainProbe.TASK:ToolchainProbe.SAFE))throw new AssertionError("unexpected privilege");
            if(external)called[0]++;return fake.run(dir,env,ms,exe,args);
        },deny->deny?OfflineCheck.Outcome.DENIED_AS_EXPECTED:OfflineCheck.Outcome.OK,true);
        ToolchainProbe.Report real=probe.run(f,null);ok(called[0]==8&&real.taskMode,"authorized external commands only");
        ok(real.usable("node")&&AgentContract.block(real).contains("已授权外部检查"),"authorized report");
        fake.reply("clang --version",126,"PC_SHIM_BLOCKED");fake.reply("node -v",126,"PC_SHIM_BLOCKED");ToolchainProbe.Report plain=fake.check(f.toPath());String block=AgentContract.block(plain);
        ok(block.contains("未启用 Root 探测（免 Root 视图）")&&!block.contains("请勿假定可用")&&!block.contains("node -e"),"safe probe marks unknown capability");
        String current=AgentContract.merge("project note\n",plain)+"trailing";String next=AgentContract.merge(current,real);
        ok(next.startsWith("project note")&&next.endsWith("trailing")&&!next.contains("免 Root 视图")&&next.contains("PASS · node"),"recheck replaces stale block only");
        ToolchainProbe.Report blocked=probe.run(f,null);ok(!blocked.text().contains("未调用 su")&&!blocked.usable("node"),"authorized denial never asserts availability");
        ok(called[0]==9,"authorized first block stops batch");
    }
    static void files(File d)throws Exception{
        NativeKit kit=new NativeKit(d,d,d,null);File root=kit.project("Test"),home=kit.profile(scope);
        File f=new File(root,"src/a b.java");NativeKit.write(f,"a\nb\nc\nd");
        String token=ContextInput.range("src/a b.java",2,3,4);
        ok(ContextInput.expand(token,null,root).endsWith("\nb\nc"),"quoted line range exact");
        ok(ContextInput.range("a",1,3,3).equals("@a:L1-L3"),"line token spelling");
        denied(()->ContextInput.range("x",0,3,4),"range validation");
        NativeKit.write(new File(root,"src/.env"),"forbidden");
        ok(ContextInput.expand("@src/",null,root).endsWith("a b.java"),"filtered directory reference");
        ok(ContextInput.choices(Arrays.asList("a/b/c")).containsAll(Arrays.asList("a/","a/b/","diff")),"directory and diff suggestions");
        denied(()->ContextInput.expand("@../",null,root),"project traversal refused");
        denied(()->ContextInput.expand("@src/.env:L1-L1",null,root),"dot env refused");
        File sensitive=new File(root,"sensitive.txt");String marker=UUID.randomUUID().toString();
        NativeKit.write(sensitive,"x".repeat(32760)+marker);ByteArrayOutputStream sink=new ByteArrayOutputStream();
        denied(()->Workspaces.export(root,sink,Collections.singleton(marker)),"ZIP blocks configured credential across buffer boundary");
        Files.delete(sensitive.toPath());
        String body="---\nname: fixture\ndescription: >\n  Test one\n  and two\n---\nbody sentinel";
        SkillCatalog catalog=new SkillCatalog(kit,root,home);File project=catalog.install(body,false);catalog.install(body.replace("fixture","second"),true);
        SkillCatalog.Entry skill=catalog.find("fixture");ok(catalog.scan().size()==2&&skill.description.equals("Test one and two"),"project and user skill discovery");
        ok(J.s(skill.input(),"path").equals(project.getAbsolutePath())&&!skill.input().toString().contains("sentinel"),"structured input contains no skill body");
        denied(()->catalog.install(body,false),"duplicate skill refused");catalog.toggle(skill);SkillCatalog read=new SkillCatalog(kit,root,home);
        ok(read.config().contains("[[skills.config]]")&&!read.config().contains("sentinel"),"native disable state persists");
        denied(()->read.find("fixture"),"disabled skill not invokable");
        ok(read.find("second").enabled,"user skill unaffected");
    }
    static void history(File d)throws Exception{
        SessionState s=new SessionState();s.clear("thread-0001");s.parentLocal=a;s.forkedFromId="parent-0001";
        JSONObject item=J.obj("id","message","type","agentMessage","text","reply");JSONObject turn=J.obj("id","turn-001","items",J.arr(item),"status","completed");
        s.rememberTurn(turn,false);s.rows.get("message").checkpoint="refs/pocketcode/turns/1234567890123";
        JSONObject snap=PhoneEvents.save(s,b,scope,"Test","child",false);J.put(snap,"draft","unfinished 🌍");
        NativeKit.write(new File(d,b+".json"),snap.toString());SessionState restored=new SessionState();
        JSONObject loaded=new JSONObject(NativeKit.readFile(new File(d,b+".json"),10000));PhoneEvents.restore(restored,loaded);
        ok(J.s(loaded,"draft").equals("unfinished 🌍")&&!restored.transcript().contains("unfinished"),"per-session draft excluded from transcript");
        ok(restored.rows.get("message").turnId.equals("turn-001")&&!restored.rows.get("message").checkpoint.isEmpty(),"turn and shadow ref persisted");
        ok(restored.forkedFromId.equals("parent-0001")&&restored.parentLocal.equals(a),"fork metadata persisted");
        NativeKit.write(new File(d,a+".json"),J.obj("id",a,"scope",scope,"project","Test","title","parent","thread","parent-0001").toString());
        HistoryStore.syncFromDisk(d);List<HistoryStore.Item> items=HistoryStore.query(d,scope,"","");List<HistoryStore.Item> tree=HistoryStore.tree(items,Collections.emptySet());
        ok(tree.size()==2&&tree.get(0).id.equals(a)&&tree.get(1).depth==1,"lineage grouping");
        ok(HistoryStore.tree(items,Collections.singleton(a)).size()==1,"collapsed branch");
        HistoryStore.delete(d,a);ok(HistoryStore.tree(HistoryStore.query(d,scope,"",""),Collections.emptySet()).size()==1,"orphan kept");
        SessionState.Row legacy=new SessionState.Row("回复","reply");
        ok(NativeRpc.resolve(J.arr(turn),"old-id",legacy).equals("turn-001"),"unique legacy fallback");
        denied(()->NativeRpc.resolve(J.arr(turn,turn),"old-id",legacy),"ambiguous legacy turn refused");
        ok(MarkdownLite.forFrame("## title",true).isEmpty()&&!MarkdownLite.forFrame("## title",false).isEmpty(),"deferred Markdown finalized");
    }
    static void perf(File d)throws Exception{
        PerfTelemetry.Turn t=new PerfTelemetry.Turn(1000000,true,false);t.launch=2000000;t.spawn=4000000;t.ipc=10000000;t.ready=12000000;
        t.text(21000000,true);t.text(31000000,true);t.text(51000000,true);t.text(58000000,false);t.frame(16000000);t.bind(2000000);t.retries=1;
        t.usage(J.obj("inputTokens",40,"cachedInputTokens",20,"outputTokens",4),false);JSONObject r=t.finish(101000000,true);
        ok(r.getDouble("spawnMs")==2&&r.getDouble("ipcReadyMs")==6&&r.getDouble("engineReadyMs")==11,"spawn and IPC timing split");
        ok(r.getDouble("ttftMs")==20&&r.getDouble("e2eMs")==100&&r.getDouble("tps")==40,"TTFT E2E TPS");
        ok(r.getDouble("deltaGapMs")==15&&r.getDouble("tpotMs")==10,"delta gaps vs output token average");
        ok(r.getDouble("frameMs")==16&&r.getDouble("bindMs")==2&&r.getInt("retries")==1,"frame and bind timings separate");
        ok(r.getDouble("cachePct")==50&&J.s(r,"cache").equals("warm-cache"),"observed warm cache");
        PerfTelemetry.Turn t2=new PerfTelemetry.Turn(0,true,true);t2.usage(J.obj("inputTokens",60,"cachedInputTokens",0),false);
        PerfTelemetry.Turn t3=new PerfTelemetry.Turn(0,false,false);t3.text(10,false);JSONObject unknown=t3.finish(5000,false);
        ok(!unknown.has("ttftMs")&&!unknown.has("tpotMs")&&unknown.has("firstMessageMs")&&J.s(unknown,"cache").equals("unknown"),"non-stream fallback not TTFT");
        File f=new File(d,"perf.json");PerfTelemetry data=new PerfTelemetry(f);data.add(r);data.add(t2.finish(200000000,true));data.add(unknown);data=new PerfTelemetry(f);data.load();
        JSONObject stats=data.snapshot(),all=stats.getJSONObject("all");
        ok(all.getDouble("reusePct")==50&&all.getDouble("weightedCachePct")==20,"weighted cache and reuse");
        ok(all.getJSONObject("e2eMs").getInt("p50")==100&&all.getJSONObject("e2eMs").getInt("p95")==200,"nearest-rank percentiles");
        ok(stats.getJSONObject("cold-cache").getInt("n")==1&&stats.getJSONObject("unknown").getInt("failed")==1,"persist groups and failures");
        ok(PerfTelemetry.panel(stats).contains("TTFT"),"telemetry panel");
        JSONObject totals=J.obj("input_tokens",4000,"cached_input_tokens",1500,"output_tokens",8);
        JSONObject diff=PerfTelemetry.execDelta(totals,J.obj("input_tokens",2000,"cached_input_tokens",500,"output_tokens",4),true);
        ok(diff.getInt("output_tokens")==4&&diff.getInt("input_tokens")==2000&&diff.getInt("cached_input_tokens")==1000,"exec resume delta from lifetime counters");
        ok(PerfTelemetry.execDelta(totals,new JSONObject(),true).length()==0,"legacy exec resume does not invent missing baseline");
        PerfTelemetry.Turn multi=new PerfTelemetry.Turn(0,true,true);
        multi.rpcUsage("turn",J.obj("last",J.obj("inputTokens",10,"outputTokens",2),"total",J.obj("inputTokens",100,"outputTokens",10)));
        multi.rpcUsage("turn",J.obj("last",J.obj("inputTokens",30,"outputTokens",3),"total",J.obj("inputTokens",130,"outputTokens",13)));
        ok(multi.input==40&&multi.output==5,"aggregate multiple responses per turn");
    }
    public static void main(String[] args)throws Exception{
        File d=Files.createTempDirectory("pc07").toFile();try{config();registry();probe(d);files(d);history(d);perf(d);
            System.out.println(J.obj("checks",names.size(),"names",new JSONArray(names),"framework",false).toString(2));
        }finally{Workspaces.purgeStage(d);}
    }
}
