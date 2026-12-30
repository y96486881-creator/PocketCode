package dev.spike.codex;

import static dev.spike.codex.ToolchainProbe.*;

import org.json.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Android executables from the pinned release. No external model or elevated command. */
public final class Native110 {
    private static final String SCOPE = "01010101010101010101010101010101";
    private static final List<String> names = new ArrayList<>();
    private static final JSONObject proof = new JSONObject();

    private static void check(boolean ok, String name) {
        if (!ok || names.contains(name)) throw new AssertionError(name);
        names.add(name);
        System.err.println("OK " + name);
    }

    private static NativeKit kit(File temp, File dl, File r) throws Exception {
        NativeKit base =
                new NativeKit(
                        temp,
                        temp,
                        new File(r, "arm64-v8a"),
                        n -> new FileInputStream(new File(r, n)));
        NativeKit k = new NativeKit(base, SCOPE, dl, false);
        k.prepare();
        return k;
    }

    private static void install(NativeKit k, String zip) throws Exception {
        try (InputStream in = new FileInputStream(zip)) {
            k.layer.sdk.install(k, in);
        }
    }

    private static void doctor(NativeKit k, File p, boolean has) throws Exception {
        Report report = k.doctor(p, ToolchainProbe.SAFE);
        int good = 0, android = 0;
        String label = has ? "installed" : "missing";
        JSONArray results = new JSONArray();
        for (Row r : report.rows) {
            if (CORE.equals(r.source) && r.status == Status.PASS) good++;
            if (SDK.equals(r.source) && r.status == (has ? Status.PASS : Status.NOT_INSTALLED))
                android++;
            if (r.status == Status.FAIL || r.status == Status.WARN)
                System.err.println(r.name + " " + r.status + " " + r.detail);
            results.put(
                    J.obj(
                            "name",
                            r.name,
                            "source",
                            r.source,
                            "status",
                            r.status.name(),
                            "version",
                            r.version,
                            "ms",
                            r.elapsedMs));
        }
        check(good == 36 && report.usable("pytest"), label + " builtin behavior 36/36");
        check(android == 10, label + " Android capabilities 10/10");
        check(
                report.usable("d8") == has && report.usable("android.jar") == has,
                label + " readiness agrees");
        proof.put(label, results);
    }

