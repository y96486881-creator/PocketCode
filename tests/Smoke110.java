package dev.spike.codex;

import static dev.spike.codex.ToolchainProbe.*;

import org.json.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Pure reducer, history, permissions, transaction and filesystem regressions. */
public final class Smoke110 {
    static final List<String> names = new ArrayList<>();
    static final String THREAD = "11000000-0000-4000-8000-000000000000";

    static void ok(boolean pass, String label) {
        if (!pass || names.contains(label)) throw new AssertionError(label);
        names.add(label);
    }

    interface Action {
        void run() throws Exception;
    }

    static void refuses(Action action, String name) throws Exception {
        boolean denied = false;
        try {
            action.run();
        } catch (IOException expected) {
            denied = true;
        }
        ok(denied, name);
    }

    static JSONObject update(
            String id, int i, int c, int o, int r, int ti, int tc, int to, int tr) {
        return J.obj(
                "threadId",
                THREAD,
                "turnId",
                id,
                "tokenUsage",
                J.obj(
                        "modelContextWindow",
                        190000,
                        "last",
                        J.obj(
                                "inputTokens",
                                i,
                                "cachedInputTokens",
                                c,
                                "outputTokens",
                                o,
                                "reasoningOutputTokens",
                                r),
                        "total",
                        J.obj(
                                "inputTokens",
                                ti,
                                "cachedInputTokens",
                                tc,
                                "outputTokens",
                                to,
                                "reasoningOutputTokens",
                                tr)));
    }

