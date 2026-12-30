package dev.spike.codex;

import org.json.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Only synthetic wheels, disposable storage and an isolated HTTP fixture. */
public final class Native120 {
    static final List<String> names = new ArrayList<>();
    static final JSONArray wire = new JSONArray();
    static final String SCOPE = "12121212121212121212121212121212";

    static void check(boolean ok, String name) {
        if (!ok || names.contains(name)) throw new AssertionError(name);
        names.add(name);
    }

    static File wheel(File dir, String v) throws Exception {
        File out = new File(dir, "pcdemo-" + v + "-py3-none-any.whl");
        String dist = "pcdemo-" + v + ".dist-info/";
        Map<String, String> files = new LinkedHashMap<>();
        files.put("pcdemo.py", "version='" + v + "'\n");
        files.put(dist + "METADATA", "Metadata-Version: 2.1\nName: pcdemo\nVersion: " + v + "\n\n");
        files.put(
                dist + "WHEEL",
                "Wheel-Version: 1.0\nGenerator: local\nRoot-Is-Purelib: true\nTag: py3-none-any\n");
        files.put(
                dist + "RECORD",
                String.join(",,\n", files.keySet()) + ",,\n" + dist + "RECORD,,\n");
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(out))) {
            for (Map.Entry<String, String> f : files.entrySet()) {
                z.putNextEntry(new ZipEntry(f.getKey()));
                z.write(f.getValue().getBytes(StandardCharsets.UTF_8));
                z.closeEntry();
            }
        }
        return out;
    }

    static String run(NativeKit k, File dir, String cmd) throws Exception {
        NativeKit.Result r = k.run(dir, "bash", "--noprofile", "--norc", "-ec", cmd);
        if (r.code != 0)
            throw new AssertionError(cmd + " failed " + r.code + " " + r.output + " " + r.stderr);
        return r.output.trim();
    }

    static final String INSTALL = " install --no-cache-dir --no-deps --no-index -q ";
    static final String READ =
            "python3 -c 'import os,pcdemo;print(pcdemo.version);print(pcdemo.__file__);assert not"
                    + " os.environ.get(\"PIP_TARGET\")'";

    static void python(NativeKit k, File tmp) throws Exception {
        File a = k.project("A 空间"), b = k.project("B 空间"), sub = NativeKit.dir(new File(a, "sub"));
        File one = wheel(a, "1.0"),
                two = wheel(b, "2.0"),
                three = wheel(a, "3.0"),
                four = wheel(a, "4.0");
        check(run(k, a, "echo -n \"$PIP_TARGET\"").isEmpty(), "shell has no global target");
        run(k, a, "pip3" + INSTALL + one.getName());
        String av = run(k, a, READ);
        check(
                av.startsWith("1.0\n" + k.pythonRoot(a)),
                "public A pip3 pure wheel lives in private site");
        check(
                run(
                                k,
                                b,
                                "python3 -c 'import"
                                        + " importlib.util;print(importlib.util.find_spec(\"pcdemo\"))'")
                        .equals("None"),
                "B cannot see A");
        run(k, b, "python3 -m pip" + INSTALL + two.getName());
        check(
                run(k, b, READ).startsWith("2.0\n" + k.pythonRoot(b)),
                "public B python module install isolated");
        check(
                av.equals(run(k, a, READ)) && av.equals(run(k, sub, READ)),
                "A unchanged after B and nested cwd");
        String privateVenv =
                run(
                        k,
                        a,
                        "python3 -m venv \"$PC_VENV\"; . \"$PC_VENV/bin/activate\"; python3 -m pip -V; python3 -c 'import sys;print(sys.prefix)'");
        check(
                privateVenv.contains("pip ")
                        && privateVenv.endsWith(new File(k.pythonRoot(a), "venv").getPath()),
                "stock venv command without ensurepip, no setup needed");
        NativeKit other = new NativeKit(k, "01010101010101010101010101010101", k.projects, false);
        check(
                !other.pythonRoot(a).equals(k.pythonRoot(a)),
                "same name on another provider isolated");
        File v = new File(tmp, "env"), w = new File(tmp, "env2");
        run(
                k,
                a,
                "python3 -m venv --without-pip '"
                        + v
                        + "'; python3 -m venv --without-pip '"
                        + w
                        + "'");
        String activate = ". '" + v + "/bin/activate'; ";
        check(
                run(
                                k,
                                a,
                                activate
                                        + "python3 -c 'import"
                                        + " importlib.util;print(importlib.util.find_spec(\"pcdemo\"))'")
                        .equals("None"),
                "activation strips project site");
        String readV =
                run(
                        k,
                        a,
                        activate
                                + "export PIP_TARGET=\"$PC_PY_SITE\"; pip"
                                + INSTALL
                                + three.getName()
                                + "; "
                                + READ);
        check(
                readV.startsWith("3.0\n" + v + "/lib/")
                        && readV.contains("site-packages/pcdemo.py"),
                "active shell bundled pip uses venv even with stale target");
        check(
                run(k, b, activate + READ).equals(readV),
                "same active environment survives project switch");
        String interpreter = "'" + w + "/bin/python3'";
        String readW =
                run(
                        k,
                        a,
                        interpreter
                                + " -m pip"
                                + INSTALL
                                + four.getName()
                                + "; "
                                + READ.replace("python3", interpreter));
        check(
                readW.startsWith("4.0\n" + w + "/lib/")
                        && readW.contains("site-packages/pcdemo.py"),
                "pyvenv.cfg without VIRTUAL_ENV");
        Map<String, String> injected = new HashMap<>();
        injected.put("VIRTUAL_ENV", v.getPath());
        injected.put("PIP_TARGET", b.getPath());
        NativeKit.Result z =
                k.runEnv(
                        a,
                        injected,
                        "python3",
                        "-c",
                        "import pcdemo,os,sys;assert 'PIP_TARGET' not in os.environ;"
                                + " print(pcdemo.version,sys.prefix)");
        check(
                z.code == 0 && z.output.trim().equals("3.0 " + v),
                "explicit VIRTUAL_ENV before launch");
        check(
                av.equals(run(k, a, READ)) && run(k, b, READ).startsWith("2.0\n"),
                "neither venv touched A or B");
        try (java.util.stream.Stream<Path> walk = Files.walk(k.projects.toPath())) {
            check(
                    walk.noneMatch(
                            f ->
                                    Files.isSymbolicLink(f)
                                            || f.toString().endsWith("pcdemo.py")
                                            || f.toString().contains("site-packages")),
                    "public mode no links, scripts or installed modules");
        }
    }

    static void capture(NativeKit k, File p, String model, String effort, boolean cli)
            throws Exception {
        Profile cfg =
                new Profile(
                                "https://pocketcode.local/v1",
                                model,
                                effort,
                                !cli,
                                false,
                                false,
                                "phone",
                                "Phone",
                                0,
                                0,
                                true,
                                true)
                        .features(true, true);
        String label = (cli ? "exec " : "v2 ") + model + " " + effort;
        File home = k.profile(SCOPE);
        try (OfflineToolCall101.Fixture f = new OfflineToolCall101.Fixture(true)) {
            NativeKit.write(new File(home, "config.toml"), cfg.toml().replace(cfg.base, f.url()));
            if (cli) {
                Process child =
                        k.start(
                                "codex",
                                cfg.command(""),
                                p,
                                home,
                                OfflineCheck.DUMMY,
                                false,
                                ToolchainProbe.SAFE);
                child.getOutputStream().write("Read marker.txt".getBytes(StandardCharsets.UTF_8));
                NativeKit.Result done = NativeKit.collect(child, 25000);
                check(
                        done.code == 0 && done.output.contains("turn.completed"),
                        label + " completed");
            } else
                try (NativeRpc rpc =
                        new NativeRpc(k, p, home, OfflineCheck.DUMMY, ToolchainProbe.SAFE)) {
                    JSONObject start = rpc.call("thread/start", cfg.attachment(p, ""));
                    String id = start.getJSONObject("thread").getString("id");
                    check(
                            effort.equals(start.optString("reasoningEffort")),
                            label + " engine echo");
                    rpc.call("turn/start", cfg.turn(id, "Read marker.txt"));
                    for (int i = 0; i < 120 && f.requests.size() < 2; i++) Thread.sleep(75);
                }
            check(!f.requests.isEmpty(), label + " native request");
            JSONObject b = f.requests.get(0);
            String amount = b.getJSONObject("reasoning").optString("effort"),
                    tier = J.s(b, "service_tier");
            boolean astra = model.equals("gpt-6.3-astra");
            String body = b.toString();
            boolean persistent = body.contains("<persistent_mode>"),
                    clock = body.contains("\"name\":\"clock\"");
            check(
                    amount.equals(cfg.persistent() ? "disabled" : astra ? "xhigh" : "medium"),
                    label + " observed reasoning");
            check(
                    tier.equals(astra ? "priority" : ""),
                    label + " normalized or omitted service tier");
            check(
                    cfg.persistent() == persistent
                            && (!persistent || clock && body.contains("24-hour")),
                    label + " persistent instructions and clock");
            check(
                    !body.contains("\"type\":\"image_generation\""),
                    label + " custom provider image tool absent");
            wire.put(
                    J.obj(
                            "route",
                            cli ? "exec" : "app-server",
                            "model",
                            model,
                            "effort",
                            effort,
                            "wireEffort",
                            amount,
                            "serviceTier",
                            tier,
                            "persistent",
                            persistent,
                            "clock",
                            clock,
                            "webSearch",
                            body.contains("\"type\":\"web_search\""),
                            "imageGeneration",
                            false));
        }
    }

    static void resume(NativeKit k, File p) throws Exception {
        List<JSONObject> bodies = Collections.synchronizedList(new ArrayList<>());
        com.sun.net.httpserver.HttpServer server =
                com.sun.net.httpserver.HttpServer.create(
                        new java.net.InetSocketAddress("127.0.0.1", 0), 4);
        server.createContext(
                "/v1/responses",
                ex -> {
                    try {
                        bodies.add(
                                new JSONObject(
                                        new String(
                                                ex.getRequestBody().readAllBytes(),
                                                StandardCharsets.UTF_8)));
                        byte[] bytes = OfflineCheck.Fixture.sse().getBytes(StandardCharsets.UTF_8);
                        ex.getResponseHeaders().set("Content-Type", "text/event-stream");
                        ex.sendResponseHeaders(200, bytes.length);
                        ex.getResponseBody().write(bytes);
                    } finally {
                        ex.close();
                    }
                });
        server.start();
        try {
            File h = k.profile(SCOPE);
            for (boolean cli : new boolean[] {true, false}) {
                String thread = "";
                for (boolean fast : new boolean[] {true, false, true}) {
                    int number = bodies.size();
                    String label = (cli ? "exec" : "v2") + " same-thread " + number;
                    Profile cfg =
                            new Profile(
                                            "https://pocketcode.local/v1",
                                            "gpt-6.3-astra",
                                            fast ? "ultra" : "default",
                                            !cli,
                                            false,
                                            false)
                                    .features(fast, false);
                    NativeKit.write(
                            new File(h, "config.toml"),
                            cfg.toml()
                                    .replace(
                                            cfg.base,
                                            "http://127.0.0.1:"
                                                    + server.getAddress().getPort()
                                                    + "/v1"));
                    String id = "";
                    if (cli) {
                        NativeRpc.bindCliTier(k, p, h, cfg, thread);
                        Process child =
                                k.start(
                                        "codex",
                                        cfg.command(thread),
                                        p,
                                        h,
                                        OfflineCheck.DUMMY,
                                        false,
                                        ToolchainProbe.SAFE);
                        child.getOutputStream().write("OK".getBytes(StandardCharsets.UTF_8));
                        NativeKit.Result r = NativeKit.collect(child, 25000);
                        for (String line : r.output.split("\n"))
                            if (line.contains("thread.started"))
                                id = new JSONObject(line).getString("thread_id");
                        check(
                                r.code == 0 && r.output.contains("turn.completed"),
                                label + " completes");
                    } else
                        try (NativeRpc rpc =
                                new NativeRpc(k, p, h, OfflineCheck.DUMMY, ToolchainProbe.SAFE)) {
                            JSONObject start =
                                    rpc.call(
                                            thread.isEmpty() ? "thread/start" : "thread/resume",
                                            cfg.attachment(p, thread));
                            id = J.s(start.getJSONObject("thread"), "id");
                            rpc.call("turn/start", cfg.turn(id, "OK"));
                            boolean done = false;
                            for (int t = 0; t < 100 && !done; t++) {
                                Thread.sleep(80);
                                JSONArray turns =
                                        rpc.call(
                                                        "thread/read",
                                                        J.obj("threadId", id, "includeTurns", true))
                                                .getJSONObject("thread")
                                                .getJSONArray("turns");
                                done =
                                        "completed"
                                                        .equals(
                                                                J.s(
                                                                        turns.optJSONObject(
                                                                                turns.length() - 1),
                                                                        "status"))
                                                && bodies.size() == number + 1;
                            }
                            check(done, label + " completes");
                        }
                    check(
                            Profile.validId(id)
                                    && (thread.isEmpty() || thread.equals(id))
                                    && bodies.size() == number + 1,
                            label + " exactly one request");
                    thread = id;
                    check(
                            fast
                                    ? "priority".equals(J.s(bodies.get(number), "service_tier"))
                                    : !bodies.get(number).has("service_tier"),
                            label + (fast ? " priority" : " cleared"));
                }
            }
        } finally {
            server.stop(0);
        }
    }

    public static void main(String[] args) throws Exception {
        File rt = new File(args[0]);
        File tmp = Files.createTempDirectory("pc120-").toFile();
        File dl = Files.createTempDirectory(Paths.get(args[1]), "pc120-public-").toFile();
        try {
            NativeKit k =
                    new NativeKit(
                            new NativeKit(
                                    tmp,
                                    tmp,
                                    new File(rt, "arm64-v8a"),
                                    n -> new FileInputStream(new File(rt, n))),
                            SCOPE,
                            dl,
                            false);
            k.prepare();
            python(k, tmp);
            File p = k.project("Wire");
            String sample = "https://pocketcode.local/v1";
            Profile persistent =
                    new Profile(sample, "gpt-6.3-astra", "persistent", true, false, false)
                            .features(true, false);
            check(
                    NativeRpc.modelInfo(k, persistent).contains("已列出 priority"),
                    "native isolated model/list sees persistent and Fast");
            try (ProbeStage stage = new ProbeStage(k)) {
                NativeKit.write(
                        new File(stage.session, "config.toml"),
                        "persistent_mode=true\n" + persistent.toml());
                NativeKit.Result invalid =
                        NativeKit.collect(
                                k.start(
                                        "codex",
                                        Arrays.asList(
                                                "app-server",
                                                "--strict-config",
                                                "--print-startup-config"),
                                        stage.cwd,
                                        stage.session,
                                        null,
                                        false,
                                        ToolchainProbe.SAFE),
                                10000);
                check(invalid.code != 0, "strict config rejects invented persistent_mode");
            }
            int[] net = {0};
            SecurityManager prior = System.getSecurityManager();
            ToolchainProbe.Report tools, installed;
            try {
                System.setSecurityManager(
                        new SecurityManager() {
                            public void checkPermission(java.security.Permission p) {}

                            public void checkConnect(String h, int port) {
                                net[0]++;
                                throw new AssertionError("connect");
                            }

                            public void checkListen(int port) {
                                net[0]++;
                                throw new AssertionError("listener");
                            }
                        });
                tools = k.localTools();
                try (InputStream sdk = new FileInputStream(args[2])) {
                    k.layer.sdk.install(k, sdk);
                }
                installed = k.localTools();
            } finally {
                System.setSecurityManager(prior);
            }
            check(
                    net[0] == 0
                            && tools.usable("python3")
                            && tools.usable("node")
                            && tools.usable("pip"),
                    "actual tools group no JVM network or loopback, real Python Node pip");
            check(
                    tools.rows.stream()
                                    .noneMatch(r -> r.name.contains("403") || r.name.contains("回环"))
                            && tools.status("android.jar") == ToolchainProbe.Status.NOT_INSTALLED,
                    "tools only reports missing SDK and omits HTTP checks");
            int builtins = 0, sdkCount = 0, skipped = 0;
            for (ToolchainProbe.Row row : installed.rows) {
                if (ToolchainProbe.CORE.equals(row.source)
                        && row.status == ToolchainProbe.Status.PASS) builtins++;
                if (ToolchainProbe.SDK.equals(row.source)
                        && row.status == ToolchainProbe.Status.PASS) sdkCount++;
                if (ToolchainProbe.EXTERNAL.equals(row.source)
                        && row.status == ToolchainProbe.Status.SKIP) skipped++;
            }
            check(
                    builtins == 34 && installed.usable("pytest")
                            && skipped == ToolchainProbe.TOOLS.size()
                            && installed.projectEntry.isEmpty(),
                    "isolated local group 34 builtins including pytest, no Termux or project scripts");
            check(
                    net[0] == 0 && sdkCount == 10 && installed.usable("android.jar"),
                    "local group installed SDK and build 10/10 without JVM connect or listen");
            NativeKit.write(new File(p, "marker.txt"), OfflineToolCall101.MARKER);
            for (boolean cli : new boolean[] {false, true})
                for (String e : new String[] {"ultra", "persistent"})
                    capture(k, p, "gpt-6.3-astra", e, cli);
            capture(k, p, "gpt-5.4", "ultra", false);
            resume(k, p);
            System.out.println(
                    J.obj(
                                    "checks",
                                    names.size(),
                                    "names",
                                    new JSONArray(names),
                                    "wire",
                                    wire,
                                    "localTools",
                                    J.obj(
                                            "jvmNetworkAttempts",
                                            net[0],
                                            "builtins",
                                            builtins,
                                            "sdk",
                                            sdkCount,
                                            "externalSkipped",
                                            skipped),
                                    "providerTraffic",
                                    false,
                                    "shared",
                                    k.shared())
                            .toString(2));
        } finally {
            Workspaces.purgeStage(dl);
            Workspaces.purgeStage(tmp);
        }
    }
}
