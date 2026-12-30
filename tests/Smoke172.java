package dev.spike.codex;

import java.util.*;
import org.json.*;

/** Presentation rules on real state, including folded history and paged batches. */
public final class Smoke172 {
    private static final Set<String> names=new LinkedHashSet<>();
    private static void check(boolean ok, String name) {
        if (!ok || !names.add(name)) throw new AssertionError(name);
    }

    private static void palettes() {
        int[][] expected={
            {0xff28508c,0xffedf2f9,0xff82b1f2,0xff222b3a},
            {0xff1e665e,0xffeaf4f2,0xff6ec8bc,0xff1f302e},
            {0xff5f468f,0xfff1eef8,0xffb8a2e8,0xff2a2438},
            {0xffb53d24,0xfffbefeb,0xfff0937b,0xff362420}
        };
        String[] labels={"藏青墨","松烟青黛","暮色紫藤","朱砂红陶"};
        Set<String> ids=new HashSet<>();
        for (ThemeTokens.Palette p:ThemeTokens.Palette.values()) {
            int i=p.ordinal();
            check(ids.add(p.id) && labels[i].equals(p.label),p.id+" label and key");
            for (boolean dark:new boolean[]{false,true}) {
                ThemeTokens t=ThemeTokens.resolve(dark,"system","",p.id);
                String key=p.id+(dark?" dark":" light");
                int at=dark?2:0;
                check(t.ACCENT==expected[i][at] && t.ACCENTBG==expected[i][at+1], key+" swatches");
                check(t.dark==dark && t.BG==(dark?0xff1b1917:0xfff7f5f0)
                        && t==ThemeTokens.resolve(!dark,dark?"dark":"light","",p.id),key+" mode");
                double minimum=21;
                for(int fg:new int[]{t.TEXT,t.MUTED,t.ACCENT,t.RED,t.AMBER,t.BLUE})
                    for(int bg:new int[]{t.BG,t.CARD,t.FIELD,t.ACCENTBG,t.BLUEBG})
                        minimum=Math.min(minimum,ThemeTokens.contrast(t.ink(fg),bg));
                check(minimum==t.minContrast() && minimum>=5.0,key+" 30 pairs");
            }
        }
        check(ids.size()==4,"exact palette count");
        for(String invalid:new String[]{null,"","legacy","PINE"," clay "})
            check(ThemeTokens.resolve(false,"light","",invalid)==ThemeTokens.LIGHT
                    && ThemeTokens.resolve(true,"system","",invalid)==ThemeTokens.DARK,"fallback "+invalid);
        check(ThemeTokens.resolve(true,"custom","{\"base\":\"light\",\"accent\":\"#135043\"}","iris").ACCENT
                ==0xff135043,"JSON takes precedence");
        check(ThemeTokens.resolve(false,"custom","{}","clay")==ThemeTokens.Palette.CLAY.tokens(false),
                "bad JSON preserves palette");
    }

    private static void item(SessionState s,JSONObject row){
        s.event("item/completed",J.obj("threadId","thread","turnId","turn","item",row));
    }
    private static void report(SessionState s,String key,String phase){
        item(s,J.obj("id",key,"type","agentMessage","phase",phase,"text",key));
    }

    private static void chat() throws Exception {
        SessionState s=new SessionState();
        s.clear("thread");
        s.rows.put("user",new SessionState.Row("你","run checks"));
        s.start("turn");
        TimelineWindow w=new TimelineWindow(true);
        for (int n=0;n<3;n++) {
            report(s,"msg"+n,"commentary");
            for (int i=0;i<40;i++) item(s,J.obj("id","c"+n+"-"+i,"type","commandExecution",
                    "command",n==0?"cat source"+i:"make target"+i,"durationMs",300,"exitCode",0));
        }
        report(s,"last","final_answer");
        s.event("turn/completed",J.obj("threadId","thread","turn",J.obj("id","turn","status","completed")));
        w.sync(s,true);
        check(w.count()==8 && s.trace("turn").count()==120,"120 tools collapse into 3 sections");
        for (int i=0;i<3;i++) {
            String key=w.header("c"+i+"-0");
            check(w.key(2*i+1).equals("msg"+i) && w.key(2*i+2).equals(key)
                    && w.caption(key).contains("40 步"),"local section "+i);
            check(w.retryPrompt("msg"+i).isEmpty() && !w.ending("msg"+i),"progress actions "+i);
        }
        check(w.ending("last") && w.retryPrompt("last").equals("run checks"),"final retry");
        check(w.retryPrompt("user").equals("run checks"),"user retry");
        String header=w.header("c0-0"),second=w.header("c1-0");
        w.toggleGroup(header);w.sync(s,false);
        String batch=w.key(w.position(header)+1);
        check(w.batch(batch).ids.size()==40 && w.position("c1-0")<0,"independent expansion");
        w.toggleBatch(batch);w.sync(s,false);
        String inner=w.key(w.position("c0-39")+1);
        check(batch.equals(w.closeTarget(inner)) && header.equals(w.closeTarget(w.key(w.position(inner)+1)))
                && "收起 ▲".equals(w.closeLabel(inner)) && "收起过程 ▲".equals(w.closeLabel(w.key(w.position(inner)+1))),
                "nested footers map to distinct headers");
        w.toggleBatch(w.closeTarget(inner));w.sync(s,false);
        check(w.position("c0-39")<0 && w.position(batch)>0,"nested collapse");
        w.toggleGroup(header);w.toggleGroup(second);w.sync(s,false);
        check(w.position("c1-39")>0 && w.position("c0-0")<0 && w.position("c2-0")<0,"only selected run opens");
        String footer=w.key(w.position("c1-39")+1);
        check(second.equals(w.closeTarget(footer)) && w.position(footer)+1==w.position("msg2"),"footer before next report");
        w.toggleGroup(w.closeTarget(footer));w.sync(s,false);
        check(w.count()==8 && w.revealPosition(second)==4 && w.position("last")==7,"anchor and next answer");
        SessionState copy=new SessionState();
        PhoneEvents.restore(copy,PhoneEvents.save(s,"l","scope","p","title",false));
        w.sync(copy,true);
        check(w.count()==8 && second.equals(w.header("c1-0")) && w.retryPrompt("msg1").isEmpty(),"history restore");
        for(int i=0;i<90;i++)copy.rows.put("later"+i,new SessionState.Row("你","later"));
        w.sync(copy,true);
        check(w.older() && w.position(header)<0 && w.revealPosition(header)>=0 && w.position(header)>=0,
                "reveal a previous page by stable id");
        copy.rows.remove("user");
        w.sync(copy,false);
        check(w.retryPrompt("last").isEmpty(),"no retry without original question");
    }
    public static void main(String[] args) throws Exception {
        palettes();
        chat();
        System.out.println(J.obj("checks",names.size(),"names",new JSONArray(names),"providerTraffic",false));
    }
}
