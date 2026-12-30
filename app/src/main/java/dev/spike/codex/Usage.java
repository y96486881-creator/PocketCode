package dev.spike.codex;

import org.json.*;

import java.util.*;

/** Last model call, current turn and thread lifetime have different denominators. */
final class Usage {
    static final String[] KEYS = {
        "input_tokens", "cached_input_tokens", "output_tokens", "reasoning_output_tokens"
    };
    static final String[] RPC = {
        "inputTokens", "cachedInputTokens", "outputTokens", "reasoningOutputTokens"
    };

    static JSONObject counts(long in, long cache, long out, long reasoning) {
        JSONObject result = new JSONObject();
        long[] v = {in, cache, out, reasoning};
        for (int i = 0; i < v.length; i++) if (v[i] >= 0) J.put(result, KEYS[i], v[i]);
        return result;
    }

    static JSONObject total(SessionState s) {
        return counts(
                s.totalInputTokens,
                s.totalCachedTokens,
                s.totalOutputTokens,
                s.totalReasoningTokens);
    }

    static JSONObject single(SessionState s) {
        return counts(
                s.turnInputTokens, s.turnCachedTokens, s.turnOutputTokens, s.turnReasoningTokens);
    }

    static JSONObject last(SessionState s) {
        return counts(s.inputTokens, s.cached, s.outputTokens, s.reasoningTokens);
    }

    static JSONObject save(SessionState s) {
        return J.obj(
                "last",
                last(s),
                "turn",
                single(s),
                "total",
                total(s),
                "window",
                s.contextWindow,
                "model",
                s.usageModel,
                "limit",
                s.usageLimit,
                "compactions",
                s.compactions,
                "approx",
                s.approxContext,
                "id",
                s.usageTurn,
                "baseline",
                copy(s.usageBase));
    }

    static void restore(SessionState s, JSONObject data) {
        JSONObject v = J.object(data, "usage110"), r = s.recentStats;
        JSONObject a = J.object(v, "last"), b = J.object(v, "turn"), c = J.object(v, "total");
        if (v.length() == 0) {
            b =
                    counts(
                            r.optLong("input", -1),
                            r.optLong("cached", -1),
                            r.optLong("output", -1),
                            r.optLong("reasoning", -1));
            c = s.execTotals;
        }
        setLast(s, a);
        setTurn(s, b);
        setTotal(s, c);
        s.approxContext = v.optBoolean("approx");
        s.compactions = v.optInt("compactions");
        s.contextWindow = v.optLong("window", -1);
        s.usageTurn = J.s(v, "id");
        s.usageBase = J.object(v, "baseline");
        s.usageModel = J.s(v, "model");
        s.usageLimit = v.optLong("limit", -1);
    }

    static void setLast(SessionState s, JSONObject row) {
        s.inputTokens = row.optLong(KEYS[0], -1);
        s.cached = row.optLong(KEYS[1], -1);
        s.outputTokens = row.optLong(KEYS[2], -1);
        s.reasoningTokens = row.optLong(KEYS[3], -1);
    }

    static void setTurn(SessionState s, JSONObject row) {
        s.turnInputTokens = row.optLong(KEYS[0], -1);
        s.turnCachedTokens = row.optLong(KEYS[1], -1);
        s.turnOutputTokens = row.optLong(KEYS[2], -1);
        s.turnReasoningTokens = row.optLong(KEYS[3], -1);
    }

    static void setTotal(SessionState s, JSONObject row) {
        s.totalInputTokens = row.optLong(KEYS[0], -1);
        s.totalCachedTokens = row.optLong(KEYS[1], -1);
        s.totalOutputTokens = row.optLong(KEYS[2], -1);
        s.totalReasoningTokens = row.optLong(KEYS[3], -1);
    }

