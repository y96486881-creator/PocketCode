package dev.spike.codex;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Only rows[].text is searchable. Never index settings, hidden prompts, drafts or tool metadata.
 * Negative filter only: verify every possible hit against the session file. */
final class HistorySearch {
    private static final int MASK=16383;
    private static final Map<File,Entry> index=new LinkedHashMap<File,Entry>(128,.75f,true) {
        protected boolean removeEldestEntry(Map.Entry<File,HistorySearch.Entry> e){return size()>512;}
    };
    private static final class Entry {
        final long modified,size;
        final BitSet bits=new BitSet(MASK+1);
        Entry(File f){modified=f.lastModified();size=f.length();}
        boolean matches(File f){return modified==f.lastModified() && size==f.length();}
        boolean pairs(String text,boolean add) {
            for(int i=1;i<text.length();i++) {
                int n=(fold(text.charAt(i-1))*65537+fold(text.charAt(i)))*0x9e3779b9;
                int bit=(n^(n>>>16))&MASK;
                if(add)bits.set(bit);
                else if(!bits.get(bit))return false;
            }
            return true;
        }
        private int fold(char c){return Character.toLowerCase(Character.toUpperCase(c));}
    }

    static synchronized void forget(File f){index.remove(f);}
    private static synchronized Entry lookup(File f){return index.get(f);}
    private static synchronized void remember(File f,Entry e){if(e.matches(f))index.put(f,e);}
    static String find(File f,String q,boolean indexed) {
        try {
            if(!Files.isRegularFile(f.toPath(),LinkOption.NOFOLLOW_LINKS) || f.length()>HistoryStore.MAX_BYTES
                    || !f.getAbsoluteFile().equals(f.getCanonicalFile()))return "";
            Entry seen=indexed?lookup(f):null;
            boolean build=indexed && (seen==null || !seen.matches(f));
            if(indexed && !build && !seen.pairs(q,false))return "";
            Entry next=build?new Entry(f):null;
            try(InputStream in=Files.newInputStream(f.toPath(),LinkOption.NOFOLLOW_LINKS)){
                HistorySearch scan=new HistorySearch(new InputStreamReader(in,StandardCharsets.UTF_8),q,next);
                scan.value(scan.take(),0,0);
                if(build)remember(f,next);
                return scan.hit;
            }
        } catch(IOException | RuntimeException changed){return "";}
    }

    private final Reader reader;
    private final char[] buf=new char[8192];
    private int pos,end;
    private final Entry entry;
    private final String query;
    private String hit="";
    private HistorySearch(Reader r,String q,Entry e){reader=r;query=q;entry=e;}

    private int read() throws IOException {
        if(pos==end){
            if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
            pos=0;end=reader.read(buf);
            if(end<=0)throw new EOFException();
        }
        return buf[pos++];
    }
    private int take() throws IOException {
        int c;
        do{c=read();}while(c<=32);
        return c;
    }
    private String string(boolean keep) throws IOException {
        StringBuilder b=keep?new StringBuilder():null;
        for(int c;(c=read())!='"';){
            if(c=='\\'){
                c=read();
                if(c=='u'){
                    c=0;
                    for(int k=0;k<4;k++){
                        int n=Character.digit(read(),16);
                        if(n<0)throw new IOException();
                        c=c*16+n;
                    }
                }else{
                    int n="bfnrt".indexOf(c);
                    if(n>=0)c="\b\f\n\r\t".charAt(n);
                }
            }
            if(keep)b.append((char)c);
        }
        return keep?b.toString():"";
    }
    // Stream one field at a time. Only the direct rows array and direct text fields are visited.
    private void value(int c,int depth,int path) throws IOException {
        if(depth>64)throw new IOException();
        if(c=='"'){
            String s=string(path==3);
            if(path==3){
                if(entry!=null)entry.pairs(s,true);
                if(hit.isEmpty())hit=snippet(s,query);
            }
        }else if(c=='{' || c=='['){
            boolean object=c=='{';
            int last=object?'}':']';
            c=take();
            if(c==last)return;
            while(true){
                int child=-1;
                if(object){
                    if(c!='"')throw new IOException();
                    String key=string(path==0 || path==2);
                    if(take()!=':')throw new IOException();
                    c=take();
                    if(path==0 && key.equals("rows") && c=='[')child=1;
                    if(path==2 && key.equals("text") && c=='"')child=3;
                }else if(path==1 && c=='{')child=2;
                value(c,depth+1,child);
                if(entry==null && !hit.isEmpty())return;
                c=take();
                if(c==last)return;
                if(c!=',')throw new IOException();
                c=take();
            }
        }else{
            while(c!=',' && c!='}' && c!=']')c=read();
            pos--;
        }
    }
    static String snippet(String text,String q) {
        for(int i=0;i<=text.length()-q.length();i++){
            if(!text.regionMatches(true,i,q,0,q.length()))continue;
            int a=Math.max(0,i-26),b=Math.min(text.length(),i+Math.min(80,q.length())+44);
            if(a>0 && Character.isLowSurrogate(text.charAt(a)))a--;
            if(b<text.length() && Character.isLowSurrogate(text.charAt(b)))b++;
            return (a>0?"…":"")+J.clean(text.substring(a,b)).replace('\n',' ').replace('\t',' ')+(b<text.length()?"…":"");
        }
        return "";
    }
}
