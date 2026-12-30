# PocketCode

[English](README.en.md) · [使用指南](docs/GUIDE.md) · [编译与测试](docs/BUILD.md) · [隐私与权限](PRIVACY.md) · [参与开发](CONTRIBUTING.md)

![PocketCode 在 Android 上编写、测试和审阅代码的示意图](docs/pocketcode.svg)

PocketCode 是一个面向 Android 手机的中文编程工作台。你可以用自己的模型服务商，让本机 Codex 阅读项目、修改代码、运行测试，再逐项检查差异。常用开发流程无需 Root。

**开源版 0.1.0（41）** · Android 8.0 起 · arm64-v8a · 目标 API 36 · 自有代码采用 [Apache-2.0](LICENSE)

> 这里发布的是源码。克隆后可编译应用 Java 代码和资源，运行离线测试。仓库没有安装包、预编译运行库或离线 SDK。构建完整 APK 仍需已有的原版 1.7.3 ARM64 APK，详见[构建条件](docs/BUILD.md)。上图是功能示意。

## 能做什么

- **先看方案，再改代码。** 在 Plan 和 Act 间切换，按项目设置权限，处理命令和文件审批。两条任务可以并行，共享项目的写入受限制。
- **看清改动。** 查看 Git 差异、未跟踪文件和检查点，回溯前检查冲突。通过私有工作区或显式授权的共享目录管理项目。
- **在手机上验证。** 完整版可使用 Git、Python、Node.js 和 Bash，预览网页、图片和构建结果。可选 SDK 36 支持原生 Android 模板。
- **从回复打开文件。** 最终回复以 Markdown 显示。点击段落下方的文件卡片，可以预览或导出项目中的报告、表格和压缩包。
- **接续长任务。** 跟踪模型用量、请求预算和工具执行过程，暂停队列、核对提交状态或交接到新会话。

## 从源码开始

准备 Linux、Bash、Git、curl、Python 3.11+、JDK 17、Android SDK Platform 36 和 Build Tools 36.0.0。设置 `JAVA_HOME`、`ANDROID_HOME`，让 JDK 命令位于 PATH。在仓库根目录执行以下命令。

```bash
python3 -B tools/dependencies.py --fetch
bash tools/check-source.sh
```

第一步从 Maven Central 下载并校验 7 个 JAR。第二步编译资源和应用代码，运行 JVM 回归、主题对比度与控件测试。无需模型密钥、正式 APK 或连接手机。已有匹配依赖时可以离线执行第二步。

只想检查源码包时，安装 Python 3.11+ 即可。

```bash
python3 -B -m unittest discover -s tests -p test_release.py
python3 -B tools/package-source.py
```

输出为 `out/PocketCode-0.1.0-GitHub.zip` 和对应的 SHA-256 文件。源码包与 APK 的用途不同，不能直接安装源码 ZIP。

## 使用前请了解

模型请求会将任务、所选文件、图片及相关工具结果等上下文发送给你配置的服务商，可能产生费用。先用无敏感信息的小项目体验，检查命令，再批准执行。命令与应用共享 Android 允许访问的范围。请阅读[安全说明](SECURITY.md)和[数据处理说明](PRIVACY.md)。

## 项目导航

| 目录 | 内容 |
| --- | --- |
| [应用源码](app/src/main/java/dev/spike/codex/) | MainActivity、SessionRunner、NativeRpc、项目和会话管理 |
| [界面资源](app/src/main/res/) · [主题](THEMES.md) | 原生 Android 控件、图标和主题扩展 |
| [native](native/) | 本机启动器和命令适配代码 |
| [tests](tests/) · [tools](tools/) | 回归测试、构建、校验与打包 |
| [第三方清单](third-party/README.md) | 来源、版本、修改说明及许可 |

欢迎提交复现步骤、文档和测试改进，见[贡献指南](CONTRIBUTING.md)。PocketCode 为独立项目，未获 OpenAI 或 Termux 官方背书。第三方材料保留各自许可，详见 [NOTICE](NOTICE)。
