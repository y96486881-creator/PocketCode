package dev.spike.codex;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Only non-secret values are serialized to TOML and to the profile JSON. */
final class Profile {
    static final String[] SANDBOX = {"read-only", "workspace-write", "danger-full-access"};
    static final String[] APPROVAL = {"on-request", "untrusted", "never"};
    final String approval;
    final long window, compactLimit;
    final String base, model, effort, scope;
    final boolean interactive, websocket, fastMode, imageGeneration;
    static final String PERSISTENT = "persistent", ULTRA = "ultra";

    boolean persistent() {
        return PERSISTENT.equals(effort);
    }

    static final String VOICE_LIMIT = "当前版本未接入录音、回放或实时语音会话，可用系统输入法听写。";
    static final String IMAGE_LIMIT = "只请求引擎启用绘图。自定义服务的实测请求未挂载绘图工具，不能保证出图。";
    static final String MODE_NOTE = "持续模式与固定思考档位互斥。长任务可能持续计费，随时可停止。切回默认即可退出。";

    String runtimeHint() {
        StringBuilder b = new StringBuilder();
        if (persistent()) b.append("Persistent 由内核控制任务时长，不保证后台驻留。模型不兼容时请改用默认。 ");
        if (ULTRA.equals(effort)) b.append("已请求 Ultra。内核可能改用 xhigh 或模型默认档。 ");
        if (fastMode) b.append("已请求 Fast，模型未声明 priority 时引擎会省略，服务商可能加价。 ");
        if (websocket) b.append("优先 WebSocket，连接失败时内核可能回落到 SSE。 ");
        return b.toString().trim();
    }

    String recovery() {
        return "请在模型组改用默认思考、关闭 Fast 或 WebSocket，或在扩展组关闭不受支持的工具后重试。";
    }

    Profile features(boolean fast, boolean image) {
        return new Profile(
                base,
                model,
                effort,
                interactive,
                scope,
                websocket,
                providerId,
                providerName,
                discovery,
                retry,
                liveSearch,
                desktopFeatures,
                codeMode,
                approval,
                window,
                compactLimit,
                fast,
                image);
    }

    static final int DIRECT = 0, CATALOG = 1, AUTO = 2;
    static final int FAST = 0, LIMITED = 1, DEFAULT_RETRY = 2;
    final String providerId, providerName;
    final int discovery, retry;
    final boolean liveSearch, desktopFeatures, codeMode;

    Profile(
            String uri,
            String model,
            String effort,
            boolean interactive,
            boolean write,
            boolean websocket) {
        this(
                uri,
                model,
                effort,
                interactive,
                write,
                websocket,
                "phone",
                "Phone",
                DIRECT,
                FAST,
                false,
                false,
                false);
    }

    Profile(
            String uri,
            String model,
            String effort,
            boolean interactive,
            boolean write,
            boolean websocket,
            String providerId,
            String providerName,
            int discovery,
            int retry,
            boolean liveSearch,
            boolean desktopFeatures) {
        this(
                uri,
                model,
                effort,
                interactive,
                write,
                websocket,
                providerId,
                providerName,
                discovery,
                retry,
                liveSearch,
                desktopFeatures,
                false);
    }

    Profile(
            String uri,
            String model,
            String effort,
            boolean interactive,
            boolean write,
            boolean websocket,
            String providerId,
            String providerName,
            int discovery,
            int retry,
            boolean liveSearch,
            boolean desktopFeatures,
            boolean codeMode) {
        this(
                uri,
                model,
                effort,
                interactive,
                write ? SANDBOX[1] : SANDBOX[0],
                websocket,
                providerId,
                providerName,
                discovery,
                retry,
                liveSearch,
                desktopFeatures,
                codeMode,
                interactive ? "on-request" : "never",
                0,
                0,
                false,
                desktopFeatures);
    }

