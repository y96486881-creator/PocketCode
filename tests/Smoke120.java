package dev.spike.codex;

import static dev.spike.codex.GroupChecks.*;

import com.sun.net.httpserver.*;

import okhttp3.OkHttpClient;

import org.json.*;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.*;

import javax.net.ssl.*;

/** TLS loopback, a new fixture credential per invocation and a one-request wire budget. */
public final class Smoke120 {
    static final String BASE = "https://pocketcode.local/v1", KEY = UUID.randomUUID().toString();
    static final List<String> names = new ArrayList<>();
    static final List<JSONObject> packets = Collections.synchronizedList(new ArrayList<>());
    static final AtomicInteger calls = new AtomicInteger();
    static final AtomicReference<Throwable> issue = new AtomicReference<>();
    static final Profile cfg =
            new Profile(
                            BASE,
                            "gpt-6.3-astra",
                            "ultra",
                            true,
                            false,
                            false,
                            "phone",
                            "Phone",
                            0,
                            0,
                            true,
                            true)
                    .features(true, true);

    static final class Visits implements Local {
        final List<Group> log = new ArrayList<>();

        public String security() {
            log.add(Group.SECURITY);
            return new RootGate(false, "read-only", 1).detail();
        }

        public String tools() {
            log.add(Group.TOOLS);
            return "offline";
        }

        public String workspace() {
            log.add(Group.WORKSPACE);
            return "scope";
        }

        public String model(Profile p) {
            log.add(Group.MODEL);
            return NativeRpc.modelInfo(new JSONObject(), p);
        }

        public String extensions(Profile p) {
            log.add(Group.EXTENSIONS);
            return "extensions";
        }
    }

    static void ok(boolean pass, String label) {
        if (!pass || names.contains(label)) throw new AssertionError(label);
        names.add(label);
    }

    static void reject(String key, Object value, String label) {
        try {
            Profile.parse(J.put(new JSONObject(cfg.data()), key, value));
            throw new AssertionError(label);
        } catch (IllegalArgumentException expected) {
            ok(!expected.getMessage().isEmpty(), label);
        }
    }

