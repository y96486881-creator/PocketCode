package dev.spike.codex;
import android.view.*;
import android.widget.*;
import android.os.Looper;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,qualifiers="w393dp-h830dp-xxhdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class AnchorTest {
    @Test public void anchorAndStream() throws Exception {
        MainActivity ui=Robolectric.buildActivity(MainActivity.class).get();
        SessionState s=new SessionState();s.clear("fixture");
        for(int i=0;i<500;i++)s.rows.put("k"+i,new SessionState.Row("你","消息 "+i));
        android.app.Activity host=Robolectric.buildActivity(android.app.Activity.class).setup().get();
        ListView list=new ListView(ui);list.setPadding(48,36,48,36);
        TimelineAdapter adapter=new TimelineAdapter(ui,list,new View(ui));
        // ShadowAbsListView stores the listener without forwarding to the framework.
        assertSame(adapter,Shadows.shadowOf(list).getOnScrollListener());
        org.robolectric.shadow.api.Shadow.directlyOn(list,AbsListView.class,"setOnScrollListener",
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(AbsListView.OnScrollListener.class,adapter));
        host.setContentView(list);adapter.update(s,true);idle();assertEquals(30,adapter.getCount());
        assertEquals(29,list.getLastVisiblePosition());
        int pages=0;
        while(adapter.getCount()<500){
            String anchor=adapter.getItem(0);int before=adapter.getCount();
            adapter.onScrollStateChanged(list,AbsListView.OnScrollListener.SCROLL_STATE_TOUCH_SCROLL);
            list.setSelectionFromTop(0,-19);idle();
            int top=list.getFirstVisiblePosition();int offset=list.getChildAt(0).getTop()-list.getPaddingTop();
            System.out.printf("PAGE %d -> %d anchor=%s top=%d offset=%d%n",before,adapter.getCount(),adapter.getItem(top),top,offset);
            assertEquals(anchor,adapter.getItem(top));assertEquals(-19,offset);assertEquals(Math.min(500,before+30),adapter.getCount());pages++;
        }
        assertEquals(16,pages);adapter.onScrollStateChanged(list,0);
        SessionState.Row r=new SessionState.Row("回复","abc");r.streaming=true;s.rows.put("live",r);adapter.update(s,false);idle();
        assertEquals("k20",adapter.getItem(list.getFirstVisiblePosition()));
        adapter.bottom();idle();assertEquals(500,list.getLastVisiblePosition());
        View tail=list.getChildAt(list.getChildCount()-1);
        for(int i=0;i<20;i++){r.value+="x";adapter.update(s,false);idle();assertSame(tail,list.getChildAt(list.getChildCount()-1));}
        assertTrue(hasText(tail,r.value));System.out.println("STREAM visible holder unchanged x20, exact text, reader anchor preserved");
    }
    static boolean hasText(View v,String s){if(v instanceof TextView)return s.contentEquals(((TextView)v).getText());
        if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++)if(hasText(g.getChildAt(i),s))return true;}return false;}
    static void idle(){Shadows.shadowOf(Looper.getMainLooper()).idleFor(64,java.util.concurrent.TimeUnit.MILLISECONDS);}
}
