package dev.spike.codex;

import java.io.File;
import java.nio.file.Files;
import java.util.*;

/** Project file scanner and @file mention matcher honoring Workspaces.omit() security filters. */
final class FileMentions {
    static List<String> listProjectFiles(File root,int maxFiles) {
        return scan(root,maxFiles).files;
    }

    static final class Scan {
        final List<String> files = new ArrayList<>(), emptyDirs = new ArrayList<>();
        boolean limited, incomplete;
    }

    static Scan scan(File root, int maxFiles) {
        Scan result = new Scan();
        if (root==null || !root.isDirectory() || Files.isSymbolicLink(root.toPath()))
            result.incomplete=true;
        else walk(root,root,0,maxFiles,result);
        result.files.sort(String.CASE_INSENSITIVE_ORDER);
        return result;
    }

    private static void walk(File root,File dir,int depth,int limit,Scan scan) {
        List<String> out=scan.files;
        if (depth>=Workspaces.MAX_DEPTH) {scan.incomplete=true; return;}
        File[] list=dir.listFiles();
        if (list==null) {scan.incomplete=true; return;}
        if (list.length==0 && depth>0) scan.emptyDirs.add(WorkspaceFiles.relative(root,dir.getPath())+"/");
        Arrays.sort(list,Comparator.comparing(File::getName,String.CASE_INSENSITIVE_ORDER));
        for (File f:list) {
            if (out.size()>=limit) {scan.limited=true; return;}
            String name=f.getName();
            if (name.startsWith(".pocketcode_") || Workspaces.omit(name) || Files.isSymbolicLink(f.toPath())) continue;
            if (f.isDirectory()) {
                walk(root,f,depth+1,limit,scan);
            } else if (f.isFile()) {
                String rel=f.getAbsolutePath().substring(root.getAbsolutePath().length()+1).replace(File.separatorChar,'/');
                out.add(rel);
            }
        }
    }

    static List<String> filter(List<String> files,String query,int limit) {
        if (files==null || files.isEmpty()) return Collections.emptyList();
        String q=query==null?"":query.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return files.subList(0,Math.min(files.size(),limit));
        List<String> nameHits=new ArrayList<>();
        List<String> pathHits=new ArrayList<>();
        for (String rel:files) {
            String low=rel.toLowerCase(Locale.ROOT);
            int slash=low.lastIndexOf('/');
            String base=slash>=0?low.substring(slash+1):low;
            if (base.contains(q)) {
                nameHits.add(rel);
                if (nameHits.size()>=limit) break;
            } else if (pathHits.size()<limit && low.contains(q)) pathHits.add(rel);
        }
        List<String> out=new ArrayList<>(Math.min(limit,nameHits.size()+pathHits.size()));
        for (String s:nameHits) { if (out.size()>=limit) break; out.add(s); }
        for (String s:pathHits) { if (out.size()>=limit) break; out.add(s); }
        return out;
    }

    static final class AtToken {
        final int start,end;
        final String query;
        AtToken(int start,int end,String query) { this.start=start; this.end=end; this.query=query; }
    }

    /** Detects an active @query token at cursor position (preceded by start-of-string or whitespace). */
    static AtToken activeAtToken(String text,int cursor) {
        if (text==null || cursor<=0 || cursor>text.length()) return null;
        int i=cursor-1;
        while (i>=0) {
            char c=text.charAt(i);
            if (c=='@') {
                if (i==0 || Character.isWhitespace(text.charAt(i-1))) {
                    String q=text.substring(i+1,cursor);
                    if (q.length()<=80) return new AtToken(i,cursor,q);
                }
                return null;
            }
            if (Character.isWhitespace(c)) return null;
            i--;
        }
        return null;
    }

    private FileMentions() {}
}
