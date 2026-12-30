package dev.spike.codex;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.*;

/** Deep checks use isolated fixtures. A path check alone never certifies SDK builds. */
final class ToolchainProbe {
    static final String CORE = "builtin", SDK = "android-sdk", EXTERNAL = "termux-shim";
    static final List<String> GENERAL =
            Collections.unmodifiableList(Arrays.asList("curl", "bash", "make", "jq", "sqlite3"));
    static final Map<String, String> RESTRICTED;

    static {
        Map<String, String> e = new HashMap<>();
        e.put("POCKETCODE_SHIM_NO_SU", "1");
        e.put("PC_RESTRICTED_SU", "1");
        RESTRICTED = Collections.unmodifiableMap(e);
    }

    static int noNewPrivs() {
        try (java.io.BufferedReader reader =
                new java.io.BufferedReader(new java.io.FileReader("/proc/self/status"))) {
            String line;
            while ((line = reader.readLine()) != null)
                if (line.startsWith("NoNewPrivs:"))
                    return Integer.parseInt(line.substring(11).trim());
        } catch (Exception denied) {
            /* Cannot attest to an unrestricted child. */
        }
        return -1;
    }

    static Map<String, String> policy(String scope, boolean allow, int nnp) {
        if (!allow) return SAFE;
        return new RootGate(allow, scope, nnp).step == RootGate.Step.READY ? TASK : RESTRICTED;
    }

    static final String BIN = "/data/data/com.termux/files/usr/bin/";
    static final String NO_SU = "POCKETCODE_SHIM_NO_SU";
    static final Map<String, String> SAFE = Collections.singletonMap(NO_SU, "1");
    static final String ALLOW_SU = "POCKETCODE_SHIM_ALLOW_SU";
    static final Map<String, String> TASK = Collections.singletonMap(ALLOW_SU, "1");
    static final String FREE_VIEW =
            "未启用 Root 探测（免 Root 视图）。BLOCKED 仅指免 Root 路径受阻，SKIP 表示尚未测量。不能据此断定真实任务中的工具不可用。";
    static final String TASK_VIEW = "按本轮策略检查外部工具。仅在已授权且系统允许时才尝试转接。";
    static final List<String> TOOLS =
            Collections.unmodifiableList(
                    Arrays.asList(
                            "clang", "gcc", "g++", "cargo", "rustc", "go", "gradle",
                            "kotlinc"));
    static final List<String> BUILTINS =
            Collections.unmodifiableList(
                    Arrays.asList("node", "npm", "python3", "pip3", "python", "pip", "npx", "pytest"));
    static final String PY =
            "import"
                + " ssl,sqlite3,zlib,_hashlib,_ctypes;print(sqlite3.connect(':memory:').execute('select"
                + " 1+1').fetchone()[0])";
    static final String JS = "console.log(require('node:crypto').randomBytes(2).length)";
    static final String PROJECT = "小项目测试";

    enum Status {
        PASS,
        PATH_ONLY,
        WARN,
        FAIL,
        BLOCKED,
        NOT_INSTALLED,
        ISOLATED_NO_ROOT,
        SANDBOX_NO_NEW_PRIVS,
        MISSING_PLATFORM_ASSET,
        SKIP
    }

    interface ToolRunner {
        NativeKit.Result run(
                File cwd, Map<String, String> env, int timeoutMs, String exe, String... args)
                throws Exception;
    }

    interface OfflineRunner {
        OfflineCheck.Outcome check(boolean deny) throws Exception;
    }

    static final class Row {
        final String name, source, version, detail, tool;
        final Status status;
        final long elapsedMs;

        Row(
                String name,
                String tool,
                String source,
                Status status,
                String version,
                long ms,
                String detail) {
            this.name = name;
            this.tool = tool;
            this.source = source;
            this.status = status;
            this.version = version;
            this.elapsedMs = ms;
            this.detail = detail;
        }

        boolean hardMissing() {
            return status==Status.NOT_INSTALLED || status==Status.MISSING_PLATFORM_ASSET
                    || status==Status.FAIL;
        }

