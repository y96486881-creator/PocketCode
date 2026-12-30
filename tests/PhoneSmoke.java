package dev.spike.codex;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.json.*;
public class PhoneSmoke {
    static List<String> passes=new ArrayList<>();
    static void expect(boolean b,String label){if(!b)throw new AssertionError(label);passes.add(label);}
    static byte[] zip(String... names)throws Exception{ByteArrayOutputStream out=new ByteArrayOutputStream();try(ZipOutputStream z=new ZipOutputStream(out)){for(String n:names){z.putNextEntry(new ZipEntry(n));z.write("sample 内容".getBytes(StandardCharsets.UTF_8));z.closeEntry();}}return out.toByteArray();}
    public static void main(String[] args)throws Exception {
        Path root=Files.createTempDirectory(Paths.get(args[0]),"android-core-");
        Profile cli=new Profile("https://192.0.2.4/v1/responses/","gpt-5.4","high",false,false,false);
        Profile app=new Profile("https://192.0.2.4/v1","gpt-5.4","default",true,true,false);
        expect(cli.base.equals("https://192.0.2.4/v1"),"normalized base");expect(!cli.command("").contains("app-server")&&cli.command("").get(0).equals("exec"),"CLI entry");
        String tid="018ac280-370a-7281-bd2c-4165324f0287";
        expect(cli.command(tid).get(1).equals("resume")&&cli.command(tid).contains(tid)&&!cli.command(tid).contains("--sandbox"),"resume args");
        expect(app.command(tid).equals(Arrays.asList("app-server","--stdio")),"interactive stdio entry");
        expect(app.toml().contains("on-request")&&!app.toml().contains("untrusted")&&app.toml().contains("env_key = \"CODEX_PHONE_KEY\""),"approved policy and env key");
        expect(Profile.read(cli.data()).model.equals(cli.model),"profile round trip");
        for(String bad:new String[]{"http://192.0.2.4",new java.net.URI("https","name:password","192.0.2.4",-1,null,null,null).toString(),"https://192.0.2.4/v1?q=bad","https://192.0.2.4/v1#abc","https://192.0.2.4/a/../b","https://192.0.2.4/\n"+"flag"}){
            boolean rejected=false;try{new Profile(bad,"model","high",false,false,false);}catch(IllegalArgumentException expected){rejected=true;}expect(rejected,"unsafe setting rejected "+passes.size());}
        expect(Profile.issue("provider returned HTTP 403 forbidden").contains("403"),"403 conveyed");
        expect(!Profile.issue("unexpected status 401 mock-private-text").contains("mock-private-text"),"no raw error body");
        SessionState s=new SessionState(); PhoneEvents ev=new PhoneEvents(s,"one");
        ev.receive(J.obj("type","thread.started","thread_id",tid));ev.receive(J.obj("type","item.completed","item",J.obj("type","error","message","warmup warning","id","z")));
        ev.receive(J.obj("type","item.completed","item",J.obj("type","agent_message","text","你好","id","a")));expect(!ev.ok(0),"missing terminal never succeeds");
        ev.receive(J.obj("type","turn.completed","usage",J.obj("cached_input_tokens",128)));expect(ev.ok(0)&&!ev.ok(1)&&s.cached==128,"terminal and process exit");
        SessionState loaded=new SessionState();PhoneEvents.restore(loaded,PhoneEvents.save(s,"local","scope","示例项目","title",true));expect(tid.equals(loaded.thread)&&!loaded.active&&loaded.rows.size()==2,"history does not duplicate execution");
        JSONObject p=J.obj("threadId",tid,"itemId","i","delta","半段");s.event("item/agentMessage/delta",p);s.event("item/agentMessage/delta",p);expect(s.rows.get("i").value.equals("半段半段"),"stream appends");
        s.event("item/completed",J.obj("threadId",tid,"item",J.obj("id","i","type","agentMessage","text","完整")));expect(s.rows.get("i").value.equals("完整"),"snapshot replaces partial");
        expect(!s.ask(12,"item/commandExecution/requestApproval",J.obj("threadId","other")),"foreign approval ignored");
        expect(s.ask(12,"item/commandExecution/requestApproval",p)&&s.approvals.size()==1,"local approval accepted");s.disconnected();expect(s.approvals.isEmpty(),"stale decisions cleared");
        File importRoot=root.resolve("src").toFile();importRoot.mkdirs();int n=Workspaces.unpack(new ByteArrayInputStream(zip("src/a.txt","src/.env","src/.git/config","src/.codex/config.toml","src/乙.txt")),importRoot);
        expect(n==2&&!new File(importRoot,"src/.env").exists(),"omit settings and hooks");
        ByteArrayOutputStream out=new ByteArrayOutputStream();expect(Workspaces.export(importRoot,out)==2,"export two files");
        File again=root.resolve("again").toFile();again.mkdirs();expect(Workspaces.unpack(new ByteArrayInputStream(out.toByteArray()),again)==2&&NativeKit.readFile(new File(again,"src/乙.txt"),100).equals("sample 内容"),"utf8 project round trip");
        for(String bad:new String[]{"../outside","/outside","C:/outside","src/../outside","a\\b"}){boolean denied=false;try{Workspaces.unpack(new ByteArrayInputStream(zip(bad)),again);}catch(IOException expected){denied=true;}expect(denied,"invalid import rejected "+passes.size());}
        expect(Profile.issue("2026-12-27T06:00:00.403Z failed to connect: certificate verify failed").startsWith("TLS"),"timestamp milliseconds never become status");
        expect(Profile.issue("took 403 ms: unexpected status 429 Too Many Requests").startsWith("HTTP 429"),"duration cannot hide 429");
        expect(Profile.statusCode("input_tokens=403, output_tokens=401").isEmpty(),"usage counts ignored");
        expect(Profile.statusCode("HTTP/2 403 Forbidden").equals("403"),"http2 status");
        expect(Profile.statusCode("unexpected status 403 Forbidden").equals("403"),"CLI explicit denial retained");
        expect(Profile.statusCode("403 Forbidden").equals("403"),"strict HTTP reason");
        expect(Profile.statusCode("HTTP/1.1 404 Not Found").equals("404"),"HTTP1 status");
        expect(Profile.statusCode("{\"httpStatusCode\":403}").equals("403"),"structured status");
        expect(Profile.statusCode("{\"status_code\":\"429\"}").equals("429"),"structured snake case status");
        expect(Profile.statusCode("request 403: timed out after 500 ms").isEmpty(),"numeric request id and duration ignored");
        expect(Profile.statusCode("https://192.0.2.4:403/v1/401/responses").isEmpty(),"numeric URL ignored");
        expect(Profile.statusCode("2026-12-27T05:10:00.403Z").isEmpty(),"isolated timestamp ignored");
        expect(Profile.statusCode("status 503; retry ended with HTTP 401").equals("401"),"latest explicit status");
        expect(Profile.statusCode("http 403 ms").isEmpty(),"timed response ignored");
        expect(Profile.issue("DNS error after 403 ms").startsWith("域名"),"resolution failure");
        expect(!Profile.issue("unexpected status 403 forbidden fake-secret-value").contains("fake-secret-value"),"status does not reveal body");
        expect(Profile.choose(Profile.issue("connection reset"),Profile.issue("HTTP 429")).startsWith("HTTP 429"),"explicit response beats generic network error");
        PhoneEvents terminalError=new PhoneEvents(new SessionState(),"e2");
        terminalError.receive(J.obj("type","item.completed","item",J.obj("type","error","severity","warning","message","HTTP 403 Forbidden")));
        expect(terminalError.problem.isEmpty(),"nonterminal warning ignored");
        terminalError.receive(J.obj("type","turn.failed","error",J.obj("httpStatusCode",429,"message","after 403 ms")));
        expect(terminalError.problem.startsWith("HTTP 429")&&!terminalError.ok(0),"structured turn failure wins");
        String url="https://192.0.2.4/edge/v1";
        Profile legacy=Profile.read(J.obj("url",url,"model","gpt-6.3-astra","effort","low","write",true,"ws",true,"interactive",true).toString());
        expect(legacy!=null&&legacy.providerId.equals("phone")&&legacy.scope.equals("workspace-write")&&legacy.websocket&&legacy.interactive,"legacy settings preserve user choices");
        expect(legacy.discovery==Profile.DIRECT && legacy.retry==Profile.FAST,"legacy direct and fast settings");
        expect(cli.toml().contains("api_key_model_discovery = false") && !cli.toml().contains("model_catalog_url"),"skip model catalog");
        expect(cli.toml().contains("request_max_retries = 0")&&cli.toml().contains("stream_max_retries = 0")&&cli.toml().contains("unbounded_connection_retries = false"),"bounded transport");
        Profile alt=new Profile(url+"/responses/","gpt-6.3-astra","low",true,true,true,"OpenAI","OpenAI",Profile.CATALOG,Profile.LIMITED,true,true);
        expect(alt.base.equals(url)&&alt.toml().contains("model_catalog_url = \""+url+"/models\""),"retain custom base and same origin catalog");
        expect(alt.toml().contains("[model_providers.OpenAI]")&&alt.toml().contains("model_provider = \"OpenAI\"")&&alt.toml().contains("name = \"OpenAI\""),"custom id and name case preserved");
        expect(alt.toml().contains("model_reasoning_effort = \"low\"")&&alt.toml().contains("web_search = \"live\"")&&alt.toml().contains("review_model = \"gpt-6.3-astra\""),"selected desktop features");
        expect(!alt.toml().contains("network_access = true")&&!alt.toml().contains("http_headers")&&!alt.toml().contains("bearer_token"),"no permission promotion, credentials or implicit headers");
        expect(alt.toml().contains("stream_max_retries = 1")&&alt.toml().contains("unbounded_connection_retries = false"),"limited retry choice");
        expect(Profile.read(alt.data()).toml().equals(alt.toml()),"advanced options round trip");
        expect("OpenAI".equals(alt.attachment(again,tid).optString("modelProvider")),"app server custom provider");
        String isolated=alt.checkToml();
        expect(isolated.contains("api_key_model_discovery = false")&&!isolated.contains("model_catalog_url")&&isolated.contains("supports_websockets = false"),"check avoids side requests");
        expect(isolated.contains("request_max_retries = 0")&&isolated.contains("stream_max_retries = 0")&&isolated.contains("unbounded_connection_retries = false"),"check no retries");
        expect(isolated.contains("shell_tool = false")&&isolated.contains("image_generation = false")&&isolated.contains("web_search = \"disabled\"")&&isolated.contains("sandbox_mode = \"read-only\""),"check suppresses tools");
        Profile auto=new Profile(url,"gpt-5.4","low",false,false,false,"other","Example",Profile.AUTO,Profile.DEFAULT_RETRY,false,false);
        expect(!auto.toml().contains("retries")&&!auto.toml().contains("model_discovery"),"CLI defaults remain optional");
        for(String invalid:new String[]{"openai","a]\n[features","ollama","\"key\"","h.i","", "gcp"}){
            boolean bad=false;try{new Profile(url,"model","low",false,false,false,invalid,"Name",0,0,false,false);}catch(IllegalArgumentException expected){bad=true;}
            expect(bad,"unsafe/reserved provider rejected "+passes.size());
        }
        expect(Profile.startupIssue("models_manager HTTP 403 https://192.0.2.4/models?client_version=100").isEmpty(),"catalog status excluded from chat");
        expect(Profile.catalogStatus("models_manager unexpected status 403 https://192.0.2.4/models?client_version=100\nHTTP 429 /responses")==403,"separate model catalog evidence");
        expect(Profile.catalogStatus("HTTP 403 /responses")==0,"no inferred catalog status");
        expect(Profile.startupIssue("HTTP 403 /models\nerror sending request").startsWith("连接中断"),"separate transport failure");
        expect(Profile.errorEvent(J.obj("message","HTTP 403", "codexErrorInfo",J.obj("httpConnectionFailed",J.obj("httpStatusCode",429)))).startsWith("HTTP 429"),"structured error priority");
        PhoneEvents retry=new PhoneEvents(new SessionState(),"events");
        retry.receive(J.obj("type","error","message","Reconnecting... 1/5 unexpected status 403"));
        expect(retry.problem.isEmpty()&&retry.reconnects==1,"retry not terminal");
        retry.receive(J.obj("type","turn.failed","error",J.obj("message","stream closed before response.completed")));
        expect(retry.problem.startsWith("回复不完整")&&!retry.ok(0),"missing response completion");
        for(String error:new String[]{"quota exceeded","model_not_found","invalid_api_key","unsupported_value","selected model is at capacity","rate limit exceeded"}){
            String outMsg=Profile.issue(error+" hidden-body");expect(!outMsg.isEmpty()&&!outMsg.contains("hidden-body"),"safe classification "+passes.size());
        }
        Profile cm=new Profile(url,"gpt-6.2-astra","xhigh",true,true,true,"phone","Phone",Profile.DIRECT,Profile.FAST,false,false,true);
        expect(cm.toml().contains("code_mode = false")&&cm.toml().contains("code_mode_host = true"),"code mode disabled with execution host enabled");
        expect(cli.toml().contains("code_mode = false")&&cli.toml().contains("code_mode_host = true"),"execution host enabled independent of model");
        expect(isolated.contains("code_mode_host = false"),"isolated check disables code_mode_host");
        expect(!Profile.read(new JSONObject(cm.data()).put("codeMode",true).toString()).codeMode,"code mode round trip");
        expect(cm.withEffort("max").effort.equals("max"),"instant effort switch");
        String mcp="[mcp_servers.docs]\nurl = \"https://192.0.2.4/mcp\"";
        expect(cm.toml(mcp).contains("[mcp_servers.docs]"),"per-project mcp merged");
        boolean blockedProxy=false;try{cm.toml("base_url = \"http://127.0.0.1:8080\"");}catch(IllegalArgumentException expected){blockedProxy=true;}
        expect(blockedProxy,"extra toml blocks local proxy override");
        SessionState wm=new SessionState();wm.clear(tid);
        wm.event("thread/tokenUsage/updated",J.obj("threadId",tid,"tokenUsage",J.obj("modelContextWindow",200000,"last",J.obj("inputTokens",160000,"cachedInputTokens",120000))));
        expect(wm.cacheHitPct()==75&&wm.shouldAutoCompact(),"high watermark triggers auto compact");
        wm.lastCompactedInput=wm.inputTokens;expect(!wm.shouldAutoCompact(),"auto compact anti-loop guard");

        // --- 0.4.0 Tests: ProviderStore migration, CRUD, isolation ---
        String legacyScope="aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
        ProviderStore migrated=ProviderStore.loadOrMigrate("",cm.data(),legacyScope);
        expect(migrated.migratedFromLegacy && migrated.entries.size()==1 && migrated.active()!=null,"0.3.7 legacy migration");
        expect(migrated.active().scope.equals(legacyScope),"migration preserves active scope");
        String storeJson=migrated.toJson();
        ProviderStore secondLoad=ProviderStore.loadOrMigrate(storeJson,cm.data(),legacyScope);
        expect(!secondLoad.migratedFromLegacy && secondLoad.entries.size()==1 && secondLoad.activeId.equals(migrated.activeId),"migration idempotency");

        Profile pB=new Profile("https://192.0.2.1/v1","gpt-5.4","medium",true,true,false);
        ProviderStore.Entry eA=secondLoad.active();
        ProviderStore.Entry eB=secondLoad.upsert(null,"中转站B",pB,true);
        expect(secondLoad.entries.size()==2 && !eA.id.equals(eB.id) && !eA.scope.equals(eB.scope),"multi-provider isolated scopes");
        expect(secondLoad.activeId.equals(eB.id),"new provider activated");
        secondLoad.togglePin(eA.id);
        expect(secondLoad.ordered().get(0).id.equals(eA.id),"pinned provider sorted first");
        ProviderStore.Entry dup=secondLoad.duplicate(eB.id);
        expect(dup!=null && !dup.id.equals(eB.id) && !dup.scope.equals(eB.scope) && dup.label.contains("副本"),"duplicate provider isolated");
        secondLoad.updateModel(eB.id,"gpt-6.3-astra");
        secondLoad.togglePinModel(eB.id,"gpt-6.3-astra");
        ProviderStore roundTrip=ProviderStore.fromJson(secondLoad.toJson());
        expect(roundTrip!=null && roundTrip.byId(eB.id).profile.model.equals("gpt-6.3-astra") && roundTrip.byId(eB.id).pinnedModels.contains("gpt-6.3-astra"),"provider store model and pin round trip");
        roundTrip.delete(eB.id);
        expect(roundTrip.byId(eB.id)==null && !roundTrip.activeId.equals(eB.id) && !roundTrip.activeId.isEmpty(),"delete active provider falls back cleanly");

        // --- 0.4.0 Tests: ModelCatalog URL validation, filter, Mock HTTP ---
        expect(ModelCatalog.modelsEndpoint("https://192.0.2.2/v1/responses/").toString().equals("https://192.0.2.2/v1/models"),"models endpoint normalized");
        boolean badModelUrl=false;try{ModelCatalog.modelsEndpoint("http://127.0.0.1:8080/v1");}catch(IllegalArgumentException expected){badModelUrl=true;}
        expect(badModelUrl,"models endpoint rejects http/loopback");
        expect(ModelCatalog.isChatModel("gpt-5.4") && ModelCatalog.isChatModel("gpt-6.3-astra") && !ModelCatalog.isChatModel("whisper-1") && !ModelCatalog.isChatModel("text-embedding-3-large") && !ModelCatalog.isChatModel("dall-e-3") && !ModelCatalog.isChatModel("bge-reranker-large"),"non-chat model filter");

        com.sun.net.httpserver.HttpServer mock=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
        final String testSecret="sk-"+UUID.randomUUID();
        final String[] seenAuth={""};
        final String[] seenUa={""}, seenOrigin={""};
        mock.createContext("/ok/models",ex->{
            seenAuth[0]=String.valueOf(ex.getRequestHeaders().getFirst("Authorization"));
            seenOrigin[0]=String.valueOf(ex.getRequestHeaders().getFirst("originator"));
            seenUa[0]=String.valueOf(ex.getRequestHeaders().getFirst("User-Agent"));
            byte[] b="{\"data\":[{\"id\":\"gpt-5.4\"},{\"id\":\"gpt-6.3-astra\"},{\"id\":\"whisper-1\"},{\"id\":\"tts-1-hd\"},{\"id\":\"text-embedding-3-small\"},{\"id\":\"dall-e-3\"}]}".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type","application/json");
            ex.sendResponseHeaders(200,b.length);
            try(OutputStream os=ex.getResponseBody()){os.write(b);}
        });
        mock.createContext("/large/models",ex->{
            StringBuilder sb=new StringBuilder("{\"data\":[");
            for(int i=0;i<180;i++){if(i>0)sb.append(',');sb.append("{\"id\":\"chat-model-").append(i).append("\"}");}
            for(int i=0;i<40;i++){sb.append(",{\"id\":\"text-embedding-").append(i).append("\"}");}
            sb.append("]}");
            byte[] b=sb.toString().getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200,b.length);
            try(OutputStream os=ex.getResponseBody()){os.write(b);}
        });
        mock.createContext("/403/models",ex->{
            byte[] b=("{\"error\":\"forbidden "+testSecret+"\"}").getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(403,b.length);
            try(OutputStream os=ex.getResponseBody()){os.write(b);}
        });
        mock.createContext("/badjson/models",ex->{
            byte[] b="<html>not json</html>".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200,b.length);
            try(OutputStream os=ex.getResponseBody()){os.write(b);}
        });
        mock.start();
        try{
            int port=mock.getAddress().getPort();
            ModelCatalog.Result rOk=ModelCatalog.fetchUrl(okhttp3.HttpUrl.get("http://127.0.0.1:"+port+"/ok/models"),testSecret,null);
            expect(rOk.ok && rOk.httpStatus==200 && rOk.models.size()==6,"mock /models ok");
            expect(seenAuth[0].equals("Bearer "+testSecret) && seenUa[0].equals("codex_cli_rs/0.180.0"),"mock /models headers");
            List<String> filteredOk=ModelCatalog.filterModels(rOk.models,"",false,Collections.singletonList("whisper-1"));
            expect(filteredOk.size()==3 && filteredOk.get(0).equals("whisper-1"),"pinned non-chat kept and sorted first");
            ModelCatalog.Result rLarge=ModelCatalog.fetchUrl(okhttp3.HttpUrl.get("http://127.0.0.1:"+port+"/large/models"),testSecret,null);
            expect(rLarge.ok && rLarge.models.size()==220,"mock /models 220 models");
            expect(ModelCatalog.filterModels(rLarge.models,"",false,null).size()==180 && ModelCatalog.filterModels(rLarge.models,"",true,null).size()==220,"showAll toggle works on 220 models");
            ModelCatalog.Result r403=ModelCatalog.fetchUrl(okhttp3.HttpUrl.get("http://127.0.0.1:"+port+"/403/models"),testSecret,null);
            expect(!r403.ok && r403.httpStatus==403 && !r403.error.contains(testSecret),"mock /models 403 redacts secret");
            ModelCatalog.Result rBad=ModelCatalog.fetchUrl(okhttp3.HttpUrl.get("http://127.0.0.1:"+port+"/badjson/models"),testSecret,null);
            expect(!rBad.ok && rBad.httpStatus==200 && !rBad.error.isEmpty(),"mock /models malformed json handled");
        }finally{mock.stop(0);}

        // --- 0.4.0 Tests: HistoryStore backfill, workspace isolation, CRUD ---
        File histDir=root.resolve("hist").toFile();histDir.mkdirs();
        String s1="11111111111111111111111111111111",s2="22222222222222222222222222222222",s3="33333333333333333333333333333333";
        String scA="aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",scB="bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
        NativeKit.write(new File(histDir,s1+".json"),J.obj("id",s1,"scope",scA,"project","项目甲","title","旧标题一","time",1000L,"running",false,"rows",J.arr()).toString());
        NativeKit.write(new File(histDir,s2+".json"),J.obj("id",s2,"scope",scA,"project","项目乙","title","关键词搜索测试","time",2000L,"running",false,"rows",J.arr()).toString());
        NativeKit.write(new File(histDir,s3+".json"),J.obj("id",s3,"scope",scB,"project","项目甲","title","服务商B专属对话","time",3000L,"running",false,"rows",J.arr()).toString());
        expect(HistoryStore.syncFromDisk(histDir)==3,"history index backfill 3 legacy sessions");
        expect(HistoryStore.query(histDir,scA,"","").size()==2 && HistoryStore.query(histDir,scB,"","").size()==1,"history per-provider workspace isolation");
        expect(HistoryStore.query(histDir,scA,"项目甲","").size()==1,"history project filter");
        expect(HistoryStore.query(histDir,scA,"","关键词").size()==1,"history keyword search");
        expect(HistoryStore.rename(histDir,s1,"重命名后的标题"),"history rename");
        expect(new JSONObject(NativeKit.readFile(new File(histDir,s1+".json"),10000)).optString("title").equals("重命名后的标题"),"history rename synced to session file");
        expect(HistoryStore.togglePin(histDir,s1),"history pin");
        expect(HistoryStore.query(histDir,scA,"","").get(0).id.equals(s1),"pinned session sorted first despite older timestamp");
        expect(HistoryStore.delete(histDir,s2) && !new File(histDir,s2+".json").exists() && HistoryStore.query(histDir,scA,"","").size()==1,"history delete removes file and index");

        // --- 0.5.0 Tests: Plan/Build toggle, Multimodal localImage/--image, SlashCommands, FileMentions, MarkdownLite + 32KB bench, Real Git Shadow Checkpoint ---
        Profile planMode=app.withWrite(false);
        Profile buildMode=planMode.withWrite(true);
        expect(planMode.scope.equals("read-only") && planMode.toml().contains("sandbox_mode = \"read-only\""),"0.5.0 Plan mode uses read-only sandbox");
        expect(buildMode.scope.equals("workspace-write") && buildMode.toml().contains("sandbox_mode = \"workspace-write\""),"0.5.0 Build mode uses workspace-write sandbox");
        expect(planMode.toml().contains("wire_api = \"responses\"") && buildMode.toml().contains("wire_api = \"responses\""),"0.5.0 Plan/Build preserves Codex-only wire_api");

        List<String> testImgs=Collections.singletonList("/data/data/dev.spike.codex/files/tmp/imgs/shot.png");
        JSONObject mmTurn=app.turn("thr_1","看看这张图",testImgs);
        JSONArray mmInp=mmTurn.getJSONArray("input");
        expect(mmInp.length()==2 && mmInp.getJSONObject(0).getString("type").equals("localImage") && mmInp.getJSONObject(0).getString("path").equals(testImgs.get(0)) && mmInp.getJSONObject(1).getString("type").equals("text"),"0.5.0 app-server turn/start emits localImage + text");
        List<String> mmCmd=cli.command("",testImgs);
        expect(mmCmd.contains("--image") && mmCmd.contains(testImgs.get(0)),"0.5.0 codex exec emits --image path");

        // SlashCommands
        expect(SlashCommands.ALL.size()==11,"0.5.0 has 11 built-in slash commands");
        List<SlashCommands.Cmd> matchP=SlashCommands.match("/p");
        expect(matchP.size()==1 && matchP.get(0).name.equals("/plan"),"0.5.0 SlashCommands match /p -> /plan");
        SlashCommands.Parsed pUndo=SlashCommands.parse("/undo");
        SlashCommands.Parsed pModel=SlashCommands.parse("/model gpt-5.4");
        expect(pUndo!=null && pUndo.cmd.name.equals("/undo") && pUndo.arg.isEmpty(),"0.5.0 SlashCommands parse /undo");
        expect(pModel!=null && pModel.cmd.name.equals("/model") && pModel.arg.equals("gpt-5.4"),"0.5.0 SlashCommands parse /model with arg");
        expect(SlashCommands.parse("hello /plan")==null,"0.5.0 SlashCommands ignores non-leading slash");

        // FileMentions
        File fmRoot=root.resolve("fm_proj").toFile();fmRoot.mkdirs();
        new File(fmRoot,".git").mkdirs();NativeKit.write(new File(fmRoot,".git/config"),"x");
        new File(fmRoot,"node_modules/pkg").mkdirs();NativeKit.write(new File(fmRoot,"node_modules/pkg/index.js"),"x");
        NativeKit.write(new File(fmRoot,".env"),"SECRET=1");
        new File(fmRoot,"src/ui").mkdirs();
        NativeKit.write(new File(fmRoot,"src/ui/MainActivity.java"),"class MainActivity{}");
        NativeKit.write(new File(fmRoot,"README.md"),"# hi");
        List<String> fmFiles=FileMentions.listProjectFiles(fmRoot,100);
        expect(fmFiles.contains("src/ui/MainActivity.java") && fmFiles.contains("README.md"),"0.5.0 FileMentions lists project files");
        expect(!fmFiles.contains(".env") && fmFiles.stream().noneMatch(x->x.startsWith(".git")||x.startsWith("node_modules")),"0.5.0 FileMentions omits .git/.env/node_modules");
        List<String> fmHit=FileMentions.filter(fmFiles,"Main",10);
        expect(fmHit.size()==1 && fmHit.get(0).equals("src/ui/MainActivity.java"),"0.5.0 FileMentions filter matches filename");
        FileMentions.AtToken atTok=FileMentions.activeAtToken("请检查 @Main",9);
        expect(atTok!=null && atTok.query.equals("Main") && atTok.start==4 && atTok.end==9,"0.5.0 FileMentions activeAtToken extracts @query");
        expect(FileMentions.activeAtToken("email test@localhost",20)==null,"0.5.0 FileMentions ignores email @");

        // MarkdownLite + Experiment 2 (32KB benchmark < 50ms)
        String mdSample="# 标题\n\n普通段落含 **加粗** 和 `code`\n\n> 引用行\n\n```java\nint x = 1;\n```\n\n| 功能 | 状态 |\n|---|---|\n| Git | 正常 |\n| Python | 正常 |\n";
        List<MarkdownLite.Block> blocks=MarkdownLite.parseBlocks(mdSample);
        expect(blocks.size()==5 && blocks.get(0).type==MarkdownLite.HEADING && blocks.get(1).type==MarkdownLite.TEXT && blocks.get(2).type==MarkdownLite.QUOTE && blocks.get(3).type==MarkdownLite.CODE && blocks.get(3).lang.equals("java") && blocks.get(4).type==MarkdownLite.TABLE && blocks.get(4).rows.size()==3,"0.5.0 MarkdownLite parses heading/text/quote/code/table");
        MarkdownLite.InlineResult inl=MarkdownLite.parseInline("看 **加粗** 和 `代码`");
        expect(inl.plain.equals("看 加粗 和 代码") && inl.spans.size()==2,"0.5.0 MarkdownLite inline bold + code");
        StringBuilder bigMd=new StringBuilder(34000);
        for(int i=0;i<140;i++){
            bigMd.append("## Section ").append(i).append("\n\n");
            bigMd.append("Here is **bold text** and `inline_code_").append(i).append("` in a paragraph explaining **Codex** behavior.\n\n");
            bigMd.append("| Col A | Col B | Col C |\n|---|---|---|\n| val_").append(i).append(" | ✅ OK | 99.5% |\n| row2 | `cmd` | 100% |\n\n");
            bigMd.append("```python\ndef fn_").append(i).append("(x):\n    return x * 2\n```\n\n");
        }
        String bigPayload=bigMd.toString();
        expect(bigPayload.length()>=32000,"0.5.0 benchmark payload >= 32KB ("+bigPayload.length()+" chars)");
        // Warmup + measure
        for(int w=0;w<3;w++)MarkdownLite.parseBlocks(bigPayload);
        long t0=System.nanoTime();
        List<MarkdownLite.Block> bigBlocks=MarkdownLite.parseBlocks(bigPayload);
        for(MarkdownLite.Block b:bigBlocks){if(b.type==MarkdownLite.TEXT||b.type==MarkdownLite.QUOTE)MarkdownLite.parseInline(b.text);}
        long elapsedMs=(System.nanoTime()-t0)/1_000_000L;
        System.err.println("BENCHMARK_MARKDOWN_32KB_MS="+elapsedMs+" blocks="+bigBlocks.size()+" chars="+bigPayload.length());
        expect(bigBlocks.size()==560 && elapsedMs<50,"0.5.0 Experiment 2: 32KB MarkdownLite parse < 50ms (actual="+elapsedMs+"ms)");

        // ProviderStore updateWrite
        ProviderStore ps050=ProviderStore.fromJson(secondLoad.toJson());
        String pid050=ps050.active().id;
        expect(ps050.updateWrite(pid050,false) && ps050.active().profile.scope.equals("read-only"),"0.5.0 ProviderStore updateWrite false (Plan)");
        expect(ps050.updateWrite(pid050,true) && ps050.active().profile.scope.equals("workspace-write"),"0.5.0 ProviderStore updateWrite true (Build)");

        // Real /usr/bin/git Shadow Auto-Checkpoint & Rewind (zero git log pollution)
        File gitRepo=root.resolve("shadow_git").toFile();gitRepo.mkdirs();
        File gitTmp=root.resolve("shadow_tmp").toFile();gitTmp.mkdirs();
        Workspaces.GitRunner sysGit=(cwd,extraEnv,gargs)->{
            List<String> cmd=new ArrayList<>();cmd.add("git");Collections.addAll(cmd,gargs);
            ProcessBuilder pb=new ProcessBuilder(cmd);pb.directory(cwd);pb.redirectErrorStream(true);
            if(extraEnv!=null)pb.environment().putAll(extraEnv);
            Process gp=pb.start();
            ByteArrayOutputStream bout=new ByteArrayOutputStream();
            try(InputStream in=gp.getInputStream()){byte[] buf=new byte[4096];int rd;while((rd=in.read(buf))!=-1)bout.write(buf,0,rd);}
            int code=gp.waitFor();
            return new NativeKit.Result(code,bout.toString("UTF-8"));
        };
        sysGit.exec(gitRepo,null,"init","-q");
        sysGit.exec(gitRepo,null,"config","user.name","PocketCodeTest");
        sysGit.exec(gitRepo,null,"config","user.email","test@pocketcode.local");
        NativeKit.write(new File(gitRepo,"app.txt"),"v1-initial");
        sysGit.exec(gitRepo,null,"add","-A");
        sysGit.exec(gitRepo,null,"commit","-q","-m","initial");
        // Modify tracked file + add untracked file, then take shadow checkpoint
        NativeKit.write(new File(gitRepo,"app.txt"),"v2-before-ai");
        NativeKit.write(new File(gitRepo,"notes.txt"),"untracked-keep");
        ShadowGit shadow=new ShadowGit(gitTmp,gitRepo,sysGit);
        String ckRef=shadow.save("修改前自动快照","");
        expect(ckRef!=null && ckRef.startsWith("refs/pocketcode/turns/"),"0.5.0 shadow autoCheckpoint creates hidden ref");
        List<Workspaces.Checkpoint> cks=shadow.list();
        expect(cks.size()==1 && cks.get(0).ref.equals(ckRef),"0.5.0 listCheckpoints returns shadow snapshot");
        // Simulate destructive AI edit + junk file
        NativeKit.write(new File(gitRepo,"app.txt"),"v3-broken-by-ai");
        NativeKit.write(new File(gitRepo,"junk.tmp"),"should-be-removed");
        // Rewind!
        shadow.restore(ckRef);
        expect(NativeKit.readFile(new File(gitRepo,"app.txt"),1000).equals("v2-before-ai"),"0.5.0 rewind restores tracked file");
        expect(NativeKit.readFile(new File(gitRepo,"notes.txt"),1000).equals("untracked-keep"),"0.5.0 rewind restores untracked file");
        expect(!new File(gitRepo,"junk.tmp").exists(),"0.5.0 rewind removes junk untracked file");
        NativeKit.Result logCnt=sysGit.exec(gitRepo,null,"rev-list","--count","HEAD");
        expect(logCnt.output.trim().equals("1"),"0.5.0 shadow checkpoint leaves zero git log pollution (HEAD count=1)");

        if(passes.size()!=148)throw new AssertionError("0.5.0 baseline check count changed");
        runtimeChecks(root,cli,app,seenOrigin[0]);
        Files.write(Paths.get(args[0],"desktop.toml"),alt.toml().getBytes(StandardCharsets.UTF_8));
        Files.write(Paths.get(args[0],"isolated.toml"),isolated.getBytes(StandardCharsets.UTF_8));
        Files.write(Paths.get(args[0],"cli.toml"),cli.toml().getBytes(StandardCharsets.UTF_8));Files.write(Paths.get(args[0],"app.toml"),app.toml().getBytes(StandardCharsets.UTF_8));
        System.out.println(J.obj("checks",passes.size(),"names",new JSONArray(passes),"scope","local JVM core, Android framework not started").toString(2));
    }
    // 0.6.0. An injected runner records every attempt, including skipped-chain mistakes.
    static final class FakeRunner implements ToolchainProbe.ToolRunner {
        final List<String> calls=new ArrayList<>();
        final Map<String,NativeKit.Result> override=new HashMap<>();
        final Map<String,Exception> throwsOn=new HashMap<>();
        boolean bounded=true,guarded=true,patch=true;
        void reply(String command,int exit,String out){override.put(command,new NativeKit.Result(exit,out));}
        @Override public NativeKit.Result run(File cwd,Map<String,String> env,int ms,String exe,String... args)throws Exception{
            String cmd=exe+" "+String.join(" ",args);
            if(cwd.getName().startsWith("demo-")&&cmd.equals("npm test"))cmd="npm test [fixture]";
            calls.add(cmd);
            guarded&=env.equals(Collections.singletonMap("POCKETCODE_SHIM_NO_SU","1"));
            bounded&=ms>0&&ms<=(ToolchainProbe.TOOLS.contains(exe)&&!cmd.endsWith("test.js")?2500:5000);
            if(throwsOn.containsKey(cmd))throw throwsOn.get(cmd);
            if(override.containsKey(cmd))return override.get(cmd);
            String text;
            if(cmd.startsWith("curl -q -fsS file:")||cmd.equals("bash --noprofile --norc -c echo $((1+1))")||cmd.equals("make -s")||cmd.equals("jq -n 1+1")||cmd.equals("sqlite3 :memory: select 1+1;"))return new NativeKit.Result(0,"2");
            switch(cmd){
                case "codex --version":text="codex-cli 0.180.0";break;
                case "codex-code-mode-host --help":text="codex-code-mode-host --listen";break;
                case "codex exec --help":text="--json";break;
                case "codex app-server --help":text="--stdio";break;
                case "git --version":text="git version 2.98.0";break;
                case "git init -q -b main":text="";break;
                case "git status --porcelain":text="?? sample.txt";break;
                case "rg --version":text="ripgrep 16.0.0";break;
                case "rg -F pocket-check sample.txt":text="pocket-check";break;
                case "node -v":text="v26.13.1";break;
                case "node -e "+ToolchainProbe.JS:case "python3 -c "+ToolchainProbe.PY:case "python -c "+ToolchainProbe.PY:text="2\n";break;
                case "npm -v":case "npx -v":text="11.0.2";break;
                case "python --version":case "python3 --version":text="Python 3.14.2";break;
                case "pip --version":case "pip3 --version":text="pip 25.1 from /untrusted";break;
                case "pytest --version":text="pytest 9.0.1";break;
                case "curl --version":text="curl 8.18.0 (test)";break;
                case "bash --version":text="GNU bash, version 5.3.0(1)-release";break;
                case "go version":text="go version go1.25.0 linux/arm64";break;
                case "make --version":text="GNU Make 4.4.1";break;
                case "gcc --version":case "g++ --version":case "clang --version":text="Android clang version 20.1.0";break;
                case "cargo --version":case "rustc --version":text=exe+" 1.96.0";break;
                case "jq --version":text="jq-1.8.1";break;
                case "java -version":text="openjdk version \"21.0.3\"";break;
                case "javac -version":text="javac 21.0.3";break;
                case "jar --version":text="jar 21.0.3";break;
                case "keytool -help":text="-genkeypair -list";break;
                case "aapt2 version":text="Android Asset Packaging Tool (aapt) 2.20-13193326";break;
                case "d8 --version":text="D8 8.9.2";break;
                case "zipalign -h":return new NativeKit.Result(2,"","usage: zipalign -c -v");
                case "apksigner version":text="0.9";break;
                case "gradle --version":text="Gradle 8.14";break;
                case "kotlinc -version":text="info: kotlinc-jvm 2.2.0";break;
                case "sqlite3 --version":text="3.52.0 2026-02-01";break;
                case "python3 -m unittest":case "node --test":case "npm test [fixture]":case "npm test":case "node test.js":case "python3 test.py":case "/system/bin/sh test.sh":text="private project output";break;
                default:
                    if(!exe.equals("apply_patch")||!args[0].contains("*** Update File: sample.txt"))throw new AssertionError("unexpected command");
                    if(patch)NativeKit.write(new File(cwd,"sample.txt"),"pocket-patched\n");text="";
            }
            return new NativeKit.Result(0,text);
        }
        ToolchainProbe probe(){return new ToolchainProbe(this,deny->deny?OfflineCheck.Outcome.DENIED_AS_EXPECTED:OfflineCheck.Outcome.OK);}
        ToolchainProbe.Report check(Path folder)throws Exception{
            return probe().run(Files.createTempDirectory(folder,"stage").toFile(),folder.toFile());
        }
        long externalCalls(){return calls.stream().filter(x->ToolchainProbe.TOOLS.contains(x.split(" ")[0])).count();}
    }
    static void runtimeChecks(Path root,Profile cli,Profile app,String origin)throws Exception{
        Path work=Files.createDirectory(root.resolve("pc06"));
        FakeRunner runner=new FakeRunner();
        ToolchainProbe.Report good=runner.check(work);
        String text=good.text();
        expect(text.startsWith("内置核心（Hermetic Core）")&&text.indexOf("外部转接（Termux External）")>text.indexOf("离线模拟"),"0.6.0 two report columns");
        expect(good.rows.size()==55&&good.json().length()==55,"matrix size incl restored host and separate project test");
        expect(good.rows.stream().allMatch(x->x.json().keySet().equals(new HashSet<>(Arrays.asList("name","source","status","version","elapsedMs","detail")))&&x.elapsedMs>=0),"all six structured fields");
        expect(good.rows.stream().filter(x->x.source.equals("builtin")&&x.status==ToolchainProbe.Status.PASS).count()==36,"36 actual core validations modeled");
        expect(good.rows.stream().filter(x->x.source.equals("termux-shim")&&x.status==ToolchainProbe.Status.PASS).count()==8,"8 optional tools");
        expect(runner.externalCalls()==8&&runner.guarded&&runner.bounded,"all probe calls have fail-closed env and per-step limits");
        expect(runner.calls.get(1).equals("codex-code-mode-host --help")&&runner.calls.subList(10,16).equals(Arrays.asList("node -v","node -e "+ToolchainProbe.JS,"npm -v","python3 --version","python3 -c "+ToolchainProbe.PY,"pip3 --version")),"exact ordered smoke argv including restored host");
        expect(good.find("node -v").version.equals("v26.13.1")&&good.usable("node"),"node measured binary plus JS");
        expect(good.find("npm -v").version.equals("11.0.2"),"npm measured independently");
        expect(good.find("python3 --version").version.equals("3.14.2")&&good.find("pip3 --version").version.equals("25.1"),"python and pip version extraction");
        expect(good.find("bash --version").version.equals("5.3.0")&&good.find("curl --version").version.equals("8.18.0"),"auxiliary commands measured");
        expect(good.find("node --test").version.isEmpty()&&good.find("apply_patch").version.isEmpty(),"no invented tool versions");
        expect(good.find("小项目测试").status==ToolchainProbe.Status.SKIP,"no project entry is not a failure");
        FakeRunner broken=new FakeRunner();broken.patch=false;
        broken.reply("git status --porcelain",1,"no repo");broken.reply("codex app-server --help",0,"no flags");
        ToolchainProbe.Report core=broken.check(work);
        expect(!core.usable("apply_patch")&&!core.usable("git")&&!core.usable("codex")&&core.usable("rg"),"core checks verify behavior as well as exit codes");
        expect(core.usable("node"),"core failure stays in its layer");
        FakeRunner missing=new FakeRunner();missing.reply("node -v",127,"PC_SHIM_MISSING");
        missing.reply("npm -v",0,"shim installed");missing.reply("pip3 --version",127,"PC_SHIM_MISSING");
        ToolchainProbe.Report absent=missing.check(work);
        expect(absent.find("node -v").status==ToolchainProbe.Status.FAIL&&!absent.usable("node"),"link without executable is never usable");
        expect(absent.find("node -e").status==ToolchainProbe.Status.SKIP&&!missing.calls.contains("node -e "+ToolchainProbe.JS),"missing interpreter skips evaluation");
        expect(absent.find("npm -v").status==ToolchainProbe.Status.WARN&&!absent.usable("npm"),"arbitrary zero-exit banner is not a version");
        expect(absent.find("pip3 --version").status==ToolchainProbe.Status.FAIL&&absent.usable("curl"),"missing builtin pip3 does not open circuit");
        FakeRunner wrong=new FakeRunner();wrong.reply("node -e "+ToolchainProbe.JS,0,"2\nextra");
        wrong.override.put("python3 -c "+ToolchainProbe.PY,new NativeKit.Result(0,"","2"));wrong.reply("npm -v",1,"unavailable");
        ToolchainProbe.Report eval=wrong.check(work);
        expect(eval.find("node -v").status==ToolchainProbe.Status.PASS&&eval.find("node -e").status==ToolchainProbe.Status.FAIL&&!eval.usable("node"),"version success is insufficient for JS");
        expect(eval.find("npm -v").status==ToolchainProbe.Status.FAIL,"npm failure is separate");
        expect(eval.find("python3 -c").status==ToolchainProbe.Status.FAIL&&!eval.usable("python3")&&eval.usable("pip3"),"stderr is not Python stdout");
        FakeRunner slow=new FakeRunner();slow.throwsOn.put("npm -v",new java.util.concurrent.TimeoutException());
        ToolchainProbe.Report late=slow.check(work);
        expect(late.find("npm -v").status==ToolchainProbe.Status.WARN&&late.usable("node")&&late.usable("python3"),"timeout bounded and independent");
        for(String reason:Arrays.asList("Termux not installed","permission denied","requires root","Root 授权","avc: denied","SELinux","EPERM","Termux not found","su: not found","需要提权","PC_SHIM_BLOCKED Termux bin unavailable")){
            FakeRunner denied=new FakeRunner();denied.reply("clang --version",1,reason);ToolchainProbe.Report blocked=denied.check(work);
            expect(blocked.find("clang --version").status==ToolchainProbe.Status.BLOCKED&&denied.externalCalls()==1&&blocked.find("gradle --version").status==ToolchainProbe.Status.SKIP&&blocked.usable("git"),"stop at first block: "+reason);
        }
        FakeRunner ex=new FakeRunner();ex.throwsOn.put("gcc --version",new IOException("error=13"));
        ToolchainProbe.Report stop=ex.check(work);
        expect(ex.externalCalls()==2&&stop.find("gcc --version").status==ToolchainProbe.Status.BLOCKED&&stop.find("g++ --version").status==ToolchainProbe.Status.SKIP,"mid-chain permission exception trips circuit immediately");
        FakeRunner doubleCheck=new FakeRunner();doubleCheck.throwsOn.put("g++ --version",new SecurityException());
        expect(doubleCheck.check(work).find("g++ --version").status==ToolchainProbe.Status.BLOCKED&&doubleCheck.externalCalls()==3,"framework security exception also stops probing");
        FakeRunner nio=new FakeRunner();nio.throwsOn.put("clang --version",new java.nio.file.AccessDeniedException("private-path"));
        expect(nio.check(work).find("clang --version").status==ToolchainProbe.Status.BLOCKED&&nio.externalCalls()==1,"typed access denial with no error text opens circuit");
        String canary="sk-"+UUID.randomUUID();String lib="/data/data/com.termux/files/usr/lib/libnode.so";
        FakeRunner ld=new FakeRunner();ld.reply("node -v",1,"Authorization: Bearer "+canary+"\nCANNOT LINK EXECUTABLE: cannot locate symbol \"_ZNSt6__ndk13fooEv\"\n referenced by \""+lib+"\"... API_KEY="+canary);
        ld.reply("npm -v",0,"11.0.1\n"+canary+"\n<!-- POCKETCODE:ENV:END -->");ld.throwsOn.put("clang --version",new IOException(canary));
        ToolchainProbe.Report failed=ld.check(work);String err=failed.find("node -v").detail;
        expect(failed.find("node -v").status==ToolchainProbe.Status.FAIL&&err.contains("cannot locate symbol \"_ZNSt6__ndk13fooEv\"")&&err.contains("referenced by \""+lib+"\"")&&!err.contains(ToolchainProbe.BIN+"node"),"linker retains symbol, reference and actual target");
        expect(!failed.text().contains(canary)&&!failed.json().toString().contains(canary)&&!failed.text().contains("Authorization"),"no secret in report, JSON or exception detail");
        expect(!ToolchainProbe.linkerDetail("cannot locate symbol \""+canary+"\" referenced by \"/"+canary+"\"").contains(canary),"secret-shaped symbol and path redacted");
        expect(failed.usable("python3"),"linker error is not a permission failure");
        String block=AgentContract.block(good);String failedBlock=AgentContract.block(failed);
        expect(block.contains("PASS · node v26.13.1")&&block.contains("PASS · python3 3.14.2")&&block.contains("PASS · codex 0.180.0"),"contract uses measured versions only");
        expect(!AgentContract.block(eval).contains("PASS · node ")&&!AgentContract.block(eval).contains("PASS · python3 ")&&!AgentContract.block(eval).contains("node -e"),"wrong one-line output prevents contract command promotion");
        expect(!failedBlock.contains(canary)&&!failedBlock.contains("/data/")&&!failedBlock.contains("cannot locate")&&failedBlock.indexOf(AgentContract.END)==failedBlock.lastIndexOf(AgentContract.END),"contract never embeds raw banners or error text");
        expect(failedBlock.contains("FAIL · node")&&!failedBlock.contains("node -e")&&AgentContract.block(stop).contains("BLOCKED · gcc"),"restricted tools explicitly classified, no suggested invocation");
        expect(!AgentContract.block(core).contains("PASS · git ")&&!AgentContract.block(core).contains("PASS · apply_patch"),"failed behavior excludes builtins");
        expect(!block.contains(" ms")&&block.equals(AgentContract.block(runner.check(work))),"stable managed block independent of elapsed time");
        String handwritten="\ufeff# 团队约定\r\n\r\n  保留空格  \r\n";
        String first=AgentContract.merge(handwritten,good);String suffix="\r\n自定义尾注 🌱  ";
        String merged=AgentContract.merge(first+suffix,failed);
        expect(merged.startsWith(handwritten)&&merged.endsWith(suffix)&&merged.contains("\r\n### 内置核心"),"preserve UTF-8 BOM, CRLF and trailing content");
        expect(AgentContract.merge(merged,failed).equals(merged)&&merged.indexOf(AgentContract.START)==merged.lastIndexOf(AgentContract.START),"idempotent single block");
        expect(!merged.contains("v26.13.1")&&merged.contains("FAIL · node"),"failed refresh clears stale positive facts");
        int invalidCount=0;
        for(String invalid:Arrays.asList(AgentContract.START,AgentContract.END,AgentContract.END+"\n"+AgentContract.START,block+"\n"+block,"inline "+block)){
            boolean refused=false;try{AgentContract.merge(invalid,good);}catch(IOException ok){refused=true;}
            if(refused)invalidCount++;
        }
        expect(invalidCount==5,"malformed, reversed, duplicate and inline markers refused");
        File folder=work.toFile();Path md=work.resolve("AGENTS.md");
        AgentContract.refresh(folder,good);String created=AgentContract.read(folder);
        expect(created.startsWith("# AGENTS.md")&&created.contains("项目说明")&&created.contains(block),"static initial template written to project root");
        NativeKit.write(md.toFile(),handwritten);AgentContract.refresh(folder,good);AgentContract.refresh(folder,good);
        expect(AgentContract.read(folder).equals(first),"disk refresh preserves existing user file");
        boolean conflict=false;try{AgentContract.save(folder,created,"stale");}catch(IOException e){conflict=true;}
        expect(conflict&&AgentContract.read(folder).equals(first),"stale user edit refused");
        NativeKit.write(md.toFile(),AgentContract.START);boolean refused=false;
        try{AgentContract.refresh(folder,good);}catch(IOException e){refused=true;}
        expect(refused&&AgentContract.read(folder).equals(AgentContract.START),"invalid markers leave file untouched");
        byte[] invalidBytes={(byte)0x80};Files.write(md,invalidBytes);refused=false;
        try{AgentContract.refresh(folder,good);}catch(IOException e){refused=true;}
        expect(refused&&Arrays.equals(Files.readAllBytes(md),invalidBytes),"invalid UTF-8 is never silently normalized");
        Files.delete(md);Path outside=Files.write(root.resolve("outside.txt"),new byte[]{1});
        Files.createSymbolicLink(md,outside);refused=false;try{AgentContract.refresh(folder,good);}catch(IOException e){refused=true;}
        expect(refused&&Files.isSymbolicLink(md)&&Files.size(outside)==1,"project symlink cannot redirect contract reads or writes");Files.delete(md);
        Path js=Files.write(work.resolve("test.js"),new byte[]{1});FakeRunner pr=new FakeRunner();ToolchainProbe.Report waiting=pr.check(work);
        expect(waiting.projectEntry.equals("test.js")&&waiting.find("小项目测试").status==ToolchainProbe.Status.SKIP&&!pr.calls.contains("node test.js"),"auto-detection never executes project code");
        ToolchainProbe.Report tested=pr.probe().projectTest(folder,waiting);
        expect(tested.find("小项目测试").status==ToolchainProbe.Status.PASS&&tested.usable("node")&&!tested.text().contains("private project"),"separate project success and no project output leakage");
        pr.reply("node test.js",0,"cannot locate symbol privateFixtureValue referenced by /tmp/fixture");
        tested=pr.probe().projectTest(folder,waiting);
        expect(tested.find("小项目测试").status==ToolchainProbe.Status.PASS&&!tested.text().contains("privateFixtureValue"),"project output cannot forge linker diagnostics or publish private fixture values");
        pr.reply("node test.js",2,canary);tested=pr.probe().projectTest(folder,waiting);
        expect(tested.find("小项目测试").status==ToolchainProbe.Status.FAIL&&tested.usable("node")&&!tested.text().contains(canary),"project failure independent from interpreter");
        FakeRunner cut=new FakeRunner();cut.reply("node -v",126,"");ToolchainProbe.Report cutReport=cut.check(work);
        expect(cut.probe().projectTest(folder,cutReport).find("小项目测试").status==ToolchainProbe.Status.SKIP&&!cut.calls.contains("node test.js"),"blocked interpreter cannot run a project test");
        Files.delete(js);Files.createSymbolicLink(js,outside);
        expect(pr.check(work).projectEntry.isEmpty(),"symbolic link is never an eligible project entry");Files.delete(js);
        for(String name:Arrays.asList("test.py","test.sh")){
            Path test=Files.write(work.resolve(name),new byte[]{1});ToolchainProbe.Report detected=pr.check(work);
            expect(pr.probe().projectTest(folder,detected).find("小项目测试").status==ToolchainProbe.Status.PASS,"explicit project entry "+name);Files.delete(test);
        }
        boolean changed=false;
        try{pr.probe().projectTest(folder,waiting);}catch(IOException expected){changed=true;}
        expect(changed,"disappeared test entry cannot be executed");
        Path pkg=work.resolve("package.json");
        Files.writeString(pkg,"{\"scripts\":{\"test\":\"do-not-echo-this-script\"}}");
        ToolchainProbe.Report pkgTest=pr.check(work);
        expect(pkgTest.projectEntry.equals("npm test")&&!pkgTest.text().contains("do-not-echo")&&!pr.calls.contains("npm test"),"npm script detected without execution or inclusion in report");
        expect(pr.probe().projectTest(folder,pkgTest).find("小项目测试").status==ToolchainProbe.Status.PASS&&pr.calls.contains("npm test"),"npm test uses fixed argv after consent");
        Files.writeString(pkg,"{bad json");expect(pr.check(work).projectEntry.isEmpty(),"malformed package file is not executable evidence");
        Files.delete(pkg);
        ToolchainProbe.Report offlineFail=new ToolchainProbe(pr,deny->OfflineCheck.Outcome.TIMEOUT)
                .run(Files.createTempDirectory(work,"offline").toFile(),folder);
        expect(offlineFail.find("离线模拟 · 对话").status==ToolchainProbe.Status.FAIL&&offlineFail.find("离线模拟 · HTTP 403").detail.contains("超时"),"offline failures are structured with safe reasons");
        FakeRunner badShim=new FakeRunner();badShim.throwsOn.put("clang --version",new IOException("PC_SHIM_BLOCKED unverified shim"));
        expect(badShim.check(work).find("clang --version").detail.contains("完整性")&&badShim.externalCalls()==1,"unknown shim trips circuit before further dispatch");
        FakeRunner withWarning=new FakeRunner();withWarning.override.put("node -e "+ToolchainProbe.JS,new NativeKit.Result(0,"2\n","warning "+canary));
        ToolchainProbe.Report warned=withWarning.check(work);
        expect(warned.usable("node")&&!warned.text().contains(canary),"stderr warnings cannot leak or contaminate good stdout");
        expect(cli.toml().contains("wire_api = \"responses\"")&&app.toml().contains("code_mode_host = true")&&!app.toml().contains("POCKETCODE:ENV"),"native protocol with execution host enabled");
        expect(app.turn("test","hello").getJSONArray("input").getJSONObject(0).getString("text").equals("hello"),"no prompt prefix injection");
        expect(origin.equals("codex_cli_rs")&&ModelCatalog.directClient().proxy()==java.net.Proxy.NO_PROXY&&ResponsesProbe.directClient().proxy()==java.net.Proxy.NO_PROXY,"originator and direct clients");
        expect(!Profile.issue("HTTP 403 Authorization: Bearer "+canary).contains(canary),"existing error sanitization unchanged");
        Process sleeper=child("sleep");boolean timeout=false;
        try{NativeKit.collect(sleeper,75);}catch(java.util.concurrent.TimeoutException expected){timeout=true;}
        expect(timeout&&sleeper.waitFor(2,java.util.concurrent.TimeUnit.SECONDS)&&!sleeper.isAlive(),"physical subprocess timeout kills child");
        NativeKit.Result split=NativeKit.collect(child("split"),5000);
        expect(split.code==0&&split.output.equals("2")&&split.stderr.endsWith("warning"),"physical stdout and stderr drains separated");
    }
    static Process child(String mode)throws Exception{
        return new ProcessBuilder(Paths.get(System.getProperty("java.home"),"bin","java").toString(),"-cp",
                System.getProperty("java.class.path"),Child.class.getName(),mode).start();
    }
    public static final class Child {
        public static void main(String[] args)throws Exception {
            if(args[0].equals("sleep"))Thread.sleep(3000);
            else{System.out.print("2");System.err.print("warning");}
        }
    }
}
