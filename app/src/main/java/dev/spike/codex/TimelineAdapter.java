package dev.spike.codex;

import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;

import java.util.*;

final class TimelineAdapter extends BaseAdapter implements AbsListView.OnScrollListener {
    private final MainActivity ui;
    private final boolean readOnly;
    private final ListView list;
    private final View jump;
    private final TimelineWindow window = new TimelineWindow(true);
    private final MarkdownRenderer markdown;

    // Replace either identity independently without changing the row keys or grouping.
    static final class Sender {
        final String name;
        final int icon;
        Sender(String name,int icon) { this.name=name; this.icon=icon; }
    }
    private final Sender me, assistant;
    private boolean paging, following = true, dragging;
    static final int USER = 0,
            LIVE = 1,
            ANSWER = 2,
            TOOL = 3,
            STATUS = 4,
            OTHER = 5,
            GROUP = 6,
            CLOSE = 7;

    TimelineAdapter(MainActivity ui, ListView list, View jump) {
        this(ui,list,jump,false);
    }

    TimelineAdapter(MainActivity ui,ListView list,View jump,boolean readOnly) {
        this.readOnly=readOnly;
        this.ui = ui;
        me = new Sender("你",R.drawable.ic_person);
        assistant = new Sender(ui.getString(R.string.assistant_title),R.drawable.ic_sender);
        this.list = list;
        this.jump = jump;
        markdown = new MarkdownRenderer(ui);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setItemsCanFocus(true);
        list.setAdapter(this);
        list.setOnScrollListener(this);
    }

    public int getCount() {
        return window.count();
    }

    public String getItem(int position) {
        return window.key(position);
    }

    public long getItemId(int position) {
        return position;
    }

    public int getViewTypeCount() {
        return 8;
    }

    public int getItemViewType(int position) {
        return viewType(window, getItem(position), readOnly);
    }

    static int viewType(TimelineWindow window, String id, boolean readOnly) {
        if (window.closeTarget(id) != null) return CLOSE;
        if (window.group(id) != null || window.batch(id) != null) return GROUP;
        if (TimelineWindow.FOOTER.equals(id)) return TOOL;
        SessionState.Row row = window.state.rows.get(id);
        if (row!=null && row.step()) return TOOL;
        if (row == null) return STATUS;
        switch (row.type) {
            case "你":
                return USER;
            case "回复":
                return row.streaming || readOnly ? LIVE : ANSWER;
            case "命令":
            case "文件":
            case "子任务":
                return TOOL;
            case "状态":
                return STATUS;
            default:
                return OTHER;
        }
    }

    public View getView(int position, View convertView, ViewGroup parent) {
        int type = getItemViewType(position);
        ViewHolder h = convertView == null ? null : (ViewHolder) convertView.getTag();
        if (h == null || h.type != type) h = new ViewHolder(type);
        h.bind(getItem(position));
        return h.root;
    }

    private final Runnable ticker =
            new Runnable() {
                public void run() {
                    if (!list.isAttachedToWindow()
                            || window.state == null
                            || window.state.focus.current().isEmpty()) return;
                    for (int i = 0; i < list.getChildCount(); i++) {
                        ViewHolder h = (ViewHolder) list.getChildAt(i).getTag();
                        if (h.type == TOOL && (window.state.focus.running(h.key) && h.row.command() || window.autoExpanded(h.key) || TimelineWindow.FOOTER.equals(h.key))) h.clock();
                    }
                    list.postDelayed(this, 1000);
                }
            };
    private String active = "";
    private int mediaRevision;

    void mediaChanged() {
        mediaRevision++;
        boolean changed = false;
        for (int i = 0; i < list.getChildCount(); i++) {
            ViewHolder h = (ViewHolder) list.getChildAt(i).getTag();
            if (h.type == ANSWER && window.state.rows.get(h.key) == h.row) changed |= h.bind(h.key);
        }
        if (changed && following && !dragging) bottom();
    }

