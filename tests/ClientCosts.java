package dev.spike.codex;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import org.json.*;

/** CPU and filesystem A/B microbenchmarks. No inference about frames or provider time. */
public final class ClientCosts {
    static volatile int sink;
    static long parse(String text,boolean opt){
        long t=System.nanoTime();int n=0;
        for(int i=1;i<=80;i++){
            String prefix=text.substring(0,text.length()*i/80);
            List<MarkdownLite.Block> blocks=opt?MarkdownLite.forFrame(prefix,i<80):MarkdownLite.parseBlocks(prefix);
            n+=blocks.size();
        }
        sink=n;return System.nanoTime()-t;
    }
    static long config(File file,byte[] data,boolean opt)throws Exception{
        long t=System.nanoTime();if(opt)NativeKit.putIfChanged(file,data);else NativeKit.put(file,data);return System.nanoTime()-t;
    }
    static JSONObject dist(List<Double> times){Collections.sort(times);return J.obj("n",times.size(),"p50Ms",PerfTelemetry.pct(times,50),"p95Ms",PerfTelemetry.pct(times,95));}
    public static void main(String[] args)throws Exception{
        StringBuilder md=new StringBuilder();while(md.length()<9600)md.append("## Report\nAnalysis **bold** and inline words.\n\n> details\n\n");
        String text=md.toString();byte[] bytes=new Profile("https://192.0.2.6/v1","gpt-5.4","low",true,false,false).toml().getBytes("UTF-8");
        File file=Files.createTempFile("client-cost",".toml").toFile();NativeKit.put(file,bytes);
        List<Double> legacy=new ArrayList<>(),current=new ArrayList<>(),always=new ArrayList<>(),changed=new ArrayList<>();
        try{for(int i=-5;i<30;i++)for(int j=0;j<2;j++){
            boolean opt=((i+j)&1)!=0;long parse=parse(text,opt),save=config(file,bytes,opt);
            if(i>=0){(opt?current:legacy).add(parse/1e6);(opt?changed:always).add(save/1e6);}
        }}finally{file.delete();}
        System.out.println(J.obj("chars",text.length(),"updates",80,"markdownAll",dist(legacy),"markdownFinal",dist(current),"writeAlways",dist(always),"writeIfChanged",dist(changed),"scope","JVM only; excludes Android rendering, layout, binding, IPC and network").toString(2));
    }
}
