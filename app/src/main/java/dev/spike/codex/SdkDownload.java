package dev.spike.codex;

import static dev.spike.codex.RuntimeLayer.*;

import org.json.*;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.zip.*;

import javax.net.ssl.HttpsURLConnection;

/** Fixed upstream inputs, streaming, no provider headers. No user-specified URL. */
final class SdkDownload implements AndroidSdk.Source {
    static final String JDK = "openjdk-17_17.0.21.1_aarch64.deb",
            API = "platform-36_r02.zip",
            TOOLS = "build-tools_r36_linux.zip";
    static final String MODULES =
            "jdk.compiler,jdk.jartool,jdk.zipfs,jdk.crypto.ec,jdk.unsupported,java.logging,java.management,java.naming,java.xml,java.sql,java.instrument,jdk.charsets";
    private final NativeKit kit;
    private final boolean china;
    private final Consumer<String> progress;
    private volatile HttpsURLConnection connection;
    volatile boolean cancelled;
    volatile InputStream opened;

    SdkDownload(NativeKit kit, boolean china, Consumer<String> progress) {
        this.kit = kit;
        this.china = china;
        this.progress = progress;
    }

    void cancel() {
        cancelled = true;
        InputStream in = opened;
        if (in != null)
            try {
                in.close();
            } catch (IOException ignored) {
            }
        HttpsURLConnection c = connection;
        if (c != null) c.disconnect();
    }

    void checkRunning() throws IOException {
        if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
    }

    private static URL source(String name, boolean china) throws IOException {
        if (name.equals(JDK))
            return new URL(
                    (china
                                    ? "https://mirrors.tuna.tsinghua.edu.cn/termux/apt/termux-main/"
                                    : "https://packages.termux.dev/apt/termux-main/")
                            + "pool/main/o/openjdk-17/"
                            + JDK);
        check(API.equals(name) || TOOLS.equals(name), "无效 SDK 来源");
        return new URL(
                (china
                                ? "https://mirrors.cloud.tencent.com/AndroidSDK/"
                                : "https://dl.google.com/android/repository/")
                        + name);
    }

    private File fetch(File tmp, String name, JSONObject spec) throws Exception {
        JSONArray pin = spec.getJSONObject("downloads").getJSONArray(name);
        File dest = AndroidSdk.child(tmp, name);
        for (int attempt = 0; attempt < (china ? 2 : 1); attempt++) {
            checkRunning();
            boolean mirror = china && attempt == 0;
            progress.accept(
                    (mirror ? "国内镜像" : "官方源")
                            + " · "
                            + (name.equals(API)
                                    ? "API 36"
                                    : name.equals(TOOLS) ? "Build-Tools" : "JDK 17"));
            try {
                URL url = source(name, mirror);
                long size = pin.getLong(1), offset = 0;
                try (OutputStream output =
                        Files.newOutputStream(
                                dest.toPath(),
                                StandardOpenOption.CREATE_NEW,
                                StandardOpenOption.WRITE)) {
                    byte[] data = new byte[65536];
                    while (offset < size) {
                        checkRunning();
                        long end = Math.min(size - 1, offset + 4194303);
                        HttpsURLConnection c =
                                (HttpsURLConnection) url.openConnection(Proxy.NO_PROXY);
                        connection = c;
                        c.setInstanceFollowRedirects(false);
                        c.setConnectTimeout(15000);
                        c.setReadTimeout(35000);
                        c.setUseCaches(false);
                        c.setRequestProperty("Accept-Encoding", "identity");
                        c.setRequestProperty("Range", "bytes=" + offset + "-" + end);
                        int code = c.getResponseCode();
                        if (code == 200 && offset == 0) end = size - 1;
                        else
                            check(
                                    code == 206
                                            && ("bytes " + offset + "-" + end + "/" + size)
                                                    .equals(c.getHeaderField("Content-Range")),
                                    "组件分段不匹配");
                        try (InputStream in = new BufferedInputStream(c.getInputStream())) {
                            int n;
                            while ((n = in.read(data)) != -1) {
                                checkRunning();
                                offset += n;
                                check(offset <= end + 1, "下载内容超出限制");
                                output.write(data, 0, n);
                            }
                        } finally {
                            c.disconnect();
                            connection = null;
                        }
                        check(offset == end + 1, "下载中断");
                        progress.accept(
                                (mirror ? "国内镜像" : "官方源")
                                        + " · "
                                        + (name.equals(API)
                                                ? "API 36"
                                                : name.equals(TOOLS) ? "Build-Tools" : "JDK 17")
                                        + " · "
                                        + (100 * offset / size)
                                        + "%");
                    }
                }
                check(hash(dest).equals(pin.getString(0)), "组件摘要不符");
                checkRunning();
                return dest;
            } catch (IOException ex) {
                Files.deleteIfExists(dest.toPath());
                if (!mirror) throw ex;
            } finally {
                HttpsURLConnection c = connection;
                connection = null;
                if (c != null) c.disconnect();
            }
        }
        throw new IOException("组件下载失败");
    }

