package dev.spike.codex;

import org.json.*;

import java.io.*;
import java.util.*;

/** Monotonic, per-turn observations. Missing measurements are absent, never zero-filled. */
final class PerfTelemetry {
    static final String[] METRICS = {
        "spawnMs",
        "ipcReadyMs",
        "engineReadyMs",
        "ttftMs",
        "deltaGapMs",
        "tpotMs",
        "e2eMs",
        "tps",
        "cachePct",
        "retries",
        "frameMs",
        "bindMs",
        "toolCalls",
        "toolPct",
        "toolMs"
    };
    static final String[] LABELS = {
        "进程创建",
        "进程通信就绪",
        "引擎就绪",
        "首字耗时（TTFT）",
        "相邻增量间隔",
        "每单位输出耗时",
        "总耗时",
        "每秒输出量",
        "缓存 %",
        "重试提示",
        "流式帧",
        "界面更新",
        "工具次数",
        "工具耗时占比 %",
        "工具耗时"
    };
    static final int MAX = 200;
    private final File file;
    private final List<JSONObject> rows = new ArrayList<>();

    PerfTelemetry(File file) {
        this.file = file;
    }

    static double ms(long start, long end) {
        return Math.max(0, end - start) / 1e6;
    }

    static double round(double n) {
        return Math.round(n * 1000) / 1000d;
    }

    // exec resume in 0.180.0 reports lifetime totals. Never bill old tokens to a new turn.
    static JSONObject execDelta(JSONObject now, JSONObject previous, boolean resumed) {
        JSONObject out = new JSONObject();
        for (String k :
                new String[] {
                    "input_tokens",
                    "cached_input_tokens",
                    "output_tokens",
                    "reasoning_output_tokens"
                }) {
            long end = now.optLong(k, -1), start = resumed ? previous.optLong(k, -1) : 0;
            if (start >= 0 && end >= start) J.put(out, k, end - start);
        }
        return out;
    }

    static JSONObject execTotals(JSONObject usage) {
        return execDelta(usage, new JSONObject(), false);
    }

    static final class Turn {
        final long start;
        final boolean rpc, reused;
        long nativeFirst = -1;
        long launch,
                spawn,
                ipc,
                ready,
                first,
                last,
                input = -1,
                cached = -1,
                output = -1,
                reasoning = -1;
        private final Set<String> seenTools = new HashSet<>(), activeTools = new HashSet<>();
        private long busySince, busyNanos;
        private boolean missingStart;

        boolean activeTools() { return !activeTools.isEmpty(); }

        boolean tool(JSONObject item, boolean done, long at) {
            String type = J.s(item, "type").replace("_", "").toLowerCase(Locale.ROOT);
            switch (type) {
                case "commandexecution":
                case "filechange":
                case "mcptoolcall":
                case "dynamictoolcall":
                case "websearch":
                case "imageview":
                case "collabtoolcall":
                case "collabagenttoolcall":
                case "imagegeneration":
                    break;
                default:
                    return false;
            }
            String id = J.s(item, "id");
            if (id.isEmpty()) return false;
            boolean first = seenTools.add(id);
            if (done) {
                if (first) missingStart = true;
                if (activeTools.remove(id) && activeTools.isEmpty())
                    busyNanos += Math.max(0, at - busySince);
            } else if (first) {
                if (activeTools.isEmpty()) busySince = at;
                activeTools.add(id);
            }
            return first;
        }

        JSONObject task(long end) {
            double elapsed = ms(start, end);
            JSONObject row =
                    J.obj(
                            "toolCalls",
                            seenTools.size(),
                            "retries",
                            retries,
                            "e2eMs",
                            round(elapsed));
            long nanos = busyNanos + (activeTools.isEmpty() ? 0 : Math.max(0, end - busySince));
            if (!missingStart && elapsed > 0) {
                double busy = Math.min(elapsed, nanos / 1e6);
                J.put(row, "toolMs", round(busy));
                J.put(row, "toolPct", round(100 * busy / elapsed));
            }
            if (first > 0)
                J.put(row, finalOnly ? "firstMessageMs" : "ttftMs", round(ms(start, first)));
            if (nativeFirst >= 0) J.put(row, "nativeFirstMs", nativeFirst);
            if (input >= 0) J.put(row, "input", input);
            if (cached >= 0) J.put(row, "cached", cached);
            if (output >= 0) J.put(row, "output", output);
            if (reasoning >= 0) J.put(row, "reasoning", reasoning);
            if (input > 0 && cached >= 0 && cached <= input) {
                J.put(row, "input", input);
                J.put(row, "cached", cached);
                J.put(row, "cachePct", round(cached * 100d / input));
            }
            if (output > 0 && end > start) J.put(row, "tps", round(output * 1e9 / (end - start)));
            return row;
        }

