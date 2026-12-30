package dev.spike.codex;

import android.graphics.*;
import android.widget.FrameLayout;

/** Resolution-independent stack of terminal windows for the empty conversation. */
final class WelcomeArt extends FrameLayout {
    private final Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path=new Path();
    private final ThemeTokens t;
    private final RectF tile=new RectF();
    private final Matrix matrix=new Matrix();

    WelcomeArt(MainActivity host){
        super(host);
        t=host.tokens;
        setWillNotDraw(false);
    }

    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
        if(w<=0||h<=0)return;
        int left=t.CARD, right=t.FIELD;
        ink.setShader(new LinearGradient(0,h,w,0,left,right,Shader.TileMode.CLAMP));
    }

    @Override protected void onDraw(Canvas c){
        Shader gradient=ink.getShader();
        ink.setStyle(Paint.Style.FILL);
        tile.set(0,0,getWidth(),getHeight());
        float radius=getResources().getDisplayMetrics().density*t.radiusCard;
        path.reset();
        path.addRoundRect(tile,radius,radius,Path.Direction.CW);
        c.save();
        c.clipPath(path);
        c.drawPaint(ink);
        ink.setShader(null);
        float s=Math.min(getHeight()/124f,getWidth()/300f);
        c.translate(getWidth()-128*s,(getHeight()-124*s)/2);
        c.scale(s,s);
        ink.setColor(t.LINE);
        for(int y=8;y<126;y+=10)
            for(int x=-15;x<138;x+=10)c.drawCircle(x,y,.9f,ink);
        ink.setColor(t.ripple);
        c.drawCircle(86,55,83,ink);
        c.drawCircle(86,55,61,ink);
        // Matrix columns are the projected horizontal and vertical edges.
        matrix.setValues(new float[]{.94f,-.32f,45,.26f,.91f,15,0,0,1});
        c.concat(matrix);
        tile.set(0,0,72,57);
        for(int i=2;i>=0;i--){
            c.save();
            c.translate(i*4,i*10);
            ink.setStyle(Paint.Style.FILL);
            ink.setColor(i==0?t.CARD:i==1?t.ACCENTBG:t.ACCENT);
            c.drawRoundRect(tile,9,9,ink);
            ink.setStyle(Paint.Style.STROKE);
            ink.setStrokeWidth(1);
            ink.setColor(t.LINE);
            c.drawRoundRect(tile,9,9,ink);
            c.restore();
        }
        ink.setStyle(Paint.Style.FILL);
        for(int i=0;i<3;i++){
            ink.setColor(i==0?t.ACCENT:i==1?t.MUTED:t.AMBER);
            c.drawCircle(10+7*i,8,2.1f,ink);
        }
        ink.setColor(t.LINE);
        c.drawRect(0,15,72,16,ink);
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeCap(Paint.Cap.ROUND);
        ink.setStrokeJoin(Paint.Join.ROUND);
        ink.setColor(t.accentInk);
        ink.setStrokeWidth(4.6f);
        path.reset();path.moveTo(17,26);path.lineTo(28,36);path.lineTo(17,46);
        path.moveTo(37,45);path.lineTo(54,45);
        c.drawPath(path,ink);
        c.restore();
        ink.setShader(gradient);
    }
}