    @Override
    public void fill(File slot, JSONObject spec) throws Exception {
        File tmp = privateDir(new File(slot, ".download"));
        assemble(slot, spec, fetch(tmp, JDK, spec), fetch(tmp, API, spec), fetch(tmp, TOOLS, spec));
        Workspaces.purgeStage(tmp);
    }

    private static void item(File slot, JSONObject list, ZipFile z, String src, String target)
            throws Exception {
        File out = AndroidSdk.child(slot, target);
        privateDir(out.getParentFile());
        JSONArray pin = list.getJSONArray(target);
        try (InputStream in = z.getInputStream(z.getEntry(src))) {
            AndroidSdk.copy(in, out, pin.getLong(1), pin.getString(0));
        }
    }

    // The source package is hashed before parsing. Select only regular data files.
    // Never extract tar paths blindly or execute downloaded ELF binaries.
    static final String UNPACK =
            String.join(
                    "\n",
                    "import sys,tarfile,shutil,os",
                    "f=open(sys.argv[1],'rb'); assert f.read(8)==b'!<arch>\\n'",
                    "while True:",
                    " h=f.read(60); assert len(h)==60; n=int(h[48:58])",
                    " if h.startswith(b'data.tar.xz'): break",
                    " f.seek(n+n%2,1)",
                    "root='data/data/com.termux/files/usr/lib/jvm/java-17-openjdk/'",
                    "with tarfile.open(fileobj=f,mode='r|xz') as tar:",
                    " for entry in tar:",
                    "  name=entry.name.removeprefix('./')",
                    "  if not entry.isfile() or not name.startswith(root):continue",
                    "  k=name[len(root):]",
                    "  if k not in"
                        + " ('lib/modules','lib/jvm.cfg','lib/tzdb.dat','lib/ct.sym','lib/jrt-fs.jar','release')"
                        + " and not (k.startswith('jmods/') and k.endswith('.jmod') or"
                        + " k.startswith('conf/')):continue",
                    "  assert '..' not in k and not k.startswith('/') and entry.size<=150000000",
                    "  os.makedirs(os.path.dirname(k) or '.',exist_ok=True)",
                    "  with open(k,'xb') as"
                        + " dst:shutil.copyfileobj(tar.extractfile(entry),dst,131072)");

    void assemble(File slot, JSONObject spec, File deb, File api, File bt) throws Exception {
        File[] archives = {deb, api, bt};
        String[] names = {JDK, API, TOOLS};
        for (int i = 0; i < 3; i++) {
            checkRunning();
            JSONArray pin = spec.getJSONObject("downloads").getJSONArray(names[i]);
            check(
                    archives[i].length() == pin.getLong(1)
                            && hash(archives[i]).equals(pin.getString(0)),
                    "下载内容校验失败");
        }
        JSONObject list = spec.getJSONObject("entries");
        try (ZipFile a = new ZipFile(api);
                ZipFile b = new ZipFile(bt)) {
            item(slot, list, a, "android-36/android.jar", AndroidSdk.PLATFORM);
            for (String n : new String[] {"d8.jar", "apksigner.jar"})
                item(slot, list, b, "android-16/lib/" + n, AndroidSdk.BUILD + "/lib/" + n);
        }
        progress.accept("正在裁剪已校验的 JDK 17");
        File boot = privateDir(new File(slot, ".bootstrap")),
                jdk = privateDir(new File(boot, "jdk"));
        NativeKit.Result unpack =
                NativeKit.collect(
                        kit.start(
                                "python3",
                                Arrays.asList("-P", "-S", "-c", UNPACK, deb.getPath()),
                                jdk,
                                kit.home,
                                null,
                                false,
                                ToolchainProbe.SAFE),
                        150000);
        check(unpack.code == 0, "解包 JDK 失败");
        checkRunning();
        kit.layer.sdk.bootstrap(kit, boot, slot);
        Workspaces.purgeStage(boot);
        checkRunning();
        for (Iterator<String> it = list.keys(); it.hasNext(); ) {
            String k = it.next();
            if (!k.startsWith("jdk/legal/")) continue;
            File f = new File(slot, k);
            if (!Files.isSymbolicLink(f.toPath())) continue;
            File target = f.getCanonicalFile();
            check(target.getPath().startsWith(slot + "/jdk/legal/") && target.isFile(), "许可路径无效");
            Files.delete(f.toPath());
            Files.copy(target.toPath(), f.toPath());
        }
        progress.accept("正在验证 SDK 并构建测试 APK");
    }
}