    void update(SessionState state, boolean reset) {
        if (reset || window.state != state) {
            following = true;
            selection.clear();
        }
        if (reset || !active.equals(state.focus.current())) {
            active = state.focus.current();
            list.removeCallbacks(ticker);
            if (!active.isEmpty()) list.postDelayed(ticker, 1000);
        }
        View top = list.getChildAt(0);
        String anchor = top == null ? null : ((ViewHolder) top.getTag()).key;
        int offset = top == null ? 0 : top.getTop() - list.getPaddingTop();
        boolean changed = window.sync(state, reset);
        if (changed) {
            notifyDataSetChanged();
            if (!following && anchor != null) {
                int at = window.position(anchor);
                SessionState.Row row = state.rows.get(anchor);
                if (at < 0 && row != null && row.step()) {
                    at = window.position(window.header(anchor));
                    offset = 0;
                }
                if (at >= 0) list.setSelectionFromTop(at, offset);
            }
        } else {
            for (int i = 0; i < list.getChildCount(); i++) {
                ViewHolder h = (ViewHolder) list.getChildAt(i).getTag();
                if (h.type != viewType(window, h.key, readOnly)) {
                    notifyDataSetChanged();
                    changed = true;
                    break;
                }
                if (h.type == LIVE || h.type == TOOL) changed |= h.bind(h.key);
            }
        }
        if (changed && following && !dragging && getCount() > 0) bottom();
    }

