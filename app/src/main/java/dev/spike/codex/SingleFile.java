package dev.spike.codex;

import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * Read only validated paths. Nothing from a document provider reaches shared storage before
 * inspection.
 */
final class SingleFile {
    static final int EDIT = 120000;
    static final long SHARE = 768L * 1024 * 1024;
    final String path, original;

    SingleFile(String path, String original) {
        this.path = path;
        this.original = original;
    }

    static void check(String text, Set<String> keys) throws IOException {
        Workspaces.guard(text, keys);
    }

    static final java.util.regex.Pattern GIT_TOKEN =
            java.util.regex.Pattern.compile(
                    "(?i)(?:gh[pousr]_|github_pat_|glpat-)[a-z0-9_-]{12,}|https?://[^\\s/:@]+:[^\\s/@]+@");

    static long copy(InputStream in, OutputStream out, long max, Set<String> keys)
            throws IOException {
        byte[] b = new byte[65536 + 4096];
        long count = 0;
        int n, held = 0;
        while ((n = in.read(b, held, 65536)) != -1) {
            if ((count += n) > max) throw new IOException("文件超过允许大小");
            int size = n + held;
            check(new String(b, 0, size, StandardCharsets.ISO_8859_1), keys);
            out.write(b, held, n);
            held = Math.min(size, 4096);
            System.arraycopy(b, size - held, b, 0, held);
        }
        return count;
    }

    static File receive(File root, File scratch, String name, InputStream in, Set<String> keys)
            throws IOException {
        if (name == null
                || !name.equals(name.trim())
                || name.contains("/")
                || name.startsWith(".pocketcode_")
                || name.length() > 220) throw new IOException("文件名不合法");
        check(name, keys);
        File target = Workspaces.inside(root, name);
        if (target == null) throw new IOException("安全规则禁止导入该文件");
        if (Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS))
            throw new IOException("同名文件已存在，未覆盖");
        Path stage = Files.createTempFile(scratch.toPath(), "saf-", ".tmp");
        try {
            try (OutputStream sink = Files.newOutputStream(stage, LinkOption.NOFOLLOW_LINKS)) {
                copy(in, sink, Workspaces.MAX_ENTRY, keys);
            }
            if (!target.equals(Workspaces.inside(root, name))) throw new IOException("项目目录已变更");
            // CREATE_NEW prevents collisions with another app while the SAF stream is in flight.
            boolean created = false;
            try (OutputStream out =
                    Files.newOutputStream(
                            target.toPath(),
                            StandardOpenOption.CREATE_NEW,
                            StandardOpenOption.WRITE,
                            LinkOption.NOFOLLOW_LINKS)) {
                created = true;
                Files.copy(stage, out);
            } catch (IOException ex) {
                if (created) Files.deleteIfExists(target.toPath());
                throw ex;
            }
            return target;
        } finally {
            Files.deleteIfExists(stage);
        }
    }

    static SingleFile open(File root, String path, Set<String> keys) throws IOException {
        File source = WorkspaceFiles.resolve(root, path);
        if (source.length() > EDIT) throw new IOException("微编辑仅支持 120 KB 以内的 UTF-8 文本");
        try (InputStream in = Files.newInputStream(source.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            String text =
                    StandardCharsets.UTF_8
                            .newDecoder()
                            .decode(ByteBuffer.wrap(NativeKit.read(in, EDIT)))
                            .toString();
            if (text.indexOf(0) >= 0) throw new IOException("二进制文件不支持微编辑");
            check(text, keys);
            return new SingleFile(path, text);
        } catch (java.nio.charset.CharacterCodingException binary) {
            throw new IOException("仅支持无损 UTF-8 文本");
        }
    }

    void save(File root, String text, Set<String> keys) throws IOException {
        check(text, keys);
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (text.indexOf(0) >= 0
                || bytes.length > EDIT
                || !new String(bytes, StandardCharsets.UTF_8).equals(text))
            throw new IOException("无法无损保存，请检查编码和长度");
        File file = WorkspaceFiles.resolve(root, path);
        Path temp =
                Files.createTempFile(file.getParentFile().toPath(), ".pocketcode_edit-", ".tmp");
        try {
            Files.write(temp, bytes, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
            if (!original.equals(open(root, path, keys).original))
                throw new IOException("文件已被修改，请重新打开后再编辑");
            if (file.canExecute() && !temp.toFile().setExecutable(true, true))
                throw new IOException("无法保留可执行权限");
            Files.move(
                    temp,
                    file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    static File snapshot(File root, File scratch, String rel, Set<String> keys) throws IOException {
        if (!rel.startsWith("out/")) throw new IOException("仅支持分享 out 目录的产物");
        return freeze(root, scratch, rel, keys);
    }

    static File freeze(File root, File scratch, String rel, Set<String> keys) throws IOException {
        File source = WorkspaceFiles.resolve(root, rel);
        java.nio.file.attribute.BasicFileAttributes before = WorkspaceMove.attrs(source);
        if (!before.isRegularFile()) throw new IOException("仅支持普通文件");
        check(rel, keys);
        if (source.length() > SHARE) throw new IOException("单个产物不能超过 768 MiB");
        File dir = Files.createTempDirectory(scratch.toPath(), "share-").toFile();
        File file = new File(dir, source.getName());
        try (InputStream in = Files.newInputStream(source.toPath(), LinkOption.NOFOLLOW_LINKS);
                OutputStream out =
                        Files.newOutputStream(
                                file.toPath(),
                                StandardOpenOption.CREATE_NEW,
                                StandardOpenOption.WRITE)) {
            if (copy(in, out, SHARE, keys) != before.size()
                    || !source.equals(WorkspaceFiles.resolve(root, rel))
                    || !WorkspaceMove.same(before, WorkspaceMove.attrs(source)))
                throw new IOException("文件仍在变化，请等生成完成再导出");
        } catch (IOException | RuntimeException e) {
            Workspaces.purgeStage(dir);
            throw e;
        }
        return file;
    }

    static String mime(String rel) {
        String lower = rel.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".apk")) return ApkInstallProvider.MIME;
        if (lower.endsWith(".zip")) return "application/zip";
        if (lower.endsWith(".txt") || lower.endsWith(".md")) return "text/plain";
        return ProjectPreview.guessMime(rel);
    }
}
