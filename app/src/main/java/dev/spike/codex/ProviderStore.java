package dev.spike.codex;

import org.json.*;

import java.util.*;

/**
 * Multi-provider profile store with per-provider isolated workspace scope and idempotent 0.3.7
 * migration.
 */
final class ProviderStore {
    static final class Entry {
        final String id;
        String label;
        String directory;
        boolean bound;
        Profile profile;
        final String scope;
        final List<String> cachedModels = new ArrayList<>();
        final List<String> pinnedModels = new ArrayList<>();
        boolean pinned;
        int maxTurns; // Persisted key. Counts settled model responses including tool continuations.

        // exec --json exposes only a turn sum. Use native app-server notifications
        // for capped providers, keeping the configured sandbox and approval policy.
        static Profile metered(Profile p,int limit) {
            if(limit<=0 || p.interactive)return p;
            return new Profile(p.base,p.model,p.effort,true,p.scope,p.websocket,p.providerId,p.providerName,
                    p.discovery,p.retry,p.liveSearch,p.desktopFeatures,p.codeMode,p.approval,
                    p.window,p.compactLimit,p.fastMode,p.imageGeneration);
        }

        static int budget(String text) {
            if (text.trim().isEmpty()) return 0;
            try {
                int n=Integer.parseInt(text.trim());
                if(n>=0) return n;
            } catch(NumberFormatException ignored) {}
            throw new IllegalArgumentException("请求上限须为非负整数，0 表示不限");
        }
        long updatedAt;
        long modelsFetchedAt;

        Entry(
                String id,
                String label,
                Profile profile,
                String scope,
                boolean pinned,
                long updatedAt,
                long modelsFetchedAt) {
            this.id = id;
            this.label = cleanLabel(label, profile);
            this.directory = WorkspaceBinding.clean(this.label);
            this.profile = profile;
            this.scope = scope;
            this.pinned = pinned;
            this.updatedAt = updatedAt;
            this.modelsFetchedAt = modelsFetchedAt;
        }

        static String cleanLabel(String raw, Profile p) {
            String s = raw == null ? "" : J.clean(raw).replace('\n', ' ').trim();
            if (s.length() > 48) s = s.substring(0, 48).trim();
            if (!s.isEmpty()) return s;
            if (p != null && !p.providerName.equalsIgnoreCase("Phone") && !p.providerName.isEmpty())
                return p.providerName;
            return p == null ? "默认服务商" : p.labelHost();
        }

        JSONObject toJson() {
            JSONArray cached = new JSONArray();
            for (String m : cachedModels) cached.put(m);
            JSONArray pins = new JSONArray();
            for (String m : pinnedModels) pins.put(m);
            JSONObject po;
            try {
                po = new JSONObject(profile.data());
            } catch (JSONException e) {
                throw new IllegalStateException(e);
            }
            return J.obj(
                    "id",
                    id,
                    "label",
                    label,
                    "profile",
                    po,
                    "scope",
                    scope,
                    "directory",
                    directory,
                    "bound",
                    bound,
                    "cachedModels",
                    cached,
                    "pinnedModels",
                    pins,
                    "pinned",
                    pinned,
                    "updatedAt",
                    updatedAt,
                    "maxTurns", maxTurns,
                    "modelsFetchedAt",
                    modelsFetchedAt);
        }

