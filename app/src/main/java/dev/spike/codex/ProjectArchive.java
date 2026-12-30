package dev.spike.codex;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;

/** All untrusted bytes and all unfinished backups live in a private staging file. */
final class ProjectArchive {
    static final long LIMIT=224L<<20;
    static final String MARK="PocketCode/1", MANIFEST=".pocketcode_backup_v1";
    private static IOException corrupt() { return new IOException("ZIP 不完整或校验失败，未导入"); }

    static final class Manifest {
        final MessageDigest hash;
        int count, files;
        Manifest() {
            try { hash=MessageDigest.getInstance("SHA-256"); }
            catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
        }
        void entry(ZipEntry e) {
            count++;
            if(!e.isDirectory())files++;
            hash.update((e.getName()+"\0"+e.getSize()+"\0"+e.getCrc()+"\n").getBytes(StandardCharsets.UTF_8));
        }
        byte[] bytes() {
            return (MARK+"\n"+count+"\n"+Base64.getEncoder().encodeToString(hash.digest()))
                    .getBytes(StandardCharsets.US_ASCII);
        }
    }

    static void transfer(InputStream in,OutputStream out) throws IOException {
        byte[] buf=new byte[65536];
        long total=0;
        for(int n;(n=in.read(buf))!=-1;) {
            if ((total+=n)>LIMIT) throw new IOException("压缩包超过 224 MiB 上限");
            out.write(buf,0,n);
        }
    }

    static void verifyCopy(File archive, InputStream copy) throws IOException {
        if(copy==null) throw new IOException("无法回读备份");
        try(InputStream in=new FileInputStream(archive)) {
            byte[] buf=new byte[65536], compare=new byte[65536];
            DataInputStream data=new DataInputStream(copy);
            for(int n;(n=in.read(buf))!=-1;) {
                data.readFully(compare,0,n);
                for(int i=0;i<n;i++) if(buf[i]!=compare[i]) throw new IOException("备份写入校验失败");
            }
            if(data.read()!=-1)throw new IOException("备份末尾数据异常");
        }
    }

    static final class Result {
        boolean own;
        int files;
    }

    static Result unpack(InputStream in,File root,File temp,ImportLog.Batch batch) throws IOException {
        File archive=File.createTempFile("incoming-", ".zip",temp);
        try {
            try(OutputStream out=new FileOutputStream(archive)) { transfer(in,out); }
            return verify(archive,root,batch);
        } finally { Files.deleteIfExists(archive.toPath()); }
    }

    private static int word(byte[] b,int i) {
        return (b[i]&255) | (b[i+1]&255)<<8;
    }
    private static long number(byte[] b,int i) {
        return word(b,i) | ((long)word(b,i+2)<<16);
    }

    // ZipFile implementations differ in how much trailing damage they tolerate.
    private static int directory(File file) throws IOException {
        try(RandomAccessFile input=new RandomAccessFile(file,"r")) {
            long length=input.length();
            if(length<22 || length>LIMIT) throw corrupt();
            byte[] tail=new byte[(int)Math.min(length,65557)];
            input.seek(length-tail.length);
            input.readFully(tail);
            for(int p=tail.length-22;p>=0;p--) {
                if(number(tail,p)!=0x06054b50 || p+22+word(tail,p+20)!=tail.length) continue;
                int count=word(tail,p+10);
                long start=number(tail,p+16),end=length-tail.length+p;
                if(number(tail,p+4)!=0 || word(tail,p+8)!=count || count>Workspaces.MAX_FILES+1
                        || start+number(tail,p+12)!=end) throw corrupt();
                input.seek(start);
                byte[] header=new byte[46], local=new byte[30];
                Set<Long> offsets=new HashSet<>();
                for(int i=0;i<count;i++) {
                    input.readFully(header);
                    if(number(header,0)!=0x02014b50L || number(header,42)>=start
                            || word(header,34)!=0 || word(header,28)>4800) throw corrupt();
                    int names=word(header,28);
                    byte[] name=new byte[names], other=new byte[names];
                    input.readFully(name);
                    long next=input.getFilePointer()+word(header,30)+word(header,32);
                    long offset=number(header,42);
                    if(!offsets.add(offset) || next>end) throw corrupt();
                    input.seek(offset);
                    input.readFully(local);
                    if(number(local,0)!=0x04034b50 || word(local,26)!=names
                            || word(local,6)!=word(header,8) || word(local,8)!=word(header,10)
                            || offset+30+names+word(local,28)+number(header,20)>start) throw corrupt();
                    input.readFully(other);
                    if(!Arrays.equals(name,other)) throw corrupt();
                    input.seek(next);
                }
                if(input.getFilePointer()!=end) throw corrupt();
                return count;
            }
        }
        throw corrupt();
    }

