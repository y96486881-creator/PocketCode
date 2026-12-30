# 数据与权限

适用范围为 PocketCode 0.1.0 源码。自行编译的变体、第三方服务和依赖可能有不同的数据处理行为。

## 什么会离开设备

- 模型功能由本机引擎连接你选择的服务商。请求可能包含指令、对话上下文、文件片段、图片、代码差异、工具执行结果和错误信息。连接诊断或拉取模型列表也可能发送网络请求。提供方决定其日志、保留期限和计费规则。
- 主动引用终端结果、启用自动引用或附加日志前请检查内容。即使密钥未写进项目，命令输出和配置文件仍可能带有敏感信息。
- 安装依赖、联网获取 SDK、访问 Git 远端或启用外部工具时，相关站点会收到请求。包名、版本、仓库地址等可能包含项目信息。私有工作区不会阻止网络访问。

## 本机数据

保存的服务商密钥通过 Android Keystore 保护，也可以仅在当前运行期间使用。对话、草稿、附件、引擎状态、私有项目、检查点和工具缓存可能存于应用私有区域。大命令的辅助日志缓存合计上限为 128 MiB，清理时会处理已关闭且超过七天的日志。该规则不适用于所有对话和备份。

可在应用的占用管理中清理工具缓存。备份要保留的数据后，系统的清除应用数据或卸载会移除应用私有数据。共享目录、已导出文件和外部服务商的数据需要分别处理。停用服务商时请在对应平台撤销不再使用的密钥。

## Android 权限

| 能力 | 用途和可选项 |
| --- | --- |
| 网络与网络状态 | 服务商、联网工具、网络变化和下载 |
| 前台服务、通知和唤醒锁 | 长任务、进度、审批和停止入口。通知可能显示在锁屏上 |
| 所有文件访问或旧版存储权限 | 显式使用共享项目时可能需要。优先使用应用私有目录 |
| 请求安装应用 | 用户选择可信 APK 时调用系统安装器。普通编辑无需开启 |
| Root 转接 | 可选且默认关闭。它会扩大命令的影响范围，常用流程无需开启 |

可在 Android 系统设置中检查或撤销授权。见 [AndroidManifest.xml](app/src/main/AndroidManifest.xml) 和[安全说明](SECURITY.md)。

## English summary

Your selected provider can receive prompts, conversation context, code, attachments and tool output. Downloads and Git operations contact their respective services. Saved provider credentials use Android Keystore. Chats, drafts, snapshots and logs may persist on the device. Back up private projects before clearing app data. Shared files, exports and provider records must be managed separately. Review optional storage, installation and root access carefully.
