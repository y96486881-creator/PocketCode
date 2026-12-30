package dev.spike.codex;

import org.json.*;

import java.io.File;
import java.util.*;

/** A local inspection yields a bounded plan. Only an explicitly confirmed plan can go online. */
final class GroupChecks {
    enum Group {
        SECURITY("权限与安全"),
        MODEL("模型、思考与加速"),
        EXTENSIONS("扩展能力"),
        TOOLS("工具链与运行环境"),
        WORKSPACE("工作区、用量与偏好");
        final String title;

        Group(String title) {
            this.title = title;
        }

        boolean remote() {
            return this == MODEL || this == EXTENSIONS;
        }
    }

    enum Status {
        LOCAL,
        MISSING,
        INVALID,
        READY,
        ACCEPTED,
        REJECTED,
        UNCONFIRMED,
        STOPPED
    }

    enum Test {
        MODEL("模型", ""),
        SEARCH("联网搜索", "web_search"),
        IMAGE("绘图", "image_generation");
        final String label, type;

        Test(String label, String type) {
            this.label = label;
            this.type = type;
        }
    }

    interface Local {
        String security() throws Exception;

        String tools() throws Exception;

        String workspace() throws Exception;

        String model(Profile p) throws Exception;

        String extensions(Profile p) throws Exception;
    }

    static final class Plan {
        final Group group;
        final Profile profile;
        final Status status;
        final String text;
        final List<Test> tests;

        private Plan(Group g, Profile p, Status s, String msg, Test... items) {
            group = g;
            profile = p;
            status = s;
            text = msg;
            tests = Collections.unmodifiableList(Arrays.asList(items));
        }

        boolean ready() {
            return group.remote() && status == Status.READY && !tests.isEmpty();
        }

        String consent() {
            return "确认直连 "
                    + profile.labelHost()
                    + "？最多 "
                    + tests.size()
                    + " 次，每次最多输出 "
                    + LIMIT
                    + " 个词元。仅发固定短句和本组选项，不发项目、对话或附件。可能产生少量费用。";
        }
    }

    static final int LIMIT = 16;

    static Plan inspect(Group group, Local local, Profile p, String key) {
        try {
            switch (group) {
                case SECURITY:
                    return new Plan(group, null, Status.LOCAL, local.security());
                case TOOLS:
                    return new Plan(group, null, Status.LOCAL, local.tools());
                case WORKSPACE:
                    return new Plan(group, null, Status.LOCAL, local.workspace());
                default:
                    break;
            }
            if (p == null || key == null || key.isEmpty())
                return new Plan(group, p, Status.MISSING, "本地未满足前置条件 · 请先配置服务商、模型和密钥。");
            if (!Profile.keyOk(key))
                return new Plan(group, p, Status.INVALID, "本地配置异常 · 请重新填写密钥，去掉空格或换行。");
            ResponsesProbe.endpoint(p.base);
            if (group == Group.MODEL) {
                String hint =
                        p.model
                                + " · "
                                + p.effort
                                + (p.websocket ? " · WSS" : " · SSE")
                                + "\n"
                                + local.model(p)
                                + "\n"
                                + p.runtimeHint();
                if (p.persistent()) hint += "\n仅测连接与速度参数，不启动持续任务。";
                if (Profile.ULTRA.equals(p.effort)) hint += "\n探针只测 API 对 ultra 的接受度，实际任务由引擎转换。";
                return new Plan(group, p, Status.READY, hint, Test.MODEL);
            }
            String hint = local.extensions(p) + "\n语音 · " + Profile.VOICE_LIMIT;
            List<Test> tests = new ArrayList<>();
            if (p.liveSearch) tests.add(Test.SEARCH);
            if (p.imageGeneration) {
                tests.add(Test.IMAGE);
                hint += "\n" + Profile.IMAGE_LIMIT;
            }
            if (tests.isEmpty())
                return new Plan(group, p, Status.MISSING, hint + "\n本地未满足前置条件 · 搜索与绘图均关闭，未发请求。");
            return new Plan(
                    group,
                    p,
                    Status.READY,
                    hint + "\n分别校验已选工具声明。不执行搜索、不生成图片。",
                    tests.toArray(new Test[0]));
        } catch (Exception bad) {
            String fix =
                    group == Group.TOOLS
                            ? "请核验运行库或重新导入 SDK。"
                            : group == Group.EXTENSIONS
                                    ? "请检查插件设置与服务地址。"
                                    : group == Group.MODEL ? "请检查服务地址、模型名和本机引擎。" : "请检查存储权限与目录。";
            return new Plan(group, p, Status.INVALID, "本地配置异常 · " + fix);
        }
    }

