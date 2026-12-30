package dev.spike.codex;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.json.*;
public final class SmokeHandoff {
    static final Set<String> names=new LinkedHashSet<>();
    static void ok(boolean value,String label){if(!value||!names.add(label))throw new AssertionError(label);}
    interface Test {void run() throws Exception;}
    static void denied(Test test,String label)throws Exception{
        try{test.run();throw new AssertionError(label);}catch(IOException expected){ok(true,label);}
    }
    public static void main(String[] args)throws Exception{
        Path temp=Files.createTempDirectory("handoff162");
        try {
            File root=Files.createDirectory(temp.resolve("workspace")).toFile();
            ProjectRules rules=new ProjectRules(root,false,"");
            JSONArray actions=new JSONArray();
            for(int i=0;i<93;i++)actions.put(J.obj("step","部署检查".repeat(24)+i,"status","inProgress"));
            String plan=TurnTools.plan(actions);
            ok(plan.split("\n").length==93 && plan.endsWith("92\n") && plan.length()>3200,"all plan steps and text");
            SessionState s=new SessionState();
            String goal="甲".repeat(4500)+"起点",latest="乙".repeat(3500)+"最近要求",answer="丙".repeat(6300)+"回复末尾";
            s.rows.put("g",new SessionState.Row("你",goal));
            s.rows.put("r",new SessionState.Row("你",latest));
            s.rows.put("p",new SessionState.Row("计划",plan));
            s.rows.put("a",new SessionState.Row("回复",answer));
            s.rows.put("t",new SessionState.Row("本机","PRIVATE_TERMINAL"));
            for(int i=0;i<240;i++)s.trace("t").add("路径/source_"+i+".txt");
            String body=TurnTools.handoff(s,"demo");
            ok(body.contains(goal)&&body.contains(latest),"complete goal and latest");
            ok(body.contains(answer)&&body.contains(plan),"complete reply and plan");
            ok(body.contains("路径/source_239.txt")&&!body.contains("已截断")&&!body.contains("PRIVATE_TERMINAL"),"files intact terminal excluded");
            String limit="🌐".repeat(2)+"文".repeat(31998);
            ok(Handoff.prepare(limit,rules,t->true).equals(limit),"32000 Unicode code points inline");
            Outbox box=new Outbox();
            ok(box.offer(limit,Outbox.Mode.QUEUE)!=null && box.offer(limit+"x",Outbox.Mode.QUEUE)==null,
                    "outbox follows Unicode boundary");
            Path folder=root.toPath().resolve(".pocketcode");
            ok(!Files.exists(folder),"inline no file");
            denied(()->Handoff.prepare(limit+"x",rules,t->!t.contains("x")),"reject before write");
            denied(()->Handoff.prepare(limit+"x",new ProjectRules(root,true,""),t->true),"Plan forbids file");
            denied(()->Handoff.prepare(limit+"x",new ProjectRules(root,false,ProjectRules.encode("","",".pocketcode/**","")),t->true),"protected path");
            ok(!Files.exists(folder),"rejections create nothing");
            String ref=Handoff.prepare(limit+"末",rules,t->true);
            File only=folder.toFile().listFiles()[0];
            ok(ref.contains(only.getCanonicalPath()) && ref.contains("32001") && ref.length()<1000,"absolute path and synopsis");
            ok(Files.readString(only.toPath()).equals(limit+"末"),"boundary exact UTF-8");
            String real=body+"\n@terminal @diff\n"+"资料".repeat(25000)+"\nEND\n";
            ref=Handoff.prepare(real,rules,t->true);
            ok(folder.toFile().listFiles().length==2,"unique file no overwrite");
            File target=null;
            for(File f:folder.toFile().listFiles())if(ref.contains(f.getAbsolutePath()))target=f;
            ok(target!=null && Files.readString(target.toPath()).equals(real),"edited text byte exact");
            ok(ContextInput.prepare(ref,null,root,"private",true).equals(ref),"literal reference");
            Files.writeString(folder.resolve("user.md"),"keep");
            ok(Handoff.clear(rules)>0 && Files.readString(folder.resolve("user.md")).equals("keep")
                    && !only.exists() && !target.exists(),"clean only generated files");
            Files.delete(folder.resolve("user.md"));Handoff.clear(rules);
            ok(!Files.exists(folder),"empty directory removed");
            Files.createSymbolicLink(folder,temp);
            denied(()->Handoff.prepare(real,rules,t->true),"reject linked directory");
            denied(()->Handoff.clear(rules),"never clean link target");
            Files.delete(folder);
            String content="a".repeat(11997)+"END";
            Files.writeString(root.toPath().resolve("text.md"),content);
            ok(ContextInput.expand("@text.md",null,root).endsWith(content),"12000 inline");
            Files.writeString(root.toPath().resolve("text.md"),content+"x");
            String path=ContextInput.expand("@text.md",null,root);
            ok(path.contains("仅引用路径")&&!path.contains("已截断")&&!path.contains("aaaa"),"12001 path only");
            ok(ContextInput.expand("@text.md:L1-L1",null,root).contains("仅引用路径"),"oversized range kept literal");
            System.out.println(J.obj("checks",names.size(),"names",new JSONArray(names),"providerTraffic",false));
        }finally{try(java.util.stream.Stream<Path> paths=Files.walk(temp)){
            for(Path p:paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new))Files.delete(p);
        }}
    }
}
