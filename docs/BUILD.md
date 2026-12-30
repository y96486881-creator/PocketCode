# 构建与验证

| 想完成的任务 | 需要的输入 |
| --- | --- |
| 核验第三方摘要、打包源码 | Python 3.11+ |
| 编译应用和资源、运行 JVM 与控件测试 | Linux、Bash、Git、curl、Python 3.11+、JDK 17、Android Platform 36、Build Tools 36.0.0、7 个已锁定的 JAR |
| 构建可供后续签名的完整 ARM64 APK | 上述工具和原版 PocketCode 1.7.3 ARM64 APK |
| 真机原生引擎与离屏测试 | 单独准备的 ARM64 运行环境、测试输入及已授权的测试设备 |

## 开发检查

将 JDK 17 的 bin 目录放到 PATH。设置 JAVA_HOME、ANDROID_HOME，确认 Android SDK 中已经安装 platforms;android-36 和 build-tools;36.0.0。在仓库根目录使用 Bash 执行。

```bash
export BUILD_TOOLS="$ANDROID_HOME/build-tools/36.0.0"
export ANDROID_JAR="$ANDROID_HOME/platforms/android-36/android.jar"
python3 -B tools/dependencies.py --fetch
bash tools/check-source.sh
```

[依赖脚本](../tools/dependencies.py) 只下载缺失的 Maven Central 原包，核验 [SHA-256](../libs/SHA256SUMS)。若已有文件摘要不符，脚本停止，保留该文件供核对。离线环境可在可信的联网机器完成下载，将 7 个 JAR 复制到 libs 目录，再运行 `python3 -B tools/dependencies.py`。旧版修改过的 OkHttp 不匹配新仓库的原包摘要。构建 APK 时仍会在临时副本上编译并替换日志适配器。

[检查入口](../tools/check-source.sh) 调用 aapt2、javac，执行 TOML、界面结构、主题、用量、任务恢复和控件检查。临时测试目录应允许创建 Git 仓库。本版在无 ARM64 输入时 SmokeSafety172 覆盖 75 项。原生预算交接的 3 项额外检查需要真实引擎。主机测试不安装应用，不请求外部模型。

检查入口还会比对 Android 清单与应用代码中的版本号，确认六组 JVM 测试和控件测试分别达到已有的覆盖数量、检查名称唯一且未访问外部模型。[回复与文件卡片测试](../tests/SmokeReplies173.java) 覆盖流式结束、迟到的增量和项目文件路径边界。控件测试检查头像位置、列表刷新和视图复用，不渲染真机界面。修改版本时同步更新中英文 README、本文中的文件名和 CHANGELOG。下方的打包测试会核对这些内容。

## 仅打包源码

```bash
python3 -B -m unittest discover -s tests -p test_release.py
python3 -B tools/scan-release.py .
python3 -B tools/package-source.py
```

结果位于 `out/PocketCode-0.1.0-GitHub.zip` 和同名的 `.sha256` 文件。通过白名单检查、第三方清单复核、ZIP CRC、逐文件比对和规则扫描后生成。根目录的 work、out、本地 Git 数据以及已校验的依赖 JAR 不进入 ZIP。检查失败时请先查看问题文件，核实来源后再调整白名单或发布清单。规则扫描不能替代人工审阅。

## 可选的完整 APK 构建

仓库未收录 181 个原生程序及库、运行时脚本、证书包和 pytest 资源。其清单和底层校验逻辑可在 [runtime.json](../app/src/main/assets/runtime.json) 和 [verify-runtime.py](../tools/verify-runtime.py) 查看。只有已合法持有以下原版输入时才能按此流程继续。没有它时，前两节仍可独立使用。

| 原版输入 | SHA-256 |
| --- | --- |
| PocketCode-1.7.3-arm64.apk | `0338e158c1acb41873d275de33aa928dd50484a5a88d5290b1791711019857b1` |

把原版文件放在仓库上一级。完成开发检查的环境配置后，在同一个 Bash 会话执行以下命令。首次提取时 work/runtime 必须尚不存在。已成功提取时可直接复用该目录。

```bash
export RUNTIME="$PWD/work/runtime"
python3 -B tools/runtime-from-apk.py ../PocketCode-1.7.3-arm64.apk "$RUNTIME"
(
  unset KEYSTORE KEY_ALIAS KEY_PASS KEY_PASS_FILE
  export DEXER=d8
  export OUT_APK="$PWD/work/PocketCode-0.1.0-arm64-unsigned.apk"
  bash tools/build-apk-linux.sh
  python3 -B tools/verify-apk.py "$OUT_APK" --unsigned
)
```

提取脚本比对原包与资源摘要、运行库清单、ELF 架构和依赖关系。未签名 APK 不能直接安装，也不能覆盖正式应用。请勿为测试卸载存有私有项目的应用。正式签名校验保留原证书指纹，任何密钥库和口令都应留在仓库之外。PR 工作流不会签名或发布 APK。

## 可选的扩展主机回归

完成开发检查后，可在支持本机回环连接的环境运行更多测试。使用带有 `jdk.httpserver` 模块的完整 JDK 17。若使用裁剪版 JDK，可通过 `HTTP_SERVER_JAR` 指定可信、同版的模块 JAR。日常检查和扩展回归都显式启用 JVM 混合执行模式，避免部分 Android 启动器默认使用纯解释模式影响计时测试。回环测试用临时证书模拟服务，须将 `TMPDIR` 指向私有目录。

```bash
(
  unset CACHE_RUNTIME PC_APK
  bash tools/run-110-smoke.sh "$PWD" "$PWD/work/host-checks"
)
```

该命令不需要原版 APK。已有本地构建时，可在子进程内的 `unset` 之后设置 `export PC_APK="$PWD/work/PocketCode-0.1.0-arm64-unsigned.apk"`，额外验证原生库数量、压缩方式和 ELF 对齐。此处的三项包结构检查不验证签名。

## 验证边界

- [完整回归脚本](../tools/run-110-smoke.sh) 运行正式回归时，PC_APK 指向正式 APK。包含原生组时还需 CACHE_RUNTIME、PC_SDK_ZIP、PC_DEMO 等匹配的本地测试输入。它与日常 CI 覆盖面不同。
- 原生启动器源码位于 [native](../native/)。单独重编需 ARM64 交叉编译工具，且结果可能与现有摘要不同。仓库还没有从所有上游源码独立重建整个运行库的流程。
- 若计划分发 APK 或 SDK，请先核对[第三方再分发说明](../third-party/README.md#复制和再分发)。需要根据实际组件准备相应授权、对应源码、补丁、构建脚本与必要声明。
