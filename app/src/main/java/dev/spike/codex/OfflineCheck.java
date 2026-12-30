package dev.spike.codex;

import static dev.spike.codex.ProbeStage.background;

import org.json.JSONObject;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;

/** Synthetic exec round trips. No user profile, key, project or prompt enters this fixture. */
final class OfflineCheck {
    static final String DUMMY = "pocketcode-loopback-fixture-only";
    private static final String REPLY = "POCKET_OFFLINE_OK";
    private static final String PLACEHOLDER = "https://pocketcode.local/v1";

    private OfflineCheck() {}

    enum Outcome {
        OK("单次请求"),
        DENIED_AS_EXPECTED("单次请求，预期 HTTP 403"),
        STOPPED("已停止"),
        FORMAT("本机请求格式不匹配"),
        NO_REQUEST("未收到本机请求"),
        PATH("路径不匹配"),
        AUTH("模拟认证未匹配"),
        IDENTITY("客户端标识或版本不匹配"),
        RETRY("检测到重试"),
        EVENTS("未收到预期事件"),
        TIMEOUT("本机检查超时"),
        ERROR("本机检查未完成"),
        CLEANUP("临时目录清理失败");
        final String detail;

        Outcome(String detail) {
            this.detail = detail;
        }
    }

    static Outcome check(NativeKit kit, boolean deny) {
        if (Thread.currentThread().isInterrupted()) return Outcome.STOPPED;
        ProbeStage stage = null;
        Outcome status;
        try {
            stage = new ProbeStage(kit);
            File cwd = stage.cwd, session = stage.session;
            // Keep the listener bound until the CLI has exited, including on cancellation.
            try (ServerSocket listener =
                    new ServerSocket(0, 2, InetAddress.getByAddress(new byte[] {127, 0, 0, 1}))) {
                Profile fixture =
                        deny
                                ? new Profile(PLACEHOLDER, "gpt-5.4", "low", false, false, false)
                                : new Profile(
                                        PLACEHOLDER,
                                        "gpt-6.3-astra",
                                        "low",
                                        false,
                                        false,
                                        false,
                                        "OpenAI",
                                        "OpenAI",
                                        Profile.DIRECT,
                                        Profile.FAST,
                                        false,
                                        false);
                String base = "http://127.0.0.1:" + listener.getLocalPort() + "/v1";
                String config = fixture.checkToml().replace(PLACEHOLDER, base);
                if (!config.contains("base_url = \"" + base + "\"")
                        || config.contains("https://")
                        || config.contains("model_catalog_url")) throw new IOException();
                NativeKit.write(new File(session, "config.toml"), config);
                Fixture mock = new Fixture(listener, deny);
                background("offline-http", mock);
                Process child = kit.startOffline(cwd, session, stage.home, stage.tmp);
                try {
                    FutureTask<Events> events =
                            new FutureTask<>(() -> parse(child.getInputStream()));
                    background("offline-json", events);
                    try (OutputStream input = child.getOutputStream()) {
                        input.write("Reply OK without tools.".getBytes(StandardCharsets.UTF_8));
                    }
                    if (!child.waitFor(15, TimeUnit.SECONDS)) throw new TimeoutException();
                    Events seen = events.get(1, TimeUnit.SECONDS);
                    if (mock.invalid) status = Outcome.FORMAT;
                    else if (mock.count == 0) status = Outcome.NO_REQUEST;
                    else if (!mock.path) status = Outcome.PATH;
                    else if (!mock.auth) status = Outcome.AUTH;
                    else if (!mock.cliIdentity) status = Outcome.IDENTITY;
                    else if (mock.count != 1 || seen.retry) status = Outcome.RETRY;
                    else if (deny && seen.denied && !seen.done && child.exitValue() != 0)
                        status = Outcome.DENIED_AS_EXPECTED;
                    else if (!deny
                            && seen.reply
                            && seen.done
                            && !seen.failed
                            && child.exitValue() == 0) status = Outcome.OK;
                    else status = Outcome.EVENTS;
                } finally {
                    if (child.isAlive()) child.destroyForcibly().waitFor(2, TimeUnit.SECONDS);
                }
            }
        } catch (TimeoutException x) {
            status = Outcome.TIMEOUT;
        } catch (InterruptedException x) {
            Thread.currentThread().interrupt();
            status = Outcome.STOPPED;
        } catch (Exception x) {
            status = Outcome.ERROR;
        }
        if (stage != null) {
            try {
                stage.close();
            } catch (IOException x) {
                status = Outcome.CLEANUP;
            }
        }
        return status;
    }

    private static final class Events {
        boolean reply, done, failed, denied, retry;
    }

