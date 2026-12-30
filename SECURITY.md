# 安全使用与问题报告

PocketCode 可以读取项目、执行命令和发起网络请求。请先在可恢复的副本中审阅陌生项目、规则、安装脚本和网页预览。模型和命令的访问范围受应用本身的系统权限影响。界面审批不能提供独立操作系统沙箱的隔离保证。

- 默认使用私有项目，按需授权。开启「完全访问」、信任项目或可选 Root 转接前，先检查命令及相关目录。
- 将密钥库、口令、登录配置与真实对话留在仓库和构建日志之外。不要在公开 Issue、PR、截图或复现工程里粘贴这些内容。
- 如有凭据泄露，先在对应服务商处撤销并更换，再清理相关记录。重要项目须有独立备份。

## 私下报告

请优先通过仓库 **Security → Report a vulnerability** 私下报告。若该按钮不可用，请只在普通 Issue 中请求维护者提供私下联系渠道，等待回复后再发送细节。无需提供真实密钥、私人项目或完整日志。

报告可说明受影响的版本、Android 版本、影响范围和最小脱敏复现条件。目前没有承诺修复期限或长期支持版本。

## Reporting in English

Use GitHub's private vulnerability reporting option under Security when available. Otherwise open an issue asking for a private contact channel without posting sensitive details. Include the version, impact and a sanitized reproduction privately. Never share live credentials or private project files.
