package dev.spike.codex;

import java.nio.file.*;
import java.util.*;
import org.json.*;

/** Pure JVM checks plus the actual Python display-0 policy on synthetic inventories. */
public final class Smoke164 {
    private static final Set<String> names = new LinkedHashSet<>();
    private static void check(boolean passed, String name) {
        if (!passed || !names.add(name)) throw new AssertionError(name);
    }

    static void usage() throws Exception {
        long[] counts = {-1,0,999,1000,12400,380000,999999,1000000,14192600,999999999,1000000000,14200000000L};
        String[] expected = {"—","0","999","1k","12.4k","380k","999.9k","1M","14.2M","999.9M","1B","14.2B"};
        for (int i=0;i<counts.length;i++) check(Usage.tok(counts[i]).equals(expected[i]),"count "+counts[i]);
        SessionState s = new SessionState();
        Usage.setTurn(s, Usage.counts(12400,12152,1800,400));
        Usage.setTotal(s, Usage.counts(14190800,12000000,1800,400));
        Usage.setLast(s, Usage.counts(178600,90000,150,40));
        s.contextWindow=380000;
        s.recentStats=J.obj("ttftMs",1400,"tps",61.8);
        int pct=Usage.context(s,null);
        String[] parts={"上下文 47%","入 12.4k","出 1.8k","共 14.2M","缓存 98%","首字 1.4s","62 t/s"};
        int defaults=Usage.selection("");
        check(defaults==81 && Usage.selection("128")==81 && Usage.selection("-1")==81,"default and corrupt settings");
        check(Usage.badge(s,pct,s.recentStats,defaults).equals("上下文 47% · 缓存 98% · 62 t/s"),"default trio");
        for (int i=0;i<parts.length;i++) check(Usage.badge(s,pct,s.recentStats,1<<i).equals(parts[i]),"metric "+i);
        Path settings = Files.createTempFile("metrics", ".json");
        try {
            for (int mask=0;mask<128;mask++) {
                Files.writeString(settings,J.obj(Usage.PREF,Integer.toString(mask)).toString());
                int restored=Usage.selection(new JSONObject(Files.readString(settings)).getString(Usage.PREF));
                StringJoiner expectedBadge = new StringJoiner(" · ");
                for(int i=0;i<parts.length;i++)if ((mask & (1<<i))!=0) expectedBadge.add(parts[i]);
                String actual = Usage.badge(s,pct,s.recentStats,restored);
                if (mask!=restored || actual.contains("\n") ||
                        !actual.equals(mask==0?"用量":expectedBadge.toString())) throw new AssertionError("mask "+mask);
            }
        } finally { Files.deleteIfExists(settings); }
        check(Usage.badge(s,pct,s.recentStats,Usage.selection("0")).equals("用量"),"all 128 persisted masks and zero fallback");
        String panel=Usage.panel(s,null,null);
        check(panel.contains("380k") && panel.contains("14.2M") && !panel.contains("14192.6k"),"compact detail panel");
        s.inputTokens=285000;
        check(Usage.context(s,null)==75,"75 percent threshold");
        s.approxContext=true;
        check(Usage.context(s,null)==-1,"approximation has no false warning");
        PerfTelemetry.Turn live=new PerfTelemetry.Turn(1000000000L,true,false);
        live.first=2400000000L;
        live.output=620;
        check(Usage.badge(s,-1,live.task(11000000000L),96).equals("首字 1.4s · 62 t/s"),"live rate and first delta");
        live.finalOnly=true;
        check(Usage.badge(s,-1,live.task(11000000000L),32).equals("首字 —"),"whole reply is not TTFT");
    }

