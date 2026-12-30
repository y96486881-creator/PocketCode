package dev.spike.codex;

import java.io.*;
import java.nio.file.*;
import java.text.Normalizer;
import java.util.*;

/** Only a single validated directory component may leave the private store. */
final class WorkspaceBinding {
    static final String PUBLIC = "public", PRIVATE = "private", LEGACY = "legacy";

    static String preferred(String saved, boolean previouslyBound) {
        if (PUBLIC.equals(saved) || PRIVATE.equals(saved) || LEGACY.equals(saved)) return saved;
        return previouslyBound ? PUBLIC : PRIVATE;
    }

    private WorkspaceBinding() {}

    static String clean(String raw) {
        String value = Normalizer.normalize(raw == null ? "" : raw, Normalizer.Form.NFKC);
        if (Credentials.containsKey(value) || value.contains("://")) return "服务商";
        String s =
                value.replaceAll("[\\p{C}\\\\/:*?\"<>|]+", "_")
                        .replaceAll("[\\p{Z}\\s]+", " ")
                        .replaceAll("^[. _]+|[. _]+$", "");
        if (s.codePointCount(0, s.length()) > 48)
            s = s.substring(0, s.offsetByCodePoints(0, 48)).replaceAll("[. _]+$", "");
        if (s.isEmpty() || s.matches("(?i)(con|prn|aux|nul|com[0-9]|lpt[0-9])(\\..*)?"))
            return "服务商";
        return s;
    }

    static String fold(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFKC)
                .toUpperCase(Locale.ROOT)
                .toLowerCase(Locale.ROOT);
    }

    static boolean valid(String s) {
        return s != null && !s.isEmpty() && s.equals(clean(s));
    }

    static String available(String label, Set<String> used) {
        String base = clean(label), next = base;
        for (int i = 2; used.contains(fold(next)); i++) {
            String suffix = " (" + i + ")";
            int cap = Math.min(48 - suffix.length(), base.codePointCount(0, base.length()));
            next = base.substring(0, base.offsetByCodePoints(0, cap)).trim() + suffix;
        }
        return next;
    }

    static File child(File root, String name) throws IOException {
        if (!valid(name)) throw new IOException("工作区目录名无效");
        File dir = new File(root.getCanonicalFile(), name);
        if (Files.isSymbolicLink(dir.toPath()) || !dir.equals(dir.getCanonicalFile()))
            throw new IOException("工作区路径异常");
        return dir;
    }

    static File parent(File downloads) throws IOException {
        if (downloads == null || Files.isSymbolicLink(downloads.toPath()))
            throw new IOException("无法访问下载目录");
        File folder = child(NativeKit.dir(downloads), "PocketCode");
        if (!folder.isDirectory() && !folder.mkdir() && !folder.isDirectory())
            throw new IOException("无法创建公共目录");
        return child(downloads, "PocketCode");
    }

    static boolean usable(File root) {
        try {
            return root.isDirectory()
                    && root.canRead()
                    && root.canWrite()
                    && !Files.isSymbolicLink(root.toPath())
                    && root.equals(root.getCanonicalFile());
        } catch (Exception ignored) {
            return false;
        }
    }

    /** Fresh entries never adopt a pre-existing directory, even after a reinstall. */
    static File bind(
            ProviderStore store, ProviderStore.Entry entry, File downloads, boolean allowed) {
        if (!allowed || entry == null || store.byId(entry.id) != entry) return null;
        try {
            File root = parent(downloads);
            File chosen;
            if (!entry.bound) {
                Set<String> used = new HashSet<>();
                for (ProviderStore.Entry other : store.entries)
                    if (other != entry) used.add(fold(other.directory));
                String[] list = root.list();
                if (list == null) return null;
                for (String name : list) used.add(fold(name));
                String fresh = available(entry.directory, used);
                chosen = child(root, fresh);
                if (!chosen.mkdir()) return null;
                entry.directory = fresh;
                entry.bound = true;
            } else {
                chosen = child(root, entry.directory);
                if (!chosen.isDirectory() && !chosen.mkdir()) return null;
            }
            if (!usable(chosen)) return null;
            File probe = File.createTempFile(".pc-write-", ".tmp", chosen);
            if (!probe.delete()) return null;
            return chosen;
        } catch (IOException | RuntimeException denied) {
            return null;
        }
    }

    static boolean attach(
            ProviderStore store, ProviderStore.Entry entry, File downloads, String name)
            throws IOException {
        if (entry == null || !valid(name) || store.byId(entry.id) != entry) return false;
        for (ProviderStore.Entry other : store.entries)
            if (other != entry && fold(other.directory).equals(fold(name))) return false;
        File folder = child(parent(downloads), name);
        if (!usable(folder)) return false;
        entry.directory = name;
        entry.bound = true;
        return true;
    }
}
