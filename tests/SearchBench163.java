package dev.spike.codex;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.json.*;

public final class SearchBench163 {
    static String id(int i){return String.format(Locale.ROOT,"%032x",i);}
    static void write(File d,int i,int revision)throws Exception{
        JSONArray rows=J.arr();
        for(int n=0;n<32;n++){
            String text=("审阅项目 "+i+" · 第 "+n+" 行 选择待发文件，检查回合、来源和版本。  Check pending messages & runtime. ").repeat(6);
            if(n==27)text+=" 验收编号Q"+(1000+i)+"V"+revision;
            rows.put(J.obj("label",n%2==0?"你":"回复","text",text,"id","m"+n));
        }
        HistoryStore.persist(d,J.obj("id",id(i),"scope","local","project","demo","title","第"+i+"条会话","rows",rows,"thread",id(i)));
    }
    public static void main(String[] args)throws Exception{
        File dir=new File(args[0]);
        if(args[1].equals("seed")){for(int i=0;i<100;i++)write(dir,i,0);return;}
        boolean index=args[1].equals("index");
        List<Double> samples=new ArrayList<>();
        double cold=0;
        for(int i=0;i<21;i++){
            int k=(i*37)%100;
            if(i==11)write(dir,k,index?2:1);
            String q=i%4==2?"没有命中的测试串":"编号q"+(1000+k)+"V"+(i==11?(index?2:1):0);
            long start=System.nanoTime();
            List<HistoryStore.Item> hits=HistoryStore.query(dir,"local","",q,index);
            double ms=Math.round((System.nanoTime()-start)/1000.)/1000.;
            if(i==0)cold=ms;else samples.add(ms);
            if(hits.size()!=(i%4==2?0:1) || !hits.isEmpty() && !hits.get(0).id.equals(id(k)))throw new AssertionError(q);
        }
        System.out.println(J.obj("coldMs",cold,"warmMs",new JSONArray(samples)));
    }
}
