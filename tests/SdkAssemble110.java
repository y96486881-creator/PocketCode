package dev.spike.codex;

import org.json.*;

import java.io.*;
import java.nio.file.*;

/** Repeat the download path using three previously downloaded and pinned source archives. */
public final class SdkAssemble110 {
    public static void main(String[] paths) throws Exception {
        File runtime = new File(paths[0]),
                root = Files.createTempDirectory("pc-assemble-").toFile();
        try {
            NativeKit kit =
                    new NativeKit(
                            root,
                            root,
                            new File(runtime, "arm64-v8a"),
                            n -> new FileInputStream(new File(runtime, n)));
            kit.prepare();
            JSONArray progress = new JSONArray();
            SdkDownload src = new SdkDownload(kit, false, progress::put);
            long start = System.nanoTime();
            kit.layer.sdk.publish(
                    kit,
                    (slot, spec) ->
                            src.assemble(
                                    slot,
                                    spec,
                                    new File(paths[1]),
                                    new File(paths[2]),
                                    new File(paths[3])));
            kit.layer.sdk.validate(kit);
            if (kit.layer.sdk.status() != ToolchainProbe.Status.PASS) throw new AssertionError();
            System.out.println(
                    J.obj(
                                    "source",
                                    "local-pinned-archives",
                                    "progress",
                                    progress,
                                    "verified",
                                    true,
                                    "ms",
                                    (System.nanoTime() - start) / 1000000,
                                    "runtime",
                                    RuntimeLayer.PIN,
                                    "files",
                                    kit.layer
                                            .manifest()
                                            .getJSONObject("sdk")
                                            .getJSONObject("entries")
                                            .length(),
                                    "signedSelfTest",
                                    true,
                                    "network",
                                    false)
                            .toString(2));
        } finally {
            Workspaces.purgeStage(root);
        }
    }
}
