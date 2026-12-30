package dev.spike.codex;

import org.json.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/**
 * Runs on a stock JVM and on R8 classfiles, without Android framework method calls or external
 * requests.
 */
public final class Smoke080 {
    private static final List<String> names = new ArrayList<>();

    private static void ok(boolean pass, String what) {
        if (!pass || names.contains(what)) throw new AssertionError(what);
        names.add(what);
    }

    private static final Profile P =
            new Profile(
                    "https://" + WorkspaceFiles.HOST + "/v1", "model", "medium", true, true, false);

    static NativeKit.Result hostGit(File cwd, Map<String, String> overrides, String... args)
            throws Exception {
        List<String> commands =
                new ArrayList<>(
                        Arrays.asList(
                                "git",
                                "-c",
                                "core.hooksPath=/dev/null",
                                "-c",
                                "user.name=PocketCode",
                                "-c",
                                "user.email=pocketcode@localhost"));
        commands.addAll(Arrays.asList(args));
        ProcessBuilder pb = new ProcessBuilder(commands).directory(cwd).redirectErrorStream(true);
        Map<String, String> env = pb.environment();
        env.keySet().removeIf(k -> k.startsWith("GIT_"));
        env.put("GIT_CONFIG_NOSYSTEM", "1");
        env.put("GIT_CONFIG_GLOBAL", "/dev/null");
        env.put("GIT_TEMPLATE_DIR", "");
        if (overrides != null) env.putAll(overrides);
        Process child = pb.start();
        child.getOutputStream().close();
        String text = new String(child.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return new NativeKit.Result(child.waitFor(), text);
    }

    static ByteArrayInputStream archive(String... entries) throws Exception {
        ByteArrayOutputStream memory = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(memory)) {
            for (int i = 0; i < entries.length; i += 2) {
                z.putNextEntry(new ZipEntry(entries[i]));
                z.write(entries[i + 1].getBytes(StandardCharsets.UTF_8));
                z.closeEntry();
            }
        }
        return new ByteArrayInputStream(memory.toByteArray());
    }

