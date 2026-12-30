package dev.spike.codex;

import com.sun.net.httpserver.HttpServer;

import org.json.*;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

public class Native130 {
    static final List<String> names = new ArrayList<>();

    static void check(boolean condition, String name) {
        if (!condition || names.contains(name)) throw new AssertionError(name);
        names.add(name);
    }

    static String question() {
        JSONObject q =
                J.obj(
                        "id",
                        "theme",
                        "header",
                        "Theme",
                        "question",
                        "Pick a theme?",
                        "options",
                        J.arr(
                                J.obj("label", "Light", "description", "Day"),
                                J.obj("label", "Dark", "description", "Night")));
        JSONObject item =
                J.obj(
                        "type",
                        "function_call",
                        "id",
                        "fc_theme",
                        "call_id",
                        "call_theme",
                        "name",
                        "request_user_input",
                        "arguments",
                        J.obj("questions", J.arr(q)).toString(),
                        "status",
                        "completed");
        return OfflineCheck.Fixture.event(
                        0,
                        "response.created",
                        J.obj("response", J.obj("id", "resp-q", "status", "in_progress")))
                + OfflineCheck.Fixture.event(
                        1, "response.output_item.added", J.obj("output_index", 0, "item", item))
                + OfflineCheck.Fixture.event(
                        2, "response.output_item.done", J.obj("output_index", 0, "item", item))
                + OfflineCheck.Fixture.event(
                        3,
                        "response.completed",
                        J.obj(
                                "response",
                                J.obj(
                                        "id",
                                        "resp-q",
                                        "status",
                                        "completed",
                                        "output",
                                        J.arr(item))));
    }

