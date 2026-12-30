package dev.spike.codex;

import java.io.*;
import java.nio.file.Files;

/** An isolated, disposable CLI environment shared by the two process checks. */
final class ProbeStage implements Closeable {
    final File root,cwd,home,session,tmp;
    ProbeStage(NativeKit kit)throws Exception {
        kit.prepare();root=Files.createTempDirectory(kit.temp.toPath(),"probe-").toFile();
        try{
            cwd=NativeKit.dir(new File(root,"empty"));home=NativeKit.dir(new File(root,"home"));
            session=NativeKit.dir(new File(root,"codex"));tmp=NativeKit.dir(new File(root,"tmp"));
        }catch(IOException|RuntimeException e){close();throw e;}
    }
    public void close()throws IOException{Workspaces.purgeStage(root);}
    static Thread background(String name,Runnable task){
        Thread t=new Thread(task,name);t.setDaemon(true);t.start();return t;
    }
}
