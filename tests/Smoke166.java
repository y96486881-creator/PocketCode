package dev.spike.codex;

import java.util.*;
import org.json.*;

/** Isolated production reducers, history serialization and presentation rules. */
public final class Smoke166 {
    static final Set<String> passed = new LinkedHashSet<>();
    static void test(boolean ok,String name) {
        if (!ok || !passed.add(name)) throw new AssertionError(name);
    }
    public static void main(String[] args) throws Exception {
        long[] times={-1,0,640,999,1000,1400,29000,59900,59999,60000,72000,3599999,3600000,3720000};
        String[] labels={"—","0ms","640ms","999ms","1s","1.4s","29s","59.9s","59.9s","1m 0s","1m 12s","59m 59s","1h 0m","1h 2m"};
        for (int i=0;i<times.length;i++) test(labels[i].equals(Usage.duration(times[i])),"duration "+times[i]);
        SessionState s=new SessionState();
        s.clear("t");
        s.start("turn");
        test(s.phaseKind==SessionState.Phase.FIRST,"await first delta");
        long now=SessionState.monotonicMs();
        s.phaseStartedMs=now-27000;
        JSONObject p=J.obj("threadId","t","turnId","turn","itemId","note","delta","文字");
        s.event("item/agentMessage/delta",p);
        test(s.phaseKind==SessionState.Phase.GENERATING && s.phaseStartedMs>=now,"first delta");
        s.phaseStartedMs=42;
        s.event("item/agentMessage/delta",p);
        test(s.phaseElapsed(s.phaseStartedMs)==0 && s.phaseStartedMs>42,"same phase reset");
        long at=s.phaseStartedMs;
        s.event("item/agentMessage/delta",J.put(p,"turnId","older"));
        test(at==s.phaseStartedMs,"stale phase ignored");
        J.put(p,"turnId","turn");
        JSONObject cmd=J.obj("id","cmd","type","commandExecution","command","make test");
        s.event("item/started",J.put(p,"item",cmd));
        test(s.phaseKind==SessionState.Phase.TOOL,"enter tool");
        s.phaseStartedMs=11;
        s.event("item/commandExecution/outputDelta",J.put(p,"itemId","cmd"));
        test(s.phaseStartedMs>11 && s.phaseElapsed(s.phaseStartedMs+405)==405,"tool output clock");
        s.event("item/completed",J.put(p,"item",J.put(cmd,"exitCode",0)));
        test(s.phaseKind==SessionState.Phase.NEXT,"await next response");
        s.event("item/completed",J.put(p,"item",J.obj("id","answer","type","agentMessage","text","完成","phase","final_answer")));
        s.event("turn/completed",J.put(p,"turn",J.obj("id","turn","status","completed","durationMs",72000)));
        TimelineWindow w=new TimelineWindow(true);
        w.sync(s,true);
        test(w.position("note")==0 && w.group(w.key(1))!=null && w.position("answer")==2,"distinct messages separated by command group");
        test(!w.ending("note") && w.ending("answer"),"one footnote");
        s.recentStats=J.obj("e2eMs",72000,"toolCalls",1,"ttftMs",640,"tps",52);
        JSONObject saved=PhoneEvents.save(s,"session","scope","project","title",false);
        SessionState older=new SessionState();
        saved.getJSONArray("traces").getJSONObject(0).remove("steps");
        saved.remove("latest");
        PhoneEvents.restore(older,saved);
        test(Usage.steps(older,older.recentStats)==1 && Usage.totalMs(older,older.recentStats)==72000,"legacy trace + stats");
        saved.remove("lastStats");
        PhoneEvents.restore(older,saved);
        test(Usage.steps(older,older.recentStats)==1 && Usage.totalMs(older,older.recentStats)==72000,"legacy trace without stats");
        JSONObject sparse=PhoneEvents.save(s,"l","scope","project","title",false);
        sparse.put("rows",new JSONArray());
        PhoneEvents.restore(older,sparse);
        test(older.traces.get("turn").count()==1,"pruned rows retain count");
        test(Usage.LABELS.length==9 && Usage.selection("127")==127 && Usage.selection("128")==81,"seven-bit migration");
        for(int mask=0;mask<512;mask++) {
            String raw=Usage.badge(s,47,s.recentStats,mask);
            if (Usage.selection(Usage.preference(mask))!=mask ||
                    raw.split(" · ").length!=Math.max(1,Integer.bitCount(mask))) throw new AssertionError("mask "+mask);
            for(int width:new int[]{150,320,560,720,1080}) {
                String fit=Usage.fit(raw,width,x->x.length()*12);
                if(fit.split("\n").length>2 || !fit.replace(" · ","").replace("\n","").replace(" ","")
                        .equals(raw.replace(" · ","").replace(" ",""))) throw new AssertionError("lost field "+mask);
            }
        }
        test(Usage.badge(s,47,s.recentStats,384).equals("耗时 1m 12s · 1 步"),"512 masks x five widths, <=2 lines");
        MessageSelection selection=new MessageSelection();
        selection.toggle("a");
        test(selection.is("a") && !selection.is("b"),"row id isolation");
        selection.toggle("b");
        test(!selection.is("a") && selection.is("b"),"exclusive selection");
        selection.toggle(null);
        test(!selection.is("b"),"blank dismiss");
        test(MessageSelection.tap(false,false,false,99,450) && !MessageSelection.tap(true,false,false,99,450)
                && !MessageSelection.tap(false,false,true,99,450) && !MessageSelection.tap(false,true,false,99,450)
                && !MessageSelection.tap(false,false,false,450,450),"tap arbitration");
        DeliveryGroup group=new DeliveryGroup();
        group.count=3;
        test(!group.expanded && group.heading().endsWith("▸"),"delivery collapsed by default");
        group.toggle();
        test(group.expanded && group.heading().contains("3"),"delivery expands");
        group.toggle();
        test(!group.expanded,"delivery recloses");
        List<String> files=new ArrayList<>(Arrays.asList("a.png","b.jpg"));
        PendingDraft draft=new PendingDraft("  draft\n",files);
        files.clear();
        test(draft.restore(files).equals("  draft\n") && files.equals(Arrays.asList("a.png","b.jpg")),"new provider exact draft + pending images");
        test(ThemeTokens.LIGHT.minContrast()>=5 && ThemeTokens.DARK.minContrast()>=5,"contrast");
        System.out.println(J.obj("checks",passed.size(),"names",new JSONArray(passed),"providerTraffic",false));
    }
}
