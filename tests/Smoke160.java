package dev.spike.codex;

import java.util.*;
import org.json.JSONArray;

/** Exercise the UI decisions against the real provider codec and permission resolver. */
public class Smoke160 {
    private static final List<String> names = new ArrayList<>();
    private static void check(boolean ok, String name) {
        if (!ok || names.contains(name)) throw new AssertionError(name);
        names.add(name);
    }

    public static void main(String[] args) {
        String base = "https://" + WorkspaceFiles.HOST + "/v1";
        Profile fresh = UiOptions.start(base + "/responses", null);
        check(fresh.base.equals(base), "normalize provider address");
        check(fresh.interactive && fresh.approval.equals("on-request"), "interactive approvals");
        check(fresh.scope.equals("workspace-write") && !fresh.fullTrust(), "project edits only");
        check(fresh.effort.equals("medium") && !fresh.fastMode, "balanced startup");
        check(!fresh.imageGeneration && !fresh.liveSearch && !fresh.websocket, "no opt-in features");
        check(fresh.toml().contains("wire_api = \"responses\""), "native responses");
        check(UiOptions.discovered(fresh, List.of(), null) == fresh, "no listing required");
        check(UiOptions.discovered(fresh, List.of("unknown", fresh.model), null) == fresh,
                "prefer compatible known model");
        Profile chosen = UiOptions.discovered(fresh,
                List.of("whisper-1", "not a name", "gpt-test", "text-embedding-3-small"), null);
        check(chosen.model.equals("gpt-test"), "choose first valid chat model");
        check(UiOptions.start(base, chosen) == chosen, "preserve prior configuration");
        check(UiOptions.discovered(chosen, List.of("new"), chosen) == chosen, "reconnect keeps model");
        boolean invalid = false;
        try { UiOptions.start("bad", null); } catch (IllegalArgumentException bad) { invalid = true; }
        check(invalid, "invalid address rejected before query");

        ProviderStore store = new ProviderStore();
        ProviderStore.Entry entry = store.upsert(null, "local", chosen, true);
        store.updateModel(entry.id, "new-model");
        store.updateEffort(entry.id, "high");
        Profile restored = ProviderStore.fromJson(store.toJson()).active().profile;
        check(restored.model.equals("new-model"), "model persisted");
        check(restored.effort.equals("high"), "depth persisted together");
        check(restored.scope.equals(chosen.scope) && restored.approval.equals(chosen.approval),
                "model selection keeps access");
        for (int i=0; i<Profile.EFFORTS.length; i++)
            check(restored.withEffort(UiOptions.effortValue(i, "")).effort.equals(Profile.EFFORTS[i]),
                    "depth " + Profile.EFFORTS[i]);

        UiOptions.Access a = new UiOptions.Access(restored, false);
        check(!a.changed() && a.level == PermissionDefaults.SESSION, "outside tap unchanged");
        a.mode(true);
        check(a.changed() && !a.saveAccess(), "plan alone does not grant access");
        a.scope = 0;
        a.approval = 1;
        check(a.plan && a.saveAccess(), "combine mode and access");
        Map<String,String> disk = new HashMap<>();
        PermissionDefaults one = new PermissionDefaults("p","one", k->disk.getOrDefault(k,""),disk::put);
        PermissionDefaults two = new PermissionDefaults("p","two", k->disk.getOrDefault(k,""),disk::put);
        one.save(a.level, a.choice());
        check(one.resolve(restored).scope.equals("read-only"), "current session saved");
        check(two.resolve(restored) == restored, "other session untouched");
        a.mode(false);
        a.level = PermissionDefaults.GLOBAL;
        one.save(a.level, a.choice());
        check(!a.plan && two.resolve(restored).scope.equals("workspace-write"), "explicit act default");
        check(two.resolve(restored).approval.equals("untrusted"), "approval inherited");
        a.level = PermissionDefaults.PROJECT;
        a.scope = 0;
        one.save(a.level, a.choice());
        check(two.resolve(restored).scope.equals("read-only"), "project still overrides global");
        one.save(a.level, null);
        check(two.resolve(restored).scope.equals("workspace-write"), "reset to inherited");
        a.scope = 2;
        a.approval = 2;
        check(a.choice().fullTrust(), "dangerous pair detectable before commit");
        UiOptions.Access reduce = new UiOptions.Access(a.choice(), false);
        reduce.mode(true);
        check(!reduce.needsTrust(), "entering plan cannot require a grant");
        UiOptions.Access resume = new UiOptions.Access(a.choice(), true);
        resume.mode(false);
        check(resume.needsTrust(), "resuming full access still asks");
        a.discard = true;
        check(!a.changed(), "discard pending changes on reset");
        check(!Operation.ENGINE.allowed(true, true) && Operation.NEXT.allowed(true, true),
                "busy gate preserves staging");
        for (String internal : List.of("wire_api","NoNewPrivs","ShadowGit","ELF","R8","Plan","Act","Oracle","WebSocket","HTTP","Termux"))
            check(!UiOptions.status(internal, false, "").contains(internal), "hidden " + internal);
        check(String.join(" ",Profile.EFFORTS).equals("default none minimal low medium high xhigh max ultra persistent")
                && UiOptions.EFFORT.length==10,"ten literal API effort labels");
        check(UiOptions.status("操作失败", false, "").contains("问题"), "failed state actionable");
        System.out.println(J.obj("checks", names.size(), "names", new JSONArray(names),
                "providerTraffic", false));
    }
}
