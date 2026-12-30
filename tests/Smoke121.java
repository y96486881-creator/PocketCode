package dev.spike.codex;

import org.json.*;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;

public class Smoke121 {
    static final List<String> names = new ArrayList<>();

    static void ok(boolean value, String label) {
        if (!value || names.contains(label)) throw new AssertionError(label);
        names.add(label);
    }

    interface Action {
        void run() throws Exception;
    }

    static void reject(Action task, String label) throws Exception {
        try {
            task.run();
        } catch (IOException blocked) {
            ok(true, label);
            return;
        }
        throw new AssertionError(label);
    }

    static void done() {
        System.out.println(
                J.obj(
                        "names",
                        new JSONArray(names),
                        "checks",
                        names.size(),
                        "providerTraffic",
                        false));
    }

    static void schedule(File dir) throws Exception {
        SessionState s = new SessionState();
        Outbox q = s.outbox;
        ok(Outbox.mode(false, true, true, "t") == Outbox.Mode.STEER, "native steer default");
        ok(Outbox.mode(true, true, true, "t") == Outbox.Mode.QUEUE, "queue preference");
        ok(Outbox.mode(false, false, false, "cli") == Outbox.Mode.QUEUE, "CLI waits");
        ok(Outbox.mode(false, true, true, "") == Outbox.Mode.QUEUE, "startup cannot steer");
        Outbox.Message first = q.offer("follow", Outbox.Mode.STEER);
        ok(q.busy() && q.offer("double", Outbox.Mode.STEER) == null, "one steer in flight");
        ok(
                q.resolve(first, true) && !q.resolve(first, false) && q.size() == 0,
                "late callbacks ignored");
        Outbox.Message next = q.offer("retry", Outbox.Mode.STEER);
        ok(q.resolve(next, false) && q.paused && q.next() == null, "no retry on ambiguous RPC");
        q.paused = false;
        ok(q.revoke(next) && !q.revoke(next), "revoke by identity");
        for (int i = 0; i < Outbox.LIMIT; i++) q.offer("same", Outbox.Mode.QUEUE);
        ok(q.size() == 8 && q.offer("overflow", Outbox.Mode.QUEUE) == null, "queue limit");
        Outbox.Message head = q.next();
        q.revoke(q.items().get(1));
        ok(head == q.next() && q.size() == 7, "duplicates preserve order");
        String id = "00000000000000000000000000000121";
        JSONObject record = PhoneEvents.save(s, id, "scope", "project", "title", true);
        HistoryStore.persist(dir, J.put(record, "draft", "保留\n草稿"));
        JSONObject stored = HistoryStore.read(new File(dir, id + ".json"));
        SessionState restored = new SessionState();
        PhoneEvents.restore(restored, stored);
        ok(J.s(stored, "draft").equals("保留\n草稿"), "private history draft roundtrip");
        ok(
                restored.outbox.paused
                        && restored.outbox.size() == 7
                        && restored.outbox.next() == null,
                "restore never auto-sends");
        restored.clear("");
        ok(restored.outbox.size() == 0, "session isolation");
        JSONObject request =
                NativeRpc.steer("th", "tu", J.arr(J.obj("type", "text", "text", "hi")));
        ok(
                request.length() == 3 && J.s(request, "expectedTurnId").equals("tu"),
                "guarded turn contract");
    }

