package dev.spike.codex;

import dev.spike.codex.GroupChecks.*;

import org.json.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/**
 * Host regression cases use the same reducers, access rules, copy and publish functions as the app.
 */
public class Smoke130 {
    static final List<String> names = new ArrayList<>();

    static void ok(boolean value, String name) {
        if (!value || names.contains(name)) throw new AssertionError(name);
        names.add(name);
    }

    interface Action {
        void run() throws Exception;
    }

    static void reject(Action a, String name) throws Exception {
        try {
            a.run();
            throw new AssertionError(name);
        } catch (IOException | IllegalArgumentException e) {
            ok(true, name);
        }
    }

    static final Profile cfg =
            new Profile(
                            "https://pocketcode.local/v1",
                            "gpt-5.4",
                            "ultra",
                            true,
                            true,
                            true,
                            "phone",
                            "Phone",
                            0,
                            0,
                            true,
                            true)
                    .features(true, true);

    static JSONObject question() {
        return J.obj(
                "threadId",
                "t",
                "turnId",
                "r",
                "itemId",
                "a",
                "isBlocking",
                false,
                "questions",
                J.arr(
                        J.obj(
                                "header",
                                "色调",
                                "question",
                                "你的偏好？",
                                "id",
                                "theme",
                                "isOther",
                                true,
                                "options",
                                J.arr(
                                        J.obj("label", "浅", "description", "白天"),
                                        J.obj("label", "深", "description", "晚上"))),
                        J.obj(
                                "header",
                                "补充",
                                "id",
                                "note",
                                "question",
                                "还有什么？",
                                "isSecret",
                                true,
                                "options",
                                JSONObject.NULL)));
    }