        int chunks, retries;
        boolean finalOnly;
        private SessionState counterState;

        void rpcUsage(String turn, JSONObject counters) {
            if (counterState == null) {
                counterState = new SessionState();
                counterState.start(turn);
            }
            if (!turn.equals(counterState.turn)) return;
            Usage.rpc(counterState, J.obj("turnId", turn, "tokenUsage", counters));
            usage(Usage.single(counterState), true);
        }

        final List<Double> gaps = new ArrayList<>(),
                frames = new ArrayList<>(),
                binds = new ArrayList<>();

        Turn(long at, boolean rpc, boolean reuse) {
            start = at;
            this.rpc = rpc;
            reused = reuse;
        }

        void text(long at, boolean delta) {
            if (!delta && first != 0) return;
            if (first == 0) {
                first = at;
                finalOnly = !delta;
            } else if (gaps.size() < 4096) gaps.add(ms(last, at));
            last = at;
            if (delta) chunks++;
        }

        void frame(long ns) {
            if (chunks > 0 && ns > 0 && frames.size() < 2048) frames.add(ns / 1e6);
        }

        void bind(long ns) {
            if (chunks > 0 && ns >= 0 && binds.size() < 2048) binds.add(ns / 1e6);
        }

        void usage(JSONObject u, boolean cli) {
            input = u.optLong(cli ? "input_tokens" : "inputTokens", -1);
            cached = u.optLong(cli ? "cached_input_tokens" : "cachedInputTokens", -1);
            output = u.optLong(cli ? "output_tokens" : "outputTokens", -1);
            reasoning = u.optLong(cli ? "reasoning_output_tokens" : "reasoningOutputTokens", -1);
        }

        JSONObject finish(long end, boolean ok) {
            JSONObject r =
                    J.obj(
                            "at",
                            System.currentTimeMillis(),
                            "route",
                            rpc ? "app-server" : "exec",
                            "ok",
                            ok,
                            "reused",
                            reused,
                            "chunks",
                            chunks,
                            "retries",
                            retries,
                            "cache",
                            input <= 0 || cached < 0 || cached > input
                                    ? "unknown"
                                    : cached == 0 ? "cold-cache" : "warm-cache",
                            "e2eMs",
                            round(ms(start, end)));
            JSONObject task = task(end);
            for (String k : new String[] {"toolCalls", "toolPct", "toolMs"})
                if (task.has(k)) J.put(r, k, task.opt(k));
            if (nativeFirst >= 0) J.put(r, "nativeFirstMs", nativeFirst);
            if (spawn > 0 && launch > 0) J.put(r, "spawnMs", round(ms(launch, spawn)));
            if (ipc > 0 && spawn > 0) J.put(r, "ipcReadyMs", round(ms(spawn, ipc)));
            if (ready > 0 && !reused) J.put(r, "engineReadyMs", round(ms(start, ready)));
            if (first > 0)
                J.put(r, finalOnly ? "firstMessageMs" : "ttftMs", round(ms(start, first)));
            if (input >= 0) J.put(r, "input", input);
            if (cached >= 0) J.put(r, "cached", cached);
            if (output >= 0) J.put(r, "output", output);
            if (reasoning >= 0) J.put(r, "reasoning", reasoning);
            if (input > 0 && cached >= 0 && cached <= input)
                J.put(r, "cachePct", round(cached * 100d / input));
            if (output > 0 && end > start) J.put(r, "tps", round(output * 1e9 / (end - start)));
            if (output > 1 && chunks > 1 && last > first)
                J.put(r, "tpotMs", round(ms(first, last) / (output - 1)));
            distribution(r, "deltaGapMs", gaps);
            distribution(r, "frameMs", frames);
            distribution(r, "bindMs", binds);
            return r;
        }

        String live() {
            return (first == 0 || finalOnly ? "" : "TTFT " + Usage.duration(Math.round(ms(start, first))))
                    + (output > 0
                            ? " · "
                                    + round(output * 1e9 / Math.max(1, System.nanoTime() - start))
                                    + " TPS"
                            : "");
        }
    }

