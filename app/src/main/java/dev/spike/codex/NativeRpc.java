package dev.spike.codex;

import org.json.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** Bounded, non-turn RPCs on the same bundled CLI. No alternate model client. */
final class NativeRpc implements AutoCloseable {
    private final Process child;
    private final BufferedReader in;
    private final PrintWriter out;
    private int seq;
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();

    static JSONObject steer(String thread, String turn, JSONArray input) {
        if (thread.isEmpty() || turn.isEmpty() || input.length() == 0)
            throw new IllegalArgumentException();
        return J.obj("threadId", thread, "expectedTurnId", turn, "input", input);
    }

    static JSONObject identity() {
        return J.obj(
                "clientInfo",
                J.obj("name", "codex_cli_rs", "title", "Codex CLI", "version", "0.180.0"),
                "capabilities",
                J.obj(
                        "experimentalApi",
                        true,
                        "requiredHumanApproval",
                        true,
                        "explicitGatewayOauth",
                        true));
    }

    // A fresh private home, direct discovery disabled, no production secret or turn.
    static String modelInfo(NativeKit kit, Profile p) throws Exception {
        try (ProbeStage stage = new ProbeStage(kit)) {
            NativeKit.write(
                    new File(stage.session, "config.toml"),
                    p.checkToml().replace(p.base, "https://pocketcode.local/v1"));
            try (NativeRpc rpc =
                    new NativeRpc(
                            kit.startCheck(
                                    stage.cwd,
                                    stage.session,
                                    stage.home,
                                    stage.tmp,
                                    OfflineCheck.DUMMY))) {
                JSONArray models =
                        J.array(rpc.call("model/list", J.obj("includeHidden", true)), "data");
                for (int i = 0; i < models.length(); i++) {
                    JSONObject m = models.getJSONObject(i);
                    if (p.model.equals(J.s(m, "model"))) return modelInfo(m, p);
                }
                return "内置目录未列出此模型，无法确认档位。服务商可使用不同的模型名。";
            }
        }
    }

    static String modelInfo(JSONObject model, Profile p) {
        Set<String> levels = new LinkedHashSet<>();
        JSONArray list = J.array(model, "supportedReasoningEfforts");
        for (int j = 0; j < list.length(); j++)
            levels.add(J.s(list.optJSONObject(j), "reasoningEffort"));
        boolean fast = false;
        list = J.array(model, "serviceTiers");
        for (int j = 0; j < list.length(); j++)
            fast |= "priority".equals(J.s(list.optJSONObject(j), "id"));
        return "内置目录 · "
                + (!p.effort.equals("default") && !levels.contains(p.effort)
                        ? "未声明所选档位，建议改为默认"
                        : "档位可选")
                + (p.fastMode ? (fast ? " · 已列出 priority" : " · 未列出 priority，可能降为标准速度") : "");
    }

    // exec resume keeps the saved tier and rejects --service-tier. Rebind the native
    // thread only when needed, without a turn, an API credential or elevated access.
    static void bindCliTier(NativeKit kit, File cwd, File session, Profile p, String id)
            throws Exception {
        if (p.interactive || id.isEmpty()) return;
        if (!Profile.validId(id)) throw new IOException("会话标识无效，请新建对话");
        try (NativeRpc rpc = inspect(kit, cwd, session)) {
            JSONObject options = p.attachment(cwd, id);
            J.put(options, "excludeTurns", true);
            JSONObject result = rpc.call("thread/resume", options);
            String tier = J.s(result, "serviceTier");
            if (!id.equals(J.s(J.object(result, "thread"), "id"))
                    || (!p.fastMode && !(tier.isEmpty() || tier.equals("default")))
                    || !p.approval.equals(J.s(result, "approvalPolicy"))
                    || !p.sandboxReport().equals(J.s(J.object(result, "sandbox"), "type")))
                throw new IOException("无法确认续聊档位或权限，已停止。请切换持续交互或新建对话。");
        }
    }

    // Discovery can start third-party MCP servers. Never attach task secrets or su.
    static NativeRpc inspect(NativeKit kit, File cwd, File home) throws Exception {
        return new NativeRpc(kit, cwd, home, "", ToolchainProbe.SAFE);
    }

