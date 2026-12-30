package dev.spike.codex;

import org.json.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public final class Smoke100 {
    static final List<String> names = new ArrayList<>();

    static void check(boolean b, String name) {
        if (!b) throw new AssertionError(name);
        names.add(name);
    }

    interface Task {
        void run() throws Exception;
    }

    static void deny(Task op, String name) throws Exception {
        try {
            op.run();
            throw new AssertionError(name);
        } catch (IOException | IllegalArgumentException expected) {
            names.add(name);
        }
    }

    static File put(File root, String path, String value) throws Exception {
        File f = new File(root, path);
        NativeKit.write(f, value);
        return f;
    }

    static String read(File f) throws Exception {
        return NativeKit.readFile(f, 100000);
    }

    static void apk(File dir) throws Exception {
        File root = NativeKit.dir(new File(dir, "apk"));
        File f = put(root, "out/编译 1.apk", "PK");
        check(ApkFile.checked(root, "out/编译 1.apk", "r").equals(f), "single APK allowed");
        put(root, "bad.apk", "PK");
        put(root, "out/d/nested.apk", "PK");
        put(root, "out/a.txt", "PK");
        int n = 0;
        for (String path :
                Arrays.asList(
                        "../bad.apk",
                        "out/../bad.apk",
                        "out//bad.apk",
                        "out/d/nested.apk",
                        "out/a.txt",
                        "out/%2e%2e%2fbad.apk",
                        "out/missing.apk",
                        "out/编译 1.apk?x",
                        "out/编译 1.apk#f",
                        "out/..\\bad.apk",
                        f.getPath(),
                        "bad.apk"))
            deny(() -> ApkFile.checked(root, path, "r"), "invalid APK path " + (++n));
        for (String mode : Arrays.asList("w", "rw", "rwt", "wa"))
            deny(() -> ApkFile.checked(root, "out/编译 1.apk", mode), "write rejected " + mode);
        Files.createSymbolicLink(new File(root, "out/link.apk").toPath(), f.toPath());
        deny(() -> ApkFile.checked(root, "out/link.apk", "r"), "APK symlink");
        File shadow = NativeKit.dir(new File(dir, "shadow"));
        Files.createSymbolicLink(new File(shadow, "out").toPath(), f.getParentFile().toPath());
        deny(() -> ApkFile.checked(shadow, "out/编译 1.apk", "r"), "output directory symlink");
        File alias = new File(dir, "alias");
        Files.createSymbolicLink(alias.toPath(), root.toPath());
        deny(() -> ApkFile.checked(alias, "out/编译 1.apk", "r"), "project symlink");
    }

    static NativeKit.Result git(File root, Map<String, String> env, String... argv)
            throws Exception {
        List<String> args = new ArrayList<>();
        args.add("git");
        Collections.addAll(args, argv);
        ProcessBuilder p = new ProcessBuilder(args).directory(root);
        if (env != null) p.environment().putAll(env);
        for (String who : Arrays.asList("AUTHOR", "COMMITTER")) {
            p.environment().put("GIT_" + who + "_NAME", "QA");
            p.environment().put("GIT_" + who + "_EMAIL", "team@pocketcode.local");
        }
        Process child = p.start();
        String text = new String(child.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        String err = new String(child.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
        return new NativeKit.Result(child.waitFor(), text, err);
    }

    static void review(File dir) throws Exception {
        NativeKit k = new NativeKit(dir, dir, dir, null);
        NativeKit.dir(k.temp);
        Workspaces work = new Workspaces(k, Smoke100::git);
        File root = k.project("Demo");
        String path = "src/中 [a].txt";
        File f = put(root, path, "committed"),
                deleted = put(root, "gone.txt", "original"),
                other = put(root, "other", "base");
        work.init(root);
        NativeKit.write(f, "manual\n");
        String ref = work.autoCheckpoint(root, "before");
        NativeKit.write(f, "ai edit\n");
        NativeKit.write(other, "other edit");
        Files.delete(deleted.toPath());
        File extra = put(root, "new.txt", "new");
        Map<String, String> redo = new LinkedHashMap<>();
        FileReview rev = new FileReview(work, root, ref, redo);
        check(
                rev.paths.size() == 4 && rev.paths.contains(path),
                "NUL path enumeration, spaces and wildcards");
        check(
                rev.patch(path).contains("-manual") && rev.patch(path).contains("+ai edit"),
                "pre-turn diff");
        deny(() -> rev.apply("../other"), "reject outside path");
        String backup = rev.apply(path);
        redo.put(path, backup);
        check(
                read(f).equals("manual\n") && read(other).equals("other edit"),
                "single file to exact prior worktree");
        check(
                work.shadow(root).git("show", backup + ":" + path).equals("ai edit\n"),
                "protection snapshot before change");
        check(work.git(root, "diff", "--cached", "--name-only").isEmpty(), "staging unchanged");
        FileReview r2 = new FileReview(work, root, ref, redo);
        check(r2.patch(path).contains("ai edit"), "undo offers redo diff");
        r2.apply(path);
        check(read(f).equals("ai edit\n"), "redo modified");
        redo.clear();
        String added = new FileReview(work, root, ref, redo).apply("new.txt");
        check(!extra.exists() && read(other).equals("other edit"), "undo creation only");
        redo.put("new.txt", added);
        new FileReview(work, root, ref, redo).apply("new.txt");
        check(read(extra).equals("new"), "redo creation");
        redo.clear();
        new FileReview(work, root, ref, redo).apply("gone.txt");
        check(read(deleted).equals("original"), "undo deletion");
        FileReview stale = new FileReview(work, root, ref, redo);
        NativeKit.write(f, "late edit");
        deny(() -> stale.apply(path), "concurrent edit rejected");
        check(read(f).equals("late edit"), "late edit retained");
        work.git(root, "add", "--", "other");
        deny(() -> new FileReview(work, root, ref, redo).apply("other"), "staged file protected");
        Files.createSymbolicLink(new File(root, "alias").toPath(), f.toPath());
        deny(
                () -> new FileReview(work, root, ref, redo).apply("alias"),
                "symlink rollback rejected");
        check(work.git(root, "rev-list", "--count", "HEAD").trim().equals("1"), "unchanged branch");
        deny(() -> new FileReview(work, root, "--bad", redo), "invalid revision");
        for (int i = 1; i <= 3; i++) {
            File created = Scaffolds.create(work, "Template" + i, i);
            check(
                    new File(created, "AGENTS.md").isFile()
                            && work.git(created, "status", "--porcelain").isEmpty(),
                    "template initial commit " + i);
        }
        deny(() -> Scaffolds.create(work, "Template1", 0), "no template overwrite");
    }

    static void map(File root) throws Exception {
        String[] path = {"a.java", "b.kt", "c.py", "d.js", "e.ts", "f.go"};
        String[] code = {
            "public final class Alpha {\n public void fire() {}",
            "data class Beta(val n:Int)",
            "async def gamma():",
            "export const delta=()=>1",
            "export interface Epsilon {}",
            "func (m *M) Move() {}"
        };
        List<String> paths = new ArrayList<>(Arrays.asList(path));
        for (int i = 0; i < path.length; i++) put(root, path[i], code[i]);
        for (String skip :
                Arrays.asList(
                        ".git/config.py",
                        "nested/node_modules/a.js",
                        ".env.py",
                        "dist/z.ts",
                        "out/y.kt",
                        "big.java",
                        "bin.go")) {
            paths.add(skip);
            put(
                    root,
                    skip,
                    skip.equals("bin.go")
                            ? "\0"
                            : skip.equals("big.java") ? "x".repeat(100000) : "class Private");
        }
        String main = RepoMap.render(root, paths, 2000);
        check(
                main.split("\n").length == 6,
                "map skips hidden, vendor, build, binary and large files");
        for (String name :
                Arrays.asList("Alpha", "fire", "Beta", "gamma", "delta", "Epsilon", "Move"))
            check(main.contains(name), "symbol " + name);
        Collections.reverse(paths);
        check(
                RepoMap.render(root, paths, 2000).equals(main),
                "map independent of enumeration order");
        put(root, "测试.py", "def 工作(): pass");
        paths.add("测试.py");
        for (int limit : new int[] {12, 47, 1000, 1500, 2000})
            check(
                    RepoMap.bytes(RepoMap.render(root, paths, limit)) <= limit,
                    "UTF-8 budget " + limit);
        deny(() -> RepoMap.render(root, paths, 2001), "upper bound enforced");
        check(
                ContextInput.choices(paths).contains("map")
                        && ContextInput.token("map").equals("@\"map\""),
                "map mention disambiguation");
    }

    static void logs() throws Exception {
        String token = UUID.randomUUID().toString();
        String sample =
                "FATAL EXCEPTION: main\n"
                        + "Process: dev.app, PID: 4\n"
                        + "old\n"
                        + "FATAL EXCEPTION: main\n"
                        + "Process: dev.app:worker, PID: 5\n"
                        + "java.lang.Error: boom\n"
                        + "Authorization: Bearer abc\n"
                        + "at App.run(App.java:12)\n"
                        + token
                        + "\n"
                        + "user@corp.test https://192.0.2.4/test /data/user/0/dev.app/private\n"
                        + "FATAL EXCEPTION: other\n"
                        + "Process: dev.app.more, PID: 7\n"
                        + "unrelated";
        String out = CrashLogs.prepare(sample, "dev.app", Collections.singleton(token));
        check(
                out.contains("boom")
                        && out.contains("App.java:12")
                        && !out.contains("old")
                        && !out.contains("unrelated"),
                "newest exact process including subprocess");
        check(
                !out.contains(token)
                        && !out.contains("abc")
                        && !out.contains("corp.test")
                        && !out.contains("private")
                        && !out.contains("192.0.2."),
                "redact secret, auth, email, path and url");
        check(
                CrashLogs.prepare("x".repeat(18000), "", Collections.emptySet()).length()
                        <= CrashLogs.MAX,
                "crash cap");
        deny(
                () -> CrashLogs.prepare(sample, "dev.missing", Collections.emptySet()),
                "absent crash never returns others");
        check(
                !CrashLogs.valid("dev.app;id")
                        && !CrashLogs.valid("dev.a\n")
                        && CrashLogs.valid("dev.app"),
                "package grammar");
        String raw =
                CrashLogs.prepare(
                        "token=secret\n" + "sk-" + token + "\n" + "13800138000",
                        "",
                        Collections.emptySet());
        check(
                !raw.contains("secret") && !raw.contains("1380") && !raw.contains(token),
                "paste privacy");
    }

    static void mcp() throws Exception {
        Registry.Server e = new Registry.Server();
        e.name = "local";
        e.command = "node";
        e.args.add("tool.js");
        e.env.put("LANG", "C");
        String raw = new Registry("").replace(null, e);
        Registry r = new Registry(raw);
        check(r.entries.get(e.key()).enabled, "create stdio");
        check(!new Registry(r.toggle(e)).entries.get(e.key()).enabled, "toggle off");
        Registry.Server v = new Registry.Server();
        v.name = "web";
        v.url = "https://192.0.2.6/mcp";
        String edit = r.replace(e.key(), v);
        check(
                !edit.contains("tool.js") && edit.contains("https://"),
                "server transport switch removes stale fields");
        check(new Registry(edit).replace(v.key(), null).isEmpty(), "delete service");
        for (String url :
                Arrays.asList(
                        "http://192.0.2.1",
                        "https://localhost/mcp",
                        "https://127.2.3.4",
                        "https://user@192.0.2.4",
                        "https://192.0.2.6/?p=1",
                        "https://192.0.2.6:99999")) {
            v.url = url;
            deny(() -> r.replace(null, v), "unsafe endpoint " + names.size());
        }
        for (String key :
                Arrays.asList("API_KEY", "LD_PRELOAD", "CODEX_HOME", "PATH", "NODE_OPTIONS")) {
            e.env.clear();
            e.env.put(key, "bad");
            deny(() -> r.replace(e.key(), e), "reject env " + key);
        }
        deny(
                () -> Profile.validateExtraToml("[features]\ncode_mode = true"),
                "protect engine configuration");
    }

    static void metrics() throws Exception {
        PerfTelemetry.Turn t = new PerfTelemetry.Turn(0, false, false);
        JSONObject a = J.obj("id", "a", "type", "command_execution"),
                b = J.obj("id", "b", "type", "mcpToolCall");
        check(t.tool(a, false, 1000000) && !t.tool(a, false, 1500000), "deduplicate start");
        t.tool(b, false, 3000000);
        t.tool(a, true, 5000000);
        t.tool(b, true, 7000000);
        t.usage(J.obj("input_tokens", 100, "cached_input_tokens", 75), true);
        t.retries = 2;
        JSONObject row = t.finish(10000000, true);
        check(
                row.getInt("toolCalls") == 2
                        && row.getInt("toolPct") == 60
                        && row.getInt("toolMs") == 6,
                "overlap merged");
        check(row.getInt("cachePct") == 75 && row.getInt("retries") == 2, "per-turn cache retries");
        PerfTelemetry.Turn u = new PerfTelemetry.Turn(0, true, false);
        u.usage(J.obj("inputTokens", 300, "cachedInputTokens", 25), false);
        JSONObject total =
                PerfTelemetry.accumulate(
                        PerfTelemetry.accumulate(new JSONObject(), row), u.finish(20000000, true));
        check(
                total.getInt("cachePct") == 25
                        && total.getInt("toolPct") == 20
                        && total.getInt("retries") == 2,
                "weighted session metrics");
        check(
                u.tool(a, true, 50000000) && !u.task(60000000).has("toolPct"),
                "missing start not reported as zero");
        SessionState s = new SessionState();
        s.reviewRef = "test";
        s.redo.put("a", "b");
        s.recentStats = row;
        s.sessionStats = total;
        JSONObject snap = PhoneEvents.save(s, "id", "scope", "demo", "title", false);
        SessionState copy = new SessionState();
        PhoneEvents.restore(copy, snap);
        check(
                copy.reviewRef.equals("test")
                        && "b".equals(copy.redo.get("a"))
                        && copy.sessionStats.optInt("cachePct") == 25,
                "history carries stats and review state");
        copy.clear("");
        check(copy.sessionStats.length() == 0 && copy.redo.isEmpty(), "new session isolated");
    }

    public static void main(String[] args) throws Exception {
        File dir = Files.createTempDirectory("smoke100").toFile();
        try {
            apk(dir);
            review(dir);
            map(NativeKit.dir(new File(dir, "map")));
            logs();
            mcp();
            metrics();
            ToolchainProbe.Report report = new PhoneSmoke.FakeRunner().check(dir.toPath());
            for (String cmd :
                    Arrays.asList(
                            "java",
                            "javac",
                            "jar",
                            "keytool",
                            "aapt2",
                            "d8",
                            "zipalign",
                            "apksigner",
                            "gradle",
                            "kotlinc"))
                check(
                        AndroidSdk.COMMANDS.contains(cmd)?(!report.usable(cmd)&&report.status(cmd)==ToolchainProbe.Status.NOT_INSTALLED&&!ToolchainProbe.TOOLS.contains(cmd)):report.usable(cmd)&&ToolchainProbe.TOOLS.contains(cmd),
                        "capability route " + cmd);
            System.out.println(
                    J.obj("checks", names.size(), "names", new JSONArray(names)).toString(2));
        } finally {
            Workspaces.purgeStage(dir);
        }
    }
}
