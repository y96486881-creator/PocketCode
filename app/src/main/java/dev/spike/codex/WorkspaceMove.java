package dev.spike.codex;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

/** Copy first, publish last. Never execute or import an external repository's Git hooks/config. */
final class WorkspaceMove {
    static String available(File projects, String name) throws IOException {
        if (!name.matches("[\\p{L}0-9_ -]{1,54}")) throw new IOException("项目名无效");
        for (int i = 1; i < 1000; i++) {
            String suffix = i == 1 ? "" : " 内部" + i;
            String candidate = name.substring(0, Math.min(name.length(), 54 - suffix.length()));
            candidate = candidate + suffix;
            if (!Files.exists(new File(projects, candidate).toPath(), LinkOption.NOFOLLOW_LINKS))
                return candidate;
        }
        throw new IOException("内部同名项目过多，请先调整名称");
    }

    static String copy(File source, File projects, String name) throws IOException {
        if (!WorkspaceBinding.usable(source)
                || !WorkspaceBinding.usable(projects)
                || !name.matches("[\\p{L}0-9_ -]{1,54}")
                || projects.toPath().startsWith(source.toPath())) throw new IOException("工作区路径不可用");
        Path target = projects.toPath().resolve(name);
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("内部已有同名项目，未覆盖");
        Path base = source.toPath(),
                stage = Files.createTempDirectory(projects.toPath(), ".migration-");
        try {
            Map<Path, BasicFileAttributes> seen = new HashMap<>();
            Files.walkFileTree(
                    base,
                    new SimpleFileVisitor<Path>() {
                        Path dest(Path p) throws IOException {
                            if (!p.equals(p.toFile().getCanonicalFile().toPath()))
                                throw new IOException("发现链接或路径变化，已取消迁移");
                            Path out = stage.resolve(base.relativize(p)).normalize();
                            if (!out.startsWith(stage)) throw new IOException("路径异常");
                            return out;
                        }

                        public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attr)
                                throws IOException {
                            if (!dir.equals(base)
                                    && dir.getFileName().toString().matches("(?i)[.](git|codex)"))
                                return FileVisitResult.SKIP_SUBTREE;
                            if (!dir.equals(base)) Files.createDirectory(dest(dir));
                            seen.put(dir, attr);
                            return FileVisitResult.CONTINUE;
                        }

                        public FileVisitResult visitFile(Path f, BasicFileAttributes attr)
                                throws IOException {
                            if (!attr.isRegularFile() || attr.isSymbolicLink())
                                throw new IOException("含有链接或特殊文件，未迁移");
                            if (f.getFileName().toString().equalsIgnoreCase(".git"))
                                return FileVisitResult.CONTINUE;
                            Path out = dest(f);
                            try (InputStream in =
                                    Files.newInputStream(f, LinkOption.NOFOLLOW_LINKS)) {
                                if (Files.copy(in, out) != attr.size())
                                    throw new IOException("文件正在变化，未迁移");
                            }
                            seen.put(f, attr);
                            return FileVisitResult.CONTINUE;
                        }
                    });
            for (Map.Entry<Path, BasicFileAttributes> entry : seen.entrySet()) {
                BasicFileAttributes now = attrs(entry.getKey().toFile()), was = entry.getValue();
                if (!same(was, now)) throw new IOException("项目已改变，请暂停外部编辑再迁移");
            }
            Files.move(stage, target);
            return name;
        } finally {
            if (Files.exists(stage, LinkOption.NOFOLLOW_LINKS))
                Workspaces.purgeStage(stage.toFile());
        }
    }

    static BasicFileAttributes attrs(File f) throws IOException {
        return Files.readAttributes(
                f.toPath(), BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    }

    static boolean same(BasicFileAttributes a, BasicFileAttributes b) {
        return !b.isSymbolicLink()
                && a.size() == b.size()
                && a.lastModifiedTime().equals(b.lastModifiedTime())
                && Objects.equals(a.fileKey(), b.fileKey());
    }
}
