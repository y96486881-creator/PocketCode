package dev.spike.codex;

import org.json.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Read only bounded counters in this provider's private, UUID-matched native rollout. */
final class NativeUsage {
    String turn = "", model = "";
    JSONObject last = new JSONObject(), total = new JSONObject(), single = new JSONObject();
    long window = -1, ttft = -1, duration = -1;
    boolean completed;

    static File find(File d, String id, int depth, int[] budget) throws IOException {
        if (depth > 3
                || !d.equals(d.getCanonicalFile())
                || !Files.isDirectory(d.toPath(), LinkOption.NOFOLLOW_LINKS)) return null;
        File[] list = d.listFiles();
        if (list == null) return null;
        Arrays.sort(list, Collections.reverseOrder());
        for (File f : list) {
            if (--budget[0] < 0) return null;
            String name = f.getName();
            if (depth == 3
                    && name.startsWith("rollout-")
                    && name.endsWith("-" + id + ".jsonl")
                    && Files.isRegularFile(f.toPath(), LinkOption.NOFOLLOW_LINKS)) return f;
            if (depth < 3 && name.matches(depth == 0 ? "[0-9]{4}" : "[0-9]{2}")) {
                File found = find(f, id, depth + 1, budget);
                if (found != null) return found;
            }
        }
        return null;
    }

    static NativeUsage read(File home, String id, String expected, long since) {
        if (!Profile.validId(id) || expected == null) return null;
        try {
            File f = find(new File(home, "sessions"), id, 0, new int[] {10000});
            if (f == null || f.lastModified() + 1500 < since || !f.equals(f.getCanonicalFile()))
                return null;
            try (java.nio.channels.SeekableByteChannel channel =
                    Files.newByteChannel(
                            f.toPath(), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
                long pos = Math.max(0, channel.size() - 4194304);
                channel.position(pos);
                try (BufferedInputStream in =
                        new BufferedInputStream(
                                java.nio.channels.Channels.newInputStream(channel), 65536)) {
                    ByteArrayOutputStream buf = new ByteArrayOutputStream();
                    boolean skip = pos > 0;
                    int c;
                    long limit = 4194304;
                    NativeUsage data = new NativeUsage();
                    while (limit-- > 0 && (c = in.read()) != -1) {
                        if (c != '\n') {
                            if (buf.size() >= 65536) skip = true;
                            if (!skip) buf.write(c);
                            continue;
                        }
                        if (!skip) data = data.line(buf.toString("UTF-8"), id);
                        buf.reset();
                        skip = false;
                    }
                    return data.completed
                                    && (expected.isEmpty() || expected.equals(data.turn))
                                    && data.total.has("input_tokens")
                            ? data
                            : null;
                }
            }
        } catch (Exception absent) {
            return null;
        }
    }

    private NativeUsage line(String line, String id) {
        if (!line.contains("token_usage_record")
                && !line.contains("task_started")
                && !line.contains("task_complete")
                && !line.contains("token_count")) return this;
        try {
            JSONObject e = new JSONObject(line), p = J.object(e, "payload");
            String k = J.s(p, "type"), tid = J.s(p, "turn_id");
            if ("token_usage_record".equals(J.s(e, "type"))
                    && id.equals(J.s(p, "thread_id"))
                    && !tid.isEmpty()) {
                NativeUsage u = tid.equals(turn) ? this : new NativeUsage();
                u.turn = tid;
                u.model = J.s(p, "model");
                u.last = PerfTelemetry.execTotals(J.object(p, "usage"));
                u.single = PerfTelemetry.execTotals(J.object(p, "turn_token_usage"));
                u.total = PerfTelemetry.execTotals(J.object(p, "thread_token_usage"));
                return u;
            }
            if (!"event_msg".equals(J.s(e, "type"))) return this;
            if ("task_started".equals(k)) {
                NativeUsage u = new NativeUsage();
                u.turn = tid;
                u.window = Usage.window(p);
                return u;
            }
            if ("token_count".equals(k)) {
                JSONObject info = J.object(p, "info");
                if (Usage.window(info) > 0) window = Usage.window(info);
            }
            if ("task_complete".equals(k) && !tid.isEmpty() && tid.equals(turn)) {
                completed = true;
                ttft = p.optLong("time_to_first_token_ms", -1);
                duration = p.optLong("duration_ms", -1);
            }
        } catch (Exception malformed) {
            /* Ignore partial data, never print a rollout line. */
        }
        return this;
    }

    boolean apply(SessionState s, PerfTelemetry.Turn perf, boolean cli) {
        if (cli
                && (s.totalInputTokens < 0
                        || total.optLong("input_tokens", -1) != s.totalInputTokens
                        || (s.totalOutputTokens >= 0
                                && total.optLong("output_tokens", -1) != s.totalOutputTokens)))
            return false;
        if (!cli && !s.latest.isEmpty() && !turn.equals(s.latest)) return false;
        if (!s.usageModel.isEmpty() && !model.isEmpty() && !s.usageModel.equals(model))
            return false;
        if (last.has("input_tokens")) {
            Usage.setLast(s, last);
            s.approxContext = false;
        }
        if (single.has("input_tokens")) Usage.setTurn(s, single);
        Usage.setTotal(s, total);
        s.execTotals = total;
        if (window > 0) s.contextWindow = window;
        if (perf != null) {
            perf.usage(Usage.single(s), true);
            perf.nativeFirst = ttft;
        }
        return true;
    }
}
