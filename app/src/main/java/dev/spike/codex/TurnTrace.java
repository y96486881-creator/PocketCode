package dev.spike.codex;

import java.util.*;
import org.json.*;

/** Only confirmed final answers (or a successful turn with an unphased answer) collapse steps. */
final class TurnTrace {
    final String id;
    final Set<String> steps=new LinkedHashSet<>(),files=new LinkedHashSet<>();
    private long start=System.nanoTime(),elapsed=-1;
    private int savedSteps;
    long elapsedMs() { return elapsed; }
    int count() { return Math.max(savedSteps, steps.size()); }
    boolean answered,closed,failed;
    int exit;
    TurnTrace(String id){this.id=id;}
    void step(String key,int code,JSONArray changes){
        steps.add(key);if(code!=0)exit=code;
        for(int i=0;i<changes.length();i++)add(J.s(changes.optJSONObject(i),"path"));
    }
    void add(String path){if(!path.isEmpty())files.add(J.clean(path));}
    void mergeFiles(java.io.File projects,String name,Set<String> changed){
        java.io.File root=new java.io.File(projects,name);
        Set<String> all=new LinkedHashSet<>(files);files.clear();all.addAll(changed);
        for(String path:all)add(WorkspaceFiles.relative(root,path));
    }
    void answer(String phase){if("commentary".equals(phase))return;answered=true;if("final_answer".equals(phase))finish(true,-1);}
    void finish(boolean ok,long duration){
        if(duration>=0)elapsed=duration;else if(elapsed<0)elapsed=(System.nanoTime()-start)/1000000;
        closed=true;failed|=!ok;
    }
    boolean folded(){return closed&&answered;}
    static String failureLabel(Integer code) {
        return code==null?"失败 · ":"失败 · 退出 "+code+" · ";
    }
    boolean warning(){return failed||exit!=0;}
    String caption(boolean open) {
        String label = !closed ? "执行中 " : warning() ? "有异常 " : "已完成 ";
        String details = files.isEmpty() ? "" : " · 修改 " + files.size() + " 文件";
        if (exit != 0) details += " · 退出 " + exit;
        if (elapsed >= 0) details += " · " + Usage.duration(elapsed);
        return label + count() + " 步" + details + (open ? "  ▾" : "  ▸");
    }
    String summary(){
        String flag=exit!=0?"⚠ 退出 "+exit+" · ":failed?"⚠ 异常 · ":"";
        String time=elapsed<0?"执行中":elapsed<1000?elapsed+" ms":String.format(Locale.ROOT,"%.1f s",elapsed/1000d);
        return flag+count()+" 步 · "+files.size()+" 文件 · "+time;
    }
    JSONObject json(){return J.obj("id",id,"files",new JSONArray(files),"exit",exit,"steps",count(),"elapsed",elapsed,"closed",closed,"failed",failed,"answered",answered);}
    static TurnTrace read(JSONObject o){
        TurnTrace t=new TurnTrace(J.s(o,"id"));JSONArray a=J.array(o,"files");for(int i=0;i<a.length();i++)t.add(a.optString(i));
        t.savedSteps=o.optInt("steps");t.exit=o.optInt("exit");t.elapsed=o.optLong("elapsed",-1);t.failed=o.optBoolean("failed");t.closed=o.optBoolean("closed");t.answered=o.optBoolean("answered");return t;
    }
}
