package dev.spike.codex;

import java.io.*;
import java.nio.file.*;

/** Accept a project-relative, single-level build output, never a URI-derived filesystem path. */
final class ApkFile {
    static File checked(File root, String rel, String mode) throws IOException {
        if (!"r".equals(mode)
                || root == null
                || rel == null
                || !rel.matches("out/[\\p{L}0-9_+-][\\p{L}0-9_. +()-]{0,180}\\.apk")
                || !root.isAbsolute()
                || !root.equals(root.getCanonicalFile())
                || Files.isSymbolicLink(root.toPath()))
            throw new FileNotFoundException("仅允许当前项目 out 下的 APK");
        File f = WorkspaceFiles.resolve(root, rel);
        if (!f.equals(f.getCanonicalFile())
                || !Files.isRegularFile(f.toPath(), LinkOption.NOFOLLOW_LINKS)
                || f.length() == 0) throw new FileNotFoundException("无效 APK");
        return f;
    }
}
