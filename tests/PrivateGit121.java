package dev.spike.codex;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Exercise the installed HTTPS helper against a disposable, loopback-only TLS repository. */
public class PrivateGit121 {
    public static void main(String[] a) throws Exception {
        File runtime = new File(a[0]);
        File home = Files.createTempDirectory("git-private").toFile().getCanonicalFile();
        File pub =
                Files.createTempDirectory(new File(a[1]).toPath(), "pc-git-")
                        .toFile()
                        .getCanonicalFile();
        try {
            NativeKit base =
                    new NativeKit(
                            home,
                            home,
                            new File(runtime, "arm64-v8a"),
                            n -> new FileInputStream(new File(runtime, n)));
            NativeKit k = new NativeKit(base, "12121212121212121212121212121212", pub, false);
            k.prepare();
            // Only this disposable test installation trusts the one-use local CA.
            Files.copy(Paths.get(a[2]), k.cert.toPath(), StandardCopyOption.REPLACE_EXISTING);
            String url = "https://127.0.0.1:" + Integer.parseInt(a[3]) + "/org/source.git";
            String name =
                    GitImport.fetch(
                            new Workspaces(k),
                            "Imported",
                            url,
                            "fixture",
                            "fixture-read-only",
                            Collections.emptySet());
            File project = new File(pub, name);
            if (!NativeKit.readFile(new File(project, "note.txt"), 128).equals("import verified\n")
                    || new File(project, ".git").exists()
                    || new File(project, ".env").exists()
                    || project.list().length != 1
                    || pub.list().length != 1) throw new AssertionError("unexpected public data");
            if (k.temp.listFiles(f -> f.getName().startsWith("probe-")).length != 0)
                throw new AssertionError("temporary clone not removed");
            System.out.println(
                    "private snapshot verified, metadata and excluded files absent, private clone"
                        + " removed");
        } finally {
            Workspaces.purgeStage(home);
            Workspaces.purgeStage(pub);
        }
    }
}
