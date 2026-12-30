package dev.spike.codex;

import java.io.File;

/** Isolated device fixture. No existing install is accepted or replaced. */
public final class TemporaryApkDevice {
    public static void main(String[] args) throws Exception {
        if(args.length!=2)throw new IllegalArgumentException();
        String fixture="dev.spike.codex.uiprobe";
        try(TemporaryApk owner=new TemporaryApk()){
            owner.install(new File(args[0]),fixture);
            if(!fixture.equals(owner.installed()))throw new AssertionError();
            System.out.println("installed "+owner.installed());
            System.out.flush();
            try(TemporaryApk duplicate=new TemporaryApk()){
                duplicate.install(new File(args[0]),fixture);
                throw new AssertionError("accepted an existing package");
            }catch(TemporaryApk.AlreadyInstalled expected){
                System.out.println("existing protected");
            }
            if("exception".equals(args[1]))throw new IllegalStateException("fixture failure");
            if("disconnect".equals(args[1]))Runtime.getRuntime().halt(29);
        }
    }
}
