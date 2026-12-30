package dev.spike.codex;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.json.*;

/** Exercises the same popup controller, row projection, archive and policy used by the UI. */
public class Smoke150 {
    static final Set<String> names=new LinkedHashSet<>();
    static final String A="a".repeat(32), B="b".repeat(32), SLOT="c".repeat(32);
    static void check(boolean test,String label) {
        if (!test || !names.add(label)) throw new AssertionError(label);
    }

    static void popup() throws Exception {
        SessionState s=new SessionState();
        s.clear("t");s.start("r");
        QuestionFlow ui=new QuestionFlow();
        check(s.question(0,Smoke130.question()) && ui.update(s,false,false),"native opens popup");
        UserQuestion q=ui.current;
        UserQuestion.Prompt one=q.prompts.get(0);
        one.choose("浅");one.choose("深");
        check(one.selected.size()==1 && one.selected.contains("深"),"radio replacement");
        one.multi(true);one.choose("浅");one.extra="备注";
        q.prompts.get(1).extra="自定义";
        check(!ui.update(s,false,false) && ui.current==q && one.selected.size()==2,"collapse retains reopen state");
        List<String> wire=new ArrayList<>();
        RpcPeer peer=new RpcPeer(wire::add,(i,m,p)->{},"fixture");
        check(ui.submit(q,s,false,false,(request,skip)->request.sent=peer.reply(request.id,request.result(skip)),
                t->false),"confirm sends RPC");
        JSONObject sent=new JSONObject(wire.get(0));
        check(sent.getInt("id")==0 && sent.getJSONObject("result").getJSONObject("answers")
                .getJSONObject("theme").getJSONArray("answers").length()==3,"original RPC id and supplement");
        check(!ui.submit(q,s,false,false,(r,b)->{throw new AssertionError();},t->false)
                && wire.size()==1,"no double tap");
        s.clear("");
        String text="你想选哪个？\n1. **日间** — 阳光下\n2. **夜间**\n  低亮度\n请告诉我你选哪一个";
        SessionState.Row answer=new SessionState.Row("回复",text);
        s.rows.put("a",answer);
        check(ui.update(s,true,false) && ui.current!=null && ui.current.id==null,"number list and trailing prompt");
        q=ui.current;
        one=q.prompts.get(0);
        check("低亮度".equals(one.options.get("夜间")) && "阳光下".equals(one.options.get("日间")),"bold and descriptions");
        one.choose("夜间");one.extra="自动切换";
        check(!ui.submit(q,s,true,false,null,msg->false) && !q.sent,"failed text send can retry");
        List<String> messages=new ArrayList<>();
        check(ui.submit(q,s,true,false,null,messages::add)
                && messages.equals(Collections.singletonList("夜间\n自动切换")),"confirm sends text");
        check(ui.update(s,true,false) && ui.current==null,"sent closed");
        check(UserQuestion.quick("请选择：\n**1. 日间** — 高亮\n**2. 夜间** — 低亮").equals(Arrays.asList("日间","夜间")),"bold around number");
        check(UserQuestion.quick("配置选项：\n1. 路径\n2. 颜色").isEmpty(),"plain configuration reference");
        check(UserQuestion.quick("A) 红\nB) 蓝\n回复编号即可").size()==2,"letter suffix no punctuation");
        check(UserQuestion.quick("请选择：\nA. 红\nB. 蓝\nC. 橙\nD. 紫\nE. 绿").size()==5,"five now supported");
        check(UserQuestion.quick("A) 一\nB) 二\nC) 三\nD) 四\nE) 五\nF) 六\n你选哪一个？").size()==6,"six options");
        check(UserQuestion.quick("请选择：\n1. 甲\n2. 乙\n3. 丙\n4. 丁\n5. 戊\n6. 己\n7. 庚").isEmpty(),"limit six");
        check(UserQuestion.quick("操作步骤：\n1. 打开\n2. 保存\n回复编号即可").isEmpty(),"procedural guide");
        check(UserQuestion.quick("更新内容：\nA) **脚本**\nB) 文档").isEmpty(),"release notes");
        check(UserQuestion.quick("请选择：\n1. 甲\n2. 乙\n附录如下").isEmpty(),"reject unrelated tail");
        check(UserQuestion.quick("请选择：\n1. 甲\n3. 乙\n回复编号即可").isEmpty(),"reject skipped id");
    }

    static void item(SessionState s,String type,String id,boolean end,int code) {
        JSONObject item=J.obj("type",type,"id",id,"command","echo "+id);
        if (end) J.put(item,"exitCode",code);
        s.event(end?"item/completed":"item/started",J.obj("threadId","t","turnId","r","item",item));
    }

