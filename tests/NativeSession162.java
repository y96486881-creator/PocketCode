package dev.spike.codex;

import com.sun.net.httpserver.HttpServer;

import org.json.*;

import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Real bundled app-server, one thread, two turns. Capture only comparisons, never raw requests. */
public final class NativeSession162 {
    static final List<JSONObject> bodies = Collections.synchronizedList(new ArrayList<>());
    static final List<String> names = new ArrayList<>();

    static void check(boolean flag, String name) {
        if (!flag) throw new AssertionError(name);
        names.add(name);
    }

    static void run(File base, File dl, File runtime, HttpServer endpoint) throws Exception {
        NativeKit app =
                new NativeKit(
                        new File(base, "files"),
                        new File(base, "cache"),
                        new File(runtime, "arm64-v8a"),
                        name ->
                                new FileInputStream(
                                        new File(
                                                runtime,
                                                name.equals("cert.pem") ? "cacerts.pem" : name)));
        ProviderStore store = new ProviderStore();
        Profile cfg =
                new Profile(
                        "https://" + WorkspaceFiles.HOST + "/v1",
                        "gpt-5.4",
                        "low",
                        true,
                        true,
                        false);
        ProviderStore.Entry a = store.upsert(null, "前缀验证", cfg, true);
        File root = WorkspaceBinding.bind(store, a, dl, true);
        NativeKit kit = new NativeKit(app, a.scope, root, false);
        check(kit.shared(), "public root in use");
        kit.prepare();
        File project = kit.project("公共项目"), session = kit.profile(a.scope);
        Workspaces work = new Workspaces(kit);
        work.init(project);
        AgentContract.sync(kit,project,cfg,false);
        String local = "http://127.0.0.1:" + endpoint.getAddress().getPort() + "/v1";
        String config = cfg.toml().replace(cfg.base, local);
        check(config.contains(local) && !config.contains("https://"), "offline endpoint only");
        NativeKit.write(new File(session, "config.toml"), config);
        boolean attach = Boolean.getBoolean("map100");
        if (attach) NativeKit.write(new File(project, "item.py"), "def markerA(): pass");
        String prior = AgentContract.read(project);
        String resumeId;
        try (NativeRpc peer =
                new NativeRpc(kit, project, session, OfflineCheck.DUMMY, ToolchainProbe.SAFE)) {
            JSONObject started = peer.call("thread/start", cfg.attachment(project, ""));
            String id = J.s(J.object(started, "thread"), "id");
            resumeId=id;
            for (int i = 0; i < 2; i++) {
                AgentContract.sync(kit,project,cfg,false);
                work.autoCheckpoint(project, "回合前");
                if (attach && i == 1)
                    NativeKit.write(new File(project, "item.py"), "def markerB(): pass");
                String text =
                        ContextInput.expand(
                                "cache verification " + i + (attach ? " @map" : ""), work, project);
                peer.call("turn/start", cfg.turn(id, text));
                boolean done = false;
                for (int j = 0; j < 80 && !done; j++) {
                    Thread.sleep(75);
                    JSONObject thread =
                            J.object(
                                    peer.call(
                                            "thread/read",
                                            J.obj("threadId", id, "includeTurns", true)),
                                    "thread");
                    done =
                            "completed"
                                    .equals(
                                            J.s(
                                                    J.array(thread, "turns").optJSONObject(i),
                                                    "status"));
                }
                check(done, "completed native round " + (i + 1));
                work.autoCheckpoint(project, "回合后");
            }
        }
        File isolated=SessionHome.open(kit,a.scope,"a".repeat(32),resumeId);
        check(!isolated.equals(session)&&!new File(isolated,"config.toml").exists(),"no shared config or token");
        NativeKit.write(new File(isolated,"config.toml"),config);
        try(NativeRpc peer=new NativeRpc(kit,project,isolated,OfflineCheck.DUMMY,ToolchainProbe.SAFE)){
            JSONObject resumed=peer.call("thread/resume",cfg.attachment(project,resumeId));
            check(resumeId.equals(J.s(J.object(resumed,"thread"),"id")),"same thread in isolated home");
            JSONObject actual=peer.call("thread/read",J.obj("threadId",resumeId,"includeTurns",true));
            check(J.array(J.object(actual,"thread"),"turns").length()==2,"both native turns preserved");
        }
        check(
                prior.equals(AgentContract.read(project)),
                "public contract unchanged across both turns");
        check(bodies.size() == 2, "two Responses requests, no retries");
        JSONObject first = bodies.get(0), second = bodies.get(1);
        String key = first.optString("prompt_cache_key");
        check(
                !key.isEmpty() && key.equals(second.optString("prompt_cache_key")),
                "nonempty prompt_cache_key identical");
        check(
                first.optString("instructions").equals(second.optString("instructions")),
                "top-level instructions identical");
        check(
                first.getJSONArray("tools").similar(second.getJSONArray("tools")),
                "tool definitions identical");
        JSONArray tools=first.getJSONArray("tools");
        boolean questions=false;
        for(int k=0;k<tools.length();k++) {
            JSONObject group=tools.getJSONObject(k);
            if (!"message_user".equals(group.optString("name")))continue;
            JSONArray functions=group.getJSONArray("tools");
            for (int n=0;n<functions.length();n++)
                if ("request_user_input".equals(functions.getJSONObject(n).optString("name")))questions=true;
        }
        check(questions,"request_user_input exposed in real Responses tools");
        JSONArray inputs = first.getJSONArray("input"), expanded = second.getJSONArray("input");
        check(inputs.toString().contains("request_user_input") || first.optString("instructions").contains("request_user_input"),
                "grouped user question guidance in request");
        int shared = 0;
        for (int i = 0; i < inputs.length() && i < expanded.length(); i++) {
            if (!inputs.getJSONObject(i).similar(expanded.getJSONObject(i))) break;
            shared++;
        }
        check(
                shared == inputs.length() && expanded.length() > inputs.length(),
                "entire first input is the prefix of second input");
        for (int i = 0; i < 2; i++) {
            String input = bodies.get(i).getJSONArray("input").toString();
            check(
                    input.indexOf("noexec") >= 0
                            && input.indexOf(AgentContract.SHARED_NOTE)
                                    == input.lastIndexOf(AgentContract.SHARED_NOTE)
                            && input.contains(AgentContract.SHARED_NOTE),
                    "single stable noexec paragraph in request " + (i + 1));
            check(
                    input.contains("cache verification " + i)
                            && !input.contains(OfflineCheck.DUMMY),
                    "user input present without credentials " + (i + 1));
        }
        if (attach) {
            check(
                    inputs.toString().contains("markerA") && !inputs.toString().contains("markerB"),
                    "first map in user input");
            check(
                    expanded.getJSONObject(expanded.length() - 1).toString().contains("markerB"),
                    "changed map in next user input");
            check(
                    !first.optString("instructions").contains("markerA")
                            && !second.optString("instructions").contains("markerB"),
                    "map absent in instructions");
        }
        // Both app-servers are waiting on their own RPC before either receives an answer.
        try (Lane a1=new Lane(kit,cfg,config,"left"); Lane b1=new Lane(kit,cfg,config,"right")) {
            a1.awaitQuestion();
            b1.awaitQuestion();
            check(!a1.state.thread.equals(b1.state.thread),"simultaneous native conversations");
            b1.answer("right");
            a1.answer("left");
            check(bodies.size()==6,"two parallel exchanges without duplicate submissions");
            String right=bodies.get(4).getJSONArray("input").toString();
            String left=bodies.get(5).getJSONArray("input").toString();
            check(right.contains("reply-right") && !right.contains("reply-left"),"right reply routed alone");
            check(left.contains("reply-left") && !left.contains("reply-right"),"left reply routed alone");
        }
        System.out.println(
                J.obj(
                                "checks",
                                names.size(),
                                "names",
                                new JSONArray(names),
                                "inputItems",
                                inputs.length(),
                                "identicalPrefixItems",
                                shared,
                                "secondItems",
                                expanded.length(),
                                "providerTraffic",
                                false)
                        .toString(2));
    }

