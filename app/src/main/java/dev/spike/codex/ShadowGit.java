package dev.spike.codex;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Independent repository per canonical workspace. Never opens the user's index for writing. */
final class ShadowGit {
    static final String VERIFIED="refs/pocketcode/verified/";
    static final String PREFIX = "refs/pocketcode/turns/";
    static final int MAX_FILE = 4 << 20, KEEP = 50;
    static final long BUDGET = 256L << 20;
    // All instances for one real workspace, including cleanup, share this monitor.
    // The map holds neither the key nor the monitor strongly after its last user exits.
    private static final Map<File,java.lang.ref.WeakReference<File>> locks=new WeakHashMap<>();
    static synchronized Object lockFor(File root) {
        File key=new File(RunRegistry.directory(root));
        java.lang.ref.WeakReference<File> ref=locks.get(key);
        File existing=ref==null?null:ref.get();
        if(existing!=null)return existing;
        locks.put(key,new java.lang.ref.WeakReference<>(key));
        return key;
    }
    private final Object lock;
    final File root, dir;
    private final Workspaces.GitRunner runner;
    private final Map<String,String> env = new HashMap<>();

    ShadowGit(File base, File root, Workspaces.GitRunner runner) throws Exception {
        this.root = root;
        lock=lockFor(root);
        this.runner = runner;
        if (!root.equals(root.getCanonicalFile()) || !root.isDirectory())
            throw new IOException("工作区已变更");
        String key = RuntimeLayer.hash(root.getPath().getBytes(StandardCharsets.UTF_8));
        dir = new File(new File(base, "shadow-140"), key);
        if (dir.toPath().startsWith(root.toPath())) throw new IOException("快照目录与工作区重叠");
        env.put("GIT_DIR", dir.getPath());
        env.put("GIT_WORK_TREE", root.getPath());
        env.put("GIT_INDEX_FILE", new File(dir,"index").getPath());
        env.put("GIT_CONFIG_NOSYSTEM","1");
        env.put("GIT_CONFIG_GLOBAL","/dev/null");
        env.put("GIT_ATTR_NOSYSTEM","1");
        env.put("GIT_CONFIG_COUNT","5");
        String[] keys = {"core.hooksPath","core.quotePath","gc.auto","core.logAllRefUpdates","core.autocrlf"};
        String[] values = {"/dev/null","false","0","false","false"};
        for (int i=0;i<keys.length;i++) {
            env.put("GIT_CONFIG_KEY_"+i,keys[i]);
            env.put("GIT_CONFIG_VALUE_"+i,values[i]);
        }
        for (String k : Arrays.asList("AUTHOR","COMMITTER")) {
            env.put("GIT_"+k+"_NAME","PocketCode");
            env.put("GIT_"+k+"_EMAIL","shadow@pocketcode.local");
        }
    }

    private void prepare() throws Exception {
        RuntimeLayer.privateDir(dir);
        if (!new File(dir,"HEAD").isFile()) git("init","-q");
        NativeKit.putIfChanged(new File(dir,"info/exclude"),
                ".git/\n.pocketcode/\n.venv/\nnode_modules/\nbuild/\nout/\n.gradle/\n__pycache__/\n.pytest_cache/\n".getBytes(StandardCharsets.UTF_8));
        NativeKit.putIfChanged(new File(dir,"info/attributes"),
                "* -text -filter -ident -working-tree-encoding -eol\n".getBytes(StandardCharsets.UTF_8));
    }

    void compareWith(File objects) {
        env.put("GIT_ALTERNATE_OBJECT_DIRECTORIES",objects.getPath());
    }

    NativeKit.Result run(String... args) throws Exception {
        return runner.exec(root,env,args);
    }

    String git(String... args) throws Exception {
        NativeKit.Result r=run(args);
        if (r.code!=0) throw new IOException(Workspaces.gitReason(args[0],r));
        return r.output;
    }

    static boolean valid(String ref) {
        return ref!=null && ref.matches("refs/pocketcode/turns/[0-9]{10,16}");
    }

    static boolean green(String ref) {
        return ref!=null && ref.matches("refs/pocketcode/verified/[0-9]{10,16}");
    }

    String latestVerified() throws Exception {
        synchronized(lock) {
            if(!new File(dir,"HEAD").isFile())return "";
            String ref=git("for-each-ref","--count=1","--sort=-refname","--format=%(refname)",VERIFIED).trim();
            return green(ref)?ref:"";
        }
    }

