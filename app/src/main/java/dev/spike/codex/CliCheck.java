package dev.spike.codex;

import java.io.*;
import java.nio.charset.StandardCharsets;
import static dev.spike.codex.ProbeStage.background;
import java.util.concurrent.*;
import org.json.JSONObject;

/** One short turn in a new CLI process. No project, inherited prompts, tools or history. */
final class CliCheck {
    private static final long TIMEOUT_SECONDS = 60;
    private volatile boolean stopped;
    private volatile FutureTask<Void> running;

    void cancel() {
        stopped = true;
        FutureTask<Void> job = running;
        if (job != null) job.cancel(true);
    }

    String run(NativeKit kit, Profile profile, String key) throws Exception {
        if (stopped) return "已停止连接检查";
        if (profile == null || !Profile.keyOk(key)) return "请先设置服务商和密钥";
        if(profile.persistent() || profile.fastMode) profile=profile.withEffort("default").features(false,false);
        final Profile selected=profile;
        Attempt a = new Attempt();
        ProbeStage stage = null;
        Process child = null;
        Thread input = null, errors = null;
        boolean interrupted = false;
        try {
            stage=new ProbeStage(kit);
            File cwd=stage.cwd,session=stage.session;
            NativeKit.write(new File(session, "config.toml"), profile.checkToml());
            a.prepared = a.ms();
            if (!stopped) {
                Process p = child = kit.startCheck(cwd, session, stage.home, stage.tmp, key);
                a.launched = a.ms();
                errors = background("check-stderr", () -> a.readErrors(p.getErrorStream()));
                FutureTask<Void> job = new FutureTask<>(() -> {
                    a.exchange(p, selected, cwd);
                    return null;
                });
                running = job;
                if (stopped) job.cancel(true);
                input = background("check-rpc", job);
                job.get(Math.max(1, TIMEOUT_SECONDS * 1000 - a.ms()), TimeUnit.MILLISECONDS);
            }
        } catch (CancellationException | InterruptedException e) {
            stopped = true;
            interrupted = e instanceof InterruptedException;
        } catch (TimeoutException e) {
            a.timeout = true;
        } catch (ExecutionException e) {
            a.localIssue = "引擎通信中断，未确认完成";
        } catch (Exception e) {
            a.localIssue = Profile.issue(e.getMessage());
            if (a.localIssue.isEmpty()) a.localIssue = "本机初始化失败，请检查内嵌引擎";
        } finally {
            long end = a.ms();
            FutureTask<Void> job = running;
            running = null;
            if (job != null) job.cancel(true);
            if (child != null) {
                if (child.isAlive()) child.destroyForcibly();
                try {
                    child.waitFor(1500, TimeUnit.MILLISECONDS);
                    if (input != null) input.join(500);
                    if (errors != null) errors.join(500);
                } catch (InterruptedException e) { interrupted = true; }
            }
            if (stage != null) {
                try { stage.close(); }
                catch (IOException e) { a.cleanupFailed = true; }
            }
            a.end = end;
            if (interrupted) Thread.currentThread().interrupt();
        }
        return a.report(stopped);
    }

    private static final class Attempt {
        final long start = System.nanoTime();
        long prepared = -1, launched = -1, ready = -1, sent = -1, began = -1, first = -1, end;
        int retries;
        boolean full, timeout, cleanupFailed;
        String issue = "", localIssue = "", terminal = "未收到", turnId = "";
        volatile String startupIssue = "";
        long ms() { return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start); }

        // Always drain the pipe. Only keep a classified error, never raw log text.
        void readErrors(InputStream stream) {
            try (InputStream in = stream) {
                ByteArrayOutputStream prefix = new ByteArrayOutputStream();
                byte[] block = new byte[4096];
                int n;
                while ((n = in.read(block)) != -1) {
                    if (prefix.size() >= 16384) continue;
                    prefix.write(block, 0, Math.min(n, 16384 - prefix.size()));
                    startupIssue = Profile.startupIssue(prefix.toString("UTF-8"));
                }
            } catch (IOException ignored) {}
        }