    enum Fix {
        FAST("Fast", "fastMode"),
        ULTRA("Ultra", "effort"),
        SOCKET("WebSocket", "ws"),
        IMAGE("绘图", "imageGeneration"),
        SEARCH("联网搜索", "liveSearch"),
        ROOT("Root 转接", "");
        final String label, key;

        Fix(String label, String key) {
            this.label = label;
            this.key = key;
        }
    }

    static String names(Set<Fix> items) {
        List<String> labels = new ArrayList<>();
        for (Fix f : items) labels.add(f.label);
        return String.join("、", labels);
    }

    static Profile disabled(Profile p, Set<Fix> items) {
        try {
            JSONObject data = new JSONObject(p.data());
            for (Fix f : items)
                if (f != Fix.ROOT) J.put(data, f.key, f == Fix.ULTRA ? "default" : Boolean.FALSE);
            return Profile.parse(data);
        } catch (JSONException invalid) {
            throw new IllegalArgumentException();
        }
    }

    // Only explicit, option-specific evidence can suggest a change. Never infer support from a
    // timeout.
    static EnumSet<Fix> refused(Profile p, Test test, int status, String param, String code) {
        EnumSet<Fix> bad = EnumSet.noneOf(Fix.class);
        if (status == 401 || status == 402 || status == 403 || status == 429 || status >= 500)
            return bad;
        if (test == Test.MODEL
                && p.websocket
                && (status == 426
                        || status == 405
                        || status == 404 && param.isEmpty() && !code.equals("model_not_found")))
            bad.add(Fix.SOCKET);
        boolean explicit =
                "unsupported_parameter".equals(code)
                        || "unsupported_value".equals(code)
                        || "unsupported_tool".equals(code);
        if (status != 400 && status != 422 && !explicit) return bad;
        if (test == Test.MODEL) {
            if (p.fastMode && param.equals("service_tier")) bad.add(Fix.FAST);
            if (Profile.ULTRA.equals(p.effort)
                    && (param.equals("reasoning.effort") || param.equals("reasoning")))
                bad.add(Fix.ULTRA);
            if (p.websocket && param.equals("websocket")) bad.add(Fix.SOCKET);
        } else if (param.equals(test.type)
                || param.equals("tools")
                || param.startsWith("tools[")
                || param.startsWith("tools.")
                || code.equals("unsupported_tool")) {
            if (test == Test.SEARCH && p.liveSearch) bad.add(Fix.SEARCH);
            if (test == Test.IMAGE && p.imageGeneration) bad.add(Fix.IMAGE);
        }
        return bad;
    }

    static final class Report {
        final String state, reason, impact;
        boolean drawingUnverified;
        final EnumSet<Fix> fixes = EnumSet.noneOf(Fix.class);

        Report(String state, String reason, String impact) {
            this.state = state;
            this.reason = reason;
            this.impact = impact;
        }

        String plain() {
            return "当前状态　" + state + "\n\n原因　" + reason + "\n\n对使用的影响　" + impact;
        }
    }

    static Report permissions(
            RootGate gate, boolean notices, boolean battery, boolean files, boolean installs) {
        List<String> why = new ArrayList<>(), effect = new ArrayList<>();
        boolean restricted = gate.on && gate.step != RootGate.Step.READY;
        if (restricted) {
            why.add(gate.full ? "系统限制了 Root" : "当前会话未开放完全访问");
            effect.add("Root 转接用不了，内置工具仍可用");
        }
        if (!notices) {
            why.add("通知已关");
            effect.add("可能错过提问和审批");
        }
        if (!battery) {
            why.add("系统可能限制后台运行");
            effect.add("熄屏后长任务可能暂停");
        }
        if (!files) {
            why.add("未允许公共文件访问");
            effect.add("可继续用内部项目");
        }
        if (!installs) {
            why.add("未允许安装应用");
            effect.add("安装 APK 前需授权");
        }
        Report report =
                why.isEmpty()
                        ? new Report("可用", "基础权限检查通过", "可管理公共文件并接收任务提醒")
                        : new Report("部分可用", String.join("，", why), String.join("。", effect));
        if (restricted) report.fixes.add(Fix.ROOT);
        return report;
    }

