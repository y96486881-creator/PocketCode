package dev.spike.codex;

import static dev.spike.codex.RuntimeLayer.*;

import org.json.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Only APK-installed native code. The separately published slot contains pinned data. */
final class AndroidSdk {
    static final String PLATFORM = "platforms/android-36/android.jar", BUILD = "build-tools/36.0.0";
    static final List<String> COMMANDS =
            Collections.unmodifiableList(
                    Arrays.asList(
                            "java",
                            "javac",
                            "jar",
                            "keytool",
                            "aapt2",
                            "d8",
                            "zipalign",
                            "apksigner"));
    private final ThreadLocal<File> trial = new ThreadLocal<>();
    private volatile File current;
    private volatile ToolchainProbe.Status state = ToolchainProbe.Status.NOT_INSTALLED;
    private File root;
    private JSONObject spec;
    private volatile boolean loaded;
    private final Object writer = new Object();
    private static final String MISSING = "平台文件 android.jar 缺失或损坏";

    File active() {
        File t = trial.get();
        return t == null ? current : t;
    }

    ToolchainProbe.Status status() {
        return state;
    }

    String label() {
        return state == ToolchainProbe.Status.PASS
                ? "SDK 36 已就绪"
                : state == ToolchainProbe.Status.NOT_INSTALLED
                        ? "SDK 未安装"
                        : state == ToolchainProbe.Status.MISSING_PLATFORM_ASSET
                                ? "SDK 平台缺失"
                                : "SDK 待修复";
    }

    void environment(Map<String, String> e) {
        e.remove("ANDROID_HOME");
        e.remove("JAVA_HOME");
        e.remove("ANDROID_JAR");
        e.remove("ANDROID_SDK_ROOT");
        File f = active();
        if (f == null) return;
        e.put("JAVA_HOME", f + "/jdk");
        e.put("ANDROID_HOME", f.getPath());
        e.put("ANDROID_SDK_ROOT", f.getPath());
        e.put("ANDROID_JAR", f + "/" + PLATFORM);
        e.put("PATH", f + "/" + BUILD + ":" + f + "/jdk/bin:" + e.get("PATH"));
    }

    static File child(File dir, String path) throws IOException {
        File f = new File(dir, path);
        check(
                !path.startsWith("/")
                        && !path.contains("\\")
                        && !path.contains("..")
                        && f.equals(f.getCanonicalFile())
                        && !Files.isSymbolicLink(f.toPath()),
                "组件路径异常");
        return f;
    }

    private static void link(NativeKit kit, File slot, String name, String target)
            throws Exception {
        File f = new File(slot, name);
        File parent = privateDir(f.getParentFile());
        kit.link(parent, f.getName(), new File(kit.nativeDir, target));
    }

    void links(NativeKit kit, File slot) throws Exception {
        JSONObject libs = spec.getJSONObject("jdkLinks"), commands = spec.getJSONObject("commands");
        for (Iterator<String> i = libs.keys(); i.hasNext(); ) {
            String k = i.next();
            link(kit, slot, "jdk/" + k, libs.getString(k));
        }
        for (String k : COMMANDS) link(kit, slot, BUILD + "/" + k, commands.getString(k));
    }

    void verifyLinks(NativeKit kit, File slot) throws Exception {
        for (String field : new String[] {"jdkLinks", "commands"}) {
            JSONObject links = spec.getJSONObject(field);
            for (Iterator<String> i = links.keys(); i.hasNext(); ) {
                String k = i.next();
                Path p =
                        new File(slot, (field.equals("commands") ? BUILD + "/" : "jdk/") + k)
                                .toPath();
                check(
                        p.getParent().toFile().equals(p.getParent().toFile().getCanonicalFile())
                                && Files.isSymbolicLink(p)
                                && Files.readSymbolicLink(p)
                                        .equals(
                                                new File(kit.nativeDir, links.getString(k))
                                                        .toPath())
                                && Files.isRegularFile(p),
                        "工具链接不匹配");
            }
        }
    }

    private void verifyData(File slot) throws Exception {
        check(slot.equals(slot.getCanonicalFile()) && slot.isDirectory(), "工具槽位不可用");
        JSONObject list = spec.getJSONObject("entries");
        for (Iterator<String> i = list.keys(); i.hasNext(); ) {
            String k = i.next();
            JSONArray info = list.getJSONArray(k);
            File f;
            try {
                f = child(slot, k);
            } catch (IOException e) {
                if (k.equals(PLATFORM)) throw new IOException(MISSING, e);
                throw e;
            }
            check(
                    f.isFile()
                            && f.length() == info.getLong(1)
                            && hash(f).equals(info.getString(0)),
                    k.equals(PLATFORM) ? MISSING : "组件数据校验失败");
        }
    }

