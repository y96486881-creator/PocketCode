package dev.spike.codex;
import android.app.*;
import android.net.Uri;
import android.os.Looper;
import android.text.Spanned;
import android.text.style.ClickableSpan;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.*;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,qualifiers="w393dp-h830dp-xxhdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class PreviewTest {
    MainActivity ui;SessionRunner engine;File base,root;
    @Before public void setup() throws Exception {
        ui=Robolectric.buildActivity(MainActivity.class).get();ui.engine=engine=new SessionRunner(new EngineService());engine.host.selected=engine;
        base=Files.createTempDirectory("preview074").toFile();
        engine.kit=new NativeKit(base,base,base,name->null);engine.project="demo";root=engine.kit.project(engine.project);
    }
    @After public void clean()throws Exception{engine.net.shutdownNow();engine.net.awaitTermination(3,TimeUnit.SECONDS);Workspaces.purgeStage(base);}
    static WebResourceRequest request(String url,boolean main){return new WebResourceRequest(){
        public Uri getUrl(){return Uri.parse(url);}public boolean isForMainFrame(){return main;}
        public boolean isRedirect(){return false;}public boolean hasGesture(){return false;}
        public String getMethod(){return "GET";}public Map<String,String> getRequestHeaders(){return Collections.emptyMap();}
    };}
    static <T> T find(View v,Class<T> type){
        if(type.isInstance(v))return type.cast(v);
        if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++){T x=find(g.getChildAt(i),type);if(x!=null)return x;}}
        return null;
    }
    @Test public void web() throws Exception {
        NativeKit.write(new File(root,"out/local.css"),"body{}");
        for(String path:Arrays.asList("out/demo file.html","out/test.svg")){
            boolean svg=path.endsWith("svg");String html=svg?"<svg></svg>":"<html>local</html>";
            NativeKit.write(new File(root,path),html);ui.preview.previewProjectFile(path,null,false);
            BottomSheet dialog=((BottomSheet) ShadowDialog.getLatestDialog());assertNotNull(ShadowToast.getTextOfLatestToast(),dialog);
            WebView web=find(dialog.getWindow().getDecorView(),WebView.class);assertNotNull(web);
            assertFalse(web.getSettings().getBlockNetworkLoads());assertFalse(web.getSettings().getAllowFileAccess());
            assertFalse(web.getSettings().getAllowContentAccess());assertEquals(!svg,web.getSettings().getJavaScriptEnabled());
            String url=Shadows.shadowOf(web).getLastLoadedUrl();assertEquals("https://pocketcode.local/"+path.replace(" ","%20"),url);
            WebViewClient client=web.getWebViewClient();assertNotNull(client);
            WebResourceResponse page=client.shouldInterceptRequest(web,request(url,true));
            assertEquals(200,page.getStatusCode());assertEquals("text/html",page.getMimeType());
            assertTrue(page.getResponseHeaders().get("Content-Security-Policy").contains("connect-src 'self'"));
            try(InputStream data=page.getData()){assertTrue(new String(data.readAllBytes(),"UTF-8").contains(html));}
            WebResourceResponse css=client.shouldInterceptRequest(web,request("https://pocketcode.local/out/local.css",false));
            assertEquals(200,css.getStatusCode());assertEquals("text/css",css.getMimeType());css.getData().close();
            for(String bad:Arrays.asList("https://192.0.2.9/demo.html","https://pocketcode.local.192.0.2.20/x","http://pocketcode.local/x","file:///foo","data:text/plain,abc","https://pocketcode.local:443/x"))
                assertEquals(bad,403,client.shouldInterceptRequest(web,request(bad,false)).getStatusCode());
            for(String bad:Arrays.asList("missing.svg","%2e%2e/foo",".env"))assertEquals(404,client.shouldInterceptRequest(web,request("https://pocketcode.local/"+bad,false)).getStatusCode());
            System.out.println("PASS "+url+" blockNetworkLoads=false, local 200, CSS 200, CSP, 6 x 403, 3 x 404");dialog.dismiss();
        }
    }
    @Test public void missing(){
        ui.preview.openDeliverableTarget("./out/gone.svg");assertEquals("未在当前项目中找到文件：out/gone.svg",ShadowToast.getTextOfLatestToast());
        ui.preview.openDeliverableTarget("../outside.svg");assertEquals("读取文件失败",ShadowToast.getTextOfLatestToast());
        System.out.println("PASS missing file toast and separate invalid path response");
    }
    static void idle(){Shadows.shadowOf(Looper.getMainLooper()).idleFor(50,TimeUnit.MILLISECONDS);}
    void set(String name,Object v)throws Exception{Field f=MainActivity.class.getDeclaredField(name);f.setAccessible(true);f.set(ui,v);}
    void refresh(boolean expected)throws Exception{
        Method m=MainActivity.class.getDeclaredMethod("refreshProjectFilesCache",boolean.class);m.setAccessible(true);m.invoke(ui,true);
        for(int i=0;i<500&&ui.hasProjectMedia("z/demo.svg")!=expected;i++){Thread.sleep(10);idle();}
        idle();assertEquals(expected,ui.hasProjectMedia("z/demo.svg"));
    }
    int count(View v,boolean buttons){
        if(v instanceof TextView){CharSequence s=((TextView)v).getText();if(buttons)return s.toString().startsWith("▶ 在应用内预览")?1:0;
            return s instanceof Spanned?((Spanned)s).getSpans(0,s.length(),ClickableSpan.class).length:0;}
        int result=0;if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++)result+=count(g.getChildAt(i),buttons);}return result;
    }
    @Test public void mediaCache()throws Exception{
        set("input",new EditText(ui));set("suggestBar",ui.row());set("suggestScroll",new HorizontalScrollView(ui));
        ListView list=new ListView(ui);TimelineAdapter a=new TimelineAdapter(ui,list,new View(ui));set("timeline",a);
        Activity host=Robolectric.buildActivity(Activity.class).setup().get();host.setContentView(list);
        String md="~./z/demo.svg~ ~z/ghost.svg~ ~z/DEMO.svg~ [explicit](z/missing.html)".replace('~',(char)96);
        engine.s.rows.put("answer",new SessionState.Row("回复",md));a.update(engine.s,true);idle();
        assertEquals(1,count(list,true));assertEquals(1,count(list,false));
        for(int i=0;i<801;i++)Files.createFile(root.toPath().resolve("a"+i+".txt"));
        File svg=new File(root,"z/demo.svg");NativeKit.write(svg,"<svg/>");refresh(true);
        assertEquals(2,count(list,true));assertEquals(2,count(list,false));
        assertFalse(ui.hasProjectMedia("z/ghost.svg"));assertFalse(ui.hasProjectMedia("z/DEMO.svg"));
        Files.delete(svg.toPath());refresh(false);assertEquals(1,count(list,true));assertEquals(1,count(list,false));
        System.out.println("PASS existing backtick beyond 800; absent and wrong-case excluded; explicit link preserved; visible row rebound on creation/deletion");
    }
}
