package dev.spike.codex;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/**
 * Imports always go into an empty staging directory. Never import repository hooks or local engine
 * settings.
 */
final class Workspaces {
    static final int MAX_FILES = 12000,
            MAX_DEPTH = 45,
            MAX_ENTRY = 32 * 1024 * 1024,
            MAX_TOTAL = 192 * 1024 * 1024;
    private static final Set<String> OMIT =
            new HashSet<>(
                    Arrays.asList(
                            ".git",
                            ".codex",
                            ".ssh",
                            ".gnupg",
                            ".env",
                            ".aws",
                            ".npmrc",
                            ".netrc",
                            ".gradle",
                            "node_modules",
                            ".venv",
                            "__macosx",
                            "config.toml",
                            "auth.json",
                            "credentials",
                            "credentials.json",
                            ".git-credentials",
                            ".gitconfig",
                            ".pypirc",
                            ".docker",
                            "id_rsa",
                            "id_ed25519",
                            "history.jsonl",
                            HistoryStore.INDEX_FILE,
                            "phone_profile_v2.xml",
                            "libcodex.so"));
    final NativeKit kit;
    private final GitRunner runner;

    Workspaces(NativeKit k) {
        this(
                k,
                (cwd, env, args) ->
                        k.runTimed(
                                cwd,
                                env,
                                k.shared()
                                                && ("add".equals(args[0]) || "--literal-pathspecs".equals(args[0])
                                                        || "commit".equals(args[0])
                                                        || "repack".equals(args[0]))
                                        ? 120
                                        : 30,
                                "git",
                                workspaceArgs(k,cwd,env,args)));
    }

    // Shared Android volumes can map a freshly created repository to a different UID.
    // Limit the exception to this project's own real directory and this one Git process.
    private static String[] workspaceArgs(NativeKit kit,File cwd,Map<String,String> env,String[] args)
            throws IOException {
        if (!kit.shared() || env!=null && env.containsKey("GIT_DIR")
                || !kit.projects.equals(cwd.getParentFile())) return args;
        File metadata=new File(cwd,".git");
        if (!metadata.isDirectory() || !metadata.equals(metadata.getCanonicalFile())
                || Files.isSymbolicLink(new File(metadata,"config").toPath())) return args;
        List<String> command=new ArrayList<>(Arrays.asList("-c","safe.directory="+cwd.getPath(),
                "-c","core.fsmonitor=false"));
        Collections.addAll(command,args);
        return command.toArray(new String[0]);
    }

    Workspaces(NativeKit k, GitRunner git) {
        kit = k;
        runner = git;
    }

    static boolean omit(String part) {
        part = part.toLowerCase(Locale.ROOT);
        return (part.startsWith("lib") && part.endsWith(".so"))
                || OMIT.contains(part)
                || part.startsWith(".pocketcode_")
                || part.startsWith(".env.")
                || part.endsWith(".keystore")
                || part.endsWith(".p12")
                || part.endsWith(".jks")
                || part.endsWith(".pem")
                || part.endsWith(".key")
                || part.endsWith(".pfx");
    }

    static File inside(File root, String rel) throws IOException {
        if (!root.getAbsoluteFile().equals(root.getCanonicalFile())
                || Files.isSymbolicLink(root.toPath())) throw new IOException("项目根目录已变更");
        if (rel.isEmpty()
                || rel.startsWith("/")
                || rel.indexOf('\\') >= 0
                || rel.indexOf(':') >= 0
                || rel.indexOf('\0') >= 0
                || rel.length() > 1200
                || rel.split("/").length > MAX_DEPTH) throw new IOException("ZIP 路径不合法");
        File f = root;
        for (String part : rel.split("/")) {
            if (part.isEmpty()
                    || part.equals(".")
                    || part.equals("..")
                    || !J.clean(part).equals(part)
                    || part.contains("\n")
                    || part.contains("\t")) throw new IOException("ZIP 路径不合法");
            if (omit(part)) return null;
            f = new File(f, part);
            if (Files.isSymbolicLink(f.toPath())) throw new IOException("已忽略符号链接");
        }
        if (!f.getCanonicalPath().startsWith(root.getCanonicalPath() + File.separator))
            throw new IOException("ZIP 超出项目目录");
        return f;
    }

    static int unpack(InputStream input, File root) throws IOException {
        return ProjectArchive.unpack(input,root,null,null).files;
    }

