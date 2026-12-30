package dev.spike.codex;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** One explicit, non-replacing QA install. The root child owns cleanup even on parent EOF. */
final class TemporaryApk implements AutoCloseable {
    private volatile Process owner;
    private volatile boolean closed;
    private volatile String installed="";

    static String script(String name,String digest,long bytes){
        if(!InspectionPolicy.allowed(name) || name.equals("dev.spike.codex")
                || !digest.matches("[a-f0-9]{64}") || bytes<=0 || bytes>SingleFile.SHARE)
            throw new SecurityException();
        // Only allowlisted package identifiers, lowercase hex and a bounded decimal enter this
        // script. APK data travels over stdin. Do not interpolate file paths or project text.
        return "export PATH=/system/bin; unset LD_PRELOAD LD_LIBRARY_PATH; "
                +"pkg="+name+"; expected="+digest+"; "
                +"prior=$(pm list packages -u --user 0) || exit 10; "
                +"case \"$prior\" in *package:android*) ;; *) exit 11;; esac; "
                +"if printf '%s\\n' \"$prior\" | grep -Fxq \"package:$pkg\"; then echo EXISTS; exit 12; fi; "
                +"path_of(){ pm path --user 0 \"$pkg\"; }; "
                +"matches(){ [ -n \"$base\" ] && [ \"$(path_of)\" = \"$base\" ] && "
                +"[ \"$(sha256sum \"${base#package:}\" | cut -d' ' -f1)\" = \"$expected\" ]; }; "
                +"cleanup(){ if [ \"$new\" = \"$pkg\" ] && matches; then "
                +"pm uninstall --user 0 \"$pkg\" >/dev/null || exit 15; fi; }; "
                +"new=; base=; trap cleanup EXIT; trap 'exit 14' HUP INT TERM; "
                +"echo SEND; result=$(pm install -R -t --user 0 -S "+bytes+") || exit 13; "
                +"[ \"$result\" = Success ] || exit 13; "
                +"new=$pkg; base=$(path_of); matches || exit 14; "
                +"echo \"READY $new\"; read -r end || :";
    }

    void install(File snapshot,String name) throws Exception {
        if(closed)throw new IOException();
        ProcessBuilder pb=new ProcessBuilder(InspectionClient.su(),"-c",
                script(name,RuntimeLayer.hash(snapshot),snapshot.length()));
        pb.redirectError(ProcessBuilder.Redirect.to(new File("/dev/null")));
        boolean ready=false;
        try {
            Process child=pb.start();
            owner=child;
            if(closed)throw new IOException();
            BufferedReader reply=new BufferedReader(new InputStreamReader(child.getInputStream(),
                    StandardCharsets.UTF_8));
            String begin=reply.readLine();
            if("EXISTS".equals(begin))throw new AlreadyInstalled();
            if(!"SEND".equals(begin))throw new IOException();
            try(InputStream in=new FileInputStream(snapshot)){
                byte[] data=new byte[65536];
                OutputStream output=child.getOutputStream();
                int size;
                while(!closed && (size=in.read(data))!=-1)output.write(data,0,size);
                output.flush();
            }
            if(closed || !("READY "+name).equals(reply.readLine()))throw new IOException();
            installed=name;
            ready=true;
        } finally {
            if(!ready)close();
        }
    }

    static final class AlreadyInstalled extends IOException {}

    String installed(){return installed;}

    @Override public void close(){
        closed=true;
        Process child=owner;
        if(child==null)return;
        try {
            child.getOutputStream().close();
            child.waitFor(15,TimeUnit.SECONDS);
        } catch(IOException ignored) {
            // A broken pipe also releases the child. Never kill its cleanup trap.
        } catch(InterruptedException interrupted){Thread.currentThread().interrupt();}
    }
}
