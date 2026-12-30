package dev.spike.codex;

import org.json.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;

/** The APK pins the snapshot. A single durable pointer publishes a complete, checked slot. */
final class RuntimeLayer {
    static final String PIN = "fdde44dae88696f5758391de35ecc7aa884e19f7bd7bdf55504c2990e6ace74e";
    static final String SUPPORT =
            "支持纯 Python（py3-none-any wheel）与纯 JS 包。没有编译链时不支持现场编译 C/C++ 原生扩展，包括 node-gyp 和没有 Android"
                    + " ARM64 wheel 的源码包。";
    private final NativeKit.AssetSource source;
    private final File base, installed, dyn;
    private final ThreadLocal<File> candidate = new ThreadLocal<>();
    volatile ToolchainProbe.Report capabilities;
    private volatile File current;
    final AndroidSdk sdk = new AndroidSdk();
    private File root;
    private JSONObject manifest;
    private volatile boolean domestic;

    RuntimeLayer(NativeKit.AssetSource source, File base, File installed) {
        this.source = source;
        this.base = base;
        this.installed = installed;
        dyn = new File(base, "py-extensions");
        domestic = new File(base, "mirror-cn").isFile();
    }

    static String hex(byte[] b) {
        char[] out = new char[2 * b.length];
        String chars = "0123456789abcdef";
        for (int i = 0; i < b.length; i++) {
            out[2 * i] = chars.charAt((b[i] & 255) >>> 4);
            out[2 * i + 1] = chars.charAt(b[i] & 15);
        }
        return new String(out);
    }

