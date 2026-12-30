package dev.spike.codex;

import android.content.Context;

import org.json.JSONObject;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;

/**
 * Native binaries are installed by Android. Writable storage only holds links and non-executable
 * data.
 */
final class NativeKit {
    interface AssetSource {
        InputStream open(String name) throws IOException;
    }

    private final AssetSource assets;
    final RuntimeLayer layer;
    final File base,
            bin,
            lib,
            nativeDir,
            cert,
            temp,
            home,
            profiles,
            history,
            legacyProjects,
            legacyConfigs;
    final File projects, projectConfigs;
    final String storage;
    private volatile boolean prepared;
    private boolean shimReady;
    private Context android;

    boolean absentTermux() {
        if (android == null) return false;
        try {
            android.getPackageManager().getApplicationInfo("com.termux", 0);
            return false;
        } catch (android.content.pm.PackageManager.NameNotFoundException absent) {
            return true;
        } catch (RuntimeException unknown) {
            return false;
        }
    }

    static File canon(File f) {
        try {
            return f.getCanonicalFile();
        } catch (IOException e) {
            return f.getAbsoluteFile();
        }
    }

    NativeKit(Context c) {
        this(
                c.getFilesDir(),
                c.getCacheDir(),
                new File(c.getApplicationInfo().nativeLibraryDir),
                c.getApplicationContext().getAssets()::open);
        android = c.getApplicationContext();
    }

    NativeKit(File files, File cache, File installed, AssetSource assets) {
        this.assets = assets;
        File filesRoot = canon(files);
        File cacheRoot = canon(cache);
        base = new File(filesRoot, "pocket2");
        nativeDir = canon(installed);
        layer = new RuntimeLayer(assets, base, nativeDir);
        bin = new File(base, "bin");
        lib = new File(base, "libs");
        cert = new File(base, "roots.pem");
        temp = new File(cacheRoot, "pocket-tmp");
        home = new File(base, "home");
        profiles = new File(base, "profiles");
        history = new File(base, "history");
        projects = legacyProjects = new File(base, "projects");
        projectConfigs = legacyConfigs = new File(base, "project-configs");
        storage = WorkspaceBinding.LEGACY;
    }

    // Each queued operation can retain an immutable root through provider changes.
    NativeKit(NativeKit source, String scope, File shared, boolean legacy) {
        if (!scope.matches("[a-f0-9]{32}")) throw new IllegalArgumentException();
        assets = source.assets;
        android = source.android;
        layer = source.layer;
        base = source.base;
        bin = source.bin;
        lib = source.lib;
        nativeDir = source.nativeDir;
        cert = source.cert;
        temp = source.temp;
        home = source.home;
        profiles = source.profiles;
        history = source.history;
        legacyProjects = source.legacyProjects;
        legacyConfigs = source.legacyConfigs;
        storage =
                legacy
                        ? WorkspaceBinding.LEGACY
                        : shared == null ? WorkspaceBinding.PRIVATE : WorkspaceBinding.PUBLIC;
        projects =
                legacy
                        ? legacyProjects
                        : shared != null ? shared : new File(new File(base, "workspaces"), scope);
        projectConfigs = legacy ? legacyConfigs : new File(new File(legacyConfigs, scope), storage);
    }

    boolean shared() {
        return storage.equals(WorkspaceBinding.PUBLIC);
    }

    File checkedProjects() throws IOException {
        if (shared() && !WorkspaceBinding.usable(projects))
            throw new IOException("无法访问公共目录，请检查文件权限");
        return RuntimeLayer.privateDir(projects);
    }

    static File dir(File f) throws IOException {
        if (!f.isDirectory() && !f.mkdirs() && !f.isDirectory())
            throw new IOException("cannot create directory");
        return canon(f);
    }

