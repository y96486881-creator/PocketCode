package dev.spike.codex;

import java.util.*;
import java.util.regex.*;
import org.json.*;

/** A presentation-only run of consecutive successful reads. Never grants permission to execute. */
final class ActivityBatch {
    enum Kind { NONE, READ, LIST, SEARCH }

    final Kind kind;
    final List<String> ids = new ArrayList<>();
    long duration;
    boolean timed = true;

    ActivityBatch(Kind kind) { this.kind = kind; }

    void add(String id, SessionState.Row row) {
        ids.add(id);
        if (row.durationMs < 0) timed = false;
        else duration += row.durationMs;
    }

    String title(boolean open) {
        int n = ids.size();
        String label = kind == Kind.READ ? "查看 " + n + " 个文件"
                : kind == Kind.LIST ? "列出 " + n + " 个目录" : "搜索 " + n + " 次";
        return label + (timed ? " · " + time(duration) : "") + (open ? "  ▾" : "  ▸");
    }

    static String time(long ms) {
        return Usage.duration(ms);
    }

    private static Kind action(String type) {
        switch (type) {
            case "read": case "readFile": case "read_file": case "imageView": return Kind.READ;
            case "listFiles": case "list_files": case "list_dir": case "list_directory": return Kind.LIST;
            case "search": case "search_files": case "grep_files": case "webSearch": case "web_search": return Kind.SEARCH;
            default: return Kind.NONE;
        }
    }

    private static final Pattern SHELL = Pattern.compile("^(?:\\S*/)?(?:ba|z)?sh\\s+-l?c\\s+(['\"])(.*)\\1$");
    private static final Pattern COMPLEX = Pattern.compile("[\\r\\n;|&<>$()`]");
    static Kind classify(JSONObject item, SessionState.Row row) {
        if (!row.command()) {
            Kind k = action(J.s(item, "type"));
            return k != Kind.NONE ? k : action(J.s(item, "tool"));
        }
        JSONArray actions = J.array(item, "commandActions");
        if (actions.length() > 0)
            return actions.length() == 1 ? action(J.s(actions.optJSONObject(0), "type")) : Kind.NONE;
        String command = J.s(item, "command").trim();
        if (command.isEmpty()) return row.kind;
        Matcher wrapper = SHELL.matcher(command);
        if (wrapper.matches()) command = wrapper.group(2).trim();
        if (COMPLEX.matcher(command).find()) return Kind.NONE;
        String exe = command.split("\\s+", 2)[0];
        switch (exe.substring(exe.lastIndexOf('/') + 1)) {
            case "cat": case "head": case "tail": case "less": case "nl": return Kind.READ;
            case "sed": return command.matches("\\S+\\s+-n\\s+['\"]?[0-9]+(?:,[0-9$]+)?p['\"]?\\s+.+") ? Kind.READ : Kind.NONE;
            case "ls": case "tree": return Kind.LIST;
            case "rg": return command.matches(".*\\s--files(?:\\s.*)?") ? Kind.LIST : Kind.SEARCH;
            case "grep": case "egrep": return Kind.SEARCH;
            default: return Kind.NONE;
        }
    }
}
