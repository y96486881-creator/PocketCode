package dev.spike.codex;

import java.io.File;
import java.nio.file.*;
import java.util.*;
import org.json.*;

/** JVM-only checks of the reducer, actual adapter type selection and local card targets. */
public final class SmokeReplies173 {
    private static final Set<String> passed = new LinkedHashSet<>();
    private static final String TEXT = "**完成** [下载](./minisql.zip)";

    private static void check(boolean ok, String label) {
        if (!ok || !passed.add(label)) throw new AssertionError(label);
    }

    private static void replies() {
        SessionState s = new SessionState();
        s.clear("s");
        s.start("t");
        TimelineWindow w = new TimelineWindow(true);
        JSONObject delta = J.obj("threadId","s","turnId","t","itemId","a","delta",TEXT);
        JSONObject done = J.obj("threadId","s","turn",J.obj("id","t","status","completed"));
        s.event("item/agentMessage/delta",delta);
        check(w.sync(s,true) && w.count()==1 && s.rows.get("a").streaming, "visible delta");
        check(TimelineAdapter.viewType(w,w.key(0),false)==TimelineAdapter.LIVE, "live holder");
        long rev = s.revision;
        s.event("item/completed",J.obj("threadId","s","turnId","t","item",
                J.obj("type","agentMessage","id","a","phase","final_answer","text",TEXT)));
        SessionState.Row answer = s.rows.get("a");
        check(!answer.streaming && TEXT.equals(answer.value) && s.revision>rev, "identical final text invalidates");
        check(w.sync(s,false) && w.count()==1 && "a".equals(w.key(0))
                && TimelineAdapter.viewType(w,"a",false)==TimelineAdapter.ANSWER, "same key switches to Markdown");
        check(TimelineAdapter.viewType(w,"a",true)==TimelineAdapter.LIVE, "read-only stays plain");
        rev = s.revision;
        s.event("turn/completed",done);
        check(s.revision>rev && !answer.streaming && s.trace("t").closed, "turn completion stays final");
        s.event("item/agentMessage/delta",delta);
        check(!answer.streaming && TEXT.equals(answer.value), "late delta cannot reopen or duplicate text");
        s.start("next");
        s.event("item/agentMessage/delta",J.obj("threadId","s","itemId","a","delta","late"));
        check(!answer.streaming && TEXT.equals(answer.value), "late delta without turn uses row owner");
        s.event("item/agentMessage/delta",J.put(delta,"itemId","stale"));
        check(!s.rows.containsKey("stale"), "closed turn cannot create a new live row");

        s.clear("s");
        s.start("t");
        SessionState.Row tracked = new SessionState.Row("回复",TEXT);
        SessionState.Row early = new SessionState.Row("回复",TEXT);
        SessionState.Row other = new SessionState.Row("回复",TEXT);
        tracked.streaming = early.streaming = other.streaming = true;
        tracked.turnId = "t";
        other.turnId = "other";
        s.rows.put("a",tracked);
        s.rows.put("early",early);
        s.rows.put("other",other);
        w.sync(s,true);
        rev = s.revision;
        s.track("a","t",new JSONObject(),true);
        check(!tracked.streaming && s.revision>rev && w.sync(s,false), "track without replacing row");
        tracked.streaming = true; // Simulate an unchanged window revision.
        check(!w.sync(s,false) && TimelineAdapter.viewType(w,"a",false)==TimelineAdapter.LIVE, "cached live type");
        tracked.streaming = false;
        check(!w.sync(s,false) && TimelineAdapter.viewType(w,"a",false)==TimelineAdapter.ANSWER, "cached type mismatch");
        tracked.streaming = true;
        rev = s.revision;
        s.event("turn/completed",done);
        check(!early.streaming && !tracked.streaming && other.streaming && s.revision>rev, "finish matching and unassigned replies only");
    }

    private static void cards(Path temp) throws Exception {
        File root = Files.createDirectory(temp.resolve("project")).toRealPath().toFile();
        check("minisql.zip".equals(MarkdownLite.localPath("./minisql.zip")), "root path");
        for (String name : Arrays.asList("minisql.zip","RESULT.md","archive.tar.gz","app.apk","report.PDF",
                "data.csv","sheet.xlsx","note.docx","slides.pptx")) {
            Files.createFile(root.toPath().resolve(name));
            MarkdownLite.Span link = MarkdownLite.parseInline("[下载](./"+name+"?v=1#top)").spans.get(0);
            String path = MarkdownLite.localPath(link.target);
            check(link.kind==MarkdownLite.Span.LINK && name.equals(path)
                    && MarkdownRenderer.deliveryFile(root,path), "card "+name);
        }
        Files.createFile(temp.resolve("outside.zip"));
        Files.createDirectory(root.toPath().resolve("folder.zip"));
        Files.createFile(root.toPath().resolve("main.java"));
        check(!MarkdownRenderer.deliveryFile(root,"folder.zip"), "directory rejected");
        check(!MarkdownRenderer.deliveryFile(root,"missing.zip"), "missing file rejected");
        check(!MarkdownRenderer.deliveryFile(root,"main.java"), "source stays ordinary link");
        check(MarkdownLite.localPath("../outside.zip").isEmpty()
                && MarkdownLite.localPath("out/../../outside.zip").isEmpty()
                && !MarkdownRenderer.deliveryFile(root,"../outside.zip"), "parent traversal rejected");
        check(!MarkdownRenderer.deliveryFile(root,temp.resolve("outside.zip").toString()), "absolute outside rejected");
        check(MarkdownLite.localPath("https://192.0.2.8/report.pdf").isEmpty(), "web link excluded");
        Files.createSymbolicLink(root.toPath().resolve("link.zip"),temp.resolve("outside.zip"));
        check(!MarkdownRenderer.deliveryFile(root,"link.zip"), "symbolic link rejected");
    }

    public static void main(String[] args) throws Exception {
        replies();
        Path temp = Files.createTempDirectory("cards173");
        try { cards(temp); } finally { Workspaces.purgeStage(temp.toFile()); }
        System.out.println(J.obj("checks",passed.size(),"names",new JSONArray(passed),"providerTraffic",false));
    }
}
