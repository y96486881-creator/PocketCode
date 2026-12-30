package dev.spike.codex;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.json.*;

/** Private receipts for this exact project. No document URI, source contents or external paths. */
final class ImportLog {
    static final int SINGLES = 100;
    final LinkedHashMap<String,Long> sizes = new LinkedHashMap<>();
    final Map<String,Long> dates = new HashMap<>();
    final Set<String> singles = new HashSet<>();
    String archive = "";
    int skipped, nativeSkipped;
    boolean flattened;
    private long archivedAt;

    static final class Batch {
        final Map<String,Long> files = new LinkedHashMap<>();
        int skipped, nativeSkipped;
        String prefix = "";
        boolean recorded;
    }

    static File file(NativeKit kit, File root) throws Exception {
        String id = RuntimeLayer.hash(root.getAbsolutePath().getBytes(StandardCharsets.UTF_8));
        return new File(new File(kit.projectConfigs, "imports161"), id + ".json");
    }

    static ImportLog read(NativeKit kit, File root) throws Exception {
        File f = file(kit,root);
        ImportLog log = new ImportLog();
        if (Files.notExists(f.toPath(), LinkOption.NOFOLLOW_LINKS)) return log;
        if (!f.equals(f.getCanonicalFile()) || !f.isFile()) throw new IOException("记录不可用");
        JSONObject data = new JSONObject(NativeKit.readFile(f, 64 << 20));
        log.archive = J.s(data, "archive");
        log.skipped = data.optInt("skipped");
        log.nativeSkipped = data.optInt("nativeSkipped");
        log.flattened = data.optBoolean("flat");
        log.archivedAt = data.optLong("time");
        JSONArray rows = J.array(data,"files");
        if (rows.length() > Workspaces.MAX_FILES + SINGLES) throw new IOException("记录异常");
        for (int i=0; i<rows.length(); i++) {
            JSONArray item = rows.getJSONArray(i);
            String path = item.getString(0);
            log.sizes.put(path, item.getLong(1));
            if (item.length()>2) {
                log.singles.add(path);
                log.dates.put(path, item.getLong(2));
            }
        }
        return log;
    }

    private void write(NativeKit kit, File root) throws Exception {
        File dest = file(kit,root);
        RuntimeLayer.privateDir(dest.getParentFile());
        JSONArray rows = new JSONArray();
        for (Map.Entry<String,Long> item : sizes.entrySet()) {
            String path = item.getKey();
            JSONArray row = J.arr(path, item.getValue());
            if (singles.contains(path)) row.put((long)dates.get(path));
            rows.put(row);
        }
        NativeKit.write(dest, J.obj("archive",archive, "skipped",skipped,"nativeSkipped",nativeSkipped, "flat",flattened,
                "time",archivedAt, "files",rows).toString());
    }

    static boolean archive(NativeKit kit, File root, Batch batch, String source) {
        try {
            ImportLog log = new ImportLog();
            log.skipped = batch.skipped;
            log.nativeSkipped = batch.nativeSkipped;
            log.archive = source;
            log.flattened = !batch.prefix.isEmpty();
            log.archivedAt = System.currentTimeMillis();
            for (Map.Entry<String,Long> entry: batch.files.entrySet()) {
                if (!entry.getKey().startsWith(batch.prefix)) return false;
                log.sizes.put(entry.getKey().substring(batch.prefix.length()),entry.getValue());
            }
            log.write(kit,root);
            return true;
        } catch (Exception unavailable) { return false; }
    }

    static boolean document(NativeKit kit, File f) {
        try {
            File root = f.getParentFile();
            ImportLog old = read(kit,root);
            String path = f.getName();
            LinkedHashMap<String,Long> next = new LinkedHashMap<>();
            next.put(path,f.length());
            old.singles.add(path);
            old.dates.put(path,System.currentTimeMillis());
            int individual = 1;
            for (Map.Entry<String,Long> item : old.sizes.entrySet()) {
                if (path.equals(item.getKey())) continue;
                if (old.singles.contains(item.getKey()) && ++individual > SINGLES) continue;
                next.put(item.getKey(),item.getValue());
            }
            old.sizes.clear();
            old.sizes.putAll(next);
            old.write(kit,root);
            return true;
        } catch (Exception unavailable) { return false; }
    }

    Set<String> existing(File root, List<String> scanned) {
        Set<String> found = new HashSet<>(scanned);
        for (String path : sizes.keySet()) {
            if (found.contains(path)) continue;
            try { WorkspaceFiles.resolve(root,path); found.add(path); }
            catch (IOException missing) { /* Retain the original path as unavailable. */ }
        }
        return found;
    }

    long date(String path) { return dates.getOrDefault(path,archivedAt); }

    String summary() {
        if (sizes.isEmpty()) return "本项目暂无导入记录。升级前的文件请在「全部」搜索。";
        return "记录 " + sizes.size() + " 个文件"
                + (archive.isEmpty() ? "" : " · " + (archive.length() > 32
                        ? "…" + archive.substring(archive.length()-31) : archive)
                        + (flattened ? " · 已去掉外层目录" : ""))
                + (skipped==0 ? "" : " · 按规则跳过 " + skipped + " 个文件"
                        + (nativeSkipped>0 ? "（含 " + nativeSkipped + " 个原生库）" : "（敏感名称或依赖目录等）"));
    }
}