        String guidance() {
            if(status==Status.PASS || status==Status.PATH_ONLY
                    || status==Status.SKIP && (tool.isEmpty() || tool.equals("Termux")))return "";
            boolean auth=status==Status.BLOCKED || status==Status.ISOLATED_NO_ROOT
                    || status==Status.SANDBOX_NO_NEW_PRIVS;
            String impact,repair;
            if(SDK.equals(source)){
                impact="本机 APK 构建或验签";
                repair="在工具链中重新导入 SDK 36";
            }else if(EXTERNAL.equals(source)){
                impact=tool.equals("Termux")?"外部工具转接":tool+" 外部任务";
                repair=tool.equals("Termux")?"安装并初始化 Termux":"在 Termux 安装对应工具";
            }else{
                if(tool.startsWith("py")||tool.startsWith("pip"))impact="Python 包安装或测试";
                else if(Arrays.asList("npm","npx","node").contains(tool))impact="JS 依赖或脚本";
                else if(tool.equals("git"))impact="版本管理与检查点";
                else if(tool.equals("rg"))impact="项目搜索";
                else if(GENERAL.contains(tool))impact="调用 "+tool+" 的本地脚本";
                else impact="本机命令或会话";
                repair="在运行库维护中核验组件，按提示恢复";
            }
            if(tool.equals("su")){
                impact="Root 转接与离屏自检";
                repair="恢复 Root 环境后重新快检";
            }
            if(auth)repair=status==Status.SANDBOX_NO_NEW_PRIVS?"当前会话受系统限制，改用内置工具":
                    "需要授权，在权限与安全中核对访问权限";
            else if(!hardMissing())repair="稍后重测或运行深度实测";
            return name+" · "+(auth?"访问受限":hardMissing()?"不可用":"未确认")
                    +"\n影响 "+impact+"。"+repair+"。";
        }

        JSONObject json() {
            return J.obj(
                    "name",
                    name,
                    "source",
                    source,
                    "status",
                    status.name(),
                    "version",
                    version,
                    "elapsedMs",
                    elapsedMs,
                    "detail",
                    detail);
        }
    }

    static final class Report {
        final List<Row> rows;
        final String projectEntry;
        final boolean taskMode;

        String view() {
            return taskMode ? TASK_VIEW : FREE_VIEW;
        }

        Report(List<Row> rows, String entry, boolean taskMode) {
            this.taskMode = taskMode;
            this.rows = Collections.unmodifiableList(new ArrayList<>(rows));
            projectEntry = entry;
        }

        JSONArray json() {
            JSONArray a = new JSONArray();
            for (Row r : rows) a.put(r.json());
            return a;
        }

        Row find(String name) {
            for (Row r : rows) if (r.name.equals(name)) return r;
            return null;
        }

        String text() {
            StringBuilder b = new StringBuilder();
            for (String src : Arrays.asList(CORE, SDK, EXTERNAL)) {
                b.append(
                        CORE.equals(src)
                                ? "内置核心（Hermetic Core）\n"
                                : SDK.equals(src)
                                        ? "\nAndroid SDK 36 · 构建与验签须深度实测\n"
                                        : "\n外部转接（Termux External）\n");
                if (src.equals(EXTERNAL)) b.append(view()).append('\n');
                for (Row r : rows)
                    if (r.source.equals(src)) {
                        b.append(r.status).append("  ").append(r.name);
                        if (!r.version.isEmpty()) b.append("  ").append(r.version);
                        b.append(" · ").append(Usage.duration(r.elapsedMs)).append("\n");
                        if (!r.guidance().isEmpty()) b.append("  ").append(r.guidance()).append('\n');
                        if (!r.detail.isEmpty()) b.append("  ").append(r.detail).append('\n');
                    }
            }
            return b.toString();
        }

        // A usable interpreter must pass BOTH version and evaluation. Project tests
        // and offline scenarios have no tool id, so they cannot promote/demote a tool.
        boolean usable(String tool) {
            return status(tool) == Status.PASS;
        }

