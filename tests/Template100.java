package dev.spike.codex;
import java.io.File;
import java.nio.file.Files;
import java.util.Map;

/** Emit only the three built-in fixtures to a disposable host directory. */
public final class Template100 {
    public static void main(String[] args) throws Exception {
        for (int i=1;i<=3;i++){
            File folder=new File(args[0],Integer.toString(i));
            Files.createDirectory(folder.toPath());
            for(Map.Entry<String,String> e:Scaffolds.files(i).entrySet())
                NativeKit.write(Workspaces.inside(folder,e.getKey()),e.getValue());
        }
    }
}
