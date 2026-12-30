package dev.spike.codex;

import java.io.*;
import java.nio.file.*;
import java.util.*;

public class BenchPublic {
    public static void main(String[] args) throws Exception {
        File rt = new File(args[0]),
                home = Files.createTempDirectory("bench121-").toFile().getCanonicalFile();
        NativeKit k =
                new NativeKit(
                        home,
                        home,
                        new File(rt, "arm64-v8a"),
                        n -> new FileInputStream(new File(rt, n)));
        k.prepare();
        File pub =
                Files.createTempDirectory(new File(args[1]).toPath(), "pc121-bench-")
                        .toFile()
                        .getCanonicalFile();
        try {
            File p = NativeKit.dir(new File(pub, "Bench"));
            NativeKit shared = new NativeKit(k, "01010101010101010101010101010101", pub, false);
            byte[] data = new byte[12288];
            Random r = new Random(1);
            for (int i = 0; i < 8000; i++) {
                r.nextBytes(data);
                File d = new File(p, "d" + i / 100);
                d.mkdirs();
                Files.write(new File(d, "f" + i).toPath(), data);
            }
            System.out.println(
                    "8000 files + 80 directories, 12288 bytes each, Android ARM64 public storage");
            long start = System.nanoTime();
            String ref = new Workspaces(shared).automatic(p, true, "test", System.out::println);
            System.out.println(
                    "automatic elapsedMs="
                            + (System.nanoTime() - start) / 1000000
                            + " indexSkipped="
                            + !new File(p, ".git").exists());
            Workspaces app = new Workspaces(shared);
            long t = System.nanoTime();
            String saved = app.autoCheckpoint(p, "manual");
            System.out.println(
                    "manual checkpoint including initial commit elapsedMs="
                            + (System.nanoTime() - t) / 1000000);
            if (!ref.isEmpty()
                    || saved.isEmpty()
                    || !app.git(p, "status", "--porcelain").isEmpty()
                    || !app.git(p, "rev-parse", "HEAD^{tree}")
                            .trim()
                            .equals(app.git(p, "rev-parse", saved + "^{tree}").trim()))
                throw new AssertionError("tree mismatch");
            if (!new File(p, ".git/objects/pack").isDirectory()
                    || new File(p, ".git/index.lock").exists())
                throw new AssertionError("incomplete publication");
            System.out.println(
                    "PASS: clean working tree, checkpoint tree matches HEAD, packed object"
                        + " directory, no index.lock");
        } finally {
            Workspaces.purgeStage(pub);
            Workspaces.purgeStage(home);
        }
    }
}
