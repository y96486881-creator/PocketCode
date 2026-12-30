package dev.spike.codex;

import static dev.spike.codex.RuntimeLayer.*;

import org.json.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Exercise exactly the task aliases, without a host tool PATH, private key or user script. */
final class SdkBuild {
    private final NativeKit kit;
    private final File dir;
    private final JSONArray steps = new JSONArray();
    private final long start = System.nanoTime();

    private SdkBuild(NativeKit k, File d) {
        kit = k;
        dir = d;
    }

    private String run(String name, String... args) throws Exception {
        long at = System.nanoTime();
        Map<String, String> env = new HashMap<>(ToolchainProbe.SAFE);
        env.put("PATH", kit.bin.getPath());
        NativeKit.Result r =
                NativeKit.collect(
                        kit.start(name, Arrays.asList(args), dir, kit.home, null, false, env),
                        60000);
        RuntimeLayer.check(r.code == 0, "SDK 自检失败 · " + name + " (" + r.code + ")");
        steps.put(
                J.obj(
                        "tool",
                        name,
                        "action",
                        args[0],
                        "exit",
                        r.code,
                        "ms",
                        (System.nanoTime() - at) / 1000000));
        return r.output + "\n" + r.stderr;
    }

    static JSONObject check(NativeKit kit, File export) throws Exception {
        File dir = Files.createTempDirectory(kit.temp.toPath(), "sdk-proof-").toFile();
        try {
            return new SdkBuild(kit, dir).build(export);
        } finally {
            Workspaces.purgeStage(dir);
        }
    }

    private JSONObject build(File export) throws Exception {
        File sdk = kit.layer.sdk.active();
        String probe =
                "test -r \"$ANDROID_JAR\" && test -x \"$JAVA_HOME/bin/javac\" && test \"$(command"
                    + " -v d8)\" = \"$ANDROID_HOME/build-tools/36.0.0/d8\" && echo"
                    + " \"$ANDROID_JAR\"";
        String jar = run("/system/bin/sh", "-c", probe).split("\n")[0].trim();
        RuntimeLayer.check(jar.equals(new File(sdk, AndroidSdk.PLATFORM).getPath()), "SDK 路径不一致");
        Map<String, String> files = Scaffolds.files(1);
        for (String key : new String[] {"MainActivity.java", "AndroidManifest.xml"})
            NativeKit.write(new File(dir, key), files.get(key));
        privateDir(new File(dir, "classes"));
        privateDir(new File(dir, "dex"));
        NativeKit.write(new File(dir, "pass"), UUID.randomUUID().toString());
        RuntimeLayer.check(run("java", "-version").contains("openjdk version"), "JDK 版本无效");
        run(
                "javac",
                "-encoding",
                "UTF-8",
                "--release",
                "8",
                "-cp",
                jar,
                "-d",
                "classes",
                "MainActivity.java");
        run("jar", "cf", "classes.jar", "-C", "classes", ".");
        run("aapt2", "link", "-I", jar, "--manifest", "AndroidManifest.xml", "-o", "base.apk");
        run("d8", "--min-api", "26", "--lib", jar, "--output", "dex", "classes.jar");
        run("jar", "uf", "base.apk", "-C", "dex", "classes.dex");
        run("zipalign", "-P", "16", "-f", "4", "base.apk", "aligned.apk");
        run(
                "keytool",
                "-genkeypair",
                "-noprompt",
                "-keystore",
                "demo.p12",
                "-storetype",
                "PKCS12",
                "-storepass:file",
                "pass",
                "-alias",
                "demo",
                "-keyalg",
                "EC",
                "-groupname",
                "secp256r1",
                "-validity",
                "60",
                "-dname",
                "CN=PocketCode SDK Check");
        run(
                "apksigner",
                "sign",
                "--ks",
                "demo.p12",
                "--ks-pass",
                "file:pass",
                "--v4-signing-enabled",
                "false",
                "--out",
                "demo.apk",
                "aligned.apk");
        String verify = run("apksigner", "verify", "--verbose", "--print-certs", "demo.apk");
        RuntimeLayer.check(
                verify.contains("Verified using v2 scheme (APK Signature Scheme v2): true"),
                "APK 验签失败");
        run("zipalign", "-c", "-P", "16", "4", "demo.apk");
        File apk = new File(dir, "demo.apk");
        try (ZipFile z = new ZipFile(apk)) {
            RuntimeLayer.check(
                    z.getEntry("classes.dex").getSize() > 0
                            && z.getEntry("AndroidManifest.xml").getSize() > 0,
                    "APK 缺少必要文件");
        }
        if (export != null)
            Files.copy(apk.toPath(), export.toPath(), StandardCopyOption.REPLACE_EXISTING);
        return J.obj(
                "steps",
                steps,
                "ms",
                (System.nanoTime() - start) / 1000000,
                "sha256",
                hash(apk),
                "bytes",
                apk.length(),
                "verifiedV2",
                true,
                "hostPath",
                false,
                "termuxSu",
                false);
    }
}
