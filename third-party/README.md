# PocketCode 第三方软件说明

本仓库包含 [native/spawn](../native/spawn/) 中的第三方源文件及[许可](../native/spawn/LICENSE)。下列其余清单描述构建依赖与完整应用使用的工具、动态库和证书，**公开源码包不附带 JAR、ARM64 二进制、Python 包或 Android SDK**。外部项目保留各自的版权和许可。PocketCode 是独立项目，未获 OpenAI 或 Termux 官方背书。

## 1.1.0 补充

[Termux 归档输入和摘要](inputs-110.json) 包含开发用 sysroot 和对照包。实际运行库使用 [runtime.json](../app/src/main/assets/runtime.json) 中的 files、aliases、sdk 数据。完整应用与 SDK 的分发者应核实 Android SDK 使用条款、上游许可及完整对应源码的提供方式。

* OpenJDK 17.0.21.1 使用 [GPLv2 与 Classpath 例外](licenses/110-JDK17.txt)。裁剪后的 legal 目录位于组件包的 payload/jdk/ 下。ARM64 部分取自 [Termux 打包项目](https://github.com/termux/termux-packages/tree/master/packages/openjdk-17)。
* aapt2 及 aapt 包内的 zipalign 为 16.0.0.4-4，来自 [Android Build Tools 移植](https://github.com/termux/android-build-tools)。另附 [Apache 许可](licenses/110-Apache-2.0.txt)、[Build Tools 36 原始声明](licenses/110-Android-Build-Tools-NOTICE.txt) 与 [平台数据声明](licenses/110-API36-NOTICE.txt)。使用 Google SDK 的 d8.jar、apksigner.jar 和单个 android.jar。下载器内列出固定路径，不使用上游 Linux x86 可执行程序。
* [GNU Bash 5.3.20](https://www.gnu.org/software/bash/) 和 [GNU Make 4.4.1](https://www.gnu.org/software/make/) 的 [GPLv3](licenses/110-GPL-3.txt)，[jq 1.8.2](licenses/110-jq.txt)，[Oniguruma 6.9.10](licenses/110-oniguruma.txt)，curl 8.24.0 见既有声明，[SQLite 3.55.0](https://www.sqlite.org/copyright.html) 为公有领域代码。
* [fmt](licenses/110-fmt.txt)、[libpng](licenses/110-libpng.txt)、[libandroid-shmem](licenses/110-libandroid-shmem.txt)、[Abseil](https://github.com/abseil/abseil-cpp)、[Protobuf](https://github.com/protocolbuffers/protobuf) 和重编的 [libandroid-spawn 源码及许可](../native/spawn/) 随对应依赖记录核对。spawn 来自 termux-packages 的 3e60af37b0a19f8681552473f0c16f2d5531a9a3 快照。保留原始授权声明。

## 原生工具与数据

下列名称对应软件包内的原始文件。应用安装时的名称可能不同。版本按已下载的 Termux 包记录，含 epoch 与修订号。每项提供原始项目主页、许可文本、源码与固定的打包配方。

| 组件 | 版本 | 文件 | 许可或声明 | 上游 |
|---|---|---|---|---|
| [codex](https://github.com/openai/codex) | 0.180.0 | codex, codex-code-mode-host | [Apache-2.0，含 MIT 声明](licenses/Codex-LICENSE.txt) | [源码](https://github.com/openai/codex/archive/refs/tags/rust-v0.180.0.tar.gz) · [配方](https://github.com/termux/termux-packages/tree/ca9be023f39d9ed1bd3c4116f20e3c4a4b9646c1/packages/codex) |
| [git](https://git-scm.com/) | 2.98.0 | git, git-remote-http | [GPL-2.0-only，另含 sha1dc 声明](licenses/Git-COPYING.txt) | [源码](https://www.kernel.org/pub/software/scm/git/git-2.98.0.tar.xz) · [配方](https://github.com/termux/termux-packages/tree/ca9be023f39d9ed1bd3c4116f20e3c4a4b9646c1/packages/git) |
| [ripgrep](https://github.com/BurntSushi/ripgrep) | 16.0.0 | rg | [MIT 或 Unlicense](licenses/ripgrep-MIT.txt) | [源码](https://github.com/BurntSushi/ripgrep/archive/refs/tags/16.0.0.tar.gz) · [配方](https://github.com/termux/termux-packages/tree/ca9be023f39d9ed1bd3c4116f20e3c4a4b9646c1/packages/ripgrep) |
| [openssl](https://www.openssl.org/) | 1:4.1.1 | libcrypto.so.4, libssl.so.4 | [Apache-2.0](licenses/OpenSSL-LICENSE.txt) | [源码](https://github.com/openssl/openssl/releases/download/openssl-4.1.1/openssl-4.1.1.tar.gz) · [配方](https://github.com/termux/termux-packages/tree/ca9be023f39d9ed1bd3c4116f20e3c4a4b9646c1/packages/openssl) |
| [libiconv](https://www.gnu.org/software/libiconv/) | 1.19.1 | libiconv.so | [库为 LGPL-2.1-or-later](licenses/libiconv-COPYING.LIB.txt) | [源码](https://ftp.gnu.org/pub/gnu/libiconv/libiconv-1.19.1.tar.gz) · [配方](https://github.com/termux/termux-packages/tree/ca9be023f39d9ed1bd3c4116f20e3c4a4b9646c1/packages/libiconv) |
| [libcurl](https://curl.se/) | 8.24.0-1 | libcurl.so | [curl 许可](licenses/libcurl-copyright.txt) | [源码](https://github.com/curl/curl/releases/download/curl-8_24_0/curl-8.24.0.tar.xz) · [配方](https://github.com/termux/termux-packages/tree/ca9be023f39d9ed1bd3c4116f20e3c4a4b9646c1/packages/libcurl) |
| [libnghttp2](https://nghttp2.org/) | 1.72.0 | libnghttp2.so | [MIT](licenses/libnghttp2-copyright.txt) | [源码](https://github.com/nghttp2/nghttp2/releases/download/v1.72.0/nghttp2-1.72.0.tar.xz) · [配方](https://github.com/termux/termux-packages/tree/ca9be023f39d9ed1bd3c4116f20e3c4a4b9646c1/packages/libnghttp2) |
| [libnghttp3](https://nghttp2.org/nghttp3/) | 1.20.0 | libnghttp3.so | [MIT](licenses/libnghttp3-copyright.txt) | [源码](https://github.com/ngtcp2/nghttp3/releases/download/v1.20.0/nghttp3-1.20.0.tar.xz) · [配方](https://github.com/termux/termux-packages/tree/ca9be023f39d9ed1bd3c4116f20e3c4a4b9646c1/packages/libnghttp3) |
| [libngtcp2](https://github.com/ngtcp2/ngtcp2) | 1.27.0 | libngtcp2_crypto_ossl.so, libngtcp2.so | [MIT](licenses/libngtcp2-copyright.txt) | [源码](https://github.com/ngtcp2/ngtcp2/releases/download/v1.27.0/ngtcp2-1.27.0.tar.gz) · [配方](https://github.com/termux/termux-packages/tree/ca9be023f39d9ed1bd3c4116f20e3c4a4b9646c1/packages/libngtcp2) |
| [libssh2](https://www.libssh2.org) | 1.11.1-3 | libssh2.so | [BSD-3-Clause](licenses/libssh2-copyright.txt) | [源码](https://www.libssh2.org/download/libssh2-1.11.1.tar.gz) · [配方](https://github.com/termux/termux-packages/tree/ca9be023f39d9ed1bd3c4116f20e3c4a4b9646c1/packages/libssh2) |
| [pcre2](https://pcre2project.github.io/pcre2/) | 10.50 | libpcre2-8.so | [BSD-3-Clause WITH PCRE2-exception，JIT 见原文](licenses/pcre2-copyright.txt) | [源码](https://github.com/PCRE2Project/pcre2/releases/download/pcre2-10.50/pcre2-10.50.tar.bz2) · [配方](https://github.com/termux/termux-packages/tree/ca9be023f39d9ed1bd3c4116f20e3c4a4b9646c1/packages/pcre2) |
| [zlib](https://www.zlib.net/) | 1.4 | libz.so.1.4 | [Zlib](licenses/zlib-copyright.txt) | [源码](https://github.com/madler/zlib/releases/download/v1.4/zlib-1.4.tar.xz) · [配方](https://github.com/termux/termux-packages/tree/ca9be023f39d9ed1bd3c4116f20e3c4a4b9646c1/packages/zlib) |
| [zstd](https://github.com/facebook/zstd) | 1.6.0 | libzstd.so.1.6.0 | [BSD 或 GPLv2，Termux 配方标记 GPL-2.0](licenses/Zstandard-GPL.txt) | [源码](https://codeload.github.com/facebook/zstd/tar.gz/refs/tags/v1.6.0) · [配方](https://github.com/termux/termux-packages/tree/ca9be023f39d9ed1bd3c4116f20e3c4a4b9646c1/packages/zstd) |
| [ca-certificates](https://curl.se/docs/caextract.html) | 1:2026.12.03 | cert.pem | [MPL-2.0](licenses/MPL-2.0.txt) | [源码](https://curl.se/ca/cacert-2026-12-03.pem) · [配方](https://github.com/termux/termux-packages/tree/ca9be023f39d9ed1bd3c4116f20e3c4a4b9646c1/packages/ca-certificates) |

- [OpenAI 的原始 NOTICE](licenses/Codex-NOTICE.txt) 保留 Ratatui 归属，另附 [MIT 许可](licenses/Ratatui-MIT.txt)、[V8 说明](licenses/V8-BSD.txt) 和 [rusty_v8 许可](licenses/rusty-v8-MIT.txt)。
- [Git 的 sha1dc 声明](licenses/Git-sha1dc.txt)、[GNU libiconv 库声明](licenses/libiconv-NOTICE.txt)、[libiconv 源码包的另一份许可](licenses/libiconv-COPYING.txt)、[Zstandard 的 BSD 条款](licenses/Zstandard-BSD.txt)、[ripgrep 的双许可说明](licenses/ripgrep-copyright.txt) 及 [Unlicense](licenses/ripgrep-Unlicense.txt) 均予保留。
- [Termux 的授权说明](licenses/Termux-LICENSE.txt) 区分打包补丁与通用构建工具。CA 证书包取自 [curl 的 Mozilla 根证书导出](https://curl.se/docs/caextract.html)。

## 1.0.1 code-mode host 与内置解释器

`codex-code-mode-host` 从 PocketCode 0.8.0 ARM64 正式 APK 原样恢复，SHA-256 为 `4122682b3d0606e3136163fdd2afeaaddb61141ac6f8104a08013a27d5470d73`，并纳入运行库清单及 APK 16 KB 对齐核验。新增软件包按本次下载的 Termux 主仓库二进制版本记录。固定配方快照可查看上游源码与补丁。子包 ncurses-ui-libs 使用 ncurses 配方。每个包的下载链接和实测 SHA-256 见 [inventory.json](inventory.json)。共享的 OpenSSL、zlib、Zstandard 沿用上表数据。

| 包 | 版本 | 运行时内容 | 授权全文 | 构建 |
|---|---|---|---|---|
| c-ares | 1.34.9 | libcares.so | [MIT](licenses/c-ares-LICENSE.txt) | [配方](https://github.com/termux/termux-packages/tree/3e60af37b0a19f8681552473f0c16f2d5531a9a3/packages/c-ares) |
| gdbm | 1.26-1 | libgdbm.so、libgdbm_compat.so | [GPL-3.0](licenses/GPL-3.0.txt) | [配方](https://github.com/termux/termux-packages/tree/3e60af37b0a19f8681552473f0c16f2d5531a9a3/packages/gdbm) |
| libandroid-posix-semaphore | 0.1-4 | libandroid-posix-semaphore.so | [MIT](licenses/libandroid-posix-semaphore-LICENSE.txt) | [配方](https://github.com/termux/termux-packages/tree/3e60af37b0a19f8681552473f0c16f2d5531a9a3/packages/libandroid-posix-semaphore) |
| libandroid-support | 29-1 | libandroid-support.so | [Apache-2.0, MIT](licenses/libandroid-support-LICENSE.txt) | [配方](https://github.com/termux/termux-packages/tree/3e60af37b0a19f8681552473f0c16f2d5531a9a3/packages/libandroid-support) |
| libbz2 | 1.0.8-8 | libbz2.so.1.0.8 | [BSD](licenses/libbz2-LICENSE.txt) | [配方](https://github.com/termux/termux-packages/tree/3e60af37b0a19f8681552473f0c16f2d5531a9a3/packages/libbz2) |
| libc++ | 30 | libc++_shared.so | [LLVM 例外、NCSA 与 MIT](licenses/libc++-LICENSE.txt) | [配方](https://github.com/termux/termux-packages/tree/3e60af37b0a19f8681552473f0c16f2d5531a9a3/packages/libc++) |
| libexpat | 2.11.0 | libexpat.so.1.14.0 | [MIT](licenses/libexpat-LICENSE.txt) | [配方](https://github.com/termux/termux-packages/tree/3e60af37b0a19f8681552473f0c16f2d5531a9a3/packages/libexpat) |
| libffi | 3.8.3 | libffi.so | [MIT](licenses/libffi-LICENSE.txt) | [配方](https://github.com/termux/termux-packages/tree/3e60af37b0a19f8681552473f0c16f2d5531a9a3/packages/libffi) |
| libicu | 79.1 | libicudata.so.79.1、libicui18n.so.79.1、libicuuc.so.79.1 | [Unicode-3.0 及附属声明](licenses/libicu-LICENSE.txt) | [配方](https://github.com/termux/termux-packages/tree/3e60af37b0a19f8681552473f0c16f2d5531a9a3/packages/libicu) |
| liblzma | 5.8.5 | liblzma.so.5.8.5 | [库为 0BSD，附配方许可](licenses/liblzma-LICENSE.txt) | [配方](https://github.com/termux/termux-packages/tree/3e60af37b0a19f8681552473f0c16f2d5531a9a3/packages/liblzma) |
| libsqlite | 3.55.0 | libsqlite3.so.3.55.0 | [Public Domain](licenses/SQLite-Public-Domain.txt) | [配方](https://github.com/termux/termux-packages/tree/3e60af37b0a19f8681552473f0c16f2d5531a9a3/packages/libsqlite) |
| ncurses | 6.6.20260307+really6.5.20250830 | libncursesw.so.6.5 | [MIT](licenses/ncurses-LICENSE.txt) | [配方](https://github.com/termux/termux-packages/tree/3e60af37b0a19f8681552473f0c16f2d5531a9a3/packages/ncurses) |
| ncurses-ui-libs | 6.6.20260307+really6.5.20250830 | libpanelw.so.6.5 | [MIT](licenses/ncurses-LICENSE.txt) | [配方](https://github.com/termux/termux-packages/tree/3e60af37b0a19f8681552473f0c16f2d5531a9a3/packages/ncurses) |
| nodejs-lts | 24.24.0-1 | node | [MIT 及所含组件](licenses/nodejs-lts-LICENSE.txt) | [配方](https://github.com/termux/termux-packages/tree/3e60af37b0a19f8681552473f0c16f2d5531a9a3/packages/nodejs-lts) |
| npm | 12.2.3 | npm、npx 及所带依赖 | [Artistic-License-2.0](licenses/npm-LICENSE.txt) | [配方](https://github.com/termux/termux-packages/tree/3e60af37b0a19f8681552473f0c16f2d5531a9a3/packages/npm) |
| python | 3.14.11 | 解释器、标准库和 61 个扩展 | [PSF 及附属声明](licenses/python-LICENSE.txt) | [配方](https://github.com/termux/termux-packages/tree/3e60af37b0a19f8681552473f0c16f2d5531a9a3/packages/python) |
| python-pip | 26.3.1 | pip 及所带依赖 | [MIT](licenses/python-pip-LICENSE.txt) | [配方](https://github.com/termux/termux-packages/tree/3e60af37b0a19f8681552473f0c16f2d5531a9a3/packages/python-pip) |
| readline | 8.3.6 | libreadline.so.8.3 | [GPL-3.0](licenses/GPL-3.0.txt) | [配方](https://github.com/termux/termux-packages/tree/3e60af37b0a19f8681552473f0c16f2d5531a9a3/packages/readline) |

随附 [pip 内部依赖原文](licenses/python-pip-bundled.txt) 和 [npm 内部依赖原文](licenses/npm-bundled.txt)。Node.js 的许可文件含 V8、ICU 等组件声明。独立的 Codex V8 主机已移除。ICU 使用 [79.1 发行许可](https://raw.githubusercontent.com/unicode-org/icu/release-79.1/LICENSE)，libc++ 使用 [LLVM 许可全文](https://raw.githubusercontent.com/llvm/llvm-project/main/libcxx/LICENSE.TXT)，SQLite 附[上游公有领域声明](https://www.sqlite.org/copyright.html)。

本项目对脚本的修改包括裁剪测试、文档、头文件和其他平台的启动器，替换上游构建路径及文档示例域名，用随包 CA 替代 certifi 的绝对链接。pip 的 Termux 自升级限制仅在有独立目标目录时放开。原生文件未重写 SONAME。独立编译的命令适配器见 [manager.c](../native/manager.c)。

## Android 与桌面测试依赖

[依赖脚本](../tools/dependencies.py) 按 [Maven Central 原始摘要](../libs/SHA256SUMS) 获取 7 个 JAR。Android 用系统 org.json，JSON-java 仅供桌面测试。其余 6 项见 [Apache 2.0](licenses/Apache-2.0.txt)、[Kotlin 声明](licenses/Kotlin-NOTICE.txt) 和 [OkHttp 公共后缀表声明](licenses/OkHttp-PublicSuffix-NOTICE.txt)。

| 发布文件 | 用途 | 发布清单所载许可 |
|---|---|---|
| [annotations-13.0.jar](https://repo.maven.apache.org/maven2/org/jetbrains/annotations/13.0/annotations-13.0.jar) | Android 构建 | [Apache-2.0](https://repo.maven.apache.org/maven2/org/jetbrains/annotations/13.0/annotations-13.0.pom) |
| [json-20250517.jar](https://repo.maven.apache.org/maven2/org/json/json/20250517/json-20250517.jar) | 仅桌面测试 | [Public Domain](https://repo.maven.apache.org/maven2/org/json/json/20250517/json-20250517.pom) |
| [kotlin-stdlib-1.9.10.jar](https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-stdlib/1.9.10/kotlin-stdlib-1.9.10.jar) | Android 构建 | [Apache-2.0](https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-stdlib/1.9.10/kotlin-stdlib-1.9.10.pom) |
| [kotlin-stdlib-jdk7-1.9.10.jar](https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-stdlib-jdk7/1.9.10/kotlin-stdlib-jdk7-1.9.10.jar) | Android 构建 | [Apache-2.0](https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-stdlib-jdk7/1.9.10/kotlin-stdlib-jdk7-1.9.10.pom) |
| [kotlin-stdlib-jdk8-1.9.10.jar](https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-stdlib-jdk8/1.9.10/kotlin-stdlib-jdk8-1.9.10.jar) | Android 构建 | [Apache-2.0](https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-stdlib-jdk8/1.9.10/kotlin-stdlib-jdk8-1.9.10.pom) |
| [okhttp-4.12.0.jar](https://repo.maven.apache.org/maven2/com/squareup/okhttp3/okhttp/4.12.0/okhttp-4.12.0.jar) | Android 构建 | [Apache-2.0](https://repo.maven.apache.org/maven2/com/squareup/okhttp3/okhttp/4.12.0/okhttp-4.12.0.pom) |
| [okio-jvm-3.6.0.jar](https://repo.maven.apache.org/maven2/com/squareup/okio/okio-jvm/3.6.0/okio-jvm-3.6.0.jar) | Android 构建 | [Apache-2.0](https://repo.maven.apache.org/maven2/com/squareup/okio/okio-jvm/3.6.0/okio-jvm-3.6.0.pom) |

## 复制和再分发

本仓库的 Apache-2.0 授权仅覆盖自有部分。转发 APK 或发布到应用商店之前，应逐项核对许可证，保留需要随附的版权、授权和修改声明。gdbm 与 readline 的 GPLv3、Git 的 GPLv2 对二进制再分发规定了完整对应源码的提供方式，包含相关修改、补丁与控制编译和安装的脚本。应根据所选合规方式一并提供相应材料。仅列出下载链接不能代替这些义务。

libiconv 的 LGPL 条款还涉及库源码、修改以及用户替换或重新链接库的权利。Zstandard 上游提供双许可，Termux 打包脚本另标 GPL-2.0，分发前应按实际采用的许可及构建内容核对。也请核对编译进 Codex、V8、Git 与 ripgrep 的间接依赖。此清单仅覆盖已识别的组件，未穷尽全部静态依赖。

[可下载组件、校验和及来源](inventory.json) · [本地文件摘要](SHA256SUMS.txt)

## Android 日志适配器的修改

[inventory.json](inventory.json) 中 OkHttp 4.12.0 的 upstreamSha256 对应 Maven 原包，sha256 保留旧版修改产物的摘要。源码测试使用原包。完整 APK 构建在临时副本中将 AndroidLog.class 替换为 [AndroidLog.java](../tools/no-log/AndroidLog.java) 的编译产物，关闭 Android 日志桥接，保留网络和 TLS 实现。[历史复建工具](../tools/no-log/prepare.py) 可对原包和指定的新输出路径单独执行此替换。许可见 [Apache-2.0](licenses/Apache-2.0.txt)。

## 1.4.0 离线 Python 测试工具

内置 pytest 9.0.2、iniconfig 2.3.1、packaging 26.4、pluggy 1.7.0 和 Pygments 2.21.1。输入均为通用纯 Python wheel。包名与 SHA-256 在 [pytest-140.json](pytest-140.json)。用 `python3 tools/pytest-140.py <wheel目录>` 按摘要验证后生成资源，保留各发行包的 dist-info、版权及 licenses 目录。复建工具写入 work/pytest.zip。完整构建从已核验的原版 APK 恢复相同的资源到运行库目录，复建结果须与运行库规定摘要完全一致。
