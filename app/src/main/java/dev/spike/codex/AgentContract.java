package dev.spike.codex;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Project-local, stable UTF-8 contract. Never used as a prompt or RPC parameter. */
final class AgentContract {
    static final String START = "<!-- POCKETCODE:ENV:START -->";
    static final String END = "<!-- POCKETCODE:ENV:END -->";
    static final String TEMPLATE = "# AGENTS.md\n\n## 项目说明\n- 目标\n- 构建与运行命令\n- 测试入口\n- 项目约束\n";
    static final String SHARED_NOTE =
            "公共目录 /sdcard 禁止直接执行脚本（noexec）。请用 sh test.sh、python3 -m <mod> 或 node"
                    + " <script>。不要把凭据或配置写入项目。"
                    + RuntimeLayer.SUPPORT;

    static synchronized void sharedNote(File root) throws IOException {
        String old = read(root);
        if (old != null && old.contains(SHARED_NOTE)) return;
        String sep = old != null && old.contains("\r\n") ? "\r\n" : "\n";
        save(root, old, (old == null ? "# AGENTS.md" : old) + sep + sep + SHARED_NOTE + sep);
    }

    private static final int LIMIT = 1024 * 1024;

    private AgentContract() {}

    // Reproducible content: no timestamps, elapsed times, raw output or paths.
    static String block(ToolchainProbe.Report report) {
        StringBuilder out =
                new StringBuilder(START)
                        .append("\n## PocketCode 本机环境\n")
                        .append("仅用 PASS 工具，依赖另查。按项目说明验证，报告结果。成品放项目内 out/，回复用相对链接。\n");
        out.append(
                        "pip 默认按项目隔离。需要私有 venv 时用 python3 -m venv \"$PC_VENV\" 并用 . \"$PC_VENV/bin/activate\" 激活。公共目录不支持执行文件或软链接。使用 python3 -m <mod> 或 node <script>。")
                .append(RuntimeLayer.SUPPORT)
                .append('\n');
        Set<String> seen = new LinkedHashSet<>();
        for (String source :
                Arrays.asList(ToolchainProbe.CORE, ToolchainProbe.SDK, ToolchainProbe.EXTERNAL)) {
            boolean core = source.equals(ToolchainProbe.CORE);
            out.append(
                    core
                            ? "### 内置核心\n"
                            : source.equals(ToolchainProbe.SDK)
                                    ? "### Android SDK 36 · 需整链构建与验签通过\n"
                                    : report.taskMode
                                            ? "### Termux 已授权外部检查\n"
                                            : "### Termux 未启用 Root 探测（免 Root 视图），受阻只指本次。\n");
            Map<ToolchainProbe.Status, List<String>> restricted = new LinkedHashMap<>();
            for (ToolchainProbe.Row row : report.rows) {
                String tool = row.tool;
                if (!row.source.equals(source) || tool.isEmpty() || !seen.add(tool)) continue;
                ToolchainProbe.Status status = report.status(tool);
                if (status != ToolchainProbe.Status.PASS) {
                    restricted.computeIfAbsent(status, k -> new ArrayList<>()).add(tool);
                    continue;
                }
                out.append("PASS · ").append(tool);
                if (!row.version.isEmpty()) out.append(' ').append(row.version);
                switch (tool) {
                    case "git":
                        out.append("  `git status --porcelain`");
                        break;
                    case "rg":
                        out.append("  `rg -F`");
                        break;
                    case "pytest":
                        out.append("  `python3 -m pytest`");
                        break;
                    case "node":
                        out.append("  `node -e 'console.log(1+1)'`");
                        break;
                    case "python3":
                        out.append("  `python3 -c 'print(1+1)'`");
                        break;
                }
                out.append('\n');
            }
            restricted.forEach(
                    (status, names) ->
                            out.append(status)
                                    .append(" · ")
                                    .append(String.join("、", names))
                                    .append('\n'));
        }
        if (report.usable("android.jar"))
            out.append("用 sh build.sh，已注入 JAVA_HOME、ANDROID_JAR、ANDROID_HOME。签名材料仅放私有临时目录。\n");
        String test = report.testCommand();
        if (!test.isEmpty()) out.append("检查脚本后验证 `").append(test).append("`\n");
        return out.append(END).toString();
    }

    static String merge(String existing, ToolchainProbe.Report report) throws IOException {
        String old = existing == null ? TEMPLATE : existing;
        return replace(old, block(report));
    }

    private static String replace(String old, String contents) throws IOException {
        String nl = old.contains("\r\n") ? "\r\n" : "\n";
        contents = contents.replace("\n", nl);
        int a = old.indexOf(START), b = old.indexOf(END);
        if (a < 0 && b < 0) {
            String gap =
                    old.isEmpty() || old.equals("\ufeff") ? "" : old.endsWith("\n") ? nl : nl + nl;
            return old + gap + contents + nl;
        }
        if (a < 0
                || b < a
                || a != old.lastIndexOf(START)
                || b != old.lastIndexOf(END)
                || !standalone(old, a, START)
                || !standalone(old, b, END)) throw new IOException("环境标记缺失、重复或不独占一行，已保留原文");
        return old.substring(0, a) + contents + old.substring(b + END.length());
    }

