package dev.spike.codex;
import java.lang.reflect.*;
import java.util.*;
import java.lang.management.ManagementFactory;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import android.view.*;
import android.widget.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,manifest=Config.NONE,qualifiers="w393dp-h830dp-xxhdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class ViewBench {
    static Object keep;
    MainActivity ui;SessionState state;
    Method legacy;ListView list;BaseAdapter adapter;
    final com.sun.management.ThreadMXBean mem=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
    long allocated(){return mem.getThreadAllocatedBytes(Thread.currentThread().getId());}
    void bind(int n)throws Exception{
        if(legacy!=null){
            LinearLayout parent=new LinearLayout(ui);parent.setOrientation(LinearLayout.VERTICAL);
            for(int i=500-n;i<500;i++)parent.addView((View)legacy.invoke(ui,"k"+i,state.rows.get("k"+i)));
            keep=parent;
        }else{
            View[] scrap=new View[adapter.getViewTypeCount()];
            for(int i=adapter.getCount()-n;i<adapter.getCount();i++){
                int t=adapter.getItemViewType(i);scrap[t]=adapter.getView(i,scrap[t],list);
            }
            keep=scrap;
        }
    }
    void timings(int n,int runs)throws Exception{
        long[] b=new long[runs],t=b.clone();
        for(int i=-3;i<runs;i++){
            keep=null;long bytes=allocated(),now=System.nanoTime();bind(n);long dt=System.nanoTime()-now;
            if(i>=0){t[i]=dt;b[i]=allocated()-bytes;}
        }
        Arrays.sort(t);Arrays.sort(b);
        System.out.printf(Locale.ROOT,"VIEW %s rows=%d n=%d p50_ns=%d p95_ns=%d p50_allocated_bytes=%d%n",legacy==null?"ListView":"legacy",n,runs,t[runs/2],t[(int)(runs*.95)],b[runs/2]);
    }
    @Test public void rows()throws Exception{
        ui=Robolectric.buildActivity(MainActivity.class).get();
        Field engine=MainActivity.class.getDeclaredField("engine");engine.setAccessible(true);SessionRunner service=new SessionRunner(new EngineService());engine.set(ui,service);state=service.s;state.thread="fixture-123";
        for(int i=0;i<500;i++)state.rows.put("k"+i,new SessionState.Row(i%2==0?"你":"回复",i%2==0?"请修改示例 "+i:"## 第 "+i+" 轮\n已生成 **示例** [预览](out/"+i+".svg)\n\n"+"~~~js\nconst x=".replace('~',(char)96)+i+";\n~~~".replace('~',(char)96)));
        try{legacy=MainActivity.class.getDeclaredMethod("buildMessageView",String.class,SessionState.Row.class);legacy.setAccessible(true);}
        catch(NoSuchMethodException modern){
            list=new ListView(ui);Class<?> c=Class.forName("dev.spike.codex.TimelineAdapter");adapter=(BaseAdapter)c.getDeclaredConstructor(MainActivity.class,ListView.class,View.class).newInstance(ui,list,new View(ui));
            Method update=c.getDeclaredMethod("update",SessionState.class,boolean.class);update.invoke(adapter,state,true);Assert.assertEquals(30,adapter.getCount());
            Field field=c.getDeclaredField("window");field.setAccessible(true);Object window=field.get(adapter);
            Method prepend=window.getClass().getDeclaredMethod("prepend");while(adapter.getCount()<500)prepend.invoke(window);adapter.notifyDataSetChanged();
            Assert.assertEquals(500,adapter.getCount());
        }
        for(int i=0;i<10;i++)bind(50);
        if(legacy==null){
            long[][] times=new long[2][24],bytes=new long[2][24];
            for(int i=0;i<24;i++)for(int j=0;j<2;j++){
                int k=(i+j)%2;int size=30+k*20;
                keep=null;long start=allocated(),now=System.nanoTime();bind(size);
                times[k][i]=System.nanoTime()-now;bytes[k][i]=allocated()-start;
                System.out.printf("RAW %d %d %d %d%n",size,i,times[k][i],bytes[k][i]);
            }
            for(int k=0;k<2;k++){
                Arrays.sort(times[k]);Arrays.sort(bytes[k]);
                System.out.printf("VIEW ListView rows=%d n=24 p50_ns=%d p95_ns=%d p50_allocated_bytes=%d%n",30+20*k,(times[k][11]+times[k][12])/2,times[k][22],(bytes[k][11]+bytes[k][12])/2);
            }
        }else timings(100,9);

        timings(500,7);
    }
}