        Status status(String tool) {
            if (tool.isEmpty()) return Status.SKIP;
            boolean seen = false;
            for (Row row : rows)
                if (tool.equals(row.tool)) {
                    if (row.status != Status.PASS) return row.status;
                    seen = true;
                }
            return seen ? Status.PASS : Status.SKIP;
        }

        boolean missing(String... tools) {
            for(String tool:tools)
                for(Row row:rows)if(tool.equals(row.tool) && row.hardMissing())return true;
            return false;
        }

        String interpreter() {
            switch (projectEntry) {
                case "npm test":
                    return "npm";
                case "test.js":
                    return "node";
                case "test.py":
                    return "python3";
                case "test.sh":
                    return "/system/bin/sh";
                default:
                    return "";
            }
        }

        String testCommand() {
            String exe = interpreter();
            if (exe.isEmpty()) return "";
            if (BUILTINS.contains(exe)) {
                if (!usable(exe) || exe.equals("npm") && !usable("node")) return "";
            }
            return exe.equals("npm") ? projectEntry : exe + " " + projectEntry;
        }
    }

    private final ToolRunner runner;
    private final OfflineRunner offline;
    private final List<Row> rows = new ArrayList<>();
    private File stage;
    private long externalDeadline;
    private String stop = "";

    private enum Test {
        VERSION,
        HOST,
        EXEC,
        SERVER,
        INIT,
        STATUS,
        SEARCH,
        PATCH,
        TWO,
        PROJECT
    }

    private final boolean taskMode;
    private NativeKit kit;
    private Map<String, String> policy = SAFE;

    ToolchainProbe context(NativeKit k, Map<String, String> env) {
        kit = k;
        policy = env;
        return this;
    }

    static Status deniedStatus(String all) {
        if (all.contains("PC_SHIM_SANDBOX_NO_NEW_PRIVS")) return Status.SANDBOX_NO_NEW_PRIVS;
        if (all.contains("PC_SHIM_ISOLATED_NO_ROOT")) return Status.ISOLATED_NO_ROOT;
        if (all.contains("PC_SHIM_MISSING")) return Status.NOT_INSTALLED;
        return Status.BLOCKED;
    }

    static List<Row> sdkRows(Status status, long elapsed) {
        return sdkRows(status, elapsed, new org.json.JSONArray());
    }

    private static List<Row> sdkRows(Status status, long elapsed, org.json.JSONArray steps) {
        List<Row> rows = new ArrayList<>();
        for (String k : AndroidSdk.COMMANDS) {
            long time = 0;
            for (int i = 0; i < steps.length(); i++) {
                JSONObject step = steps.optJSONObject(i);
                if (k.equals(J.s(step, "tool"))) time += step.optLong("ms");
            }
            rows.add(new Row(k, k, SDK, status, "", time, ""));
        }
        rows.add(new Row("android.jar", "android.jar", SDK, status, "", 0, ""));
        String detail =
                status == Status.PASS
                        ? "已验证 JAVA_HOME、ANDROID_JAR、DEX、16 KiB ZIP 对齐和签名"
                        : status == Status.NOT_INSTALLED
                                ? "可在运行库管理中下载或导入组件，普通会话可用"
                                : "请重新安装组件，普通会话可用";
        rows.add(new Row("最小 APK", "", SDK, status, "", elapsed, detail));
        return rows;
    }

    private void sdk() {
        long start = System.nanoTime();
        Status status = Status.NOT_INSTALLED;
        JSONArray steps = new JSONArray();
        if (kit != null) {
            try {
                kit.layer.sdk.validate(kit);
                status = kit.layer.sdk.status();
                if (status == Status.PASS) steps = SdkBuild.check(kit, null).getJSONArray("steps");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                status = Status.SKIP;
            } catch (Exception invalid) {
                if (status == Status.PASS) kit.layer.sdk.failedCheck();
                status =
                        kit.layer.sdk.status() == Status.MISSING_PLATFORM_ASSET
                                ? Status.MISSING_PLATFORM_ASSET
                                : Status.FAIL;
            }
        }
        rows.addAll(sdkRows(status, ms(start), steps));
    }

