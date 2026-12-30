package dev.spike.codex;

import java.util.*;

/** Built-in slash commands for the mobile Codex composer. */
final class SlashCommands {
    static final class Cmd {
        final String name;
        final int label;
        final int desc;
        final boolean requiresInteractive;

        Cmd(String name, int label, int desc, boolean requiresInteractive) {
            this.name = name;
            this.label = label;
            this.desc = desc;
            this.requiresInteractive = requiresInteractive;
        }
    }

    static final class Parsed {
        final Cmd cmd;
        final String arg;

        Parsed(Cmd cmd, String arg) {
            this.cmd = cmd;
            this.arg = arg;
        }
    }

    static final List<Cmd> ALL =
            Collections.unmodifiableList(
                    Arrays.asList(
                            new Cmd("/plan", R.string.scope_read, R.string.cmd_plan_hint, false),
                            new Cmd("/build", R.string.cmd_build, R.string.cmd_build_hint, false),
                            new Cmd("/model", R.string.cmd_model, R.string.cmd_model_hint, false),
                            new Cmd(
                                    "/effort",
                                    R.string.effort_label,
                                    R.string.cmd_effort_hint,
                                    false),
                            new Cmd(
                                    "/compact",
                                    R.string.cmd_compact,
                                    R.string.cmd_compact_hint,
                                    true),
                            new Cmd("/diff", R.string.cmd_diff, R.string.cmd_diff_hint, false),
                            new Cmd("/undo", R.string.cmd_undo, R.string.cmd_undo_hint, false),
                            new Cmd("/files", R.string.cmd_files, R.string.cmd_files_hint, false),
                            new Cmd("/init", R.string.cmd_init, R.string.cmd_init_hint, false),
                            new Cmd("/new", R.string.cmd_new, R.string.cmd_new_hint, false),
                            new Cmd(
                                    "/export",
                                    R.string.cmd_export,
                                    R.string.cmd_export_hint,
                                    false)));

    // Keep the stable base-command inventory; optional workflow commands are registered separately.
    static final List<Cmd> EXTENDED = new ArrayList<>(ALL);

    static {
        EXTENDED.add(new Cmd("/memory", R.string.memory140, R.string.memory140, false));
        EXTENDED.add(new Cmd("/handoff", R.string.handoff140, R.string.handoff140, false));
        EXTENDED.add(new Cmd("/act", R.string.act140, R.string.act140, false));
        EXTENDED.add(new Cmd("/oracle", R.string.oracle140, R.string.oracle140, false));
        EXTENDED.add(new Cmd("/skill", R.string.cmd_skill, R.string.cmd_skill_hint, false));
    }

    static List<Cmd> match(String raw) {
        return match(raw, null);
    }

    static List<Cmd> match(String raw, android.content.Context ctx) {
        if (raw == null) return Collections.emptyList();
        String s = raw.trim();
        if (!s.startsWith("/") || s.contains("\n") || s.contains(" "))
            return Collections.emptyList();
        String q = s.toLowerCase(Locale.ROOT);
        List<Cmd> out = new ArrayList<>();
        for (Cmd c : EXTENDED) {
            if (c.name.startsWith(q)
                    || ctx != null
                            && ctx.getString(c.label)
                                    .toLowerCase(Locale.ROOT)
                                    .contains(q.substring(1))) out.add(c);
        }
        return out;
    }

    static Parsed parse(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (!s.startsWith("/")) return null;
        int sp = s.indexOf(' ');
        String head = (sp < 0 ? s : s.substring(0, sp)).toLowerCase(Locale.ROOT);
        String arg = sp < 0 ? "" : s.substring(sp + 1).trim();
        for (Cmd c : EXTENDED) {
            if (c.name.equals(head)) return new Parsed(c, arg);
        }
        return null;
    }

    private SlashCommands() {}
}