    // Every file in a published slot, including PATH entries, must belong to the manifest.
    private void verifyContents(File slot) throws Exception {
        Set<String> allowed = new HashSet<>(Arrays.asList("inventory.json", "complete"));
        for (String field : new String[] {"entries", "jdkLinks", "commands"}) {
            String prefix =
                    field.equals("entries") ? "" : field.equals("jdkLinks") ? "jdk/" : BUILD + "/";
            for (Iterator<String> it = spec.getJSONObject(field).keys(); it.hasNext(); ) {
                String path = prefix + it.next();
                allowed.add(path);
                while (path.contains("/")) {
                    path = path.substring(0, path.lastIndexOf('/'));
                    allowed.add(path);
                }
            }
        }
        try (java.util.stream.Stream<Path> paths = Files.walk(slot.toPath())) {
            for (Iterator<Path> it = paths.iterator(); it.hasNext(); ) {
                Path path = it.next();
                if (path.equals(slot.toPath())) continue;
                String rel = slot.toPath().relativize(path).toString();
                check(allowed.remove(rel), "组件包含未登记路径");
                if (Files.isSymbolicLink(path))
                    check(
                            !rel.equals("complete")
                                    && !rel.equals("inventory.json")
                                    && (rel.startsWith("jdk/")
                                                    && spec.getJSONObject("jdkLinks")
                                                            .has(rel.substring(4))
                                            || rel.startsWith(BUILD + "/")
                                                    && spec.getJSONObject("commands")
                                                            .has(
                                                                    rel.substring(
                                                                            BUILD.length() + 1))),
                            "组件链接异常");
            }
        }
    }

    private void verifyNative(NativeKit kit) throws Exception {
        JSONObject files = kit.layer.manifest().getJSONObject("files");
        JSONArray names = spec.getJSONArray("native");
        for (int i = 0; i < names.length(); i++) {
            String name = names.getString(i);
            check(
                    hash(new File(kit.nativeDir, name))
                            .equals(files.getJSONObject(name).getString("sha256")),
                    "请覆盖安装原生工具");
        }
    }

    void ready(NativeKit kit, JSONObject manifest) {
        if (loaded) return;
        synchronized (this) {
            if (loaded) return;
            try {
                restore(kit, manifest);
                loaded = true;
            } catch (Exception optional) {
                current = null;
                state = ToolchainProbe.Status.FAIL;
            }
        }
    }

    private void restore(NativeKit kit, JSONObject manifest) throws Exception {
        spec = manifest.getJSONObject("sdk");
        root =
                privateDir(
                        new File(
                                privateDir(new File(kit.base, "android-sdk")),
                                spec.getString("sha256")));
        String first = pointer(root);
        clearStages(root);
        for (String id : order(first)) {
            File saved = new File(root, id);
            if (!Files.exists(saved.toPath(), LinkOption.NOFOLLOW_LINKS)) continue;
            try {
                check(
                        sealed(saved)
                                && NativeKit.readFile(new File(saved, "inventory.json"), 128)
                                        .equals(spec.getString("sha256")),
                        "组件未完成");
                verifyData(saved);
                verifyNative(kit);
                links(kit, saved);
                verifyLinks(kit, saved);
                verifyContents(saved);
                if (!id.equals(first)) NativeKit.write(new File(root, "active"), id);
                current = saved;
                state = ToolchainProbe.Status.PASS;
                break;
            } catch (Exception bad) {
                state =
                        MISSING.equals(bad.getMessage())
                                ? ToolchainProbe.Status.MISSING_PLATFORM_ASSET
                                : ToolchainProbe.Status.FAIL;
            }
        }
    }

    synchronized void failedCheck() {
        current = null;
        state = ToolchainProbe.Status.FAIL;
    }

    synchronized void validate(NativeKit kit) throws Exception {
        if (current == null) return;
        try {
            verifyData(current);
            verifyLinks(kit, current);
            verifyContents(current);
            check(
                    sealed(current)
                            && NativeKit.readFile(new File(current, "inventory.json"), 128)
                                    .equals(spec.getString("sha256")),
                    "组件未完成");
        } catch (Exception ex) {
            current = null;
            state =
                    MISSING.equals(ex.getMessage())
                            ? ToolchainProbe.Status.MISSING_PLATFORM_ASSET
                            : ToolchainProbe.Status.FAIL;
            throw ex;
        }
    }

