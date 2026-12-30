package dev.spike.codex;

import java.io.*;
import java.nio.file.*;
import java.util.*;

final class Scaffolds {
    static final String[] TITLES = {
        "空白项目", "Android SDK · 含云构建", "HTML / PWA · 手机工具", "Python / Node · 自动化"
    };

    static Map<String, String> files(int kind) {
        Map<String, String> out = new LinkedHashMap<>();
        switch (kind) {
            case 0:
                break;
            case 1:
                out.put(
                        "AGENTS.md",
                        "# Android 小应用\n"
                            + "只用 Android SDK 和 Java。执行 sh build.sh 生成 [调试包](out/demo.apk)，需 JDK"
                            + " 17、Android 36 和构建工具。缺包请在运行库管理中安装，也可手动使用 GitHub Actions 的 Android"
                            + " 工作流。调试签名每次新建，勿用于发布。\n");
                out.put(
                        "AndroidManifest.xml",
                        "<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\""
                            + " package=\"dev.pocket.sample\" android:versionCode=\"1\""
                            + " android:versionName=\"1.0\">\n"
                            + "<uses-sdk android:minSdkVersion=\"26\""
                            + " android:targetSdkVersion=\"36\"/>\n"
                            + "<application android:label=\"随手计数\" android:allowBackup=\"false\">\n"
                            + "<activity android:name=\".MainActivity\""
                            + " android:exported=\"true\">\n"
                            + "<intent-filter><action"
                            + " android:name=\"android.intent.action.MAIN\"/><category"
                            + " android:name=\"android.intent.category.LAUNCHER\"/></intent-filter>\n"
                            + "</activity></application></manifest>\n");
                out.put(
                        "MainActivity.java",
                        "package dev.pocket.sample;\n"
                                + "import android.app.Activity;\n"
                                + "import android.os.Bundle;\n"
                                + "import android.widget.Button;\n"
                                + "public final class MainActivity extends Activity {\n"
                                + "    int count;\n"
                                + "    protected void onCreate(Bundle state) {\n"
                                + "        super.onCreate(state);\n"
                                + "        count = state == null ? 0 : state.getInt(\"count\");\n"
                                + "        Button tap = new Button(this);\n"
                                + "        tap.setTextSize(26);\n"
                                + "        tap.setText(\"点击计数  \" + count);\n"
                                + "        tap.setOnClickListener(v -> tap.setText(\"点击计数  \" +"
                                + " ++count));\n"
                                + "        setContentView(tap);\n"
                                + "    }\n"
                                + "    protected void onSaveInstanceState(Bundle out) {\n"
                                + "        out.putInt(\"count\", count);\n"
                                + "        super.onSaveInstanceState(out);\n"
                                + "    }\n"
                                + "}\n");
                out.put(".gitignore", "out/\n*.jks\n*.p12\n*.keystore\n");
                out.put(
                        "build.sh",
                        "#!/bin/sh\n"
                            + "set -eu\n"
                            + "umask 077\n"
                            + "platform=${ANDROID_JAR:-${ANDROID_HOME:-}/platforms/android-36/android.jar}\n"
                            + "[ -f \"$platform\" ] || { echo \"请设置 ANDROID_JAR 或 ANDROID_HOME\";"
                            + " exit 1; }\n"
                            + "if [ -n \"${ANDROID_HOME:-}\" ]; then"
                            + " PATH=\"$ANDROID_HOME/build-tools/36.0.0:$PATH\"; fi\n"
                            + "private=$(cd \"${TMPDIR:-/tmp}\" && pwd -P)\n"
                            + "case \"$private/\" in"
                            + " /tmp/|/tmp/*|/data/user/*|/data/data/*|/home/*/work/_temp/*) ;; *)"
                            + " echo \"需要私有临时目录\"; exit 1 ;; esac\n"
                            + "tmp=$(mktemp -d \"$private/pcbuild.XXXXXXXX\")\n"
                            + "trap 'rm -rf \"$tmp\"' EXIT\n"
                            + "mkdir \"$tmp/classes\" \"$tmp/dex\"\n"
                            + "aapt2 link -I \"$platform\" --manifest AndroidManifest.xml -o"
                            + " \"$tmp/base.apk\"\n"
                            + "javac -encoding UTF-8 --release 8 -cp \"$platform\" -d"
                            + " \"$tmp/classes\" MainActivity.java\n"
                            + "jar cf \"$tmp/classes.jar\" -C \"$tmp/classes\" .\n"
                            + "d8 --min-api 26 --lib \"$platform\" --output \"$tmp/dex\""
                            + " \"$tmp/classes.jar\"\n"
                            + "jar uf \"$tmp/base.apk\" -C \"$tmp/dex\" classes.dex\n"
                            + "zipalign -P 16 -f 4 \"$tmp/base.apk\" \"$tmp/aligned.apk\"\n"
                            + "od -An -N16 -tx1 /dev/urandom | tr -d ' ' > \"$tmp/pass\"\n"
                            + "keytool -genkeypair -noprompt -keystore \"$tmp/demo.p12\" -storetype"
                            + " PKCS12 -storepass:file \"$tmp/pass\" -alias demo -keyalg EC -groupname secp256r1"
                            + " -validity 60 -dname 'CN=Temporary Build'\n"
                            + "apksigner sign --ks \"$tmp/demo.p12\" --ks-pass \"file:$tmp/pass\""
                            + " --v4-signing-enabled false --out \"$tmp/demo.apk\""
                            + " \"$tmp/aligned.apk\"\n"
                            + "apksigner verify \"$tmp/demo.apk\"\n"
                            + "[ ! -L out ] || exit 1\n"
                            + "mkdir -p out\n"
                            + "[ ! -L out/demo.apk ] || exit 1\n"
                            + "mv -f \"$tmp/demo.apk\" out/demo.apk\n"
                            + "echo 'out/demo.apk' \n");
                out.put(
                        ".github/workflows/android.yml",
                        "name: Android\n"
                                + "on: [push, workflow_dispatch]\n"
                                + "permissions:\n"
                                + "  contents: read\n"
                                + "jobs:\n"
                                + "  apk:\n"
                                + "    runs-on: ubuntu-latest\n"
                                + "    steps:\n"
                                + "      - uses: actions/checkout@v4\n"
                                + "        with:\n"
                                + "          persist-credentials: false\n"
                                + "      - uses: actions/setup-java@v4\n"
                                + "        with:\n"
                                + "          distribution: temurin\n"
                                + "          java-version: '17'\n"
                                + "      - uses: android-actions/setup-android@v3\n"
                                + "      - run: sdkmanager \"platforms;android-36\""
                                + " \"build-tools;36.0.0\"\n"
                                + "      - run: sh build.sh\n"
                                + "      - uses: actions/upload-artifact@v4\n"
                                + "        with:\n"
                                + "          name: demo-apk\n"
                                + "          path: out/demo.apk\n"
                                + "          if-no-files-found: error\n");
                break;
            case 2:
                out.put(
                        "AGENTS.md",
                        "# 手机计数器\n"
                                + "直接预览 index.html。用 python3 -m http.server 8080 --bind 127.0.0.1"
                                + " 验证主屏安装和离线重开。更新静态文件后变更 sw.js 缓存版本。\n");
                out.put(
                        "index.html",
                        "<!doctype html><html lang=\"zh\"><meta charset=\"utf-8\"><meta"
                            + " name=\"viewport\""
                            + " content=\"width=device-width,initial-scale=1\"><meta"
                            + " name=\"theme-color\" content=\"#123b39\"><link rel=\"manifest\""
                            + " href=\"app.webmanifest\"><title>随手计数</title>\n"
                            + "<style>body{margin:0;display:grid;place-content:center;min-height:100dvh;text-align:center;color:#effff7;background:#123b39;font:18px"
                            + " system-ui}output{font:bold 96px"
                            + " system-ui}button{background:#bdffcf;color:#123b39;padding:16px"
                            + " 28px;border:0;border-radius:40px;font:inherit;margin:8px}</style>\n"
                            + "<main><h1>随手计数</h1><output id=\"value\">0</output><p><button"
                            + " id=\"clear\">清零</button><button"
                            + " id=\"add\">加一次</button></p></main>\n"
                            + "<script>\n"
                            + "let n=0;\n"
                            + "const"
                            + " show=x=>{n=x;document.querySelector('output').textContent=n};\n"
                            + "document.querySelector('#add').onclick=()=>show(n+1);\n"
                            + "document.querySelector('#clear').onclick=()=>show(0);\n"
                            + "if('serviceWorker' in navigator)"
                            + " navigator.serviceWorker.register('./sw.js').catch(()=>{});\n"
                            + "</script></html>\n");
                out.put(
                        "app.webmanifest",
                        "{\"name\": \"随手计数\", \"short_name\": \"计数\", \"start_url\":"
                                + " \"./index.html\", \"display\": \"standalone\", \"theme_color\":"
                                + " \"#123b39\", \"background_color\": \"#123b39\", \"icons\":"
                                + " [{\"src\": \"icon.svg\", \"sizes\": \"any\", \"type\":"
                                + " \"image/svg+xml\"}]}\n");
                out.put(
                        "icon.svg",
                        "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 128 128\""
                                + " width=\"512\" height=\"512\"><rect width=\"128\" height=\"128\""
                                + " rx=\"22\" fill=\"#123b39\"/><path stroke=\"#bdffcf\""
                                + " stroke-width=\"12\" d=\"M30 64h68M64 30v68\"/></svg>\n");
                out.put(
                        "sw.js",
                        "const key='pocket-counter-1';\n"
                            + "self.oninstall=e=>e.waitUntil(caches.open(key).then(c=>c.addAll(['./','./index.html','./app.webmanifest','./icon.svg'])));\n"
                            + "self.onfetch=e=>{if(e.request.method==='GET')"
                            + " e.respondWith(caches.open(key).then(c=>c.match(e.request)).then(r=>r||fetch(e.request)))};\n");
                break;
            case 3:
                out.put(
                        "AGENTS.md",
                        "# 文本统计\n"
                            + "两个入口读取 UTF-8 文件。执行 python3 -m main sample.txt 和 node main.js"
                            + " sample.txt，输出应一致。改动后运行 python3 -m unittest 和 node --test。无需装包。\n");
                out.put("sample.txt", "one two\nthree\n");
                out.put(
                        "main.py",
                        "import sys\n"
                            + "from pathlib import Path\n\n"
                            + "def count(text):\n"
                            + "    return len(text.split())\n\n"
                            + "if __name__ == \"__main__\":\n"
                            + "    print(count(Path(sys.argv[1]).read_text(encoding=\"utf-8\")))\n");
                out.put(
                        "main.js",
                        "const fs = require('node:fs');\n"
                                + "const count = text => text.trim() ?"
                                + " text.trim().split(/\\s+/u).length : 0;\n"
                                + "if (require.main === module)"
                                + " console.log(count(fs.readFileSync(process.argv[2], 'utf8')));\n"
                                + "module.exports = count;\n");
                out.put(
                        "test_main.py",
                        "import unittest\n"
                                + "from main import count\n"
                                + "class Counter(unittest.TestCase):\n"
                                + "    def test_words(self):\n"
                                + "        self.assertEqual(count(\" a  b \"),2)\n"
                                + "        self.assertEqual(count(\"\"),0)\n");
                out.put(
                        "main.test.js",
                        "const count = require('./main');\n"
                                + "const assert = require('node:assert/strict');\n"
                                + "require('node:test')('words',()=>{assert.equal(count(' a  b"
                                + " '),2);assert.equal(count(''),0)});\n");
                out.put(
                        "package.json",
                        "{\"name\":\"pocket-wordcount\",\"private\":true,\"scripts\":{\"test\":\"node"
                            + " --test\"}}\n");
                break;
            default:
                throw new IllegalArgumentException();
        }
        return out;
    }

    static File create(Workspaces work, String name, int kind) throws Exception {
        if (!name.matches("[\\p{L}0-9_ -]{1,54}") || Credentials.containsKey(name))
            throw new IOException("无效项目名称");
        File base = work.kit.checkedProjects(), end = new File(base, name);
        if (Files.exists(end.toPath(), LinkOption.NOFOLLOW_LINKS)) throw new IOException("项目已经存在");
        // Some Android FUSE implementations refuse renaming a populated Git directory.
        // Reserve the final name atomically. Never overwrite or recursively clean a public
        // directory.
        Files.createDirectory(end.toPath());
        for (Map.Entry<String, String> entry : files(kind).entrySet()) {
            File f = Workspaces.inside(end, entry.getKey());
            NativeKit.dir(f.getParentFile());
            Files.write(
                    Workspaces.inside(end, entry.getKey()).toPath(),
                    entry.getValue().getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE,
                    LinkOption.NOFOLLOW_LINKS);
        }
        if (kind != 0 || work.kit.shared()) work.init(end);
        return end;
    }
}
