package dev.spike.codex;

import java.io.*;
import java.nio.file.*;
import java.util.*;

final class TurnTools {
    static boolean local(String message) {return message.trim().startsWith("!");}

    static String terminal(SessionState state) {
        String result="";
        for (SessionState.Row r:state.rows.values())
            if ("本机".equals(r.type)) result=r.value;
        return result;
    }

    static boolean remind(SessionState state,int percent) {
        return !state.approxContext && state.contextWindow>0 && state.inputTokens>0
                && state.inputTokens*100>=state.contextWindow*percent;
    }

    static String plan(org.json.JSONArray actions) {
        StringBuilder plan = new StringBuilder();
        for (int i = 0; i < actions.length(); i++) {
            org.json.JSONObject a = actions.optJSONObject(i);
            String st = J.s(a, "status");
            plan.append(
                            "completed".equals(st)
                                    ? "✓  "
                                    : "inProgress".equals(st) ? "●  " : "○  ")
                    .append(J.clean(J.s(a, "step")))
                    .append('\n');
        }
        return plan.toString();
    }

    static String handoff(SessionState state,String project) {
        String goal="", latest="", outcome="", plan="";
        for (SessionState.Row r:state.rows.values()) {
            if ("你".equals(r.type)) {
                latest=r.value;
                if (goal.isEmpty()) goal=latest;
            } else if ("回复".equals(r.type) && !r.blankReply() && !r.processNote) outcome=r.value;
            else if ("计划".equals(r.type)) plan=r.value;
        }
        Set<String> files=new LinkedHashSet<>();
        for (TurnTrace t:state.traces.values()) files.addAll(t.files);
        return "## 项目与目标\n"+project+"\n"+goal+"\n\n## 最近要求\n"+latest+
                "\n\n## 当前进展（最近回复）\n"+outcome+"\n\n## 涉及文件\n"+
                String.join("\n",files)+"\n\n## 待办与验证\n"+
                (plan.isEmpty()?"请先核对工作区和测试结果，再继续。":plan);
    }

    static String memory(File home,File root,ProjectRules rules,String rollout) throws IOException {
        StringBuilder b=new StringBuilder("原生指令来源 · 仅列路径，不展示配置内容\n");
        for (File dir:Arrays.asList(home,root)) {
            for (String name:Arrays.asList("AGENTS.override.md","AGENTS.md")) {
                File f=new File(dir,name);
                if (f.length()==0 || !Files.isRegularFile(f.toPath(),LinkOption.NOFOLLOW_LINKS)) continue;
                String tag=dir.equals(home)?"会话目录":"项目";
                String evidence=rollout.contains(f.getPath()) ||
                        dir.equals(root) && rollout.contains("AGENTS.md instructions for "+root)
                        ? " · 原生记录已确认":" · 当前候选，加载未确认";
                b.append(tag).append("/").append(name).append(evidence).append('\n');
                break;
            }
            File folder=new File(dir,"rules");
            File[] list=folder.equals(folder.getCanonicalFile())?folder.listFiles():null;
            if (list!=null) for (File f:list)
                if (f.getName().endsWith(".rules") && Files.isRegularFile(f.toPath(),LinkOption.NOFOLLOW_LINKS))
                    b.append(dir.equals(home)?"会话目录":"项目").append("/rules/").append(f.getName())
                        .append(" · ").append(rollout.contains(f.getPath())?"记录已确认":"加载未确认").append('\n');
        }
        if (new File(home,"config.toml").isFile()) b.append("会话目录/config.toml · 引擎配置\n");
        return b.append("\n宿主当前规则 · ").append(rules.plan?"Plan":"Act")
                .append("\n永久允许\n").append(rules.allow).append("\n禁止命令\n").append(rules.deny)
                .append("\n禁止修改\n").append(rules.paths).toString();
    }

    static String evidence(File home,String thread) throws IOException {
        if (!Profile.validId(thread)) return "";
        File file=NativeUsage.find(new File(home,"sessions"),thread,0,new int[]{10000});
        if (file==null || !file.equals(file.getCanonicalFile())) return "";
        try (InputStream in=Files.newInputStream(file.toPath(),LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes=new byte[512*1024];
            int n=0,k;
            while (n<bytes.length && (k=in.read(bytes,n,bytes.length-n))>0) n+=k;
            return new String(bytes,0,n,java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    private TurnTools() {}
}