    ToolchainProbe(ToolRunner runner, OfflineRunner offline) {
        this(runner, offline, false);
    }

    ToolchainProbe(ToolRunner runner, OfflineRunner offline, boolean mode) {
        this.runner = runner;
        this.offline = offline;
        taskMode = mode;
        policy = mode ? TASK : SAFE;
    }

    Report snapshot(File stage, File project) throws IOException {
        this.stage = stage;
        rows.clear();
        stop = "";
        step("codex --version", "codex", Test.VERSION, "--version");
        step("codex-code-mode-host --help", "codex-code-mode-host", Test.HOST, "--help");
        step("git --version", "git", Test.VERSION, "--version");
        step("rg --version", "rg", Test.VERSION, "--version");
        for (String exe : BUILTINS) {
            boolean node = exe.equals("node");
            String flag = node || exe.equals("npm") || exe.equals("npx") ? "-v" : "--version";
            step(exe + " " + flag, exe, Test.VERSION, flag);
            if (node || exe.startsWith("python"))
                step(exe + " 算术", exe, Test.TWO, node ? "-e" : "-c", node ? JS : PY);
        }
        general();
        rows.addAll(sdkRows(kit.layer.sdk.status(), 0));
        Status ext = kit.absentTermux() ? Status.NOT_INSTALLED : Status.SKIP;
        for (String tool : TOOLS) rows.add(new Row(tool, tool, EXTERNAL, ext, "", 0, "待手动复核"));
        return new Report(rows, entry(project), false);
    }

    Report run(File stage, File project) throws IOException {
        return run(stage, project, true);
    }

    // Group checks cannot even open a loopback socket. Never run project code, a model,
    // external version scripts (e.g. a Gradle downloader) or the offline HTTP fixture here.
    Report toolsOnly(File dir) throws IOException {
        return run(dir, null, false);
    }

    private Report run(File stage, File project, boolean extended) throws IOException {
        this.stage = stage;
        rows.clear();
        stop = "";
        File sample = new File(stage, "sample.txt");
        NativeKit.write(sample, "pocket-check\n");
        step("codex --version", "codex", Test.VERSION, "--version");
        step("codex-code-mode-host --help", "codex-code-mode-host", Test.HOST, "--help");
        step("codex exec --help", "codex", Test.EXEC, "exec", "--help");
        step("codex app-server --help", "codex", Test.SERVER, "app-server", "--help");
        step("git --version", "git", Test.VERSION, "--version");
        step("git init", "git", Test.INIT, "init", "-q", "-b", "main");
        step("git status", "git", Test.STATUS, "status", "--porcelain");
        step("rg --version", "rg", Test.VERSION, "--version");
        step("rg 搜索", "rg", Test.SEARCH, "-F", "pocket-check", "sample.txt");
        step(
                "apply_patch",
                "apply_patch",
                Test.PATCH,
                "*** Begin Patch\n"
                        + "*** Update File: sample.txt\n"
                        + "@@\n"
                        + "-pocket-check\n"
                        + "+pocket-patched\n"
                        + "*** End Patch\n");
        if (extended) {
            offline(false);
            offline(true);
        }
        for (String tool : BUILTINS) {
            boolean js = tool.equals("node");
            String flag = js || tool.equals("npm") || tool.equals("npx") ? "-v" : "--version";
            Row v = step(tool + " " + flag, tool, Test.VERSION, flag);
            if (js || tool.startsWith("python")) {
                String arg = js ? "-e" : "-c", name = tool + " " + arg;
                if (v.status == Status.PASS) step(name, tool, Test.TWO, arg, js ? JS : PY);
                else skip(name, tool, CORE, "版本检查未通过");
            }
        }
        // Separate controlled fixture. Never run tests or lifecycle scripts in the user's project.
        File fixture = Files.createTempDirectory(stage.toPath(), "demo-").toFile();
        NativeKit.write(
                new File(fixture, "test_demo.py"),
                "import unittest, ssl, sqlite3, zlib\n"
                        + "class Demo(unittest.TestCase):\n"
                        + " def test_answer(self):self.assertEqual(6*7,42)\n");
        NativeKit.write(
                new File(fixture, "demo.test.js"),
                "require('node:test')('answer',()=>require('node:assert').equal(6*7,42))");
        NativeKit.write(
                new File(fixture, "package.json"),
                "{\"name\":\"pclocal\",\"version\":\"1.0.0\",\"scripts\":{\"test\":\"node"
                        + " --test\"}}");
        invoke(fixture, "python3 -m unittest", "", "python3", Test.PROJECT, 5000, "-m", "unittest");
        invoke(fixture, "node --test", "", "node", Test.PROJECT, 5000, "--test");
        invoke(fixture, "npm test", "", "npm", Test.PROJECT, 5000, "test");
        general();
        sdk();
        externalDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(taskMode ? 75 : 15);
        for (String tool : TOOLS) {
            if (kit != null && kit.absentTermux()) {
                rows.add(new Row(tool, tool, EXTERNAL, Status.NOT_INSTALLED, "", 0, "未安装 Termux"));
                continue;
            }
            if (!extended) {
                boolean present = new File(BIN, tool).canExecute();
                rows.add(
                        new Row(
                                tool,
                                tool,
                                EXTERNAL,
                                Status.SKIP,
                                "",
                                0,
                                present ? "可见，未运行外部脚本" : "不可直接访问，请在权限组复核转接"));
                continue;
            }
            String flag =
                    tool.equals("go")
                            ? "version"
                            : tool.equals("kotlinc") ? "-version" : "--version";
            step(tool + " " + flag, tool, Test.VERSION, flag);
        }
        // Detection is read-only. Never run imported code in doctor or /init.
        if (!extended) return new Report(rows, "", false);
        String entry = entry(project);
        String source = CORE;
        skip(PROJECT, "", source, entry.isEmpty() ? "未找到最小测试入口" : entry + " · 待单独运行");
        return new Report(rows, entry, taskMode);
    }