    static void binding(File temp) throws Exception {
        ok(
                WorkspaceBinding.clean(" ../甲/乙\\丙:*?\"<>| ").equals("甲_乙_丙"),
                "strip components and FAT metacharacters");
        ok(
                WorkspaceBinding.clean("a\u202eb\nc").equals("a_b_c"),
                "remove directional override and controls");
        ok(WorkspaceBinding.clean("．．／").equals("服务商"), "full width traversal");
        ok(WorkspaceBinding.clean("NUL.txt").equals("服务商"), "reserved component");
        ok(WorkspaceBinding.clean(null).equals("服务商"), "empty label");
        ok(WorkspaceBinding.clean("甲".repeat(70)).length() == 48, "bounded UTF-8 component");
        ok(
                !WorkspaceBinding.valid("../a")
                        && !WorkspaceBinding.valid(".")
                        && !WorkspaceBinding.valid("a/"),
                "reject unsafe persisted path");
        ok(
                WorkspaceBinding.clean("sk-" + UUID.randomUUID()).equals("服务商"),
                "never use key-shaped label");
        ok(
                WorkspaceBinding.clean("https://" + WorkspaceFiles.HOST).equals("服务商"),
                "ignore full URL as directory");
        ProviderStore store = new ProviderStore();
        ProviderStore.Entry a = store.upsert(null, "云/A", P, true),
                b = store.upsert(null, "云:a", P, false);
        ok(
                a.directory.equals("云_A") && b.directory.equals("云_a (2)"),
                "case insensitive collision before first grant");
        ProviderStore.Entry copy = store.duplicate(a.id);
        ok(
                !copy.directory.equals(a.directory) && !copy.scope.equals(a.scope),
                "copy has fresh private and public scopes");
        File dl = new File(temp, "Download");
        ok(
                WorkspaceBinding.bind(store, a, dl, false) == null && !dl.exists(),
                "denial performs zero public writes");
        File occupied = NativeKit.dir(new File(dl, "PocketCode/云_A"));
        NativeKit.write(new File(occupied, "keep"), "original");
        File shared = WorkspaceBinding.bind(store, a, dl, true);
        ok(
                shared != null && shared.equals(new File(dl, "PocketCode/云_A (3)")),
                "disk and store collisions both reserved");
        ok(
                NativeKit.readFile(new File(occupied, "keep"), 32).equals("original"),
                "unrelated existing folder unchanged");
        ok(
                a.bound && shared.getParentFile().equals(WorkspaceBinding.parent(dl)),
                "single component under dedicated Download child");
        File second = WorkspaceBinding.bind(store, b, dl, true);
        ok(second != null && !shared.equals(second), "providers use different real roots");
        NativeKit.write(new File(shared, "keep"), "keep");
        store.upsert(a.id, "新名字", P, true);
        ProviderStore loaded = ProviderStore.fromJson(store.toJson());
        ok(
                loaded.active().directory.equals(a.directory) && loaded.active().bound,
                "persisted directory after label change");
        ok(
                shared.equals(WorkspaceBinding.bind(loaded, loaded.active(), dl, true))
                        && new File(shared, "keep").exists(),
                "restart does not move projects");
        ok(
                WorkspaceBinding.bind(store, a, dl, false) == null
                        && new File(shared, "keep").exists(),
                "revocation leaves files intact");
        ok(
                shared.equals(WorkspaceBinding.bind(store, a, dl, true)),
                "regrant returns original root");
        ok(
                !WorkspaceBinding.attach(store, b, dl, a.directory),
                "cannot attach another active provider directory");
        ok(!WorkspaceBinding.attach(store, b, dl, "../escape"), "cannot rebind outside root");
        JSONObject raw = new JSONObject(store.toJson());
        JSONArray entries = raw.getJSONArray("entries");
        entries.getJSONObject(0).put("directory", "../private");
        entries.getJSONObject(1).put("directory", "新名字");
        ProviderStore healed = ProviderStore.fromJson(raw.toString());
        ok(
                !healed.active().bound && healed.active().directory.equals("新名字"),
                "invalid stored name rebuilt safely");
        ok(
                !healed.byId(b.id).directory.equals(healed.active().directory)
                        && !healed.byId(b.id).bound,
                "duplicate serialized claim repaired");
        entries.getJSONObject(0).remove("directory");
        entries.getJSONObject(0).remove("bound");
        ok(
                ProviderStore.fromJson(raw.toString()).active().scope.equals(a.scope),
                "upgrade from legacy store retains private scope");
        File blocked = new File(temp, "file");
        NativeKit.write(blocked, "busy");
        ok(
                WorkspaceBinding.bind(store, a, blocked, true) == null,
                "I/O failure degrades to private");
        File outside = NativeKit.dir(new File(temp, "outside"));
        File symlinkRoot = NativeKit.dir(new File(temp, "linked"));
        Files.createSymbolicLink(new File(symlinkRoot, "PocketCode").toPath(), outside.toPath());
        ok(
                WorkspaceBinding.bind(store, a, symlinkRoot, true) == null
                        && outside.list().length == 0,
                "reject symlink root");
        ProviderStore fresh = new ProviderStore();
        ProviderStore.Entry entry = fresh.upsert(null, "新名字", P, true);
        ok(
                WorkspaceBinding.attach(fresh, entry, dl, a.directory)
                        && shared.equals(WorkspaceBinding.bind(fresh, entry, dl, true)),
                "explicit reinstall recovery of unbound files");
        fresh.delete(entry.id);
        ok(new File(shared, "keep").isFile(), "provider deletion never deletes public projects");
        NativeKit original =
                new NativeKit(
                        new File(temp, "files"),
                        new File(temp, "cache"),
                        new File(temp, "installed"),
                        name -> null);
        NativeKit kit = new NativeKit(original, a.scope, shared, false),
                priv = new NativeKit(original, a.scope, null, false),
                peer = new NativeKit(original, b.scope, null, false);
        ok(
                !priv.shared()
                        && !priv.projects.equals(peer.projects)
                        && priv.projects.toPath().startsWith(original.base.toPath()),
                "provider-specific fallback under filesDir");
        ok(
                new NativeKit(original, a.scope, null, true).projects.equals(original.projects),
                "legacy workspace address remains valid");
        ok(
                !priv.projectConfigFile("demo").equals(kit.projectConfigFile("demo"))
                        && !priv.projectConfigFile("demo").equals(peer.projectConfigFile("demo")),
                "private tool settings scoped by root and provider");
        ok(
                kit.shared() && kit.project("demo").getParentFile().equals(shared),
                "project root uses binding");
        ok(
                kit.profile(a.scope).toPath().startsWith(original.base.toPath())
                        && kit.nativeDir.equals(original.nativeDir),
                "native home and executable path stay private");
        String marker = UUID.randomUUID().toString();
        NativeKit.write(new File(kit.profile(a.scope), "config.toml"), P.toml());
        NativeKit.write(new File(kit.profile(a.scope), "auth.json"), marker);
        HistoryStore.persist(
                kit.history,
                PhoneEvents.save(
                        new SessionState(), ProviderStore.uid(), a.scope, "demo", marker, false));
        ok(
                new File(kit.history, HistoryStore.INDEX_FILE).exists()
                        && !kit.history.toPath().startsWith(dl.toPath()),
                "real history index is private");
        Workspaces work = new Workspaces(kit, Smoke080::hostGit);
        File project =
                work.imported(
                        archive(
                                "src/main.txt",
                                "okay",
                                "src/.ENV",
                                marker,
                                "src/.CoDeX/config.toml",
                                marker,
                                "src/auth.json",
                                marker,
                                "src/config.toml",
                                marker,
                                "src/history_index.json",
                                marker,
                                "src/.git/config",
                                marker,
                                "src/key.jks",
                                marker),
                        "导入",
                        Collections.singleton(marker));
        ok(
                Arrays.equals(project.list(), new String[] {"main.txt"}),
                "sensitive archive entries never staged publicly");
        for (String test :
                new String[] {marker, "sk-" + UUID.randomUUID(), "x".repeat(32762) + marker}) {
            boolean rejected = false;
            try {
                work.imported(archive("data", test), "blocked", Collections.singleton(marker));
            } catch (IOException expected) {
                rejected = true;
            }
            ok(
                    rejected && !new File(shared, "blocked").exists(),
                    "block archive secret variant "
                            + (test.equals(marker)
                                    ? "exact"
                                    : test.startsWith("x") ? "boundary" : "pattern"));
        }
        try (java.util.stream.Stream<Path> files = Files.walk(dl.toPath())) {
            for (Path file : (Iterable<Path>) files.filter(Files::isRegularFile)::iterator) {
                String bytes = Files.readString(file);
                if (bytes.contains(marker)
                        || bytes.contains("env_key")
                        || file.toString().endsWith(".so"))
                    throw new AssertionError("private artifact surfaced");
            }
        }
        ok(
                !store.toJson().contains(marker),
                "recursive public scan and provider serialization clean");
        File shell = new File(project, "test.sh");
        NativeKit.write(shell, "set -eu\ntest -f AGENTS.md\nprintf PASS\n");
        NativeKit.write(new File(project, "AGENTS.md"), "手写内容\r\n");
        work.init(project);
        ok(
                work.git(project, "config", "--local", "--get", "core.fileMode")
                        .trim()
                        .equals("false"),
                "Git local core.fileMode=false");
        String before = AgentContract.read(project);
        work.init(project);
        String after = AgentContract.read(project);
        ok(
                before.startsWith("手写内容\r\n")
                        && before.equals(after)
                        && before.indexOf("noexec") == before.lastIndexOf("noexec")
                        && before.contains("sh test.sh")
                        && before.contains("python3"),
                "AGENTS instructions preserve content and prefix across repeated init");
        Process test = new ProcessBuilder("sh", "test.sh").directory(project).start();
        ok(
                test.waitFor() == 0
                        && new String(test.getInputStream().readAllBytes()).equals("PASS"),
                "interpreter runs non-executable project script");
        ok(
                shell.setExecutable(true)
                        && shell.canExecute()
                        && !work.git(project, "-c", "core.fileMode=true", "diff", "HEAD").isEmpty(),
                "positive control sees real mode delta");
        ok(work.diff(project).isEmpty(), "no mode-only diff");
        NativeKit.write(shell, "exit 1\n");
        ok(work.diff(project).contains("exit 1"), "content change remains visible");
    }