    static void event(SessionState s, String status, JSONObject item) {
        s.event("item/"+status,J.obj("threadId","t","turnId","r","item",item));
    }
    static void command(SessionState s, String id, String cmd) {
        event(s,"completed",J.obj("type","commandExecution","command",cmd,"exitCode",0,"id",id,"durationMs",300));
    }
    static void trace() {
        SessionState s=new SessionState();
        s.clear("t"); s.start("r");
        TimelineWindow w=new TimelineWindow(true);
        for(int n=0;n<4;n++) command(s,"read"+n,"/bin/sh -lc 'cat file"+n+"'");
        command(s,"one","ls a"); command(s,"two","rg --files b");
        command(s,"three","rg hello a"); command(s,"four","grep hello b");
        w.sync(s,true);
        check(w.count()==4,"three adjacent read groups");
        String first=w.key(1);
        check(w.batch(first).title(false).equals("查看 4 个文件 · 1.2s  ▸"),"file count and elapsed");
        check(w.batch(w.key(2)).kind==ActivityBatch.Kind.LIST,"list group");
        check(w.batch(w.key(3)).kind==ActivityBatch.Kind.SEARCH,"search group");
        w.toggleBatch(first);w.sync(s,false);
        check(w.position("read0")==2 && w.position("read3")==5,"raw reads available");
        event(s,"completed",J.obj("id","note","type","agentMessage","phase","commentary","text","进度"));
        command(s,"single","rg another file");
        command(s,"write","cat notes > changed");
        w.sync(s,false);
        check(w.position("note")>0 && w.position(w.header("single"))==w.position("note")+1 && w.position("single")==w.position("note")+2,"prose splits runs");
        check(w.position("write")>0 && s.rows.get("write").kind==ActivityBatch.Kind.NONE,"redirect is not a read");
        JSONObject job=J.obj("type","commandExecution","id","cmd","command","make test");
        event(s,"started",job);
        w.sync(s,false);
        check(w.autoExpanded("cmd") && w.detail("cmd") && s.actionTitle().equals("执行命令"),"active step opens");
        w.toggleDetail("cmd"); w.sync(s,false);
        check(!w.detail("cmd"),"user can hide active output");
        w.toggleDetail("cmd");
        w.toggle("r"); w.sync(s,false);
        check(w.expanded("r") && w.detail("cmd"),"current group opens");
        event(s,"completed",J.put(job,"exitCode",0));
        event(s,"completed",J.obj("id","patch","type","fileChange","changes",J.arr(J.obj("path","a"),J.obj("path","a"),J.obj("path","b"))));
        event(s,"completed",J.obj("id","answer","type","agentMessage","phase","final_answer","text","完成"));
        s.event("turn/completed",J.obj("threadId","t","turn",J.obj("id","r","status","completed","durationMs",42000)));
        w.sync(s,false);
        check(!w.expanded("r") && w.count()==4 && w.position("cmd")<0,"terminal auto-folds even after manual expand");
        check(w.key(1).equals("note") && w.group(w.key(2))!=null && w.key(3).equals("answer"),"progress and final answer remain");
        check(w.group(w.key(0)).caption(false).equals("已完成 12 步 · 修改 2 文件 · 42s  ▸"),"distinct steps files and duration");
        w.toggle("r");w.sync(s,false);
        w.toggleGroup(w.header("cmd"));w.sync(s,false);
        check(w.position("cmd")>=0 && w.position("patch")>=0 && w.position("read1")<0,"reopen with compact nested groups");
        SessionState saved=new SessionState();
        PhoneEvents.restore(saved,PhoneEvents.save(s,"l","scope","p","title",false));
        w.sync(saved,true);
        check(w.count()==4 && w.position("read1")<0,"history initially folded");
        w.toggle("r");w.sync(saved,false);
        check(w.batch(w.key(1)).title(false).contains("1.2s"),"history restores read kinds and duration");
        s.start("next");
        check(s.planProgress().contains("尚未提供计划"),"no stale plan after turn switch");
    }

    public static void main(String[] args) throws Exception {
        usage();
        trace();
        Process process=new ProcessBuilder("python3","-B","tools/offscreen/test_display_guard.py")
                .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        String output=new String(process.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
        if(process.waitFor()!=0) throw new AssertionError("display policy");
        JSONArray display=new JSONArray(output);
        for(int i=0;i<display.length();i++)check(true,display.getString(i));
        System.out.println(J.obj("checks",names.size(),"names",new JSONArray(names),"providerTraffic",false));
    }
}