    private static Events parse(InputStream stream) throws IOException {
        Events e = new Events();
        try (BufferedReader input =
                new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = input.readLine()) != null) {
                if (!line.startsWith("{")) continue;
                JSONObject msg;
                try {
                    msg = new JSONObject(line);
                } catch (Exception ignored) {
                    continue;
                }
                String type = J.s(msg, "type");
                if ("item.completed".equals(type)) {
                    JSONObject item = J.object(msg, "item");
                    e.reply |=
                            "agent_message".equals(J.s(item, "type"))
                                    && REPLY.equals(J.s(item, "text"));
                } else if ("turn.completed".equals(type)) e.done = true;
                else if ("turn.failed".equals(type)) {
                    e.failed = true;
                    e.denied = Profile.errorEvent(J.object(msg, "error")).startsWith("HTTP 403");
                } else if ("error".equals(type)) {
                    e.retry |=
                            msg.optBoolean("willRetry")
                                    || J.s(msg, "message").startsWith("Reconnecting");
                }
            }
        }
        return e;
    }

    static final class Fixture implements Runnable {
        final ServerSocket listener;
        final boolean deny;
        volatile int count;
        volatile boolean auth, path, invalid, cliIdentity;

        Fixture(ServerSocket s, boolean d) {
            listener = s;
            deny = d;
        }

        @Override
        public void run() {
            while (!listener.isClosed()) {
                try (Socket socket = listener.accept()) {
                    socket.setSoTimeout(2500);
                    if (!socket.getInetAddress().isLoopbackAddress()) continue;
                    respond(socket);
                } catch (IOException | RuntimeException x) {
                    if (!listener.isClosed()) invalid = true;
                    return;
                }
            }
        }

        // Only retain match flags. Discard the body without decoding it.
        void respond(Socket socket) throws IOException {
            InputStream in = new BufferedInputStream(socket.getInputStream());
            path = "POST /v1/responses HTTP/1.1".equals(line(in));
            int length = -1;
            boolean matched = false, origOk = false, uaOk = false;
            for (int i = 0; ; i++) {
                if (i >= 96) throw new IOException();
                String h = line(in);
                if (h.isEmpty()) break;
                int colon = h.indexOf(':');
                if (colon < 1) throw new IOException();
                String name = h.substring(0, colon);
                if (name.equalsIgnoreCase("Content-Length"))
                    length = Integer.parseInt(h.substring(colon + 1).trim());
                if (name.equalsIgnoreCase("Authorization"))
                    matched = ("Bearer " + DUMMY).equals(h.substring(colon + 1).trim());
                if (name.equalsIgnoreCase("originator"))
                    origOk = "codex_cli_rs".equals(h.substring(colon + 1).trim());
                if (name.equalsIgnoreCase("User-Agent"))
                    uaOk =
                            h.substring(colon + 1)
                                    .trim()
                                    .split("\\s+", 2)[0]
                                    .equals("codex_cli_rs/0.180.0");
            }
            if (length < 0 || length > 2 * 1024 * 1024) throw new IOException();
            while (length > 0) {
                int n = (int) in.skip(length);
                if (n == 0) {
                    if (in.read() == -1) throw new EOFException();
                    n = 1;
                }
                length -= n;
            }
            auth = matched;
            cliIdentity = origOk && uaOk;
            count++;
            String body =
                    deny
                            ? "{\"error\":{\"message\":\"Local fixture"
                                  + " only\",\"type\":\"permission_denied\"}}"
                            : sse();
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            String headers =
                    "HTTP/1.1 "
                            + (deny ? "403 Forbidden" : "200 OK")
                            + "\r\nContent-Type: "
                            + (deny ? "application/json" : "text/event-stream")
                            + "\r\nConnection: close\r\nContent-Length: "
                            + bytes.length
                            + "\r\n\r\n";
            OutputStream out = socket.getOutputStream();
            out.write(headers.getBytes(StandardCharsets.US_ASCII));
            out.write(bytes);
            out.flush();
        }

        static String line(InputStream in) throws IOException {
            StringBuilder s = new StringBuilder();
            while (s.length() < 8192) {
                int b = in.read();
                if (b < 0) throw new EOFException();
                if (b == '\n') return s.toString();
                if (b != '\r') s.append((char) b);
            }
            throw new IOException();
        }

        static String event(int seq, String type, JSONObject data) {
            J.put(data, "sequence_number", seq);
            J.put(data, "type", type);
            return "event: " + type + "\ndata: " + data + "\n\n";
        }

        static String sse() {
            String id = "resp_local", msg = "msg_local";
            JSONObject text = J.obj("type", "output_text", "text", REPLY, "annotations", J.arr());
            JSONObject item =
                    J.obj(
                            "type",
                            "message",
                            "id",
                            msg,
                            "role",
                            "assistant",
                            "status",
                            "completed",
                            "content",
                            J.arr(text));
            return event(
                            0,
                            "response.created",
                            J.obj(
                                    "response",
                                    J.obj(
                                            "id",
                                            id,
                                            "object",
                                            "response",
                                            "status",
                                            "in_progress",
                                            "output",
                                            J.arr())))
                    + event(
                            1,
                            "response.output_item.added",
                            J.obj(
                                    "output_index",
                                    0,
                                    "item",
                                    J.obj(
                                            "type",
                                            "message",
                                            "id",
                                            msg,
                                            "role",
                                            "assistant",
                                            "status",
                                            "in_progress",
                                            "content",
                                            J.arr())))
                    + event(
                            2,
                            "response.output_text.delta",
                            J.obj(
                                    "item_id",
                                    msg,
                                    "output_index",
                                    0,
                                    "content_index",
                                    0,
                                    "delta",
                                    REPLY))
                    + event(3, "response.output_item.done", J.obj("output_index", 0, "item", item))
                    + event(
                            4,
                            "response.completed",
                            J.obj(
                                    "response",
                                    J.obj(
                                            "id",
                                            id,
                                            "object",
                                            "response",
                                            "status",
                                            "completed",
                                            "output",
                                            J.arr(item),
                                            "usage",
                                            J.obj(
                                                    "input_tokens",
                                                    1,
                                                    "output_tokens",
                                                    1,
                                                    "total_tokens",
                                                    2))));
        }
    }
}