    static void protocol(String xml) {
        for (String group :
                new String[] {"连接与模型", "能力与工具", "上下文与费用", "权限与安全", "外观与工作区", "新手 30 秒上手说明"})
            ok(xml.contains(group), "resource " + group);
        ok(
                xml.contains("发图识图") && xml.contains("普通中转站建议关闭") && xml.contains("需上游支持"),
                "image input and paid upstream capabilities distinguished");
        ok(
                !xml.matches(
                        "(?s).*(sandbox_mode|approval_policy|on-request|workspace-write|>\"(Build|Plan|effort)\").*"),
                "no bare permission values in copy");
        Set<Integer> options = new HashSet<>();
        for (int i = 0; i < 3; i++)
            for (int j = 0; j < 3; j++) {
                Profile p = UiOptions.permissions(P, i, j, 96000, 70000);
                JSONObject attachment = p.attachment(new File("demo"), "");
                ok(
                        attachment.optString("sandbox").equals(Profile.SANDBOX[i])
                                && attachment
                                        .optString("approvalPolicy")
                                        .equals(Profile.APPROVAL[j])
                                && p.toml()
                                        .contains("sandbox_mode = \"" + Profile.SANDBOX[i] + "\"")
                                && p.toml()
                                        .contains(
                                                "approval_policy = \""
                                                        + (j == 1
                                                                ? "on-request"
                                                                : Profile.APPROVAL[j])
                                                        + "\""),
                        "native permission pair " + i + "/" + j);
                options.add(UiOptions.id(p.scope, Profile.SANDBOX, UiOptions.SCOPE));
                options.add(UiOptions.id(p.approval, Profile.APPROVAL, UiOptions.APPROVAL));
            }
        ok(
                options.size() == 6 && !options.contains(R.string.custom_option),
                "six distinct permission labels");
        for (int i = 0; i < Profile.EFFORTS.length; i++) {
            String wire = UiOptions.effortValue(i, "");
            Profile selected = P.withEffort(wire);
            ok(
                    wire.equals(Profile.EFFORTS[i])
                            && selected.turn("thread-test", "text")
                                    .optString("effort", "default")
                                    .equals(wire)
                            && options.add(UiOptions.id(wire, Profile.EFFORTS, UiOptions.EFFORT)),
                    "native reasoning enum " + i);
        }
        ok(
                UiOptions.effortValue(Profile.EFFORTS.length, "vendor_level")
                        .equals("vendor_level"),
                "custom native effort survives edit");
        ok(
                P.toml().equals(Profile.read(P.data()).toml())
                        && P.toml().contains("wire_api = \"responses\"")
                        && !P.toml().contains("AGENTS.md"),
                "no UI prefix or proxy injection");
        ok(
                P.toml().contains("web_search = \"disabled\"")
                        && P.turn("thread-test", "hi", Arrays.asList("image.png"))
                                .toString()
                                .contains("localImage"),
                "image attachment independent from search");
    }

