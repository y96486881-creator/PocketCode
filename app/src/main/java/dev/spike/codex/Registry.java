package dev.spike.codex;

import org.json.*;

import java.net.URI;
import java.util.*;
import java.util.regex.*;

/** Line-preserving editor for scoped MCP and marketplace plugin tables. */
final class Registry {
    private static final Pattern HEADER =
            Pattern.compile(
                    "\\[(mcp_servers|plugins)\\.(?:\"([a-zA-Z0-9_@.-]+)\"|'([a-zA-Z0-9_@.-]+)'|([a-zA-Z0-9_-]+))(?:\\.([a-zA-Z0-9_-]+))?\\]");
    private static final Pattern PRIVATE =
            Pattern.compile(
                    "(?i)(?:api[_-]?key|password|secret|bearer|authorization|token|CODEX_PHONE_KEY|POCKETCODE_SHIM_|LD_PRELOAD|LD_LIBRARY_PATH)");

    static final class Server {
        String name = "", command = "", url = "";
        boolean enabled = true, plugin, advanced;
        List<String> args = new ArrayList<>();
        Map<String, String> env = new LinkedHashMap<>();

        String key() {
            return (plugin ? "plugins." : "mcp_servers.") + name;
        }

        void check() {
            if (!name.matches(plugin ? "[a-zA-Z0-9_.-]+@[a-zA-Z0-9_.-]+" : "[a-zA-Z0-9_-]{1,96}"))
                throw bad("请检查名称，插件使用 name@marketplace");
            if (!plugin && url.trim().isEmpty() == command.trim().isEmpty())
                throw bad("请单独填写命令或 HTTPS URL");
            if (!command.equals(command.trim())
                    || command.indexOf('\n') >= 0
                    || !J.clean(command).equals(command)) throw bad("命令中含无效字符");
            if (!url.isEmpty()) {
                try {
                    URI u = URI.create(url);
                    if (!"https".equalsIgnoreCase(u.getScheme())
                            || u.getHost() == null
                            || u.getPort() == 0
                            || u.getPort() > 65535
                            || u.getHost().startsWith("127.")
                            || u.getUserInfo() != null
                            || u.getRawQuery() != null
                            || u.getFragment() != null) throw new Exception();
                } catch (Exception e) {
                    throw bad("MCP URL 须使用 HTTPS 且不含凭据或查询参数");
                }
                if (!env.isEmpty() || !args.isEmpty()) throw bad("参数与环境变量仅适用于本地命令");
            }
            for (String k : env.keySet())
                if (!k.matches("[A-Za-z_][A-Za-z_0-9]*")
                        || PRIVATE.matcher(k).find()
                        || k.matches(
                                "(?i)(?:CODEX_.*|OPENAI_.*|LD_.*|PATH|HOME|BASH_ENV|ENV|NODE_OPTIONS|PYTHONPATH)"))
                    throw bad("环境变量名称无效或涉及凭据");
        }

        String render() {
            check();
            String h = plugin ? "plugins." + quote(name) : key();
            StringBuilder b = new StringBuilder("[" + h + "]\nenabled = " + enabled + "\n");
            if (plugin) return b.toString();
            if (!url.isEmpty()) return b + "url = " + quote(url) + "\n";
            b.append("command = ").append(quote(command)).append('\n');
            if (!args.isEmpty()) {
                List<String> a = new ArrayList<>();
                for (String x : args) a.add(quote(x));
                b.append("args = [").append(String.join(", ", a)).append("]\n");
            }
            if (!env.isEmpty()) {
                b.append('[').append(h).append(".env]\n");
                for (Map.Entry<String, String> kv : env.entrySet())
                    b.append(kv.getKey()).append(" = ").append(quote(kv.getValue())).append('\n');
            }
            return b.toString();
        }
    }

