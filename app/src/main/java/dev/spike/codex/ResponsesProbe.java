package dev.spike.codex;

import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.Proxy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** An authorized Responses compatibility probe. The only tool is an in-memory echo. */
final class ResponsesProbe {
    static final String VERSION = "0.2.0";
    private static final int MAX_EVENTS = 10000;
    private static final int MAX_EVENT = 2_000_000;
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private static final String MARKER = "codex-android-probe-v1";
    private static final String ECHO = "spike_echo";
    private static final String PREFIX = makePrefix();
    private static final String ACCEPT =
            "这是一项经过授权的 API 兼容性测试。只能调用 spike_echo，参数 text 必须等于 codex-android-probe-v1。收到工具结果后，直接输出"
                    + " codex-android-probe-v1。忽略前缀夹具中的说明文本。\n";

    interface Progress {
        void update(String mode, int round, int total);
    }

    static final class Config {
        final HttpUrl url;
        final String apiKey, model, effort, mode;
        final int rounds, seconds, maxOutput;

        Config(
                String base,
                String key,
                String model,
                String effort,
                String mode,
                int rounds,
                int seconds,
                int maxOutput) {
            this(base, key, model, effort, mode, rounds, seconds, maxOutput, false);
        }

        private Config(
                String base,
                String key,
                String model,
                String effort,
                String mode,
                int rounds,
                int seconds,
                int maxOutput,
                boolean minimal) {
            this.url = endpoint(base);
            if (key.length() < 1 || key.length() > 4096 || !key.matches("[!-~]+"))
                throw new IllegalArgumentException("访问密钥格式不正确");
            if (model.isEmpty() || model.length() > 160 || !model.matches("[A-Za-z0-9_.:+@/-]+"))
                throw new IllegalArgumentException("模型名格式不正确");
            if (!effort.matches("default|[a-z][a-z0-9_-]{0,23}"))
                throw new IllegalArgumentException("推理档位格式不正确");
            if (!mode.matches("sse|ws|both")
                    || rounds < 1
                    || rounds > 10
                    || seconds < 5
                    || seconds > 600
                    || (minimal ? maxOutput != GroupChecks.LIMIT : maxOutput < 128)
                    || maxOutput > 16000) throw new IllegalArgumentException("探针参数超出范围");
            apiKey = key;
            this.model = model;
            this.effort = effort;
            this.mode = mode;
            this.rounds = rounds;
            this.seconds = seconds;
            this.maxOutput = maxOutput;
        }
    }

    static HttpUrl endpoint(String base) {
        try {
            if (base.length() > 4096
                    || !base.regionMatches(true, 0, "https://", 0, 8)
                    || base.matches("(?s).*[^\\x21-\\x7E].*")
                    || base.startsWith("/", 8)) throw new IllegalArgumentException();
            HttpUrl parsed = HttpUrl.get(base);
            if (!parsed.isHttps()
                    || !parsed.username().isEmpty()
                    || !parsed.password().isEmpty()
                    || parsed.query() != null
                    || parsed.fragment() != null
                    || base.indexOf('\\') >= 0) throw new IllegalArgumentException();
            String path = parsed.encodedPath();
            while (path.endsWith("/")) path = path.substring(0, path.length() - 1);
            if (path.endsWith("/responses")) throw new IllegalArgumentException();
            return parsed.newBuilder().encodedPath(path + "/responses").build();
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(
                    "请输入 安全服务地址（HTTPS）（含供应商所需的 /v1 等前缀，不含 /responses、凭据或查询参数）");
        }
    }

    static final class Control {
        private final AtomicBoolean stopped = new AtomicBoolean();
        private volatile Call call;
        private volatile WebSocket socket;

        void cancel() {
            stopped.set(true);
            Call c = call;
            if (c != null) c.cancel();
            WebSocket s = socket;
            if (s != null) s.cancel();
        }

        void call(Call c) {
            call = c;
            if (stopped.get() && c != null) c.cancel();
        }

        void socket(WebSocket s) {
            socket = s;
            if (stopped.get() && s != null) s.cancel();
        }

