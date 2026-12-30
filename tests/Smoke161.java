package dev.spike.codex;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.json.*;

/** Real reducer, ZIP, receipt, search and private Git checks. Uses only temporary files. */
public final class Smoke161 {
    static final List<String> passed = new ArrayList<>();
    static void check(boolean ok, String name) {
        if (!ok || passed.contains(name)) throw new AssertionError(name);
        passed.add(name);
    }

    static void item(SessionState s,String event,String id,String text,String phase) {
        s.event("item/"+event,J.obj("threadId",s.thread,"turnId","turn","item",
                J.obj("type","agentMessage","id",id,"text",text,"phase",phase)));
    }

    static void chat() throws Exception {
        SessionState s = new SessionState();
        s.clear("session");
        s.start("turn");
        TimelineWindow timeline = new TimelineWindow(true);
        for (int i=0;i<40;i++) {
            item(s,"started","blank"+i,"","commentary");
            item(s,"completed","blank"+i," \t\n\u3000\u200b\ufeff","commentary");
        }
        timeline.sync(s,true);
        check(timeline.count()==0 && s.rows.isEmpty(),"empty bursts leave no cards or groups");
        item(s,"started","a","","");
        timeline.sync(s,false);
        check(timeline.count()==0 && s.rows.get("a").streaming,"live placeholder stays hidden");
        StreamBatch batch = new StreamBatch();
        JSONObject packet=J.obj("threadId",s.thread,"turnId","turn","itemId","a","delta","   ");
        batch.offer(s,"item/agentMessage/delta",packet);
        batch.flush(s);
        timeline.sync(s,false);
        check(timeline.count()==0,"invisible deltas stay hidden");
        batch.offer(s,"item/agentMessage/delta",J.put(packet,"delta","正文 👩‍💻"));
        batch.flush(s);
        check(timeline.sync(s,false) && timeline.count()==1,"first visible delta shows immediately");
        check(s.rows.get("a").value.equals("   正文 👩‍💻"),"whitespace and emoji kept");
        item(s,"completed","a","\n","final_answer");
        check(!s.rows.get("a").streaming && s.rows.get("a").value.endsWith("正文 👩‍💻"),
                "blank completion preserves stream");
        s.rows.put("old",new SessionState.Row("回复",""));
        s.rows.get("old").before="old-ref";
        s.rows.get("old").processNote=true;
        s.rows.get("old").turnId="turn";
        timeline.sync(s,false);
        check(timeline.count()==1,"hidden metadata creates no trace");
        JSONObject copy=PhoneEvents.save(s,"l","scope","p","t",false);
        copy.getJSONArray("rows").put(J.obj("label","回复","id","legacy","text","\n\u00a0"));
        SessionState restored=new SessionState();
        PhoneEvents.restore(restored,copy);
        timeline.sync(restored,true);
        check(!restored.rows.containsKey("legacy") && timeline.count()==1,"legacy whitespace removed");
        check(restored.rows.get("old").before.equals("old-ref"),"rollback metadata preserved");
        check(restored.transcript().indexOf("〔回复〕")==restored.transcript().lastIndexOf("〔回复〕"),
                "no empty transcript header");
        PhoneEvents cli=new PhoneEvents(restored,"t");
        cli.emit("回复","x","ok");
        cli.emit("回复","x","\u200b");
        check(restored.rows.get(cli.prefix+"x").value.equals("ok"),"CLI empty event cannot erase text");
        restored.rememberTurn(J.obj("id","snap","items",J.arr(
                J.obj("type","agentMessage","id","replay","text"," "))),false);
        check(!restored.rows.containsKey("replay"),"thread snapshot hides blank messages");
    }

