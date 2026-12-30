package dev.spike.codex;

import android.view.*;
import android.widget.ScrollView;

/** Wrap short content. Give an enclosing ListView the next move when the inner edge is reached. */
final class ReadingScroll extends ScrollView {
    private final float fraction;
    private float previous;
    ReadingScroll(MainActivity ui,float fraction){
        super(ui);
        this.fraction=fraction;
        setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);
    }

    @Override protected void onMeasure(int width,int height){
        int cap=Math.round(getResources().getDisplayMetrics().heightPixels*fraction);
        if(MeasureSpec.getMode(height)!=MeasureSpec.UNSPECIFIED)cap=Math.min(cap,MeasureSpec.getSize(height));
        super.onMeasure(width,MeasureSpec.makeMeasureSpec(cap,MeasureSpec.AT_MOST));
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event){
        int action=event.getActionMasked();
        float y=event.getY();
        boolean handled=super.dispatchTouchEvent(event);
        ViewParent parent=getParent();
        if(parent!=null){
            if(action==MotionEvent.ACTION_DOWN)
                parent.requestDisallowInterceptTouchEvent(canScrollVertically(1)||canScrollVertically(-1));
            else if(action==MotionEvent.ACTION_MOVE && y!=previous)
                parent.requestDisallowInterceptTouchEvent(canScrollVertically(previous>y?1:-1));
            else if(action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL)
                parent.requestDisallowInterceptTouchEvent(false);
        }
        previous=y;
        return handled;
    }
}
