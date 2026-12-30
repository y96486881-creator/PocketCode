package dev.spike.codex;

import android.content.Context;

import java.util.*;

/** Resource positions are UI-only. Protocol enums remain the sole wire values. */
final class UiOptions {
    private UiOptions() {}

    static final int[] SCOPE = {R.string.scope_read, R.string.scope_write, R.string.scope_full};
    static final int[] APPROVAL = {
        R.string.approval_request, R.string.approval_untrusted, R.string.approval_never
    };
    static final int[] EFFORT = {
        R.string.effort_default,
        R.string.effort_none,
        R.string.effort_minimal,
        R.string.effort_low,
        R.string.effort_medium,
        R.string.effort_high,
        R.string.effort_xhigh,
        R.string.effort_max,
        R.string.effort_ultra,
        R.string.effort_persistent
    };

    static String[] labels(Context ctx, int[] labels) {
        String[] out = new String[labels.length];
        for (int i = 0; i < labels.length; i++) out[i] = ctx.getString(labels[i]);
        return out;
    }

    static int id(String value, String[] wire, int[] labels) {
        int i = Arrays.asList(wire).indexOf(value);
        return i < 0 ? R.string.custom_option : labels[i];
    }

    static String scope(Context ctx, String value) {
        return ctx.getString(id(value, Profile.SANDBOX, SCOPE));
    }

    static String approval(Context ctx, String value) {
        return ctx.getString(id(value, Profile.APPROVAL, APPROVAL));
    }

    static String effort(Context ctx, String value) {
        int index=Arrays.asList(Profile.EFFORTS).indexOf(value);
        return index<0?ctx.getString(R.string.custom_option):ctx.getString(EFFORT[index]);
    }

    static Profile permissions(Profile p, int scope, int approval, long win, long limit) {
        return p.options(Profile.SANDBOX[scope], Profile.APPROVAL[approval], win, limit);
    }

    static String effortValue(int index, String other) {
        return index < Profile.EFFORTS.length ? Profile.EFFORTS[index] : other.trim();
    }

    /** Safe, interactive defaults. A directory listing is optional for compatible endpoints. */
    static Profile start(String address, Profile existing) {
        Profile initial = new Profile(address, "gpt-5.4", "medium", true, true, false,
                "phone", "Phone", Profile.DIRECT, Profile.LIMITED, false, false, false);
        return existing != null && existing.base.equals(initial.base) ? existing : initial;
    }

    static Profile discovered(Profile start, List<String> models, Profile existing) {
        if (start == existing) return start;
        List<String> chats = ModelCatalog.filterModels(models, "", false, null);
        if (chats.contains(start.model)) return start;
        for (String item : chats) {
            try { return start.withModel(item); }
            catch (IllegalArgumentException invalid) { /* Skip malformed directory entries. */ }
        }
        return start;
    }

    /** Status is a summary. Tool output and transport errors stay in the diagnostic view. */
    static String status(String raw, boolean busy, String issue) {
        if (raw == null || raw.isEmpty()) return busy ? "正在处理…" : "准备好了";
        if (raw.equals(issue) || raw.contains("失败") || raw.contains("错误"))
            return "处理遇到问题，点设置查看体检";
        if (raw.contains("拒绝")) return "操作未获允许";
        if (raw.startsWith("Plan ·")) return "只出方案，不改文件";
        if (raw.startsWith("Act ·")) return "按所选权限动手修改";
        if (raw.contains("本机执行完成")) return "本机执行完成";
        if (raw.contains("等") && raw.contains("批")) return "等你确认";
        if (raw.length() <= 28 && raw.matches("[\\p{IsHan}0-9 ·，。…%]+")) return raw;
        return busy ? "正在处理…" : "准备好了";
    }

    /** Pending choices belong to one sheet. Closing an untouched sheet never creates overrides. */
    static final class Access {
        final Profile base;
        final boolean initialPlan;
        int level = PermissionDefaults.SESSION, scope, approval;
        boolean plan, discard;

        Access(Profile profile, boolean planning) {
            base = profile;
            initialPlan = plan = planning;
            scope = Arrays.asList(Profile.SANDBOX).indexOf(base.scope);
            approval = Arrays.asList(Profile.APPROVAL).indexOf(base.approval);
        }

        void mode(boolean planning) {
            if (!planning && plan && scope == 0) scope = 1;
            plan = planning;
        }

        Profile choice() {
            return permissions(base, scope, approval, base.window, base.compactLimit);
        }

        boolean saveAccess() {
            return level != PermissionDefaults.SESSION || !base.scope.equals(Profile.SANDBOX[scope])
                    || !base.approval.equals(Profile.APPROVAL[approval])
                    || initialPlan && !plan && scope == 0;
        }

        boolean needsTrust() {
            // Entering plan-only mode cannot require confirmation of an existing grant.
            return choice().fullTrust() && (saveAccess() || initialPlan && !plan);
        }

        boolean changed() {
            return !discard && (initialPlan != plan || saveAccess());
        }
    }
}