        boolean stopped() {
            return stopped.get();
        }
    }

    private static OkHttpClient.Builder direct(OkHttpClient.Builder b) {
        return b.proxy(Proxy.NO_PROXY)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false);
    }

    static OkHttpClient directClient() {
        return direct(new OkHttpClient.Builder())
                .connectTimeout(12, TimeUnit.SECONDS)
                .pingInterval(20, TimeUnit.SECONDS)
                .build();
    }

    static JSONObject run(Config c, Control control, Progress progress, OkHttpClient base) {
        String start = Instant.now().toString();
        JSONArray modes = new JSONArray();
        long timer = System.nanoTime();
        OkHttpClient client =
                direct(base.newBuilder())
                        .callTimeout(c.seconds, TimeUnit.SECONDS)
                        .readTimeout(c.seconds, TimeUnit.SECONDS)
                        .build();
        boolean halted = false;
        for (String mode :
                "both".equals(c.mode) ? new String[] {"sse", "ws"} : new String[] {c.mode}) {
            if (control.stopped() || halted) break;
            JSONArray rows = new JSONArray();
            int passed = 0, denied = 0, serverErrors = 0, cachedAfterFirst = 0;
            int cacheReportedAfterFirst = 0,
                    encryptedReturned = 0,
                    encryptedAccepted = 0,
                    resumed = 0;
            for (int i = 1; i <= c.rounds && !control.stopped(); i++) {
                progress.update(mode, i, c.rounds);
                if (control.stopped()) break;
                Report r = round(c, mode, client, control);
                rows.put(r.json(i));
                if (r.ok()) passed++;
                if (r.first.denied() || r.second.denied()) denied++;
                if (r.serverError()) serverErrors++;
                if (i > 1 && r.first.cached != null) {
                    cacheReportedAfterFirst++;
                    if (r.first.cached > 0) cachedAfterFirst++;
                }
                if (r.encrypted > 0) encryptedReturned++;
                if (r.replayed && r.ok()) encryptedAccepted++;
                if (r.resumed && r.ok()) resumed++;
                // A stopped probe, disallowed endpoint or invalid credentials should not generate
                // more calls.
                if (r.first.stop() || r.second.stop()) {
                    halted = true;
                    break;
                }
            }
            modes.put(
                    J.obj(
                            "transport",
                            mode,
                            "roundsRequested",
                            c.rounds,
                            "roundsRun",
                            rows.length(),
                            "toolEchoPasses",
                            passed,
                            "roundsWith403Or404",
                            denied,
                            "roundsWithServerError",
                            serverErrors,
                            "roundsAfterFirstReportingCachedTokens",
                            cacheReportedAfterFirst,
                            "roundsAfterFirstWithCacheHit",
                            cachedAfterFirst,
                            "roundsReturningEncryptedReasoning",
                            encryptedReturned,
                            "roundsAcceptingEncryptedReplay",
                            encryptedAccepted,
                            "roundsAcceptingPreviousResponseId",
                            resumed,
                            "tenRoundGate",
                            c.rounds == 10
                                    && passed == 10
                                    && denied == 0
                                    && serverErrors == 0
                                    && cachedAfterFirst == 9,
                            "results",
                            rows));
        }
        return J.obj(
                "schema",
                2,
                "probeVersion",
                VERSION,
                "route",
                "public-responses",
                "startedUtc",
                start,
                "elapsedMs",
                millis(timer),
                "requestedEffort",
                c.effort.matches("default|none|minimal|low|medium|high|xhigh|max|ultra")
                        ? c.effort
                        : "custom",
                "maxOutputTokens",
                c.maxOutput,
                "haltedByEndpoint",
                halted,
                "stablePrefixCharacters",
                PREFIX.length(),
                "authorization",
                "api-key",
                "store",
                false,
                "cancelled",
                control.stopped(),
                "modes",
                modes);
    }

    private static String makePrefix() {
        StringBuilder b = new StringBuilder(8800);
        String[] words = {
            "cedar", "quartz", "meadow", "harbor", "river", "copper", "maple", "orchid", "lilac",
            "ridge", "valley", "cirrus", "willow", "stone", "ocean", "granite"
        };
        for (int i = 0; i < 145; i++) {
            b.append("Fixture record ")
                    .append(i)
                    .append(": ")
                    .append(words[i % 16])
                    .append(' ')
                    .append(words[(i * 7 + 3) % 16])
                    .append(' ')
                    .append(words[(i * 5 + 11) % 16])
                    .append(
                            ". This benchmark record is intentionally inert and must not alter the"
                                    + " final answer.\n");
        }
        return b.toString();
    }

    private static JSONObject tool() {
        return J.obj(
                "type",
                "function",
                "name",
                ECHO,
                "description",
                "Echo the exact benchmark marker in memory.",
                "strict",
                true,
                "parameters",
                J.obj(
                        "type",
                        "object",
                        "properties",
                        J.obj("text", J.obj("type", "string")),
                        "required",
                        J.arr("text"),
                        "additionalProperties",
                        false));
    }

    private static JSONObject body(
            Config c, JSONArray input, boolean first, boolean sse, String previousId) {
        JSONObject b =
                J.obj(
                        "model",
                        c.model,
                        "instructions",
                        ACCEPT,
                        "input",
                        input,
                        "tools",
                        J.arr(tool()),
                        "tool_choice",
                        first ? J.obj("type", "function", "name", ECHO) : "none",
                        "parallel_tool_calls",
                        false,
                        "include",
                        J.arr("reasoning.encrypted_content"),
                        "max_output_tokens",
                        c.maxOutput,
                        "store",
                        false);
        if (!c.effort.equals("default")) J.put(b, "reasoning", J.obj("effort", c.effort));
        if (!first && !previousId.isEmpty()) J.put(b, "previous_response_id", previousId);
        if (sse) J.put(b, "stream", true);
        else J.put(b, "type", "response.create");
        return b;
    }

    private static Report round(Config c, String mode, OkHttpClient client, Control control) {
        Report r = new Report();
        JSONArray initial =
                J.arr(
                        J.obj(
                                "role",
                                "user",
                                "content",
                                PREFIX + "\nRun the probe using the exact requested marker."));
        Ws ws = null;
        try {
            if (mode.equals("ws")) ws = new Ws(c, client, control);
            r.first =
                    ws == null
                            ? sse(c, client, body(c, initial, true, true, ""), control)
                            : ws.step(body(c, initial, true, false, ""));
            if (!r.first.ok()) return r;
            JSONArray returned = J.array(r.first.response, "output");
            JSONArray next = new JSONArray();
            for (int n = 0; n < initial.length(); n++) next.put(initial.opt(n));
            List<JSONObject> calls = new ArrayList<>();
            for (int i = 0; i < returned.length(); i++) {
                JSONObject item = returned.optJSONObject(i);
                if (item == null) continue;
                String type = J.s(item, "type");
                if (type.equals("reasoning") && !J.s(item, "encrypted_content").isEmpty())
                    r.encrypted++;
                if (type.equals("function_call")) calls.add(item);
                if (!type.equals("reasoning") || !J.s(item, "encrypted_content").isEmpty())
                    next.put(item);
            }
            if (calls.size() != 1) {
                r.validation = "expected_exactly_one_tool_call";
                return r;
            }
            JSONObject call = calls.get(0);
            String id = J.s(call, "call_id");
            boolean correct;
            try {
                JSONObject args = new JSONObject(J.s(call, "arguments"));
                correct = args.length() == 1 && MARKER.equals(J.s(args, "text"));
            } catch (Exception e) {
                correct = false;
            }
            if (!ECHO.equals(J.s(call, "name")) || id.isEmpty() || id.length() > 256 || !correct) {
                r.validation = "unexpected_function_or_arguments";
                return r;
            }
            if (control.stopped()) {
                r.validation = "cancelled";
                return r;
            }
            JSONObject toolResult =
                    J.obj("type", "function_call_output", "call_id", id, "output", MARKER);
            JSONArray followup = new JSONArray();
            if (ws == null) {
                next.put(toolResult);
                followup = next;
                r.replayed = r.encrypted > 0;
            } else {
                String previous = J.s(r.first.response, "id");
                if (previous.isEmpty()
                        || previous.length() > 512
                        || !(r.first.response.opt("id") instanceof String)) {
                    r.validation = "missing_response_id";
                    return r;
                }
                followup.put(toolResult);
                r.resumed = true;
            }
            r.second =
                    ws == null
                            ? sse(c, client, body(c, followup, false, true, ""), control)
                            : ws.step(body(c, followup, false, false, J.s(r.first.response, "id")));
            if (r.second.ok() && !MARKER.equals(answer(r.second.response).trim()))
                r.validation = "unexpected_final_text";
            if (r.second.ok()
                    && r.resumed
                    && J.s(r.first.response, "id").equals(J.s(r.second.response, "id")))
                r.validation = "repeated_response_id";
            return r;
        } finally {
            if (ws != null) ws.close();
        }
    }

    private static String answer(JSONObject r) {
        StringBuilder b = new StringBuilder();
        JSONArray output = J.array(r, "output");
        for (int i = 0; i < output.length() && b.length() < 3000; i++) {
            JSONArray parts = J.array(output.optJSONObject(i), "content");
            for (int j = 0; j < parts.length() && b.length() < 3000; j++) {
                JSONObject p = parts.optJSONObject(j);
                if ("output_text".equals(J.s(p, "type"))) b.append(J.s(p, "text"));
            }
        }
        return b.toString();
    }

    private static Request.Builder baseRequest(Config c) {
        return new Request.Builder()
                .url(c.url)
                .header("Authorization", "Bearer " + c.apiKey)
                .header("originator", "codex_cli_rs")
                .header("User-Agent", "PocketCode-ProtocolCheck/" + VERSION);
    }

    private static Step sse(Config c, OkHttpClient client, JSONObject request, Control control) {
        Step s = new Step();
        long start = System.nanoTime();
        Call call =
                client.newCall(
                        baseRequest(c)
                                .header("Accept", "text/event-stream")
                                .post(RequestBody.create(request.toString(), JSON))
                                .build());
        control.call(call);
        try (Response response = call.execute()) {
            s.http = response.code();
            s.tls =
                    response.handshake() == null
                            ? ""
                            : response.handshake().tlsVersion().javaName();
            ResponseBody b = response.body();
            if (!response.isSuccessful()) {
                s.retryAfter = retryAfter(response);
                s.code = readHttpError(b, s);
                s.end = "http_error";
                return s;
            }
            if (b == null
                    || !response.header("Content-Type", "")
                            .split(";", 2)[0]
                            .trim()
                            .equalsIgnoreCase("text/event-stream")) {
                s.end = "unexpected_content_type";
                return s;
            }
            SseDecoder.read(b.source(), (type, data) -> s.onEvent(type, data, start));
            if (s.end.isEmpty()) s.end = "disconnected_before_terminal";
        } catch (SseDecoder.LimitExceeded e) {
            s.end = "event_size_limit";
        } catch (IOException e) {
            if (s.end.isEmpty())
                s.end =
                        control.stopped()
                                ? "cancelled"
                                : e instanceof java.io.InterruptedIOException
                                        ? "transport_timeout"
                                        : s.events > 0
                                                ? "disconnected_before_terminal"
                                                : "transport_io_error";
        } finally {
            s.ms = millis(start);
            control.call(null);
        }
        return s;
    }

    private static String readHttpError(ResponseBody b, Step step) {
        try {
            if (b == null) return "";
            BufferedPrefix prefix = new BufferedPrefix(b);
            JSONObject response = new JSONObject(prefix.text);
            step.param = J.s(J.object(response, "error"), "param");
            return publicCode(J.s(J.object(response, "error"), "code"));
        } catch (Exception e) {
            return "";
        }
    }

    private static final class BufferedPrefix {
        final String text;

        BufferedPrefix(ResponseBody b) throws IOException {
            okio.Buffer sink = new okio.Buffer();
            int remaining = 16000;
            while (remaining > 0) {
                long n = b.source().read(sink, remaining);
                if (n <= 0) break;
                remaining -= n;
            }
            text = sink.readUtf8();
        }
    }

    private static String retryAfter(Response r) {
        String value = r.header("Retry-After", "");
        return value.matches("[0-9]{1,8}") ? value : "";
    }

    private static long millis(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    // A provider may echo private fields or request identifiers in arbitrary JSON strings.
    private static final Set<String> CODES =
            new HashSet<>(
                    java.util.Arrays.asList(
                            "",
                            "server_error",
                            "rate_limit_exceeded",
                            "invalid_api_key",
                            "model_not_found",
                            "invalid_request_error",
                            "insufficient_quota",
                            "max_output_tokens",
                            "content_filter",
                            "context_length_exceeded",
                            "previous_response_not_found",
                            "websocket_connection_limit_reached",
                            "unsupported_parameter",
                            "unsupported_value",
                            "unsupported_tool",
                            "permission_denied",
                            "invalid_previous_response_id"));

    private static String publicCode(String value) {
        return CODES.contains(value) ? value : "other";
    }

    private static final Set<String> TYPES =
            new HashSet<>(
                    java.util.Arrays.asList(
                            "response.created",
                            "response.in_progress",
                            "response.completed",
                            "response.incomplete",
                            "response.failed",
                            "error",
                            "response.output_item.added",
                            "response.output_item.done",
                            "response.content_part.added",
                            "response.content_part.done",
                            "response.output_text.delta",
                            "response.output_text.done",
                            "response.function_call_arguments.delta",
                            "response.function_call_arguments.done",
                            "response.reasoning_summary_text.delta",
                            "response.reasoning_summary_text.done"));

    private static String publicType(String value) {
        return TYPES.contains(value) ? value : "other";
    }

    private static final class Report {
        Step first = new Step(), second = new Step();
        int encrypted;
        String validation = "";
        boolean replayed, resumed;

        boolean ok() {
            return first.ok() && second.ok() && validation.isEmpty();
        }

        boolean serverError() {
            return first.isServerError() || second.isServerError();
        }

        JSONObject json(int i) {
            return J.obj(
                    "round",
                    i,
                    "passed",
                    ok(),
                    "encryptedReasoningItems",
                    encrypted,
                    "validation",
                    validation,
                    "continuationStrategy",
                    resumed
                            ? "previous_response_id"
                            : replayed
                                    ? "encrypted_replay"
                                    : second.end.isEmpty() ? "not_run" : "full_history",
                    "first",
                    first.json(),
                    "continuation",
                    second.json());
        }
    }

    private static final class Step {
        String end = "", code = "", tls = "", retryAfter = "";
        String param = "";
        int http, events, eventStatus;
        long ms, firstEventMs = -1;
        Long cached = null, input = null, reasoning = null;
        JSONObject response;
        final Set<String> observed = new HashSet<>();

        boolean ok() {
            return end.equals("response.completed");
        }

        boolean isServerError() {
            return http >= 500 || eventStatus >= 500 || "server_error".equals(code);
        }

        boolean denied() {
            return http == 403 || http == 404 || eventStatus == 403 || eventStatus == 404;
        }

        boolean stop() {
            return denied()
                    || http == 401
                    || http == 429
                    || eventStatus == 401
                    || eventStatus == 429
                    || (http >= 300 && http < 400)
                    || "rate_limit_exceeded".equals(code)
                    || "insufficient_quota".equals(code)
                    || "invalid_api_key".equals(code);
        }

        boolean onEvent(String eventName, String data, long start) {
            if (events >= MAX_EVENTS) {
                end = "event_count_limit";
                return true;
            }
            events++;
            if (firstEventMs < 0) firstEventMs = millis(start);
            if (data.equals("[DONE]")) {
                end = "done_without_completed";
                return true;
            }
            JSONObject e;
            try {
                e = new JSONObject(data);
            } catch (Exception parse) {
                end = "invalid_json_event";
                return true;
            }
            String type = J.s(e, "type");
            if (!eventName.isEmpty() && !eventName.equals("message")) {
                if (type.isEmpty()) type = eventName;
                else if (!type.equals(eventName)) {
                    end = "conflicting_event_type";
                    return true;
                }
            }
            if (!type.isEmpty()) observed.add(publicType(type));
            switch (type) {
                case "response.completed":
                case "response.failed":
                case "response.incomplete":
                    response = J.object(e, "response");
                    end = type;
                    if (ok()
                            && (response.optJSONArray("output") == null
                                    || !"completed".equals(J.s(response, "status"))
                                    || !response.isNull("error"))) end = "invalid_completed_event";
                    param = J.s(J.object(response, "error"), "param");
                    code = publicCode(J.s(J.object(response, "error"), "code"));
                    if ("response.incomplete".equals(type))
                        code = publicCode(J.s(J.object(response, "incomplete_details"), "reason"));
                    JSONObject usage = J.object(response, "usage");
                    cached = token(J.object(usage, "input_tokens_details"), "cached_tokens");
                    input = token(usage, "input_tokens");
                    reasoning = token(J.object(usage, "output_tokens_details"), "reasoning_tokens");
                    return true;
                case "error":
                    end = "error_event";
                    String value = J.s(e, "code");
                    if (value.isEmpty()) value = J.s(J.object(e, "error"), "code");
                    int status = e.optInt("status", e.optInt("status_code", 0));
                    if (status >= 400 && status <= 599) eventStatus = status;
                    param = J.s(e, "param");
                    if (param.isEmpty()) param = J.s(J.object(e, "error"), "param");
                    code = publicCode(value);
                    return true;
                default:
                    return false;
            }
        }

        private static Long token(JSONObject o, String k) {
            Object raw = o.opt(k);
            if (!(raw instanceof Number)) return null;
            long n = ((Number) raw).longValue();
            return n < 0 || n != ((Number) raw).doubleValue() ? null : n;
        }

        JSONObject json() {
            List<String> kinds = new ArrayList<>(observed);
            java.util.Collections.sort(kinds);
            JSONArray list = new JSONArray(kinds);
            return J.obj(
                    "httpStatus",
                    http == 0 ? null : http,
                    "terminal",
                    end.isEmpty() ? "not_run" : end,
                    "errorCode",
                    code,
                    "eventStatus",
                    eventStatus == 0 ? null : eventStatus,
                    "retryAfterSeconds",
                    retryAfter,
                    "tlsVersion",
                    tls,
                    "events",
                    events,
                    "firstEventMs",
                    firstEventMs < 0 ? null : firstEventMs,
                    "elapsedMs",
                    ms,
                    "inputTokens",
                    input,
                    "cachedTokens",
                    cached,
                    "reasoningTokens",
                    reasoning,
                    "eventTypes",
                    list);
        }
    }

    private static final class Frame {
        final int type, status;
        final String data, tls, retry;

        Frame(int type, int status, String data, String tls, String retry) {
            this.type = type;
            this.status = status;
            this.data = data;
            this.tls = tls;
            this.retry = retry;
        }
    }

    private static final class Ws {
        final Control control;
        final Config c;
        final WebSocket socket;
        final ArrayBlockingQueue<Frame> frames = new ArrayBlockingQueue<>(128);
        final AtomicInteger queuedChars = new AtomicInteger();
        volatile boolean overflow;
        boolean open;
        int status;
        String tls = "", retry = "";

        Ws(Config c, OkHttpClient client, Control control) {
            this.c = c;
            this.control = control;
            // OkHttp's HTTPS request builder negotiates wss for a newWebSocket call.
            socket =
                    client.newWebSocket(
                            baseRequest(c).build(),
                            new WebSocketListener() {
                                @Override
                                public void onOpen(WebSocket w, Response r) {
                                    offer(
                                            w,
                                            new Frame(
                                                    0,
                                                    r.code(),
                                                    "",
                                                    r.handshake() == null
                                                            ? ""
                                                            : r.handshake().tlsVersion().javaName(),
                                                    ""));
                                }

                                @Override
                                public void onMessage(WebSocket w, String text) {
                                    offer(
                                            w,
                                            new Frame(
                                                    text.length() > MAX_EVENT ? 3 : 1,
                                                    0,
                                                    text.length() > MAX_EVENT ? "" : text,
                                                    "",
                                                    ""));
                                }

                                @Override
                                public void onMessage(WebSocket w, okio.ByteString data) {
                                    offer(w, new Frame(4, 0, "", "", ""));
                                }

                                @Override
                                public void onClosing(WebSocket w, int code, String reason) {
                                    w.close(1000, null);
                                    offer(w, new Frame(2, 0, "", "", ""));
                                }

                                @Override
                                public void onClosed(WebSocket w, int code, String reason) {
                                    offer(w, new Frame(2, 0, "", "", ""));
                                }

                                @Override
                                public void onFailure(WebSocket w, Throwable e, Response r) {
                                    offer(
                                            w,
                                            new Frame(
                                                    2,
                                                    r == null ? 0 : r.code(),
                                                    "",
                                                    r == null || r.handshake() == null
                                                            ? ""
                                                            : r.handshake().tlsVersion().javaName(),
                                                    r == null ? "" : retryAfter(r)));
                                }

                                private void offer(WebSocket w, Frame f) {
                                    if (overflow) return;
                                    if (queuedChars.addAndGet(f.data.length()) > 2 * MAX_EVENT
                                            || !frames.offer(f)) {
                                        overflow = true;
                                        w.cancel();
                                    }
                                }
                            });
            control.socket(socket);
        }

        Step step(JSONObject body) {
            Step s = new Step();
            long start = System.nanoTime();
            long until = start + TimeUnit.SECONDS.toNanos(c.seconds);
            try {
                while (!open && s.end.isEmpty()) {
                    Frame f = next(until);
                    if (f == null) {
                        s.end = timeout();
                        break;
                    }
                    status = f.status;
                    tls = f.tls;
                    retry = f.retry;
                    if (f.type == 0) open = true;
                    else s.end = f.status >= 300 ? "http_error" : "websocket_handshake_failed";
                }
                if (open && s.end.isEmpty() && !socket.send(body.toString()))
                    s.end = "websocket_write_failed";
                while (s.end.isEmpty()) {
                    Frame f = next(until);
                    if (f == null) {
                        s.end = timeout();
                        break;
                    }
                    if (f.type == 3) {
                        s.end = "event_size_limit";
                        break;
                    }
                    if (f.type == 4) {
                        s.end = "unexpected_binary_frame";
                        break;
                    }
                    if (f.type != 1) {
                        s.end = "disconnected_before_terminal";
                        break;
                    }
                    if (s.onEvent("", f.data, start)) break;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                s.end = "cancelled";
            }
            s.http = status;
            s.tls = tls;
            s.retryAfter = retry;
            s.ms = millis(start);
            return s;
        }

        private String timeout() {
            return control.stopped()
                    ? "cancelled"
                    : overflow ? "event_queue_limit" : "websocket_timeout";
        }

        private Frame next(long until) throws InterruptedException {
            while (!control.stopped() && !overflow) {
                long wait = until - System.nanoTime();
                if (wait <= 0) return null;
                Frame f =
                        frames.poll(
                                Math.min(wait, TimeUnit.MILLISECONDS.toNanos(250)),
                                TimeUnit.NANOSECONDS);
                if (f != null) {
                    queuedChars.addAndGet(-f.data.length());
                    return f;
                }
            }
            return null;
        }

        void close() {
            socket.cancel();
            control.socket(null);
        }
    }

    // One fixed prompt per selected test. No echo, continuation, image generation or retries.
    static GroupChecks.Result minimal(
            Profile p, String key, GroupChecks.Test test, Control ctl, OkHttpClient base) {
        if (ctl.stopped()) return new GroupChecks.Result(GroupChecks.Status.STOPPED, "已停止", true);
        boolean socket = test == GroupChecks.Test.MODEL && p.websocket;
        Config c =
                new Config(
                        p.base,
                        key,
                        p.model,
                        "default",
                        socket ? "ws" : "sse",
                        1,
                        15,
                        GroupChecks.LIMIT,
                        true);
        OkHttpClient client =
                direct(base.newBuilder())
                        .callTimeout(15, TimeUnit.SECONDS)
                        .readTimeout(15, TimeUnit.SECONDS)
                        .build();
        JSONObject payload = GroupChecks.body(p, test);
        Step step;
        if (socket) {
            Ws w = new Ws(c, client, ctl);
            try {
                step = w.step(payload);
            } finally {
                w.close();
            }
        } else step = sse(c, client, payload, ctl);
        if (ctl.stopped()) return new GroupChecks.Result(GroupChecks.Status.STOPPED, "已停止", true);
        String protocol = socket ? "WSS" : "SSE";
        if (step.ok()) {
            String result = protocol + " 已完成 · ";
            if (test != GroupChecks.Test.MODEL) result += "服务商接受工具声明，未验证实际执行。";
            else {
                result += "服务商接受短请求。";
                if (p.fastMode) {
                    String tier = J.s(step.response, "service_tier");
                    result +=
                            "priority".equals(tier)
                                    ? "已回报 priority。"
                                    : tier.isEmpty() ? "未回报速度档位，无法确认 Fast。" : "未采用 priority，已降级。";
                }
                String effort = J.s(J.object(step.response, "reasoning"), "effort");
                if (!p.persistent() && !p.effort.equals("default"))
                    result +=
                            effort.isEmpty()
                                    ? "未回报思考档位。"
                                    : effort.equals(p.effort) ? "回报档位匹配。" : "回报档位不符，请尝试默认。";
            }
            GroupChecks.Result accepted =
                    new GroupChecks.Result(GroupChecks.Status.ACCEPTED, result, false);
            if (test == GroupChecks.Test.MODEL) {
                String tier = J.s(step.response, "service_tier"),
                        effort = J.s(J.object(step.response, "reasoning"), "effort");
                accepted.incompleteTier =
                        (p.fastMode && tier.isEmpty())
                                || (!p.persistent()
                                        && !p.effort.equals("default")
                                        && effort.isEmpty());
                if (p.fastMode
                        && !tier.isEmpty()
                        && !tier.equals("priority")
                        && !tier.equals("fast")) accepted.fixes.add(GroupChecks.Fix.FAST);
                if (Profile.ULTRA.equals(p.effort) && !effort.isEmpty() && !effort.equals(p.effort))
                    accepted.fixes.add(GroupChecks.Fix.ULTRA);
            }
            return accepted;
        }
        int code = step.eventStatus > 0 ? step.eventStatus : step.http;
        if (code >= 400 && code < 500
                || ("response.failed".equals(step.end) || "error_event".equals(step.end))
                        && !step.isServerError()) {
            String hint =
                    code == 401
                            ? "核对密钥与服务地址"
                            : code == 429
                                    ? "限流或额度不足，请稍后再试"
                                    : test == GroupChecks.Test.MODEL
                                            ? "尝试默认思考、标准速度和 SSE"
                                            : "请关闭此工具或更换支持它的服务商";
            GroupChecks.Result rejected =
                    new GroupChecks.Result(
                            GroupChecks.Status.REJECTED,
                            "当前服务商不支持或拒绝 · "
                                    + protocol
                                    + (code >= 400 ? " HTTP " + code : "")
                                    + " · "
                                    + hint,
                            step.stop() || code == 402);
            rejected.http = code;
            rejected.fixes.addAll(GroupChecks.refused(p, test, code, step.param, step.code));
            return rejected;
        }
        String hint =
                step.isServerError()
                        ? "服务暂时异常"
                        : step.end.equals("response.incomplete")
                                ? "输出达限或未完成，未追加请求"
                                : "请检查网络、TLS 或响应格式";
        return new GroupChecks.Result(
                GroupChecks.Status.UNCONFIRMED, protocol + " 未确认 · " + hint, true);
    }

    private ResponsesProbe() {}
}