    static void usage(File dir) throws Exception {
        Profile cfg =
                new Profile("https://pocketcode.local/v1", "gpt-5.4", "low", true, true, false)
                        .options("workspace-write", "never", 200000, 0);
        SessionState s = new SessionState();
        s.clear(THREAD);
        Usage.begin(s, cfg);
        String method = "thread/tokenUsage/updated";
        JSONObject one = update("a", 100, 30, 10, 2, 100, 30, 10, 2),
                two = update("a", 200, 150, 20, 5, 300, 180, 30, 7);
        ok(
                Usage.panel(s, cfg, null).contains("配置预算 200k")
                        && !Usage.panel(s, cfg, null).contains("未知"),
                "fallback is labelled, no fabricated native window");
        s.event(method, one);
        ok(s.totalInputTokens < 0, "pending turn rejects delayed counters");
        s.start("a");
        s.event(method, one);
        s.event(method, two);
        s.event(method, two);
        ok(
                s.turnInputTokens == 300 && s.inputTokens == 200 && s.totalInputTokens == 300,
                "multi-response turn and duplicate update");
        ok(
                s.turnOutputTokens == 30 && s.turnReasoningTokens == 7 && s.turnCachedTokens == 180,
                "per-turn output reasoning cached");
        ok(s.turnCacheHitPct() == 60 && s.cacheHitPct() == 75, "separate cache denominators");
        s.event(method, one);
        ok(s.turnInputTokens == 300, "regressing in-turn counter ignored");
        s.event(method, update("old", 1, 0, 1, 0, 800, 500, 60, 9));
        ok(s.totalInputTokens == 300, "foreign turn ignored");
        s.event(method, J.put(update("a", 3, 1, 1, 0, 700, 230, 55, 7), "threadId", "foreign"));
        ok(s.totalInputTokens == 300, "foreign thread ignored");
        s.event(method, update("", 10, 1, 0, 0, 400, 200, 30, 7));
        ok(s.totalInputTokens == 300, "unattributed event cannot replace named turn");
        s.recentStats =
                J.obj(
                        "usageId",
                        "a",
                        "ttftMs",
                        123,
                        "e2eMs",
                        450,
                        "input",
                        300,
                        "cached",
                        180,
                        "cachePct",
                        60,
                        "output",
                        30,
                        "reasoning",
                        7);
        s.sessionStats = PerfTelemetry.accumulate(new JSONObject(), s.recentStats);
        s.turn = "";
        String text = Usage.panel(s, cfg, null);
        ok(
                text.contains("首字 123 ms")
                        && text.contains("总耗时 450 ms")
                        && text.contains("输入 300")
                        && text.contains("输出 30")
                        && text.contains("推理 7")
                        && text.contains("60.0%")
                        && text.contains("原生窗口 190k")
                        && text.contains("0.1%"),
                "summary seven metrics");
        java.util.function.Supplier<JSONObject> frozen =
                PhoneEvents.freeze(s, "id", "scope", "project", "title", false);
        s.event(method, update("a", 100, 60, 5, 2, 400, 240, 35, 9));
        Usage.reconcile(s);
        Usage.reconcile(s);
        ok(
                s.recentStats.optLong("input") == 400
                        && s.sessionStats.optLong("input") == 400
                        && s.sessionStats.optInt("rounds") == 1,
                "late update replaces one completed row");
        JSONObject snapshot = frozen.get();
        SessionState restored = new SessionState();
        PhoneEvents.restore(restored, snapshot);
        ok(
                restored.totalInputTokens == 300
                        && restored.contextWindow == 190000
                        && restored.turnInputTokens == 300
                        && restored.recentStats.optInt("input") == 300,
                "frozen usage is immutable across late updates");
        ok(Usage.panel(restored, cfg, null).equals(text), "restore reproduces panel");
        Profile switched = cfg.options("read-only", "never", 190000, 0);
        ok(
                Usage.panel(restored, switched, null).contains("配置已切换")
                        && !Usage.panel(restored, switched, null).contains("原生窗口"),
                "equal numerical budget still has distinct provenance");
        Usage.begin(restored, cfg);
        restored.start("b");
        restored.event(method, update("b", 50, 5, 6, 0, 350, 185, 36, 7));
        ok(
                restored.turnInputTokens == 50
                        && restored.turnOutputTokens == 6
                        && restored.turnReasoningTokens == 0,
                "resumed RPC uses saved lifetime baseline");
        Usage.begin(restored, switched);
        ok(
                restored.contextWindow < 0
                        && restored.inputTokens < 0
                        && restored.recentStats.length() == 0,
                "budget reset removes stale window and timing");
        SessionState c = new SessionState();
        c.clear(THREAD);
        Usage.begin(c, cfg);
        PhoneEvents cli = new PhoneEvents(c, "one");
        cli.receive(J.obj("type", "turn.started"));
        JSONObject end = J.obj("type", "turn.completed", "usage", Usage.counts(1000, 80, 57, 10));
        cli.receive(end);
        ok(
                c.turnInputTokens < 0 && c.totalInputTokens == 1000 && c.inputTokens < 0,
                "legacy exec without baseline never bills lifetime");
        cli.receive(end);
        ok(c.turnInputTokens < 0, "duplicate exec terminal ignored");
        Usage.begin(c, cfg);
        cli = new PhoneEvents(c, "two");
        cli.receive(J.obj("type", "turn.started"));
        cli.receive(J.obj("type", "turn.completed", "usage", Usage.counts(1120, 99, 72, 16)));
        ok(
                c.turnInputTokens == 120
                        && c.turnCachedTokens == 19
                        && c.turnReasoningTokens == 6
                        && c.turnOutputTokens == 15,
                "exec resumed deltas");
        ok(
                c.approxContext
                        && !c.shouldAutoCompact()
                        && Usage.panel(c, cfg, null).contains("上下文  —"),
                "aggregate input never impersonates context");
        NativeUsage n = new NativeUsage();
        n.model = cfg.model;
        n.total = Usage.counts(1000, 80, 57, 10);
        ok(!n.apply(c, null, true), "mismatched exec totals reject stale rollout");
        n.total = Usage.total(c);
        n.model = "different";
        ok(!n.apply(c, null, true), "wrong model never contributes telemetry");
        n.model = cfg.model;
        n.turn = "other";
        ok(!n.apply(c, null, false), "wrong native turn rejected");
        PerfTelemetry.Turn perf = new PerfTelemetry.Turn(100, false, false);
        perf.text(1200, false);
        JSONObject timing = perf.finish(5500, true);
        ok(
                timing.has("firstMessageMs") && !timing.has("ttftMs"),
                "final packet separated from first delta");
        JSONObject legacy =
                J.obj(
                        "thread",
                        THREAD,
                        "execTotals",
                        Usage.counts(700, 40, 15, 2),
                        "lastStats",
                        J.obj("input", 99, "output", 12),
                        "running",
                        true);
        PhoneEvents.restore(c, legacy);
        ok(
                c.totalInputTokens == 700
                        && c.turnInputTokens == 99
                        && c.inputTokens < 0
                        && !c.active
                        && c.rows.size() == 1,
                "legacy background restore without resubmission");
        File log = new File(dir, "sessions/2026/01/01/rollout-safe-" + THREAD + ".jsonl");
        NativeKit.write(log, "invalid\n");
        ok(
                NativeUsage.read(dir, THREAD, "", 0) == null
                        && NativeUsage.read(dir, "../invalid", "", 0) == null,
                "invalid rollout ignored");
        Files.delete(log.toPath());
        Files.createSymbolicLink(log.toPath(), dir.toPath());
        ok(NativeUsage.read(dir, THREAD, "", 0) == null, "rollout link ignored");
    }