    static byte[] read(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] block = new byte[16384];
        int got;
        while ((got = in.read(block)) != -1) {
            if (b.size() + got > limit) throw new IOException("size limit");
            b.write(block, 0, got);
        }
        return b.toByteArray();
    }

    static String readFile(File f, int limit) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            return new String(read(in, limit), StandardCharsets.UTF_8);
        }
    }

    static void put(File f, byte[] bytes) throws IOException {
        dir(f.getParentFile());
        File tmp = File.createTempFile("new", ".part", f.getParentFile());
        try {
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(bytes);
                out.getFD().sync();
            }
            if (!tmp.renameTo(f)) throw new IOException("atomic file replacement failed");
        } finally {
            if (tmp.exists()) tmp.delete();
        }
    }

    static void putIfChanged(File f, byte[] bytes) throws IOException {
        if (!Files.isSymbolicLink(f.toPath()) && f.isFile() && f.length() == bytes.length) {
            try (InputStream in = new FileInputStream(f)) {
                if (Arrays.equals(bytes, read(in, bytes.length))) return;
            }
        }
        put(f, bytes);
    }

    static void write(File f, String text) throws IOException {
        put(f, text.getBytes(StandardCharsets.UTF_8));
    }

    void link(File d, String name, File target) throws Exception {
        if (!name.matches("[a-zA-Z0-9_.+-]{1,90}")
                || name.equals(".")
                || name.equals("..")
                || Files.isSymbolicLink(target.toPath())
                || !target.isFile()) throw new IOException("no such file");
        File path = new File(d, name);
        if (Files.isSymbolicLink(path.toPath())) {
            if (Files.readSymbolicLink(path.toPath()).toString().equals(target.getPath())) return;
            Files.delete(path.toPath());
        }
        if (path.isFile() && !Files.isSymbolicLink(path.toPath())) Files.delete(path.toPath());
        Files.createSymbolicLink(path.toPath(), target.toPath());
    }

    void prepare() throws Exception {
        if (prepared) return;
        synchronized (layer) {
            if (prepared) return;
            for (File d :
                    new File[] {base, bin, lib, temp, home, profiles, history, projectConfigs})
                RuntimeLayer.privateDir(d);
            JSONObject manifest = layer.manifest();
            layer.ready(this);
            RuntimeEnv.install(base);
            RuntimeEnv.installTests(base, assets);
            java.nio.file.Path oldPytest = new File(bin, "pytest").toPath();
            if (Files.isSymbolicLink(oldPytest)) Files.delete(oldPytest);
            JSONObject aliases = manifest.getJSONObject("aliases");
            Set<String> optionalSdk = new HashSet<>();
            org.json.JSONArray sdkFiles = manifest.getJSONObject("sdk").getJSONArray("native");
            for (int i = 0; i < sdkFiles.length(); i++) optionalSdk.add(sdkFiles.getString(i));
            Iterator<String> it = aliases.keys();
            while (it.hasNext()) {
                String name = it.next();
                String path = aliases.getString(name);
                if (!path.matches("lib[a-zA-Z0-9_]+[.]so"))
                    throw new IOException("bad runtime manifest");
                if (optionalSdk.contains(path)
                        && (!new File(nativeDir, path).isFile()
                                || Files.isSymbolicLink(new File(nativeDir, path).toPath())))
                    continue;
                link(name.startsWith("lib") ? lib : bin, name, new File(nativeDir, path));
            }
            link(bin, "git-remote-https", new File(nativeDir, "libgitremote.so"));
            link(bin, "apply_patch", new File(nativeDir, "libcodex.so"));
            link(bin, "applypatch", new File(nativeDir, "libcodex.so"));
            purgeStaleLinks(lib);
            purgeStaleLinks(bin);
            try (InputStream in = assets.open("cert.pem")) {
                byte[] roots = read(in, 4000000);
                RuntimeLayer.check(
                        RuntimeLayer.hash(roots).equals(manifest.getString("caSha256")), "内置证书损坏");
                putIfChanged(cert, roots);
            }
            RuntimeLayer.privateDir(new File(base, "empty-templates"));
            RuntimeLayer.privateDir(new File(base, "empty-hooks"));
            installTermuxShims(manifest.optString("shimSha256", ""));
            layer.sdk.ready(this, manifest);
            prepared = true;
        }
    }

    void repair() throws Exception {
        synchronized (layer) {
            prepared = false;
            prepare();
            layer.change(this, 0, "");
        }
    }

    void purgeStaleLinks(File d) {
        File[] list = d.listFiles();
        if (list == null) return;
        String curNative = nativeDir.getAbsolutePath();
        for (File f : list) {
            try {
                if (Files.isSymbolicLink(f.toPath())) {
                    String target = Files.readSymbolicLink(f.toPath()).toString();
                    if (!new File(target).isFile()
                            || !target.startsWith(curNative + "/")
                            || !nativeDir.equals(
                                    new File(target).getCanonicalFile().getParentFile())
                            || !target.equals(new File(target).getCanonicalPath()))
                        Files.delete(f.toPath());
                } else if (d.equals(bin) && f.isFile()) {
                    // Remove legacy writable shell scripts blocked by Android 10+ W^X SELinux
                    f.delete();
                }
            } catch (Exception ignored) {
            }
        }
    }

    private void installTermuxShims(String expected) {
        File shimBin = new File(nativeDir, "libtermuxshim.so");
        // The 0.5.0 shim ignores NO_SU. Never trust an inherited link or a mixed build.
        try (InputStream in = new FileInputStream(shimBin)) {
            byte[] hash =
                    java.security.MessageDigest.getInstance("SHA-256")
                            .digest(read(in, 1024 * 1024));
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) hex.append(Integer.toHexString((b & 255) + 256).substring(1));
            shimReady = expected.equals(hex.toString());
        } catch (Exception ignored) {
            shimReady = false;
        }
        for (String t : AndroidSdk.COMMANDS) {
            File f = new File(bin, t);
            if (Files.isSymbolicLink(f.toPath()))
                try {
                    Files.delete(f.toPath());
                } catch (IOException ignored) {
                    shimReady = false;
                }
        }
        for (String t : ToolchainProbe.TOOLS) {
            File f = new File(bin, t);
            try {
                if (!shimReady) {
                    if (Files.isSymbolicLink(f.toPath())) Files.delete(f.toPath());
                    continue;
                }
                if (f.exists() && !Files.isSymbolicLink(f.toPath())) f.delete();
                link(bin, t, shimBin);
            } catch (Exception ignored) {
            }
        }
    }

    File projectConfigFile(String name) throws IOException {
        if (!name.matches("[\\p{L}0-9_ -]{1,54}")) throw new IOException("invalid project name");
        RuntimeLayer.privateDir(projectConfigs);
        return new File(projectConfigs, name + ".toml");
    }

    String readProjectConfig(String name) {
        try {
            File f = projectConfigFile(name);
            return Files.isRegularFile(f.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)
                    ? readFile(f, 32000)
                    : "";
        } catch (Exception e) {
            return "";
        }
    }

    void saveProjectConfig(String name, String raw) throws IOException {
        String clean = Profile.validateExtraToml(raw);
        File f = projectConfigFile(name);
        if (clean.isEmpty()) {
            if (f.exists()) f.delete();
        } else write(f, clean);
    }

    File project(String name) throws IOException {
        if (!name.matches("[\\p{L}0-9_ -]{1,54}")) throw new IOException("invalid project name");
        File p = new File(checkedProjects(), name);
        if (Files.isSymbolicLink(p.toPath()) || !p.equals(p.getCanonicalFile()))
            throw new IOException("项目路径无效");
        File result = dir(p);
        if (!result.equals(p)) throw new IOException("项目路径已变更");
        return result;
    }

    // Bind the whole task to the canonical workspace and first project component.
    // A nested shell inherits this identity even when a command changes directory.
    File pythonRoot(File cwd) throws Exception {
        File root = projects.getCanonicalFile(), project = cwd.getCanonicalFile();
        if (!project.equals(root) && project.toPath().startsWith(root.toPath()))
            project =
                    new File(
                            root, root.toPath().relativize(project.toPath()).getName(0).toString());
        String identity = projectConfigs.getCanonicalPath() + "\n" + project;
        return new File(
                new File(base, "python-projects"),
                RuntimeLayer.hash(identity.getBytes(StandardCharsets.UTF_8)));
    }

    File profile(String id) throws IOException {
        if (!id.matches("[a-f0-9]{32}")) throw new IOException("invalid profile");
        return RuntimeLayer.privateDir(new File(profiles, id));
    }

    Process start(String exe, List<String> args, File cwd, File session, String key, boolean merge)
            throws Exception {
        return start(exe, args, cwd, session, key, merge, home, temp, null);
    }

    Process start(
            String exe,
            List<String> args,
            File cwd,
            File session,
            String key,
            boolean merge,
            Map<String, String> extraEnv)
            throws Exception {
        return start(exe, args, cwd, session, key, merge, home, temp, extraEnv);
    }

    Process localShell(File cwd, File scratch, String command) throws Exception {
        return start(
                "python3",
                Arrays.asList("-P", "-S", "-c", LocalCommand.SUPERVISOR, command),
                cwd,
                scratch,
                null,
                true,
                scratch,
                scratch,
                Collections.singletonMap("PC_LOCAL_COMMAND", "1"));
    }

    Process startCheck(File cwd, File session, File isolatedHome, File isolatedTmp, String key)
            throws Exception {
        return start(
                "codex",
                Arrays.asList("app-server", "--stdio", "--strict-config"),
                cwd,
                session,
                key,
                false,
                isolatedHome,
                isolatedTmp,
                ToolchainProbe.SAFE);
    }

    Process startOffline(File cwd, File session, File isolatedHome, File isolatedTmp)
            throws Exception {
        return start(
                "codex",
                Arrays.asList(
                        "exec",
                        "--json",
                        "--ephemeral",
                        "--strict-config",
                        "--skip-git-repo-check",
                        "--no-subagents",
                        "--no-read-memories",
                        "--sandbox",
                        "read-only",
                        "-"),
                cwd,
                session,
                OfflineCheck.DUMMY,
                true,
                isolatedHome,
                isolatedTmp,
                ToolchainProbe.SAFE);
    }

    private Process start(
            String exe,
            List<String> args,
            File cwd,
            File session,
            String key,
            boolean merge,
            File processHome,
            File processTmp)
            throws Exception {
        return start(exe, args, cwd, session, key, merge, processHome, processTmp, null);
    }

    private Process start(
            String exe,
            List<String> args,
            File cwd,
            File session,
            String key,
            boolean merge,
            File processHome,
            File processTmp,
            Map<String, String> extraEnv)
            throws Exception {
        prepare();
        cwd = canon(cwd);
        session = canon(session);
        processHome = canon(processHome);
        processTmp = canon(processTmp);
        if ("pytest".equals(exe)) {
            List<String> py = new ArrayList<>(Arrays.asList("-m", "pytest"));
            py.addAll(args);
            args = py;
            exe = "python3";
        }
        boolean sdk = AndroidSdk.COMMANDS.contains(exe);
        if (!exe.equals("/system/bin/sh") && !exe.matches("[A-Za-z0-9_+.-]+"))
            throw new IOException("非法工具名");
        File exePath =
                sdk
                        ? layer.sdk.command(exe)
                        : "/system/bin/sh".equals(exe) ? new File(exe) : new File(bin, exe);
        if (sdk) layer.sdk.verifyLinks(this, layer.sdk.active());
        List<String> command = new ArrayList<>();
        command.add(exePath.getAbsolutePath());
        command.addAll(args);
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.directory(cwd);
        pb.redirectErrorStream(merge);
        Map<String, String> e = pb.environment();
        for (String k : new ArrayList<>(e.keySet()))
            if (!k.startsWith("ANDROID_")
                    && !k.equals("TZ")
                    && !k.equals("SYSTEMSERVERCLASSPATH")
                    && !k.equals("BOOTCLASSPATH")) e.remove(k);
        e.put("HOME", processHome.getAbsolutePath());
        e.put("TMPDIR", processTmp.getAbsolutePath());
        e.put("PWD", cwd.getAbsolutePath());
        e.put("CODEX_HOME", session.getAbsolutePath());
        e.put("SHELL", "/system/bin/sh");
        e.put("TERM", "dumb");
        e.put("NO_COLOR", "1");
        e.put("LANG", "C.UTF-8");
        e.put("PREFIX", base.getAbsolutePath());
        e.put("PATH", bin + ":/system/bin:/system/xbin");
        e.put("LD_LIBRARY_PATH", lib + ":" + nativeDir);
        e.put("SSL_CERT_FILE", cert.getAbsolutePath());
        e.put("CURL_CA_BUNDLE", cert.getAbsolutePath());
        e.put("CODEX_CA_CERTIFICATE", cert.getAbsolutePath());
        e.put("GIT_SSL_CAINFO", cert.getAbsolutePath());
        e.put("GIT_EXEC_PATH", bin.getAbsolutePath());
        e.put("GIT_TEMPLATE_DIR", new File(base, "empty-templates").getAbsolutePath());
        e.put("GIT_CONFIG_NOSYSTEM", "1");
        e.put("GIT_CONFIG_GLOBAL", "/dev/null");
        e.put("GIT_TERMINAL_PROMPT", "0");
        e.put("GIT_PAGER", "cat");
        e.put("GIT_CONFIG_COUNT", "2");
        e.put("GIT_CONFIG_KEY_1", "core.quotePath");
        e.put("GIT_CONFIG_VALUE_1", "false");
        e.put("GIT_CONFIG_KEY_0", "core.hooksPath");
        e.put("GIT_CONFIG_VALUE_0", new File(base, "empty-hooks").getAbsolutePath());
        e.put("GIT_AUTHOR_NAME", "PocketCode");
        e.put("GIT_COMMITTER_NAME", "PocketCode");
        e.put("GIT_AUTHOR_EMAIL", "pocketcode@localhost");
        e.put("GIT_COMMITTER_EMAIL", "pocketcode@localhost");
        e.put("CODEX_INTERNAL_ORIGINATOR_OVERRIDE", "codex_cli_rs");
        e.put("TERMUX_EXEC__PROC_SELF_EXE", exePath.getAbsolutePath());
        File selfExeLib = new File(nativeDir, "libselfexe.so");
        if ("codex".equals(exe) && selfExeLib.isFile()) {
            e.put("LD_PRELOAD", selfExeLib.getAbsolutePath());
            e.put("POCKETCODE_SELF_EXE", exePath.getAbsolutePath());
        }
        if (key != null && !key.isEmpty()) e.put("CODEX_PHONE_KEY", key);
        if (extraEnv != null) e.putAll(extraEnv);
        if (!"1".equals(e.get(ToolchainProbe.ALLOW_SU)) || e.containsKey(ToolchainProbe.NO_SU)) {
            e.remove(ToolchainProbe.ALLOW_SU);
            e.put(ToolchainProbe.NO_SU, "1");
        }
        layer.environment(e, pythonRoot(cwd));
        if (!e.containsKey("PC_LOCAL_COMMAND")
                && exe.equals("python3")
                && args.size() >= 2
                && args.get(0).equals("-P")
                && args.get(1).equals("-S"))
            e.put("PYTHONPATH", new File(base, "py-extensions").getPath());
        if (!exe.equals("codex")) e.remove("CODEX_PHONE_KEY");
        if (!sdk && ToolchainProbe.TOOLS.contains(exe)) {
            // Never run a stale alias or an older shim during a noninteractive probe.
            if (!shimReady) throw new IOException("PC_SHIM_BLOCKED unverified shim");
            File installed = new File(nativeDir, "libtermuxshim.so");
            if (!Files.isSymbolicLink(exePath.toPath())
                    || !Files.isSameFile(exePath.toPath(), installed.toPath()))
                throw new IOException("PC_SHIM_BLOCKED unverified shim");
            for (String k : new ArrayList<>(e.keySet()))
                if (k.startsWith("LD_")
                        || k.startsWith("TERMUX_EXEC__")
                        || k.startsWith("CODEX_")
                        || k.equals("OPENAI_API_KEY")
                        || k.equals("POCKETCODE_SELF_EXE")) e.remove(k);
        }
        if (sdk) {
            e.remove("LD_PRELOAD");
            e.remove("POCKETCODE_SELF_EXE");
        }
        if ("1".equals(e.remove("PC_LOCAL_COMMAND"))) {
            LocalCommand.scrub(e);
            String slot=RuntimeLayer.hash(cwd.getPath().getBytes(StandardCharsets.UTF_8)).substring(0,32);
            e.put("BASH_ENV",ToolSwap.install(this,slot).getPath());
            e.put("PC_LOCAL_PYTHON", e.get("PYTHONPATH"));
            // The supervisor imports only the installed standard library, before the shell starts.
            e.put("PYTHONPATH", new File(base, "py-extensions").getPath());
        }
        return pb.start();
    }

    long toolLogBytes() throws IOException { return ToolSwap.maintain(temp,false); }

    static final class Result {
        final int code;
        final String output, stderr;

        Result(int code, String output) {
            this(code, output, "");
        }

        Result(int code, String output, String stderr) {
            this.code = code;
            this.output = output;
            this.stderr = stderr;
        }
    }

    Result parseJava(File root, List<String> paths, int seconds) throws Exception {
        File scratch = Files.createTempDirectory(dir(temp).toPath(), "parse-").toFile();
        try {
            try (InputStream in = assets.open("PocketParse.class")) {
                put(new File(scratch,"PocketParse.class"),read(in,65536));
            }
            List<String> args = new ArrayList<>(Arrays.asList(
                    "-cp",scratch.getPath(),"PocketParse"));
            args.addAll(paths);
            return runTimed(root,ToolchainProbe.SAFE,seconds,"java",args.toArray(new String[0]));
        } finally {
            Workspaces.purgeStage(scratch);
        }
    }

    Result run(File cwd, String exe, String... args) throws Exception {
        return runEnv(cwd, null, exe, args);
    }

    Result runEnv(File cwd, Map<String, String> extraEnv, String exe, String... args)
            throws Exception {
        return runTimed(cwd, extraEnv, 30, exe, args);
    }

    Result runTimed(File cwd, Map<String, String> extraEnv, int seconds, String exe, String... args)
            throws Exception {
        prepare();
        Process p = start(exe, Arrays.asList(args), cwd, home, null, false, home, temp, extraEnv);
        // Keep Android linker warnings out of machine-readable Git output (tree, ref, paths).
        FutureTask<String> stdout = capture(p.getInputStream(), 4000000, true),
                stderr = capture(p.getErrorStream());
        try {
            p.getOutputStream().close();
            if (!p.waitFor(seconds, TimeUnit.SECONDS)) {
                // Give Git the opportunity to remove its own lock. Never remove an unknown lock.
                p.destroy();
                if (!p.waitFor(2, TimeUnit.SECONDS)) {
                    p.destroyForcibly();
                    p.waitFor(2, TimeUnit.SECONDS);
                }
                throw new IOException(
                        exe + " " + (args.length > 0 ? args[0] : "") + " 超时（" + seconds + " 秒）");
            }
            return new Result(
                    p.exitValue(),
                    stdout.get(3, TimeUnit.SECONDS),
                    stderr.get(3, TimeUnit.SECONDS));
        } finally {
            if (p.isAlive()) p.destroyForcibly();
            stdout.cancel(true);
            stderr.cancel(true);
        }
    }

    // Drain both streams concurrently, including excess bytes, with one deadline.
    // stdout is kept separate so warnings cannot masquerade as the expected 2.
    private static FutureTask<String> capture(InputStream stream) {
        return capture(stream, 32768, false);
    }

    private static FutureTask<String> capture(
            InputStream stream, int max, boolean failOnTruncation) {
        FutureTask<String> task =
                new FutureTask<>(
                        () -> {
                            try (InputStream in = stream) {
                                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                                byte[] chunk = new byte[4096];
                                int n;
                                boolean truncated = false;
                                while ((n = in.read(chunk)) != -1) {
                                    if (n > max - buf.size()) truncated = true;
                                    buf.write(chunk, 0, Math.min(n, max - buf.size()));
                                }
                                if (truncated && failOnTruncation)
                                    throw new IOException("命令输出过长，已中止");
                                return new String(buf.toByteArray(), StandardCharsets.UTF_8);
                            }
                        });
        Thread thread = new Thread(task, "probe-output");
        thread.setDaemon(true);
        thread.start();
        return task;
    }

    static Result collect(Process child, int timeoutMs) throws Exception {
        long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        FutureTask<String> out = capture(child.getInputStream()),
                err = capture(child.getErrorStream());
        try {
            child.getOutputStream().close();
            if (!child.waitFor(Math.max(0, until - System.nanoTime()), TimeUnit.NANOSECONDS))
                throw new TimeoutException();
            return new Result(
                    child.exitValue(),
                    out.get(Math.max(0, until - System.nanoTime()), TimeUnit.NANOSECONDS),
                    err.get(Math.max(0, until - System.nanoTime()), TimeUnit.NANOSECONDS));
        } finally {
            if (child.isAlive()) child.destroyForcibly();
            out.cancel(true);
            err.cancel(true);
        }
    }

    private Result probeRun(
            File cwd, Map<String, String> env, int timeout, String exe, String... args)
            throws Exception {
        Map<String, String> safe =
                ToolchainProbe.TOOLS.contains(exe)
                                && (env == ToolchainProbe.TASK || env == ToolchainProbe.RESTRICTED)
                        ? env
                        : ToolchainProbe.SAFE;
        return collect(
                start(exe, Arrays.asList(args), cwd, home, null, false, home, temp, safe), timeout);
    }

    private ToolchainProbe newProbe(boolean task) {
        return new ToolchainProbe(this::probeRun, deny -> OfflineCheck.check(this, deny), task);
    }

    ToolchainProbe.Report environmentReport(File root) throws Exception {
        File stage = Files.createTempDirectory(temp.toPath(), "capability-").toFile();
        try {
            return newProbe(false).context(this, ToolchainProbe.SAFE).snapshot(stage, root);
        } finally {
            Workspaces.purgeStage(stage);
        }
    }

    ToolchainProbe.Report localTools() throws Exception {
        prepare();
        try (ProbeStage stage = new ProbeStage(this)) {
            Map<String, String> offline = new HashMap<>(ToolchainProbe.SAFE);
            offline.put("NPM_CONFIG_OFFLINE", "true");
            offline.put("PIP_NO_INDEX", "1");
            offline.put("GIT_ALLOW_PROTOCOL", "file");
            ToolchainProbe.ToolRunner builtins =
                    (cwd, policy, timeout, exe, args) -> {
                        if (ToolchainProbe.TOOLS.contains(exe))
                            throw new IOException("本组检查不执行外部工具");
                        return collect(
                                start(
                                        exe,
                                        Arrays.asList(args),
                                        cwd,
                                        stage.session,
                                        null,
                                        false,
                                        stage.home,
                                        stage.tmp,
                                        offline),
                                timeout);
                    };
            return new ToolchainProbe(builtins, null)
                    .context(this, ToolchainProbe.SAFE)
                    .toolsOnly(stage.cwd);
        }
    }

    ToolchainProbe.Report doctor(File project) throws Exception {
        prepare();
        try (ProbeStage stage = new ProbeStage(this)) {
            Map<String,String> offline=new HashMap<>(ToolchainProbe.SAFE);
            offline.put("NPM_CONFIG_OFFLINE","true");
            offline.put("PIP_NO_INDEX","1");
            ToolchainProbe.ToolRunner runner=(cwd,env,timeout,exe,args)->collect(
                    start(exe,Arrays.asList(args),cwd,stage.session,null,false,
                            stage.home,stage.tmp,offline),timeout);
            ToolchainProbe.Report report=new QuickProbe(this,runner,stage.cwd).run(project);
            layer.capabilities=report;
            return report;
        }
    }

    boolean missing(String... names) {
        ToolchainProbe.Report report=layer.capabilities;
        return report!=null && report.missing(names);
    }

    ToolchainProbe.Report doctor(File project, Map<String, String> policy) throws Exception {
        prepare();
        File stage = Files.createTempDirectory(temp.toPath(), "diagnostic-").toFile();
        try {
            return newProbe(policy == ToolchainProbe.TASK)
                    .context(this, policy)
                    .run(stage, project);
        } finally {
            Workspaces.purgeStage(stage);
        }
    }

    String doctor() throws Exception {
        return doctor(null).text();
    }

    ToolchainProbe.Report projectTest(File project, ToolchainProbe.Report previous)
            throws Exception {
        return newProbe(false).projectTest(project, previous);
    }
}