    static void palette() {
        for (ThemeTokens t : new ThemeTokens[] {ThemeTokens.DARK, ThemeTokens.LIGHT}) {
            ok(
                    t.minContrast() >= 4.5 && ThemeTokens.contrast(t.TEXT, t.BG) >= 4.5,
                    "30 contrast pairs dark=" + t.dark);
            ok(
                    t.dark != t.darkBarIcons && ThemeTokens.resolve(t.dark, "system", "") == t,
                    "system appearance dark=" + t.dark);
            ok(
                    MarkdownLite.wrapSvgHtml("<svg/>", t).contains(ThemeTokens.css(t.BG)),
                    "themed SVG mat dark=" + t.dark);
        }
        String json = "{\"base\":\"light\",\"accent\":\"#135043\",\"radius\":22,\"spacing\":9}";
        ThemeTokens skin = ThemeTokens.resolve(true, "custom", json);
        ok(
                skin.ACCENT == 0xff135043 && !skin.dark && skin.radiusCard == 22 && skin.gap == 9,
                "valid JSON palette and geometry");
        String[] bad = {
            "",
            null,
            "{}",
            "[]",
            "{broken}",
            json + "extra",
            json.replace("22", "123"),
            json.replace("22", "1"),
            json.replace("9}", "0}"),
            json.replace("135043", "FFFFFF"),
            json.replace("135043", "aabbcc90"),
            json.replace("accent", "unknown"),
            json.replace("light", "dark").replace("accent", "base"),
            json.replace("22", "2.5"),
            json.replace("9}", "9,}"),
            " ".repeat(8200) + json
        };
        int n = 0;
        for (String input : bad)
            ok(
                    ThemeTokens.resolve(false, "custom", input) == ThemeTokens.LIGHT
                            && ThemeTokens.resolve(true, "custom", input) == ThemeTokens.DARK,
                    "reject bad skin " + (++n));
        ThemeTokens.install((dark, mode, data) -> ThemeTokens.LIGHT);
        ok(
                ThemeTokens.resolve(true, "system", "") == ThemeTokens.LIGHT,
                "registered provider selected");
        ThemeTokens.install(
                (dark, mode, data) -> {
                    throw new IllegalArgumentException();
                });
        ok(
                ThemeTokens.resolve(true, "system", "") == ThemeTokens.DARK,
                "faulty provider falls back");
        ThemeTokens.install(null);
        ok(
                ThemeTokens.resolve(false, "dark", "") == ThemeTokens.DARK
                        && ThemeTokens.resolve(true, "light", "") == ThemeTokens.LIGHT,
                "forced themes override system");
    }

    public static void main(String[] args) throws Exception {
        File temp = Files.createTempDirectory(Paths.get(args[0]), "test080").toFile();
        try {
            binding(temp);
            protocol(Files.readString(Paths.get(args[1])));
            palette();
            System.out.println(
                    J.obj(
                                    "checks",
                                    names.size(),
                                    "names",
                                    new JSONArray(names),
                                    "darkMinimum",
                                    ThemeTokens.DARK.minContrast(),
                                    "lightMinimum",
                                    ThemeTokens.LIGHT.minContrast())
                            .toString(2));
        } finally {
            Workspaces.purgeStage(temp);
        }
    }
}
