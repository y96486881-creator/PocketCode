package dev.spike.codex;

import org.json.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Explicit network acceptance only. Never called by the offline regression suite. */
public final class SdkOnline110 {
    public static void main(String[] a) throws Exception {
        File t = Files.createTempDirectory("online110").toFile(), r = new File(a[0]);
        NativeKit k =
                new NativeKit(
                        t, t, new File(r, "arm64-v8a"), n -> new FileInputStream(new File(r, n)));
        long start = System.nanoTime();
        JSONArray reports = new JSONArray();
        try {
            k.prepare();
            boolean cn = a.length == 2 && a[1].equals("cn");
            SdkDownload src =
                    new SdkDownload(
                            k,
                            cn,
                            msg -> {
                                System.err.println(msg);
                                reports.put(msg);
                            });
            k.layer.sdk.publish(k, src);
            k.layer.sdk.validate(k);
            if (k.layer.sdk.status() != ToolchainProbe.Status.PASS) throw new AssertionError();
            System.out.println(
                    J.obj(
                                    "source",
                                    cn ? "china-with-fallback" : "official",
                                    "verified",
                                    true,
                                    "apkSelfTest",
                                    true,
                                    "providerTraffic",
                                    false,
                                    "ms",
                                    (System.nanoTime() - start) / 1000000,
                                    "progress",
                                    reports)
                            .toString(2));
        } finally {
            Workspaces.purgeStage(t);
        }
    }
}