    Profile(
            String uri,
            String model,
            String effort,
            boolean interactive,
            String sandbox,
            boolean websocket,
            String providerId,
            String providerName,
            int discovery,
            int retry,
            boolean liveSearch,
            boolean desktopFeatures,
            boolean codeMode,
            String approval,
            long window,
            long compactLimit,
            boolean fastMode,
            boolean imageGeneration) {
        this.fastMode = fastMode;
        this.imageGeneration = imageGeneration;
        this.providerId = providerId.trim();
        this.providerName = providerName.trim();
        if (!this.providerId.matches("[A-Za-z0-9_-]{1,64}")
                || Arrays.asList(
                                "openai",
                                "amazon-bedrock",
                                "amazon-bedrock-runtime",
                                "gcp",
                                "ollama",
                                "ollama-chat",
                                "lmstudio")
                        .contains(this.providerId))
            throw new IllegalArgumentException("自定义配置 ID 只能用字母、数字、下划线和短横线，请避开引擎保留名。");
        if (!this.providerName.matches("[\\p{L}0-9_. +@-]{1,70}")
                || Arrays.asList(
                                "Amazon Bedrock",
                                "Amazon Bedrock Runtime",
                                "Google Cloud Vertex AI")
                        .contains(this.providerName))
            throw new IllegalArgumentException("请检查服务商配置名称，不能使用引号或换行。");
        if (discovery < 0 || discovery > AUTO || retry < 0 || retry > DEFAULT_RETRY)
            throw new IllegalArgumentException("连接选项不正确");
        this.discovery = discovery;
        this.retry = retry;
        this.liveSearch = liveSearch;
        this.desktopFeatures = desktopFeatures;
        this.codeMode = false;
        String addr = uri.trim();
        while (addr.endsWith("/")) addr = addr.substring(0, addr.length() - 1);
        if (addr.toLowerCase(Locale.ROOT).endsWith("/responses"))
            addr = addr.substring(0, addr.length() - 10);
        while (addr.endsWith("/")) addr = addr.substring(0, addr.length() - 1);
        try {
            URI u = new URI(addr);
            if (Credentials.containsKey(addr)
                    || !"https".equalsIgnoreCase(u.getScheme())
                    || u.getHost() == null
                    || u.getPort() > 65535
                    || u.getPort() == 0
                    || u.getUserInfo() != null
                    || u.getRawQuery() != null
                    || u.getRawFragment() != null
                    || !addr.equals(u.normalize().toString())
                    || addr.length() > 600
                    || !u.getRawPath().matches("[A-Za-z0-9._~%/+:-]*")) throw new Exception();
            String host = u.getHost().toLowerCase(Locale.ROOT);
            if (host.equals("localhost")
                    || host.equals("[::1]")
                    || host.startsWith("127.")
                    || host.equals("0.0.0.0")) throw new Exception();
        } catch (Exception bad) {
            throw new IllegalArgumentException("请填写完整的 安全服务地址（HTTPS），保留服务商要求的路径，去掉查询参数。");
        }
        base = addr;
        this.model = model.trim();
        this.effort = effort.trim();
        this.interactive = interactive;
        this.websocket = websocket;
        if (!this.model.matches("[a-zA-Z0-9_][a-zA-Z0-9_./:+@-]{0,149}"))
            throw new IllegalArgumentException("请填写服务商提供的模型名，例如 gpt-5.4");
        if (!this.effort.matches("[a-z][a-z0-9_-]{0,24}"))
            throw new IllegalArgumentException("请选择服务商支持的思考深度，或选择默认");
        if (!Arrays.asList(SANDBOX).contains(sandbox)
                || !Arrays.asList(APPROVAL).contains(approval))
            throw new IllegalArgumentException("不支持此权限组合");
        if (!interactive && !approval.equals("never"))
            throw new IllegalArgumentException("逐项审批需要交互模式，请切换请求入口后保存");
        if (window < 0
                || compactLimit < 0
                || window > Integer.MAX_VALUE
                || compactLimit > Integer.MAX_VALUE
                || window > 0 && compactLimit > window)
            throw new IllegalArgumentException("请检查上下文预算，压缩阈值不能超过期望窗口");
        this.scope = sandbox;
        this.approval = approval;
        this.window = window;
        this.compactLimit = compactLimit;
    }