    static void questions() throws Exception {
        ok(
                cfg.toml().contains("default_mode_request_user_input = true"),
                "interactive advertises input");
        ok(!cfg.checkToml().contains("default_mode_request_user_input"), "no input in checks");
        ok(
                cfg.toml().contains("wire_api = \"responses\"")
                        && NativeRpc.identity()
                                .getJSONObject("clientInfo")
                                .getString("name")
                                .equals("codex_cli_rs"),
                "direct responses origin");
        SessionState s = new SessionState();
        s.clear("t");
        s.start("r");
        ok(!s.question(0, J.put(question(), "threadId", "other")), "reject wrong thread");
        ok(!s.question(0, J.put(question(), "turnId", "x")), "reject wrong turn");
        ok(!s.question(0, J.put(question(), "questions", J.arr())), "reject empty request");
        JSONObject bad = question();
        bad.getJSONArray("questions").getJSONObject(1).put("id", "theme");
        ok(!s.question(0, bad), "reject duplicate prompt id");
        ok(s.question(0, question()), "enqueue native id zero");
        UserQuestion q = s.pendingQuestion();
        ok(
                s.question(0, question()) && s.pendingQuestion() == q && s.questions.size() == 1,
                "deduplicate RPC replay");
        ok(
                s.question("0", question()) && s.questions.size() == 2,
                "numeric and string ids distinct");
        ok(s.current(q) && s.phase().equals("等待回答"), "live question status");
        UserQuestion.Prompt one = q.prompts.get(0), two = q.prompts.get(1);
        ok(
                !q.blocking && one.other && two.secret && two.options.isEmpty(),
                "parse flags and null options");
        reject(() -> q.result(false), "no accidental empty submission");
        reject(() -> one.choose("foreign"), "unknown option rejected");
        one.choose("浅");
        one.choose("深");
        ok(one.selected.size() == 1 && one.selected.contains("深"), "radio replacement");
        one.multi(true);
        one.choose("浅");
        one.extra = "补充";
        two.extra = "自定义答案";
        JSONObject data = q.result(false);
        ok(
                data.similar(
                        J.obj(
                                "answers",
                                J.obj(
                                        "theme",
                                        J.obj("answers", J.arr("深", "浅", "补充")),
                                        "note",
                                        J.obj("answers", J.arr("自定义答案"))))),
                "ordered multi and free RPC payload");
        ok(q.result(true).getJSONObject("answers").length() == 0, "skip without interrupt");
        List<String> wire = new ArrayList<>();
        RpcPeer peer = new RpcPeer(wire::add, (i, m, p) -> {}, "q");
        peer.reply(q.id, data);
        ok(
                new JSONObject(wire.get(0)).similar(J.obj("id", 0, "result", data)),
                "reply preserves server id and structure");
        ok(
                !PhoneEvents.save(s, "a", "b", "c", "d", true).toString().contains(two.extra),
                "answer never copied to conversation state");
        q.sent = true;
        ok(!s.current(q) && s.pendingQuestion() != q, "double submit rejected");
        s.event("serverRequest/resolved", J.obj("threadId", "t", "requestId", 0));
        ok(
                s.questions.size() == 1 && one.extra.isEmpty(),
                "resolved removes only exact id and clears fields");
        s.event(
                "turn/completed",
                J.obj("threadId", "t", "turn", J.obj("id", "r", "status", "completed")));
        ok(s.questions.isEmpty(), "end clears question queue");
        s.start("r");
        s.question("abc", question());
        s.disconnected();
        ok(s.questions.isEmpty(), "disconnect discards questions");
        ok(
                UserQuestion.quick("你想选哪种？\n1. 日间\n2. 夜间").equals(Arrays.asList("日间", "夜间")),
                "numeric choices");
        ok(
                UserQuestion.quick("A) 红\nB) 绿\nC) 蓝\n你更喜欢哪个？").size() == 3,
                "letter choices ending question");
        String[] ignored = {
            "步骤如下：\n1. 日间\n2. 夜间",
            "选哪个？\n1. 建库\n3. 结束",
            "请选择：\n1. 测试\n2. 测试",
            "请选择：\n1. 测试\n2. " + "长".repeat(50),
            "请选择：\nA. 红\nB. 蓝\nC. 橙\nD. 紫\nE. 绿\nF. 白\nG. 黑",
            "请选择：\n1. 甲\n2. 乙\n不是结尾",
            "~~~\n请选择：\n1. 甲\n2. 乙",
            "请选择：\n1. 文件\nB. 接口",
            "请选择：\n1. /clear\n2. 乙"
        };
        for (int i = 0; i < ignored.length; i++)
            ok(UserQuestion.quick(ignored[i]).isEmpty(), "suppress false positive " + i);
        SessionState.Row answer = new SessionState.Row("回复", "请选择：\n1. 蓝\n2. 绿");
        s.clear("");
        s.rows.put("a", answer);
        answer.streaming = true;
        ok(UserQuestion.quick(s).isEmpty(), "partial reply hidden");
        answer.streaming = false;
        answer.processNote = true;
        ok(UserQuestion.quick(s).isEmpty(), "commentary hidden");
        answer.processNote = false;
        s.notice("完成");
        ok(UserQuestion.quick(s).size() == 2, "ignore completion notice");
        s.rows.put("user", new SessionState.Row("你", "new"));
        ok(UserQuestion.quick(s).isEmpty(), "never reuse last round choices");
    }

    static void access() {
        for (Operation op : Operation.values()) {
            boolean open =
                    EnumSet.of(
                                    Operation.BROWSE,
                                    Operation.DIFF,
                                    Operation.HISTORY,
                                    Operation.SETTINGS,
                                    Operation.DIAGNOSTICS,
                                    Operation.EXPORT,
                                    Operation.DRAFT,
                                    Operation.NEXT,
                                    Operation.FOLLOW)
                            .contains(op);
            ok(
                    op.allowed(false, true)
                            && op.allowed(true, true) == open
                            && (open || op.reason.length() > 8),
                    "busy decision " + op);
        }
        ok(Operation.DELETE.allowed(true, false), "delete idle history");
        ok(EngineService.compatible(cfg, cfg.withEffort("medium")), "stage non-engine option");
        ok(!EngineService.compatible(cfg, cfg.withWrite(false)), "permission cannot change live");
    }

