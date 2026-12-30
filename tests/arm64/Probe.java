package dev.spike.codex;

import android.app.*;
import android.content.*;
import android.os.*;
import android.provider.MediaStore;
import android.widget.*;

import org.json.*;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;

public final class Probe extends Activity {
    File base, core, bin, lib, dyn, slot, project, installed;
    TextView v;
    StringBuilder log = new StringBuilder();

    void line(Object a) {
        String t = String.valueOf(a);
        log.append(t).append("\n");
        runOnUiThread(() -> v.append(t + "\n"));
    }

    public void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView sc = new ScrollView(this);
        v = new TextView(this);
        v.setTextIsSelectable(true);
        sc.addView(v);
        setContentView(sc);
        getWindow().addFlags(128);
        new Thread(
                        () -> {
                            try {
                                test();
                            } catch (Throwable e) {
                                line(e);
                                for (StackTraceElement x : e.getStackTrace()) line(x);
                            }
                            try {
                                String name =
                                        "PocketCode-090-" + System.currentTimeMillis() + ".txt";
                                ContentValues cv = new ContentValues();
                                cv.put("_display_name", name);
                                cv.put("mime_type", "text/plain");
                                cv.put("relative_path", "Documents/PocketCode-QA");
                                try (OutputStream out =
                                        getContentResolver()
                                                .openOutputStream(
                                                        getContentResolver()
                                                                .insert(
                                                                        MediaStore.Files
                                                                                .getContentUri(
                                                                                        "external_primary"),
                                                                        cv))) {
                                    out.write(log.toString().getBytes("UTF-8"));
                                }
                                line("已记录 " + name);
                            } catch (Exception e) {
                                line(e);
                            }
                        })
                .start();
    }

    File dir(File parent, String name) throws Exception {
        return Files.createDirectories(new File(parent, name).toPath()).toFile();
    }

    byte[] read(InputStream in) throws Exception {
        try (InputStream s = in;
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] b = new byte[32768];
            int n;
            while ((n = s.read(b)) != -1) out.write(b, 0, n);
            return out.toByteArray();
        }
    }

    String sha(byte[] b) throws Exception {
        return String.format(
                Locale.ROOT,
                "%064x",
                new java.math.BigInteger(1, MessageDigest.getInstance("SHA-256").digest(b)));
    }

    static volatile String registry;

    static void fixture(Map<String, String> e) {
        if (registry != null) {
            e.put("PIP_INDEX_URL", registry + "/simple");
            e.put("NPM_CONFIG_REGISTRY", registry + "/");
        }
    }

    void upgrades(File loop) throws Exception {
        java.lang.Process server =
                kit.start(
                        "python3",
                        Arrays.asList(loop.getPath(), "--serve"),
                        project,
                        kit.home,
                        null,
                        true,
                        ToolchainProbe.SAFE);
        try (BufferedReader br =
                new BufferedReader(new InputStreamReader(server.getInputStream()))) {
            registry = br.readLine();
            if (registry == null || !registry.matches("http://127[.]0[.]0[.]1:[0-9]+"))
                throw new IOException("fixture " + registry);
            line("offline A/B registry " + registry);
            new Thread(
                            () -> {
                                try {
                                    String v;
                                    while ((v = br.readLine()) != null) line(v);
                                } catch (Exception e) {
                                }
                            })
                    .start();
            for (int action : new int[] {3, 4, 1, 2}) {
                File prev = kit.layer.active();
                String name = action == 3 ? "pcdemo==1.0" : action == 4 ? "pcdemo@1.0.0" : "";
                line("stage " + action + " " + name);
                try {
                    kit.layer.change(kit, action, name);
                    if (prev.equals(kit.layer.active())) throw new AssertionError("no change");
                    line("published " + kit.layer.active().getName() + " " + kit.layer.verify());
                } catch (Exception e) {
                    line("stage failed " + e);
                    continue;
                }
            }
            File prev = kit.layer.active();
            try {
                kit.layer.change(kit, 3, "pcmissing090==1");
                throw new AssertionError("missing package");
            } catch (IOException expected) {
                if (!prev.equals(kit.layer.active())) throw new AssertionError("rollback");
                line("rollback OK " + prev.getName() + " " + kit.layer.verify());
            }
            run("pip", "--version");
            run("npm", "-v");
            run("python3", "-m", "pcdemo");
            run("node", "-e", "console.log('global js',require(process.env.NODE_PATH+'/pcdemo'))");
            server.destroy();
        } finally {
            registry = null;
            server.destroyForcibly();
        }
    }

    NativeKit kit;

    void write(String name, String body) throws Exception {
        Files.write(new File(project, name).toPath(), body.getBytes("UTF-8"));
    }

    void run(String... argv) throws Exception {
        line("$ " + String.join(" ", argv));
        try {
            java.lang.Process p =
                    kit.start(
                            argv[0],
                            Arrays.asList(argv).subList(1, argv.length),
                            project,
                            kit.home,
                            null,
                            true,
                            ToolchainProbe.SAFE);
            p.getOutputStream().close();
            FutureTask<byte[]> out = new FutureTask<>(() -> read(p.getInputStream()));
            new Thread(out).start();
            if (!p.waitFor(70, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                line("TIMEOUT");
                return;
            }
            String t = new String(out.get(2, TimeUnit.SECONDS), "UTF-8");
            line(t.length() > 7000 ? t.substring(0, 7000) : t);
            line("exit " + p.exitValue());
        } catch (Exception ex) {
            line(ex);
        }
    }

    void test() throws Exception {
        line(
                "SDK "
                        + Build.VERSION.SDK_INT
                        + " target "
                        + getApplicationInfo().targetSdkVersion
                        + " ABI "
                        + Build.SUPPORTED_ABIS[0]
                        + " uid "
                        + android.os.Process.myUid()
                        + " SELinux "
                        + new String(Files.readAllBytes(Paths.get("/proc/self/attr/current")))
                                .split(":s0")[0]);
        for (String x : Files.readAllLines(Paths.get("/proc/self/status")))
            if (x.startsWith("CapEff")) line(x);
        for (String x : Files.readAllLines(Paths.get("/proc/mounts")))
            if (x.contains(" /storage/emulated ") || x.contains(" /storage/emulated/0 "))
                line(x.split("user_id=")[0]);
        installed = new File(getApplicationInfo().nativeLibraryDir);
        line("nativeLibraryDir writable=" + installed.canWrite());
        line(
                "external termux runtime accessible="
                        + new File("/data/data/com.termux/files/usr/bin").canRead());
        kit = new NativeKit(this);
        base = kit.base;
        long start = System.nanoTime();
        kit.prepare();
        line("manifest " + RuntimeLayer.PIN);
        line("NativeKit.prepare " + (System.nanoTime() - start) / 1000000 + "ms");
        line(kit.layer.verify());
        line("slot " + kit.layer.active().getName());
        project = Files.createTempDirectory(getExternalFilesDir(null).toPath(), "project").toFile();
        line("cwd " + project);
        write(
                "test_demo.py",
                "import unittest\n"
                    + "class TestDemo(unittest.TestCase):\n"
                    + " def test_answer(self):self.assertEqual(6*7,42)\n");
        write(
                "demo.test.js",
                "require('node:test')('answer',()=>require('node:assert').equal(6*7,42))");
        write(
                "package.json",
                "{\"name\":\"pclocal\",\"version\":\"1.0.0\",\"scripts\":{\"test\":\"node"
                    + " --test\"}}");
        run("python3", "--version");
        String check =
                "import"
                    + " _ssl,_hashlib,_sqlite3,_ctypes,zlib,ssl,sqlite3;print(ssl.OPENSSL_VERSION,sqlite3.connect(':memory:').execute('select"
                    + " 6*7').fetchone(),zlib.ZLIB_VERSION,_ssl.__file__)";
        run("python3", "-c", check);
        run("pip", "--version");
        run("node", "-v");
        run(
                "node",
                "-p",
                "require('node:crypto').createHash('sha256').update('abc').digest('hex')");
        run("npm", "-v");
        run("python3", "-m", "unittest");
        run("node", "--test");
        run("npm", "test");
        File loop = new File(base, "loop.py");
        Files.write(loop.toPath(), read(getAssets().open("loop.py")));
        run("python3", loop.getPath());
        run(
                "python3",
                "-c",
                "import sys,os;print(sys.prefix,os.environ['PYTHONUSERBASE']);print('key"
                    + " absent',not any(k in os.environ for k in"
                    + " ('OPENAI_API_KEY','CODEX_PHONE_KEY','CODEX_API_KEY')))");
        line("factory before upgrades");
        kit.repair();
        line(kit.layer.verify());
        upgrades(loop);
        line("verified reset");
        kit.repair();
        line("slot " + kit.layer.active().getName());
        line(kit.layer.verify());
        File victim = new File(kit.layer.active(), "core/pip/pip/__init__.py");
        Files.delete(new File(base, "py-extensions/_ssl.so").toPath());
        NativeKit.write(victim, "# damage");
        try {
            kit.layer.verify();
            throw new AssertionError("accepted modified script");
        } catch (IOException expected) {
            line("tamper rejected");
        }
        kit.repair();
        line("slot " + kit.layer.active().getName());
        line(kit.layer.verify());
        ToolchainProbe.Report report = kit.doctor(null);
        for (ToolchainProbe.Row row : report.rows)
            if (row.source.equals("builtin")) line(row.json());
        line("DONE");
    }
}
