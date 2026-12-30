package dev.spike.codex;

import java.util.Base64;
import org.json.*;

/** Run as the unprivileged PocketCode uid, against only the installed side-by-side QA APK. */
public final class InspectionPipe {
    public static void main(String[] args) throws Exception {
        if(args.length!=1 || !args[0].contains("/dev.spike.codex.preview1611-"))throw new IllegalArgumentException();
        String target="dev.spike.codex.uiprobe";
        long start=System.nanoTime();
        JSONObject proof=J.obj();
        try(InspectionClient c=new InspectionClient()) {
            JSONObject page=c.start(args[0],target);
            int id=page.getInt("displayId");
            if(id<=0 || !target.equals(page.getString("package")))throw new AssertionError();
            Thread.sleep(5200);
            JSONObject read=c.tree();
            if(!page.getString("hash").equals(read.getString("hash")))throw new AssertionError();
            JSONArray list=read.getJSONArray("nodes");
            int node=0;
            for(int i=0;i<list.length();i++){
                JSONObject n=list.getJSONObject(i);
                if(n.getInt("displayId")!=id||!target.equals(n.getString("package")))throw new AssertionError();
                if("打开弹窗".equals(n.getString("text")))node=n.getInt("node");
            }
            JSONObject changed=c.action(node,read.getString("hash"),null);
            if(changed.getString("hash").equals(read.getString("hash")) ||
                    !changed.getJSONArray("nodes").toString().contains("离屏确认"))throw new AssertionError();
            for(boolean mark:new boolean[]{false,true}){
                JSONObject frame=c.frame(mark);
                int size=Base64.getDecoder().decode(frame.getString("image")).length;
                if(size<=0||size>InspectionPolicy.LIMIT||frame.getBoolean("som")!=mark)throw new AssertionError();
                proof.put(mark?"somBytes":"rawBytes",size);
            }
            proof.put("heartbeatMs",5200).put("displayId",id).put("dialog",true).put("nodes",list.length());
        }
        System.out.println(proof.put("elapsedMs",(System.nanoTime()-start)/1000000));
    }
}
