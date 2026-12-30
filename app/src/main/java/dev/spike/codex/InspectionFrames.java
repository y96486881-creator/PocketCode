package dev.spike.codex;

import android.graphics.*;
import android.media.*;
import android.os.*;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import org.json.*;
import static dev.spike.codex.InspectionPolicy.*;

/** The only source of pixels is this session's OWN_CONTENT_ONLY surface. */
final class InspectionFrames implements AutoCloseable {
    final ImageReader reader=ImageReader.newInstance(WIDTH,HEIGHT,PixelFormat.RGBA_8888,3);
    private Bitmap bitmap;
    private ByteBuffer packed;
    private final int[] scanline=new int[WIDTH];
    private boolean observing;
    private Image pending;
    private int owner;
    private long received,changed;
    private int signature;
    private boolean valid;

    synchronized void start(int id,Handler h) {
        if (id<=0) throw new SecurityException();
        owner=id;
        reader.setOnImageAvailableListener(this::receive,h);
    }
    private synchronized void receive(ImageReader source) {
        if(owner<=0||source!=reader)return;
        try {
            Image latest=source.acquireLatestImage();
            if(latest==null)return;
            // A static screen may never invalidate again. Hold only its newest buffer,
            // closing superseded images without mapping or fingerprinting their pixels.
            if(pending!=null)pending.close();
            pending=latest;
            if(observing)consume();
        } catch(RuntimeException failure){valid=false;}
    }
    synchronized void window(boolean open){
        observing=open;
        if(open && pending!=null)consume();
    }
    private void consume(){
        try(Image img=pending){
            pending=null;
            Image.Plane p=img.getPlanes()[0];
            if (p.getPixelStride()!=4 || p.getRowStride()<WIDTH*4) {valid=false;return;}
            ByteBuffer data=p.getBuffer();
            if(bitmap==null) bitmap=Bitmap.createBitmap(WIDTH,HEIGHT,Bitmap.Config.ARGB_8888);
            if(p.getRowStride()==WIDTH*4) bitmap.copyPixelsFromBuffer(data);
            else {
                if(packed==null) packed=ByteBuffer.allocateDirect(WIDTH*HEIGHT*4);
                packed.clear();
                for(int y=0;y<HEIGHT;y++) {
                    int pos=y*p.getRowStride();
                    data.limit(pos+WIDTH*4).position(pos);
                    packed.put(data);
                }
                packed.flip();
                bitmap.copyPixelsFromBuffer(packed);
            }
            int min=765,max=0,hash=1;
            for(int y=4;y<HEIGHT;y+=12){
                bitmap.getPixels(scanline,0,WIDTH,0,y,WIDTH,1);
                for(int x=4;x<WIDTH;x+=12){
                    int c=scanline[x],v=Color.red(c)+Color.green(c)+Color.blue(c);
                    min=Math.min(min,v);max=Math.max(max,v);
                    hash=31*hash+c;
                }
            }
            received=SystemClock.elapsedRealtime();
            if(!valid || hash!=signature)changed=received;
            signature=hash;
            valid=max-min>90;
        } catch(RuntimeException failure){valid=false;}
    }
    synchronized boolean ready(int id,long after) {
        return id>0 && id==owner && valid && received>=after && SystemClock.elapsedRealtime()-changed>=240;
    }
    synchronized Bitmap copy(int id,long after) {
        if(!ready(id,after))throw new IllegalStateException();
        return bitmap.copy(Bitmap.Config.ARGB_8888,true);
    }
    static String encode(Bitmap b,JSONArray nodes,boolean som) {
        try {
            if(som) {
                Canvas c=new Canvas(b);
                Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
                p.setStrokeWidth(3);
                for(int i=0;i<nodes.length();i++) {
                    JSONObject n=nodes.optJSONObject(i);
                    if(!n.optBoolean("click")&&!n.optBoolean("edit"))continue;
                    int l=n.optInt("l"),t=n.optInt("t");
                    p.setStyle(Paint.Style.STROKE);p.setColor(0xff1856d4);
                    c.drawRect(l,t,n.optInt("r"),n.optInt("b"),p);
                    l=Math.max(0,Math.min(WIDTH-53,l));t=Math.max(0,Math.min(HEIGHT-32,t));
                    p.setStyle(Paint.Style.FILL);c.drawRoundRect(l,t,l+53,t+32,6,6,p);
                    p.setColor(Color.WHITE);numberLabel(c,p,l+4,t+5,i+1);
                }
            }
            for(int w:new int[]{720,540}) {
                Bitmap scaled=Bitmap.createScaledBitmap(b,w,2*w,true);
                try {
                    for(int quality:new int[]{84,70,54}) {
                        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                        if(scaled.compress(Bitmap.CompressFormat.WEBP_LOSSY,quality,bytes)
                                && bytes.size()>0 && bytes.size()<=LIMIT)
                            return android.util.Base64.encodeToString(bytes.toByteArray(),android.util.Base64.NO_WRAP);
                    }
                } finally{if(scaled!=b)scaled.recycle();}
            }
            throw new IllegalStateException();
        } finally{b.recycle();}
    }
    // Standalone app_process has no guaranteed default typeface. Draw 3×5 digit masks.
    private static void numberLabel(Canvas canvas,Paint paint,int x,int y,int value) {
        int[] masks={0x7b6f,0x2c97,0x73e7,0x73cf,0x5bc9,0x79cf,0x79ef,0x7249,0x7bef,0x7bcf};
        for(char digit:Integer.toString(value).toCharArray()){
            int mask=masks[digit-'0'];
            for(int i=0;i<15;i++)if((mask&(1<<(14-i)))!=0){
                int l=x+4*(i%3),t=y+4*(i/3);
                canvas.drawRect(l,t,l+4,t+4,paint);
            }
            x+=16;
        }
    }
    @Override public synchronized void close(){
        owner=0;valid=false;observing=false;
        if(pending!=null){pending.close();pending=null;}
        reader.close();
        packed=null;
        if(bitmap!=null)bitmap.recycle();
    }
}
