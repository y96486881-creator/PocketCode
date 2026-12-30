package dev.spike.codex;
import java.io.*;
import java.nio.file.*;
import org.json.*;
public class DoctorBench {
    public static void main(String[] args) throws Exception {
        File dir=Files.createTempDirectory("pc-doctor-").toFile(),runtime=new File(args[0]);
        try {
            NativeKit k=new NativeKit(dir,dir,new File(runtime,"arm64-v8a"),n->new FileInputStream(new File(runtime,n)));
            k.prepare();
            try(InputStream in=new FileInputStream(args[1])){k.layer.sdk.install(k,in);}
            File p=k.project("demo");
            JSONArray runs=new JSONArray();
            for(int i=0;i<Integer.parseInt(args[2]);i++){
                long start=System.nanoTime();
                ToolchainProbe.Report report=k.doctor(p);
                long ms=(System.nanoTime()-start)/1000000;
                JSONArray rows=new JSONArray();
                for(ToolchainProbe.Row r:report.rows)rows.put(J.obj("name",r.name,"ms",r.elapsedMs,"status",r.status));
                runs.put(J.obj("ms",ms,"rows",rows));
                System.err.println(ms+" ms");
            }
            System.out.println(runs.toString(2));
        } finally {Workspaces.purgeStage(dir);}
    }
}