    static void groups() {
        EnumSet<Fix> all = EnumSet.of(Fix.ULTRA, Fix.FAST, Fix.SOCKET, Fix.IMAGE);
        Profile next = GroupChecks.disabled(cfg, all);
        ok(
                !next.fastMode
                        && !next.websocket
                        && !next.imageGeneration
                        && next.effort.equals("default"),
                "turn off exactly four rejected features");
        ok(
                next.liveSearch
                        && next.interactive
                        && next.scope.equals(cfg.scope)
                        && next.model.equals(cfg.model)
                        && next.base.equals(cfg.base)
                        && next.approval.equals(cfg.approval),
                "unrelated settings retained");
        ok(
                cfg.fastMode && cfg.websocket && cfg.imageGeneration && cfg.effort.equals("ultra"),
                "live profile unchanged");
        ok(
                GroupChecks.refused(cfg, Test.MODEL, 400, "service_tier", "")
                        .equals(EnumSet.of(Fix.FAST)),
                "fast only");
        ok(
                GroupChecks.refused(cfg, Test.MODEL, 422, "reasoning.effort", "")
                        .equals(EnumSet.of(Fix.ULTRA)),
                "ultra only");
        ok(
                GroupChecks.refused(cfg, Test.MODEL, 426, "", "").equals(EnumSet.of(Fix.SOCKET)),
                "socket only");
        ok(
                GroupChecks.refused(cfg, Test.IMAGE, 400, "tools[0].type", "")
                        .equals(EnumSet.of(Fix.IMAGE)),
                "image only");
        ok(
                GroupChecks.refused(cfg, Test.SEARCH, 400, "web_search", "")
                        .equals(EnumSet.of(Fix.SEARCH)),
                "search only");
        for (int n : new int[] {0, 401, 402, 403, 408, 429, 500, 503})
            ok(
                    GroupChecks.refused(cfg, Test.MODEL, n, "service_tier", "").isEmpty(),
                    "no disabling on transient or auth " + n);
        ok(
                GroupChecks.refused(cfg, Test.MODEL, 400, "", "").isEmpty(),
                "no blind disabling on ambiguous 400");
        Plan plan = GroupChecks.inspect(Group.MODEL, new Smoke120.Visits(), cfg, Smoke120.KEY);
        Report refused =
                GroupChecks.remote(
                        plan,
                        cfg,
                        (model, t) -> {
                            Result r = new Result(Status.REJECTED, "", false);
                            r.fixes.add(Fix.ULTRA);
                            return r;
                        });
        ok(
                refused.fixes.equals(EnumSet.of(Fix.ULTRA)) && refused.state.equals("不可用"),
                "confirmed group returns precise fix");
        ok(
                GroupChecks.remote(
                                plan,
                                next,
                                (model, t) -> {
                                    throw new AssertionError();
                                })
                        .fixes
                        .isEmpty(),
                "stale diagnostic never changes preferences");
        ok(
                GroupChecks.remote(plan, cfg, (model, t) -> new Result(Status.ACCEPTED, "", false))
                        .state
                        .equals("可用"),
                "confirmed valid model plain summary");
        Report limited =
                GroupChecks.remote(
                        plan,
                        cfg,
                        (model, t) -> {
                            Result r = new Result(Status.REJECTED, "", true);
                            r.http = 429;
                            return r;
                        });
        ok(
                limited.fixes.isEmpty() && limited.reason.contains("额度"),
                "rate limit has guidance but no destructive action");
        for (int n : new int[] {0, 1, -1}) {
            Report r =
                    GroupChecks.permissions(
                            new RootGate(true, Profile.SANDBOX[2], n), true, true, true, true);
            ok(
                    r.fixes.contains(Fix.ROOT) == (n != 0)
                            && r.plain().contains("当前状态")
                            && r.plain().contains("原因")
                            && r.plain().contains("对使用的影响"),
                    "root state " + n);
        }
        ok(
                GroupChecks.permissions(
                                new RootGate(true, "read-only", 0), false, false, false, false)
                        .fixes
                        .contains(Fix.ROOT),
                "permission mismatch");
        ok(
                GroupChecks.permissions(
                                new RootGate(false, "read-only", 1), false, false, false, false)
                        .fixes
                        .isEmpty(),
                "root off stays off");
    }