    String verify(String saved,StopHook gate) throws Exception {
        synchronized(lock) {
            if(!gate.passed || gate.cancelled() || !valid(saved)) throw new IOException("校验尚未通过");
            String commit=revision(saved);
            if(!git("rev-parse",commit+"^{tree}").trim().equals(capture()) || gate.cancelled())
                throw new IOException("校验期间项目发生变化，未标绿");
            String[] prior=git("for-each-ref","--sort=-refname","--format=%(refname)",VERIFIED).split("\n");
            long last=green(prior[0])?Long.parseLong(prior[0].substring(VERIFIED.length())):0;
            String ref=VERIFIED+Math.max(last+1,System.currentTimeMillis());
            git("update-ref",ref,commit);
            for(int i=KEEP-1;i<prior.length;i++) if(green(prior[i]))git("update-ref","-d",prior[i]);
            return ref;
        }
    }

    void restoreGreen(String expected,ProjectRules rules) throws Exception {
        synchronized(lock) {
            if(rules.plan || !green(expected) || !expected.equals(latestVerified()))
                throw new IOException("绿灯基线已变化，请刷新改动");
            restore(expected,rules);
        }
    }

    String revision(String ref) throws Exception {
        if (!valid(ref) && !green(ref)) throw new IOException("检查点标识无效");
        return git("rev-parse","--verify",ref+"^{commit}").trim();
    }

    List<Workspaces.Checkpoint> list() throws Exception {
        synchronized (lock) {
            if (!new File(dir,"HEAD").exists()) return Collections.emptyList();
            return Workspaces.listCheckpointsWith(root,(cwd,ignored,args)->run(args));
        }
    }

    static boolean excluded(String path) {
        for (String part : path.split("/")) {
            if (part.equals(".pocketcode") || Workspaces.omit(part) || part.equalsIgnoreCase("out") || part.equalsIgnoreCase("build")
                    || part.equals("__pycache__") || part.equals(".pytest_cache")) return true;
        }
        return false;
    }

    String capture() throws Exception {
        synchronized (lock) {
            prepare();
            // Discover eligible files against an empty index, even when a formerly tracked
            // path has just become ignored. The real project index is never involved.
            Map<String,String> scan = new HashMap<>(env);
            scan.put("GIT_INDEX_FILE",new File(dir,"scan-"+UUID.randomUUID()).getPath());
            NativeKit.Result result = runner.exec(root,scan,"ls-files","--others","--exclude-standard","-z","--",".");
            if (result.code!=0) throw new IOException(Workspaces.gitReason("ls-files",result));
            String files=result.output;
            Set<String> prior = new HashSet<>();
            if (new File(dir,"index").isFile())
                for (String path:git("ls-files","--cached","-z").split("\0"))
                    if (!path.isEmpty()) prior.add(path);
            File paths=File.createTempFile("paths-", ".nul",dir);
            long bytes=0;
            int count=0;
            try {
                try (OutputStream out=new BufferedOutputStream(new FileOutputStream(paths))) {
                    for (String rel:files.split("\0")) {
                        if (rel.isEmpty() || excluded(rel) || rel.endsWith("/")) continue;
                        File f=new File(root,rel);
                        if (!Files.isRegularFile(f.toPath(),LinkOption.NOFOLLOW_LINKS)
                                || f.length()>MAX_FILE) continue;
                        if (rel.contains("\uFFFD") || Workspaces.inside(root,rel)==null)
                            throw new IOException("无法安全记录路径");
                        if (++count>Workspaces.MAX_FILES || (bytes+=f.length())>Workspaces.MAX_TOTAL)
                            throw new IOException("快照超过 12000 文件或 192 MiB");
                        prior.remove(rel);
                        out.write(rel.getBytes(StandardCharsets.UTF_8));
                        out.write(0);
                    }
                }
                if (dir.getUsableSpace()<bytes+(32L<<20)) throw new IOException("快照可用空间不足");
                // Git can use its stat cache unless old paths must be dropped. Rebuild in
                // that case so deletions, size limits and changed ignore rules all apply.
                if (!prior.isEmpty()) git("read-tree","--empty");
                if (count>0) git("--literal-pathspecs","add","-f","--pathspec-from-file="+paths,"--pathspec-file-nul");
                return git("write-tree").trim();
            } finally { Files.deleteIfExists(paths.toPath()); }
        }
    }

    String saveAutomatic(String label) throws Exception {
        return save(label,"",true);
    }

    String save(String label,String preserve) throws Exception {
        return save(label,preserve,false);
    }