    static long budget(String input) {
        if (input.trim().isEmpty()) return 0;
        try {
            int n = Integer.parseInt(input.trim());
            if (n > 0) return n;
        } catch (NumberFormatException ignored) {
        }
        throw new IllegalArgumentException("预算须为正整数，留空使用原生默认值");
    }

    java.util.Map<String, String> taskEnvironment(boolean allowTermuxSu) {
        return ToolchainProbe.policy(scope, allowTermuxSu, ToolchainProbe.noNewPrivs());
    }

    String sandboxReport() {
        return scope.equals(SANDBOX[2])
                ? "dangerFullAccess"
                : scope.equals(SANDBOX[1]) ? "workspaceWrite" : "readOnly";
    }

    boolean fullTrust() {
        return scope.equals(SANDBOX[2]) && approval.equals("never");
    }

    Profile options(String sandbox, String policy, long win, long compact) {
        return new Profile(
                base,
                model,
                effort,
                interactive,
                sandbox,
                websocket,
                providerId,
                providerName,
                discovery,
                retry,
                liveSearch,
                desktopFeatures,
                codeMode,
                policy,
                win,
                compact,
                fastMode,
                imageGeneration);
    }

    String label() {
        return interactive ? "持续交互" : "单次命令行";
    }

    static boolean validId(String id) {
        return id != null && id.matches("[a-zA-Z0-9_][a-zA-Z0-9_-]{7,99}");
    }

    static boolean keyOk(String key) {
        return key != null && key.matches("[!-~]{1,4096}");
    }

    String labelHost() {
        return URI.create(base).getHost();
    }

    String data() {
        return J.obj(
                        "url",
                        base,
                        "model",
                        model,
                        "sandbox",
                        scope,
                        "approval",
                        approval,
                        "window",
                        window,
                        "compactLimit",
                        compactLimit,
                        "effort",
                        effort,
                        "interactive",
                        interactive,
                        "fastMode",
                        fastMode,
                        "imageGeneration",
                        imageGeneration,
                        "ws",
                        websocket,
                        "write",
                        scope.equals("workspace-write"),
                        "providerId",
                        providerId,
                        "providerName",
                        providerName,
                        "discovery",
                        discovery,
                        "retry",
                        retry,
                        "liveSearch",
                        liveSearch,
                        "desktopFeatures",
                        desktopFeatures,
                        "codeMode",
                        codeMode)
                .toString();
    }

    static Profile read(String data) {
        try {
            return parse(new JSONObject(data));
        } catch (Exception e) {
            return null;
        }
    }

    static Profile parse(JSONObject o) {
        for (String key :
                new String[] {
                    "fastMode",
                    "imageGeneration",
                    "ws",
                    "voice",
                    "liveSearch",
                    "interactive",
                    "desktopFeatures"
                })
            if (o.has(key) && !(o.opt(key) instanceof Boolean))
                throw new IllegalArgumentException(key + " 必须是布尔值");
        if (o.optBoolean("voice")) throw new IllegalArgumentException(VOICE_LIMIT);
        if (o.has("persistent") || o.has("persistent_mode"))
            throw new IllegalArgumentException("请在思考档位中选择 persistent，不能叠加独立开关");
        return new Profile(
                        J.s(o, "url"),
                        J.s(o, "model"),
                        J.s(o, "effort"),
                        o.optBoolean("interactive"),
                        o.optBoolean("write"),
                        o.optBoolean("ws"),
                        o.optString("providerId", "phone"),
                        o.optString("providerName", "Phone"),
                        o.optInt("discovery", DIRECT),
                        o.optInt("retry", FAST),
                        o.optBoolean("liveSearch"),
                        o.optBoolean("desktopFeatures"),
                        false)
                .features(
                        o.optBoolean("fastMode"),
                        o.optBoolean("imageGeneration", o.optBoolean("desktopFeatures")))
                .options(
                        o.optString("sandbox", o.optBoolean("write") ? SANDBOX[1] : SANDBOX[0]),
                        o.optString(
                                "approval", o.optBoolean("interactive") ? "on-request" : "never"),
                        o.optLong("window", 0),
                        o.optLong("compactLimit", 0));
    }