    static void files(NativeKit kit) throws Exception {
        Workspaces work=new Workspaces(kit,Smoke080::hostGit);
        ImportLog.Batch batch=new ImportLog.Batch();
        String boundary = "-".repeat(5);
        for (String kind:List.of("","RSA ","OPENSSH ","EC ","ENCRYPTED ")) {
            try {
                Workspaces.guard(boundary+"BEGIN "+kind+"PRIVATE KEY"+boundary,Collections.emptySet());
                throw new AssertionError("private key accepted");
            } catch (IOException expected) { check(true,"private key marker blocked "+kind); }
        }
        Workspaces.guard("source mentions "+boundary+"BEGIN and later PRIVATE KEY"+boundary,Collections.emptySet());
        check(true,"separate marker fragments do not block source");
        try {
            work.imported(Smoke080.archive("dir/conf.txt","test-credential"),"Reject",
                    Collections.singleton("test-credential"));
            throw new AssertionError("unfiltered credential");
        } catch (IOException expected) {
            check(expected.getMessage().contains("conf.txt") && !expected.getMessage().contains("test-credential")
                    && !new File(kit.projects,"Reject").exists(),"safe failure identifies file without data");
        }
        File root=work.imported(Smoke080.archive("package/a b.txt","hello","package/src/中.java","class A{}",
                "package/.env","secret","package/node_modules/a.js","ignored"),
                "Project",Collections.singleton("dummy-fixture"),batch,"v1.zip");
        ImportLog log=ImportLog.read(kit,root);
        check(batch.recorded && log.flattened && log.skipped==2,"filtered ZIP records skips and flattened root");
        check(log.sizes.size()==2 && log.sizes.get("src/中.java")==9 && log.sizes.get("a b.txt")==5,
                "names and sizes match actual extracted paths");
        check(log.archive.equals("v1.zip") && log.date("a b.txt")>0,"archive and date available");
        check(FileMentions.listProjectFiles(root,100).size()==2,"receipt never placed in project");
        check(ImportLog.read(kit,kit.project("Other")).sizes.isEmpty(),"isolated by project");
        File file=SingleFile.receive(root,kit.temp,"a b.zip",Smoke080.archive("a","body"),Collections.emptySet());
        check(ImportLog.document(kit,file),"single file recorded");
        log=ImportLog.read(kit,root);
        check(log.sizes.keySet().iterator().next().equals("a b.zip") && log.sizes.size()==3,
                "recent single first and ZIP entries retained");
        check(!ContextInput.expand("@\"a b.zip\"",work,root).contains("body")
                && ContextInput.expand("@\"a b.zip\"",work,root).contains("仅引用路径"),"ZIP path only");
        check(ContextInput.expand("@\"a b.txt\"",work,root).endsWith("hello"),"small text still expands");
        String literal = ContextInput.pathOnly("file @terminal data.zip");
        check(ContextInput.expand(literal,work,root).equals(literal),"path only keeps embedded mentions literal");
        try {
            SingleFile.receive(root,kit.temp,"a b.zip",Smoke080.archive("b","body"),Collections.emptySet());
            throw new AssertionError("duplicate");
        } catch (IOException expected) {
            check(expected.getMessage().contains("同名"),"duplicate refused");
        }
        Files.delete(new File(root,"a b.txt").toPath());
        Set<String> actual=log.existing(root,Collections.emptyList());
        check(!actual.contains("a b.txt") && actual.contains("a b.zip") && log.sizes.containsKey("a b.txt"),
                "unavailable distinguished from omitted scan");
        for(int i=0;i<820;i++) Files.createFile(new File(root,"f"+i).toPath());
        File big=new File(root,"zzz.bin");
        try (RandomAccessFile f=new RandomAccessFile(big,"rw")) { f.setLength(120001); }
        check(ContextInput.expand("@zzz.bin",work,root).contains("仅引用路径"),"large file referenced by path");
        check(FileMentions.scan(root,800).limited,"scan cap surfaced");
        List<String> choices=ContextInput.choices(FileMentions.scan(root,Workspaces.MAX_FILES).files);
        check(FileMentions.filter(choices,"zzz",12).equals(List.of("zzz.bin")),"search past former 800-file limit");
        File stale=kit.project("Old");
        NativeKit.write(new File(stale,"legacy.txt"),"hello");
        check(ImportLog.read(kit,stale).sizes.isEmpty() && FileMentions.scan(stale,12).files.contains("legacy.txt"),
                "existing files have no invented history");
        check(!new File(root,".env").exists() && !new File(root,"node_modules").exists(),"filtered data absent");
    }

    static void git(NativeKit kit) throws Exception {
        File root=kit.project("GitTest");
        Workspaces w=new Workspaces(kit,Smoke080::hostGit);
        ShadowGit repo=w.shadow(root);
        String empty=repo.saveAutomatic("initial");
        check(ShadowGit.valid(empty) && repo.saveAutomatic("repeat").equals(empty),"empty workspace deduplicates");
        File a=new File(root,"a");
        NativeKit.write(a,"one");
        String one=repo.saveAutomatic("one");
        check(!one.equals(empty) && one.equals(repo.saveAutomatic("same")) && repo.list().size()==2,
                "no duplicate automatic commits");
        String manual=repo.save("manual","");
        check(!manual.equals(one) && repo.list().get(0).label.equals("manual"),"manual checkpoint retained");
        Files.writeString(a.toPath(),"two");
        String two=repo.saveAutomatic("two");
        check(!manual.equals(two) && repo.diff(manual,two).contains("+two"),"same-size write detected");
        NativeKit.write(new File(root,".gitignore"),"a\n");
        String ignored=repo.saveAutomatic("ignored");
        check(!repo.git("ls-tree","--name-only",ignored).contains("a\n"),"previously tracked path now ignored");
        Files.delete(new File(root,".gitignore").toPath());
        try (RandomAccessFile f=new RandomAccessFile(a,"rw")) {f.setLength(ShadowGit.MAX_FILE+1);}
        check(repo.git("ls-tree","--name-only",repo.saveAutomatic("large")).isEmpty(),"oversize file excluded");
        NativeKit.write(a,"three");
        repo.saveAutomatic("added");
        Files.delete(a.toPath());
        check(repo.git("ls-tree","--name-only",repo.saveAutomatic("deleted")).isEmpty(),"deletion recorded");
        repo.restore(one);
        check(Files.readString(a.toPath()).equals("one"),"restore to shared checkpoint");
        check(!new File(root,".git").exists(),"real repository untouched");
    }

    public static void main(String[] args) throws Exception {
        File d=Files.createTempDirectory("pc161-").toFile().getCanonicalFile();
        try {
            NativeKit kit=new NativeKit(d,d,d,null);
            chat();
            files(kit);
            git(kit);
            System.out.println(J.obj("checks",passed.size(),"names",new JSONArray(passed)));
        } finally { Workspaces.purgeStage(d); }
    }
}