    static Report summary(Plan plan) {
        if (plan.status == Status.INVALID)
            return new Report(
                    "不可用", plan.text.replace("本地配置异常 · ", ""), "本组没有通过本机检查。调整后再检测，不会发送请求。");
        if (plan.group == Group.WORKSPACE) {
            boolean ok = plan.text.contains("可读写");
            return new Report(
                    ok ? "可用" : "不可用",
                    ok ? "项目可以读写" : "无法打开项目目录",
                    ok ? "可以在这里编辑、构建和保存文件" : "请恢复文件权限或选择内部工作区");
        }
        if (plan.group == Group.TOOLS) {
            boolean missing =
                    plan.text.contains("NOT_INSTALLED")
                            || plan.text.contains("MISSING_PLATFORM_ASSET");
            boolean failed = plan.text.contains("FAIL ") || plan.text.contains("BLOCKED ");
            return new Report(
                    failed || missing ? "部分可用" : "可用",
                    failed ? "部分工具不可用或需要授权" : missing ? "部分可选组件还没安装" : "本机快检通过",
                    failed
                            ? "相关命令可能失败，可以在工具链设置中修复"
                            : missing ? "普通对话不受影响，构建前请装好对应工具" : "可使用已通过检查的工具，项目脚本未执行");
        }
        if (plan.status == Status.MISSING) {
            boolean off = plan.group == Group.EXTENSIONS && plan.text.contains("均关闭");
            return new Report(
                    "不可用",
                    off ? "没有开启搜索和绘图" : "还没填好服务商、模型或密钥",
                    off ? "可正常聊天，需要这些功能时再开" : "保存连接信息后才能请求模型");
        }
        return new Report(
                "部分可用",
                "本机配置已检查，服务商还没验证",
                plan.group == Group.MODEL ? "可以发短请求验证连接和所选档位" : "可以验证服务商是否接受工具，不会实际搜索或出图");
    }

    static Report remote(Plan plan, Profile current, Transport transport) {
        if (!plan.ready() || plan.profile != current)
            return new Report("不可用", "配置已经变化", "请重新检测，尚未发出请求");
        int yes = 0;
        boolean incomplete = false, drawing = false;
        List<String> reasons = new ArrayList<>();
        EnumSet<Fix> fixes = EnumSet.noneOf(Fix.class);
        for (Test t : plan.tests) {
            Result r = transport.send(current, t);
            fixes.addAll(r.fixes);
            boolean ok = r.status == Status.ACCEPTED;
            if (ok) yes++;
            String reason =
                    ok
                            ? (t == Test.MODEL ? "已收到回复" : "服务商接受了这项功能的请求")
                            : r.status == Status.STOPPED
                                    ? "检测已停止"
                                    : r.http == 401
                                            ? "密钥或地址需要核对"
                                            : r.http == 429
                                                    ? "请求太频繁或额度不足"
                                                    : r.status == Status.REJECTED
                                                            ? "服务商拒绝了这次请求"
                                                            : "暂时没收到完整回复";
            if (ok && t == Test.MODEL && r.incompleteTier) {
                incomplete = true;
                reason += "，部分档位未确认";
            }
            if (ok && t == Test.IMAGE) {
                drawing = true;
                reason += "，本机引擎未确认能出图";
            }
            reasons.add(t.label + " · " + reason);
            if (r.halt) break;
        }
        if (!fixes.isEmpty()) reasons.add(names(fixes) + " 未生效");
        boolean all = yes == plan.tests.size() && fixes.isEmpty() && !incomplete && !drawing;
        Report r =
                new Report(
                        all ? "可用" : yes > 0 ? "部分可用" : "不可用",
                        String.join("\n", reasons),
                        !fixes.isEmpty()
                                ? "可关掉已确认无效的选项，再按默认方式使用"
                                : !all
                                        ? "未确认的功能可能失败。设置保持不变，可以稍后复查"
                                        : plan.group == Group.MODEL
                                                ? "可以开始对话，实际速度和费用由服务商决定"
                                                : "可尝试启用的功能，实际搜索和出图仍取决于模型与引擎");
        r.drawingUnverified = drawing;
        r.fixes.addAll(fixes);
        return r;
    }