    static final String[] EFFORTS = {
        "default", "none", "minimal", "low", "medium", "high", "xhigh", "max", ULTRA, PERSISTENT
    };

    // Default, automatic, explicit Debug, explicit Execute. A route changes effort only.
    Profile route(int route,boolean plan,boolean repair) {
        if(route==0 || persistent())return this;
        return withEffort(plan || repair || route==2?"high":"medium");
    }

    boolean hotEffort(Profile next) {
        return interactive && next!=null && !persistent() && !next.persistent()
                && !next.effort.equals("default") && withEffort(next.effort).data().equals(next.data());
    }

    Profile withEffort(String nextEffort) {
        return new Profile(
                base,
                model,
                nextEffort,
                interactive,
                scope,
                websocket,
                providerId,
                providerName,
                discovery,
                retry,
                liveSearch,
                desktopFeatures,
                codeMode,
                approval,
                window,
                compactLimit,
                fastMode,
                imageGeneration);
    }

    Profile withModel(String nextModel) {
        return new Profile(
                base,
                nextModel,
                effort,
                interactive,
                scope,
                websocket,
                providerId,
                providerName,
                discovery,
                retry,
                liveSearch,
                desktopFeatures,
                codeMode,
                approval,
                window,
                compactLimit,
                fastMode,
                imageGeneration);
    }

    Profile withWrite(boolean nextWrite) {
        return new Profile(
                base,
                model,
                effort,
                interactive,
                nextWrite ? SANDBOX[1] : SANDBOX[0],
                websocket,
                providerId,
                providerName,
                discovery,
                retry,
                liveSearch,
                desktopFeatures,
                codeMode,
                approval,
                window,
                compactLimit,
                fastMode,
                imageGeneration);
    }

    static String validateExtraToml(String raw) {
        if (raw == null) return "";
        String s = raw.replace("\r\n", "\n").trim();
        if (s.isEmpty()) return "";
        if (s.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 32000)
            throw new IllegalArgumentException("项目自定义 TOML 超过 32KB 限制");
        String low = s.toLowerCase(Locale.ROOT);
        if (low.contains("env_key")
                || low.contains("bearer_token")
                || low.contains("shell_environment_policy")
                || low.contains("base_url")
                || low.contains("127.0.0.1")
                || low.contains("localhost")
                || low.contains("0.0.0.0")
                || low.contains("[::1]"))
            throw new IllegalArgumentException("项目附加配置仅用于 MCP/工具扩展，禁止覆盖鉴权、base_url 或注入本地代理");
        Registry.validate(s);
        return s;
    }

    String toml() {
        return config(false, "");
    }

    String toml(String extraToml) {
        return config(false, extraToml);
    }

    String checkToml() {
        return config(true, "");
    }

