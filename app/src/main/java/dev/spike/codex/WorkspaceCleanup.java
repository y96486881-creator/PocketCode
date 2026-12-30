package dev.spike.codex;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

/** Deletion is always scoped to an existing project. Never follow links during a traversal. */
final class WorkspaceCleanup {
    static final class Artifact {
        final String path;
        final long bytes, modified;
        Artifact(File root, File file) {
            path = WorkspaceFiles.relative(root,file.getPath());
            bytes = file.length();
            modified = file.lastModified();
        }
    }

    static List<Artifact> outputs(File root) throws IOException {
        File out = Workspaces.inside(root,"out");
        List<Artifact> items = new ArrayList<>();
        if (Files.notExists(out.toPath(),LinkOption.NOFOLLOW_LINKS)) return items;
        FileMentions.Scan scan = FileMentions.scan(out, Workspaces.MAX_FILES);
        if (scan.incomplete || scan.limited) throw new IOException("产物过多或目录不可读，请从文件浏览检查");
        for (String rel : scan.files)
            items.add(new Artifact(root, WorkspaceFiles.resolve(root,"out/"+rel)));
        items.sort(Comparator.comparingLong((Artifact a)->a.modified).reversed().thenComparing(a->a.path));
        return items;
    }

    private static void canonical(File f) throws IOException {
        if (!f.equals(f.getCanonicalFile()) || Files.isSymbolicLink(f.toPath()))
            throw new IOException("路径发生变化，已停止删除");
    }

    // Check all descendants before deleting even one item. Files added afterwards make
    // directory deletion fail instead of being implicitly included in the confirmation.
    private static final class Plan extends SimpleFileVisitor<Path> {
        private final List<Path> order = new ArrayList<>();
        private final ProjectRules rules;
        private final boolean project;
        private final Path keep;
        Plan(ProjectRules rules, boolean project, File keep) {
            this.rules=rules;
            this.project=project;
            this.keep=keep==null?null:keep.toPath();
        }

        private void check(Path p) throws IOException {
            if (rules==null || p.equals(rules.root.toPath())) return;
            Path relative=rules.root.toPath().relativize(p);
            if (!relative.startsWith("..") && (project ? rules.permits(relative) : rules.writable(relative.toString())))
                return;
            throw new IOException("目录含受保护路径或链接，未删除");
        }
        @Override public FileVisitResult preVisitDirectory(Path p,BasicFileAttributes attrs) throws IOException {
            check(p);
            return FileVisitResult.CONTINUE;
        }
        @Override public FileVisitResult postVisitDirectory(Path p,IOException error) throws IOException {
            if (error!=null) throw error;
            if (!p.equals(keep)) order.add(p);
            return FileVisitResult.CONTINUE;
        }
        @Override public FileVisitResult visitFile(Path p,BasicFileAttributes attrs) throws IOException {
            check(p);
            order.add(p);
            return FileVisitResult.CONTINUE;
        }
        void include(File f) throws IOException {
            canonical(f);
            if (!Files.notExists(f.toPath(),LinkOption.NOFOLLOW_LINKS)) Files.walkFileTree(f.toPath(),this);
        }
        long execute() throws IOException {
            long bytes=0;
            for (Path p : order) {
                canonical(p.getParent().toFile());
                BasicFileAttributes a=WorkspaceMove.attrs(p.toFile());
                Files.delete(p);
                if (a.isRegularFile()) bytes+=a.size();
            }
            return bytes;
        }
    }

    static long delete(ProjectRules rules,String path) throws IOException {
        if (path.endsWith("/")) path=path.substring(0,path.length()-1);
        File f=Workspaces.inside(rules.root,path);
        if (f==null || !f.exists() || !rules.writable(path)) throw new IOException("路径受保护或文件已不存在");
        Plan plan=new Plan(rules,false,null);
        plan.include(f);
        return plan.execute();
    }