    public static void main(String[] args) throws Exception {
        File rt = new File(args[0]),
                h = Files.createTempDirectory("question130").toFile().getCanonicalFile();
        List<JSONObject> req = new CopyOnWriteArrayList<>();
        HttpServer http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 4);
        http.createContext(
                "/v1/responses",
                x -> {
                    try {
                        JSONObject request =
                                new JSONObject(
                                        new String(x.getRequestBody().readAllBytes(), "UTF-8"));
                        req.add(request);
                        byte[] data =
                                (req.size() == 1 ? question() : OfflineCheck.Fixture.sse())
                                        .getBytes("UTF-8");
                        x.getResponseHeaders().set("Content-Type", "text/event-stream");
                        x.sendResponseHeaders(200, data.length);
                        x.getResponseBody().write(data);
                    } finally {
                        x.close();
                    }
                });
        http.start();
        try {
            NativeKit kit =
                    new NativeKit(
                            h,
                            h,
                            new File(rt, "arm64-v8a"),
                            n -> new FileInputStream(new File(rt, n)));
            kit.prepare();
            File cwd = kit.project("Check"), home = kit.profile("01010101010101010101010101010101");
            Profile cfg =
                    new Profile(
                            "https://pocketcode.local/v1", "gpt-5.4", "medium", true, false, false);
            NativeKit.write(
                    new File(home, "config.toml"),
                    cfg.toml()
                            .replace(
                                    cfg.base,
                                    "http://127.0.0.1:" + http.getAddress().getPort() + "/v1"));
            Process p =
                    kit.start(
                            "codex",
                            Arrays.asList("app-server", "--stdio", "--strict-config"),
                            cwd,
                            home,
                            OfflineCheck.DUMMY,
                            false,
                            ToolchainProbe.SAFE);
            ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
            timer.schedule(() -> p.destroyForcibly(), 25, TimeUnit.SECONDS);
            try (BufferedReader in =
                            new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"));
                    PrintWriter out = new PrintWriter(p.getOutputStream(), true)) {
                SessionState state = new SessionState();
                JSONObject actual = null, reply = null;
                String turn = "", line;
                out.println(
                        J.obj("id", 101, "method", "initialize", "params", NativeRpc.identity()));
                while ((line = in.readLine()) != null) {
                    if (!line.startsWith("{")) continue;
                    JSONObject o = new JSONObject(line);
                    String method = J.s(o, "method");
                    JSONObject params = J.object(o, "params");
                    if (o.has("error")) throw new AssertionError("unexpected native error");
                    if (o.optInt("id") == 101) {
                        out.println(J.obj("method", "initialized"));
                        out.println(
                                J.obj(
                                        "id",
                                        102,
                                        "method",
                                        "thread/start",
                                        "params",
                                        cfg.attachment(cwd, "")));
                    } else if (o.optInt("id") == 102) {
                        state.thread =
                                o.getJSONObject("result").getJSONObject("thread").getString("id");
                        out.println(
                                J.obj(
                                        "id",
                                        103,
                                        "method",
                                        "turn/start",
                                        "params",
                                        cfg.turn(state.thread, "pick")));
                    } else if (o.optInt("id") == 103) {
                        turn = o.getJSONObject("result").getJSONObject("turn").getString("id");
                        state.start(turn);
                    } else if (method.equals(UserQuestion.METHOD)) {
                        actual = o;
                        check(
                                state.question(o.get("id"), params),
                                "native question bound to active thread and turn");
                        check(
                                !params.getBoolean("isBlocking")
                                        && params.isNull("autoResolutionMs"),
                                "observed nonblocking request in Default mode");
                        check(
                                state.pendingQuestion().prompts.get(0).other
                                        && !state.pendingQuestion().prompts.get(0).secret,
                                "native other and secret flags");
                        out.println(
                                J.obj(
                                        "id",
                                        104,
                                        "method",
                                        "thread/turns/list",
                                        "params",
                                        TurnGuard.params(state.thread, false)));
                    } else if (o.optInt("id") == 104) {
                        check(
                                "inProgress"
                                        .equals(
                                                J.s(
                                                        TurnGuard.matching(
                                                                J.object(o, "result"), turn),
                                                        "status")),
                                "same turn in progress during question");
                        UserQuestion q = state.pendingQuestion();
                        q.prompts.get(0).choose("Dark");
                        q.prompts.get(0).extra = "custom-130";
                        reply = J.obj("id", q.id, "result", q.result(false));
                        out.println(reply);
                    } else if (method.equals("serverRequest/resolved")) {
                        state.event(method, params);
                        check(state.questions.isEmpty(), "native resolved exact request");
                    } else if (method.equals("turn/completed")) {
                        JSONObject done = J.object(params, "turn");
                        check(
                                turn.equals(J.s(done, "id"))
                                        && "completed".equals(J.s(done, "status")),
                                "native same turn completed");
                        out.println(
                                J.obj(
                                        "id",
                                        105,
                                        "method",
                                        "thread/turns/list",
                                        "params",
                                        TurnGuard.params(state.thread, true)));
                    } else if (o.optInt("id") == 105) {
                        JSONObject finalTurn = TurnGuard.matching(J.object(o, "result"), turn);
                        check(
                                TurnGuard.terminal(finalTurn)
                                        && J.array(finalTurn, "items")
                                                .toString()
                                                .contains("POCKET_OFFLINE_OK"),
                                "recover final reply from full history");
                        break;
                    }
                }
                check(req.size() == 2, "one function call and one follow-up only");
                check(
                        J.array(req.get(0), "tools").toString().contains("request_user_input"),
                        "real tool declaration enabled");
                JSONObject returned = null;
                for (Object t : J.array(req.get(1), "input"))
                    if (t instanceof JSONObject
                            && "function_call_output".equals(J.s((JSONObject) t, "type"))
                            && "call_theme".equals(J.s((JSONObject) t, "call_id")))
                        returned = new JSONObject(J.s((JSONObject) t, "output"));
                check(
                        returned != null && returned.similar(reply.getJSONObject("result")),
                        "selected label and free input returned unchanged");
                check(names.size() == 10, "all native stages observed");
                J.put(actual.getJSONObject("params"), "threadId", "fixture-thread");
                J.put(actual.getJSONObject("params"), "turnId", "fixture-turn");
                System.out.println(
                        J.obj(
                                        "checks",
                                        names.size(),
                                        "names",
                                        new JSONArray(names),
                                        "providerTraffic",
                                        false,
                                        "fixtureRequests",
                                        req.size(),
                                        "request",
                                        actual,
                                        "reply",
                                        reply,
                                        "libcodexSha256",
                                        RuntimeLayer.hash(new File(kit.nativeDir, "libcodex.so")))
                                .toString(2));
            } finally {
                p.destroyForcibly();
                timer.shutdownNow();
            }
        } finally {
            http.stop(0);
            Workspaces.purgeStage(h);
        }
    }
}