    // Resolve stable keys before recycling rows. Never scroll through a hundred children,
    // and never reuse the negative offset of a long terminal as the header offset.
    private void fold(String header) {
        if (header == null || window.state == null) return;
        int top = ui.dp(8);
        int index = window.position(header) - list.getFirstVisiblePosition();
        View child = index < 0 ? null : list.getChildAt(index);
        if (child != null) top = Math.max(top, child.getTop() - list.getPaddingTop());
        if (window.group(header) != null) window.toggleGroup(header);
        else if (window.batch(header) != null) window.toggleBatch(header);
        else if (window.state.rows.containsKey(header)) window.toggleDetail(header);
        else return;

        following = false;
        window.sync(window.state,false);
        int position = window.revealPosition(header);
        notifyDataSetChanged();
        if (position < 0) return;
        final int target = top;
        SessionState session = window.state;
        list.setSelectionFromTop(position, target + ui.dp(22));
        list.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            public boolean onPreDraw() {
                list.getViewTreeObserver().removeOnPreDrawListener(this);
                if (dragging || following || window.state != session) return true;
                int pos = window.position(header) - list.getFirstVisiblePosition();
                View bar = pos < 0 ? null : list.getChildAt(pos);
                if (bar != null && header.equals(((ViewHolder)bar.getTag()).key)) {
                    int distance = bar.getTop() - list.getPaddingTop() - target;
                    if (distance > 0) list.smoothScrollBy(Math.min(distance,ui.dp(22)),170);
                }
                return true;
            }
        });
    }

    void bottom() {
        following = true;
        if (getCount() == 0) return;
        if (list.getLastVisiblePosition() != getCount() - 1)
            list.setSelectionFromTop(getCount() - 1, 0);
        if (!tailScheduled) {
            tailScheduled = true;
            list.getViewTreeObserver().addOnPreDrawListener(tail);
            list.invalidate();
        }
    }

    private boolean tailScheduled;
    private final ViewTreeObserver.OnPreDrawListener tail =
            new ViewTreeObserver.OnPreDrawListener() {
                public boolean onPreDraw() {
                    list.getViewTreeObserver().removeOnPreDrawListener(this);
                    tailScheduled = false;
                    if (!following || dragging || getCount() == 0 || !list.isShown()) return true;
                    View last = list.getChildAt(list.getChildCount() - 1);
                    if (last != null && list.getLastVisiblePosition() == getCount() - 1)
                        list.scrollListBy(
                                Math.max(
                                        0,
                                        last.getBottom()
                                                + list.getPaddingBottom()
                                                - list.getHeight()));
                    return true;
                }
            };

    public void onScrollStateChanged(AbsListView v, int state) {
        dragging = state != SCROLL_STATE_IDLE;
        if (dragging) following = false;
        else following = !v.canScrollVertically(1);
    }

    public void onScroll(AbsListView v, int first, int visible, int total) {
        if (visible == 0) return;
        boolean end = !v.canScrollVertically(1);
        jump.setVisibility(end ? View.GONE : View.VISIBLE);
        if (dragging) following = end;
        if (first != 0 || paging || !window.older() || following && !end) return;
        paging = true;
        v.post(
                () -> {
                    View child = v.getChildAt(0);
                    int pos = v.getFirstVisiblePosition();
                    if (child != null
                            && pos == 0
                            && window.older()
                            && (!following || !v.canScrollVertically(1))) {
                        int y = child.getTop() - v.getPaddingTop();
                        int added = window.prepend();
                        notifyDataSetChanged();
                        list.setSelectionFromTop(pos + added, y);
                    }
                    paging = false;
                });
    }

    private final MessageSelection selection = new MessageSelection();
    private float downX,downY;
    private boolean moved, blocked;
    private String downKey;
    private TextView downText;
    private final android.graphics.Rect bounds = new android.graphics.Rect();

    private boolean contains(View v,int x,int y) {
        return v != null && v.getGlobalVisibleRect(bounds) && bounds.contains(x,y);
    }

    private View hit(View view,int x,int y) {
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)view;
            for (int i=group.getChildCount()-1;i>=0;i--) {
                View child = group.getChildAt(i);
                if (contains(child,x,y)) return hit(child,x,y);
            }
        }
        return view;
    }

    private boolean link(TextView tv,int x,int y) {
        if (!(tv.getText() instanceof android.text.Spanned) || tv.getLayout()==null) return false;
        int[] origin = new int[2];
        tv.getLocationOnScreen(origin);
        return MarkdownRenderer.linkAt(tv,x-origin[0],y-origin[1])!=null;
    }

    private boolean selecting() {
        return downText!=null && downText.hasSelection();
    }

    private void select(String id) {
        selection.toggle(id);
        for (int i=0;i<list.getChildCount();i++) {
            ViewHolder h = (ViewHolder)list.getChildAt(i).getTag();
            h.selectionChanged();
        }
    }

    // Observe only. Never intercept Android link, selection, attachment or scroll events.
    void observe(MotionEvent event) {
        if (readOnly || !list.isShown()) return;
        int x=(int)event.getRawX(), y=(int)event.getRawY();
        int action=event.getActionMasked();
        if (action==MotionEvent.ACTION_DOWN) {
            downKey=null;
            downText=null;
            downX=x;downY=y;
            moved=blocked=false;
            for (int i=0;i<list.getChildCount();i++) {
                ViewHolder h=(ViewHolder)list.getChildAt(i).getTag();
                if (!contains(h.root,x,y)) continue;
                if (contains(h.actions,x,y)) { blocked=true; break; }
                if (!contains(h.card,x,y) || h.type!=USER && h.type!=ANSWER && h.type!=LIVE) break;
                View leaf=hit(h.card,x,y);
                downText=leaf instanceof TextView ? (TextView)leaf : null;
                blocked=leaf.isClickable() && (downText==null || !downText.isTextSelectable())
                        || selecting() || downText!=null && link(downText,x,y);
                downKey=h.key;
                break;
            }
        } else if (action==MotionEvent.ACTION_CANCEL || action==MotionEvent.ACTION_POINTER_DOWN) {
            blocked=true;
        } else {
            int slop=ViewConfiguration.get(ui).getScaledTouchSlop();
            moved |= Math.abs(x-downX)>slop || Math.abs(y-downY)>slop;
            if (action!=MotionEvent.ACTION_UP || !MessageSelection.tap(blocked,moved,selecting(),
                    event.getEventTime()-event.getDownTime(), ViewConfiguration.getLongPressTimeout())) return;
            final String id=downKey;
            final TextView target=downText;
            SessionState state=window.state;
            if (target!=null && link(target,x,y)) return;
            list.post(() -> {
                if (state!=window.state || target!=null && target.hasSelection()) return;
                if (id==null || window.position(id)>=0) select(id);
            });
        }
    }

    private final class ViewHolder {
        final int type;
        final LinearLayout root = ui.col(), card = ui.col(), content = ui.col();
        final TextView title, body;
        private SignalArt.Rail rail;
        private LinearLayout actions;
        private TextView foot;
        private TextView retry;
        private ReadingScroll viewport;
        private LinearLayout commandActions;
        String key = "", text = "";
        SessionState.Row row;
        int boundMedia;
        boolean wasCurrent;

        ViewHolder(int type) {
            this.type = type;
            root.setTag(this);
            boolean mine = type == USER, tool = type == TOOL;
            if (type == CLOSE) {
                title = ui.chip("",12,ui.tokens.mutedInk,ui.tokens.FIELD,
                        () -> fold(window.closeTarget(key)));
                title.setMinHeight(ui.dp(32));
                ui.pad(title,12,3);
                LinearLayout.LayoutParams button = new LinearLayout.LayoutParams(-2,-2);
                button.gravity = Gravity.END;
                button.setMargins(0,ui.dp(2),ui.dp(8),ui.dp(6));
                root.addView(title,button);
                body = null;
                return;
            }
            boolean activity = tool || type == GROUP;
            if (activity) {
                root.setOrientation(LinearLayout.HORIZONTAL);
                rail=new SignalArt.Rail(ui);
                LinearLayout.LayoutParams stem = new LinearLayout.LayoutParams(ui.dp(16), -1);
                stem.rightMargin=ui.dp(5);
                root.addView(rail, stem);
            } else root.setPadding(0, ui.dp(ui.tokens.tiny), 0, ui.dp(ui.tokens.gap));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(mine ? -2 : -1, -2);
            if (mine) {
                lp.gravity = Gravity.END;
                lp.leftMargin = ui.dp(ui.tokens.edge);
            }
            root.addView(card, lp);
            if (activity) {
                ui.pad(card, ui.tokens.gap, ui.tokens.tiny);
                lp.width=0;
                lp.weight=1;
            } else if (type==ANSWER || type==LIVE) {
                card.setPadding(ui.dp(9),0,0,0);
                card.setBackground(new android.graphics.drawable.Drawable(){
                    final android.graphics.Paint paint=new android.graphics.Paint();
                    public void draw(android.graphics.Canvas canvas) {
                        paint.setColor(ui.tokens.highlight);
                        canvas.drawRect(0,0,ui.dp(1),getBounds().height(),paint);
                    }
                    public void setAlpha(int alpha) { paint.setAlpha(alpha); }
                    public void setColorFilter(android.graphics.ColorFilter f) { paint.setColorFilter(f); }
                    public int getOpacity(){return android.graphics.PixelFormat.TRANSLUCENT;}
                });
            } else if (mine || type == OTHER) {
                card.setBackground(
                        ui.shape(
                                mine ? ui.tokens.ACCENTBG : ui.tokens.CARD,
                                ui.tokens.radiusCard,
                                0));
                ui.pad(card, ui.tokens.inset, ui.tokens.small);
            }
            title = ui.label("", 13, ui.tokens.ACCENT, true);
            if(mine || type==ANSWER || type==LIVE) {
                ui.decorateSender(title, mine ? me.icon : assistant.icon, mine);
                title.setTextSize(13);
                title.setPadding(0,ui.dp(2),0,ui.dp(6));
            }else if(type==GROUP)ui.decorate(title,R.drawable.ic_stack,ui.tokens.MUTED,16);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            if (type != STATUS) card.addView(title);
            body =
                    ui.label(
                            "",
                            tool || type == STATUS ? 12 : 16,
                            type == STATUS ? ui.tokens.MUTED : ui.tokens.TEXT,
                            false);
            if (type == GROUP) {
                title.setMinHeight(ui.dp(34));
                title.setGravity(Gravity.CENTER_VERTICAL);
                ui.ripple(card,ui.tokens.radiusSmall);
                card.setOnClickListener(
                        v -> {
                            fold(key);
                        });
                return;
            }
            if (type == ANSWER) card.addView(content);
            else {
                body.setTextIsSelectable(true);
                if(tool){
                    viewport=new ReadingScroll(ui,.35f);
                    viewport.addView(body);
                    card.addView(viewport);
                }else card.addView(body);
            }
            if (tool) {
                title.setMinHeight(ui.dp(36));
                title.setGravity(Gravity.CENTER_VERTICAL);
                ui.decorate(title,R.drawable.ic_terminal,ui.tokens.MUTED,16);
                body.setTypeface(Typeface.MONOSPACE);
                ui.pad(body,10,9);
                viewport.setBackground(ui.shape(ui.tokens.dark?0xff151412:0xff2c2926,ui.tokens.radiusSmall,0));
                body.setTextColor(0xfff1e9df);
                body.setLineSpacing(ui.dp(4),1f);
                viewport.setClipToOutline(true);
                title.setOnClickListener(
                        v -> {
                            if (TimelineWindow.FOOTER.equals(key)) return;
                            fold(key);
                        });
                card.addView(
                        ui.chip(
                                ui.getString(R.string.timeline_on_scroll_01),
                                11,
                                ui.tokens.ACCENT,
                                ui.tokens.FIELD,
                                () -> ui.showText(row.type, row.value, false)));
                commandActions=ui.row();
                commandActions.setPadding(0,ui.dp(6),0,0);
                addCommandActions();
                card.addView(commandActions);
            } else if (mine || type==ANSWER || type==LIVE) {
                foot=ui.label("",11,ui.tokens.MUTED,false);
                foot.setVisibility(View.GONE);
                root.addView(foot);
                if (!readOnly) {
                    actions=ui.row();
                    actions.setVisibility(View.GONE);
                    actions.setBaselineAligned(false);
                    LinearLayout.LayoutParams bar = new LinearLayout.LayoutParams(-2,-2);
                    bar.gravity = mine ? Gravity.END : Gravity.START;
                    bar.topMargin = ui.dp(2);
                    root.addView(actions,bar);
                    shortcut("复制","复制全文",()->ui.copyText(row.value,"已复制全文"));
                    shortcut("分叉","从此分叉",()->{
                        if(window.state.thread.isEmpty()) ui.toast("此对话没有可用的原生线程");
                        else ui.forkDialog(key,row);
                    });
                    retry=shortcut("重试","将原提问放入草稿",()->ui.messageDraft(window.retryPrompt(key)));
                }
            }
        }

        private TextView shortcut(String label,String hint,Runnable run) {
            TextView item=ui.chip(label,12,ui.tokens.mutedInk,0,()->{
                if (selection.is(key) && window.state.rows.get(key)==row) {
                    run.run();
                    select(null);
                }
            });
            item.setContentDescription(hint);
            item.setTooltipText(hint);
            ui.pad(item,10,2);
            item.setSingleLine(true);
            item.setMinHeight(ui.dp(34));
            item.setMinWidth(ui.dp(48));
            actions.addView(item,new LinearLayout.LayoutParams(-2,-2));
            return item;
        }

        private void selectionChanged() {
            if (actions==null) return;
            boolean show=selection.is(key);
            if (show) retry.setVisibility(window.retryPrompt(key).trim().isEmpty() ? View.GONE : View.VISIBLE);
            if (show==(actions.getVisibility()==View.VISIBLE)) return;
            actions.setVisibility(show?View.VISIBLE:View.GONE);
            if (show) {
                actions.setAlpha(0f);
                actions.animate().alpha(1f).setDuration(130).start();
                actions.post(()->{
                    if (selection.is(key) && actions.isShown())
                        actions.requestRectangleOnScreen(new android.graphics.Rect(0,0,actions.getWidth(),actions.getHeight()));
                });
            }
        }

        private void messageChrome(String id,SessionState.Row r) {
            if (foot==null) return;
            selectionChanged();
            root.setPadding(0,ui.dp(9),0,ui.dp(7));
            boolean end=window.ending(id);
            foot.setVisibility(end?View.VISIBLE:View.GONE);
            if (end) {
                TurnTrace trace=window.state.traces.get(r.turnId);
                boolean latest=r.turnId.equals(window.state.latest);
                long ms=latest?Usage.totalMs(window.state,window.state.recentStats):trace.elapsedMs();
                int n=latest?Usage.steps(window.state,window.state.recentStats):trace.count();
                foot.setText((ms<0?"":Usage.duration(ms)+"  ·  ")+n+" 步");
                foot.setPadding(ui.dp(9),ui.dp(3),0,0);
            }
        }

        void clock() {
            if (row==null) return;
            if(row.command()){
                commandTitle();
                return;
            }
            title.setText((TimelineWindow.FOOTER.equals(key)?"● ":window.detail(key)?"▾ ":"▸ ")
                    +window.state.phase()+" · "+Usage.duration(window.state.phaseElapsed(SessionState.monotonicMs()))
                    +" · "+StepFocus.preview(row));
        }

        private String commandOutput(){
            return row.value.substring(row.outputStart());
        }

        private void addCommandActions(){
            ui.weight(commandActions,ui.chip("复制输出",13,ui.tokens.MUTED,0,
                    ()->ui.copyText(commandOutput(),"已复制输出")));
            ui.weight(commandActions,ui.chip("全屏查看",13,ui.tokens.ACCENT,ui.tokens.ACCENTBG,
                    ()->ui.fullLog(row.title,commandOutput())));
            TextView close=ui.chip("收起 ▲",12,ui.tokens.MUTED,0,()->fold(key));
            close.setMinHeight(ui.dp(34));
            ui.pad(close,4,2);
            close.setSingleLine(true);
            ui.weight(commandActions,close);
        }

        private void commandTitle() {
            boolean footer=TimelineWindow.FOOTER.equals(key);
            String id=footer?window.state.focus.current():key;
            StepFocus focus=window.state.focus;
            String prefix=footer?"● ":window.detail(key)?"▾ ":"▸ ";
            String state=focus.running(id)?Usage.duration(focus.millis(id,System.nanoTime()))+" · ":
                    row.failed?TurnTrace.failureLabel(row.exitCode):row.exitCode!=null?"完成 · ":"命令 · ";
            String name=row.title.isEmpty()?"执行命令":row.title;
            title.setText(prefix+state+name.replace('\n',' ').replace('\r',' '));
        }

        void tool() {
            boolean footer=TimelineWindow.FOOTER.equals(key);
            boolean current=footer || window.autoExpanded(key);
            wasCurrent=current;
            boolean expanded=!footer && window.detail(key);
            title.setTextColor(row.failed?ui.tokens.RED:current?ui.tokens.accentInk:ui.tokens.TEXT);
            title.setSingleLine(true);
            title.setMinHeight(ui.dp(36));
            if(rail!=null)rail.bind(current,row.failed);
            card.setBackground(ui.shape(current||expanded||row.failed?ui.tokens.CARD:ui.tokens.FIELD,
                    ui.tokens.radiusCard,row.failed?ui.tokens.RED:current?ui.tokens.LINE:0));
            if(row.command()){
                title.setSingleLine(true);
                title.setMinHeight(ui.dp(36));
                title.setEllipsize(TextUtils.TruncateAt.END);
                commandTitle();
                String output=window.commandVisible(key)?commandOutput():"";
                viewport.setVisibility(output.isEmpty()?View.GONE:View.VISIBLE);
                commandActions.setVisibility(expanded?View.VISIBLE:View.GONE);
                if(!expanded)viewport.scrollTo(0,0);
                body.setHorizontallyScrolling(!expanded);
                body.setMaxLines(expanded?output.length()+1:1);
                body.setVisibility(output.isEmpty()?View.GONE:View.VISIBLE);
                body.setText(output);
                card.getChildAt(2).setVisibility(View.GONE);
                return;
            }
            body.setHorizontallyScrolling(false);
            commandActions.setVisibility(View.GONE);
            viewport.setVisibility(expanded?View.VISIBLE:View.GONE);
            body.setMaxLines(1801);
            if (current) clock();
            else title.setText((expanded?"▾ ":"▸ ")+(row.failed?"⚠ ":"")
                    +(row.processNote?"过程":row.type)+" · "+row.displayTitle());
            body.setVisibility(expanded ? View.VISIBLE : View.GONE);
            String header = row.value;
            if (text.length() > 1800) {
                header = row.displayTitle() + "\n" + J.tail(header, 1200);
            }
            body.setText(expanded ? header : "");
            card.getChildAt(2)
                    .setVisibility(expanded && text.length()>1800 ? View.VISIBLE : View.GONE);
        }

        boolean bind(String id) {
            if (type == CLOSE) {
                key = id;
                title.setText(window.closeLabel(id));
                title.setContentDescription(window.batch(window.closeTarget(id)) == null
                        ? "收起本段过程" : "收起这组命令");
                return true;
            }
            if (type == GROUP) {
                key = id;
                TurnTrace t = window.group(id);
                ActivityBatch batch = window.batch(id);
                if (t == null && batch == null) return false;
                title.setSingleLine(true);
                title.setMinHeight(ui.dp(32));
                ui.decorate(title,t!=null?R.drawable.ic_stack:batch.kind==ActivityBatch.Kind.SEARCH
                        ?R.drawable.ic_search:batch.kind==ActivityBatch.Kind.LIST?R.drawable.ic_folder:R.drawable.ic_file,
                        t==null?ui.tokens.MUTED:ui.tokens.ACCENT,16);
                title.setText(t==null ? batch.title(window.revealed(id)) : window.caption(id));
                title.setBackground(ui.shape(ui.tokens.FIELD,16,0));
                ui.pad(title,10,2);
                title.setLayoutParams(new LinearLayout.LayoutParams(-2,-2));
                rail.bind(false,t!=null && window.warning(id));
                title.setTextColor(t == null ? ui.tokens.mutedInk : window.warning(id) ? ui.tokens.RED : ui.tokens.accentInk);
                return true;
            }
            SessionState.Row r = window.state.rows.get(TimelineWindow.FOOTER.equals(id)
                    ? window.state.focus.current():id);
            if (r == null) {
                root.setVisibility(View.GONE);
                return false;
            }
            root.setVisibility(View.VISIBLE);
            boolean same = row == r && id.equals(key);
            key=id;
            messageChrome(id,r);
            if (same && type==TOOL && text==r.value) {
                boolean changed=wasCurrent!=(window.autoExpanded(key)||TimelineWindow.FOOTER.equals(key));
                tool();
                return changed;
            }
            if (same
                    && text == r.value
                    && (type != ANSWER || boundMedia == mediaRevision || text.indexOf('`') < 0))
                return false;
            boundMedia = mediaRevision;
            if(viewport!=null && !same)viewport.scrollTo(0,0);
            row = r;
            key = id;
            String old = text;
            text = r.value;
            if (type == TOOL) {
                ui.decorate(title,r.command()?R.drawable.ic_terminal:r.type.equals("文件")?R.drawable.ic_file:
                        r.type.equals("计划")?R.drawable.ic_check:R.drawable.ic_stack,r.failed?ui.tokens.RED:ui.tokens.ACCENT,16);
                tool();
            }
            else if (type == ANSWER) {
                title.setText(assistant.name);
                content.removeAllViews();
                markdown.renderMarkdownBlocks(content, MarkdownLite.forFrame(text, false));
                if (content.getChildCount() == 0)
                    content.addView(ui.label(text, 15, ui.tokens.TEXT, false));
            } else {
                title.setText(type == LIVE ? assistant.name : type==USER ? me.name : r.type);
                if (type == LIVE && same && text.startsWith(old))
                    body.append(text, old.length(), text.length());
                else body.setText(text);
            }
            return true;
        }
    }
}