    private static void distribution(JSONObject r, String name, List<Double> samples) {
        if (samples.isEmpty()) return;
        double sum = 0;
        for (double v : samples) sum += v;
        Collections.sort(samples);
        J.put(r, name, round(sum / samples.size()));
        J.put(r, name + "Count", samples.size());
        J.put(r, name + "P50", pct(samples, 50));
        J.put(r, name + "P95", pct(samples, 95));
    }

    static double pct(List<Double> sorted, int p) {
        return round(sorted.get((int) Math.ceil(sorted.size() * p / 100d) - 1));
    }

    static JSONObject summary(List<JSONObject> list, String bucket) {
        List<JSONObject> selected = new ArrayList<>();
        int reuse = 0, failed = 0;
        long input = 0, cached = 0;
        for (JSONObject r : list) {
            if (!bucket.equals("all") && !bucket.equals(J.s(r, "cache"))) continue;
            if (!r.optBoolean("ok")) {
                failed++;
                continue;
            }
            selected.add(r);
            if (r.optBoolean("reused")) reuse++;
            if (r.has("cachePct")) {
                input += r.optLong("input");
                cached += r.optLong("cached");
            }
        }
        JSONObject out = J.obj("n", selected.size(), "failed", failed);
        if (!selected.isEmpty()) J.put(out, "reusePct", round(reuse * 100d / selected.size()));
        if (input > 0) J.put(out, "weightedCachePct", round(cached * 100d / input));
        for (String k : METRICS) {
            List<Double> vals = new ArrayList<>();
            for (JSONObject r : selected) if (r.has(k)) vals.add(r.optDouble(k));
            if (!vals.isEmpty()) {
                Collections.sort(vals);
                J.put(out, k, J.obj("n", vals.size(), "p50", pct(vals, 50), "p95", pct(vals, 95)));
            }
        }
        return out;
    }

    synchronized void load() {
        try {
            JSONArray a = new JSONObject(NativeKit.readFile(file, 1000000)).getJSONArray("turns");
            rows.clear();
            for (int i = Math.max(0, a.length() - MAX); i < a.length(); i++)
                rows.add(a.getJSONObject(i));
        } catch (Exception ignored) {
        }
    }

    synchronized void add(JSONObject row) throws IOException {
        rows.add(row);
        while (rows.size() > MAX) rows.remove(0);
        NativeKit.write(file, snapshot().toString());
    }

    synchronized void replace(JSONObject previous, JSONObject updated) throws IOException {
        int at = rows.indexOf(previous);
        if (at < 0) return;
        rows.set(at, updated);
        NativeKit.write(file, snapshot().toString());
    }

    synchronized JSONObject snapshot() {
        JSONArray a = new JSONArray();
        for (JSONObject r : rows) a.put(r);
        JSONObject out = J.obj("turns", a);
        for(boolean changed:new boolean[]{true,false}) {
            List<JSONObject> sample=new ArrayList<>();
            for(JSONObject r:rows)
                if(r.has("changedEffort") && r.optBoolean("changedEffort")==changed
                        && r.optBoolean("reused") && r.has("cachePct"))sample.add(r);
            J.put(out,changed?"effortChanged":"effortKept",summary(sample,"all"));
        }
        for (String k : new String[] {"all", "cold-cache", "warm-cache", "unknown"})
            J.put(out, k, summary(rows, k));
        return out;
    }

    private static String bucketName(String value) {
        switch (value) {
            case "all":
                return "全部";
            case "cold-cache":
                return "未命中缓存";
            case "warm-cache":
                return "命中缓存";
            default:
                return "缓存未知";
        }
    }

    static JSONObject accumulate(JSONObject total, JSONObject row) {
        long calls = total.optLong("toolCalls") + row.optLong("toolCalls");
        long retries = total.optLong("retries") + row.optLong("retries");
        int rounds = total.optInt("rounds") + 1;
        JSONObject next = J.obj("toolCalls", calls, "retries", retries, "rounds", rounds);
        long in = total.optLong("input"), hit = total.optLong("cached");
        if (row.has("cachePct")) {
            in += row.optLong("input");
            hit += row.optLong("cached");
        }
        if (in > 0) {
            J.put(next, "input", in);
            J.put(next, "cached", hit);
            J.put(next, "cachePct", round(100d * hit / in));
        }
        double elapsed = total.optDouble("e2eMs", 0), busy = total.optDouble("toolMs", 0);
        int timed = total.optInt("timed");
        if (row.has("toolMs")) {
            elapsed += row.optDouble("e2eMs");
            busy += row.optDouble("toolMs");
            timed++;
        }
        J.put(next, "timed", timed);
        if (elapsed > 0) {
            J.put(next, "toolMs", round(busy));
            J.put(next, "e2eMs", round(elapsed));
            J.put(next, "toolPct", round(busy * 100 / elapsed));
        }
        return next;
    }

