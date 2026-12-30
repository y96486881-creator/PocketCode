package dev.spike.codex;

import java.io.*;
import java.nio.*;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Seek by byte offset. Even a single very long line is bounded. No open descriptor between taps. */
final class TextPages {
    static final int BYTES=32768, LINES=300;
    static final class Cursor {
        final int line;
        final long offset;
        Cursor(int line,long offset){this.line=line;this.offset=offset;}
    }
    static final class Page {
        final Cursor start,next;
        final String raw,numbered;
        final int last;
        Page(Cursor at,String text,int bytes,boolean more){
            start=at;raw=text;
            int line=at.line;
            StringBuilder b=new StringBuilder();
            for(int pos=0;pos<text.length();){
                int nl=text.indexOf('\n',pos);
                int end=nl<0?text.length():nl+1;
                b.append(line).append("   ").append(text,pos,end);
                if(nl>=0)line++;
                pos=end;
            }
            last=line-(text.endsWith("\n")?1:0);
            next=more?new Cursor(line,at.offset+bytes):null;
            numbered=b.toString();
        }
    }
    final File root;
    final String path;
    final Set<String> keys;
    final long length,modified;
    final SingleFile small;
    final Page first;
    final int lines;

    TextPages(File root,String path,Set<String> keys)throws IOException{
        this.root=root;this.path=path;this.keys=keys;
        File f=WorkspaceFiles.resolve(root,path);
        length=f.length();modified=f.lastModified();
        small=length<=SingleFile.EDIT?SingleFile.open(root,path,keys):null;
        int count=1;
        if(small!=null)for(int i=0;i<small.original.length();i++)if(small.original.charAt(i)=='\n')count++;
        lines=count;
        first=read(new Cursor(1,0));
    }

    Page read(Cursor at)throws IOException{
        File f=WorkspaceFiles.resolve(root,path);
        if(at.offset>length || f.length()!=length || f.lastModified()!=modified)
            throw new IOException("文件已变化，请重新打开");
        // Include guard bands on both sides for credentials split across a page boundary.
        int guard=4096;
        for(String key:keys)guard=Math.max(guard,key.length()*4);
        int before=(int)Math.min(at.offset,guard);
        int size=before+(int)Math.min(length-at.offset,BYTES+guard);
        byte[] data=new byte[size];
        try(SeekableByteChannel channel=Files.newByteChannel(f.toPath(),StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS)){
            channel.position(at.offset-before);
            ByteBuffer target=ByteBuffer.wrap(data);
            while(target.hasRemaining())if(channel.read(target)<0)throw new IOException("文件已变化，请重新打开");
        }
        int end=before,lines=0;
        while(end<size && end-before<BYTES && lines<LINES){
            if(data[end++]==10)lines++;
        }
        while(end>before && end<size && (data[end]&192)==128)end--;
        if(end==before && at.offset<length)throw new IOException("仅支持无损文本");
        String text=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data,before,end-before)).toString();
        if(text.indexOf(0)>=0)throw new IOException("无法预览二进制文件");
        SingleFile.check(new String(data,StandardCharsets.UTF_8),keys);
        return new Page(at,text,end-before,at.offset+end-before<length);
    }
}
