package dev.spike.codex;

import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

/** Metadata only. The engine reads bodies on demand via structured skill inputs. */
final class SkillCatalog {
    static final class Entry {
        final String name,description,path;final boolean enabled;
        Entry(String n,String desc,String p,boolean on){name=n;description=desc;path=p;enabled=on;}
        JSONObject input(){if(!enabled)throw new IllegalStateException();return J.obj("type","skill","name",name,"path",path);}
    }
    static Entry read(String text,String path,boolean on)throws IOException{
        String[] lines=text.replace("\r","").replaceFirst("^\ufeff","").split("\n");String name="",desc="";boolean end=false,fold=false;
        if(lines.length>2&&lines[0].equals("---"))for(int i=1;i<lines.length;i++){
            String l=lines[i];if(l.equals("---")){end=true;break;}
            if(fold&&l.startsWith(" ")){desc+=(desc.isEmpty()?"":" ")+l.trim();continue;}
            fold=false;
            if(l.startsWith("name:"))name=unquote(l.substring(5).trim());
            if(l.startsWith("description:")){desc=unquote(l.substring(12).trim());if(desc.matches("[>|][-+]?")){desc="";fold=true;}}
        }
        if(!end||!name.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,63}")||desc.isEmpty())throw new IOException("请检查 SKILL.md 头部的 name 和 description");
        return new Entry(name,SessionState.head(J.clean(desc),1024),path,on);
    }
    private static String unquote(String v){return v.length()>1&&(v.startsWith("\"")&&v.endsWith("\"")||v.startsWith("'")&&v.endsWith("'"))?v.substring(1,v.length()-1):v;}
    private final File file;private final List<File> roots=new ArrayList<>();private final Set<String> disabled=new TreeSet<>();
    SkillCatalog(NativeKit kit,File cwd,File session)throws Exception{
        file=new File(kit.base,"disabled-skills.json");
        roots.add(new File(cwd,".agents/skills"));roots.add(new File(kit.home,".agents/skills"));roots.add(new File(session,"skills"));
        if(file.isFile()){
            JSONArray a=new JSONArray(NativeKit.readFile(file,500000));for(int i=0;i<a.length();i++)disabled.add(a.getString(i));
        }
    }
    File install(String text,boolean user)throws Exception{
        if(text.getBytes(StandardCharsets.UTF_8).length>262144||Credentials.containsKey(text))throw new IOException("技能过大或包含密钥");
        Entry e=read(text,"",true);File root=roots.get(user?1:0);File dst=new File(new File(root,e.name),"SKILL.md");
        if(!dst.equals(dst.getCanonicalFile()))throw new IOException("不支持符号链接");
        NativeKit.dir(dst.getParentFile());Files.write(dst.toPath(),text.getBytes(StandardCharsets.UTF_8),StandardOpenOption.CREATE_NEW);return dst;
    }
    List<Entry> scan(){
        List<Entry> entries=new ArrayList<>();for(File root:roots)if(root.equals(NativeKit.canon(root)))walk(root,entries,0);return entries;
    }
    private void walk(File d,List<Entry> list,int depth){
        if(depth>8||list.size()>=500||Files.isSymbolicLink(d.toPath()))return;
        File md=new File(d,"SKILL.md");
        if(Files.isRegularFile(md.toPath(),LinkOption.NOFOLLOW_LINKS)){
            try{list.add(read(NativeKit.readFile(md,262144),md.getPath(),!disabled.contains(md.getPath())));}catch(IOException ignored){}return;
        }
        File[] children=d.listFiles();if(children!=null){Arrays.sort(children);for(File c:children)if(c.isDirectory()&&!c.getName().startsWith("."))walk(c,list,depth+1);}
    }
    void toggle(Entry entry)throws Exception{
        if(entry.enabled)disabled.add(entry.path);else disabled.remove(entry.path);
        JSONArray a=new JSONArray();for(String p:disabled)a.put(p);NativeKit.write(file,a.toString());
    }
    String config(){
        StringBuilder b=new StringBuilder();for(String p:disabled)for(File root:roots)if(p.startsWith(root+File.separator))
            b.append("\n[[skills.config]]\npath = ").append(Registry.quote(p)).append("\nenabled = false\n");return b.toString();
    }
    Entry find(String name)throws IOException{
        Entry found=null;for(Entry e:scan())if(e.enabled&&e.name.equals(name)){
            if(found!=null)throw new IOException("同名技能，请先停用多余项");found=e;}
        if(found==null)throw new IOException("未找到已启用的技能");return found;
    }
}