    static void settings() throws Exception {
        JSONObject old = new JSONObject(cfg.data());
        old.remove("fastMode");
        old.remove("imageGeneration");
        old.put("ws", true);
        Profile p = Profile.read(old.toString());
        ok(
                p.websocket && p.imageGeneration && p.desktopFeatures && !p.fastMode,
                "legacy desktop image migration, WS survives, no new billing default");
        ok(
                !Profile.read(old.put("desktopFeatures", false).toString()).imageGeneration,
                "legacy disabled stays disabled");
        ok(
                p.toml().contains("supports_websockets = true")
                        && !p.toml().contains("responses_websockets"),
                "provider socket switch only");
        ok(
                cfg.toml().contains("service_tier = \"fast\"") && !cfg.toml().contains("fast_mode"),
                "native service tier distinct from retry");
        ok(
                !p.toml().contains("service_tier") && p.retry == Profile.FAST,
                "legacy fast retry is not fast billing");
        ok(
                cfg.turn("thread", "hi").optString("serviceTier").equals("fast")
                        && cfg.attachment(new File("."), "thread")
                                .optString("serviceTier")
                                .equals("fast"),
                "tier on v2 attach and turn");
        ok(p.attachment(new File("."), "thread").isNull("serviceTier"), "resume clears stale tier");
        for (String effort : new String[] {"ultra", "persistent"}) {
            Profile a =
                    cfg.withEffort(effort)
                            .withModel("gpt-6.3-astra")
                            .withWrite(true)
                            .options("workspace-write", "on-request", 42, 13);
            Profile b = Profile.read(a.data());
            ok(
                    b.fastMode
                            && b.imageGeneration
                            && b.effort.equals(effort)
                            && b.toml().equals(a.toml()),
                    effort + " immutable copies and round trip");
            ok(
                    b.toml().contains("model_reasoning_effort = \"" + effort + "\"")
                            && b.turn("thread", "hi").getString("effort").equals(effort),
                    effort + " TOML and v2");
            ok(
                    !b.toml().contains("persistent_mode")
                            && !b.toml().contains("voice")
                            && !b.toml().contains("[goals]"),
                    effort + " no fake keys");
            ok(
                    !b.checkToml().contains("service_tier")
                            && !b.checkToml().contains("persistent")
                            && b.checkToml().contains("image_generation = false"),
                    effort + " isolated diagnostic config");
        }
        ok(
                cfg.features(true, false).toml().contains("image_generation = false")
                        && cfg.features(true, false).desktopFeatures,
                "image independent of review");
        ok(
                !cfg.data().contains("voice") && !cfg.toml().contains("in_app_voice"),
                "unsupported voice never serialized");
        ok(
                Profile.read(new JSONObject(cfg.data()).put("voice", false).toString()) != null,
                "disabled voice safely ignored");
        reject("voice", true, "no voice pipeline");
        reject("ws", 42, "invalid websocket type");
        reject("imageGeneration", "yes", "invalid image type");
        reject("effort", "ultra\\n", "invalid ultra value");
        reject("fastMode", "true", "invalid tier type");
        reject("persistent", true, "persistent cannot coexist with fixed effort");
        reject("persistent_mode", true, "invented mode forbidden");
        ok(
                !body(cfg.withEffort("persistent"), Test.MODEL).has("reasoning"),
                "short check cannot start persistent reasoning");
        ok(
                body(cfg, Test.MODEL)
                        .getJSONObject("reasoning")
                        .getString("effort")
                        .equals("ultra"),
                "ultra API parameter probe");
        for (boolean enabled : new boolean[] {true, false})
            for (String scope : Profile.SANDBOX)
                for (int nnp : new int[] {0, 1, -1}) {
                    RootGate gate = new RootGate(enabled, scope, nnp);
                    boolean eligible = enabled && scope.equals("danger-full-access") && nnp == 0;
                    ok(
                            (gate.step == RootGate.Step.READY) == eligible
                                    && (ToolchainProbe.policy(scope, enabled, nnp)
                                                    == ToolchainProbe.TASK)
                                            == eligible
                                    && gate.detail().contains("③")
                                    && !gate.action().isEmpty(),
                            "gate " + enabled + " " + scope + " " + nnp);
                }
        Visits v = new Visits();
        for (Group g : Group.values()) {
            v.log.clear();
            Plan plan = inspect(g, v, cfg, KEY);
            ok(
                    v.log.equals(Arrays.asList(g)) && plan.ready() == g.remote(),
                    "independent local inspection " + g);
            if (!g.remote()) {
                confirmed(
                        plan,
                        null,
                        (x, t) -> {
                            throw new AssertionError("network forbidden");
                        });
                ok(
                        plan.profile == null && plan.tests.isEmpty() && !plan.text.contains(KEY),
                        "no request plan or token " + g);
            } else {
                ok(inspect(g, v, cfg, "").status == Status.MISSING, "missing credential " + g);
                ok(
                        inspect(g, v, cfg, "bad value").status == Status.INVALID,
                        "malformed credential " + g);
                ok(inspect(g, v, null, KEY).status == Status.MISSING, "absent provider " + g);
                String stale =
                        confirmed(
                                plan,
                                p,
                                (x, t) -> {
                                    throw new AssertionError("stale plan");
                                });
                ok(stale.contains("未发送"), "reject stale plan " + g);
            }
        }
        ok(
                inspect(Group.EXTENSIONS, v, new Profile(BASE, "m", "low", true, false, false), KEY)
                                .status
                        == Status.MISSING,
                "no enabled tools no traffic");
        ok(calls.get() == 0, "five preflights zero HTTP requests");
    }

    static JSONObject event() {
        return J.obj(
                "type",
                "response.completed",
                "response",
                J.obj(
                        "status",
                        "completed",
                        "output",
                        J.arr(),
                        "service_tier",
                        "priority",
                        "reasoning",
                        J.obj("effort", "ultra")));
    }