    static void steps() {
        SessionState s=new SessionState();s.clear("t");s.start("r");
        TimelineWindow w=new TimelineWindow(true);
        item(s,"reasoning","think",false,0);
        s.event("item/reasoning/summaryTextDelta",J.obj("threadId","t","turnId","r","itemId","think","delta","分析"));
        item(s,"reasoning","think",true,0);
        item(s,"commandExecution","a",false,0);
        w.sync(s,true);
        check(w.group(w.key(0))!=null && w.key(1).equals("a") && w.commandLines("a")==2 && w.detail("a"),"current drawer opens automatically");
        w.toggle("r");w.sync(s,false);
        w.toggleDetail("a");w.toggleDetail("a");w.toggleDetail("think");
        item(s,"commandExecution","b",false,0);
        StreamBatch batch=new StreamBatch();
        batch.offer(s,"item/commandExecution/outputDelta",J.obj("itemId","a","turnId","r","delta","输出"));
        batch.flush(s);w.sync(s,false);
        check(w.key(1).equals("think") && w.key(2).equals("a") && w.key(3).equals("b"),"strict first occurrence order");
        check(w.detail("think") && w.detail("a") && w.detail("b"),"both manual states survive new focus");
        check(StepFocus.preview(s.rows.get("a")).equals("输出"),"single line preview");
        item(s,"commandExecution","b",true,23);
        w.sync(s,false);
        check(w.key(2).equals("a") && w.key(3).equals("b") && w.closeTarget(w.key(4)).equals(w.key(0)) && w.key(5).equals(TimelineWindow.FOOTER),"parallel finish status at bottom");
        check(w.detail("a") && w.detail("think") && w.commandLines("b")==20,"manual expansion beats fallback focus");
        w.toggleDetail("b");
        w.toggleDetail("b");
        w.toggleDetail("a");
        item(s,"commandExecution","a",true,0);
        s.event("turn/completed",J.obj("threadId","t","turn",J.obj("id","r","status","completed")));
        w.sync(s,false);
        check(w.count()==1 && w.commandLines("a")==0 && w.group(w.key(0))==s.trace("r"),"completed group folds pinned and failed rows");
        w.toggle("r");w.sync(s,false);
        if(w.position("think")<0 || w.position("a")<0 || w.position("b")<0)throw new AssertionError("lost step");
        check(s.rows.get("b").failed && !w.detail("b") && s.trace("r").warning(),"failure red state and locked closed");
        s.start("next");
        check(w.detail("think") && !w.detail("b"),"lock outlives turn");
        SessionState saved=new SessionState();
        PhoneEvents.restore(saved,PhoneEvents.save(s,B,SLOT,"Demo","steps",false));
        check(saved.rows.get("b").failed && !saved.rows.get("a").failed,"individual failed steps persist");
        s.clear("t");
        check(!s.focus.pinned("think"),"clean session isolation");
    }

    static void switchPage(File history) throws Exception {
        SessionState live=new SessionState();live.clear("t");live.start("r");
        item(live,"commandExecution","worker",false,0);
        SessionState other=new SessionState();
        other.rows.put("reply",new SessionState.Row("回复","已完成"));
        JSONObject data=PhoneEvents.save(other,B,SLOT,"Demo","History",false);
        J.put(data,"draft","草稿");J.put(data,"images121",J.arr("attachment"));
        HistoryStore.persist(history,data);
        BrowseSession b=new BrowseSession(A,B,SLOT,data);
        check("草稿".equals(b.draft) && b.state.rows.containsKey("reply"),"browse B during A");
        check(b.enqueue() && b.state.outbox.paused && b.state.outbox.next()==null,"explicit paused queue");
        check(live.focus.current().equals("worker") && live.outbox.size()==0,"jump back to A unchanged");
        b.save(history,"next",x->{throw new AssertionError(x);}).run();
        JSONObject restored=HistoryStore.read(new File(history,B+".json"));
        BrowseSession again=new BrowseSession(A,B,SLOT,restored);
        check(again.draft.equals("next") && again.state.outbox.items().get(0).text.equals("草稿")
                && again.state.outbox.paused,"reload draft and queue");
        check(restored.getJSONArray("images121").length()==1,"retain B attachments");
        try {new BrowseSession(B,B,SLOT,data);throw new AssertionError();}
        catch (IllegalArgumentException ok) {check(true,"no duplicate view of live owner");}
        item(live,"commandExecution","worker",true,0);
        check(live.focus.current().isEmpty() && again.state.outbox.size()==1,"completion cannot submit B");
    }

