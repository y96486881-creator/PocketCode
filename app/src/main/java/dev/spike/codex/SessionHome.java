package dev.spike.codex;

import java.io.*;
import java.nio.file.*;

/** Give each persisted conversation a private config. Older sessions keep their original
 * rollout until the first isolated resume. Copy the selected UUID only, never auth or TOML. */
final class SessionHome {
    static File open(NativeKit kit,String prior,String local,String thread)throws IOException {
        File dest=kit.profile(local);
        if(prior.equals(local) || thread.isEmpty())return dest;
        if(!Profile.validId(thread))throw new IOException("原生会话标识无效");
        File sessions=new File(dest,"sessions");
        if(NativeUsage.find(sessions,thread,0,new int[]{10000})!=null)return dest;
        File origin=new File(kit.profile(prior),"sessions");
        File source=NativeUsage.find(origin,thread,0,new int[]{10000});
        if(source==null || !source.equals(source.getCanonicalFile()))
            throw new IOException("未找到原生会话记录，请核对旧对话");
        File copy=new File(sessions,origin.toPath().relativize(source.toPath()).toString());
        if(!copy.equals(copy.getCanonicalFile()))throw new IOException("无法核对会话目录");
        RuntimeLayer.privateDir(copy.getParentFile());
        Path tmp=Files.createTempFile(copy.getParentFile().toPath(),".resume-",".tmp");
        try {
            try(InputStream input=Files.newInputStream(source.toPath(),LinkOption.NOFOLLOW_LINKS)) {
                Files.copy(input,tmp,StandardCopyOption.REPLACE_EXISTING);
            }
            if(source.length()!=Files.size(tmp))throw new IOException("原生会话记录发生变化");
            Files.move(tmp,copy.toPath(),StandardCopyOption.ATOMIC_MOVE);
        } finally {Files.deleteIfExists(tmp);}
        return dest;
    }
    private SessionHome(){}
}
