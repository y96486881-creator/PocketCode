package dev.spike.codex;

import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.view.View;

/** Small density-independent shapes. Paths are rebuilt on size changes only. */
final class SignalArt {
    static final class Check extends Drawable {
        final Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path tick=new Path();
        final RectF box=new RectF();
        final ThemeTokens t;
        final int width;
        boolean on;
        Check(MainActivity ui){
            t=ui.tokens;
            width=ui.dp(26);
        }
        @Override public int getIntrinsicWidth(){return width;}
        @Override public int getIntrinsicHeight(){return width;}
        @Override public boolean isStateful(){return true;}
        @Override protected boolean onStateChange(int[] states){
            boolean next=false;
            for(int state:states)if(state==android.R.attr.state_checked)next=true;
            if(on==next)return false;
            on=next;
            invalidateSelf();
            return true;
        }
        @Override protected void onBoundsChange(Rect bounds){
            float u=bounds.width()/26f,x=bounds.left,y=bounds.top;
            box.set(x+u,y+4*u,x+19*u,y+22*u);
            tick.reset();
            tick.moveTo(x+5.5f*u,y+13*u);
            tick.lineTo(x+8.7f*u,y+16*u);
            tick.lineTo(x+14.5f*u,y+9.8f*u);
        }
        @Override public void draw(Canvas canvas){
            float d=width/26f;
            ink.setColor(on?t.accentInk:t.MUTED);
            ink.setStyle(on?Paint.Style.FILL:Paint.Style.STROKE);
            ink.setStrokeWidth(1.45f*d);
            canvas.drawRoundRect(box,5*d,5*d,ink);
            if(on){
                ink.setColor(t.BG);
                ink.setStrokeWidth(2*d);
                ink.setStyle(Paint.Style.STROKE);
                ink.setStrokeJoin(Paint.Join.ROUND);
                ink.setStrokeCap(Paint.Cap.ROUND);
                canvas.drawPath(tick,ink);
            }
        }
        @Override public void setAlpha(int a){ink.setAlpha(a);}
        @Override public void setColorFilter(ColorFilter c){ink.setColorFilter(c);}
        @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    }

    static final class Rail extends View {
        final ThemeTokens t;
        final float d;
        final Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG);
        boolean current,failed;
        Rail(MainActivity ui){
            super(ui);
            d=ui.getResources().getDisplayMetrics().density;
            t=ui.tokens;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        void bind(boolean active,boolean error){
            if(active==current && failed==error)return;
            current=active;
            failed=error;
            invalidate();
        }
        @Override protected void onDraw(Canvas c){
            float x=getWidth()*.5f,y=21*d;
            ink.setColor(t.LINE);
            ink.setStrokeWidth(1.4f*d);
            c.drawLine(x,0,x,getHeight(),ink);
            ink.setColor(t.BG);
            c.drawCircle(x,y,7*d,ink);
            if(current){
                ink.setColor(t.highlight);
                c.drawCircle(x,y,7*d,ink);
            }
            ink.setColor(failed?t.RED:t.accentInk);
            c.drawCircle(x,y,(current?4:3.6f)*d,ink);
            if(!current && !failed){
                ink.setColor(t.BG);
                c.drawCircle(x,y,2*d,ink);
            }
        }
    }

    static final class Meter extends View {
        final Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG);
        final ThemeTokens t;
        int pct=-2;
        Meter(MainActivity ui){
            super(ui);
            t=ui.tokens;
            ink.setStrokeCap(Paint.Cap.ROUND);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        void update(int value){
            if(value==pct)return;
            pct=value;
            invalidate();
        }
        @Override protected void onDraw(Canvas c){
            float y=getHeight()/2f;
            ink.setStrokeWidth(y);
            ink.setColor(t.LINE);
            c.drawLine(y,y,getWidth()-y,y,ink);
            if(pct>0){
                ink.setColor(pct>=75?t.AMBER:t.ACCENT);
                c.drawLine(y,y,y+(getWidth()-2*y)*pct/100f,y,ink);
            }
        }
    }
}