    static void permissions(File root) {
        Profile base=Smoke130.cfg;
        Profile full=base.options("danger-full-access","never",base.window,base.compactLimit);
        Map<String,String> disk=new HashMap<>();
        PermissionDefaults a=new PermissionDefaults("project",A,k->disk.getOrDefault(k,""),disk::put);
        PermissionDefaults b=new PermissionDefaults("project",B,k->disk.getOrDefault(k,""),disk::put);
        PermissionDefaults other=new PermissionDefaults("other",B,k->disk.getOrDefault(k,""),disk::put);
        a.save(0,full);
        check(a.resolve(base).scope.equals(full.scope) && b.resolve(base)==base,"session isolated");
        a.save(1,full);
        check(b.resolve(base).scope.equals(full.scope) && other.resolve(base)==base,"project default");
        Map<String,String> reload=new HashMap<>(disk);
        check(new PermissionDefaults("project",A,k->reload.getOrDefault(k,""),reload::put)
                .resolve(base).approval.equals("never"),"reload settings");
        a.save(2,base);
        check(other.resolve(full).scope.equals(base.scope) && a.resolve(base).scope.equals(full.scope),"project before global");
        a.save(1,null);
        check(a.resolve(full).scope.equals(base.scope),"reset falls through");
        SessionState.Approval req=new SessionState.Approval(42,"item/commandExecution/requestApproval",
                J.obj("turnId","r","command","make test","cwd",root.getAbsolutePath()));
        ProjectRules rules=new ProjectRules(root,false,"");
        check(rules.decide(req,List.of(),"")==ProjectRules.Decision.ASK,"no implicit trust");
        check(rules.decide(req,List.of(),"r")==ProjectRules.Decision.ACCEPT,"grant remaining turn");
        check(rules.decide(req,List.of(),"next")==ProjectRules.Decision.ASK,"no turn leak");
        check(new ProjectRules(root,true,"").decide(req,List.of(),"r")==ProjectRules.Decision.DENY,"plan precedence");
        check(new ProjectRules(root,false,ProjectRules.encode("","make","","")).decide(req,List.of(),"r")
                ==ProjectRules.Decision.DENY,"deny precedence");
        EnumSet<GroupChecks.Fix> all=EnumSet.allOf(GroupChecks.Fix.class);
        check(!all.isEmpty() && all.size()==GroupChecks.Fix.values().length
                && all.contains(GroupChecks.Fix.valueOf(all.iterator().next().name())),"R8 enum round trip");
    }

    static void apk(String file) throws Exception {
        int count=0,loads=0;
        try (ZipFile zip=new ZipFile(file)) {
            for (Enumeration<? extends ZipEntry> it=zip.entries();it.hasMoreElements();) {
                ZipEntry e=it.nextElement();
                if (!e.getName().endsWith(".so")) continue;
                if (e.getMethod()!=ZipEntry.DEFLATED || !e.getName().startsWith("lib/arm64-v8a/"))
                    throw new AssertionError(e.getName());
                count++;
                try (InputStream in=zip.getInputStream(e)) {
                    ByteBuffer h=ByteBuffer.wrap(in.readNBytes(16384)).order(ByteOrder.LITTLE_ENDIAN);
                    if (h.getInt(0)!=0x464c457f || h.getShort(18)!=183) throw new AssertionError();
                    int segments=0;
                    for (int i=0;i<h.getShort(56);i++) {
                        int pos=(int)h.getLong(32)+i*h.getShort(54);
                        if (h.getInt(pos)!=1) continue;
                        long align=h.getLong(pos+48);
                        if (align<16384 || align%16384!=0 || (h.getLong(pos+8)-h.getLong(pos+16))%16384!=0)
                            throw new AssertionError(e.getName());
                        loads++;segments++;
                    }
                    if (segments==0) throw new AssertionError();
                }
            }
        }
        check(count==181,"DEFLATE ARM64 native set");
        check(loads==535,"16 KiB ELF LOAD segments");
        check(Files.readString(Path.of("tools/build-apk-linux.sh")).contains("ZIP_DEFLATED,compresslevel=6"),
                "release uses level six");
    }

    public static void main(String[] args) throws Exception {
        popup();steps();
        File dir=Files.createTempDirectory("smoke150").toFile();
        try {switchPage(dir);permissions(dir);}
        finally {for (File f:dir.listFiles()) Files.delete(f.toPath());Files.delete(dir.toPath());}
        if (args.length>0 && !args[0].isEmpty()) apk(args[0]);
        System.out.println(J.obj("checks",names.size(),"names",new JSONArray(names),
                "apk",args.length>0 && !args[0].isEmpty(),"providerTraffic",false));
    }
}