    static Result verify(File file, File root, ImportLog.Batch batch) throws IOException {
        int count=directory(file);
        Result result=new Result();
        byte[] buf=new byte[65536];
        Set<String> names=new HashSet<>();
        Manifest manifest=new Manifest();
        byte[] stored=null;
        long total=0;
        try(ZipFile zip=new ZipFile(file)) {
            if(count!=zip.size()) throw corrupt();
            result.own=MARK.equals(zip.getComment());
            Enumeration<? extends ZipEntry> iter=zip.entries();
            while(iter.hasMoreElements()) {
                ZipEntry e=iter.nextElement();
                String name=e.getName();
                boolean meta=MANIFEST.equals(name);
                if(!names.add(name) || name.contains("\uFFFD") || name.contains("//")
                        || e.getSize()<0 || e.getSize()>Workspaces.MAX_ENTRY
                        || e.getCompressedSize()<0 || e.getCrc()<0 || (meta && e.getSize()>128)
                        || (e.isDirectory() && e.getSize()!=0)) throw corrupt();
                if(!meta && ((total+=e.getSize())>Workspaces.MAX_TOTAL || manifest.count>=Workspaces.MAX_FILES))
                    throw new IOException("ZIP 超过数量或大小上限");
                File dest=root==null || meta?null:Workspaces.inside(root,name);
                if(meta && !result.own || result.own && root!=null && !meta && dest==null) throw corrupt();
                if(dest!=null) {
                    if(e.isDirectory()) NativeKit.dir(dest);
                    else {
                        NativeKit.dir(dest.getParentFile());
                        if(!dest.createNewFile()) throw new IOException("ZIP 内路径重复");
                    }
                }
                long size=0;
                CRC32 crc=new CRC32();
                ByteArrayOutputStream data=meta?new ByteArrayOutputStream():null;
                try(InputStream in=zip.getInputStream(e);
                    OutputStream out=meta?data:dest==null || e.isDirectory()?null:new FileOutputStream(dest)) {
                    if(in==null) throw corrupt();
                    for(int n;(n=in.read(buf))!=-1;) {
                        if((size+=n)>e.getSize()) throw corrupt();
                        crc.update(buf,0,n);
                        if(!meta && result.own) manifest.hash.update(buf,0,n);
                        if(out!=null) out.write(buf,0,n);
                    }
                }
                if(size!=e.getSize() || crc.getValue()!=e.getCrc()) throw corrupt();
                if(meta) { stored=data.toByteArray(); continue; }
                manifest.entry(e);
                if(e.isDirectory()) continue;
                if(root==null || dest!=null) result.files++;
                if(batch!=null) {
                    if(dest!=null) batch.files.put(name,size);
                    else {
                        batch.skipped++;
                        String leaf=new File(name).getName().toLowerCase(Locale.ROOT);
                        if(leaf.startsWith("lib") && leaf.endsWith(".so")) batch.nativeSkipped++;
                    }
                }
            }
            if(result.own && !Arrays.equals(stored,manifest.bytes())) throw corrupt();
            if(names.size()!=count) throw corrupt();
            // Also reject orphan local entries and mismatched local headers/descriptors.
            try(ZipInputStream local=new ZipInputStream(new BufferedInputStream(new FileInputStream(file)))) {
                ZipEntry e;
                while((e=local.getNextEntry())!=null) {
                    ZipEntry recorded=zip.getEntry(e.getName());
                    if(recorded==null || !names.remove(e.getName()) || recorded.getMethod()!=e.getMethod()) throw corrupt();
                    long size=0;
                    for(int n;(n=local.read(buf))!=-1;)
                        if((size+=n)>recorded.getSize()) throw corrupt();
                    if(size!=recorded.getSize() || e.getCrc()!=recorded.getCrc()
                            || e.getCompressedSize()!=recorded.getCompressedSize()) throw corrupt();
                }
                if(!names.isEmpty()) throw corrupt();
            }
        }
        if(result.files==0) throw new IOException("未找到可导入的源码文件");
        return result;
    }
}