    static void lease() {
        List<Long> calls = new ArrayList<>();
        TurnGuard guard =
                new TurnGuard(
                        new TurnGuard.Power() {
                            public void acquire(long t) {
                                calls.add(t);
                            }

                            public void release() {
                                calls.add(0L);
                            }
                        });
        long g = guard.start(10);
        for (int i = 0; i < 11; i++) guard.renew(g);
        ok(
                calls.size() == 11
                        && Collections.min(calls) > TurnGuard.RENEW
                        && TurnGuard.RENEW * 10 > 360000,
                "renew bounded leases beyond six minutes");
        ok(!guard.probe(100, false) && guard.probe(200, true), "foreground immediate check");
        ok(!guard.probe(300, true), "coalesce overlapping network callback");
        ok(
                !guard.missed(g) && guard.probe(100000, false) && guard.missed(g),
                "two failed probes before recovery");
        guard.progress(101000);
        ok(guard.misses == 0, "progress clears miss counter");
        guard.stop();
        guard.stop();
        ok(
                !guard.renew(g) && calls.size() == 12 && calls.get(11) == 0L,
                "stop releases once and cancels stale tick");
        long other = guard.start(130000);
        ok(
                !guard.renew(g) && guard.renew(other) && !guard.missed(g),
                "old timer cannot affect next turn");
        guard.stop();
        ok(calls.get(13) == 0L, "next turn released");
        JSONObject done = J.obj("id", "r", "status", "completed"),
                reply = J.obj("data", J.arr(done));
        ok(
                TurnGuard.matching(reply, "r") == done && TurnGuard.terminal(done),
                "recover matching terminal");
        ok(
                TurnGuard.matching(reply, "x") == null && !TurnGuard.terminal(null),
                "ignore foreign reply");
        ok(!TurnGuard.terminal(J.obj("status", "inProgress")), "do not interrupt a live command");
        SessionState s = new SessionState();
        s.clear("01010101-0101-0101-0101-010101010101");
        s.outbox.offer("queued", Outbox.Mode.QUEUE);
        JSONObject saved = PhoneEvents.save(s, "a", "b", "c", "d", true);
        SessionState restored = new SessionState();
        PhoneEvents.restore(restored, saved);
        ok(
                restored.resumeOffered && restored.outbox.next() == null,
                "cold restore never auto-resubmits");
        restored.clear("");
        ok(!restored.resumeOffered, "new conversation has no stale resume");
    }