    private String config(boolean check, String extraToml) {
        int mode = check ? DIRECT : discovery;
        int budget = check ? FAST : retry;
        StringBuilder c = new StringBuilder();
        c.append("model_provider = \"")
                .append(providerId)
                .append("\"\nmodel = \"")
                .append(model)
                .append("\"\n");
        if (!check && fastMode) c.append("service_tier = \"fast\"\n");
        if (!effort.equals("default") && !(check && persistent()))
            c.append("model_reasoning_effort = \"").append(effort).append("\"\n");
        if (!check && desktopFeatures) c.append("review_model = \"").append(model).append("\"\n");
        if (!check && window > 0) c.append("model_context_window = ").append(window).append('\n');
        if (!check) c.append("tool_output_token_limit = 4096\n");
        long threshold = compactLimit > 0 ? compactLimit : window * 68 / 100;
        if (!check && threshold > 0)
            c.append("model_auto_compact_token_limit = ").append(threshold).append('\n');
        // 0.180.0 rejects untrusted in TOML. Its v2 RPC accepts and echoes it.
        c.append("sandbox_mode = \"")
                .append(check ? "read-only" : scope)
                .append("\"\napproval_policy = \"")
                .append(check ? "never" : approval.equals("untrusted") ? "on-request" : approval)
                .append("\"\n");
        c.append("allow_login_shell = false\ncheck_for_update_on_startup = false\nweb_search = \"")
                .append(!check && liveSearch ? "live" : "disabled")
                .append("\"\n");
        boolean useCode = false;
        boolean useHost = !check;
        c.append(
                        "[analytics]\nenabled = false\n[features]\ndaemon_auto_start = false\nshell_snapshot = false\ncode_mode = ")
                .append(useCode)
                .append("\ncode_mode_only = false\ncode_mode_host = ")
                .append(useHost)
                .append("\n");
        if (!check && interactive) c.append("default_mode_request_user_input = true\n");
        if (mode != AUTO)
            c.append("api_key_model_discovery = ").append(mode == CATALOG).append('\n');
        if (budget != DEFAULT_RETRY) c.append("unbounded_connection_retries = false\n");
        if (check) c.append("shell_tool = false\nimage_generation = false\ngoals = false\n");
        else {
            c.append("image_generation = ").append(imageGeneration).append('\n');
            if (desktopFeatures) c.append("goals = true\n");
        }
        c.append(
                "[shell_environment_policy]\ninherit = \"all\"\nexclude = [\"CODEX_PHONE_KEY\",\"OPENAI_API_KEY\",\"CODEX_API_KEY\"]\n");
        c.append("[model_providers.")
                .append(providerId)
                .append("]\nname = \"")
                .append(providerName)
                .append("\"\nbase_url = \"")
                .append(base)
                .append("\"\n");
        if (mode == CATALOG) c.append("model_catalog_url = \"").append(base).append("/models\"\n");
        c.append(
                        "env_key = \"CODEX_PHONE_KEY\"\nwire_api = \"responses\"\nrequires_openai_auth = false\nsupports_websockets = ")
                .append(!check && websocket)
                .append('\n');
        if (!check)
            c.append("stream_idle_timeout_ms = 300000\nwebsocket_connect_timeout_ms = 30000\n");
        if (budget != DEFAULT_RETRY)
            c.append("request_max_retries = 0\nstream_max_retries = ")
                    .append(budget == LIMITED ? 1 : 0)
                    .append('\n');
        if (!check && extraToml != null && !extraToml.trim().isEmpty())
            c.append("\n# Project-scoped MCP / extensions\n")
                    .append(validateExtraToml(extraToml))
                    .append('\n');
        return c.toString();
    }

    List<String> command(String id) {
        return command(id, null);
    }

    List<String> command(String id, List<String> images) {
        if (interactive) return Arrays.asList("app-server", "--stdio");
        List<String> args = new ArrayList<>();
        args.add("exec");
        if (!id.isEmpty()) {
            if (!validId(id)) throw new IllegalArgumentException("会话标识无效");
            args.add("resume");
        }
        args.addAll(Arrays.asList("--json", "--skip-git-repo-check", "--model", model));
        if (!effort.equals("default")) args.addAll(Arrays.asList("--effort", effort));
        if (images != null)
            for (String img : images)
                if (img != null && !img.trim().isEmpty()) {
                    args.add("--image");
                    args.add(img.trim());
                }
        if (id.isEmpty()) args.addAll(Arrays.asList("--sandbox", scope));
        else args.add(id);
        args.add("-");
        return args;
    }

    JSONObject attachment(File cwd, String id) {
        JSONObject p =
                J.obj(
                        "cwd",
                        cwd.getAbsolutePath(),
                        "model",
                        model,
                        "modelProvider",
                        providerId,
                        "approvalPolicy",
                        approval,
                        "approvalsReviewer",
                        "user",
                        "sandbox",
                        scope);
        if (interactive) J.put(p,"developerInstructions",
                "When a decision requires user input, use message_user.request_user_input when available. Group up to three related questions, "
                +"give concise choices, and allow custom answers. Never request credentials.");
        // null clears a remembered tier when resuming with Fast switched off.
        if (fastMode || !id.isEmpty()) J.put(p, "serviceTier", fastMode ? "fast" : JSONObject.NULL);
        if (id.isEmpty()) J.put(p, "ephemeral", false);
        else J.put(p, "threadId", id);
        return p;
    }

