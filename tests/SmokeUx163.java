package dev.spike.codex;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Supplier;
import org.json.*;

public final class SmokeUx163 {
    static final List<String> checks=new ArrayList<>();
    static final String ID="00000000000000000000000000000163";
    static void check(boolean pass,String test){
        if(!pass || !checks.add(test))throw new AssertionError(test);
    }
    interface Action {void run() throws Exception;}
    static void rejects(Action a,String name)throws Exception{
        try{a.run();throw new AssertionError(name);}catch(IOException expected){check(true,name);}
    }

    static void queue(File dir)throws Exception{
        String name="img-12345-abcdef.png",second="img-12346-abcdef.jpg";
        File files=new File(dir,"imgs");
        files.mkdir();
        File image=new File(files,name);
        Files.write(image.toPath(),new byte[]{1,2,3});
        List<String> draft=new ArrayList<>(List.of(name));
        Outbox box=new Outbox();
        Outbox.Message m=box.offer("说明",draft,Outbox.Mode.QUEUE);
        draft.clear();
        check(m.images.equals(List.of(name)) && m.badge().contains("1 张"),"immutable image snapshot and badge");
        try{m.images.clear();throw new AssertionError();}catch(UnsupportedOperationException ok){check(true,"immutable attachment list");}
        check(box.offer("",List.of(second),Outbox.Mode.QUEUE)!=null,"image only");
        check(box.offer("reuse",List.of(name),Outbox.Mode.QUEUE)==null,"exclusive file ownership");
        check(box.offer("bad",List.of("../"+name),Outbox.Mode.QUEUE)==null,"no external paths");
        check(box.offer("bad",List.of(second),Outbox.Mode.STEER)==null,"no ambiguous image steer");
        JSONArray saved=box.freeze();
        check(!saved.toString().contains(files.toString()),"no private absolute paths persisted");
        saved.put("legacy");
        Outbox next=new Outbox();
        next.restore(saved);
        check(next.paused && next.next()==null && next.size()==3,"restore legacy and image rows paused");
        check(next.items().get(2).text.equals("legacy"),"preserve order");
        next.paused=false;
        Outbox.Message head=next.next();
        List<String> paths=head.resolve(files);
        check(paths.equals(List.of(image.getPath())),"resolve under private staging");
        Profile cfg=new Profile("https://pocketcode.local/v1","model","default",true,false,false);
        JSONArray input=J.array(cfg.turn("thread",head.text,paths),"input");
        check("localImage".equals(input.getJSONObject(0).getString("type")) && input.length()==2,"multimodal turn");
        check(next.revoke(head) && image.isFile(),"file lives through dispatch");
        Outbox.dispose(files,head.images);
        check(!image.exists(),"release consumed file");
        rejects(()->next.next().resolve(files),"missing image cannot send text alone");
        File other=new File(files,second);
        Files.write(other.toPath(),new byte[]{4});
        Outbox.Message drop=next.next();
        check(next.revoke(drop) && !next.revoke(drop),"single revoke");
        Outbox.dispose(files,drop.images);
        check(!other.exists(),"release cancelled file");
    }

    static void search(File dir)throws Exception{
        JSONObject data=J.obj("id",ID,"scope","alpha","project","单元","title","标题","time",10,
                "rows",J.arr(J.obj("label","回复","text","行一\n🧭".repeat(100)+"a\"b 重点 CodePoint\n完成","prompt140","隐式上下文")),
                "draft","私有草稿");
        HistoryStore.persist(dir,data);
        List<HistoryStore.Item> matches=HistoryStore.query(dir,"alpha","单元","codepoint");
        check(matches.size()==1 && matches.get(0).snippet.contains("重点 CodePoint"),"case insensitive body snippet");
        check(!matches.get(0).snippet.contains("\n") && matches.get(0).snippet.startsWith("…"),"bounded single line excerpt");
        check(HistoryStore.query(dir,"alpha","","a\"b").size()==1,"escaped JSON text");
        check(HistoryStore.query(dir,"alpha","","重点").size()==1,"CJK index lookup");
        check(HistoryStore.query(dir,"beta","","重点").isEmpty() && HistoryStore.query(dir,"alpha","other","重点").isEmpty(),"scope and project filters");
        check(HistoryStore.query(dir,"alpha","","私有草稿").isEmpty() && HistoryStore.query(dir,"alpha","","隐式上下文").isEmpty(),"exclude drafts and hidden metadata");
        check(HistoryStore.query(dir,"alpha","","标题").size()==1 && HistoryStore.query(dir,"alpha","","单元").size()==1,"title and project still work");
        J.put(data,"rows",J.arr(J.obj("label","你","text","已更新")));
        HistoryStore.persist(dir,data);
        check(HistoryStore.query(dir,"alpha","","已更新").size()==1 && HistoryStore.query(dir,"alpha","","重点").isEmpty(),"invalidate on persist");
        Thread.currentThread().interrupt();
        try{check(HistoryStore.query(dir,"alpha","","已更新").isEmpty(),"cancel prior query");}finally{Thread.interrupted();}
        check(HistoryStore.delete(dir,ID) && HistoryStore.query(dir,"alpha","","已更新").isEmpty(),"no deleted snippets");
    }