    private static void task(NativeKit k, File p, Profile cfg) throws Exception {
        String cmd =
                "test -r \"$ANDROID_JAR\" && test -x \"$JAVA_HOME/bin/javac\" && javac -version &&"
                        + " aapt2 version && d8 --version && make -s && cat marker.txt";
        File home = k.profile(SCOPE);
        NativeKit.write(new File(p, "Makefile"), "all:\n\t@test -f marker.txt && echo 2\n");
        SessionState state = new SessionState();
        NativeKit.write(new File(p, "marker.txt"), OfflineToolCall101.MARKER + "\n");
        try (OfflineToolCall101.Fixture fixture = new OfflineToolCall101.Fixture(true, cmd)) {
            NativeKit.write(
                    new File(home, "config.toml"), cfg.toml().replace(cfg.base, fixture.url()));
            long start = System.currentTimeMillis();
            OfflineToolCall101.ExecResult result =
                    OfflineToolCall101.exec(
                            k, p, home, cfg.taskEnvironment(false), "SDK CLI", false);
            check(
                    result.code == 0
                            && result.commandSucceeded()
                            && result.completed()
                            && fixture.requests.size() == 2,
                    "exec SDK and bash via actual tool host");
            Usage.begin(state, cfg);
            PhoneEvents cli = new PhoneEvents(state, "lab");
            for (JSONObject event : result.events) cli.receive(event);
            check(
                    state.totalInputTokens == 41
                            && state.totalOutputTokens == 13
                            && state.approxContext,
                    "exec completion only has lifetime usage");
            NativeUsage data = NativeUsage.read(home, state.thread, "", start);
            check(data != null && data.apply(state, null, true), "read same-thread native rollout");
            check(
                    state.inputTokens == 1
                            && state.turnInputTokens == 41
                            && state.contextWindow == 190000
                            && !state.approxContext,
                    "last request vs turn vs effective window");
            check(data.ttft >= 0 && data.duration >= 0, "native first token and duration");
            proof.put(
                    "usage",
                    J.obj(
                            "last",
                            Usage.last(state),
                            "turn",
                            Usage.single(state),
                            "nativeWindow",
                            state.contextWindow,
                            "budget",
                            cfg.window,
                            "ttftMs",
                            data.ttft,
                            "durationMs",
                            data.duration));
        }
        try (OfflineToolCall101.Fixture fixture =
                new OfflineToolCall101.Fixture(true, "make -s && cat marker.txt")) {
            NativeKit.write(
                    new File(home, "config.toml"), cfg.toml().replace(cfg.base, fixture.url()));
            String id = state.thread;
            Usage.begin(state, cfg);
            PhoneEvents cli = new PhoneEvents(state, "resume");
            long start = System.currentTimeMillis();
            Process child =
                    k.start(
                            "codex",
                            cfg.command(id, Collections.emptyList()),
                            p,
                            home,
                            OfflineCheck.DUMMY,
                            true,
                            cfg.taskEnvironment(false));
            try {
                try (OutputStream out = child.getOutputStream()) {
                    out.write("read marker.txt".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
                java.util.concurrent.FutureTask<String> result =
                        new java.util.concurrent.FutureTask<>(
                                () ->
                                        new String(
                                                NativeKit.read(child.getInputStream(), 1048576),
                                                java.nio.charset.StandardCharsets.UTF_8));
                Thread reader = new Thread(result);
                reader.setDaemon(true);
                reader.start();
                if (!child.waitFor(45, java.util.concurrent.TimeUnit.SECONDS))
                    throw new IOException("resume timeout");
                for (String line : result.get(5, java.util.concurrent.TimeUnit.SECONDS).split("\n"))
                    if (line.startsWith("{")) cli.receive(new JSONObject(line));
                check(
                        cli.ok(child.exitValue())
                                && id.equals(state.thread)
                                && fixture.requests.size() == 2
                                && fixture.returned.contains(OfflineToolCall101.MARKER),
                        "actual CLI resume on same thread with default make shell");
                check(
                        state.turnInputTokens == 41
                                && state.totalInputTokens == 82
                                && state.turnOutputTokens == 13
                                && state.totalOutputTokens == 26,
                        "CLI resume subtracts lifetime baseline");
                NativeUsage data = NativeUsage.read(home, id, "", start);
                check(
                        data != null
                                && data.apply(state, null, true)
                                && state.inputTokens == 1
                                && state.contextWindow == 190000,
                        "second rollout supplies last input and native window");
                proof.put(
                        "resume",
                        J.obj(
                                "last",
                                Usage.last(state),
                                "turn",
                                Usage.single(state),
                                "total",
                                Usage.total(state),
                                "nativeWindow",
                                state.contextWindow));
            } finally {
                if (child.isAlive()) child.destroyForcibly();
            }
        }
        try (OfflineToolCall101.Fixture fixture = new OfflineToolCall101.Fixture(true, cmd)) {
            NativeKit.write(
                    new File(home, "config.toml"), cfg.toml().replace(cfg.base, fixture.url()));
            try (NativeRpc rpc =
                    new NativeRpc(k, p, home, OfflineCheck.DUMMY, cfg.taskEnvironment(true))) {
                String id =
                        J.s(
                                J.object(rpc.call("thread/start", cfg.attachment(p, "")), "thread"),
                                "id");
                rpc.call("turn/start", cfg.turn(id, "Run the local SDK check."));
                JSONObject turn = null;
                for (int i = 0; i < 180; i++) {
                    Thread.sleep(150);
                    JSONArray turns =
                            J.array(
                                    J.object(
                                            rpc.call(
                                                    "thread/read",
                                                    J.obj("threadId", id, "includeTurns", true)),
                                            "thread"),
                                    "turns");
                    turn = turns.optJSONObject(turns.length() - 1);
                    String status = J.s(turn, "status");
                    if ("completed".equals(status) || "failed".equals(status)) break;
                }
                check(
                        "completed".equals(J.s(turn, "status"))
                                && OfflineToolCall101.successfulCommand(J.array(turn, "items"))
                                && fixture.requests.size() == 2,
                        "app-server SDK via real tool host");
            }
        }
    }

    public static void main(String[] a) throws Exception {
        File temp = Files.createTempDirectory("pc110-").toFile(), r = new File(a[0]);
        File dl = Files.createTempDirectory(Paths.get(a[1]), "pc110-public-").toFile();
        try {
            NativeKit k = kit(temp, dl, r);
            File p = k.project("Android 36");
            AndroidSdk sdk = k.layer.sdk;
            Profile cfg =
                    new Profile(
                                    "https://pocketcode.local/v1",
                                    "gpt-6.3-astra",
                                    "low",
                                    false,
                                    false,
                                    false)
                            .options("workspace-write", "never", 200000, 0);
            for (Map.Entry<String, String> e : Scaffolds.files(1).entrySet())
                NativeKit.write(new File(p, e.getKey()), e.getValue());
            File md = new File(p, "AGENTS.md");
            NativeKit.write(
                    md,
                    "manual text\n"
                            + AgentContract.START
                            + "\nPASS · aapt2 旧\n"
                            + AgentContract.END
                            + "\nfooter\n");
            doctor(k, p, false);
            check(
                    AgentContract.sync(k, p, cfg, false)
                            && !AgentContract.read(p).contains("PASS · aapt2")
                            && AgentContract.read(p).contains("footer"),
                    "remove outdated PASS and retain manual text");
            check(!AgentContract.sync(k, p, cfg, false), "unchanged environment idempotent");
            NativeKit.write(md, AgentContract.read(p).replace("NOT_INSTALLED", "PASS · aapt2"));
            check(
                    AgentContract.sync(k, p, cfg, false)
                            && !AgentContract.read(p).contains("PASS · aapt2"),
                    "changed body invalidates stamp");
            check(AgentContract.sync(k, p, cfg, true), "permission switch refreshes block");
            check(
                    AgentContract.sync(k, p, cfg.withWrite(false), true),
                    "sandbox change refreshes block");
            long start = System.nanoTime();
            install(k, a[2]);
            proof.put("installAndSelfTestMs", (System.nanoTime() - start) / 1000000);
            File active = sdk.active(), root = active.getParentFile();
            check(
                    active.getName().equals("A") && RuntimeLayer.sealed(active),
                    "A sealed after verified self-test");
            check(
                    AgentContract.sync(k, p, cfg, false)
                            && AgentContract.read(p).contains("PASS · android.jar"),
                    "SDK activation refreshes block");
            boolean refused = false;
            try {
                sdk.install(k, new ByteArrayInputStream(new byte[] {80, 75}));
            } catch (IOException e) {
                refused = true;
            }
            check(
                    refused
                            && sdk.active().equals(active)
                            && RuntimeLayer.pointer(root).equals("A"),
                    "truncated import preserves A");
            SdkDownload request = new SdkDownload(k, true, x -> {});
            request.cancel();
            refused = false;
            try {
                sdk.publish(k, request);
            } catch (InterruptedIOException e) {
                refused = true;
            }
            check(refused && sdk.active().equals(active), "cancelled download never publishes");
            task(k, p, cfg);
            NativeKit.Result shell =
                    NativeKit.collect(
                            k.start(
                                    "/system/bin/sh",
                                    Arrays.asList("build.sh"),
                                    p,
                                    k.home,
                                    null,
                                    false,
                                    SAFE),
                            120000);
            if (shell.code != 0) System.err.println(shell.output + shell.stderr);
            check(
                    shell.code == 0 && new File(p, "out/demo.apk").length() > 0,
                    "sh build.sh on public storage");
            try (java.util.stream.Stream<Path> files = Files.walk(p.toPath())) {
                check(
                        files.noneMatch(
                                f -> Files.isSymbolicLink(f) || f.toString().endsWith(".p12")),
                        "no signing store or symlink exported");
            }
            doctor(k, p, true);
            JSONObject build = SdkBuild.check(k, new File(a[3]));
            proof.put("build", build);
            check(
                    build.getBoolean("verifiedV2")
                            && !build.getBoolean("hostPath")
                            && build.getJSONArray("steps").length() == 12,
                    "isolated APK build, alignment and v2 verify");
            install(k, a[2]);
            File b = sdk.active();
            check(b.getName().equals("B") && RuntimeLayer.sealed(b), "B atomically published");
            NativeKit.write(new File(b, AndroidSdk.PLATFORM), "broken");
            File stage = new File(root, ".stage-half");
            NativeKit.write(new File(stage, "download.part"), "short");
            NativeKit restart = kit(temp, dl, r);
            check(
                    restart.layer.sdk.active().equals(active)
                            && !stage.exists()
                            && RuntimeLayer.pointer(root).equals("A"),
                    "cold rollback to A and clean staging");
            Path extra = new File(active, AndroidSdk.BUILD + "/unlisted").toPath();
            Files.createSymbolicLink(extra, md.toPath());
            refused = false;
            try {
                restart.layer.sdk.validate(restart);
            } catch (IOException changed) {
                refused = true;
            }
            check(
                    refused && restart.layer.sdk.active() == null && md.isFile(),
                    "reject unregistered PATH link");
            Files.delete(extra);
            Files.delete(new File(active, AndroidSdk.PLATFORM).toPath());
            restart = kit(temp, dl, r);
            check(
                    restart.layer.sdk.status() == Status.MISSING_PLATFORM_ASSET
                            && restart.layer.sdk.active() == null,
                    "missing platform prevents false PASS");
            check(
                    restart.runEnv(p, SAFE, "git", "--version").code == 0,
                    "core stays usable without SDK");
            check(
                    AgentContract.sync(restart, p, cfg, false)
                            && AgentContract.read(p).contains("MISSING_PLATFORM_ASSET"),
                    "downgrade managed capability on corruption");
            File core = restart.layer.active();
            NativeKit.write(new File(core, "complete"), "partial");
            restart = kit(temp, dl, r);
            check(
                    RuntimeLayer.sealed(restart.layer.active()),
                    "incomplete core is rebuilt on cold start");
            proof.put("providerTraffic", false)
                    .put("checks", names.size())
                    .put("names", new JSONArray(names));
            System.out.println(proof.toString(2));
        } finally {
            Workspaces.purgeStage(dl);
            Workspaces.purgeStage(temp);
        }
    }
}
