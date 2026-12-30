package dev.spike.codex;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.json.*;

/** Lightweight indexed history catalog supporting per-provider workspace isolation, search, pin, rename, and delete. */
final class HistoryStore {
    static final int MAX_BYTES=32<<20;
    static final class TooLarge extends IOException {
        TooLarge(){super("历史超过 32 MiB，已保留上次可读版本。请导出会话并精简内容或新建会话");}
    }

    private static void write(File file,JSONObject data) throws IOException {
        String json=data.toString();
        if(json==null) throw new IOException("历史序列化失败");
        if(json.length()>MAX_BYTES) throw new TooLarge();
        byte[] bytes=json.getBytes(StandardCharsets.UTF_8);
        if(bytes.length>MAX_BYTES) throw new TooLarge();
        NativeKit.put(file,bytes);
    }

    static final String INDEX_FILE="history_index.json";

    static final class Item {
        final String id;
        final String scope;
        final String project;
        String snippet="";
        String title,thread="",forkedFromId="",parentLocal="";
        int depth;boolean hasChildren;
        long time;
        boolean pinned;
        boolean running;

        Item(String id,String scope,String project,String title,long time,boolean pinned,boolean running) {
            this.id=id;
            this.scope=scope;
            this.project=project;
            this.title=cleanTitle(title);
            this.time=time;
            this.pinned=pinned;
            this.running=running;
        }

        static String cleanTitle(String raw) {
            String t=raw==null?"":J.clean(raw).replace('\n',' ').trim();
            if (t.length()>64) t=t.substring(0,64).trim();
            return t.isEmpty()?"未命名对话":t;
        }

        JSONObject toJson() {
            return J.obj("id",id,"scope",scope,"project",project,"title",title,"time",time,"pinned",pinned,"running",running,"thread",thread,"forkedFromId",forkedFromId,"parentLocal",parentLocal);
        }

        static Item fromJson(JSONObject o) {
            if (o==null) return null;
            String id=J.s(o,"id");
            String scope=J.s(o,"scope");
            String project=J.s(o,"project");
            if (!id.matches("[a-f0-9]{32}") || scope.isEmpty() || project.isEmpty()) return null;
            Item it=new Item(id,scope,project,J.s(o,"title"),o.optLong("time",0L),o.optBoolean("pinned"),o.optBoolean("running"));
            it.thread=J.s(o,"thread");it.forkedFromId=J.s(o,"forkedFromId");it.parentLocal=J.s(o,"parentLocal");return it;
        }
    }

    static JSONObject read(File file)throws IOException,JSONException{
        if(!file.getAbsoluteFile().equals(file.getCanonicalFile())||!Files.isRegularFile(file.toPath(),LinkOption.NOFOLLOW_LINKS)||file.length()>MAX_BYTES)throw new IOException("历史文件异常或超出限制");
        try(InputStream in=Files.newInputStream(file.toPath(),LinkOption.NOFOLLOW_LINKS)){
            return new JSONObject(new String(NativeKit.read(in,MAX_BYTES),StandardCharsets.UTF_8));
        }
    }
    private static File indexFile(File dir) { return new File(dir,INDEX_FILE); }
    private static File sessionFile(File dir,String id) { return new File(dir,id+".json"); }

    private static Map<String,Item> readIndex(File dir) {
        Map<String,Item> map=new LinkedHashMap<>();
        File f=indexFile(dir);
        if (!f.isFile()) return map;
        try {
            JSONObject root=read(f);
            JSONArray arr=J.array(root,"items");
            for (int i=0;i<arr.length();i++) {
                Item it=Item.fromJson(arr.optJSONObject(i));
                if (it!=null) map.put(it.id,it);
            }
        } catch (Exception ignored) { }
        return map;
    }

    private static void writeIndex(File dir,Map<String,Item> map) throws IOException {
        JSONArray arr=new JSONArray();
        for (Item it:map.values()) arr.put(it.toJson());
        write(indexFile(dir),J.obj("version",1,"items",arr));
    }

    /** Backfills index from any legacy 0.3.7 session JSONs on disk and prunes deleted files. */
    static synchronized int syncFromDisk(File dir) {
        if (dir==null) return 0;
        dir.mkdirs();
        Map<String,Item> map=readIndex(dir);
        boolean dirty=false;
        File[] files=dir.listFiles();
        Set<String> onDisk=new HashSet<>();
        if (files!=null) {
            for (File f:files) {
                String name=f.getName();
                if (!name.matches("[a-f0-9]{32}[.]json")) continue;
                String id=name.substring(0,32);
                onDisk.add(id);
                if (!map.containsKey(id)||map.get(id).thread.isEmpty()) {
                    try {
                        JSONObject o=read(f);
                        Item it=Item.fromJson(o);
                        if (it!=null && id.equals(it.id)) { map.put(id,it); dirty=true; }
                    } catch (Exception ignored) { }
                }
            }
        }
        Iterator<String> iter=map.keySet().iterator();
        while (iter.hasNext()) {
            if (!onDisk.contains(iter.next())) { iter.remove(); dirty=true; }
        }
        if (dirty || !indexFile(dir).isFile()) {
            try { writeIndex(dir,map); } catch (IOException ignored) { }
        }
        return map.size();
    }

    static synchronized void persist(File dir,JSONObject data)throws IOException{
        Item item=Item.fromJson(data);if(item==null)throw new IOException("invalid session");
        Map<String,Item> map=readIndex(dir);Item prev=map.get(item.id);
        item.pinned=prev!=null&&prev.pinned;J.put(data,"pinned",item.pinned);
        write(sessionFile(dir,item.id),data);
        HistorySearch.forget(sessionFile(dir,item.id));
        map.put(item.id,item);writeIndex(dir,map);
    }