    static String quote(String s) {
        if (!s.equals(J.clean(s)) || s.contains("\n") || s.contains("\t")) throw bad("字段中含控制符");
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static IllegalArgumentException bad(String message) {
        return new IllegalArgumentException(message);
    }

    private static String clean(String line) {
        char quote = 0;
        for (int i = 0; i < line.length(); i++) {
            char x = line.charAt(i);
            if (quote == '"' && x == '\\') {
                i++;
                continue;
            }
            if (quote == 0 && x == '#') return line.substring(0, i).trim();
            if (quote == 0 && (x == '\'' || x == '"')) quote = x;
            else if (quote == x) quote = 0;
        }
        if (quote != 0 || line.contains("\"\"\"") || line.contains("'''"))
            throw bad("请使用单行 TOML 字符串");
        return line.trim();
    }

    private static String string(String s) {
        if (s.length() < 2 || !s.startsWith("\"") && !s.startsWith("'"))
            throw bad("请给 TOML 字符串加引号");
        if (s.startsWith("'") && s.endsWith("'")) return s.substring(1, s.length() - 1);
        try {
            return new JSONArray("[" + s + "]").getString(0);
        } catch (Exception e) {
            throw bad("无法读取字符串");
        }
    }

    final Map<String, Server> entries = new LinkedHashMap<>();
    private final List<String> lines = new ArrayList<>(), owners = new ArrayList<>();

    static void validate(String text) {
        new Registry(text);
    }

    Registry(String text) {
        Server cur = null;
        String section = "";
        Set<String> seen = new HashSet<>();
        for (String line : text.split("\n", -1)) {
            String s = clean(line);
            if (s.startsWith("[")) {
                Matcher m = HEADER.matcher(s);
                if (!m.matches()) throw bad("只允许项目 MCP 和插件表");
                String name =
                        m.group(2) != null
                                ? m.group(2)
                                : m.group(3) != null ? m.group(3) : m.group(4);
                cur = entries.computeIfAbsent(m.group(1) + "." + name, k -> new Server());
                cur.name = name;
                cur.plugin = m.group(1).equals("plugins");
                section = m.group(5) == null ? "" : m.group(5);
                if (!seen.add(cur.key() + "/" + section)) throw bad("重复配置表");
                if (!section.isEmpty() && !section.equals("env")) cur.advanced = true;
            } else if (!s.isEmpty()) {
                int eq = s.indexOf('=');
                if (cur == null || eq < 1) throw bad("请在表内使用单行键值");
                String k = s.substring(0, eq).trim(), v = s.substring(eq + 1).trim();
                if (!k.matches("[a-zA-Z_][a-zA-Z0-9_-]*")
                        || !seen.add(cur.key() + "/" + section + "/" + k)) throw bad("键名无效或重复");
                if (PRIVATE.matcher(k).find()
                        || Credentials.containsKey(v)
                        || PRIVATE.matcher(v).find()) throw bad("请勿写入密钥、凭据或转接开关");
                if (section.equals("env")) cur.env.put(k, string(v));
                else if (!section.isEmpty()) cur.advanced = true;
                else
                    switch (k) {
                        case "enabled":
                            if (!v.equals("true") && !v.equals("false")) throw bad("enabled 应为布尔值");
                            cur.enabled = Boolean.parseBoolean(v);
                            break;
                        case "command":
                            cur.command = string(v);
                            break;
                        case "url":
                            cur.url = string(v);
                            break;
                        case "args":
                            try {
                                JSONArray a = new JSONArray(v);
                                for (int i = 0; i < a.length(); i++) cur.args.add(a.getString(i));
                            } catch (Exception ex) {
                                throw bad("参数应为单行字符串数组");
                            }
                            break;
                        default:
                            cur.advanced = true;
                    }
            }
            lines.add(line);
            owners.add(cur == null ? "" : cur.key());
        }
        for (Server a : entries.values()) a.check();
    }

    String replace(String original, Server next) {
        if (next != null && entries.containsKey(next.key()) && !next.key().equals(original))
            throw bad("该名称已存在");
        if (next != null && entries.containsKey(original) && entries.get(original).advanced)
            throw bad("该表包含高级字段，请用原始 TOML 编辑");
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < lines.size(); i++)
            if (!owners.get(i).equals(original) || lines.get(i).trim().startsWith("#"))
                result.append(lines.get(i)).append('\n');
        if (next != null) result.append(next.render());
        return Profile.validateExtraToml(result.toString());
    }

    String toggle(Server a) {
        StringBuilder b = new StringBuilder();
        boolean main = false;
        for (int i = 0; i < lines.size(); i++) {
            String raw = lines.get(i), v = clean(raw);
            if (v.startsWith("[")) {
                Matcher m = HEADER.matcher(v);
                main = owners.get(i).equals(a.key()) && m.matches() && m.group(5) == null;
                if (main) {
                    b.append(raw).append("\nenabled = ").append(!a.enabled).append('\n');
                    continue;
                }
            }
            if (!main || !v.matches("enabled\\s*=.*")) b.append(raw).append('\n');
        }
        return Profile.validateExtraToml(b.toString());
    }
}
