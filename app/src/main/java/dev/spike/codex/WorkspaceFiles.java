package dev.spike.codex;

import java.io.*;
import java.util.*;

final class WorkspaceFiles {
    static final String HOST="pocketcode.local";
    static File resolve(File root,String rel)throws IOException{
        if(rel.endsWith("/")||rel.contains("//")||java.nio.file.Files.isSymbolicLink(root.toPath()))throw new IOException("无效文件路径");
        for(String part:rel.split("/"))if(part.startsWith(".pocketcode_"))throw new IOException("内部文件");
        File f=Workspaces.inside(root,rel);
        if(f==null)throw new IOException("项目文件不可用");
        if(!f.isFile()){
            if(java.nio.file.Files.notExists(f.toPath()))throw new FileNotFoundException(rel);
            throw new IOException("项目文件不可用");
        }
        return f;
    }
    static String relative(File root,String path){
        String prefix=root.getAbsolutePath()+File.separator;
        return path.startsWith(prefix)?path.substring(prefix.length()):path.startsWith("./")?path.substring(2):path;
    }
    static boolean local(String scheme,String authority){return "https".equalsIgnoreCase(scheme)&&HOST.equalsIgnoreCase(authority);}
    static List<String> visible(List<String> all,Set<String> outputs,Set<String> expanded,int tab,String query){
        boolean tree=tab==0&&query.trim().isEmpty();
        List<String> shown=new ArrayList<>();Set<String> dirs=new HashSet<>();
        for(String path:all){
            if(tab==1&&!outputs.contains(path)||tab==2&&!MarkdownLite.isRenderableMedia(path))continue;
            if(tree){
                boolean hidden=false;
                for(int i=path.indexOf('/');i>=0;i=path.indexOf('/',i+1)){
                    String dir=path.substring(0,i+1);if(dirs.add(dir))shown.add(dir);
                    if(!expanded.contains(dir)){hidden=true;break;}
                }
                if(hidden)continue;
            }
            if(!tree || !path.endsWith("/"))shown.add(path);
        }
        return tree?shown:FileMentions.filter(shown,query,shown.size());
    }
    private WorkspaceFiles(){}
}