        static Entry fromJson(JSONObject o) {
            if (o == null) return null;
            String id = J.s(o, "id");
            String scope = J.s(o, "scope");
            JSONObject po = o.optJSONObject("profile");
            Profile p = po == null ? null : Profile.read(po.toString());
            if (!id.matches("[a-f0-9]{32}") || !scope.matches("[a-f0-9]{32}") || p == null)
                return null;
            Entry e =
                    new Entry(
                            id,
                            J.s(o, "label"),
                            p,
                            scope,
                            o.optBoolean("pinned"),
                            o.optLong("updatedAt", 0L),
                            o.optLong("modelsFetchedAt", 0L));
            try { e.maxTurns=budget(o.optString("maxTurns","")); }
            catch(IllegalArgumentException invalid) { e.maxTurns=0; }
            String dir = J.s(o, "directory");
            if (WorkspaceBinding.valid(dir)) {
                e.directory = dir;
                e.bound = o.optBoolean("bound", false);
            }
            JSONArray cached = J.array(o, "cachedModels");
            Set<String> seen = new LinkedHashSet<>();
            for (int i = 0; i < cached.length() && seen.size() < 5000; i++) {
                String m = cached.optString(i, "").trim();
                if (!m.isEmpty()) seen.add(m);
            }
            e.cachedModels.addAll(seen);
            JSONArray pins = J.array(o, "pinnedModels");
            Set<String> seenPins = new LinkedHashSet<>();
            for (int i = 0; i < pins.length() && seenPins.size() < 200; i++) {
                String m = pins.optString(i, "").trim();
                if (!m.isEmpty()) seenPins.add(m);
            }
            e.pinnedModels.addAll(seenPins);
            return e;
        }
    }

    final List<Entry> entries = new ArrayList<>();
    String activeId = "";
    boolean migratedFromLegacy;

    static String uid() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    static ProviderStore loadOrMigrate(
            String rawStore, String legacyProfileJson, String legacyScope) {
        ProviderStore store = fromJson(rawStore);
        if (store != null && !store.entries.isEmpty()) return store;
        ProviderStore fresh = new ProviderStore();
        Profile legacy =
                legacyProfileJson == null || legacyProfileJson.isEmpty()
                        ? null
                        : Profile.read(legacyProfileJson);
        if (legacy != null) {
            String scope =
                    (legacyScope != null && legacyScope.matches("[a-f0-9]{32}"))
                            ? legacyScope
                            : uid();
            Entry e =
                    new Entry(
                            uid(),
                            Entry.cleanLabel("", legacy),
                            legacy,
                            scope,
                            false,
                            System.currentTimeMillis(),
                            0L);
            fresh.entries.add(e);
            fresh.activeId = e.id;
            fresh.migratedFromLegacy = true;
        }
        return fresh;
    }

    static ProviderStore fromJson(String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        try {
            JSONObject root = new JSONObject(raw);
            JSONArray arr = J.array(root, "entries");
            ProviderStore store = new ProviderStore();
            Set<String> ids = new HashSet<>();
            for (int i = 0; i < arr.length(); i++) {
                Entry e = Entry.fromJson(arr.optJSONObject(i));
                if (e != null && ids.add(e.id) && store.byScope(e.scope) == null) store.insert(e);
            }
            String aid = J.s(root, "activeId");
            if (store.byId(aid) != null) store.activeId = aid;
            else if (!store.entries.isEmpty()) store.activeId = store.entries.get(0).id;
            return store;
        } catch (Exception ignored) {
            return null;
        }
    }

    String toJson() {
        JSONArray arr = new JSONArray();
        for (Entry e : entries) arr.put(e.toJson());
        return J.obj("version", 2, "activeId", activeId, "entries", arr).toString();
    }

    Entry byId(String id) {
        if (id == null || id.isEmpty()) return null;
        for (Entry e : entries) if (e.id.equals(id)) return e;
        return null;
    }

    Entry byScope(String scope) {
        if (scope == null || scope.isEmpty()) return null;
        for (Entry e : entries) if (e.scope.equals(scope)) return e;
        return null;
    }

    Entry active() {
        Entry e = byId(activeId);
        if (e != null) return e;
        if (!entries.isEmpty()) {
            activeId = entries.get(0).id;
            return entries.get(0);
        }
        return null;
    }

    List<Entry> ordered() {
        List<Entry> out = new ArrayList<>(entries);
        out.sort(
                (a, b) -> {
                    if (a.pinned != b.pinned) return a.pinned ? -1 : 1;
                    int cmp = Long.compare(b.updatedAt, a.updatedAt);
                    return cmp != 0 ? cmp : a.label.compareToIgnoreCase(b.label);
                });
        return out;
    }