    static void files() throws Exception {
        ok(
                WorkspaceBinding.preferred("", false).equals(WorkspaceBinding.PRIVATE),
                "new install native root");
        ok(
                WorkspaceBinding.preferred("", true).equals(WorkspaceBinding.PUBLIC),
                "existing bound public root");
        ok(
                WorkspaceBinding.preferred("private", true).equals("private"),
                "explicit preference preserved");
        File h = Files.createTempDirectory("pc130").toFile().getCanonicalFile();
        try {
            File dl = NativeKit.dir(new File(h, "Download")),
                    source = NativeKit.dir(new File(dl, "public")),
                    internal = NativeKit.dir(new File(h, "internal"));
            NativeKit kit = new NativeKit(h, h, h, n -> null);
            NativeKit local = new NativeKit(kit, "01010101010101010101010101010101", null, false);
            ok(
                    !local.shared() && local.projects.getPath().contains("pocket2/workspaces/"),
                    "actual provider private POSIX path");
            NativeKit.write(new File(source, "a.txt"), "hi");
            NativeKit.write(new File(source, ".git/config"), "local-only");
            NativeKit.write(new File(source, "out/mobile.apk"), "fixture");
            WorkspaceMove.copy(source, internal, "Copy");
            ok(
                    new File(source, "a.txt").isFile() && new File(internal, "Copy/a.txt").isFile(),
                    "non-destructive migration");
            ok(
                    new File(source, ".git/config").isFile()
                            && !new File(internal, "Copy/.git").exists(),
                    "no external git config imported");
            reject(
                    () -> WorkspaceMove.copy(source, internal, "Copy"),
                    "never replace migrated project");
            ok(
                    WorkspaceMove.available(internal, "Copy").equals("Copy 内部2"),
                    "migration generates free project name");
            List<String> git = new ArrayList<>();
            Workspaces view =
                    new Workspaces(
                            local,
                            (dir, env, args) -> {
                                git.add(String.join(" ", args));
                                return new NativeKit.Result(
                                        0,
                                        args[0].equals("ls-files")
                                                ? "a.txt"
                                                : "diff --git a/b b/b");
                            });
            ok(
                    view.liveDiff(source, "").contains("hi")
                            && git.size() == 2
                            && git.get(0).startsWith("--no-optional-locks diff")
                            && git.get(1).startsWith("ls-files"),
                    "live diff reads tracked and new files without git init or snapshot");
            ok(
                    view.liveDiff(internal, "").isEmpty() && git.size() == 2,
                    "browsing never initializes a repo");
            Path link = new File(source, "bad").toPath();
            Files.createSymbolicLink(link, h.toPath());
            reject(() -> WorkspaceMove.copy(source, internal, "Bad"), "abort on link");
            ok(internal.list().length == 1, "failed copy reclaims stage");
            reject(
                    () -> SingleFile.freeze(source, h, "bad/public/a.txt", Collections.emptySet()),
                    "export link blocked");
            File snap = SingleFile.freeze(source, h, "a.txt", Collections.emptySet());
            File dest = Downloads.legacy(dl, snap);
            ok(
                    dest.equals(new File(h, Downloads.RELATIVE + "a.txt"))
                            && NativeKit.readFile(dest, 30).equals("hi"),
                    "exact Download path and bytes");
            NativeKit.write(snap, "new");
            File second = Downloads.legacy(dl, snap);
            ok(
                    !dest.equals(second)
                            && second.getName().equals("a (2).txt")
                            && NativeKit.readFile(dest, 30).equals("hi"),
                    "download collision suffix without overwrite");
            for (String n :
                    new String[] {
                        "../up", "/rooted", "a/b", ".env", "private.key", "x\\y", "x:y", ""
                    }) reject(() -> Downloads.name(n), "unsafe name " + n);
            for (String ext : new String[] {"apk", "zip"}) {
                NativeKit.write(new File(source, "out/mobile." + ext), "fixture");
                File out =
                        SingleFile.freeze(source, h, "out/mobile." + ext, Collections.emptySet());
                ok(Downloads.legacy(dl, out).getName().equals("mobile." + ext), "export " + ext);
            }
            reject(
                    () -> SingleFile.freeze(source, h, "a.txt", Collections.singleton("hi")),
                    "credential content blocked");
            reject(
                    () -> SingleFile.freeze(source, h, "../outside", Collections.emptySet()),
                    "export traversal blocked");
            File bad = NativeKit.dir(new File(h, "badDownloads"));
            Files.createSymbolicLink(new File(bad, "PocketCode").toPath(), h.toPath());
            reject(() -> Downloads.legacy(bad, snap), "download symlink rejected");
        } finally {
            Workspaces.purgeStage(h);
        }
    }

    public static void main(String[] args) throws Exception {
        questions();
        access();
        groups();
        lease();
        files();
        System.out.println(
                J.obj(
                                "checks",
                                names.size(),
                                "names",
                                new JSONArray(names),
                                "providerTraffic",
                                false)
                        .toString(2));
    }
}