    static String ask() {
        JSONObject q=J.obj("header","Test","id","choice","question","Which option?",
                "options",J.arr(J.obj("label","One","description","First"),J.obj("label","Two","description","Second")));
        JSONObject item=J.obj("type","function_call","namespace","message_user","name","request_user_input",
                "id","fc_question","call_id","call_question","status","completed","arguments",J.obj("questions",J.arr(q)).toString());
        JSONObject response=J.obj("id","resp_question","object","response","model","gpt-5.4",
                "output",J.arr(item),"status","completed","usage",J.obj("input_tokens",40,"output_tokens",12,"total_tokens",52));
        return OfflineCheck.Fixture.event(0,"response.created",J.obj("response",J.obj("id","resp_question","status","in_progress")))
                +OfflineCheck.Fixture.event(1,"response.output_item.added",J.obj("output_index",0,"item",item))
                +OfflineCheck.Fixture.event(2,"response.output_item.done",J.obj("output_index",0,"item",item))
                +OfflineCheck.Fixture.event(3,"response.completed",J.obj("response",response));
    }

    static final class Lane implements AutoCloseable {
        final Process child;
        final BufferedReader in;
        final PrintWriter out;
        final SessionState state=new SessionState();
        final String name;
        final java.util.concurrent.ScheduledExecutorService timer=java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
        Lane(NativeKit kit,Profile cfg,String config,String name)throws Exception {
            this.name=name;
            File dir=kit.project(name), home=kit.profile(UUID.randomUUID().toString().replace("-",""));
            NativeKit.write(new File(home,"config.toml"),config);
            child=kit.start("codex",cfg.command("",Collections.emptyList()),dir,home,OfflineCheck.DUMMY,false,ToolchainProbe.SAFE);
            timer.schedule(()->child.destroyForcibly(),40,java.util.concurrent.TimeUnit.SECONDS);
            in=new BufferedReader(new InputStreamReader(child.getInputStream(),StandardCharsets.UTF_8));
            out=new PrintWriter(new OutputStreamWriter(child.getOutputStream(),StandardCharsets.UTF_8),true);
            Thread drain=new Thread(()->{
                try(InputStream err=child.getErrorStream()){while(err.read()!=-1){}}
                catch(IOException closed){}
            });
            drain.setDaemon(true);
            drain.start();
            try {
                out.println(J.obj("id",1,"method","initialize","params",NativeRpc.identity()));
                waitFor(1);
                out.println(J.obj("method","initialized"));
                out.println(J.obj("id",2,"method","thread/start","params",cfg.attachment(dir,"")));
                state.clear(waitFor(2).getJSONObject("thread").getString("id"));
                state.active=true;
                out.println(J.obj("id",3,"method","turn/start","params",cfg.turn(state.thread,"lane-"+name)));
            }catch(Exception e){close();throw e;}
        }
        JSONObject read()throws Exception{
            String line=NativeRpc.boundedLine(in,16000000);
            if(line==null)throw new EOFException("native lane stopped");
            JSONObject row=new JSONObject(line);
            if(row.has("error"))throw new IOException("fixture RPC failed");
            return row;
        }
        JSONObject waitFor(int id)throws Exception{
            for(;;){
                JSONObject row=read();
                if(!row.has("method") && row.optInt("id")==id)return row.getJSONObject("result");
            }
        }
        void awaitQuestion()throws Exception{
            while(state.pendingQuestion()==null){
                JSONObject row=read(),params=J.object(row,"params");
                String method=J.s(row,"method");
                if(UserQuestion.METHOD.equals(method)){
                    check(state.acceptQuestion(row.get("id"),params),"native request accepted "+name);
                }else if("turn/started".equals(method) || method.isEmpty() && row.optInt("id")==3){
                    state.start(J.object(method.isEmpty()?row.getJSONObject("result"):params,"turn").getString("id"));
                    state.settleQuestions(id->{throw new AssertionError("turn mismatch");});
                }else if("turn/completed".equals(method))throw new AssertionError("missing native question");
            }
        }
        void answer(String marker)throws Exception{
            QuestionFlow flow=new QuestionFlow();
            check(flow.update(state,false,false),"waiting remains visible "+name);
            UserQuestion q=flow.current;
            q.prompts.get(0).extra="reply-"+marker;
            RpcPeer rpc=new RpcPeer(line->{out.println(line);return !out.checkError();},(i,m,p)->{},"lane");
            check(flow.submit(q,state,false,false,(a,skip)->a.sent=rpc.reply(a.id,a.result(skip)),text->false),
                    "original native id answered "+name);
            for(;;){
                JSONObject row=read();
                if("turn/completed".equals(row.optString("method"))){
                    check("completed".equals(row.getJSONObject("params").getJSONObject("turn").getString("status")),
                            "native conversation completed "+name);
                    return;
                }
            }
        }
        public void close(){
            out.close();
            child.destroy();
            try{if(!child.waitFor(2,java.util.concurrent.TimeUnit.SECONDS))child.destroyForcibly().waitFor();}
            catch(InterruptedException e){child.destroyForcibly();Thread.currentThread().interrupt();}
            finally{timer.shutdownNow();}
        }
    }

    public static void main(String[] args) throws Exception {
        File base = Files.createTempDirectory("pc-cache-").toFile();
        File dl =
                Files.createTempDirectory(
                                args.length > 1 ? Paths.get(args[1]) : base.toPath(), "pc-public-")
                        .toFile();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 4);
        server.createContext(
                "/v1/responses",
                x -> {
                    try {
                        bodies.add(
                                new JSONObject(
                                        new String(
                                                NativeKit.read(x.getRequestBody(), 2 * 1024 * 1024),
                                                StandardCharsets.UTF_8)));
                        byte[] content =
                                (bodies.size()==3 || bodies.size()==4 ? ask() : OfflineCheck.Fixture.sse())
                                        .getBytes(StandardCharsets.UTF_8);
                        x.getResponseHeaders().set("Content-Type", "text/event-stream");
                        x.sendResponseHeaders(200, content.length);
                        x.getResponseBody().write(content);
                    } finally {
                        x.close();
                    }
                });
        server.start();
        try {
            run(base, dl, new File(args[0]), server);
        } finally {
            server.stop(0);
            Workspaces.purgeStage(dl);
            Workspaces.purgeStage(base);
        }
    }
}