    NativeRpc(NativeKit kit, File cwd, File home, String secret, Map<String, String> env)
            throws Exception {
        this(
                kit.start(
                        "codex",
                        Arrays.asList("app-server", "--stdio", "--strict-config"),
                        cwd,
                        home,
                        secret,
                        false,
                        env));
    }

    private NativeRpc(Process started) throws Exception {
        child = started;
        timer.schedule(() -> child.destroyForcibly(), 45, TimeUnit.SECONDS);
        in =
                new BufferedReader(
                        new InputStreamReader(child.getInputStream(), StandardCharsets.UTF_8));
        out =
                new PrintWriter(
                        new OutputStreamWriter(child.getOutputStream(), StandardCharsets.UTF_8),
                        true);
        Thread drain =
                new Thread(
                        () -> {
                            try (InputStream err = child.getErrorStream()) {
                                byte[] b = new byte[8192];
                                while (err.read(b) >= 0) {}
                            } catch (IOException ignored) {
                            }
                        },
                        "rpc-status");
        drain.setDaemon(true);
        drain.start();
        try {
            call("initialize", identity());
            out.println(J.obj("method", "initialized"));
        } catch (Exception e) {
            close();
            throw e;
        }
    }

    static String boundedLine(Reader in, int limit) throws IOException {
        StringBuilder row = new StringBuilder();
        int c;
        while ((c = in.read()) != -1 && c != '\n') {
            if (row.length() >= limit) throw new IOException("原生记录过大");
            row.append((char) c);
        }
        return c < 0 && row.length() == 0 ? null : row.toString();
    }

    JSONObject call(String method, JSONObject params) throws Exception {
        out.println(J.obj("method", method, "id", ++seq, "params", params));
        String line;
        while ((line = boundedLine(in, 16000000)) != null) {
            if (!line.startsWith("{")) continue;
            JSONObject o = new JSONObject(line);
            if (o.has("method")) {
                if (o.has("id"))
                    out.println(
                            J.obj(
                                    "id",
                                    o.opt("id"),
                                    "error",
                                    J.obj("code", -32601, "message", "Unavailable")));
                continue;
            }
            if (o.optInt("id", -1) != seq) continue;
            if (o.has("error"))
                throw new IOException(
                        "引擎拒绝 " + method + " · " + J.object(o, "error").optInt("code"));
            return o.getJSONObject("result");
        }
        throw new IOException("原生引擎已退出或超时");
    }

    static String resolve(JSONArray turns, String itemId, SessionState.Row row) throws IOException {
        String found = "";
        int matches = 0;
        for (int i = 0; i < turns.length(); i++) {
            JSONObject turn = turns.optJSONObject(i);
            String id = J.s(turn, "id");
            if ("inProgress".equals(J.s(turn, "status"))) continue;
            if (!row.turnId.isEmpty() && row.turnId.equals(id)) return id;
            JSONArray items = J.array(turn, "items");
            for (int j = 0; j < items.length(); j++) {
                JSONObject item = items.optJSONObject(j);
                if (!"agentMessage".equals(J.s(item, "type"))) continue;
                if (!itemId.isEmpty() && itemId.equals(J.s(item, "id"))) return id;
                String text = J.clean(J.s(item, "text"));
                if (text.equals(row.value)
                        || J.tail(text, 6400).equals(row.value)
                        || J.tail(text, 10000).equals(row.value)) {
                    matches++;
                    found = id;
                }
            }
        }
        if (matches != 1 || found.isEmpty()) throw new IOException("无法唯一定位原生回合，未分叉");
        return found;
    }