    private String save(String label,String preserve,boolean reuse) throws Exception {
        synchronized (lock) {
            String tree=capture();
            List<Workspaces.Checkpoint> prior=list();
            if (reuse && !prior.isEmpty() && tree.equals(prior.get(0).tree))
                return prior.get(0).ref;
            String commit=git("commit-tree",tree,"-m",SessionState.head(J.clean(label).replace('\n',' '),60)).trim();
            long now=Math.max(System.currentTimeMillis(),prior.isEmpty()?0:prior.get(0).time+1);
            String ref=PREFIX+now;
            git("update-ref",ref,commit);
            int n=prior.size()+1;
            for (int i=prior.size()-1;i>=0 && n>KEEP;i--) {
                if (preserve.equals(prior.get(i).ref)) continue;
                git("update-ref","-d",prior.get(i).ref);
                n--;
            }
            File ticks=new File(dir,"ticks");
            int tick=ticks.isFile()?Integer.parseInt(NativeKit.readFile(ticks,12)):0;
            NativeKit.write(ticks,String.valueOf((tick+1)%10));
            if (tick==9 || bytes(dir)>BUDGET) {
                gc();
                if (bytes(dir)>BUDGET) {
                    for (int i=prior.size()-1;i>=0 && n>2;i--) {
                        String old=prior.get(i).ref;
                        if (old.equals(preserve)) continue;
                        git("update-ref","-d",old);
                        n--;
                    }
                    gc();
                }
            }
            return ref;
        }
    }

    static long bytes(File file) throws IOException {
        if (Files.isSymbolicLink(file.toPath())) throw new IOException("快照目录异常");
        if (!file.isDirectory()) return file.length();
        long n=0;
        File[] files=file.listFiles();
        if (files==null) throw new IOException("无法统计快照");
        for (File f:files) n+=bytes(f);
        return n;
    }

    long compact() throws Exception {
        synchronized (lock) {
            if (!dir.exists()) return 0;
            if (!dir.equals(dir.getCanonicalFile())) throw new IOException("快照目录异常");
            long before=bytes(dir);
            String[] refs=git("for-each-ref","--sort=-refname","--format=%(refname)",PREFIX).split("\n");
            String keep=null;
            for (String ref:refs) {
                if (!valid(ref)) continue;
                // Walk the candidate's graph independently, so a broken newer tree does
                // not prevent retaining an older, complete checkpoint.
                NativeKit.Result graph=run("rev-list","--objects","--missing=print",ref+"^{commit}");
                if (graph.code==0 && !graph.output.startsWith("?") && !graph.output.contains("\n?")) {
                    keep=ref;
                    break;
                }
            }
            if (keep==null) throw new IOException("未找到健康检查点，已保留原仓库");
            git("read-tree",keep);
            for (String ref:refs) if (valid(ref) && !ref.equals(keep)) git("update-ref","-d",ref);
            git("reflog","expire","--expire=now","--all");
            gc();
            revision(keep);
            return Math.max(0,before-bytes(dir));
        }
    }

    void gc() throws Exception {
        synchronized (lock) { git("gc","--prune=now"); }
    }

    String diff(String before,String after) throws Exception {
        return git("diff","--no-color","--no-renames","--no-ext-diff","--no-textconv",
                revision(before),revision(after),"--",".");
    }

    // Apply the same current ignore policy even to tracked files absent from disk.
    Set<String> filtered(String base,Collection<String> candidates,boolean absent) throws Exception {
        Set<String> skipped=new LinkedHashSet<>();
        List<String> batch=new ArrayList<>();
        int chars=0;
        for(String path:candidates) {
            if(path.isEmpty()) continue;
            File file=new File(root,path);
            if(excluded(path) || path.startsWith(":") || path.contains("\n") || path.contains("\t")
                    || path.contains("\"") || path.contains("\\") || path.contains("\uFFFD")
                    || file.exists() && (absent || !file.isFile() || file.length()>MAX_FILE)
                    || Files.isSymbolicLink(file.toPath())) {
                skipped.add(path);
                continue;
            }
            batch.add(path);
            if((chars+=path.length())>=16000 || batch.size()>=128) {
                ignored(batch,skipped);
                batch.clear();
                chars=0;
            }
        }
        if(!batch.isEmpty()) ignored(batch,skipped);
        if(!candidates.isEmpty()) {
            for(String line:git("ls-tree","-rlz",base).split("\0")) {
                int tab=line.indexOf('\t');
                if(tab<0) continue;
                String path=line.substring(tab+1);
                if(!candidates.contains(path)) continue;
                String[] attrs=line.substring(0,tab).trim().split("\\s+");
                if(!attrs[0].startsWith("100") || Long.parseLong(attrs[3])>MAX_FILE) skipped.add(path);
            }
        }
        return skipped;
    }

    private void ignored(List<String> batch,Set<String> skipped) throws Exception {
        // GitRunner has no stdin. Query in batches using core.quotePath=false and
        // literal, newline-free names; ambiguous paths are never offered for undo.
        List<String> args=new ArrayList<>(Arrays.asList("check-ignore","--no-index","--"));
        args.addAll(batch);
        NativeKit.Result result=run(args.toArray(new String[0]));
        if(result.code!=0 && result.code!=1) throw new IOException(Workspaces.gitReason("check-ignore",result));
        for(String path:result.output.split("\n")) if(!path.isEmpty()) skipped.add(path);
    }