    JSONObject turn(String id, String text) {
        return turn(id, text, null);
    }

    JSONObject turn(String id, String text, List<String> images) {
        JSONArray inp = new JSONArray();
        if (images != null)
            for (String img : images)
                if (img != null && !img.trim().isEmpty())
                    inp.put(J.obj("type", "localImage", "path", img.trim()));
        inp.put(J.obj("type", "text", "text", text, "text_elements", J.arr()));
        JSONObject p = J.obj("threadId", id, "input", inp);
        if (fastMode) J.put(p, "serviceTier", "fast");
        if (!effort.equals("default")) J.put(p, "effort", effort);
        return p;
    }

    // Only match an explicit HTTP response or status field. Durations and log timestamps are data.
    private static final Pattern STATUS =
            Pattern.compile(
                    "(?i)\\b(?:http(?:/[0-9]+(?:[.][0-9]+)?)?(?:[ \\t]+(?:response|error))?|(?:http[ _-]?)?status(?:[ _-]?code)?)\\b[\\\"']?(?:[ \\t]*[:=][ \\t]*|[ \\t]+)[\\\"']?([45][0-9]{2})(?![0-9a-z_]|[.][0-9]|[ \\t]*(?:ms|milliseconds?|seconds?)\\b)");
    private static final Pattern REASON =
            Pattern.compile(
                    "(?im)^[ \\t]*(401 +unauthorized|402 +payment required|403 +forbidden|404 +not found|408 +request timeout|429 +too many requests|500 +internal server error|502 +bad gateway|503 +service unavailable|504 +gateway timeout)\\b");

    static String statusCode(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        Matcher m = STATUS.matcher(raw);
        String last = "";
        while (m.find()) last = m.group(1);
        if (!last.isEmpty()) return last;
        Matcher reason = REASON.matcher(raw);
        return reason.find() ? reason.group(1).substring(0, 3) : "";
    }

    static String choose(String primary, String fallback) {
        if (primary == null || primary.isEmpty()) return fallback == null ? "" : fallback;
        if (primary.startsWith("HTTP ") || fallback == null) return primary;
        if (fallback.startsWith("HTTP ") && primary.startsWith("连接中断")) return fallback;
        return primary;
    }

    static int catalogStatus(String stderr) {
        int value = 0;
        for (String line : stderr.split("\n")) {
            String l = line.toLowerCase(Locale.ROOT);
            if (l.contains("/models?")
                    || l.contains("model catalog")
                    || l.contains("models_manager")
                    || l.contains("/models ")) {
                String code = statusCode(line);
                if (!code.isEmpty()) value = Integer.parseInt(code);
            }
        }
        return value;
    }

    static String startupIssue(String stderr) {
        // The process also reports background work such as the model catalog. Never assign
        // an HTTP status from stderr to a turn or replace a structured failure with it.
        StringBuilder filtered = new StringBuilder();
        for (String line : stderr.split("\n")) {
            String l = line.toLowerCase(Locale.ROOT);
            if (l.contains("/models")
                    || l.contains("model catalog")
                    || l.contains("models_manager")
                    || !statusCode(line).isEmpty()) continue;
            filtered.append(line).append('\n');
        }
        return issue(filtered.toString());
    }

    static String errorEvent(JSONObject error) {
        JSONObject info = J.object(error, "codexErrorInfo");
        for (String kind :
                new String[] {
                    "httpConnectionFailed",
                    "responseStreamConnectionFailed",
                    "responseStreamDisconnected",
                    "responseTooManyFailedAttempts"
                }) {
            int status = J.object(info, kind).optInt("httpStatusCode", -1);
            if (status >= 400 && status <= 599) return issue("HTTP " + status);
        }
        int status = error.optInt("httpStatusCode", -1);
        if (status >= 400 && status <= 599) return issue("HTTP " + status);
        String m = J.s(error, "message");
        String e = issue(m);
        if (e.startsWith("HTTP ")) return e;
        return choose(e, issue(error.toString()));
    }