    static final class Result {
        final EnumSet<Fix> fixes = EnumSet.noneOf(Fix.class);
        final Status status;
        final String text;
        final boolean halt;
        int http;
        boolean incompleteTier;

        Result(Status s, String detail, boolean stop) {
            status = s;
            text = detail;
            halt = stop;
        }
    }

    interface Transport {
        Result send(Profile profile, Test test);
    }

    static String confirmed(Plan plan, Profile current, Transport transport) {
        if (!plan.ready() || current != plan.profile) return "未发送 · 选项或服务商已变化，请重新检测。";
        StringBuilder out = new StringBuilder();
        for (Test t : plan.tests) {
            Result r = transport.send(current, t);
            out.append(t.label).append(" · ").append(r.text).append('\n');
            if (r.halt) break;
        }
        return out + "\n" + plan.text;
    }

    static JSONObject body(Profile p, Test t) {
        boolean socket = t == Test.MODEL && p.websocket;
        JSONObject b =
                J.obj(
                        "model",
                        p.model,
                        "input",
                        J.arr(J.obj("role", "user", "content", "Reply OK.")),
                        "max_output_tokens",
                        LIMIT,
                        "store",
                        false);
        if (socket) J.put(b, "type", "response.create");
        else J.put(b, "stream", true);
        if (t == Test.MODEL) {
            if (p.fastMode) J.put(b, "service_tier", "priority");
            if (!p.persistent() && !"default".equals(p.effort))
                J.put(b, "reasoning", J.obj("effort", p.effort));
        } else {
            J.put(b, "tools", J.arr(J.obj("type", t.type)));
            J.put(b, "tool_choice", "none");
        }
        return b;
    }

    static boolean notifications(android.content.Context c) {
        android.app.NotificationManager manager =
                c.getSystemService(android.app.NotificationManager.class);
        return manager != null && manager.areNotificationsEnabled();
    }

    static boolean installs(android.content.Context c) {
        return c.getPackageManager().canRequestPackageInstalls();
    }

    static Local local(SessionRunner e) {
        NativeKit kit = e.kit;
        String project = e.project;
        return new Local() {
            public String security() {
                RootGate gate = RootGate.current(e);
                return gate.detail()
                        + "\n"
                        + gate.reason()
                        + "\n文件权限 · "
                        + (StorageAccess.granted(e) ? "已授权" : "未授权，公共目录需开启授权")
                        + "\n通知 · "
                        + (notifications(e) ? "可用" : "已关闭，请在系统通知设置开启")
                        + "\n安装来源 · "
                        + (installs(e) ? "已允许" : "未允许，安装自建 APK 时再授权")
                        + "\n未请求 su，未发起网络请求。";
            }

            public String tools() throws Exception {
                ToolchainProbe.Report report = kit.doctor(null);
                return "仅检查路径、权限和内置版本，没有编译或执行项目脚本。\n" + report.text();
            }

            public String workspace() throws Exception {
                File dir = new File(kit.projects, project);
                boolean usable = WorkspaceBinding.usable(dir);
                String mode = e.settings.text("appearance", "system");
                if (!Arrays.asList("dark", "light", "custom", "system").contains(mode))
                    throw new IllegalArgumentException();
                return (usable ? "当前项目目录 · 可读写" : "本地未满足前置条件 · 目录不可用，请切换工作区或检查文件权限")
                        + (kit.shared() ? " · 公共" : " · 私有")
                        + "\n用量 · "
                        + (e.s.totalInputTokens >= 0 ? "有本地记录" : "尚无本地记录")
                        + "\n主题 · "
                        + mode
                        + "\n实时速度 · "
                        + ("1".equals(e.settings.text("speed", "0")) ? "已显示" : "已隐藏");
            }

            public String model(Profile p) throws Exception {
                return NativeRpc.modelInfo(kit, p);
            }

            public String extensions(Profile p) throws Exception {
                File file = kit.projectConfigFile(project);
                if (file.exists()) {
                    if (java.nio.file.Files.isSymbolicLink(file.toPath()))
                        throw new java.io.IOException();
                    Profile.validateExtraToml(NativeKit.readFile(file, 32000));
                }
                return "项目扩展配置已检查，未启动第三方服务。\n联网搜索 · "
                        + (p.liveSearch ? "已请求，模型可能省略" : "已关闭")
                        + "　绘图 · "
                        + (p.imageGeneration ? "已请求" : "已关闭");
            }
        };
    }

    private GroupChecks() {}
}
