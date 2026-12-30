package dev.spike.codex;

import com.sun.net.httpserver.HttpServer;

import org.json.*;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

public class Native121 {
    static void steer(String[] args) throws Exception {
        File rt = new File(args[0]), home = new File(args[1]);
        home.mkdirs();
        NativeKit k =
                new NativeKit(
                        home,
                        home,
                        new File(rt, "arm64-v8a"),
                        n -> new FileInputStream(new File(rt, n)));
        k.prepare();
        File p = k.project("Lab"), h = k.profile("01010101010101010101010101010101");
        CountDownLatch entered = new CountDownLatch(1),
                release = new CountDownLatch(1),
                second = new CountDownLatch(1);
        List<String> requests = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 4);
        server.createContext(
                "/v1/responses",
                exchange -> {
                    try {
                        requests.add(new String(exchange.getRequestBody().readAllBytes(), "UTF-8"));
                        if (requests.size() == 1) {
                            entered.countDown();
                            release.await(8, TimeUnit.SECONDS);
                        } else second.countDown();
                        byte[] data = OfflineCheck.Fixture.sse().getBytes("UTF-8");
                        exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                        exchange.sendResponseHeaders(200, data.length);
                        exchange.getResponseBody().write(data);
                    } catch (Exception e) {
                    } finally {
                        exchange.close();
                    }
                });
        server.start();
        Profile cfg =
                new Profile(
                        "https://pocketcode.local/v1",
                        "gpt-5.4",
                        "medium",
                        true,
                        false,
                        false,
                        "phone",
                        "Phone",
                        0,
                        0,
                        true,
                        true);
        NativeKit.write(
                new File(h, "config.toml"),
                cfg.toml()
                        .replace(
                                cfg.base,
                                "http://127.0.0.1:" + server.getAddress().getPort() + "/v1"));
        try (NativeRpc rpc = new NativeRpc(k, p, h, OfflineCheck.DUMMY, ToolchainProbe.SAFE)) {
            String id =
                    rpc.call("thread/start", cfg.attachment(p, ""))
                            .getJSONObject("thread")
                            .getString("id");
            String turn =
                    rpc.call("turn/start", cfg.turn(id, "marker-first"))
                            .getJSONObject("turn")
                            .getString("id");
            ok(entered.await(8, TimeUnit.SECONDS), "steer during first request");
            for (String t : new String[] {"other", turn})
                try {
                    JSONObject resp =
                            rpc.call(
                                    "turn/steer",
                                    NativeRpc.steer(
                                            id,
                                            t,
                                            cfg.turn(
                                                            id,
                                                            "marker-steered-"
                                                                    + (t.equals(turn)
                                                                            ? "yes"
                                                                            : "no"))
                                                    .getJSONArray("input")));
                    ok(
                            t.equals(turn) && turn.equals(resp.optString("turnId")),
                            "accepted current turn");
                } catch (IOException ex) {
                    ok(
                            t.equals("other") && ex.getMessage().contains("-32600"),
                            "stale turn rejected");
                }
            release.countDown();
            ok(second.await(8, TimeUnit.SECONDS), "second synthetic request");
            ok(
                    !requests.get(0).contains("marker-steered-")
                            && requests.get(1).contains("marker-steered-yes")
                            && !requests.get(1).contains("marker-steered-no"),
                    "accepted message in next request only");
        } finally {
            release.countDown();
            server.stop(0);
        }
    }

    static void ok(boolean condition, String name) {
        Smoke121.ok(condition, name);
    }

    static NativeKit.Result run(NativeKit kit, File root, String exe, String... args)
            throws Exception {
        NativeKit.Result result = kit.run(root, exe, args);
        if (result.code != 0)
            throw new AssertionError(
                    exe + " exit " + result.code + " " + J.tail(result.stderr, 350));
        return result;
    }

    static void offline(NativeKit kit, File project) throws Exception {
        for (String tool : new String[] {"diff", "patch", "zip", "unzip", "tar"}) {
            ok(
                    java.nio.file.Files.isSameFile(
                            new File(kit.bin, tool).toPath(),
                            new File(kit.nativeDir, "libmanager.so").toPath()),
                    "managed " + tool);
        }
        NativeKit.write(new File(project, "a.txt"), "left\n");
        NativeKit.write(new File(project, "b.txt"), "right\n");
        NativeKit.Result diff = kit.run(project, "diff", "-u", "a.txt", "b.txt");
        ok(diff.code == 1 && diff.output.contains("+right"), "diff status and hunk");
        NativeKit.write(
                new File(project, "fix.diff"),
                "--- a/a.txt\n+++ b/a.txt\n@@ -1 +1 @@\n-left\n+fixed\n");
        run(kit, project, "patch", "--dry-run", "-p1", "-i", "fix.diff");
        ok(NativeKit.readFile(new File(project, "a.txt"), 100).equals("left\n"), "patch dry run");
        run(kit, project, "patch", "-p1", "-i", "fix.diff");
        ok(NativeKit.readFile(new File(project, "a.txt"), 100).equals("fixed\n"), "patch applies");
        run(kit, project, "zip", "pair.zip", "a.txt", "b.txt");
        run(kit, project, "unzip", "pair.zip", "-d", "pair");
        ok(
                NativeKit.readFile(new File(project, "pair/a.txt"), 100).equals("fixed\n"),
                "ZIP round trip");
        run(kit, project, "tar", "-cf", "pair.tar", "pair");
        ok(run(kit, project, "tar", "-tf", "pair.tar").output.contains("a.txt"), "tar list");
        String env = new LocalCommand().run(kit, project, "env");
        ok(
                env.contains("退出码 0")
                        && !env.contains("CODEX_")
                        && !env.contains("OPENAI_")
                        && !env.contains("PC_GIT_AUTH")
                        && env.contains("GIT_ALLOW_PROTOCOL=file"),
                "real shell clean env");
        String stdout = new LocalCommand().run(kit, project, "echo command-ok");
        ok(stdout.contains("command-ok"), "shell without model");
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            server.setSoTimeout(400);
            String denied =
                    new LocalCommand()
                            .run(
                                    kit,
                                    project,
                                    "python3 -c 'import"
                                        + " socket;socket.create_connection((\"127.0.0.1\","
                                            + server.getLocalPort()
                                            + "))'");
            ok(
                    denied.contains("仅支持基础命令") || denied.contains("PermissionError"),
                    "network command rejected");
            try (Socket s = server.accept()) {
                throw new AssertionError("unexpected connection");
            } catch (SocketTimeoutException expected) {
                ok(true, "terminal no listener traffic");
            }
        }
        NativeKit.write(new File(project, "long.txt"), "v".repeat(98000));
        String output = new LocalCommand().run(kit, project, "cat long.txt");
        ok(output.contains("截断") && output.length() < 66000, "real output capped");
        LocalCommand cancel = new LocalCommand();
        FutureTask<String> running = new FutureTask<>(() -> cancel.run(kit, project, "sleep 45"));
        new Thread(running).start();
        Thread.sleep(1200);
        cancel.close();
        ok(running.get(6, TimeUnit.SECONDS).contains("已中止"), "cancel running group and exit");
        ok(
                kit.temp.listFiles(f -> f.getName().startsWith("local-")).length == 0,
                "scratch reclaimed");
        Map<String, String> auth = GitImport.auth("fixture", "test-only");
        NativeKit.Result config = runConfig(kit, project, auth);
        ok(
                config.code == 0 && auth.get("PC_GIT_AUTH").equals(config.output.trim()),
                "bundled git reads one-time header from environment");
        ok(
                !new File(project, ".git-credentials").exists()
                        && !new File(kit.home, ".git-credentials").exists(),
                "no persisted credentials");
    }

    static NativeKit.Result runConfig(NativeKit k, File p, Map<String, String> env)
            throws Exception {
        return k.runEnv(
                p,
                env,
                "git",
                "--config-env=http.extraHeader=PC_GIT_AUTH",
                "config",
                "--get",
                "http.extraHeader");
    }

    public static void main(String[] args) throws Exception {
        File rt = new File(args[0]),
                home =
                        java.nio.file.Files.createTempDirectory("native121")
                                .toFile()
                                .getCanonicalFile();
        try {
            steer(new String[] {args[0], home.getPath()});
            NativeKit k =
                    new NativeKit(
                            home,
                            home,
                            new File(rt, "arm64-v8a"),
                            n -> new FileInputStream(new File(rt, n)));
            k.prepare();
            offline(k, k.project("Offline"));
            File pub =
                    java.nio.file.Files.createTempDirectory(new File(args[1]).toPath(), "pc121-")
                            .toFile()
                            .getCanonicalFile();
            try {
                File project = NativeKit.dir(new File(pub, "Large"));
                try (RandomAccessFile large =
                        new RandomAccessFile(new File(project, "large.bin"), "rw")) {
                    large.setLength(60 * 1024 * 1024);
                }
                NativeKit shared = new NativeKit(k, "01010101010101010101010101010101", pub, false);
                List<String> issues = new ArrayList<>();
                long start = System.nanoTime();
                String ref = new Workspaces(shared).automatic(project, true, "test", issues::add);
                ok(
                        ShadowGit.valid(ref) && issues.isEmpty()
                                && new Workspaces(shared).shadow(project).git("ls-tree",ref).isEmpty()
                                && new File(project,"large.bin").length()==60*1024*1024
                                && !new File(project, ".git").exists()
                                && System.nanoTime() - start < 4_000_000_000L,
                        "large public file skipped before private git add");
                File fresh = NativeKit.dir(new File(pub, "Fresh"));
                NativeKit.write(new File(fresh, "note.txt"), "safe");
                Workspaces work = new Workspaces(shared);
                String saved = work.autoCheckpoint(fresh, "first");
                ok(
                        !saved.isEmpty()
                                && !new File(fresh,".git").exists()
                                && work.shadow(fresh).git("show",saved+":note.txt").equals("safe")
                                && !work.shadow(fresh).dir.toPath().startsWith(pub.toPath()),
                        "initial public checkpoint stores verified private tree");
                File blocked = NativeKit.dir(new File(pub, "Blocked"));
                NativeKit.write(new File(blocked,"note.txt"),"safe");
                Workspaces broken =
                        new Workspaces(
                                shared,
                                (cwd, env, argv) -> {
                                    if (Arrays.asList(argv).contains("add")) throw new IOException("add timeout");
                                    return work.gitWithEnv(cwd, env, argv);
                                });
                issues.clear();
                String missing = broken.automatic(blocked, true, "timeout", issues::add);
                ok(
                        missing.isEmpty()
                                && issues.get(0).contains("add timeout")
                                && !new File(blocked, ".git").exists()
                                && !new File(work.shadow(blocked).dir,"index.lock").exists()
                                && work.shadow(blocked).list().isEmpty()
                                && shared.temp.listFiles(f -> f.getName().startsWith("git-init-"))
                                                .length
                                        == 0,
                        "failed index leaves no shared repository or stale lock");
            } finally {
                Workspaces.purgeStage(pub);
            }
            Smoke121.done();
        } finally {
            Workspaces.purgeStage(home);
        }
    }
}
