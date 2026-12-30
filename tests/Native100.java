package dev.spike.codex;

import org.json.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Disposable public projects with the same ARM64 Git and rg as the release. */
public final class Native100 {
    static final List<String> checks = new ArrayList<>();

    static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
        checks.add(why);
    }

    public static void main(String[] args) throws Exception {
        File runtime = new File(args[0]);
        File tmp = Files.createTempDirectory("pc-native-").toFile();
        File dl = Files.createTempDirectory(Paths.get(args[1]), "pc-fuse-").toFile();
        try {
            NativeKit base =
                    new NativeKit(
                            tmp,
                            tmp,
                            new File(runtime, "arm64-v8a"),
                            name -> new FileInputStream(new File(runtime, name)));
            NativeKit kit =
                    new NativeKit(
                            base, "01010101010101010101010101010101", NativeKit.dir(dl), false);
            kit.prepare();
            check(!Files.exists(new File(kit.bin,"pytest").toPath(), LinkOption.NOFOLLOW_LINKS)
                    && RuntimeLayer.hash(new File(kit.base,"pytest.zip")).equals(RuntimeEnv.PYTEST_SHA),
                    "verified pytest replaces external shim");
            for (String tool : ToolchainProbe.TOOLS) {
                check(
                        Files.isSameFile(
                                new File(kit.bin, tool).toPath(),
                                new File(kit.nativeDir, "libtermuxshim.so").toPath()),
                        "verified shim alias " + tool);
            }
            for (String tool : AndroidSdk.COMMANDS)check(!Files.exists(new File(kit.bin,tool).toPath(),LinkOption.NOFOLLOW_LINKS),"no phantom SDK alias "+tool);
            for(String tool:ToolchainProbe.GENERAL)check(Files.isSameFile(new File(kit.bin,tool).toPath(),new File(kit.nativeDir,kit.layer.manifest().getJSONObject("aliases").getString(tool)).toPath()),"native alias "+tool);
            Workspaces w = new Workspaces(kit);
            for (int i = 1; i <= 3; i++) {
                File f = Scaffolds.create(w, "Demo" + i, i);
                check(
                        AgentContract.read(f).contains(AgentContract.SHARED_NOTE)
                                && w.git(f, "status", "--porcelain").isEmpty(),
                        "clean shared scaffold " + i);
            }
            File f = kit.project("Demo3");
            String before = AgentContract.read(f);
            File code = new File(f, "main.py"), extra = new File(f, "新建 文件.go");
            NativeKit.write(code, "def manual(): pass\n");
            String ref = w.autoCheckpoint(f, "before");
            NativeKit.write(code, "def edit(): pass\n");
            NativeKit.write(extra, "package extra\nfunc Add() {}\n");
            FileReview review = new FileReview(w, f, ref, Collections.emptyMap());
            check(
                    review.paths.size() == 2 && review.patch("main.py").contains("manual"),
                    "bundled Git diff");
            String backup = review.apply("main.py");
            check(
                    NativeKit.readFile(code, 1024).contains("manual") && extra.isFile(),
                    "undo pre-existing file");
            new FileReview(w, f, ref, Collections.singletonMap("main.py", backup)).apply("main.py");
            check(NativeKit.readFile(code, 1024).contains("edit"), "redo one file");
            String add = new FileReview(w, f, ref, Collections.emptyMap()).apply(extra.getName());
            check(!extra.exists(), "remove addition");
            new FileReview(w, f, ref, Collections.singletonMap(extra.getName(), add))
                    .apply(extra.getName());
            check(extra.isFile(), "restore Unicode addition");
            String map = ContextInput.expand("@map", w, f);
            check(map.contains("main.py edit") && map.contains("文件.go Add"), "bundled rg and map");
            check(AgentContract.read(f).equals(before), "unchanged shared policy");
            check(ContextInput.expand("hello", w, f).equals("hello"), "no implicit context");
            check(!kit.projectConfigFile("Demo3").toPath().startsWith(dl.toPath()), "private MCP");
            System.out.println(
                    J.obj("checks", checks.size(), "names", new JSONArray(checks)).toString(2));
        } finally {
            Workspaces.purgeStage(dl);
            Workspaces.purgeStage(tmp);
        }
    }
}