    JSONObject fork(Profile cfg, File root, String parent, String item, SessionState.Row row)
            throws Exception {
        JSONObject p = cfg.attachment(root, parent);
        String turn = row.turnId;
        if (turn.isEmpty())
            turn =
                    resolve(
                            J.array(
                                    J.object(
                                            call(
                                                    "thread/read",
                                                    J.obj(
                                                            "threadId",
                                                            parent,
                                                            "includeTurns",
                                                            true)),
                                            "thread"),
                                    "turns"),
                            item,
                            row);
        JSONObject response = call("thread/fork", J.put(p, "lastTurnId", turn));
        JSONObject thread = J.object(response, "thread");
        String id = J.s(thread, "id");
        JSONArray turns = J.array(thread, "turns");
        if (!Profile.validId(id)
                || id.equals(parent)
                || !parent.equals(J.s(thread, "forkedFromId"))
                || !turn.equals(J.s(turns.optJSONObject(turns.length() - 1), "id")))
            throw new IOException("分叉起点或谱系未通过校验");
        return response;
    }

    static String previous(JSONArray turns,String item,SessionState.Row reply) throws IOException {
        String id=resolve(turns,item,reply);
        for (int i=0;i<turns.length();i++) {
            if (!id.equals(J.s(turns.optJSONObject(i),"id"))) continue;
            if (i==0) return "";
            String previous=J.s(turns.optJSONObject(i-1),"id");
            if (!previous.isEmpty()) return previous;
        }
        throw new IOException("无法确认回合边界，文件未变更");
    }

    JSONObject before(Profile cfg, File root,String parent,String item,SessionState.Row reply)
            throws Exception {
        JSONArray turns=J.array(J.object(call("thread/read",J.obj("threadId",parent,
                "includeTurns",true)),"thread"),"turns");
        String previous=previous(turns,item,reply);
        if (previous.isEmpty()) return null;
        SessionState.Row boundary=new SessionState.Row("回复","");
        boundary.turnId=previous;
        return fork(cfg,root,parent,"",boundary);
    }

    List<SkillCatalog.Entry> skills(File cwd) throws Exception {
        JSONObject request = J.obj("cwds", J.arr(cwd.getAbsolutePath()), "forceReload", true);
        JSONArray data = J.array(call("skills/list", request), "data");
        List<SkillCatalog.Entry> entries = new ArrayList<>();
        for (int i = 0; i < data.length(); i++) {
            JSONArray skills = J.array(data.optJSONObject(i), "skills");
            for (int j = 0; j < skills.length(); j++) {
                JSONObject row = skills.optJSONObject(j);
                String path = J.s(row, "path");
                if (path.endsWith("/SKILL.md"))
                    entries.add(
                            new SkillCatalog.Entry(
                                    J.s(row, "name"),
                                    J.clean(J.s(row, "description")),
                                    path,
                                    row.optBoolean("enabled")));
            }
        }
        return entries;
    }

    Map<String, String> inventory() throws Exception {
        Map<String, String> map = new LinkedHashMap<>();
        Set<String> seen = new HashSet<>();
        String cursor = "";
        do {
            JSONObject params = J.obj("limit", 80, "detail", "toolsAndAuthOnly");
            if (!cursor.isEmpty()) J.put(params, "cursor", cursor);
            JSONObject result = call("mcpServerStatus/list", params);
            JSONArray data = J.array(result, "data");
            for (int i = 0; i < data.length(); i++) {
                JSONObject s = data.optJSONObject(i);
                String name = J.s(s, "name"), plugin = J.s(s, "pluginId");
                int count = J.object(s, "tools").length();
                String state =
                        !J.s(s, "toolsError").isEmpty()
                                ? "工具发现失败"
                                : (count > 0 ? "已发现 " + count + " 个工具" : "未报告工具")
                                        + " · "
                                        + J.safeCode(J.s(s, "authStatus"));
                map.put("mcp_servers." + name, state);
                if (!plugin.isEmpty()) map.put("plugins." + plugin, state);
            }
            cursor = J.s(result, "nextCursor");
        } while (!cursor.isEmpty() && seen.add(cursor) && seen.size() < 50);
        return map;
    }

    public void close() {
        out.close();
        try {
            if (!child.waitFor(1500, TimeUnit.MILLISECONDS)) child.destroyForcibly();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            child.destroyForcibly();
        }
        timer.shutdownNow();
        try {
            in.close();
        } catch (IOException ignored) {
        }
    }
}