    static void copy(InputStream in, File to, long bytes, String sha) throws Exception {
        byte[] b = new byte[65536];
        long total = 0;
        try (OutputStream out =
                Files.newOutputStream(
                        to.toPath(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            int n;
            while ((n = in.read(b)) != -1) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                check((total += n) <= bytes, "组件文件过大");
                out.write(b, 0, n);
            }
        }
        check(total == bytes && sha.equals(hash(to)), "组件不完整或摘要不符");
    }

    private void extract(InputStream in, File slot) throws Exception {
        File zip = child(slot, "input.part");
        copy(in, zip, spec.getLong("size"), spec.getString("sha256"));
        JSONObject list = spec.getJSONObject("entries");
        Set<String> seen = new HashSet<>();
        try (ZipInputStream z =
                new ZipInputStream(new BufferedInputStream(new FileInputStream(zip)))) {
            ZipEntry e;
            while ((e = z.getNextEntry()) != null) {
                check(e.getName().startsWith("payload/") && !e.isDirectory(), "非法组件");
                String name = e.getName().substring(8);
                check(list.has(name) && seen.add(name), "非法组件条目");
                JSONArray info = list.getJSONArray(name);
                File f = child(slot, name);
                privateDir(f.getParentFile());
                copy(z, f, info.getLong(1), info.getString(0));
            }
        }
        check(seen.size() == list.length(), "组件缺少文件");
        Files.delete(zip.toPath());
    }

    interface Source {
        void fill(File slot, JSONObject manifest) throws Exception;
    }

    void install(NativeKit kit, InputStream in) throws Exception {
        install(kit, in, null);
    }

    void install(NativeKit kit, InputStream in, SdkDownload request) throws Exception {
        publish(kit, (slot, m) -> extract(in, slot), request);
    }

    void publish(NativeKit kit, Source source) throws Exception {
        publish(kit, source, source instanceof SdkDownload ? (SdkDownload) source : null);
    }

    private void publish(NativeKit kit, Source source, SdkDownload request) throws Exception {
        synchronized (writer) {
            if (!loaded) ready(kit, kit.layer.manifest());
            if (request != null) request.checkRunning();
            check(loaded, "请先准备基础运行库");
            verifyNative(kit);
            File old = current;
            File next =
                    transaction(
                            root,
                            old,
                            slot -> {
                                source.fill(slot, spec);
                                verifyData(slot);
                                links(kit, slot);
                                NativeKit.write(
                                        new File(slot, "inventory.json"), spec.getString("sha256"));
                            },
                            slot -> {
                                verifyLinks(kit, slot);
                                verifyContents(slot);
                                if (request != null) request.checkRunning();
                                trial.set(slot);
                                try {
                                    SdkBuild.check(kit, null);
                                    if (request != null) request.checkRunning();
                                } finally {
                                    trial.remove();
                                }
                            });
            synchronized (this) {
                current = next;
                state = ToolchainProbe.Status.PASS;
            }
        }
    }

    void bootstrap(NativeKit kit, File boot, File slot) throws Exception {
        links(kit, boot);
        trial.set(boot);
        try {
            NativeKit.Result link =
                    NativeKit.collect(
                            kit.start(
                                    "java",
                                    Arrays.asList(
                                            "-Xmx768m",
                                            "-m",
                                            "jdk.jlink/jdk.tools.jlink.internal.Main",
                                            "--module-path",
                                            boot + "/jdk/jmods",
                                            "--add-modules",
                                            SdkDownload.MODULES,
                                            "--no-header-files",
                                            "--no-man-pages",
                                            "--strip-java-debug-attributes",
                                            "--compress=2",
                                            "--exclude-files=glob:**/bin/*,glob:**/*.so,glob:**/lib/jspawnhelper,glob:**/lib/jexec",
                                            "--output",
                                            slot + "/jdk"),
                                    boot,
                                    kit.home,
                                    null,
                                    false,
                                    ToolchainProbe.SAFE),
                            240000);
            check(link.code == 0, "JDK 裁剪失败");
        } finally {
            trial.remove();
        }
    }

    File command(String tool) throws IOException {
        File f = active();
        check(f != null, "PC_SDK_NOT_INSTALLED");
        return new File(f, BUILD + "/" + tool);
    }
}