    static void files(File dir) throws Exception {
        File target = new File(dir, "target");
        NativeKit.write(target, "{}");
        File link = new File(dir, "link");
        Files.createSymbolicLink(link.toPath(), target.toPath());
        refuses(() -> HistoryStore.read(link), "history link refused");
        File giant = new File(dir, "large");
        try (RandomAccessFile f = new RandomAccessFile(giant, "rw")) {
            f.setLength(33554433);
        }
        refuses(() -> HistoryStore.read(giant), "oversize history refused before allocation");
        File root = new File(dir, "root-link");
        Files.createSymbolicLink(root.toPath(), dir.toPath());
        refuses(() -> Workspaces.inside(root, "target"), "symlink root refused");
        refuses(() -> Workspaces.inside(dir, "root-link/target"), "nested symlink refused");
        refuses(() -> AndroidSdk.child(dir, "../bad"), "SDK path traversal refused");
        refuses(() -> AndroidSdk.child(dir, "link"), "SDK link refused");
        refuses(() -> RuntimeLayer.privateDir(root), "private directory link refused");
        refuses(() -> NativeRpc.boundedLine(new StringReader("12345\n"), 4), "bounded RPC read");
        ok(NativeRpc.boundedLine(new StringReader("1234\n"), 4).equals("1234"), "exact RPC limit");
        File slots = RuntimeLayer.privateDir(new File(dir, "slots"));
        File a =
                RuntimeLayer.transaction(
                        slots,
                        null,
                        f -> NativeKit.write(new File(f, "inventory.json"), "{}"),
                        f -> {});
        refuses(
                () ->
                        RuntimeLayer.transaction(
                                slots,
                                a,
                                f -> {
                                    NativeKit.write(new File(f, "part"), "data");
                                    throw new EOFException();
                                },
                                f -> {}),
                "interrupted stream aborts publication");
        refuses(
                () ->
                        RuntimeLayer.transaction(
                                slots,
                                a,
                                f -> {},
                                f -> {
                                    throw new IOException();
                                }),
                "failed self-test aborts publication");
        ok(
                RuntimeLayer.sealed(a)
                        && RuntimeLayer.pointer(slots).equals("A")
                        && !new File(slots, "B").exists(),
                "rollback preserves pointer and sealed slot");
        NativeKit.write(new File(a, "inventory.json"), "changed");
        ok(!RuntimeLayer.sealed(a), "mismatched inventory refused");
        File part = new File(slots, ".stage-test");
        Files.createSymbolicLink(part.toPath(), target.toPath());
        RuntimeLayer.clearStages(slots);
        ok(
                target.exists() && !Files.exists(part.toPath(), LinkOption.NOFOLLOW_LINKS),
                "stale stage never follows target");
    }

    public static void main(String[] args) throws Exception {
        ok(policy("workspace-write", true, 0) == RESTRICTED, "workspace-write keeps boundary");
        ok(policy("read-only", true, 0) == RESTRICTED, "read-only keeps boundary");
        ok(policy("danger-full-access", true, 1) == RESTRICTED, "inherited NNP blocks forwarding");
        ok(policy("danger-full-access", true, -1) == RESTRICTED, "unreadable NNP fails closed");
        ok(policy("danger-full-access", false, 0) == SAFE, "no consent no su");
        ok(
                policy("danger-full-access", true, 0) == TASK,
                "explicit full-access opt-in with clear NNP");
        ok(
                deniedStatus("PC_SHIM_ISOLATED_NO_ROOT") == Status.ISOLATED_NO_ROOT,
                "isolated classification");
        ok(
                deniedStatus("PC_SHIM_SANDBOX_NO_NEW_PRIVS") == Status.SANDBOX_NO_NEW_PRIVS,
                "sandbox classification");
        ok(deniedStatus("PC_SHIM_MISSING") == Status.NOT_INSTALLED, "missing classification");
        Report report = new Report(sdkRows(Status.MISSING_PLATFORM_ASSET, 0), "", false);
        ok(
                !report.usable("d8")
                        && !AgentContract.block(report).contains("PASS ·")
                        && report.status("android.jar") == Status.MISSING_PLATFORM_ASSET,
                "missing asset cannot pass from version");
        ok(
                Collections.disjoint(TOOLS, AndroidSdk.COMMANDS)
                        && Collections.disjoint(TOOLS, GENERAL)
                        && TOOLS.size() == 8 && BUILTINS.contains("pytest"),
                "external alias partition");
        File dir = Files.createTempDirectory("pc110-unit-").toFile();
        try {
            usage(dir);
            files(dir);
        } finally {
            Workspaces.purgeStage(dir);
        }
        System.out.println(
                J.obj("checks", names.size(), "names", new JSONArray(names)).toString(2));
    }
}