    static String describe(JSONObject r) {
        if (!r.has("toolCalls")) return "暂无记录";
        String cache =
                r.has("cachePct")
                        ? r.optString("cachePct")
                                + "%（"
                                + Usage.tok(r.optLong("cached"))
                                + " / "
                                + Usage.tok(r.optLong("input"))
                                + "）"
                        : "—";
        String timing =
                r.has("toolPct")
                        ? r.optString("toolPct")
                                + "% · "
                                + Usage.ms(r,"toolMs")
                        : "—";
        if (r.has("rounds") && r.optInt("timed") != r.optInt("rounds"))
            timing += "（有计时 " + r.optInt("timed") + " 轮）";
        return "Prompt Cache  "
                + cache
                + "\n工具 "
                + r.optInt("toolCalls")
                + " 次 · 耗时占比 "
                + timing
                + "\n重试 "
                + r.optInt("retries")
                + " 次";
    }

    static String panel(JSONObject data) {
        StringBuilder b =
                new StringBuilder(
                        "本机最近 200 轮 · 成功轮 p50 / p95\n"
                                + "无报告的数值留空。整条回复事件单列，增量可能含多个 Token。帧与间隔按轮均值统计。\n");
        b.append("同进程复用 · 按实际输入加权，缺失样本不计入\n");
        for (String key:new String[]{"effortKept","effortChanged"}) {
            JSONObject group=J.object(data,key);
            b.append("effortKept".equals(key)?"保持深度":"切换深度").append("  n=")
                    .append(group.optInt("n")).append("  缓存 ")
                    .append(group.has("weightedCachePct")?J.s(group,"weightedCachePct")+"%":"—").append('\n');
        }
        for (String k : new String[] {"all", "cold-cache", "warm-cache", "unknown"}) {
            JSONObject x = J.object(data, k);
            b.append("\n")
                    .append(bucketName(k))
                    .append(" · ")
                    .append(x.optInt("n"))
                    .append(" 轮 · 失败 ")
                    .append(x.optInt("failed"))
                    .append('\n');
            if (!x.has("reusePct")) continue;
            b.append("复用 ")
                    .append(J.s(x, "reusePct"))
                    .append("% · 加权缓存 ")
                    .append(x.optString("weightedCachePct", "—"))
                    .append("%\n");
            for (int i = 0; i < METRICS.length; i++) {
                JSONObject stat = x.optJSONObject(METRICS[i]);
                if (stat != null)
                    b.append(LABELS[i])
                            .append("  ")
                            .append(METRICS[i].endsWith("Ms") ? Usage.ms(stat,"p50") : J.s(stat, "p50"))
                            .append(" / ")
                            .append(METRICS[i].endsWith("Ms") ? Usage.ms(stat,"p95") : J.s(stat, "p95"))
                            .append("  n=")
                            .append(stat.optInt("n"))
                            .append('\n');
            }
        }
        JSONArray a = J.array(data, "turns");
        b.append("\n最近 10 轮 · 新到旧\n");
        for (int i = a.length() - 1; i >= Math.max(0, a.length() - 10); i--) {
            JSONObject r = a.optJSONObject(i);
            b.append(J.s(r, "route").equals("app-server") ? "持续交互" : "单次命令行")
                    .append(r.optBoolean("ok") ? " ✓ " : " × ")
                    .append(bucketName(J.s(r, "cache")))
                    .append(" · 首字耗时 ")
                    .append(Usage.ms(r,"ttftMs"))
                    .append(" · 每秒输出 ")
                    .append(r.optString("tps", "—"))
                    .append(" · 总耗时 ")
                    .append(Usage.ms(r,"e2eMs"));
            if (r.has("input") || r.has("output")) {
                b.append("\n  输入用量 ")
                        .append(Usage.tok(r.optLong("input", -1)));
                if (r.has("cached"))
                    b.append(" (缓存 ")
                            .append(Usage.tok(r.optLong("cached")))
                            .append(r.has("cachePct") ? " / " + r.optString("cachePct") + "%" : "")
                            .append(")");
                if (r.has("output")) b.append(" · 输出 ").append(Usage.tok(r.optLong("output")));
                if (r.has("reasoning"))
                    b.append(" (推理 ").append(Usage.tok(r.optLong("reasoning"))).append(")");
            }
            b.append('\n');
        }
        return b.toString();
    }
}
