# 参与开发

欢迎提交可复现的问题、文档改进、界面优化和回归测试。涉及功能行为的变更，请在 PR 中说明对项目文件、模型请求和旧版用户的影响。

1. 从独立分支开始，按[构建文档](docs/BUILD.md)准备环境。
2. 在 tests 中加入可在本机复现的测试。优先使用合成输入，不依赖个人服务商、正式签名材料或真实项目。
3. 运行下面的检查，注明未覆盖的设备、系统版本和可选功能。
4. 新增第三方依赖时记录来源、版本、许可和摘要。维护第三方清单时先核实变化，再更新摘要，避免覆盖无关文件。

```bash
python3 -B tools/dependencies.py --fetch
bash tools/check-source.sh
python3 -B -m unittest discover -s tests -p test_release.py
python3 -B tools/package-source.py
```

应用使用 Android 原生控件，最低 API 26，目标 API 36。请保留用户显式审批、待确认消息保护和私有工作区边界。提交前检查 `git status` 和 `git diff --cached`，确认没有下载依赖、APK、密钥、日志、截图中的个人信息或测试设备记录。

自有贡献按本仓库的 [Apache-2.0](LICENSE) 许可提供。引入第三方代码时保留原有版权与许可声明。涉及隐私或安全的问题请按 [SECURITY.md](SECURITY.md) 报告。

## English

Use a focused branch and include a regression test where possible. Run the checks above and describe anything you could not verify. Use synthetic fixtures, keep secrets and generated binaries out of Git, and document dependency origins, licenses and checksums. Submit original contributions under Apache-2.0 and preserve third-party notices.