    // Against a disposable index seeded with exactly the requested tree. A
    // background checkpoint may already have replaced the persistent shadow index.
    String live(String base) throws Exception {
        synchronized(lock) {
            prepare();
            String saved=env.get("GIT_INDEX_FILE");
            File index=new File(dir,"live-"+UUID.randomUUID());
            env.put("GIT_INDEX_FILE",index.getPath());
            try {
                git("read-tree",base);
                Set<String> names=new LinkedHashSet<>(Arrays.asList(git("diff","--no-renames",
                        "--name-only","-z",base,"--",".").split("\0")));
                names.remove("");
                Set<String> skipped=filtered(base,names,false);
                List<String> args=new ArrayList<>(Arrays.asList("--literal-pathspecs","diff",
                        "--no-renames","--no-ext-diff","--no-textconv","--no-color",base,"--"));
                StringBuilder patch=new StringBuilder();
                if(!skipped.isEmpty())patch.append("未纳入快照 · ").append(String.join("、",skipped)).append('\n');
                int start=args.size(),chars=0;
                for(String path:names) {
                    if(skipped.contains(path))continue;
                    args.add(path);
                    chars+=path.length();
                    if(args.size()-start>=128 || chars>=16000) {
                        patch.append(git(args.toArray(new String[0])));
                        args.subList(start,args.size()).clear();
                        if(patch.length()>160000)break;
                        chars=0;
                    }
                }
                if(args.size()>start)patch.append(git(args.toArray(new String[0])));
                String others=git("ls-files","--others","--exclude-standard","-z","--",".");
                return Workspaces.withNewFiles(root,patch.toString(),others,names,true);
            } finally {
                env.put("GIT_INDEX_FILE",saved);
                Files.deleteIfExists(index.toPath());
            }
        }
    }

    private Set<String> filesAt(String tree) throws Exception {
        return new HashSet<>(Arrays.asList(git("ls-tree","-rz","--name-only",tree).split("\0")));
    }

    private boolean covered(File dir, String path, Set<String> saved) throws IOException {
        if (path.split("/").length > Workspaces.MAX_DEPTH) return false;
        File[] children=dir.listFiles();
        if (children==null || children.length==0) return false;
        for (File child:children) {
            String name=path+"/"+child.getName();
            if (Files.isDirectory(child.toPath(),LinkOption.NOFOLLOW_LINKS)) {
                if (!covered(child,name,saved)) return false;
            } else if (!Files.isRegularFile(child.toPath(),LinkOption.NOFOLLOW_LINKS)
                    || !saved.contains(name)) return false;
        }
        return true;
    }

    private void preflight(String from, String target, ProjectRules rules) throws Exception {
        Set<String> saved=filesAt(from), wanted=filesAt(target);
        Set<String> missing=new LinkedHashSet<>(), types=new LinkedHashSet<>();
        for (String path:wanted) {
            if (path.isEmpty() || saved.contains(path)) continue;
            File f=Workspaces.inside(root,path);
            if (f==null) throw new IOException("快照与受保护路径冲突 · "+path);
            if (f.isDirectory()) {
                if (!covered(f,path,saved)) types.add(path);
            } else if (Files.exists(f.toPath(),LinkOption.NOFOLLOW_LINKS)) missing.add(path);
            for (int i=path.indexOf('/'); i>=0; i=path.indexOf('/',i+1)) {
                String parent=path.substring(0,i);
                if (new File(root,parent).isFile() && !saved.contains(parent)) types.add(parent);
            }
        }
        if (!types.isEmpty() || !missing.isEmpty())
            throw new IOException("还原已中止"+(types.isEmpty()?"":"\n文件与目录类型冲突 · "+String.join("、",types))
                    +(missing.isEmpty()?"":"\n以下文件未纳入保护快照，请先另存 · "+String.join("、",missing)));
        String changes=git("diff","--no-renames","--name-only","-z",from,target,"--",".");
        for (String path:changes.split("\0")) {
            if (path.isEmpty()) continue;
            File f=Workspaces.inside(root,path);
            if (rules!=null && !rules.writable(path) || excluded(path) || f==null
                    || f.isFile() && f.length()>MAX_FILE)
                throw new IOException("快照与受保护路径冲突 · "+path);
        }
    }

    void restore(String ref) throws Exception { restore(ref,null); }

    void restore(String ref,ProjectRules rules) throws Exception {
        synchronized (lock) {
            String target=revision(ref);
            String backup=save("回溯前保护",ref);
            String from=revision(backup);
            preflight(from,target,rules);
            // Two-tree checkout refuses to overwrite untracked files or concurrent edits.
            git("read-tree","-m","-u",from,target);
            if (!git("diff","--no-ext-diff","--no-textconv","--name-only",target,"--",".").isEmpty())
                throw new IOException("还原校验失败，已保留保护快照");
        }
    }
}