        void exchange(Process child, Profile profile, File cwd) throws Exception {
            try (InputStream in = new BufferedInputStream(child.getInputStream(), 16384);
                 OutputStream out = child.getOutputStream()) {
                write(out, J.obj("id", 1, "method", "initialize", "params", NativeRpc.identity()));
                if (response(in, 1) == null) return;
                ready = ms();
                write(out, J.obj("method", "initialized"));
                String provider = profile.providerId;
                JSONObject options = J.obj("cwd", cwd.getAbsolutePath(), "model", profile.model, "modelProvider", provider,
                    "sandbox", "read-only", "approvalPolicy", "never", "ephemeral", true,
                    "isolatedDynamicTools", true, "environments", J.arr(), "dynamicTools", J.arr());
                write(out, J.obj("id", 2, "method", "thread/start", "params", options));
                JSONObject r = response(in, 2);
                if (r == null) return;
                JSONObject thread = J.object(r, "thread"), sandbox = J.object(r, "sandbox");
                String threadId = J.s(thread, "id");
                // Explicit isolation requires a fresh ephemeral thread and no attached environments.
                // The engine confirms the dynamic-tools-only policy. We supplied an empty list.
                if (!Boolean.TRUE.equals(r.opt("isolatedDynamicTools")) || !Boolean.TRUE.equals(thread.opt("ephemeral"))
                        || J.array(thread, "environments").length() != 0 || J.array(r, "instructionSources").length() != 0
                        || !"readOnly".equals(J.s(sandbox, "type")) || sandbox.optBoolean("networkAccess")
                        || !"never".equals(J.s(r, "approvalPolicy")) || !Profile.validId(threadId)) {
                    localIssue = "引擎未确认隔离，未发送测试消息";
                    return;
                }
                if (provider.isEmpty() || !provider.equals(J.s(r, "modelProvider")) || !profile.model.equals(J.s(r, "model"))) {
                    localIssue = "引擎返回的模型或服务商与设置不一致，未发送测试消息";
                    return;
                }
                write(out, J.obj("id", 3, "method", "turn/start", "params", profile.turn(threadId, "Reply with OK only.")));
                sent = ms();
                while (true) {
                    JSONObject o = read(in);
                    String method = J.s(o, "method");
                    if (!o.isNull("id")) {
                        if (!method.isEmpty() || o.optInt("id", -1) != 3) throw new IOException();
                        if (rpcError(o)) return;
                        if (!sameTurn(J.object(J.object(o, "result"), "turn"))) throw new IOException();
                        continue;
                    }
                    JSONObject p = J.object(o, "params");
                    if (!threadId.equals(J.s(p, "threadId"))) continue;
                    if (!turnId.isEmpty() && !p.isNull("turnId") && !turnId.equals(J.s(p, "turnId"))) continue;
                    switch (method) {
                        case "turn/started":
                            if (!sameTurn(J.object(p, "turn"))) throw new IOException();
                            began = ms(); break;
                        case "item/agentMessage/delta":
                            if (first < 0 && !J.s(p, "delta").isEmpty()) first = ms();
                            break;
                        case "item/completed":
                            JSONObject item = J.object(p, "item");
                            if ("agentMessage".equals(J.s(item, "type")) && !J.s(item, "text").trim().isEmpty()) {
                                if (first < 0) first = ms();
                                if (!"commentary".equals(J.s(item, "phase"))) full = true;
                            }
                            break;
                        case "error":
                            if (p.optBoolean("willRetry")) retries++;
                            else record(J.object(p, "error"));
                            break;
                        case "turn/completed":
                            JSONObject turn = J.object(p, "turn");
                            if (!sameTurn(turn)) throw new IOException();
                            record(J.object(turn, "error"));
                            String status = J.s(turn, "status");
                            terminal = "completed".equals(status) ? "完成" : "failed".equals(status) ? "失败"
                                    : "interrupted".equals(status) ? "中止" : "未知";
                            return;
                    }
                }
            }
        }

        boolean sameTurn(JSONObject turn) {
            String id = J.s(turn, "id");
            if (id.isEmpty() || (!turnId.isEmpty() && !turnId.equals(id))) return false;
            turnId = id;
            return true;
        }
        JSONObject response(InputStream in, int id) throws Exception {
            while (true) {
                JSONObject o = read(in);
                if (o.isNull("id")) continue;
                if (!o.isNull("method") || o.optInt("id", -1) != id) throw new IOException();
                if (rpcError(o)) return null;
                return o.getJSONObject("result");
            }
        }
        boolean rpcError(JSONObject o) {
            if (o.isNull("error")) return false;
            record(J.object(o, "error"));
            localIssue = "引擎拒绝启动本次检查";
            return true;
        }
        void record(JSONObject e) {
            String known = Profile.errorEvent(e);
            if (!known.isEmpty()) issue = Profile.choose(known, issue);
        }
        static void write(OutputStream out, JSONObject message) throws IOException {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            out.write((message.toString() + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
        }
        static JSONObject read(InputStream in) throws Exception {
            ByteArrayOutputStream line = new ByteArrayOutputStream();
            while (!Thread.currentThread().isInterrupted()) {
                int c = in.read();
                if (c == -1) throw new EOFException();
                if (c == '\n') return new JSONObject(line.toString("UTF-8"));
                if (line.size() >= 1024 * 1024) throw new IOException();
                line.write(c);
            }
            throw new InterruptedIOException();
        }
        static String at(long n) { return Usage.duration(n); }
        String report(boolean stopped) {
            String outcome;
            if (stopped) outcome = "已停止连接检查";
            else if (timeout) outcome = "请求超时 · 60 秒内未确认完成";
            else if (!issue.isEmpty()) outcome = issue;
            else if (ready < 0 && !startupIssue.isEmpty()) outcome = startupIssue;
            else if (!localIssue.isEmpty()) outcome = localIssue;
            else if ("完成".equals(terminal) && full) outcome = "已接通 · 收到完整回复和回合完成事件";
            else outcome = "未确认接通 · 缺少完整回复或回合未成功结束";
            return outcome + "\nCodex CLI · app-server --stdio · 隔离检查\n从开始计时" +
                "\n本机准备 " + at(prepared) + "  启动进程 " + at(launched) + "  初始化完成 " + at(ready) +
                "\n提交消息 " + at(sent) + "  回合开始 " + at(began) +
                "\n首次回复文本 " + at(first) + "  总耗时 " + at(end) +
                "\n完整消息 " + (full ? "已收到" : "未收到") + "  回合结束事件 " + terminal + "  重试事件 " + retries +
                (cleanupFailed ? "\n临时文件未完全清理" : "");
        }
    }
}