    static void begin(SessionState s, Profile cfg) {
        if (!s.usageModel.equals(cfg.model) || s.usageLimit != cfg.window) {
            s.contextWindow = -1;
        }
        s.usageModel = cfg.model;
        s.usageLimit = cfg.window;
        s.recentStats = new JSONObject();
        s.approxContext = false;
        setLast(s, new JSONObject());
        s.waitingUsage = true;
        s.usageTurn = "";
        s.usageBase = total(s);
        setTurn(s, new JSONObject());
    }

    static void started(SessionState s, String turn) {
        if (!turn.equals(s.usageTurn)) {
            s.usageBase = total(s);
            setTurn(s, new JSONObject());
            s.usageTurn = turn;
        }
        s.waitingUsage = false;
    }

    static JSONObject rpcCounts(JSONObject data) {
        JSONObject n = new JSONObject();
        for (int i = 0; i < KEYS.length; i++) {
            long v = data.optLong(RPC[i], -1);
            if (v >= 0) J.put(n, KEYS[i], v);
        }
        return n;
    }

    static long window(JSONObject data) {
        return data.optLong("modelContextWindow", data.optLong("model_context_window", -1));
    }

    static boolean matches(SessionState s, JSONObject p) {
        String id = J.s(p, "turnId"), expected = s.turn.isEmpty() ? s.latest : s.turn;
        return !s.waitingUsage && (expected.isEmpty() ? id.isEmpty() : expected.equals(id));
    }

    /** One settlement per new cumulative usage total. Replayed notifications, empty
     * context refreshes and stale turns are not new model requests. */
    static boolean settled(SessionState s,JSONObject p) {
        if(!s.same(p) || !matches(s,p)) return false;
        JSONObject usage=J.object(p,"tokenUsage");
        JSONObject total=J.object(usage,"total"), last=J.object(usage,"last");
        long tokens=tokenCount(total), one=tokenCount(last);
        if(tokens<=0 && one<=0)return false;
        Handoff.Budget b=s.budget;
        String turn=J.s(p,"turnId");
        if(turn.isEmpty())return false;
        String key=tokens>0?"total/"+tokens:"last/"+one+"/"+b.item;
        if(b.settledTurn.equals(turn)) {
            if(key.equals(b.settlement) || tokens>0 && tokens<=b.tokens)return false;
        } else if(tokens>0 && b.tokens==tokens && one==0) return false;
        b.settledTurn=turn;
        b.settlement=key;
        b.tokens=tokens;
        return true;
    }

    private static long tokenCount(JSONObject counts) {
        long total=counts.optLong("totalTokens",0);
        return total>0 ? total : counts.optLong("inputTokens",0)+counts.optLong("outputTokens",0);
    }

    static void rpc(SessionState s, JSONObject p) {
        if (!matches(s, p)) return;
        JSONObject u = J.object(p, "tokenUsage");
        String tid = J.s(p, "turnId");
        if (tid.isEmpty()) tid = s.turn.isEmpty() ? s.latest : s.turn;
        if (!tid.isEmpty() && !tid.equals(s.usageTurn)) started(s, tid);
        JSONObject a = rpcCounts(J.object(u, "last")),
                c = rpcCounts(J.object(u, "total")),
                b = single(s),
                prior = total(s);
        if (c.has(KEYS[0])
                && prior.has(KEYS[0])
                && c.optLong(KEYS[0]) < prior.optLong(KEYS[0])
                && b.has(KEYS[0])) return;
        if (window(u) > 0) s.contextWindow = window(u);
        if (a.length() == 0 && c.length() == 0) return;
        if (a.has(KEYS[0])) {
            setLast(s, a);
            s.approxContext = false;
        }
        for (String k : KEYS) {
            long n = c.optLong(k, -1), one = a.optLong(k, -1), base = s.usageBase.optLong(k, -1);
            if (n >= 0) {
                if ((base < 0 || n < base) && one >= 0 && n >= one) {
                    base = n - one;
                    J.put(s.usageBase, k, base);
                }
                if (base >= 0 && n >= base) J.put(b, k, n - base);
                else if (one >= 0) J.put(b, k, one);
                else b.remove(k);
                J.put(prior, k, n);
            } else if (one >= 0) {
                J.put(b, k, one);
                prior.remove(k);
            }
        }
        setTurn(s, b);
        setTotal(s, prior);
        s.execTotals = prior;
    }

