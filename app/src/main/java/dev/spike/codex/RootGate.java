package dev.spike.codex;

/** The same permission decision drives the shim environment, badge and recovery action. */
final class RootGate {
    enum Step {
        ENABLE,
        SESSION,
        KERNEL,
        READY
    }

    final boolean on, full;
    final int nnp;
    final Step step;

    RootGate(boolean on, String scope, int nnp) {
        this.on = on;
        this.full = Profile.SANDBOX[2].equals(scope);
        this.nnp = nnp;
        step = !on ? Step.ENABLE : !full ? Step.SESSION : nnp != 0 ? Step.KERNEL : Step.READY;
    }

    static RootGate current(SessionRunner engine) {
        return new RootGate(
                engine.allowTermuxSu(),
                engine.profile == null ? "" : engine.profile.scope,
                ToolchainProbe.noNewPrivs());
    }

    String detail() {
        return "① 应用开关　"
                + (on ? "已开启" : "已关闭")
                + "\n② 当前会话　"
                + (full ? "完全访问" : "未选完全访问")
                + "\n③ NoNewPrivs　"
                + (nnp == 0 ? "0 · 允许" : nnp == 1 ? "1 · 内核限制" : "未知 · 安全停用");
    }

    String reason() {
        switch (step) {
            case ENABLE:
                return "① 转接已关。需要外部工具时，确认风险后开启。";
            case SESSION:
                return "② 当前会话需要完全访问。仅对可信项目调整会话权限。";
            case KERNEL:
                return "③ 内核未允许提权。应用不能修改 NoNewPrivs，请使用免 Root 工具链。";
            default:
                return "三项条件已满足。实际调用仍需 Termux 和系统授权。";
        }
    }

    String action() {
        switch (step) {
            case ENABLE:
                return "开启转接";
            case SESSION:
                return "调整会话权限";
            case KERNEL:
                return "使用免 Root 工具链";
            default:
                return "查看外部工具";
        }
    }
}