    static void serve(HttpExchange h) {
        try {
            calls.incrementAndGet();
            if (!"/v1/responses".equals(h.getRequestURI().getPath())
                    || !("Bearer " + KEY).equals(h.getRequestHeaders().getFirst("Authorization")))
                throw new AssertionError("endpoint");
            JSONObject b =
                    new JSONObject(
                            new String(h.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            packets.add(b);
            String model = b.getString("model");
            int code =
                    model.equals("deny")
                            ? 403
                            : model.equals("auth")
                                    ? 401
                                    : model.equals("busy") ? 503 : model.equals("bad") ? 400 : 200;
            JSONObject msg = event();
            if (model.equals("broken")) msg.getJSONObject("response").remove("status");
            if (model.equals("downgrade"))
                msg.getJSONObject("response").put("service_tier", "default");
            byte[] bytes =
                    (code == 200
                                    ? "data: " + msg + "\n\n"
                                    : J.obj("error", J.obj("message", KEY)).toString())
                            .getBytes(StandardCharsets.UTF_8);
            h.getResponseHeaders()
                    .set("Content-Type", code == 200 ? "text/event-stream" : "application/json");
            h.sendResponseHeaders(code, bytes.length);
            h.getResponseBody().write(bytes);
        } catch (Throwable t) {
            issue.set(t);
        } finally {
            h.close();
        }
    }

    static void websockets(SSLServerSocket server) {
        try {
            for (int i = 0; i < 2; i++)
                try (Socket s = server.accept()) {
                    s.setSoTimeout(10000);
                    InputStream in = s.getInputStream();
                    OutputStream out = s.getOutputStream();
                    String line, k = "";
                    if (!ProbeSmoke.readLine(in).startsWith("GET /v1/responses "))
                        throw new AssertionError("ws route");
                    while (!(line = ProbeSmoke.readLine(in)).isEmpty())
                        if (line.startsWith("Sec-WebSocket-Key:")) k = line.substring(18).trim();
                    String accept =
                            Base64.getEncoder()
                                    .encodeToString(
                                            java.security.MessageDigest.getInstance("SHA-1")
                                                    .digest(
                                                            (k
                                                                            + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11")
                                                                    .getBytes(
                                                                            StandardCharsets
                                                                                    .US_ASCII)));
                    out.write(
                            ("HTTP/1.1 101 Switching Protocols\r\n"
                                            + "Upgrade: websocket\r\n"
                                            + "Connection: Upgrade\r\n"
                                            + "Sec-WebSocket-Accept: "
                                            + accept
                                            + "\r\n\r\n")
                                    .getBytes(StandardCharsets.ISO_8859_1));
                    out.flush();
                    JSONObject body = new JSONObject(ProbeSmoke.readWsFrame(in, out));
                    packets.add(body);
                    calls.incrementAndGet();
                    ProbeSmoke.writeWsFrame(
                            out,
                            i == 0
                                    ? event().toString()
                                    : J.obj(
                                                    "type",
                                                    "error",
                                                    "status",
                                                    403,
                                                    "error",
                                                    J.obj("message", KEY))
                                            .toString());
                }
        } catch (Throwable t) {
            issue.set(t);
        }
    }

    static String run(Group g, Profile p, OkHttpClient client, int expected) {
        int before = calls.get();
        Plan plan = inspect(g, new Visits(), p, KEY);
        String result =
                confirmed(
                        plan,
                        p,
                        (x, test) ->
                                ResponsesProbe.minimal(
                                        x, KEY, test, new ResponsesProbe.Control(), client));
        if (calls.get() != before + expected || result.contains(KEY) || issue.get() != null)
            throw new AssertionError(result, issue.get());
        return result;
    }

    static void remote(String path) throws Exception {
        SSLContext tls = ProbeSmoke.serverContext(path), trust = ProbeSmoke.clientContext(path);
        InetSocketAddress addr = new InetSocketAddress("127.0.0.1", 0);
        HttpsServer http = HttpsServer.create(addr, 6);
        http.setHttpsConfigurator(new HttpsConfigurator(tls));
        http.createContext("/", Smoke120::serve);
        http.start();
        try (SSLServerSocket ws =
                (SSLServerSocket) tls.getServerSocketFactory().createServerSocket()) {
            ws.bind(addr);
            Thread worker = new Thread(() -> websockets(ws));
            worker.setDaemon(true);
            worker.start();
            OkHttpClient client =
                    ResponsesProbe.directClient()
                            .newBuilder()
                            .sslSocketFactory(
                                    trust.getSocketFactory(), ProbeSmoke.pinnedFixtureTrust)
                            .addInterceptor(
                                    chain -> {
                                        okhttp3.Request r = chain.request();
                                        int port =
                                                r.method().equals("GET")
                                                        ? ws.getLocalPort()
                                                        : http.getAddress().getPort();
                                        return chain.proceed(
                                                r.newBuilder()
                                                        .url(
                                                                r.url()
                                                                        .newBuilder()
                                                                        .host("127.0.0.1")
                                                                        .port(port)
                                                                        .build())
                                                        .build());
                                    })
                            .build();
            try {
                ok(
                        run(Group.MODEL, cfg, client, 1).contains("已回报 priority"),
                        "model SSE success, one request");
                JSONObject first = packets.get(0);
                ok(
                        first.getString("service_tier").equals("priority")
                                && first.getJSONObject("reasoning")
                                        .getString("effort")
                                        .equals("ultra")
                                && !first.has("tools"),
                        "model wire contains no extensions");
                ok(
                        run(Group.MODEL, cfg.withModel("deny"), client, 1).contains("HTTP 403"),
                        "model refusal no retry");
                ok(
                        run(Group.MODEL, cfg.withModel("auth"), client, 1).contains("核对密钥"),
                        "credential rejection classified");
                ok(
                        run(Group.MODEL, cfg.withModel("busy"), client, 1).contains("暂时异常"),
                        "503 not unsupported");
                ok(
                        run(Group.MODEL, cfg.withModel("broken"), client, 1).contains("未确认"),
                        "malformed completion not success");
                ok(
                        run(Group.MODEL, cfg.withModel("downgrade"), client, 1).contains("已降级"),
                        "actual tier downgrade visible");
                int start = packets.size();
                String result = run(Group.EXTENSIONS, cfg, client, 2);
                ok(
                        result.contains("联网搜索 · SSE 已完成") && result.contains("绘图 · SSE 已完成"),
                        "extensions declaration success");
                for (int i = 0; i < 2; i++) {
                    JSONObject b = packets.get(start + i);
                    String type = i == 0 ? "web_search" : "image_generation";
                    ok(
                            !b.has("reasoning")
                                    && !b.has("service_tier")
                                    && "none".equals(b.optString("tool_choice"))
                                    && b.getJSONArray("tools").length() == 1
                                    && type.equals(
                                            b.getJSONArray("tools")
                                                    .getJSONObject(0)
                                                    .optString("type")),
                            type + " only, no execution or model controls");
                }
                ok(
                        run(Group.EXTENSIONS, cfg.withModel("bad"), client, 2).contains("HTTP 400"),
                        "two isolated extension rejections");
                ok(
                        run(Group.EXTENSIONS, cfg.withModel("deny"), client, 1)
                                .contains("HTTP 403"),
                        "extensions denied halts second request");
                Profile sock =
                        new Profile(BASE, "socket", "persistent", true, false, true)
                                .features(true, false);
                ok(
                        run(Group.MODEL, sock, client, 1).contains("WSS 已完成"),
                        "single WebSocket probe success");
                JSONObject w = packets.get(packets.size() - 1);
                ok(
                        "response.create".equals(w.optString("type"))
                                && !w.has("reasoning")
                                && !w.has("stream"),
                        "no persistent or stream key on WSS check");
                ok(
                        run(Group.MODEL, sock, client, 1).contains("HTTP 403"),
                        "WebSocket denied without fallback");
                worker.join(1500);
                if (issue.get() != null) throw new AssertionError(issue.get());
                ok(
                        packets.stream()
                                .allMatch(
                                        b ->
                                                b.getInt("max_output_tokens") == 16
                                                        && !b.getBoolean("store")
                                                        && b.toString().length() < 320
                                                        && !b.toString().contains(KEY)),
                        "every packet bounded, no user data or credential in body");
                int n = packets.size();
                ResponsesProbe.Control ctl = new ResponsesProbe.Control();
                ctl.cancel();
                ok(
                        ResponsesProbe.minimal(cfg, KEY, Test.MODEL, ctl, client).status
                                        == Status.STOPPED
                                && packets.size() == n,
                        "cancelled check no request");
            } finally {
                client.connectionPool().evictAll();
                client.dispatcher().executorService().shutdownNow();
            }
        } finally {
            http.stop(0);
        }
    }

    public static void main(String[] args) throws Exception {
        settings();
        int localRequests = calls.get();
        remote(args[0]);
        System.out.println(
                J.obj(
                                "checks",
                                names.size(),
                                "names",
                                new JSONArray(names),
                                "fixtureRequests",
                                calls.get(),
                                "localRequests",
                                localRequests,
                                "outputLimit",
                                LIMIT,
                                "providerTraffic",
                                false)
                        .toString(2));
    }
}