    // Late usage may replace a single completed row. Do not bill the turn twice.
    static JSONObject reconcile(SessionState s) {
        JSONObject old = s.recentStats;
        if (old.length() == 0 || s.latest.isEmpty() || !s.latest.equals(J.s(old, "usageId")))
            return null;
        JSONObject row = copy(old), aggregate = copy(s.sessionStats), one = single(s);
        String[] fields = {"input", "cached", "output", "reasoning"};
        for (int i = 0; i < KEYS.length; i++)
            if (one.has(KEYS[i])) J.put(row, fields[i], one.optLong(KEYS[i]));
        if (!s.approxContext && s.inputTokens >= 0) J.put(row, "contextInput", s.inputTokens);
        if (s.contextWindow > 0) J.put(row, "contextWindow", s.contextWindow);
        long in = row.optLong("input", -1), hit = row.optLong("cached", -1);
        if (in > 0 && hit >= 0 && hit <= in) {
            J.put(row, "cachePct", PerfTelemetry.round(100d * hit / in));
            J.put(row, "cache", hit == 0 ? "cold-cache" : "warm-cache");
            long sum =
                    aggregate.optLong("input")
                            + in
                            - (old.has("cachePct") ? old.optLong("input") : 0);
            long cached =
                    aggregate.optLong("cached")
                            + hit
                            - (old.has("cachePct") ? old.optLong("cached") : 0);
            if (sum > 0 && cached >= 0 && cached <= sum) {
                J.put(aggregate, "input", sum);
                J.put(aggregate, "cached", cached);
                J.put(aggregate, "cachePct", PerfTelemetry.round(100d * cached / sum));
            }
        }
        if (row.optLong("output") > 0 && row.optDouble("e2eMs", 0) > 0)
            J.put(
                    row,
                    "tps",
                    PerfTelemetry.round(row.optLong("output") * 1000d / row.optDouble("e2eMs")));
        s.recentStats = row;
        s.sessionStats = aggregate;
        return row;
    }

    static JSONObject copy(JSONObject source) {
        JSONObject copy = new JSONObject();
        for (Iterator<String> it = source.keys(); it.hasNext(); ) {
            String key = it.next();
            J.put(copy, key, source.opt(key));
        }
        return copy;
    }

    static String tok(long n) {
        if (n < 0) return "—";
        if (n < 1000) return Long.toString(n);
        long unit = n < 1_000_000 ? 1000 : n < 1_000_000_000 ? 1_000_000 : 1_000_000_000;
        String suffix = unit == 1000 ? "k" : unit == 1_000_000 ? "M" : "B";
        // Round within the selected range. Never promote a sub-million count to 1M.
        long tenths = (n / unit) * 10 + (n % unit * 10 + unit / 2) / unit;
        if (unit < 1_000_000_000) tenths = Math.min(9999, tenths);
        return (tenths / 10) + (tenths % 10 == 0 ? "" : "." + tenths % 10) + suffix;
    }

    static final String PREF = "usageMetrics164";
    static final int CONTEXT = 1, INPUT = 2, OUTPUT = 4, TOTAL = 8, CACHE = 16, TTFT = 32, TPS = 64, ELAPSED = 128, STEPS = 256;
    static final int DEFAULT = CONTEXT | CACHE | TPS;
    static final String[] LABELS = {"已用上下文", "输入", "输出", "总计", "缓存命中", "首字延迟 TTFT", "生成速度 TPS", "本轮耗时", "步骤 / 工具"};

    // Unprefixed values are seven-bit preferences from 1.6.4/5.
    static String preference(int mask) { return "v2:" + mask; }

