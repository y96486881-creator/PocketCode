package dev.spike.codex;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Supplier;
import org.json.*;

/** Exercises real reducers, the adapter's projection, disk persistence and the preview resolver. */
public final class Smoke074 {
    private static final String ID="11111111111111111111111111111111",THREAD="thread-074-fixture";
    private static final List<String> checks=new ArrayList<>();
    static void ok(boolean value,String name){if(!value)throw new AssertionError(name);checks.add(name);}
    static void item(SessionState s,String phase,String turn,JSONObject item){
        s.event("item/"+phase,J.obj("threadId",THREAD,"turnId",turn,"item",item));
    }
    static void history(File dir)throws Exception{
        SessionState s=new SessionState();JSONArray turns=new JSONArray();
        for(int n=0;n<25;n++){
            JSONArray items=new JSONArray();
            for(int k=0;k<20;k++){
                int i=20*n+k;String text=i+"·"+"汉".repeat(i==0?12000:2450)+"🌱";
                items.put(J.obj("type","agentMessage","id","r"+i,"text",text));
            }
            turns.put(J.obj("id","t"+n,"status","completed","items",items));
        }
        s.snapshot(J.obj("thread",J.obj("id",THREAD,"turns",turns)),true);
        ok(s.rows.size()==500&&s.rows.containsKey("r0"),"500 rows and 25 turns survive snapshot");
        s.rows.get("r0").checkpoint="ref";Supplier<JSONObject> pending=PhoneEvents.freeze(s,ID,"scope","demo","test",false);
        s.rows.get("r0").value="changed";s.rows.get("r0").checkpoint="new";
        HistoryStore.persist(dir,pending.get());File f=new File(dir,ID+".json");
        ok(f.length()>3400000,"disk file exceeds old read cap");
        ok(HistoryStore.rename(dir,ID,"renamed")&&HistoryStore.togglePin(dir,ID),"rename and pin oversized history");
        Files.delete(new File(dir,HistoryStore.INDEX_FILE).toPath());
        ok(HistoryStore.syncFromDisk(dir)==1&&HistoryStore.query(dir,"scope","demo","renamed").get(0).pinned,"rebuild metadata from large file");
        SessionState loaded=new SessionState();PhoneEvents.restore(loaded,HistoryStore.read(f));
        ok(loaded.rows.size()==500&&loaded.rows.get("r0").checkpoint.equals("ref"),"immutable queued snapshot and checkpoint");
        int n=0;for(Map.Entry<String,SessionState.Row> e:loaded.rows.entrySet()){
            String original=turns.getJSONObject(n/20).getJSONArray("items").getJSONObject(n%20).getString("text");
            if(!e.getKey().equals("r"+n)||!original.equals(e.getValue().value)||!e.getValue().turnId.equals("t"+(n/20)))throw new AssertionError("row "+n);n++;
        }
        ok(n==500,"every id, turn and full Unicode body matches, including 12k+ first row");
        TimelineWindow w=new TimelineWindow();w.sync(loaded,true);
        ok(w.count()==30&&w.key(0).equals("r470")&&w.key(29).equals("r499"),"latest 30 keys only");
        int pages=1;while(w.older()){
            String anchor=w.key(0);int added=w.prepend();pages++;
            if(!anchor.equals(w.key(added))||w.position(anchor)!=added||added>30)throw new AssertionError("anchor "+pages);
        }
        ok(pages==17&&w.count()==500&&w.key(0).equals("r0")&&w.prepend()==0,"all 16 prepends keep anchor index including partial final page");
        loaded.start("stream");JSONObject delta=J.obj("threadId",THREAD,"turnId","stream","itemId","live","delta","x".repeat(128));
        loaded.event("item/agentMessage/delta",delta);w.sync(loaded,false);
        for(int i=0;i<99;i++)loaded.event("item/agentMessage/delta",delta);
        ok(!w.sync(loaded,false)&&w.count()==501&&loaded.rows.get("live").value.length()==12800,"99 tail deltas leave key index intact, no 10k truncation");
        ok(w.key(0).equals("r0")&&loaded.rows.get("live").streaming,"new tail preserves exposed history");
        JSONArray big=new JSONArray();for(int i=0;i<501;i++)big.put(J.obj("type","agentMessage","text","ok","id","x"+i));
        s.clear(THREAD);s.rememberTurn(J.obj("id","big","items",big),false);ok(s.rows.size()==501,"501 items within one turn");
        s.clear(THREAD);PhoneEvents cli=new PhoneEvents(s,"test");for(int i=0;i<510;i++)cli.emit("回复","m"+i,"item"+i);
        ok(s.rows.size()==510&&s.rows.get(cli.prefix+"m0").value.equals("item0"),"CLI has no eviction");
        PhoneEvents.restore(s,J.obj("thread",THREAD,"rows",J.arr(J.obj("id","old","label","回复","text","0.7.3"))));
        ok(s.rows.size()==1&&s.rows.get("old").value.equals("0.7.3"),"old JSON without trace fields remains readable");
    }
    static void trace(){
        SessionState s=new SessionState();s.clear(THREAD);s.event("turn/started",J.obj("threadId",THREAD,"turn",J.obj("id","a")));
        JSONObject cmd=J.obj("id","c","type","commandExecution","command","test");
        item(s,"started","a",cmd);item(s,"started","a",cmd);item(s,"completed","a",J.put(cmd,"exitCode",7));
        JSONArray changes=J.arr(J.obj("path","out/a.svg"),J.obj("path","out/b.png"),J.obj("path","out/a.svg"));
        item(s,"completed","a",J.obj("id","f","type","fileChange","changes",changes));
        item(s,"completed","a",J.obj("id","note","type","agentMessage","phase","commentary","text","checking"));
        TimelineWindow w=new TimelineWindow();w.sync(s,true);TurnTrace t=s.traces.get("a");
        ok(!t.folded()&&w.count()==3&&w.key(0).equals("c"),"active commands visible after commentary");
        ok(t.steps.size()==2&&t.files.size()==2&&t.exit==7&&s.replays==1,"replayed step and duplicate file counted once, exit retained");
        item(s,"completed","a",J.obj("id","answer","type","agentMessage","phase","final_answer","text","[预览](out/a.svg)"));w.sync(s,false);
        ok(t.folded()&&w.group(w.key(0))==t&&w.key(2).equals("answer"),"one group before separate final reply");
        ok(MarkdownLite.parseInline(s.rows.get("answer").value).spans.get(0).target.equals("out/a.svg"),"reply preview target intact");
        s.event("turn/completed",J.obj("threadId",THREAD,"turn",J.obj("id","a","status","completed","durationMs",2750)));
        ok(t.summary().contains("⚠")&&t.summary().contains("7")&&t.summary().contains("2 步")&&t.summary().contains("2 文件")&&t.summary().contains("2.8 s"),"summary shows exit, counts and server duration");
        w.toggle("a");w.sync(s,false);ok(w.position("c")>=0&&w.position("f")>=0,"summary expands");
        w.toggle("a");w.sync(s,false);ok(w.position("c")<0&&w.position("answer")>=0,"summary refolds without reply");
        SessionState copy=new SessionState();PhoneEvents.restore(copy,PhoneEvents.save(s,ID,"scope","demo","trace",false));
        ok(copy.trace("a").summary().equals(t.summary())&&copy.trace("a").folded(),"error summary survives restore");
        s.start("b");item(s,"completed","b",J.obj("type","commandExecution","command","ok","id","d","exitCode",0));
        item(s,"completed","b",J.obj("type","agentMessage","text","done","id","done"));
        ok(!s.trace("b").folded()&&t.folded(),"unphased answer waits for terminal, isolated by turn");
        s.event("turn/completed",J.obj("threadId",THREAD,"turn",J.obj("id","b","status","completed")));
        ok(s.trace("b").folded()&&!s.trace("b").warning(),"successful terminal closes unphased reply");
        PhoneEvents cli=new PhoneEvents(s,"three");cli.receive(J.obj("type","turn.started"));
        cli.receive(J.obj("type","item.completed","item",J.obj("type","command_execution","id","0","command","x","exit_code",2)));
        cli.receive(J.obj("type","item.completed","item",J.obj("type","agent_message","id","1","text","cli")));
        cli.receive(J.obj("type","turn.completed"));ok(s.trace(cli.prefix).folded()&&s.trace(cli.prefix).exit==2,"CLI turn namespaces and retains snake-case exit");
        s.start("failed");item(s,"completed","failed",J.obj("type","commandExecution","command","fail","id","e","exitCode",1));
        s.event("turn/completed",J.obj("threadId",THREAD,"turn",J.obj("id","failed","status","failed")));
        ok(!s.trace("failed").folded()&&s.trace("failed").warning(),"no final reply leaves failed steps visible");
    }
    static void batch(){
        SessionState s=new SessionState();s.clear(THREAD);s.start("stream");StreamBatch buffer=new StreamBatch();
        String kind="item/agentMessage/delta";
        item(s,"started","stream",J.obj("type","agentMessage","id","msg","text",""));
        ok(s.rows.get("msg").streaming,"empty start already has live ViewHolder type");
        JSONObject p=J.obj("turnId","stream","itemId","msg","delta","字");
        for(int i=0;i<500;i++)buffer.offer(s,kind,p);
        ok(s.rows.get("msg").value.isEmpty(),"500 adjacent chunks buffered until frame boundary");
        buffer.offer(s,"item/commandExecution/outputDelta",J.obj("turnId","stream","itemId","cmd","delta","cmd"));
        ok(s.rows.get("msg").value.equals("字".repeat(500))&&s.deltas==500,"switching item flushes ordered stream and preserves counters");
        buffer.flush(s);buffer.flush(s);ok(s.deltas==501&&s.rows.get("cmd").value.equals("cmd"),"save boundary flush is idempotent");
        item(s,"completed","stream",J.obj("type","agentMessage","id","msg","text","final","phase","final_answer"));
        ok(!s.rows.get("msg").streaming&&s.rows.get("msg").value.equals("final"),"final snapshot replaces live binding");
        TurnTrace t=s.trace("stream");t.add("/p/demo/out/a.svg");t.mergeFiles(new File("/p"),"demo",new HashSet<>(Arrays.asList("out/a.svg","out/b.html")));
        ok(t.files.size()==2&&t.files.contains("out/a.svg"),"absolute patch and relative Git paths count once");
    }
    static void workspace(File root)throws Exception{
        File folder=new File(root,"out");folder.mkdirs();File outside=Files.createTempFile("pc074-outside",".svg").toFile();
        try{
            for(String rel:Arrays.asList("out/A.SVG","out/b.png","out/demo.html","root.txt",".env",".git/private",".pocketcode_x"))NativeKit.write(new File(root,rel),"sample");
            Files.createSymbolicLink(new File(root,"link.svg").toPath(),outside.toPath());
            List<String> all=FileMentions.listProjectFiles(root,100);Set<String> output=Collections.singleton("out/b.png"),open=new HashSet<>();
            ok(all.size()==4&&!all.contains("link.svg"),"filtered project scan");
            ok(WorkspaceFiles.visible(all,output,open,0,"").equals(Arrays.asList("out/","root.txt")),"collapsed directory tree");
            open.add("out/");ok(WorkspaceFiles.visible(all,output,open,0,"").size()==5,"expand one directory");
            ok(WorkspaceFiles.visible(all,output,open,0,"a.svg").equals(Collections.singletonList("out/A.SVG")),"case insensitive file name match");
            ok(WorkspaceFiles.visible(all,output,open,1,"").equals(Collections.singletonList("out/b.png")),"current-turn intersection with project files");
            ok(WorkspaceFiles.visible(all,output,open,2,"").size()==3,"preview quick view filters svg html png");
            for(String path:Arrays.asList("out/A.SVG","out/demo.html","out/b.png"))ok(WorkspaceFiles.resolve(root,path).isFile(),"preview "+path);
            for(String path:Arrays.asList("../x","/data/private",".git/private",".env","link.svg","out/../root.txt","out//b.png",".pocketcode_x","file:///etc/passwd","out/","out/%2e%2e/root.txt")){
                boolean rejected=false;try{WorkspaceFiles.resolve(root,path);}catch(IOException e){rejected=true;}ok(rejected,"reject "+path);
            }
            try{WorkspaceFiles.resolve(root,"out/missing.svg");throw new AssertionError("missing preview");}
            catch(FileNotFoundException ex){ok("out/missing.svg".equals(ex.getMessage()),"missing preview retains project-relative name");}
            for(String invalid:Arrays.asList("../gone.html","link.svg",".env","out")){
                try{WorkspaceFiles.resolve(root,invalid);throw new AssertionError(invalid);}
                catch(IOException ex){ok(!(ex instanceof FileNotFoundException),"invalid or restricted path stays distinct from missing file: "+invalid);}
            }
            ok(WorkspaceFiles.local("https","pocketcode.local")&&!WorkspaceFiles.local("http","pocketcode.local")&&!WorkspaceFiles.local("https","pocketcode.local:443")&&!WorkspaceFiles.local("https","evil@pocketcode.local"),"strict preview origin");
        }finally{outside.delete();}
    }
    public static void main(String[] args)throws Exception{
        File root=Files.createTempDirectory("pc074").toFile();try{
            history(new File(root,"history"));trace();batch();workspace(new File(root,"project"));
            ok("codex_cli_rs".equals(J.s(J.object(NativeRpc.identity(),"clientInfo"),"name")),"native originator");
            System.out.println(J.obj("checks",checks.size(),"names",new JSONArray(checks)).toString(2));
        }finally{Workspaces.purgeStage(root);}
    }
}