    private void general() throws IOException {
        for (String n : GENERAL) step(n + " --version", n, Test.VERSION, "--version");
        NativeKit.write(new File(stage, "Makefile"), "all:\n\t@test 1 = 1 && echo 2\n");
        NativeKit.write(new File(stage, "two.txt"), "2\n");
        step("bash 算术", "bash", Test.TWO, "--noprofile", "--norc", "-c", "echo $((1+1))");
        step("make 规则", "make", Test.TWO, "-s");
        step("jq 表达式", "jq", Test.TWO, "-n", "1+1");
        step("sqlite3 内存库", "sqlite3", Test.TWO, ":memory:", "select 1+1;");
        step(
                "curl 本机读取",
                "curl",
                Test.TWO,
                "-q",
                "-fsS",
                "file://" + new File(stage, "two.txt").toURI().getRawPath());
    }

    static String entry(File root) {
        if (root == null || Files.isSymbolicLink(root.toPath())) return "";
        for (String name : Arrays.asList("test.sh", "test.js", "test.py")) {
            if (Files.isRegularFile(new File(root, name).toPath(), LinkOption.NOFOLLOW_LINKS))
                return name;
        }
        File pkg = new File(root, "package.json");
        if (Files.isRegularFile(pkg.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            try (java.io.InputStream in =
                    Files.newInputStream(pkg.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                String json =
                        new String(
                                NativeKit.read(in, 65536), java.nio.charset.StandardCharsets.UTF_8);
                Object script = J.object(new JSONObject(json), "scripts").opt("test");
                if (script instanceof String && !((String) script).trim().isEmpty())
                    return "npm test";
            } catch (Exception ignored) {
                /* No entry is safer than guessing a script. */
            }
        }
        return "";
    }

    // Separate explicit UI action, never called by the automatic probe. Recheck
    // both the entry and the relevant capability before running a fixed argv.
    Report projectTest(File root, Report previous) throws IOException {
        String entry = entry(root);
        if (entry.isEmpty() || !entry.equals(previous.projectEntry))
            throw new IOException("测试入口已变化，请重新检查");
        rows.clear();
        for (Row r : previous.rows) if (!r.name.equals(PROJECT)) rows.add(r);
        String exe = previous.interpreter();
        if (previous.testCommand().isEmpty()) skip(PROJECT, "", CORE, "解释器未通过");
        else invoke(root, PROJECT, "", exe, Test.PROJECT, 5000, exe.equals("npm") ? "test" : entry);
        return new Report(rows, entry, previous.taskMode);
    }

    private void offline(boolean deny) {
        String name = deny ? "离线模拟 · HTTP 403" : "离线模拟 · 对话";
        long start = System.nanoTime();
        if (Thread.currentThread().isInterrupted()) {
            skip(name, "", CORE, "已停止");
            return;
        }
        OfflineCheck.Outcome outcome;
        try {
            outcome = offline.check(deny);
        } catch (InterruptedException x) {
            Thread.currentThread().interrupt();
            outcome = OfflineCheck.Outcome.STOPPED;
        } catch (Exception ignored) {
            outcome = OfflineCheck.Outcome.ERROR;
        }
        boolean ok =
                outcome
                        == (deny
                                ? OfflineCheck.Outcome.DENIED_AS_EXPECTED
                                : OfflineCheck.Outcome.OK);
        Status status =
                outcome == OfflineCheck.Outcome.STOPPED
                        ? Status.SKIP
                        : ok ? Status.PASS : Status.FAIL;
        rows.add(new Row(name, "", CORE, status, "", ms(start), outcome.detail));
    }

    private Row skip(String name, String tool, String source, String reason) {
        Row row = new Row(name, tool, source, Status.SKIP, "", 0, reason);
        rows.add(row);
        return row;
    }

    Row versionCheck(File dir,String tool) {
        String flag=tool.equals("node")?"-v":"--version";
        return invoke(dir,tool+" "+flag,tool,tool,Test.VERSION,900,flag);
    }

    private Row step(String name, String exe, Test test, String... args) {
        boolean external = TOOLS.contains(exe);
        int timeout = 5000;
        if (Thread.currentThread().isInterrupted())
            return skip(name, exe, external ? EXTERNAL : CORE, "已停止");
        if (external) {
            long left = TimeUnit.NANOSECONDS.toMillis(externalDeadline - System.nanoTime());
            if (left <= 0 && stop.isEmpty()) stop = "本轮外部检查已达时间上限";
            if (!stop.isEmpty()) return skip(name, exe, EXTERNAL, stop);
            timeout = (int) Math.min(taskMode ? 20000 : 2500, left);
        }
        return invoke(stage, name, exe, exe, test, timeout, args);
    }

    private static long ms(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    private Row invoke(
            File dir,
            String name,
            String tool,
            String exe,
            Test test,
            int timeout,
            String... args) {
        long start = System.nanoTime();
        boolean external = TOOLS.contains(exe);
        String version = "", detail = "";
        Status status = Status.FAIL;
        try {
            NativeKit.Result result =
                    runner.run(
                            dir,
                            external && test != Test.PROJECT ? policy : SAFE,
                            timeout,
                            exe,
                            args);
            String out = result.output.trim();
            // A test can deliberately print fake linker errors or private fixture values.
            // Its result is determined by the process status, never its arbitrary output.
            String all = test == Test.PROJECT ? "" : out + "\n" + result.stderr;
            String link = linkerDetail(all);
            if (blocked(result.code, all) && (external || test==Test.VERSION)) {
                status = deniedStatus(all);
                detail = (external?blockReason(all):"需授权访问可执行文件") + (link.isEmpty() ? "" : " · " + link);
            } else if (!link.isEmpty()) {
                detail = link;
            } else if (result.code != 0) {
                if (external
                        && (all.contains("PC_SHIM_MISSING") || result.code == 127)
                        && test == Test.VERSION) {
                    status = Status.NOT_INSTALLED;
                    detail = "工具或脚本解释器未安装";
                } else detail = "退出码 " + result.code;
            } else {
                boolean pass;
                switch (test) {
                    case VERSION:
                        version = version(exe, all);
                        pass = !version.isEmpty();
                        if (!pass) {
                            status = Status.WARN;
                            detail = "未识别版本，未确认可用";
                        }
                        break;
                    case HOST:
                        pass = all.contains("codex-code-mode-host") && all.contains("--listen");
                        break;
                    case EXEC:
                        pass = all.contains("--json");
                        break;
                    case SERVER:
                        pass = all.contains("--stdio");
                        break;
                    case STATUS:
                        pass = out.contains("sample.txt");
                        break;
                    case SEARCH:
                        pass = out.equals("pocket-check");
                        break;
                    case PATCH:
                        pass =
                                NativeKit.readFile(new File(dir, "sample.txt"), 1000)
                                        .equals("pocket-patched\n");
                        break;
                    case TWO:
                        pass = out.equals("2");
                        if (pass) detail = "输出 2";
                        break;
                    case PROJECT:
                        pass = true;
                        detail = (exe.equals("npm") ? "npm test" : args[0]) + " · 退出码 0";
                        break;
                    case INIT:
                        pass = true;
                        break;
                    default:
                        throw new AssertionError(test);
                }
                if (pass) status = Status.PASS;
                else if (detail.isEmpty()) detail = test == Test.TWO ? "标准输出不等于 2" : "结果不符合预期";
            }
        } catch (InterruptedException x) {
            Thread.currentThread().interrupt();
            status = Status.SKIP;
            detail = "已停止";
        } catch (TimeoutException x) {
            if (taskMode && external) stop = "授权或命令超时，已停止后续探测";
            status = Status.WARN;
            detail = "单步超时（" + Usage.duration(timeout) + "）";
        } catch (Exception x) {
            String msg = String.valueOf(x.getMessage());
            if ((external || test==Test.VERSION)
                    && (x instanceof SecurityException
                            || x instanceof java.nio.file.AccessDeniedException
                            || blocked(-1, msg))) {
                String link = linkerDetail(msg);
                status = Status.BLOCKED;
                detail = (external?blockReason(msg):"需授权访问可执行文件") + (link.isEmpty() ? "" : " · " + link);
            } else {
                detail = linkerDetail(msg);
                if (detail.isEmpty()) detail = "命令无法启动或结果读取失败";
            }
        }
        // A denied built-in does not establish that the Termux bridge is blocked.
        if (external && (status == Status.BLOCKED
                || status == Status.ISOLATED_NO_ROOT
                || status == Status.SANDBOX_NO_NEW_PRIVS)) stop = "外部访问受限，已停止后续探测";
        if (external && status != Status.PASS) detail = BIN + exe + " · " + detail;
        Row row =
                new Row(name, tool, external ? EXTERNAL : CORE, status, version, ms(start), detail);
        rows.add(row);
        return row;
    }

    private static final Pattern DENIED =
            Pattern.compile(
                    "(?i)PC_SHIM_BLOCKED|error=(?:1|13)\\b|EACCES|EPERM|permission denied|operation"
                        + " not permitted|access denied|avc:\\s*denied|SELinux|termux.{0,32}(?:not"
                        + " installed|not"
                        + " found|unavailable|inaccessible|未安装|不存在|无法访问|不可访问)|未安装.{0,10}termux|(?:root|\\bsu\\b).{0,32}(?:required|needed|denied|authorization|permission|授权|权限)|(?:need|require|需|请求).{0,16}(?:root|\\bsu\\b)|拒绝访问|权限不足|需要提权|requires?"
                        + " superuser|su: (?:not found|inaccessible)");

    private static boolean blocked(int code, String s) {
        return code == 126 || DENIED.matcher(s).find();
    }

    private String blockReason(String s) {
        if (s.contains("PC_SHIM_SANDBOX_NO_NEW_PRIVS")) return "③ NoNewPrivs=1，内核限制。请在工具链组使用内置工具";
        if (s.contains("PC_SHIM_ISOLATED_NO_ROOT")) return "应用目录隔离，请在权限与安全组核对①转接开关和②会话完全访问";
        if (s.contains("unverified shim")) return "转接程序未通过完整性检查，未执行";
        if (taskMode) return "真实任务路径受阻，请检查 Termux 或系统授权";
        return s.contains("Termux bin unavailable")
                ? "Termux 未安装或目录不可访问，未调用 su"
                : "未调用 su。请在权限与安全组检查转接三项条件";
    }

    // Only extract bounded, typed fragments. Never echo stderr, arbitrary banners,
    // project output, command lines, exception text, headers or the process env.
    private static final Pattern SYMBOL =
            Pattern.compile("(?i)cannot locate symbol\\s+[\"']?([a-zA-Z0-9_.$@+:-]{1,1024})");
    private static final Pattern REFERENCED =
            Pattern.compile("(?i)referenced by\\s+[\"']?(/?[a-zA-Z0-9_./+@~-]{1,512})");
    private static final Pattern LIBRARY =
            Pattern.compile("(?i)library [\"']([a-zA-Z0-9_.+-]{1,128})[\"'] not found");
    private static final Pattern SECRET =
            Pattern.compile(
                    "(?i)sk[-_]|bearer|token|api[-_]?key|authorization|phone_key|secret|password");

    private static String safePart(String text) {
        return SECRET.matcher(text).find() ? "[已隐藏]" : text;
    }

    static String linkerDetail(String text) {
        Matcher sym = SYMBOL.matcher(text),
                ref = REFERENCED.matcher(text),
                lib = LIBRARY.matcher(text);
        String reason = "";
        if (sym.find()) reason = "cannot locate symbol \"" + safePart(sym.group(1)) + "\"";
        else if (lib.find()) reason = "library \"" + safePart(lib.group(1)) + "\" not found";
        else if (text.contains("CANNOT LINK EXECUTABLE") || text.contains("dlopen failed"))
            reason = "动态链接失败";
        if (!reason.isEmpty() && ref.find())
            reason += "\n  referenced by \"" + safePart(ref.group(1)) + "\"";
        return reason;
    }

    private static String version(String tool, String text) {
        if (tool.equals("aapt2")) {
            Matcher a =
                    Pattern.compile(
                                    "(?i)(?:android asset packaging tool[^\\n"
                                            + "]*? |aapt2 )(\\d+\\.\\d+(?:[.-]\\d+)*)")
                            .matcher(text);
            return a.find() ? a.group(1) : "";
        }
        String prefix;
        switch (tool) {
            case "codex":
                prefix = "codex(?:-cli)?\\s+";
                break;
            case "git":
                prefix = "git version\\s+";
                break;
            case "rg":
                prefix = "ripgrep\\s+";
                break;
            case "node":
                prefix = "(?=v)";
                break;
            case "python":
            case "python3":
                prefix = "Python\\s+";
                break;
            case "pip":
            case "pip3":
                prefix = "pip\\s+";
                break;
            case "bash":
                prefix = "GNU bash, version\\s+";
                break;
            case "make":
                prefix = "GNU Make\\s+";
                break;
            case "go":
                prefix = "go version go";
                break;
            case "jq":
                prefix = "jq-";
                break;
            case "clang":
            case "gcc":
            case "g++":
                prefix =
                        "(?:[^\\r"
                                + "\\n"
                                + "]{0,50}clang version|(?:gcc|g\\+\\+)(?: \\([^\\r"
                                + "\\n"
                                + ")]{1,70}\\))?)\\s+";
                break;
            case "java":
                prefix = "(?:openjdk|java)(?: version)?\\s+\"?";
                break;
            case "kotlinc":
                prefix = "(?:info: )?kotlinc(?:-jvm)?\\s+";
                break;
            case "apksigner":
            case "npm":
            case "npx":
            case "sqlite3":
                prefix = "";
                break;
            default:
                prefix = Pattern.quote(tool) + "\\s+";
        }
        Matcher m =
                Pattern.compile(
                                "(?im)^"
                                        + prefix
                                        + "(v?[0-9]{1,5}(?:\\.[0-9]{1,6}){1,4})(?=[\\s\"(+~-]|$)")
                        .matcher(text);
        return m.find() ? m.group(1) : "";
    }
}