    static int selection(String saved) {
        try {
            boolean current = saved != null && saved.startsWith("v2:");
            int mask = Integer.parseInt(current ? saved.substring(3) : saved);
            if (mask >= 0 && mask < (current ? 1 << LABELS.length : 128)) return mask;
        } catch (NumberFormatException ignored) {}
        return DEFAULT;
    }

    static int context(SessionState s, Profile p) {
        return s.approxContext || !compatible(s, p) ? -1 : percent(s.inputTokens, effective(s, p));
    }

    static long totalTokens(SessionState s) {
        long a = s.totalInputTokens, b = s.totalOutputTokens;
        if (a < 0 && b < 0) return -1;
        a = Math.max(0, a);
        b = Math.max(0, b);
        return a > Long.MAX_VALUE - b ? Long.MAX_VALUE : a + b;
    }

    static String rate(JSONObject row) {
        double speed = row.optDouble("tps", -1);
        return (speed < 0 ? "—" : Long.toString(Math.round(speed))) + " t/s";
    }

    private static String percentage(int n) {
        return n < 0 ? "—" : n + "%";
    }

    static String badge(SessionState s, int context, JSONObject stats, int mask) {
        if (mask == 0) return "用量";
        StringJoiner parts = new StringJoiner(" · ");
        if ((mask & CONTEXT) != 0) parts.add("上下文 " + percentage(context));
        if ((mask & INPUT) != 0) parts.add("入 " + tok(s.turnInputTokens));
        if ((mask & OUTPUT) != 0) parts.add("出 " + tok(s.turnOutputTokens));
        if ((mask & TOTAL) != 0) parts.add("共 " + tok(totalTokens(s)));
        if ((mask & CACHE) != 0) parts.add("缓存 " + percentage(s.turnCacheHitPct()));
        if ((mask & TTFT) != 0) parts.add("首字 " + ms(stats, "ttftMs"));
        if ((mask & TPS) != 0) parts.add(rate(stats));
        if ((mask & ELAPSED) != 0) parts.add("耗时 " + duration(totalMs(s, stats)));
        if ((mask & STEPS) != 0) parts.add(steps(s,stats) + " 步");
        return parts.toString();
    }

    static String duration(long ms) {
        if (ms < 0) return "—";
        if (ms < 1000) return ms + "ms";
        if (ms < 60000) {
            long tenths = Math.min(599, (ms + 50) / 100);
            return tenths / 10 + (tenths % 10 == 0 ? "" : "." + tenths % 10) + "s";
        }
        if (ms < 3600000) return ms / 60000 + "m " + ms / 1000 % 60 + "s";
        return ms / 3600000 + "h " + ms / 60000 % 60 + "m";
    }

    static String ms(JSONObject r, String k) {
        return duration(Math.round(r.optDouble(k, -1)));
    }

    static long totalMs(SessionState s, JSONObject stats) {
        TurnTrace t = s.traces.get(s.latest);
        long value = Math.round(stats.optDouble("e2eMs", -1));
        if (!J.s(stats,"usageId").isEmpty() && !s.latest.isEmpty()
                && !s.latest.equals(J.s(stats,"usageId"))) value=-1;
        return value >= 0 || t == null || s.waitingUsage ? value : t.elapsedMs();
    }

    static int steps(SessionState s, JSONObject stats) {
        TurnTrace t = s.traces.get(s.latest);
        return Math.max(stats.optInt("toolCalls"), t == null || s.waitingUsage ? 0 : t.count());
    }

    // Fit whole metrics. Try a single line first, then minimize the wider of two lines.
    static String fit(String badge, int width, java.util.function.ToDoubleFunction<String> measure) {
        if (measure.applyAsDouble(badge) <= width) return badge;
        String[] fields = badge.split(" · ");
        double best = Double.MAX_VALUE;
        String result = badge;
        for (int i = 1; i < fields.length; i++) {
            String a = String.join("  ", Arrays.copyOfRange(fields, 0, i));
            String b = String.join("  ", Arrays.copyOfRange(fields, i, fields.length));
            double cost = Math.max(measure.applyAsDouble(a), measure.applyAsDouble(b));
            if (cost < best) { result = a + "\n" + b; best = cost; }
        }
        return result;
    }