    static int export(File root, OutputStream sink) throws IOException {
        return export(root,sink,Collections.emptySet());
    }

    static int export(File root, OutputStream sink, Set<String> keys) throws IOException {
        return publish(root,null,keys,()->sink);
    }

    static boolean sameExport(String id,String path,String active,String root) {
        return !id.isEmpty() && !path.isEmpty() && id.equals(active) && path.equals(root);
    }

    interface Destination {
        OutputStream open() throws IOException;
        default void verify(File archive) throws IOException {}
        // Only for a newly created destination, never an existing user file.
        default void discard() throws IOException {}
    }

    static int publish(File root, File temp, Set<String> keys, Destination dest) throws IOException {
        boolean complete=false;
        try {
            File archive=File.createTempFile("backup-", ".zip",temp);
            int files;
            try {
                files=buildArchive(root,archive,keys);
                try(InputStream in=new FileInputStream(archive); OutputStream out=dest.open()) {
                    if(out==null) throw new IOException("打开备份目标失败");
                    ProjectArchive.transfer(in,out);
                    out.flush();
                }
                dest.verify(archive);
            } finally { Files.deleteIfExists(archive.toPath()); }
            complete=true;
            return files;
        } finally {
            if(!complete) dest.discard();
        }
    }

    private static int buildArchive(File root,File archive,Set<String> keys) throws IOException {
        ProjectArchive.Manifest manifest=new ProjectArchive.Manifest();
        try(ZipOutputStream out=new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(archive)))) {
            out.setComment(ProjectArchive.MARK);
            pack(root,root,out,0,new long[2],keys,manifest);
            out.putNextEntry(new ZipEntry(ProjectArchive.MANIFEST));
            out.write(manifest.bytes());
            out.closeEntry();
        }
        ProjectArchive.Result checked=ProjectArchive.verify(archive,null,null);
        if(!checked.own || checked.files!=manifest.files) throw new IOException("备份清单校验失败");
        return checked.files;
    }

    // Match the actual opening line, not two unrelated fragments in a source file.
    private static final java.util.regex.Pattern PRIVATE_KEY =
            java.util.regex.Pattern.compile("-{5}BEGIN (?:[A-Z0-9_-]{1,32} ){0,6}PRIVATE KEY-{5}");

    static void guard(String s, Set<String> keys) throws IOException {
        if (SingleFile.GIT_TOKEN.matcher(s).find()
                || Credentials.containsKey(s)
                || PRIVATE_KEY.matcher(s).find())
            throw new IOException("检测到疑似密钥，本次操作已停止");
        for (String key : keys)
            if (!key.isEmpty() && s.contains(key)) throw new IOException("检测到凭据，本次操作已停止");
    }

    private static void pack(
            File root, File d, ZipOutputStream z, int depth, long[] count, Set<String> keys, ProjectArchive.Manifest manifest)
            throws IOException {
        if (depth > MAX_DEPTH) throw new IOException("文件夹层次过深");
        File[] entries = d.listFiles();
        if (entries == null) throw new IOException("读取文件夹失败");
        if (entries.length==0 && depth>0) {
            if(++count[0]>MAX_FILES) throw new IOException("项目大于导出上限");
            String name=root.toPath().relativize(d.toPath()).toString()+"/";
            guard(name,keys);
            if(inside(root,name)==null) throw new IOException("无法安全备份目录");
            ZipEntry entry=new ZipEntry(name);
            z.putNextEntry(entry);
            z.closeEntry();
            manifest.entry(entry);
        }
        for (File f : entries) {
            if (f.getName().equals(".pocketcode") || omit(f.getName()) || Files.isSymbolicLink(f.toPath())) continue;
            if (f.isDirectory()) {
                pack(root, f, z, depth + 1, count, keys,manifest);
                continue;
            }
            if (!f.isFile()) continue;
            if (++count[0] > MAX_FILES
                    || f.length() > MAX_ENTRY
                    || (count[1] += f.length()) > MAX_TOTAL) throw new IOException("项目大于导出上限");
            String name =
                    f.getAbsolutePath()
                            .substring(root.getAbsolutePath().length() + 1)
                            .replace(File.separatorChar, '/');
            if (inside(root, name) == null) continue;
            guard(name, keys);
            ZipEntry entry=new ZipEntry(name);
            z.putNextEntry(entry);
            long expected=f.length(), read=0;
            try (InputStream in = Files.newInputStream(f.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                // Hold back a full credential length until the next read to cover boundary splits.
                byte[] b = new byte[32768 + 4096];
                int held = 0, n;
                while ((n = in.read(b, held, 32768)) != -1) {
                    if ((read+=n)>expected) throw new IOException("备份期间文件发生变化");
                    manifest.hash.update(b,held,n);
                    int length = held + n;
                    try {
                        guard(new String(b, 0, length, StandardCharsets.UTF_8), keys);
                    } catch (IOException blocked) {
                        // The relative name has itself passed guard(). Never include matched data.
                        String display = name.length() <= 48 ? name : "…" + name.substring(name.length()-47);
                        throw new IOException("文件可能含凭据，本次操作已停止 · " + display);
                    }
                    held = Math.min(length, 4096);
                    z.write(b, 0, length - held);
                    System.arraycopy(b, length - held, b, 0, held);
                }
                z.write(b, 0, held);
            }
            z.closeEntry();
            if(read!=expected) throw new IOException("备份期间文件发生变化");
            manifest.entry(entry);
        }
    }

    static void purgeStage(File f) throws IOException {
        if (f.isDirectory() && !Files.isSymbolicLink(f.toPath())) {
            File[] kids = f.listFiles();
            if (kids == null) throw new IOException();
            for (File x : kids) purgeStage(x);
        }
        Files.deleteIfExists(f.toPath());
    }

    File imported(InputStream in, String name) throws Exception {
        return imported(in, name, Collections.emptySet());
    }

    File imported(InputStream in, String name, Set<String> keys) throws Exception {
        return imported(in,name,keys,new ImportLog.Batch(),"ZIP 项目");
    }

    File imported(InputStream in, String name, Set<String> keys, ImportLog.Batch batch, String source)
            throws Exception {
        guard(name, keys);
        // No unexamined archive bytes on shared storage, including temporary files.
        NativeKit.dir(kit.temp);
        File stage = Files.createTempDirectory(kit.temp.toPath(), "import-").toFile();
        try {
            File tree = NativeKit.dir(new File(stage, "tree")),
                    clean = new File(stage, "clean.zip");
            boolean own=ProjectArchive.unpack(in,tree,stage,batch).own;
            batch.files.clear();
            buildArchive(tree,clean,keys);
            return install(clean,name,batch,source,own);
        } finally {
            purgeStage(stage);
        }
    }

    private File install(File archive, String name, ImportLog.Batch batch, String source, boolean own)
            throws Exception {
        kit.checkedProjects();
        File end = new File(kit.projects, name);
        if (end.exists() || !name.matches("[\\p{L}0-9_ -]{1,54}"))
            throw new IOException("请换一个新的项目名称");
        File stage = Files.createTempDirectory(kit.projects.toPath(), ".incoming-").toFile();
        try {
            ProjectArchive.verify(archive,stage,batch);
            File[] files = stage.listFiles();
            File src =
                    !own && files != null && files.length == 1 && files[0].isDirectory() ? files[0] : stage;
            if (!src.renameTo(end)) throw new IOException("项目导入失败");
            if (src != stage) batch.prefix = src.getName()+"/";
            batch.recorded = ImportLog.archive(kit,end,batch,source);
            return end;
        } finally {
            if (stage.exists()) purgeStage(stage);
        }
    }

    static String gitReason(String step, NativeKit.Result result) {
        String raw = result.stderr.trim().isEmpty() ? result.output : result.stderr;
        String detail = "";
        for (String line : raw.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()
                    || trimmed.contains("linker configuration")
                    || trimmed.startsWith("linker:")) continue;
            detail = trimmed;
            if (trimmed.startsWith("fatal:") || trimmed.startsWith("error:")) break;
        }
        return "Git " + step + " 退出码 " + result.code + " · " + gitDetail(detail);
    }

    static String gitDetail(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "没有更多错误信息";
        String clean =
                Credentials.redact(J.clean(raw), "")
                        .replaceAll("(?i)https?://\\S+", "[远程地址]")
                        .replaceAll(
                                "(?i)(?:bearer|basic|password|token|authorization)[ :=]+\\S+",
                                "[已隐藏]")
                        .replaceAll("(?i)\\b(?:gh[pousr]_|github_pat_|glpat-)[\\w-]+", "[已隐藏]");
        return SessionState.head(clean.replace('\n', ' '), 240);
    }

    // Walk only a bounded prefix before touching a public index. A timeout in git add
    // can otherwise strand index.lock. Explicit checkpoints still allow a longer scan.
    static void checkPublicSize(File root) throws IOException {
        long deadline = System.nanoTime() + 1500000000L;
        ArrayDeque<File> dirs = new ArrayDeque<>();
        dirs.add(root);
        long bytes = 0;
        int count = 0;
        while (!dirs.isEmpty()) {
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(dirs.remove().toPath())) {
                for (Path entry : stream) {
                    File f = entry.toFile();
                    if (f.getName().equals(".git")) continue;
                    if (++count > 2000 || System.nanoTime() > deadline)
                        throw new IOException("公共项目扫描超过 2000 项或 1.5 秒，已跳过自动快照，可手动创建检查点");
                    java.nio.file.attribute.BasicFileAttributes attrs =
                            Files.readAttributes(
                                    entry,
                                    java.nio.file.attribute.BasicFileAttributes.class,
                                    LinkOption.NOFOLLOW_LINKS);
                    if (attrs.isDirectory()) dirs.add(f);
                    else if ((bytes += attrs.size()) > 48L * 1024 * 1024)
                        throw new IOException("公共项目超过 48 MiB，已跳过自动快照，可手动创建检查点");
                }
            }
        }
    }

    String automatic(
            File cwd, boolean snapshot, String label, java.util.function.Consumer<String> warning) {
        try {
            if (!snapshot) return "";
            return shadow(cwd).saveAutomatic(label);
        } catch (Exception failure) {
            warning.accept("Git 自动检查点不可用 · " + gitDetail(failure.getMessage()));
        }
        return "";
    }

    String git(File p, String... args) throws Exception {
        NativeKit.Result r = runner.exec(p, null, args);
        if (r.code != 0) throw new IOException(gitReason(args[0], r));
        return r.output;
    }

    void init(File p) throws Exception {
        File meta = new File(p, ".git");
        if (Files.isSymbolicLink(meta.toPath())
                || (meta.exists() && !meta.isDirectory())
                || Files.isSymbolicLink(new File(meta, "config").toPath()))
            throw new IOException("不支持外部 Git 目录");
        if (kit.shared() && Files.notExists(meta.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            AgentContract.sharedNote(p);
            seedExample(p);
            initialShared(p, meta.toPath());
            return;
        }
        if (!meta.exists()) git(p, "init", "-q", "-b", "main");
        if (kit.shared()) {
            if (!"false"
                    .equals(
                            runner.exec(p, null, "config", "--local", "--get", "core.fileMode")
                                    .output
                                    .trim())) git(p, "config", "--local", "core.fileMode", "false");
            AgentContract.sharedNote(p);
        }
        if (runner.exec(p, null, "rev-parse", "--verify", "HEAD").code != 0) {
            seedExample(p);
            git(p, "add", "-A", "--", ".");
            git(p, "commit", "-q", "--allow-empty", "-m", "Initial local workspace");
        }
    }

    private void seedExample(File p) throws IOException {
        if ("示例项目".equals(p.getName()) && !new File(p, "greet.sh").exists()) {
            NativeKit.write(
                    new File(p, "greet.sh"), "#!/system/bin/sh\nprintf 'Hello, %s!\\n' \"$1\"\n");
            NativeKit.write(
                    new File(p, "test.sh"),
                    "set -eu\n"
                            + "test \"$(sh greet.sh Pocket)\" = 'Hello, Pocket!'\n"
                            + "test \"$(sh greet.sh)\" = 'Hello, world!'\n"
                            + "echo PASS\n");
            if (Files.notExists(new File(p, "AGENTS.md").toPath(), LinkOption.NOFOLLOW_LINKS))
                NativeKit.write(
                        new File(p, "AGENTS.md"),
                        "Use sh test.sh to verify changes. Keep the greeting format.\n");
        }
    }

    // FUSE is particularly slow when Git creates thousands of loose objects. Build a fresh
    // repository privately, pack it, then publish just the metadata in a single local rename.
    // Existing repositories and any lock created by another process are never replaced.
    private void initialShared(File root, Path target) throws Exception {
        File stage =
                Files.createTempDirectory(NativeKit.dir(kit.temp).toPath(), "git-init-").toFile();
        try {
            Path metadata = stage.toPath().resolve(".git");
            Map<String, String> env = new HashMap<>();
            env.put("GIT_DIR", metadata.toString());
            env.put("GIT_WORK_TREE", root.getAbsolutePath());
            git(stage, "init", "-q", "-b", "main");
            git(stage, "config", "--local", "core.fileMode", "false");
            git(stage, "config", "--local", "gc.auto", "0");
            mustGit(runner, root, env, "add", "-A", "--", ".");
            mustGit(
                    runner,
                    root,
                    env,
                    "commit",
                    "-q",
                    "--allow-empty",
                    "-m",
                    "Initial local workspace");
            git(stage, "config", "--local", "--unset", "gc.auto");
            git(stage, "repack", "-ad", "--window=0");
            if (!root.equals(root.getCanonicalFile()) || Files.isSymbolicLink(root.toPath()))
                throw new IOException("项目目录已变更");
            Path publish = Files.createTempDirectory(root.toPath(), ".pocketcode_init-");
            try {
                Files.walkFileTree(
                        metadata,
                        new SimpleFileVisitor<Path>() {
                            @Override
                            public FileVisitResult preVisitDirectory(
                                    Path dir, java.nio.file.attribute.BasicFileAttributes a)
                                    throws IOException {
                                if (!dir.equals(metadata))
                                    Files.createDirectory(
                                            publish.resolve(metadata.relativize(dir)));
                                return FileVisitResult.CONTINUE;
                            }

                            @Override
                            public FileVisitResult visitFile(
                                    Path file, java.nio.file.attribute.BasicFileAttributes a)
                                    throws IOException {
                                if (!a.isRegularFile()) throw new IOException("Git 元数据不可用");
                                Files.copy(
                                        file,
                                        publish.resolve(metadata.relativize(file)),
                                        LinkOption.NOFOLLOW_LINKS);
                                return FileVisitResult.CONTINUE;
                            }
                        });
                Files.move(publish, target);
            } finally {
                if (Files.exists(publish, LinkOption.NOFOLLOW_LINKS)) purgeStage(publish.toFile());
            }
        } finally {
            purgeStage(stage);
        }
    }

    String liveDiff(File p, String ref) throws Exception {
        if (ShadowGit.valid(ref))return shadow(p).live(ref);
        File dir = new File(p, ".git");
        if (!WorkspaceBinding.usable(p) || !dir.isDirectory() || Files.isSymbolicLink(dir.toPath()))
            return "";
        String base="HEAD";
        File objects=new File(dir,"objects");
        if(objects.isDirectory() && objects.equals(objects.getCanonicalFile())) {
            ShadowGit repo=shadow(p);
            NativeKit.Result tree=gitResult(p,"rev-parse","--verify","HEAD^{tree}");
            if(tree.code==0) {
                repo.compareWith(objects);
                return repo.live(tree.output.trim());
            }
            if(tree.code!=0) return withNewFiles(p,"",true);
        }
        NativeKit.Result r =
                gitResult(
                        p,
                        "--no-optional-locks",
                        "diff",
                        "--no-ext-diff",
                        "--no-textconv",
                        "--no-color",
                        base,
                        "--",
                        ".");
        return r.code == 0 ? withNewFiles(p, r.output,true) : "";
    }

    String diff(File p) throws Exception {
        File dir=new File(p,".git");
        if (!dir.isDirectory() || !dir.equals(dir.getCanonicalFile())) return "";
        // A newly initialized repository may have staged files but no HEAD yet.
        String base=gitResult(p,"rev-parse","--verify","HEAD").code==0 ? "HEAD" :
                "4b825dc642cb6eb9a060e54bf8d69288fbee4904";
        List<String> args=new ArrayList<>(Arrays.asList("--no-optional-locks","--literal-pathspecs",
                "diff","--no-ext-diff","--no-textconv","--no-color","--no-renames",base,"--"));
        String names=git(p,"--no-optional-locks","diff","--no-ext-diff","--no-textconv",
                "--name-only","--no-renames","-z",base,"--",".");
        int count=0,chars=0;
        for (String path:names.split("\0")) {
            if (path.isEmpty() || ShadowGit.excluded(path)) continue;
            File f=inside(p,path);
            if (f==null || f.length()>ShadowGit.MAX_FILE) continue;
            if (++count>200 || (chars+=path.length())>32000)
                throw new IOException("差异文件太多，请改用单文件引用");
            args.add(path);
        }
        // @diff leaves the device. Omitted filenames belong only in the local review.
        return withNewFiles(p,count==0?"":git(p,args.toArray(new String[0])),false);
    }

    private String withNewFiles(File p, String diff, boolean localReview) throws Exception {
        String added = git(p, "ls-files", "--others", "--exclude-standard", "-z", "--", ".");
        return withNewFiles(p,diff,added,new HashSet<>(),localReview);
    }

    static String withNewFiles(File p,String diff,String added,Set<String> seen,boolean localReview) throws Exception {
        StringBuilder b = new StringBuilder(diff);
        if (!added.trim().isEmpty())
            for (String line : added.split("\0")) {
                if (b.length() >= 160000) break;
                if (line.isEmpty() || !seen.add(line)) continue;
                File f = ShadowGit.excluded(line) ? null : inside(p, line);
                if (f==null || !f.isFile() || f.length()>ShadowGit.MAX_FILE) {
                    if(localReview) b.append("未纳入快照 · ").append(line).append('\n');
                    continue;
                }
                b.append("\ndiff --git a/")
                        .append(line)
                        .append(" b/")
                        .append(line)
                        .append("\n新文件  ")
                        .append(line)
                        .append('\n');
                if (f.length() < 24000) {
                    String t = NativeKit.readFile(f, 24000);
                    if (t.indexOf('\0') < 0) b.append('+').append(t.replace("\n", "\n+"));
                }
            }
        return SessionState.head(b.toString(), 160000);
    }

    void snapshot(File root,boolean restore) throws Exception {
        if (!restore) { autoCheckpoint(root,"手动保存"); return; }
        List<Checkpoint> all=listCheckpoints(root);
        if (all.isEmpty()) throw new IOException("无可用检查点");
        rewindTo(root,all.get(0).ref);
    }

    interface GitRunner {
        NativeKit.Result exec(File cwd, Map<String, String> extraEnv, String... args)
                throws Exception;
    }

    static final class Checkpoint {
        final String ref, commit, tree, label;
        final long time;

        Checkpoint(String ref, String commit, String tree, long time, String label) {
            this.tree = tree;
            this.ref = ref;
            this.commit = commit;
            this.time = time;
            this.label = label;
        }
    }

    private static String mustGit(GitRunner r, File p, Map<String,String> env,String... args)
            throws Exception {
        NativeKit.Result result = r.exec(p,env,args);
        if (result.code != 0) throw new IOException(gitReason(args[0],result));
        return result.output;
    }

    ShadowGit shadow(File root) throws Exception {
        return new ShadowGit(kit.base,root,runner);
    }

    String autoCheckpoint(File p, String label) throws Exception {
        return shadow(p).save(label,"");
    }

    List<Checkpoint> listCheckpoints(File p) throws Exception {
        return shadow(p).list();
    }

    void rewindTo(File p, String ref) throws Exception {
        shadow(p).restore(ref);
    }

    NativeKit.Result gitWithEnv(File root, Map<String, String> env, String... args)
            throws Exception {
        return runner.exec(root, env, args);
    }

    NativeKit.Result gitResult(File root, String... args) throws Exception {
        return runner.exec(root, null, args);
    }

    static List<Checkpoint> listCheckpointsWith(File p, GitRunner r) throws Exception {
        NativeKit.Result res =
                r.exec(
                        p,
                        null,
                        "for-each-ref",
                        "--sort=-refname",
                        "--format=%(refname)\t%(objectname)\t%(tree)\t%(contents:subject)",
                        "refs/pocketcode/turns");
        if (res.code != 0) throw new IOException(gitReason("for-each-ref",res));
        if (res.output.trim().isEmpty()) return Collections.emptyList();
        List<Checkpoint> out = new ArrayList<>();
        for (String line : res.output.split("\n")) {
            String t = line.trim();
            if (t.isEmpty()) continue;
            String[] parts = t.split("\t", 4);
            if (parts.length < 3 || !ShadowGit.valid(parts[0])) continue;
            String ref = parts[0];
            String commit = parts[1];
            String msg = parts.length >= 4 ? parts[3] : "自动快照";
            long ts = 0L;
            int slash = ref.lastIndexOf('/');
            if (slash >= 0) {
                try {
                    ts = Long.parseLong(ref.substring(slash + 1));
                } catch (Exception ignored) {
                }
            }
            out.add(new Checkpoint(ref, commit, parts[2], ts, msg));
        }
        return out;
    }

}