    static void focus() {
        StepFocus f = new StepFocus();
        f.update("a", false, 0);
        f.update("b", false, 1000000000L);
        f.update("a", false, 2000000000L);
        ok(f.current().equals("b"), "old output cannot steal focus");
        f.update("b", false, 3000000000L);
        ok(f.timing(4000000000L).equals("已用 3 秒 · 静默 1 秒"), "elapsed and silent clocks");
        f.update("b", true, 5);
        f.update("b", false, 6);
        ok(f.current().equals("a"), "finish restores only live sibling");
        SessionState s = new SessionState();
        s.clear("thread");
        s.start("one");
        TimelineWindow w = new TimelineWindow(true);
        for (String key : Arrays.asList("a", "b"))
            s.event(
                    "item/started",
                    J.obj(
                            "threadId",
                            "thread",
                            "turnId",
                            "one",
                            "item",
                            J.obj(
                                    "type",
                                    "commandExecution",
                                    "id",
                                    key,
                                    "command",
                                    "a very long command")));
        w.sync(s, true);
        ok(
                w.count() == 2
                        && w.autoExpanded("b")
                        && !w.autoExpanded("a")
                        && w.position("a") < 0,
                "only current card expanded");
        w.toggle("one");
        w.sync(s, false);
        s.event(
                "turn/completed",
                J.obj("threadId", "thread", "turn", J.obj("id", "one", "status", "interrupted")));
        w.sync(s, false);
        ok(
                w.group(w.key(0)) != null
                        && !w.expanded("one")
                        && w.position("a") < 0
                        && s.focus.current().isEmpty(),
                "interrupted turn folds");
        s.clear("thread");
        s.start("two");
        s.event(
                "item/started",
                J.obj(
                        "threadId",
                        "thread",
                        "turnId",
                        "two",
                        "item",
                        J.obj(
                                "type",
                                "fileChange",
                                "id",
                                "step",
                                "changes",
                                J.arr(J.obj("path", "a.txt")))));
        w.sync(s, true);
        ok(w.autoExpanded("step") && s.phase().contains("文件"), "file in progress");
        s.event(
                "item/completed",
                J.obj(
                        "threadId",
                        "thread",
                        "turnId",
                        "two",
                        "item",
                        J.obj(
                                "id",
                                "process",
                                "type",
                                "agentMessage",
                                "phase",
                                "commentary",
                                "text",
                                "progress")));
        s.event(
                "item/completed",
                J.obj(
                        "threadId",
                        "thread",
                        "turnId",
                        "two",
                        "item",
                        J.obj("id", "plan", "type", "plan", "text", "step list")));
        s.event(
                "item/completed",
                J.obj(
                        "threadId",
                        "thread",
                        "turnId",
                        "two",
                        "item",
                        J.obj("id", "reply", "type", "agentMessage", "text", "done")));
        s.event(
                "turn/completed",
                J.obj("threadId", "thread", "turn", J.obj("id", "two", "status", "completed")));
        w.sync(s, false);
        ok(
                w.count() == 4
                        && w.group(w.key(0)).summary().contains("1 文件")
                        && w.key(1).equals("process") && w.group(w.key(2)) != null && w.key(3).equals("reply"),
                "progress and final answer stay outside the step group");
        SessionState history = new SessionState();
        PhoneEvents.restore(
                history, PhoneEvents.save(s, "local", "scope", "workspace", "title", false));
        w.sync(history, true);
        ok(
                w.count() == 4
                        && w.position("process") == 1
                        && w.position("plan") < 0
                        && w.group(w.key(2)) != null && w.key(3).equals("reply"),
                "restored progress stays visible with the plan folded");
        w.toggle("two");
        w.toggleGroup(w.header("plan"));
        w.sync(history, false);
        ok(
                w.position("process") >= 0 && w.position("plan") >= 0 && w.position("step") >= 0,
                "capsule reveals process on demand");
    }

    static ByteArrayInputStream bytes(String text) throws Exception {
        return new ByteArrayInputStream(text.getBytes("UTF-8"));
    }