    private void insert(Entry e) {
        Set<String> used = new HashSet<>();
        for (Entry old : entries) used.add(WorkspaceBinding.fold(old.directory));
        String fresh = WorkspaceBinding.available(e.directory, used);
        if (!e.directory.equals(fresh)) e.bound = false;
        e.directory = fresh;
        entries.add(e);
    }

    Entry upsert(String idOrNull, String label, Profile profile, boolean activate) {
        if (profile == null) throw new IllegalArgumentException("配置不能为空");
        long now = System.currentTimeMillis();
        Entry existing = byId(idOrNull);
        if (existing != null) {
            boolean baseChanged = !existing.profile.base.equals(profile.base);
            existing.label = Entry.cleanLabel(label, profile);
            existing.profile = profile;
            existing.updatedAt = now;
            if (baseChanged) {
                existing.cachedModels.clear();
                existing.modelsFetchedAt = 0L;
            }
            if (activate) activeId = existing.id;
            return existing;
        }
        Entry created = new Entry(uid(), label, profile, uid(), false, now, 0L);
        insert(created);
        if (activate || activeId.isEmpty()) activeId = created.id;
        return created;
    }

    Entry duplicate(String id) {
        Entry src = byId(id);
        if (src == null) return null;
        long now = System.currentTimeMillis();
        String copyLabel = src.label.endsWith(" (副本)") ? src.label : (src.label + " (副本)");
        Entry copy =
                new Entry(uid(), copyLabel, src.profile, uid(), false, now, src.modelsFetchedAt);
        copy.maxTurns=src.maxTurns;
        copy.cachedModels.addAll(src.cachedModels);
        copy.pinnedModels.addAll(src.pinnedModels);
        insert(copy);
        return copy;
    }

    boolean delete(String id) {
        Entry target = byId(id);
        if (target == null) return false;
        entries.remove(target);
        if (id.equals(activeId)) {
            List<Entry> rem = ordered();
            activeId = rem.isEmpty() ? "" : rem.get(0).id;
        }
        return true;
    }

    boolean setActive(String id) {
        Entry e = byId(id);
        if (e == null) return false;
        activeId = e.id;
        e.updatedAt = System.currentTimeMillis();
        return true;
    }

    boolean togglePin(String id) {
        Entry e = byId(id);
        if (e == null) return false;
        e.pinned = !e.pinned;
        return true;
    }

    boolean updateModel(String id, String model) {
        Entry e = byId(id);
        if (e == null) return false;
        e.profile = e.profile.withModel(model);
        e.updatedAt = System.currentTimeMillis();
        return true;
    }

    boolean updateEffort(String id, String effort) {
        Entry e = byId(id);
        if (e == null) return false;
        e.profile = e.profile.withEffort(effort);
        e.updatedAt = System.currentTimeMillis();
        return true;
    }

    boolean updateWrite(String id, boolean write) {
        Entry e = byId(id);
        if (e == null) return false;
        e.profile = e.profile.withWrite(write);
        e.updatedAt = System.currentTimeMillis();
        return true;
    }

    boolean updateCachedModels(String id, List<String> models, long fetchedAt) {
        Entry e = byId(id);
        if (e == null) return false;
        e.cachedModels.clear();
        if (models != null) {
            Set<String> seen = new LinkedHashSet<>();
            for (String m : models) {
                String t = m == null ? "" : m.trim();
                if (!t.isEmpty() && seen.size() < 5000) seen.add(t);
            }
            e.cachedModels.addAll(seen);
        }
        e.modelsFetchedAt = fetchedAt;
        return true;
    }

    boolean togglePinModel(String id, String model) {
        Entry e = byId(id);
        if (e == null || model == null || model.trim().isEmpty()) return false;
        String m = model.trim();
        if (e.pinnedModels.contains(m)) e.pinnedModels.remove(m);
        else e.pinnedModels.add(0, m);
        return true;
    }
}