    static void preserveDrafts(File history,String active,Set<String> images,File temp) throws IOException {
        File[] files=history.listFiles();
        if(files==null && history.exists())throw new IOException("无法核对历史草稿");
        if(files==null)return;
        for(File f:files) {
            if(!f.getName().matches("[a-f0-9]{32}[.]json") || f.getName().equals(active+".json")) continue;
            try {
                org.json.JSONObject session=HistoryStore.read(f);
                Outbox box=new Outbox();
                box.restore(J.array(session,"outbox121"));
                File dir=new File(temp,"imgs");
                for(String name:box.attachments())images.add(new File(dir,name).getPath());
                org.json.JSONArray staged=J.array(session,"images121");
                for(int i=0;i<staged.length();i++)images.add(new File(new File(temp,"imgs"),staged.optString(i)).getPath());
            } catch(Exception bad) {
                // Older oversized or damaged JSON may still own images. Stream plain
                // cache basenames with overlap, without parsing the entire conversation.
                if(!Files.isRegularFile(f.toPath(),LinkOption.NOFOLLOW_LINKS)) continue;
                File dir=new File(temp,"imgs");
                try(InputStream in=Files.newInputStream(f.toPath(),LinkOption.NOFOLLOW_LINKS)) {
                    byte[] buf=new byte[32768];
                    String carry="";
                    for(int n;(n=in.read(buf))!=-1;) {
                        String text=carry+new String(buf,0,n,java.nio.charset.StandardCharsets.ISO_8859_1);
                        java.util.regex.Matcher match=Outbox.IMAGE.matcher(text);
                        while(match.find()) images.add(new File(dir,match.group()).getPath());
                        carry=text.substring(Math.max(0,text.length()-256));
                    }
                } catch(IOException unreadable) {
                    // No safe ownership inference. Other cleanup (out/ and logs) can proceed.
                    File[] all=dir.listFiles();
                    if(all!=null) for(File image:all) images.add(image.getPath());
                }
            }
        }
    }

    static long clear(ProjectRules rules,File temp,Collection<String> draft) throws IOException {
        File out=Workspaces.inside(rules.root,"out");
        if (out.exists() && !out.isDirectory()) throw new IOException("产物目录异常");
        Plan outputs=new Plan(rules,false,out);
        outputs.include(out);
        Plan images=new Plan(null,false,null);
        if (temp!=null) {
            File dir=new File(temp,"imgs");
            canonical(dir);
            File[] files=dir.listFiles();
            if (files==null && dir.exists()) throw new IOException("无法读取临时图片");
            if (files!=null) for (File f:files) {
                if (f.getName().matches("img-([0-9]+-[a-f0-9]{6}[.](jpg|webp|png)|inspect-[a-f0-9-]{36}[.]webp)")
                        && Files.isRegularFile(f.toPath(),LinkOption.NOFOLLOW_LINKS)
                        && !draft.contains(f.getPath())) images.include(f);
            }
        }
        return outputs.execute()+images.execute()+(temp==null?0:ToolSwap.maintain(temp,true));
    }

    static List<String> projects(NativeKit kit) throws IOException {
        File[] children=kit.checkedProjects().listFiles();
        if (children==null) throw new IOException("无法读取工作区");
        List<String> names=new ArrayList<>();
        for (File f:children) if (f.getName().matches("[\\p{L}0-9_ -]{1,54}")
                && Files.isDirectory(f.toPath(),LinkOption.NOFOLLOW_LINKS)) names.add(f.getName());
        Collections.sort(names);
        return names;
    }

    static final class Removed {
        final String next;
        final long bytes;
        Removed(String next,long bytes) {this.next=next;this.bytes=bytes;}
    }

    static Removed removeProject(NativeKit kit,ProjectRules rules,String current,boolean busy) throws Exception {
        String name=rules.root.getName();
        if (busy && name.equals(current)) throw new IOException("请先停止当前项目的任务");
        List<String> names=projects(kit);
        if (!names.remove(name) || !rules.root.equals(new File(kit.projects,name)) || rules.plan)
            throw new IOException("不能删除此项目");
        synchronized (ShadowGit.lockFor(rules.root)) {
            Plan files=new Plan(rules,true,null);
            files.include(rules.root);
            Plan metadata=new Plan(null,false,null);
            metadata.include(new Workspaces(kit).shadow(rules.root).dir);
            metadata.include(ImportLog.file(kit,rules.root));
            String next=current;
            if (name.equals(current)) {
                next=names.isEmpty()?(name.equals("默认项目")?"新项目":"默认项目"):names.get(0);
                kit.project(next);
            }
            long bytes=metadata.execute()+files.execute();
            return new Removed(next,bytes);
        }
    }
    private WorkspaceCleanup(){}
}