    static boolean compatible(SessionState s, Profile p) {
        return p == null
                || s.usageModel.isEmpty()
                || p.model.equals(s.usageModel) && p.window == s.usageLimit;
    }

    static long effective(SessionState s, Profile p) {
        if (!compatible(s, p)) return p.window;
        return s.contextWindow > 0 ? s.contextWindow : p == null ? -1 : p.window;
    }

    static int percent(long a, long b) {
        return a >= 0 && b > 0 ? (int) Math.min(100, 100d * a / b) : -1;
    }

    static String pct(long a, long b) {
        return a >= 0 && b > 0 ? String.format(Locale.ROOT, "%.1f%%", 100d * a / b) : "—";
    }

    // Keep the spaced plain-text report for existing exports.
    static String panel(SessionState s, Profile p, PerfTelemetry.Turn live) {
        return displayPanel(s,p,live).replaceAll("([0-9])ms", "$1 ms");
    }

    static String displayPanel(SessionState s, Profile p, PerfTelemetry.Turn live) {
        JSONObject r = live == null ? s.recentStats : live.task(System.nanoTime());
        long in = s.turnInputTokens,
                hit = s.turnCachedTokens,
                out = s.turnOutputTokens,
                reason = s.turnReasoningTokens;
        boolean pending = live != null;
        if (!pending && in < 0 && s.usageTurn.isEmpty() && !s.waitingUsage) {
            in = r.optLong("input", -1);
            hit = r.optLong("cached", -1);
            out = r.optLong("output", -1);
            reason = r.optLong("reasoning", -1);
        }
        long win = effective(s, p);
        boolean nativeWin = compatible(s, p) && s.contextWindow > 0 && win == s.contextWindow;
        String timing =
                r.has("ttftMs")
                        ? "首字 " + ms(r, "ttftMs")
                        : r.has("nativeFirstMs")
                                ? "原生首 Token " + ms(r, "nativeFirstMs")
                                : r.has("firstMessageMs")
                                        ? "首条整包 " + ms(r, "firstMessageMs")
                                        : pending ? "等待首字" : "首字 —";
        String context =
                !compatible(s, p)
                        ? "配置已切换"
                        : s.inputTokens >= 0
                                ? (s.approxContext ? "整轮输入 " : "最近输入 ") + tok(s.inputTokens)
                                : pending ? "等待用量事件" : "尚无单次输入报告";
        String scale = win <= 0 ? "未报告窗口" : (nativeWin ? "原生窗口 " : "配置预算 ") + tok(win);
        return timing
                + "  ·  "
                + (pending ? "已用 " : "总耗时 ")
                + duration(totalMs(s, r))
                + "\n"
                + "本轮 Token   输入 "
                + tok(in)
                + "  输出 "
                + tok(out)
                + "\n"
                + "会话总计 " + tok(totalTokens(s)) + "  ·  " + rate(r) + "\n"
                + "推理 "
                + tok(reason)
                + "（计入输出）\n"
                + "Prompt Cache  "
                + (hit <= in ? pct(hit, in) : "—")
                + "  ·  命中 "
                + tok(hit)
                + "\n"
                + "上下文  "
                + (s.approxContext || !compatible(s, p) ? "—" : pct(s.inputTokens, win))
                + "  ·  "
                + context
                + "\n"
                + scale
                + "\n"
                + steps(s,r) + " 步  ·  工具 "
                + r.optInt("toolCalls")
                + " 次  ·  重试 "
                + r.optInt("retries")
                + " 次";
    }

    private Usage() {}
}
