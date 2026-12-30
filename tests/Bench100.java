package dev.spike.codex;

import org.json.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class Bench100 {
    public static void main(String[] args) throws Exception {
        File runtime = new File(args[0]), base = Files.createTempDirectory("map-jvm").toFile();
        File root =
                Files.createTempDirectory(
                                args.length > 1 ? Paths.get(args[1]) : base.toPath(), "map50-")
                        .toFile();
        try {
            NativeKit kit =
                    new NativeKit(
                            base,
                            base,
                            new File(runtime, "arm64-v8a"),
                            n -> new FileInputStream(new File(runtime, n)));
            kit.prepare();
            String[] ext = {"java", "kt", "py", "js", "ts", "go"};
            String[] body = {
                "public class ModelN {\n public int readN() {return 1;}\n void writeN() {}\n}",
                "data class UserN(val id:Int)\nfun readN() = 1\nsuspend fun writeN() {}",
                "class UserN:\n def readN(self): return 1\n async def writeN(self): pass",
                "export class ViewN {}\nexport const initN = () => 1;\nasync function saveN() {}",
                "export interface ItemN {}\n"
                        + "export type ListN = ItemN[];\n"
                        + "export function loadN() {}",
                "package sample\ntype StoreN struct{}\nfunc (s StoreN) ReadN() {}\nfunc WriteN() {}"
            };
            if (args.length > 2) {
                File[] sources =
                        new File(args[2])
                                .listFiles(
                                        f ->
                                                f.getName().endsWith(".java")
                                                        && f.length() <= RepoMap.MAX_FILE);
                Arrays.sort(sources, Comparator.comparing(File::getName));
                for (int i = 0; i < 50; i++)
                    Files.copy(sources[i].toPath(), new File(root, sources[i].getName()).toPath());
            } else
                for (int i = 0; i < 50; i++) {
                    String rel = "src/m" + (i % 5) + "/Unit" + i + "." + ext[i % 6];
                    NativeKit.write(
                            new File(root, rel),
                            body[i % 6].replace("N", "" + i) + "\n" + ("  \n".repeat(480)));
                }
            NativeKit.write(new File(root, "node_modules/pkg/x.ts"), "function leak() {}");
            NativeKit.write(new File(root, ".git/skip.java"), "class Skip {}");
            NativeKit.write(new File(root, "huge.js"), "x".repeat(100000));
            JSONArray stats = new JSONArray();
            Map<Integer, String> last = new HashMap<>();
            for (int run = 0; run < 7; run++)
                for (int x = 0; x < 3; x++) {
                    int budget = 1000 + (run + x) % 3 * 500;
                    long t = System.nanoTime();
                    String map = RepoMap.generate(kit, root, budget);
                    double ms = PerfTelemetry.round(PerfTelemetry.ms(t, System.nanoTime()));
                    int symbols = 0;
                    for (String l : map.split("\n")) symbols += l.split(" ").length - 1;
                    if (map.isEmpty()
                            || map.contains("huge")
                            || map.contains("skip")
                            || map.contains("node_modules")
                            || RepoMap.bytes(map) > budget
                            || !map.equals(last.getOrDefault(budget, map)))
                        throw new AssertionError();
                    last.put(budget, map);
                    stats.put(
                            J.obj(
                                    "budget",
                                    budget,
                                    "files",
                                    map.split("\n").length,
                                    "symbols",
                                    symbols,
                                    "bytes",
                                    RepoMap.bytes(map),
                                    "ms",
                                    ms));
                }
            String out = System.getProperty("mapOutput");
            if (out != null)
                for (Map.Entry<Integer, String> x : last.entrySet())
                    Files.writeString(Paths.get(out + x.getKey() + ".txt"), x.getValue());
            System.out.println(stats.toString(2));
        } finally {
            Workspaces.purgeStage(root);
            Workspaces.purgeStage(base);
        }
    }
}