    static void pages(File dir)throws Exception{
        File f=new File(dir,"sample.txt");
        String small="文本\n".repeat(2080)+"行末";
        Files.writeString(f.toPath(),small);
        check(Operation.BROWSE.allowed(true,true) && !Operation.WRITE.allowed(true,true),"running lock only for edit");
        TextPages first=new TextPages(dir,f.getName(),Collections.emptySet());
        check(first.first.last==300 && first.lines==2081 && first.small!=null,"2000+ line editable document pages");
        String expected=("多字节行 🧭 1234567890\r\n").repeat(5200)+"abc"+"🧭".repeat(20000)+"尾";
        Files.writeString(f.toPath(),expected);
        TextPages doc=new TextPages(dir,f.getName(),Collections.emptySet());
        check(doc.small==null && doc.length>SingleFile.EDIT,"read over edit byte limit");
        StringBuilder all=new StringBuilder();
        int count=0;
        for(TextPages.Page page=doc.first;page!=null;page=page.next==null?null:doc.read(page.next)){
            if(++count>100 || page.last-page.start.line>=TextPages.LINES
                    || page.raw.getBytes("UTF-8").length>TextPages.BYTES)throw new AssertionError("page bound");
            all.append(page.raw);
        }
        check(all.toString().equals(expected) && count>16,"read to EOF including split Unicode line");
        check(doc.read(doc.first.next).numbered.startsWith("301   ") && doc.read(doc.first.start).raw.equals(doc.first.raw),"previous and next offsets");
        Files.writeString(f.toPath(),"changed");
        rejects(()->doc.read(doc.first.next),"reject modified file");
        rejects(()->new TextPages(dir,"../sample.txt",Collections.emptySet()),"page path guard");
        Files.writeString(f.toPath(),"a".repeat(32766)+"sensitive-split"+"b".repeat(130000));
        rejects(()->new TextPages(dir,f.getName(),Set.of("sensitive-split")),"credential guard across page boundary");
    }

    static void questions(File dir)throws Exception{
        SessionState s=new SessionState();
        s.clear("t");s.start("r");
        check(s.acceptQuestion(0,J.put(Smoke130.question(),"isBlocking",true)),"blocking native question");
        s.pendingQuestion().prompts.get(1).extra="private-answer";
        Supplier<JSONObject> snap=PhoneEvents.freeze(s,ID,"alpha","demo","title",true);
        s.pendingQuestion().sent=true;
        HistoryStore.persist(dir,snap.get());
        JSONObject saved=HistoryStore.read(new File(dir,ID+".json"));
        JSONArray waiting=J.array(saved,"waiting163");
        check(waiting.length()==1 && waiting.getJSONObject(0).getBoolean("blocking") && waiting.toString().contains("你的偏好"),"immediate immutable question snapshot");
        check(!waiting.toString().contains("private-answer") && !waiting.toString().contains("还有什么"),"no private form or secret prompt stored");
        check(TaskNotification.HUMAN_IMPORTANCE==4 && TaskNotification.channel(true).equals("human") && !TaskNotification.progressStyle(36,true),"high approval channel without progress style");
        check(TaskNotification.channel(false).equals("task"),"routine notification stays low");
        SessionState restored=new SessionState();
        PhoneEvents.restore(restored,saved);
        check(restored.pendingQuestion()==null && restored.rows.values().stream().anyMatch(r->r.value.contains("你的偏好")),"restore context without stale RPC");
        check(!PhoneEvents.save(s,ID,"alpha","demo","title",true).has("waiting163"),"answer clears checkpoint");
    }

    public static void main(String[] args)throws Exception{
        File dir=Files.createTempDirectory("ux163").toFile().getCanonicalFile();
        try{
            queue(dir);search(dir);pages(dir);questions(dir);
            check(UxBack.target(true,false,true,true,true)==UxBack.COMPOSER,"composer first");
            check(UxBack.target(false,true,true,true,true)==UxBack.LOG,"log first");
            check(UxBack.target(false,false,true,true,true)==UxBack.CANDIDATES,"suggestions before drawer");
            check(UxBack.target(false,false,false,true,true)==UxBack.DRAWER,"drawer before history");
            check(UxBack.target(false,false,false,false,true)==UxBack.HISTORY,"return to task");
            check(UxBack.target(false,false,false,false,false)==UxBack.SYSTEM,"system fallback");
            System.out.println(J.obj("checks",checks.size(),"names",new JSONArray(checks),"providerTraffic",false));
        }finally{
            try(java.util.stream.Stream<Path> paths=Files.walk(dir.toPath())){
                for(Path path:paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(path);
            }
        }
    }
}
