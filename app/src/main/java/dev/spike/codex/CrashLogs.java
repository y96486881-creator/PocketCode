package dev.spike.codex;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;

final class CrashLogs {
    static final int MAX = 6000, IMPORT = 1024 * 1024;
    private static final Pattern PROC =
            Pattern.compile("\\bProcess:\\s*([A-Za-z0-9_.]+)(?::[A-Za-z0-9_.-]+)?\\s*,");
    private static final Pattern SENSITIVE =
            Pattern.compile(
                    "(?i)(?:authorization|cookie|bearer\\s|password|passwd|(?:api|private|access)[_-]?key|secret|token|session[_-]?id|gh[pousr]_|github_pat_|AKIA[A-Z0-9]{12}|eyJ[\\w-]+\\.[\\w-]+\\.)");

    static boolean valid(String pkg) {
        return pkg != null
                && pkg.length() <= 200
                && pkg.matches("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+");
    }

    static String prepare(String raw, String pkg, Set<String> secrets) throws IOException {
        if (pkg.isEmpty() && raw.length() > IMPORT) throw new IOException("日志过长，请截取相关部分再导入");
        if (!pkg.isEmpty() && !valid(pkg)) throw new IOException("请输入完整包名");
        String text = raw.replace("\r", "");
        if (!pkg.isEmpty()) {
            StringBuilder candidate = null;
            String last = "";
            boolean match = false;
            for (String line : text.split("\n")) {
                if (line.contains("FATAL EXCEPTION:") || line.startsWith("--------- beginning")) {
                    if (match) last = candidate.toString();
                    match = false;
                    candidate = new StringBuilder();
                    if (line.contains("FATAL EXCEPTION:")) candidate.append(line).append('\n');
                    continue;
                }
                Matcher proc = PROC.matcher(line);
                if (proc.find()) {
                    if (match) {
                        last = candidate.toString();
                        candidate = null;
                    }
                    match = pkg.equals(proc.group(1));
                    if (!match) {
                        candidate = null;
                        continue;
                    }
                    if (candidate == null) candidate = new StringBuilder();
                }
                if (match && candidate.length() < 32768) candidate.append(line).append('\n');
            }
            text = match ? candidate.toString() : last;
        }
        if (text.trim().isEmpty()) throw new IOException("没有找到该包的异常堆栈");
        for (String key : secrets) if (!key.isEmpty()) text = text.replace(key, "[已隐藏]");
        text = Credentials.redact(J.clean(text), "");
        StringBuilder b = new StringBuilder();
        boolean pem = false;
        for (String line : text.split("\n")) {
            if (line.contains("-----BEGIN ")) pem = true;
            if (pem || SENSITIVE.matcher(line).find()) b.append("[敏感内容已隐藏]");
            else
                b.append(
                        line.replaceAll("(?i)(?:https?|content|file)://\\S+", "[链接]")
                                .replaceAll("(?:/data/|/sdcard/|/storage/|/mnt/)\\S+", "[路径]")
                                .replaceAll("(?<![\\w.+-])[\\w.+-]{1,100}@[\\w.-]+\\.\\w+", "[邮箱]")
                                .replaceAll(
                                        "\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b|(?<!\\d)\\+?\\d{10,16}(?!\\d)",
                                        "[号码]"));
            b.append('\n');
            if (line.contains("-----END ")) pem = false;
            if (b.length() > MAX) break;
        }
        if (b.length() > MAX) return SessionState.head(b.toString(), MAX - 32) + "\n[堆栈已截断]";
        return b.toString().trim();
    }

    /** Never interpolate package names into a privileged command. Read only the crash buffer. */
    static String capture(String pkg, Set<String> secrets) throws Exception {
        if (!valid(pkg)) throw new IOException("请输入完整包名");
        String su = null;
        for (String f :
                new String[] {
                    "/system/bin/su",
                    "/system/xbin/su",
                    "/sbin/su",
                    "/su/bin/su",
                    "/data/adb/ksu/bin/su",
                    "/data/adb/ap/bin/su",
                    "/debug_ramdisk/su"
                })
            if (new File(f).canExecute()) {
                su = f;
                break;
            }
        if (su == null) throw new IOException("未找到 Root，请粘贴或导入日志");
        ProcessBuilder pb =
                new ProcessBuilder(
                        su,
                        "-c",
                        "/system/bin/logcat -b crash -d -t 1500 -v raw AndroidRuntime:E '*:S'");
        pb.environment().clear();
        pb.environment().put("PATH", "/system/bin:/system/xbin");
        pb.redirectError(ProcessBuilder.Redirect.to(new File("/dev/null")));
        Process p = pb.start();
        FutureTask<String> capture =
                new FutureTask<>(
                        () -> {
                            try (InputStream in = p.getInputStream()) {
                                return new String(
                                        NativeKit.read(in, IMPORT * 4), StandardCharsets.UTF_8);
                            }
                        });
        try {
            new Thread(capture, "pc-crash-read").start();
            p.getOutputStream().close();
            if (!p.waitFor(15, TimeUnit.SECONDS) || p.exitValue() != 0)
                throw new IOException("读取失败，请检查授权或导入日志");
            return prepare(capture.get(2, TimeUnit.SECONDS), pkg, secrets);
        } finally {
            p.destroyForcibly();
            capture.cancel(true);
        }
    }
}
