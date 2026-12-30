package dev.spike.codex;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.json.JSONArray;

/** Uses private throwaway projects and a real Git process. No framework calls or network. */
public final class SmokeCleanup {
    private static final List<String> passed=new ArrayList<>();
    private static void check(boolean ok,String label) {
        if(!ok || passed.contains(label))throw new AssertionError(label);
        passed.add(label);
    }
    interface Attempt {void run()throws Exception;}
    private static void denied(String reason,Attempt work)throws Exception {
        try {work.run();throw new AssertionError(reason);}
        catch(IOException blocked){check(true,reason);}
    }
    private static File write(File root,String path,String value)throws Exception {
        File file=new File(root,path);
        NativeKit.dir(file.getParentFile());
        Files.writeString(file.toPath(),value);
        return file;
    }
    private static void cleanup(File temp)throws Exception {
        NativeKit kit=new NativeKit(temp,temp,temp,null);
        File root=kit.project("Alpha"), other=kit.project("Beta");
        File scratch=NativeKit.dir(kit.temp),download=new File(temp,"Download");
        ProjectRules open=new ProjectRules(root,false,"");
        ProjectRules rules=new ProjectRules(root,false,ProjectRules.encode("","","src/**/keep.txt\nout/final.apk",""));
        File apk=write(root,"out/final.apk","test");
        File archive=write(root,"out/sub/demo.zip","12345");
        File src=write(root,"src/class/keep.txt","protected");
        List<WorkspaceCleanup.Artifact> items=WorkspaceCleanup.outputs(root);
        check(items.size()==2 && items.stream().anyMatch(i->i.path.equals("out/sub/demo.zip")
                && i.bytes==archive.length() && i.modified==archive.lastModified()),"out names sizes and dates");
        Downloads.Publisher sink=file->new Downloads.Saved(Downloads.legacy(download,file).getName(),null);
        Downloads.Saved first=Downloads.export(root,scratch,"out/final.apk",Set.of(),null,false,sink);
        check(apk.exists() && first.cleanup.isEmpty() &&
                Files.readString(new File(download,"PocketCode/final.apk").toPath()).equals("test"),"opt-out preserves original after download");
        Downloads.Saved protectedCopy=Downloads.export(root,scratch,"out/final.apk",Set.of(),rules,false,sink);
        check(apk.exists() && protectedCopy.cleanup.contains("保留"),"export respects protected output");
        denied("failed export keeps input",()->Downloads.export(root,scratch,"out/final.apk",Set.of(),open,false,
                file->{throw new IOException();}));
        check(apk.exists(),"failed publish preserves file");
        Downloads.export(root,scratch,"out/final.apk",Set.of(),open,false,file->{
            long time=apk.lastModified();
            Files.writeString(apk.toPath(),"next");
            apk.setLastModified(time);
            return sink.write(file);
        });
        check(Files.readString(apk.toPath()).equals("next"),"same-size replacement preserved");
        Downloads.Saved saved=Downloads.export(root,scratch,"out/final.apk",Set.of(),open,false,sink);
        check(!apk.exists() && saved.cleanup.contains("已删除")
                && Files.readString(new File(download,"PocketCode/"+new File(saved.path).getName()).toPath()).equals("next"),
                "successful export removes identical original");
        Downloads.export(root,scratch,"src/class/keep.txt",Set.of(),open,false,sink);
        check(src.exists(),"source never auto deleted");
        check(WorkspaceCleanup.delete(open,"out/sub/demo.zip")==5 && !archive.exists(),"delete artifact");
        File a=write(root,"src/a.txt","aa");
        denied("protected child stops recursive deletion",()->WorkspaceCleanup.delete(rules,"src/"));
        check(a.exists() && src.exists(),"protected tree remains intact");
        denied("traversal rejected",()->WorkspaceCleanup.delete(open,"../Beta"));
        denied("project root rejected",()->WorkspaceCleanup.delete(open,"/"));
        denied("plan rejected",()->WorkspaceCleanup.delete(new ProjectRules(root,true,""),"src/a.txt"));
        File foreign=write(other,"original","other");
        Path link=Files.createSymbolicLink(new File(root,"link").toPath(),other.toPath());
        denied("directory link rejected",()->WorkspaceCleanup.delete(open,"link/"));
        check(WorkspaceCleanup.delete(open,"src/a.txt")==2 && !a.exists(),"delete source file");
        check(WorkspaceCleanup.delete(open,"src/")==9 && !src.exists(),"delete nested source tree");
        check(FileMentions.scan(root,100).emptyDirs.contains("out/sub/"),"empty folder listed");
        check(WorkspaceCleanup.delete(open,"out/sub/")==0 && !archive.getParentFile().exists(),"empty folder removed");
        File keep=write(scratch,"imgs/img-123-abcdef.png","draft");
        File stale=write(scratch,"imgs/img-234-abcdef.jpg","old");
        File shot=write(scratch,"imgs/img-inspect-"+UUID.randomUUID()+".webp","image");
        File savedDraft=write(scratch,"imgs/img-345-abcdef.png","another");
        File unrelated=write(scratch,"imgs/other.png","keep");
        write(kit.history,"a".repeat(32)+".json",J.obj("images121",J.arr(savedDraft.getName())).toString());
        Set<String> drafts=new HashSet<>(List.of(keep.getPath()));
        WorkspaceCleanup.preserveDrafts(kit.history,"current",drafts,scratch);
        write(root,"out/final.apk","copy");
        denied("bulk clear respects protection",()->WorkspaceCleanup.clear(rules,scratch,drafts));
        check(WorkspaceCleanup.clear(open,null,drafts)==4 && shot.exists() && apk.getParentFile().isDirectory(),
                "empty out keeps directory and images");
        write(root,"out/folder/old","old");
        check(WorkspaceCleanup.clear(open,scratch,drafts)==11 && !shot.exists() && !stale.exists()
                && apk.getParentFile().list().length==0,"clear nested outputs and private screenshots");
        check(keep.exists() && savedDraft.exists() && unrelated.exists(),"current and saved drafts retained");

        File data=write(root,"file.txt","before".repeat(1000));
        check(ImportLog.document(kit,data),"record imported file");
        File receipt=ImportLog.file(kit,root);
        Workspaces w=new Workspaces(kit,Smoke080::hostGit);
        ShadowGit repo=w.shadow(root);
        String old=repo.save("first","");
        String oldId=repo.revision(old);
        write(root,"file.txt","last");
        String latest=repo.save("last","");
        String broken=ShadowGit.PREFIX+(System.currentTimeMillis()+5000);
        repo.git("update-ref",broken,repo.git("rev-parse",latest+"^{tree}").trim());
        long before=ShadowGit.bytes(repo.dir);
        long freed=repo.compact();
        check(repo.list().size()==1 && repo.list().get(0).ref.equals(latest),"retain newest healthy checkpoint");
        check(freed==Math.max(0,before-ShadowGit.bytes(repo.dir)) && repo.run("cat-file","-e",oldId).code!=0,
                "old objects physically reclaimed");
        check(repo.git("show",latest+":file.txt").equals("last") && !new File(root,".git").exists(),"healthy snapshot still readable");
        denied("active project blocked",()->WorkspaceCleanup.removeProject(kit,open,"Alpha",true));
        check(WorkspaceCleanup.removeProject(kit,open,"Alpha",false).next.equals("Beta"),"switch to remaining project");
        check(!root.exists() && !repo.dir.exists() && !receipt.exists() && !Files.exists(link,LinkOption.NOFOLLOW_LINKS),
                "project shadow and receipt gone");
        check(foreign.exists(),"never follow project symlink");
        File idle=kit.project("Idle");
        write(idle,"small","123");
        check(WorkspaceCleanup.removeProject(kit,new ProjectRules(idle,false,""),"Beta",true).bytes==3 && !idle.exists(),
                "allow unrelated idle project");
        WorkspaceCleanup.Removed last=WorkspaceCleanup.removeProject(kit,new ProjectRules(other,false,""),"Beta",false);
        check(!other.exists() && WorkspaceCleanup.projects(kit).equals(List.of(last.next))
                && new File(kit.projects,last.next).list().length==0,"empty fallback after last project");
    }

    public static void main(String[] args)throws Exception {
        File d=Files.createTempDirectory("clean-").toFile().getCanonicalFile();
        try {
            cleanup(d);
            System.out.println(J.obj("checks",passed.size(),"names",new JSONArray(passed),"providerTraffic",false));
        } finally {Workspaces.purgeStage(d);}
    }
}
