package dev.spike.codex;

/** Access decisions are checked again at commit, including after a system picker. */
enum Operation {
    BROWSE,
    DIFF,
    HISTORY,
    SETTINGS,
    DIAGNOSTICS,
    EXPORT,
    DRAFT,
    NEXT,
    FOLLOW,
    SESSION("此操作需要重新绑定引擎，任务完成后可分叉或交接"),
    ENGINE("引擎正在使用当前连接和权限，停止任务后才能切换"),
    STORAGE("任务正在使用当前工作区，结束后再切换或迁移目录"),
    WRITE("当前项目正在使用中，为避免覆盖文件，结束后再写入"),
    REVERT("回滚会覆盖本轮改动，请先停止并核对差异"),
    DELETE("当前对话正在运行，请先停止再删除"),
    RUNTIME("工具链正在使用中，结束后再安装或替换组件"),
    PROBE("完整自检会独占引擎，运行中可以使用本组检测"),
    TURN("当前会话正在处理请求，可使用引导或排队");
    final String reason;

    Operation() {
        this("");
    }

    Operation(String s) {
        reason = s;
    }

    String blocked(RunRegistry<?> runs,String session,String path,boolean plan,boolean busy) {
        if(reason.isEmpty())return "";
        if(this==RUNTIME)return busy || runs.occupied()?reason:"";
        if(this==DELETE)return runs.get(session)!=null?reason:"";
        if(busy)return reason;
        if(this==TURN)return runs.reason(session,path,plan,true,false);
        if(this==WRITE || this==REVERT || this==STORAGE || this==PROBE)
            return runs.conflict(path,false)?reason:"";
        return "";
    }

    // Compatibility for callers that have already resolved the resource owner.
    boolean allowed(boolean busy, boolean current) {
        return !busy || reason.isEmpty() || this == DELETE && !current;
    }
}