    static String issue(String raw) {
        String m = raw == null ? "" : raw.toLowerCase(Locale.ROOT);
        String n = statusCode(m);
        if (!n.isEmpty()) {
            switch (n) {
                case "400":
                    return "HTTP 400 · 请检查模型、工具和推理档位是否受支持";
                case "402":
                    return "HTTP 402 · 请检查服务商账户余额";
                case "408":
                case "504":
                    return "HTTP " + n + " · 服务商或网关等待超时";
                case "503":
                case "502":
                    return "HTTP " + n + " · 服务暂时不可用，请稍后再试";
                case "401":
                    return "HTTP 401 · 请核对地址和凭据是否匹配";
                case "403":
                    return "HTTP 403 · 请求被拒绝，具体原因需结合服务商记录确认。";
                case "404":
                    return "HTTP 404 · 请核对地址前缀、Responses 支持和模型名";
                case "429":
                    return "HTTP 429 · 已限流或额度不足，请稍后再试";
                default:
                    return "HTTP " + n + " · 请核对服务商、模型与推理档位";
            }
        }
        if (m.contains("model_not_found")
                || m.contains("model not found")
                || m.contains("does not exist or you do not have access"))
            return "模型不可用，请检查模型名和账户权限";
        if (m.contains("rate limit exceeded") || m.contains("rate_limit_exceeded"))
            return "已限流，请稍后再试";
        if (m.contains("quota exceeded")
                || m.contains("insufficient_quota")
                || m.contains("spend limit")) return "额度不足，请查看服务商用量";
        if (m.contains("model is at capacity") || m.contains("overloaded")) return "模型繁忙，请稍后再试";
        if (m.contains("invalid_api_key") || m.contains("incorrect api key"))
            return "密钥校验失败，请核对服务商和凭据";
        if (m.contains("incomplete response returned")
                || m.contains("response.incomplete")
                || m.contains("stream closed before response.completed")) return "回复不完整，未收到成功结束确认";
        if (m.contains("invalid_request_error")
                || m.contains("unsupported_value")
                || m.contains("unsupported_parameter")) return "请求参数不受支持，请检查模型、档位和工具选项";
        if (m.contains("server_error")) return "server_error · 上游未完成请求";
        if (m.contains("cannot link executable")
                || m.contains("dlopen failed")
                || m.contains("library ") && m.contains("not found"))
            return "Android 无法载入运行库，请打开本机检查";
        if (m.contains("permission denied") || m.contains("error=13"))
            return "设备拒绝执行或读写，请检查手机系统和应用安装位置";
        if (m.contains("no such file") || m.contains("error=2")) return "缺少执行文件或工作目录，请运行本机检查";
        if (m.contains("certificate")
                || m.contains("unknownissuer")
                || m.contains("cert_verify_failed")) return "TLS 证书校验异常，请检查地址和设备时间";
        if (m.contains("handshake") || m.contains("tls")) return "TLS 或连接握手未完成，未确认 HTTP 响应";
        if (m.contains("dns") || m.contains("name resolution") || m.contains("unknownhost"))
            return "域名解析失败，未确认 HTTP 响应";
        if (m.contains("not found") && m.contains("thread")) return "找不到原会话，可新建对话继续";
        if (m.contains("config.toml") || m.contains("configuration"))
            return "引擎配置未通过校验，请核对模型、地址与档位";
        if (m.contains("timed out") || m.contains("timeout")) return "请求超时，请检查网络与服务商状态";
        if (m.contains("reasoning") && m.contains("effort")) return "当前模型不支持这个思考深度，请改为默认";
        if (m.contains("error sending request")
                || m.contains("stream")
                || m.contains("connection")
                || m.contains("network")
                || m.contains("dns")) return "连接中断，当前任务未确认完成";
        return "";
    }
}