    static synchronized boolean rename(File dir,String id,String newTitle) {
        if (dir==null || id==null || !id.matches("[a-f0-9]{32}")) return false;
        String cleaned=Item.cleanTitle(newTitle);
        Map<String,Item> map=readIndex(dir);
        Item it=map.get(id);
        File sf=sessionFile(dir,id);
        if (sf.isFile()) {
            try {
                JSONObject o=read(sf);
                J.put(o,"title",cleaned);
                write(sf,o);
                if (it==null) it=Item.fromJson(o);
            } catch (Exception ignored) { return false; }
        }
        if (it==null) return false;
        it.title=cleaned;
        map.put(id,it);
        try { writeIndex(dir,map); return true; } catch (IOException e) { return false; }
    }

    static synchronized boolean togglePin(File dir,String id) {
        if (dir==null || id==null || !id.matches("[a-f0-9]{32}")) return false;
        Map<String,Item> map=readIndex(dir);
        Item it=map.get(id);
        File sf=sessionFile(dir,id);
        boolean nextPin=it!=null?!it.pinned:true;
        if (sf.isFile()) {
            try {
                JSONObject o=read(sf);
                if (it==null) {
                    nextPin=!o.optBoolean("pinned");
                    it=Item.fromJson(o);
                }
                J.put(o,"pinned",nextPin);
                write(sf,o);
            } catch (Exception ignored) { }
        }
        if (it==null) return false;
        it.pinned=nextPin;
        map.put(id,it);
        try { writeIndex(dir,map); return true; } catch (IOException e) { return false; }
    }

    static synchronized boolean delete(File dir,String id) {
        if (dir==null || id==null || !id.matches("[a-f0-9]{32}")) return false;
        Map<String,Item> map=readIndex(dir);
        boolean removed=map.containsKey(id);
        File sf=sessionFile(dir,id);
        boolean deletedFile=false;
        try { deletedFile=Files.deleteIfExists(sf.toPath()); }catch(IOException failed){return false;}
        HistorySearch.forget(sf);
        map.remove(id);
        try { writeIndex(dir,map); } catch (IOException ignored) { }
        return removed || deletedFile;
    }

    static List<Item> query(File dir,String scope,String projectFilter,String searchQuery) {
        return query(dir,scope,projectFilter,searchQuery,true);
    }

    static List<Item> query(File dir,String scope,String projectFilter,String searchQuery,boolean indexed) {
        if (dir==null) return Collections.emptyList();
        Map<String,Item> map;
        synchronized(HistoryStore.class){
            if (!indexFile(dir).isFile()) syncFromDisk(dir);
            map=readIndex(dir);
        }
        String q=searchQuery==null?"":searchQuery.trim().toLowerCase(Locale.ROOT);
        String pf=projectFilter==null?"":projectFilter.trim();
        List<Item> out=new ArrayList<>();
        for (Item it:map.values()) {
            if (Thread.currentThread().isInterrupted())return Collections.emptyList();
            if (scope!=null && !scope.isEmpty() && !scope.equals(it.scope)) continue;
            if (!pf.isEmpty() && !pf.equals(it.project)) continue;
            if (!q.isEmpty()) {
                boolean match=it.title.toLowerCase(Locale.ROOT).contains(q)
                    || it.project.toLowerCase(Locale.ROOT).contains(q);
                if (!match){
                    it.snippet=HistorySearch.find(sessionFile(dir,it.id),q,indexed);
                    if(it.snippet.isEmpty())continue;
                }
            }
            out.add(it);
        }
        out.sort((a,b)->{
            if (a.pinned!=b.pinned) return a.pinned?-1:1;
            return Long.compare(b.time,a.time);
        });
        return out;
    }

    static List<Item> tree(List<Item> input,Set<String> collapsed){
        Map<String,Item> ids=new HashMap<>(),threads=new HashMap<>();Map<Item,List<Item>> children=new HashMap<>();
        List<Item> roots=new ArrayList<>(),out=new ArrayList<>();Set<Item> visited=new HashSet<>();
        for(Item x:input){x.hasChildren=false;x.depth=0;ids.put(x.id,x);if(!x.thread.isEmpty())threads.put(x.thread,x);}
        for(Item x:input){Item p=ids.get(x.parentLocal);if(p==null)p=threads.get(x.forkedFromId);
            if(p==null||p==x||!x.scope.equals(p.scope)||!x.project.equals(p.project)){roots.add(x);continue;}
            p.hasChildren=true;children.computeIfAbsent(p,k->new ArrayList<>()).add(x);
        }
        roots.addAll(input); // Include orphans and cycles once, without recursing.
        Set<Item> hidden=new HashSet<>();
        for(Item root:roots){
            if(visited.contains(root))continue;
            Deque<Item> stack=new ArrayDeque<>();stack.push(root);
            while(!stack.isEmpty()){
                Item current=stack.pop();if(!visited.add(current))continue;
                if(!hidden.contains(current))out.add(current);
                List<Item> kids=children.get(current);if(kids==null)continue;
                for(int i=kids.size()-1;i>=0;i--){Item k=kids.get(i);if(visited.contains(k))continue;
                    if(hidden.contains(current)||collapsed.contains(current.id))hidden.add(k);
                    k.depth=current.depth+1;stack.push(k);}
            }
        }return out;
    }
    private HistoryStore() {}
}