    static void files(File tmp) throws Exception {
        File root = NativeKit.dir(new File(tmp, "project"));
        Set<String> keys = Collections.singleton("fixture-secret");
        for (String path :
                Arrays.asList(
                        "../over",
                        "/absolute",
                        "dir/path",
                        "x\\y",
                        ".git",
                        ".env.local",
                        "auth.json",
                        "private.pem",
                        "dir:bad",
                        ".pocketcode_copy",
                        "x\u202e")) {
            reject(
                    () -> SingleFile.receive(root, tmp, path, bytes("a"), keys),
                    "reject file #" + names.size());
        }
        String nested = "a".repeat(65532) + "fixture-secret";
        reject(
                () -> SingleFile.receive(root, tmp, "unsafe.txt", bytes(nested), keys),
                "secret across blocks");
        ok(!new File(root, "unsafe.txt").exists(), "no unverified file published");
        reject(
                () -> SingleFile.copy(bytes("1234"), new ByteArrayOutputStream(), 3, keys),
                "stream budget even without declared size");
        Path symlink = new File(root, "link").toPath();
        Files.createSymbolicLink(symlink, tmp.toPath());
        reject(() -> SingleFile.receive(root, tmp, "link", bytes("a"), keys), "link refused");
        File binary = SingleFile.receive(root, tmp, "asset.bin", bytes("a\0b"), keys);
        ok(binary.length() == 3, "binary roundtrip");
        reject(() -> SingleFile.open(root, "asset.bin", keys), "binary cannot edit");
        reject(
                () -> SingleFile.receive(root, tmp, "asset.bin", bytes("new"), keys),
                "no overwrite");
        File note = SingleFile.receive(root, tmp, "笔记.txt", bytes("old"), keys);
        SingleFile edit = SingleFile.open(root, note.getName(), keys);
        reject(() -> edit.save(root, "fixture-secret", keys), "no key in edit");
        edit.save(root, "新版本", keys);
        ok(NativeKit.readFile(note, 100).equals("新版本"), "atomic UTF8 save");
        reject(() -> edit.save(root, "again", keys), "stale save refused");
        reject(() -> SingleFile.snapshot(root, tmp, "asset.bin", keys), "only out shared");
        File out = NativeKit.dir(new File(root, "out"));
        for (String name : Arrays.asList("a.zip", "a.apk", "a.html")) {
            File src = new File(out, name);
            NativeKit.write(src, "original");
            File snapshot = SingleFile.snapshot(root, tmp, "out/" + name, keys);
            NativeKit.write(src, "updated");
            ok(
                    NativeKit.readFile(snapshot, 100).equals("original")
                            && !SingleFile.mime(name).equals("application/octet-stream"),
                    "share frozen " + name);
        }
        int port;
        try (PreviewServer server = new PreviewServer(root, "out/a.html")) {
            port = server.port();
            URL url = new URL(server.url);
            try (InputStream in = url.openStream()) {
                ok(
                        new String(in.readAllBytes(), "UTF-8").equals("updated"),
                        "local browser preview");
            }
            ok(
                    ((HttpURLConnection) new URL(url, "/a.html").openConnection()).getResponseCode()
                            == 404,
                    "random path required");
            ok(
                    ((HttpURLConnection) new URL(url, "%2E%2E/asset.bin").openConnection())
                                    .getResponseCode()
                            == 404,
                    "preview traversal blocked");
        }
        final int closedPort = port;
        reject(
                () -> {
                    try (Socket socket = new Socket()) {
                        socket.connect(new InetSocketAddress("127.0.0.1", closedPort), 500);
                    }
                },
                "preview listener closed after requests");
        try (PreviewServer unused = new PreviewServer(root, "out/a.html")) {
            port = unused.port();
        }
        try (ServerSocket socket = new ServerSocket()) {
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress("127.0.0.1", port));
            ok(socket.isBound(), "preview port reusable");
        }
        File big = new File(root, "big");
        try (RandomAccessFile r = new RandomAccessFile(big, "rw")) {
            r.setLength(49L * 1024 * 1024);
        }
        reject(() -> Workspaces.checkPublicSize(root), "public oversized preflight");
    }

    public static void main(String[] args) throws Exception {
        File tmp = Files.createTempDirectory("smoke121").toFile().getCanonicalFile();
        try {
            schedule(tmp);
            focus();
            files(tmp);
            String why =
                    Workspaces.gitReason(
                            "add",
                            new NativeKit.Result(
                                    128,
                                    "",
                                    "fatal: index.lock " + new URI("https","u:pw","pocketcode.local",-1,"/sample",null,null)));
            ok(
                    why.contains("index.lock") && !why.contains(":pw"),
                    "true Git stderr with URL redacted");
            NativeKit kit = new NativeKit(tmp, tmp, tmp, null);
            List<String> issues = new ArrayList<>();
            Workspaces local =
                    new Workspaces(
                            kit,
                            (cwd, env, argv) -> {
                                throw new IOException("full disk");
                            });
            ok(
                    local.automatic(kit.project("Disk"), true, "test", issues::add).isEmpty()
                            && issues.get(0).contains("full disk"),
                    "automatic checkpoint degrades");
            for (String url :
                    Arrays.asList(
                            "http://pocketcode.local/x/y",
                            new URI("https","u:t","pocketcode.local",-1,"/x/y",null,null).toString(),
                            "https://pocketcode.local/x/y?t=abc",
                            "file:/test"))
                reject(() -> GitImport.remote(url), "unsafe git url #" + names.size());
            String[] git = GitImport.cloneArgs("https://pocketcode.local/org/project");
            ok(
                    Arrays.asList(git).contains("http.followRedirects=false")
                            && !Arrays.toString(git).contains("fixture-secret"),
                    "git auth not in argv");
            Map<String, String> env = new HashMap<>();
            for (String k :
                    new String[] {
                        "CODEX_PHONE_KEY",
                        "OPENAI_API_KEY",
                        "GH_TOKEN",
                        "GIT_ASKPASS",
                        "PC_GIT_AUTH",
                        "HTTP_PROXY",
                        ToolchainProbe.ALLOW_SU
                    }) env.put(k, "sensitive");
            LocalCommand.scrub(env);
            ok(
                    !env.containsValue("sensitive") && env.get("PIP_NO_INDEX").equals("1"),
                    "command scrub and offline");
            String output = LocalCommand.output(bytes("v".repeat(100000)));
            ok(output.contains("截断") && output.length() < 66000, "bounded terminal");
            for (int api = 26; api <= 36; api++)
                ok(
                        TaskNotification.progressStyle(api, false) == (api == 36)
                                && !TaskNotification.progressStyle(api, true),
                        "notification gate " + api);
            done();
        } finally {
            Workspaces.purgeStage(tmp);
        }
    }
}
