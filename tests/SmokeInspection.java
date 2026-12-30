package dev.spike.codex;

import java.util.*;
import java.io.*;
import org.json.*;
import static dev.spike.codex.InspectionPolicy.*;

public final class SmokeInspection {
    static final String PKG="dev.spike.codex.uiprobe";
    static final List<String> passed=new ArrayList<>();
    static void check(boolean ok,String name) {
        if(!ok||passed.contains(name))throw new AssertionError(name);
        passed.add(name);
    }
    static void deny(JSONObject request,String why) {
        try{validate(request,7,PKG);throw new AssertionError(why);}
        catch(SecurityException expected){check(true,why);}
    }
    static JSONObject tap(Object id,String hash){
        return J.obj("cmd","inject_action","displayId",id,"node",1,"hash",hash,"action","click");
    }
    public static void main(String[] args)throws Exception{
        for(String name:new String[]{"dev.spike.codex","com.android.settings","com.android.settings.preview",
                "com.examplebank.app.preview","com.alipay.test.preview","com.tencent.mm.preview","com.vendor.sms.preview",
                "com.vendor.otp.uitest","com.chat.messaging.preview","com.random.browser","a.b.preview;id","com.abc.preview\n"})
            check(!allowed(name),"deny "+name);
        check(allowed("dev.spike.codex.preview161"),"preview");
        check(allowed("org.project.uitest"),"debug");
        check(allowed(PKG),"fixture");
        check(Integer.decode(InspectionDaemon.START_FLAGS)==0x18810000,"exclude from recents and keep launch flags");
        check(InspectionDaemon.STOP_LIMIT_MS>0&&InspectionDaemon.STOP_LIMIT_MS<=450,"release watchdog");
        List<String> calls=new ArrayList<>();
        InspectionDaemon.Cleanup service=new InspectionDaemon.Cleanup(){
            public void remove(String name,int id)throws IOException {calls.add(name+"@"+id);throw new IOException();}
            public void force(String[] argv){calls.add(String.join("|",argv));}
        };
        for(String no:new String[]{"dev.spike.codex","a.b.preview;id","com.android.settings"})
            InspectionDaemon.cleanup(1,no,7,service);
        InspectionDaemon.cleanup(0,PKG,7,service);
        InspectionDaemon.cleanup(1,PKG,0,service);
        check(calls.isEmpty(),"skip unlaunched, primary display, host and invalid targets");
        InspectionDaemon.cleanup(1,PKG,7,service);
        check(calls.equals(Arrays.asList(PKG+"@7","/system/bin/cmd|activity|force-stop|--user|0|"+PKG)),
                "fixed argv even after recent service failure");
        check(InspectionDaemon.ownedTask(PKG,PKG,7,7,0,21),"own virtual task");
        check(!InspectionDaemon.ownedTask(PKG,PKG,7,0,0,21)
                &&!InspectionDaemon.ownedTask(PKG,PKG,7,8,0,21)
                &&!InspectionDaemon.ownedTask(PKG,PKG,7,7,10,21)
                &&!InspectionDaemon.ownedTask(PKG,"dev.spike.codex",7,7,0,21),"reject other displays, users and packages");
        String hash=digest("a");
        check(validate(J.obj("cmd","create_display","package",PKG),0,null).equals("create_display"),"create");
        check(validate(tap(7,hash),7,PKG).equals("inject_action"),"target");
        deny(tap(0,hash),"zero");
        deny(tap(-1,hash),"negative");
        deny(tap(8,hash),"foreign");
        deny(tap("7",hash),"string");
        deny(tap(7.5,hash),"fraction");
        deny(tap(7,"stale"),"malformed hash");
        deny(J.put(tap(7,hash),"node",0),"node");
        deny(J.put(tap(7,hash),"shell","ignored"),"extra");
        deny(J.put(tap(7,hash),"action","swipe"),"unrelated action");
        deny(J.obj("cmd","capture_frame","displayId",0,"som",false),"main frame");
        deny(J.obj("cmd","launch_app","displayId",7,"package","com.android.settings"),"package switch");
        deny(J.obj("cmd","shell","displayId",7),"unknown");
        deny(J.obj("cmd","create_display","package",PKG),"second screen");
        JSONObject text=J.put(J.put(tap(7,hash),"action","set_text"),"text","测试输入");
        check(validate(text,7,PKG).equals("inject_action"),"direct text");
        deny(J.put(text,"text","a".repeat(257)),"limit");
        Fuse f=new Fuse();
        check("UNCHANGED".equals(f.update("a","a")),"miss");
        check("OK".equals(f.update("a","b"))&&!f.open(),"reset");
        f.update("b","b");
        check("FUSED".equals(f.update("b","b"))&&f.open(),"fused");
        check("FUSED".equals(f.update("b","c")),"latched");
        JSONObject again=InspectionDaemon.immediateReply(validate(tap(7,hash),7,PKG),7,true,f);
        check("FUSED".equals(again.getString("status")) && again.getInt("displayId")==7,
                "repeated injection preserves fused display");
        JSONObject closed=InspectionDaemon.immediateReply("destroy_display",9,false,new Fuse());
        check("OK".equals(closed.getString("status")) && closed.getInt("displayId")==9,
                "destroy preserves display before launch");
        JSONArray nodes=J.arr(J.obj("l",-1,"t",20,"r",80,"b",40,"parent",2,"text","短…"),
                J.obj("l",10,"t",18,"r",90,"b",80,"parent",2,"text","覆盖"));
        check(layout(nodes).length()==3,"all layout hints");
        J.put(nodes.optJSONObject(1),"parent",1);
        check(layout(nodes).length()==2,"no cross parent overlap");
        check(tag("hi",Arrays.asList("img-inspect-1.webp")).startsWith(WARNING),"image trust");
        check(tag("hi",Arrays.asList("img-1.webp")).equals("hi"),"regular image");
        check(uiChange(Arrays.asList("app/src/main/res/layout/main.xml")),"layout change");
        check(!uiChange(Arrays.asList("README.md","out/a.apk")),"no source change");
        check(line(new ByteArrayInputStream("ok\n".getBytes()),2).equals("ok"),"one line");
        try{line(new ByteArrayInputStream("toolong".getBytes()),3);throw new AssertionError();}
        catch(IOException expected){check(true,"bounded");}
        System.out.println(J.obj("checks",passed.size(),"names",new JSONArray(passed)));
    }
}
