package dev.spike.codex;
import java.util.*;
import java.util.function.*;
import android.text.*;
import android.content.Context;

/** Headless view tree. Callbacks and dialog ownership are real, layout and OS services are fakes. */
class View {
    static final int IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS=8, VISIBLE=0, GONE=8, IMPORTANT_FOR_AUTOFILL_NO=8;
    final List<View> children = new ArrayList<>();
    View parent;
    String text="",description="";
    boolean enabled=true, selected;
    int visibility;
    Consumer<View> tap;

    View(Context c) {}
    void addView(View v, Object... ignored) { children.add(v); v.parent=this; }
    int getChildCount(){return children.size();}
    void removeAllViews(){for(View child:children)child.parent=null;children.clear();}
    View getParent(){return parent;}
    void setMinimumHeight(int h){}
    void setOnClickListener(Consumer<View> listener){tap=listener;}
    void setVisibility(int v){visibility=v;}
    int getVisibility(){return visibility;}
    void setEnabled(boolean b){enabled=b;}
    Object tag;
    void setTag(Object tag){this.tag=tag;}
    Object getTag(){return tag;}
    View getChildAt(int index){return children.get(index);}
    void removeViewAt(int index){children.remove(index).parent=null;}
    void setFocusableInTouchMode(boolean v){}
    void setSelected(boolean b){selected=b;}
    void setBackground(Object o){}
    void setGravity(int i){}
    void setContentDescription(String s){description=s;}
    void setTooltipText(String s){
        if(s.codePointCount(0,s.length())>15)throw new AssertionError("long hint "+s);
    }
    void setFocusable(boolean b){}
    int autofill;
    void setImportantForAutofill(int i){autofill=i;}
    void setMinHeight(int h){}
    void requestFocus(){}
    void post(Runnable job){job.run();}
    int getTop(){return 0;}
    boolean isAttachedToWindow(){return true;}
    List<View> visible(){
        List<View> all=new ArrayList<>();
        if(visibility==VISIBLE){
            all.add(this);
            for(View v:children)all.addAll(v.visible());
        }
        return all;
    }
    View find(String label){
        for(View v:visible())if(label.equals(v.text)||label.equals(v.description))return v;
        return null;
    }
    void click(String label){
        View v=find(label);
        while(v!=null && v.tap==null)v=v.parent;
        if(v==null || !v.enabled)throw new AssertionError("Missing action "+label);
        v.tap.accept(v);
    }
}
class LinearLayout extends View {
    LinearLayout(Context c){super(c);}
    static final int VERTICAL=1;
    static class MeasureSpec extends ScrollView.MeasureSpec {}
    int maxHeight;
    boolean aligned=true;
    void setBaselineAligned(boolean v){aligned=v;}
    void setOrientation(int v){}
    protected void onMeasure(int width,int height){maxHeight=height;}
    static class LayoutParams { LayoutParams(int w,int h){} LayoutParams(int w,int h,float weight){} }
}
class ScrollView extends LinearLayout {
    ScrollView(Context c){super(c);}
    int maxHeight;
    static class MeasureSpec {
        static final int UNSPECIFIED=0, AT_MOST=1;
        static int getMode(int value){return value==0?UNSPECIFIED:AT_MOST;}
        static int getSize(int value){return value;}
        static int makeMeasureSpec(int value,int mode){return value;}
    }
    protected void onMeasure(int width,int height){maxHeight=height;}
    void smoothScrollTo(int x,int y){}
    void scrollTo(int x,int y){}
    void setVerticalScrollBarEnabled(boolean b){}
    ScrollView getViewTreeObserver(){return this;}
    void addOnWindowFocusChangeListener(Consumer<Boolean> l){}
}
class ImageView extends View { ImageView(Context c){super(c);} }
class TextView extends View {
    TextView(Context c){super(c);}
    int gravity, drawablePadding;
    Integer startIcon, endIcon;
    void setGravity(int value){gravity=value;}
    void setCompoundDrawablePadding(int value){drawablePadding=value;}
    void setCompoundDrawablesRelative(Integer start,Integer top,Integer end,Integer bottom){
        startIcon=start;
        endIcon=end;
    }
    void setText(String s){text=s;}
    String getText(){return text;}
    void setTextColor(int color){}
    void setTextSize(int size){}
    void setAutoSizeTextTypeUniformWithConfiguration(int min,int max,int step,int unit){}
    void setHintTextColor(int color){}
    void setHint(String s){}
    void setSingleLine(boolean... b){}
    void setMaxLines(int count){}
    void setMinWidth(int n){}
    void setEllipsize(Object o){}
    void setInputType(int i){}
    boolean save=true;
    void setSaveEnabled(boolean b){save=b;}
}
class EditText extends TextView {
    EditText(Context c){super(c);}
    int imeOptions;
    boolean longClick=true,selectable=true,masked;
    void setImeOptions(int options){imeOptions=options;}
    void setLongClickable(boolean b){longClick=b;}
    void setTextIsSelectable(boolean b){selectable=b;}
    void setTransformationMethod(Object method){masked=method!=null;}
    int length(){return text.length();}
    int getLineCount(){return text.split("\n",-1).length;}
    void setFilters(InputFilter[] f){}
    void setSelection(int end){if(end!=length())throw new AssertionError("cursor");}
    TextWatcher watcher;
    void addTextChangedListener(TextWatcher w){watcher=w;}
    void setText(String s){super.setText(s);if(watcher!=null)watcher.onTextChanged(s,0,0,s.length());}
}
class CheckBox extends TextView {
    boolean checked;
    Object glyph;
    void setButtonDrawable(Object d){glyph=d;}
    void setButtonTintList(ColorStateList list){}
    CheckBox(Context c){super(c);tap=v->setChecked(!checked);}
    boolean isChecked(){return checked;}
    BiConsumer<View,Boolean> listen;
    void setOnCheckedChangeListener(BiConsumer<View,Boolean> l){listen=l;}
    void setChecked(boolean b){if(b==checked)return;checked=b;if(listen!=null)listen.accept(this,b);}
}
class Window {
    int gravity,flags;
    void addFlags(int value){flags|=value;}
    static final int FEATURE_NO_TITLE=1;
    void setGravity(int i){gravity=i;}
    void setBackgroundDrawable(Object o){}
    void setSoftInputMode(int i){}
    void setLayout(int w,int h){}
}
class ColorDrawable {ColorDrawable(int c){}}
class Dialog implements android.content.DialogInterface {
    public void cancel(){dismiss();}
    public void setCancelable(boolean b){outside=b;}
    static Dialog active;
    static int shows;
    final Window window=new Window();
    View content;
    boolean outside;
    Consumer<Dialog> close;
    Dialog(Context c){}
    void setContentView(View v){content=v;}
    void setCanceledOnTouchOutside(boolean b){outside=b;}
    void requestWindowFeature(int id){}
    Window getWindow(){return window;}
    void setOnDismissListener(Consumer<Dialog> listener){close=listener;}
    void show(){if(active!=null)throw new AssertionError("Stacked dialog");active=this;shows++;}
    boolean isShowing(){return this==active;}
    public void dismiss(){if(active==this){active=null;if(close!=null)close.accept(this);}}
    void outsideTap(){if(!outside)throw new AssertionError("Cannot close");dismiss();}
}
class ListView extends View { ListView(Context c){super(c);} }
class SheetChoices extends ListView {
    SheetChoices(BottomSheet sheet, String[] labels, android.content.DialogInterface.OnClickListener click,
                 boolean[] state, android.content.DialogInterface.OnMultiChoiceClickListener multi){super(sheet.ui);}
}
class PaperMotion {
    static void sheet(BottomSheet d,LinearLayout shell,LinearLayout grip){}
    static void card(MainActivity ui, View v){}
    static void width(BottomSheet d){}
}

class Switch extends CheckBox { Switch(Context c){super(c);} }

class ColorStateList {ColorStateList(int[][] states,int[] colors){}}
interface InputFilter {
    class LengthFilter implements InputFilter {
        LengthFilter(int length){if(length<=0)throw new AssertionError();}
    }
}