    static String hash(File f) throws Exception {
        check(f.isFile() && !Files.isSymbolicLink(f.toPath()), "缺少常规文件");
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(f)) {
            byte[] b = new byte[65536];
            int n;
            while ((n = in.read(b)) != -1) digest.update(b, 0, n);
        }
        return hex(digest.digest());
    }

    static String hash(byte[] b) throws Exception {
        return hex(MessageDigest.getInstance("SHA-256").digest(b));
    }

    static void check(boolean ok, String why) throws IOException {
        if (!ok) throw new IOException(why);
    }

    static JSONObject parse(byte[] data) throws Exception {
        check(PIN.equals(hash(data)), "运行库清单摘要不符");
        JSONObject m = new JSONObject(new String(data, StandardCharsets.UTF_8));
        check(
                m.getInt("version") == 2 && m.getString("archiveSha256").matches("[0-9a-f]{64}"),
                "清单版本不兼容");
        return m;
    }

    static File privateDir(File file) throws IOException {
        check(
                file.getAbsoluteFile().equals(file.getCanonicalFile())
                        && !Files.isSymbolicLink(file.toPath()),
                "目录不安全");
        return NativeKit.dir(file);
    }

    synchronized JSONObject manifest() throws Exception {
        if (manifest == null) {
            try (InputStream in = source.open("runtime.json")) {
                manifest = parse(NativeKit.read(in, 2000000));
            }
        }
        return manifest;
    }

    synchronized void ready(NativeKit kit) throws Exception {
        JSONObject m = manifest();
        privateDir(dyn);
        JSONObject ext = m.getJSONObject("extensions");
        for (Iterator<String> i = ext.keys(); i.hasNext(); ) {
            String name = i.next();
            kit.link(dyn, name, new File(installed, ext.getString(name)));
        }
        kit.purgeStaleLinks(dyn);
        if (current != null) return;
        root =
                privateDir(
                        new File(
                                privateDir(new File(base, "runtime")),
                                m.getString("archiveSha256")));
        clearStages(root);
        String first = pointer(root);
        for (String id : order(first)) {
            File saved = new File(root, id);
            if (!sealed(saved)) continue;
            try {
                verifyCore(new File(saved, "core"));
                verifyInventory(saved);
                if (!id.equals(first)) NativeKit.write(new File(root, "active"), id);
                current = saved;
                return;
            } catch (Exception invalid) {
                /* A crash or changed payload must not select this slot. */
            }
        }
        current =
                transaction(
                        root,
                        null,
                        f -> extract(new File(f, "core")),
                        f -> {
                            verifyCore(new File(f, "core"));
                            NativeKit.write(new File(f, "inventory.json"), "{}");
                        });
    }

    static String pointer(File root) {
        File f = new File(root, "active");
        try {
            if (Files.isRegularFile(f.toPath(), LinkOption.NOFOLLOW_LINKS) && f.length() == 1)
                return NativeKit.readFile(f, 1);
        } catch (IOException bad) {
            /* recover from the sealed candidates */
        }
        return "";
    }

    static String[] order(String first) {
        return "B".equals(first) ? new String[] {"B", "A"} : new String[] {"A", "B"};
    }

    static boolean sealed(File slot) {
        try {
            File marker = new File(slot, "complete"), ledger = new File(slot, "inventory.json");
            return slot.equals(slot.getCanonicalFile())
                    && !Files.isSymbolicLink(slot.toPath())
                    && Files.isRegularFile(marker.toPath(), LinkOption.NOFOLLOW_LINKS)
                    && marker.length() == 64
                    && hash(ledger).equals(NativeKit.readFile(marker, 64));
        } catch (Exception invalid) {
            return false;
        }
    }

    static void clearStages(File root) throws IOException {
        File[] files = root.listFiles();
        if (files == null) throw new IOException("无法读取运行库");
        for (File f : files) if (f.getName().startsWith(".stage-")) Workspaces.purgeStage(f);
    }

    private static void verifyInventory(File slot) throws Exception {
        JSONObject saved =
                new JSONObject(NativeKit.readFile(new File(slot, "inventory.json"), 16000000));
        JSONObject actual = inventory(slot);
        for (Iterator<String> it = saved.keys(); it.hasNext(); ) {
            String k = it.next();
            check(saved.getString(k).equals(actual.optString(k)), "工具文件已变更");
        }
    }

    File active() {
        File f = candidate.get();
        return f == null ? current : f;
    }

    boolean domestic() {
        return domestic;
    }

    synchronized void mirror(boolean use) throws IOException {
        File marker = new File(base, "mirror-cn");
        if (use) NativeKit.write(marker, "1");
        else Files.deleteIfExists(marker.toPath());
        domestic = use;
    }

    private final ThreadLocal<File> packageStage = new ThreadLocal<>();

    void environment(Map<String, String> e, File root) throws IOException {
        File f = active();
        File target = packageStage.get();
        if (target == null)
            target = new File(new File(root, "B".equals(pointer(root)) ? "B" : "A"), "site");
        check(target.getAbsoluteFile().equals(target.getCanonicalFile()), "Python 私有安装目录异常");
        RuntimeEnv.apply(e, base, new File(f, "core"), dyn, f, domestic, target);
        e.put("PC_VENV", new File(root, "venv").getPath());
        sdk.environment(e);
    }

    interface Action {
        void run(File slot) throws Exception;
    }

    static File transaction(File root, File old, Action install, Action test) throws Exception {
        check(
                root.equals(root.getCanonicalFile()) && !Files.isSymbolicLink(root.toPath()),
                "运行库路径无效");
        File target = new File(root, old != null && old.getName().equals("A") ? "B" : "A");
        File tmp = Files.createTempDirectory(root.toPath(), ".stage-").toFile();
        boolean moved = false, published = false;
        try {
            install.run(tmp);
            check(
                    !Files.isSymbolicLink(tmp.toPath()) && tmp.equals(tmp.getCanonicalFile()),
                    "槽位异常");
            Workspaces.purgeStage(target);
            check(tmp.renameTo(target), "无法就位");
            moved = true;
            test.run(target);
            File inventory = new File(target, "inventory.json");
            NativeKit.write(
                    new File(target, "complete"), inventory.isFile() ? hash(inventory) : "ok");
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            NativeKit.write(new File(root, "active"), target.getName());
            published = true;
            return target;
        } finally {
            if (!published) Workspaces.purgeStage(moved ? target : tmp);
        }
    }

    private void extract(File dest) throws Exception {
        JSONObject entries = manifest.getJSONObject("entries");
        byte[] archive;
        try (InputStream in = source.open("scripts.zip")) {
            archive = NativeKit.read(in, 16000000);
        }
        check(hash(archive).equals(manifest.getString("archiveSha256")), "安装包脚本摘要错误");
        Set<String> seen = new HashSet<>();
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(archive))) {
            ZipEntry entry;
            while ((entry = z.getNextEntry()) != null) {
                String name = entry.getName();
                File file = new File(dest, name);
                check(
                        entries.has(name)
                                && seen.add(name)
                                && file.getCanonicalPath().startsWith(dest.getPath() + "/"),
                        "非法脚本路径");
                byte[] b = NativeKit.read(z, 8000000);
                check(hash(b).equals(entries.getString(name)) && !binary(b), "脚本校验失败");
                NativeKit.dir(file.getParentFile());
                Files.write(file.toPath(), b, StandardOpenOption.CREATE_NEW);
            }
        }
        check(seen.size() == entries.length(), "脚本不完整");
    }

    static boolean binary(byte[] b) {
        return b.length >= 4 && b[0] == 127 && b[1] == 'E' && b[2] == 'L' && b[3] == 'F';
    }

    static void walk(File f, File dest, Action visit) throws Exception {
        check(!Files.isSymbolicLink(f.toPath()), "不支持软链接工具包");
        if (f.isDirectory()) {
            if (dest != null) privateDir(dest);
            File[] children = f.listFiles();
            check(children != null, "无法列出运行库");
            for (File child : children)
                walk(child, dest == null ? null : new File(dest, child.getName()), visit);
        } else {
            check(f.isFile(), "非法工具包文件");
            visit.run(f);
            if (dest != null) Files.copy(f.toPath(), dest.toPath());
        }
    }

    static void verifyTree(File dir, JSONObject entries) throws Exception {
        int[] count = {0};
        walk(
                dir,
                null,
                f -> {
                    String key = dir.toPath().relativize(f.toPath()).toString();
                    check(entries.has(key) && hash(f).equals(entries.getString(key)), "脚本文件校验失败");
                    count[0]++;
                });
        check(count[0] == entries.length(), "运行库缺少文件");
    }

    private void verifyCore(File dir) throws Exception {
        verifyTree(dir, manifest.getJSONObject("entries"));
    }

    private void verifyNative() throws Exception {
        JSONObject files = manifest().getJSONObject("files");
        for (Iterator<String> it = files.keys(); it.hasNext(); ) {
            String n = it.next();
            check(
                    hash(new File(installed, n)).equals(files.getJSONObject(n).getString("sha256")),
                    "原生文件损坏，请覆盖安装");
        }
    }

    private static void scriptOnly(File f) throws Exception {
        try (InputStream in = new FileInputStream(f)) {
            byte[] h = new byte[4];
            int len = in.read(h);
            check(
                    (len < 4 || !binary(h))
                            && !f.getName().matches("(?i).*\\.(so|node|dll|dylib|exe|a|o)$"),
                    "仅支持纯脚本工具包");
        }
    }

    private static JSONObject inventory(File slot) throws Exception {
        JSONObject out = new JSONObject();
        for (String name : new String[] {"py", "node", "manager"}) {
            File dir = new File(slot, name);
            if (Files.isSymbolicLink(dir.toPath()) || dir.exists())
                walk(
                        dir,
                        null,
                        f -> {
                            scriptOnly(f);
                            out.put(slot.toPath().relativize(f.toPath()).toString(), hash(f));
                        });
        }
        return out;
    }

    synchronized String verify() throws Exception {
        verifyNative();
        check(hash(new File(base, "roots.pem")).equals(manifest.getString("caSha256")), "证书损坏");
        verifyCore(new File(current, "core"));
        for (String key : new String[] {"extensions", "aliases"}) {
            JSONObject map = manifest.getJSONObject(key);
            for (Iterator<String> it = map.keys(); it.hasNext(); ) {
                String n = it.next();
                File f =
                        new File(
                                key.equals("extensions")
                                        ? dyn
                                        : new File(base, n.startsWith("lib") ? "libs" : "bin"),
                                n);
                check(
                        Files.isSymbolicLink(f.toPath())
                                && Files.isSameFile(
                                        f.toPath(), new File(installed, map.getString(n)).toPath()),
                        "运行库链接损坏");
            }
        }
        File ledger = new File(current, "inventory.json");
        File marker = new File(current, "complete");
        check(
                !Files.isSymbolicLink(marker.toPath())
                        && hash(ledger).equals(NativeKit.readFile(marker, 64)),
                "工具清单有变动");
        check(current.getName().equals(NativeKit.readFile(new File(root, "active"), 1)), "活动槽位有变动");
        JSONObject now = inventory(current),
                saved = new JSONObject(NativeKit.readFile(ledger, 16000000));
        for (Iterator<String> it = saved.keys(); it.hasNext(); ) {
            String n = it.next();
            check(saved.getString(n).equals(now.optString(n)), "已升级的工具有变动");
        }
        return "核验通过。原生文件 "
                + manifest.getJSONObject("files").length()
                + " 个，出厂脚本 "
                + manifest.getJSONObject("entries").length()
                + " 个，已登记工具文件 "
                + saved.length()
                + " 个。另有 "
                + (now.length() - saved.length())
                + " 个手动安装文件未登记。";
    }

    static boolean packageName(String name, boolean python) {
        return name.length() <= 120
                && name.matches(
                        python
                                ? "[A-Za-z0-9][A-Za-z0-9_.-]*(==[A-Za-z0-9][A-Za-z0-9_.+-]*)?"
                                : "(@[a-z0-9][a-z0-9._-]*/)?[a-z0-9][a-z0-9._-]*(@[a-zA-Z0-9][a-zA-Z0-9.+_-]*)?");
    }

    private NativeKit.Result run(NativeKit kit, File slot, String tool, String... args)
            throws Exception {
        candidate.set(slot);
        try {
            NativeKit.Result r =
                    NativeKit.collect(
                            kit.start(
                                    tool,
                                    Arrays.asList(args),
                                    slot,
                                    kit.home,
                                    null,
                                    false,
                                    ToolchainProbe.SAFE),
                            120000);
            check(r.code == 0, "安装或自检失败");
            return r;
        } finally {
            candidate.remove();
        }
    }

    synchronized void installPython(NativeKit kit, File project, String name) throws Exception {
        verify();
        check(packageName(name, true), "请填写包名");
        File root = privateDir(kit.pythonRoot(project));
        File old = new File(root, "B".equals(pointer(root)) ? "B" : "A");
        try {
            transaction(
                    root,
                    old,
                    stage -> {
                        File target = new File(stage, "site"), before = new File(old, "site");
                        if (before.exists()) walk(before, target, RuntimeLayer::scriptOnly);
                        packageStage.set(target);
                        run(
                                kit,
                                current,
                                "pip",
                                "install",
                                "--only-binary=:all:",
                                "--upgrade",
                                "--target",
                                target.getPath(),
                                name);
                        walk(target, null, RuntimeLayer::scriptOnly);
                    },
                    slot -> {
                        packageStage.set(new File(slot, "site"));
                        run(kit, current, "pip", "check");
                    });
        } finally {
            packageStage.remove();
        }
    }

    synchronized void change(NativeKit kit, int action, String name) throws Exception {
        if (action == 3) {
            installPython(kit, kit.home, name);
            return;
        }
        boolean factory = action == 0;
        if (factory) verifyNative();
        else verify();
        check(action >= 0 && action <= 4, "无效操作");
        if (action >= 3) check(packageName(name, action == 3), "请填写包名");
        current =
                transaction(
                        root,
                        current,
                        slot -> {
                            if (factory) {
                                extract(new File(slot, "core"));
                                return;
                            }
                            walk(current, slot, f -> {});
                            Files.deleteIfExists(new File(slot, "complete").toPath());
                            switch (action) {
                                case 1:
                                    Workspaces.purgeStage(new File(slot, "manager"));
                                    run(
                                            kit,
                                            slot,
                                            "pip",
                                            "install",
                                            "--upgrade",
                                            "--no-deps",
                                            "--only-binary=:all:",
                                            "--target",
                                            slot + "/manager",
                                            "pip");
                                    check(
                                            new File(slot, "manager/pip/__main__.py").isFile(),
                                            "未安装新版本");
                                    // Official pip wheels may contain Windows-only distlib
                                    // launchers.
                                    File distlib = new File(slot, "manager/pip/_vendor/distlib");
                                    for (String launcher :
                                            new String[] {
                                                "t32", "t64", "t64-arm", "w32", "w64", "w64-arm"
                                            })
                                        Files.deleteIfExists(
                                                new File(distlib, launcher + ".exe").toPath());
                                    break;
                                case 2:
                                case 4:
                                    run(
                                            kit,
                                            slot,
                                            "npm",
                                            "install",
                                            "--global",
                                            "--ignore-scripts",
                                            "--no-bin-links",
                                            "--no-audit",
                                            "--engine-strict",
                                            "--fetch-retries=1",
                                            action == 2 ? "npm@latest" : name);
                                    if (action == 2)
                                        check(
                                                new File(
                                                                slot,
                                                                "node/lib/node_modules/npm/bin/npm-cli.js")
                                                        .isFile(),
                                                "缺少工具入口");
                                    break;
                            }
                        },
                        slot -> {
                            verifyCore(new File(slot, "core"));
                            JSONObject list = inventory(slot);
                            check(
                                    run(kit, slot, "python3", "-c", ToolchainProbe.PY)
                                            .output
                                            .trim()
                                            .equals("2"),
                                    "解释器未通过");
                            check(
                                    run(kit, slot, "node", "-e", ToolchainProbe.JS)
                                            .output
                                            .trim()
                                            .equals("2"),
                                    "解释器未通过");
                            check(
                                    run(kit, slot, "pip", "--version")
                                            .output
                                            .trim()
                                            .startsWith("pip "),
                                    "包管理器未通过");
                            check(
                                    run(kit, slot, "npm", "-v")
                                            .output
                                            .trim()
                                            .matches("[0-9]+[.][0-9]+[.][0-9]+.*"),
                                    "包管理器未通过");
                            if (action == 4) run(kit, slot, "npm", "ls", "--global", "--depth=0");
                            String record = list.toString();
                            check(
                                    record.getBytes(StandardCharsets.UTF_8).length <= 16000000,
                                    "工具清单过大");
                            NativeKit.write(new File(slot, "inventory.json"), record);
                        });
    }
}