    private static boolean standalone(String text, int at, String mark) {
        int after = at + mark.length();
        return (at == 0 || (at == 1 && text.charAt(0) == '\ufeff') || text.charAt(at - 1) == '\n')
                && (after == text.length()
                        || text.startsWith("\n", after)
                        || text.startsWith("\r\n", after));
    }

    private static Path path(File root) throws IOException {
        if (!root.getAbsoluteFile().equals(root.getCanonicalFile())
                || !Files.isDirectory(root.toPath(), LinkOption.NOFOLLOW_LINKS))
            throw new IOException("项目目录无效");
        Path file = root.toPath().resolve("AGENTS.md");
        if (Files.isSymbolicLink(file)) throw new IOException("不能通过符号链接读写项目规则");
        return file;
    }

    static String read(File root) throws IOException {
        Path file = path(root);
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return null;
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("项目规则不是普通文件");
        try (InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = NativeKit.read(in, LIMIT);
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (IOException ex) {
            throw new IOException("无法安全读取项目规则，请检查 UTF-8 编码和 1 MiB 上限");
        }
    }

    static synchronized void save(File root, String expected, String next) throws IOException {
        byte[] bytes = next.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > LIMIT) throw new IOException("项目规则超过 1 MiB，已保留原文");
        if (!Objects.equals(expected, read(root))) throw new IOException("项目规则已被修改，请重新打开");
        if (!next.equals(expected)) NativeKit.put(path(root).toFile(), bytes);
    }

    static String stamp(NativeKit kit, Profile cfg, boolean allow) throws Exception {
        File slot = kit.layer.active();
        String policy =
                (cfg == null ? "read-only" : cfg.scope)
                        + "/"
                        + allow
                        + "/"
                        + ToolchainProbe.noNewPrivs();
        String facts =
                RuntimeLayer.PIN
                        + "/"
                        + policy
                        + "/"
                        + kit.absentTermux()
                        + "/"
                        + kit.layer.sdk.status()
                        + "/"
                        + (kit.layer.sdk.active() == null ? "-" : kit.layer.sdk.active().getName())
                        + "/"
                        + kit.layer.domestic()
                        + "/"
                        + slot.getName()
                        + "/"
                        + NativeKit.readFile(new File(slot, "complete"), 64);
        return "<!-- PC " + AppVersion.NAME + " "
                + RuntimeLayer.hash(facts.getBytes(StandardCharsets.UTF_8)).substring(0, 24)
                + " -->";
    }

    private static String digest(String data) throws IOException {
        try {
            return RuntimeLayer.hash(data.getBytes(StandardCharsets.UTF_8));
        } catch (Exception bad) {
            throw new IOException("无法校验环境区块", bad);
        }
    }

    private static String signedBlock(String stamp, ToolchainProbe.Report report)
            throws IOException {
        String body = block(report).substring(START.length());
        return START + "\n" + stamp + "\n<!-- PC block " + digest(body) + " -->" + body;
    }

    static boolean intact(String old, String stamp) throws IOException {
        if (old == null) return false;
        String text = old.replace("\r\n", "\n"), prefix = START + "\n" + stamp + "\n<!-- PC block ";
        int a = text.indexOf(prefix), b = text.indexOf(END);
        if (a < 0
                || b < a
                || a != text.lastIndexOf(START)
                || a != text.indexOf(START)
                || b != text.lastIndexOf(END)
                || !standalone(text, a, START)
                || !standalone(text, b, END)) return false;
        int start = a + prefix.length(), end = start + 64;
        return end + 4 <= b
                && text.startsWith(" -->", end)
                && text.substring(start, end)
                        .equals(digest(text.substring(end + 4, b + END.length())));
    }

    private static final Object updater = new Object();

    static synchronized void measured(File root, ToolchainProbe.Report report, String stamp)
            throws IOException {
        String old = read(root);
        save(root, old, replace(old == null ? TEMPLATE : old, signedBlock(stamp, report)));
    }

    // Existing managed text is refreshed lazily on project activation. Never run a
    // user script, a network probe, or an elevated command from this path.
    static boolean sync(NativeKit kit, File root, Profile cfg, boolean allow) throws Exception {
        synchronized (updater) {
            kit.prepare();
            try {
                kit.layer.sdk.validate(kit);
            } catch (Exception changed) {
                /* mark the SDK as unavailable */
            }
            if (kit.shared()) sharedNote(root);
            String old = read(root);
            if ((old == null || !old.contains(START))
                    && !kit.shared()
                    && !new File(root, "AndroidManifest.xml").isFile()) return false;
            String stamp = stamp(kit, cfg, allow);
            if (intact(old, stamp)) return false;
            ToolchainProbe.Report report = kit.environmentReport(root);
            String base = old == null ? TEMPLATE : old;
            save(root, old, replace(base, signedBlock(stamp, report)));
            return true;
        }
    }

    static synchronized void refresh(File root, ToolchainProbe.Report report) throws IOException {
        String old = read(root);
        save(root, old, merge(old, report));
    }
}
