package dev.spike.codex;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Diff and restore are bound to immutable Git object IDs, never parsed patch headers. */
final class FileReview {
    final ShadowGit shadow;
    final Workspaces work;
    final File root;
    final String base, tree, ref, verified;
    final Map<String, String> redo;
    final Set<String> omitted=new LinkedHashSet<>();
    final Set<String> paths = new LinkedHashSet<>();

    FileReview(Workspaces work, File root, String ref, Map<String, String> redo) throws Exception {
        this.work = work;
        this.root = root;
        this.redo = new LinkedHashMap<>(redo);
        shadow = work.shadow(root);
        tree = shadow.capture();
        verified = shadow.latestVerified();
        String origin;
        if (ref.isEmpty()) {
            File objects = new File(root, ".git/objects");
            try {
                if (!objects.isDirectory() || !objects.equals(objects.getCanonicalFile()))
                    throw new IOException("没有可用的 HEAD，请选择回合检查点");
                origin = work.git(root,"rev-parse","--verify","HEAD^{tree}").trim();
                shadow.compareWith(objects);
            } catch(IOException absent) {
                if(verified.isEmpty())throw absent;
                ref=verified;
                origin=shadow.revision(ref);
            }
        } else origin = revision(ref);
        this.ref=ref;
        base=origin;
        String files =
                shadow.git(
                        "diff",
                        "--no-renames",
                        "--no-ext-diff",
                        "--no-textconv",
                        "--name-only",
                        "-z",
                        base,
                        tree,
                        "--",
                        ".");
        Set<String> absent=new LinkedHashSet<>();
        for(String path:shadow.git("diff","--no-renames","--diff-filter=D","--name-only","-z",base,tree,"--",".").split("\0"))
            if(!path.isEmpty()) absent.add(path);
        omitted.addAll(shadow.filtered(base,absent,true));
        for (String name : files.split("\0")) {
            if (name.isEmpty()) continue;
            this.redo.remove(name);
            if(omitted.contains(name)) continue;
            if (J.clean(name).equals(name) && !name.contains("\n") && !name.contains("\t"))
                paths.add(name);
        }
        paths.addAll(this.redo.keySet());
    }

    private String revision(String target) throws Exception {
        if (!target.equals("HEAD") && !target.matches("refs/pocketcode/turns/[0-9]{10,16}"))
            throw new IOException("快照标识无效");
        NativeKit.Result r = shadow.run("rev-parse", "--verify", target + "^{commit}");
        String oid = r.output.trim();
        if (r.code != 0 || !oid.matches("[a-f0-9]{40,64}")) throw new IOException("快照已失效，请重新选择基线");
        return oid;
    }

    private File check(String name) throws IOException {
        if (!paths.contains(name)
                || Files.isSymbolicLink(root.toPath())
                || !root.equals(root.getCanonicalFile())) throw new IOException("项目或文件已变化");
        File f = Workspaces.inside(root, name);
        if (f == null
                || !f.equals(f.getCanonicalFile())
                || (Files.exists(f.toPath(), LinkOption.NOFOLLOW_LINKS)
                        && !Files.isRegularFile(f.toPath(), LinkOption.NOFOLLOW_LINKS)))
            throw new IOException("无法安全处理此文件");
        return f;
    }

    private String entry(String id, String name) throws Exception {
        String row = shadow.git("ls-tree", "-z", id, "--", ":(literal)" + name);
        if (row.isEmpty()) return "";
        int tab = row.indexOf('\t');
        if (tab < 0
                || !row.substring(tab + 1).equals(name + "\0")
                || !row.substring(0, tab).matches("100(644|755) blob [a-f0-9]{40,64}"))
            throw new IOException("只支持普通文件");
        return row.substring(0, tab);
    }

    String patch(String name) throws Exception {
        check(name);
        String end = redo.containsKey(name) ? revision(redo.get(name)) : tree;
        return SessionState.head(
                shadow.git(
                        "-c",
                        "core.quotePath=false",
                        "diff",
                        "--no-ext-diff",
                        "--no-textconv",
                        "--no-color",
                        "--no-renames",
                        base,
                        end,
                        "--",
                        ":(literal)" + name),
                160000);
    }

    String apply(String name) throws Exception {
        File f = check(name);
        boolean restoring = redo.containsKey(name);
        String source = restoring ? revision(redo.get(name)) : base;
        String desired = entry(source, name), current = entry(tree, name);
        if (desired.equals(current) || restoring && !current.equals(entry(base, name)))
            throw new IOException("文件状态已改变，请刷新");
        if (new File(root,".git").isDirectory() && !work.git(root, "--no-optional-locks", "diff", "--cached", "--name-only", "-z", "--", ":(literal)" + name)
                .isEmpty()) throw new IOException("该文件有暂存改动，请先处理暂存区");
        String backup = shadow.save("单文件操作前保护", ref);
        if (!current.equals(entry(revision(backup), name))) throw new IOException("预览后文件已变化，请重新审查");
        check(name);
        if (current.isEmpty() != Files.notExists(f.toPath(), LinkOption.NOFOLLOW_LINKS))
            throw new IOException("磁盘文件与快照不一致");
        if (!current.isEmpty()) {
            String hash = shadow.git("hash-object", "--", name).trim();
            if (!current.endsWith(" " + hash)) throw new IOException("文件内容已变化，请重新审查");
        }
        check(name);
        if (desired.isEmpty()) {
            Files.delete(f.toPath());
        } else {
            shadow.git(
                    "restore", "--source=" + source, "--worktree", "--", ":(literal)" + name);
            check(name);
            if (!desired.endsWith(" " + shadow.git("hash-object", "--", name).trim()))
                throw new IOException("恢复校验失败，保护快照仍保留");
        }
        return backup;
    }
}
