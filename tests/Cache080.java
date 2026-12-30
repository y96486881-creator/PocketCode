package dev.spike.codex;

import com.sun.net.httpserver.HttpServer;

import org.json.*;

import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Real bundled app-server, one thread, two turns. Capture only comparisons, never raw requests. */
public final class Cache080 {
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
        try (NativeRpc peer =
                new NativeRpc(kit, project, session, OfflineCheck.DUMMY, ToolchainProbe.SAFE)) {
            JSONObject started = peer.call("thread/start", cfg.attachment(project, ""));
            String id = J.s(J.object(started, "thread"), "id");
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
        JSONArray inputs = first.getJSONArray("input"), expanded = second.getJSONArray("input");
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
                                OfflineCheck.Fixture.sse().getBytes(StandardCharsets.UTF_8);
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
