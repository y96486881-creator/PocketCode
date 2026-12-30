package dev.spike.codex;

import java.io.IOException;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.text.style.*;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;


import org.json.*;

import java.io.File;
import java.text.DateFormat;
import java.util.*;
import java.util.function.*;

public final class MainActivity extends Activity {
    ThemeTokens tokens = ThemeTokens.DARK;
    SessionRunner engine;
    private boolean bound,
            asking,
            drawerOpen,
            drawerOnlyCurrentProject,
            backCallbackRegistered,
            prevBusy;
    private String activeId = "",
            zipProject = "", zipPath = "",
            pendingDocument = "",
            pendingImageSession = "",
            pendingExport = "",
            pendingImport = "",
            approvalsKey = "",
            drawerScope = "",
            drawerQuery = "",
            cachedFilesProject = "",
            lastStatusText = "";
    private List<String> cachedProjectFiles = Collections.emptyList();
    private final Set<String> collapsed = new HashSet<>();
    private TimelineAdapter timeline;
    private ListView conversation;
    private boolean showingWelcome;

    private FrameLayout root, chatFrame;
    private View scrim;
    private LinearLayout shell, drawer, drawerList, messages, approvalBox, suggestBar, imageBar;
    private HorizontalScrollView imageScroll;
    private ReadingScroll suggestScroll;
    private LinearLayout conversationArea,lower,compose,composeHeader,taskArea,logView;
    private FrameLayout editor;
    private boolean composing,ignoreCandidates;
    private TextView expand,count,compactCount;
    private final Runnable updateCounter=this::updateComposerCounter;
    private LinearLayout quickBar,primary;
    private BrowsePanel browser;
    private TextView resume130;
    private final QuestionCard questions=new QuestionCard(this);
    private ScrollView welcomeScroll;
    private TextView project,
            mode,
            right,
            stateText,
            queueBtn,
            stopBtn,
            ctxBadge,
            details,
            modeBtn,
            attachBtn,
            more,
            submit,
            history,
            plus,
            jumpBottom;
    private TextView drawerProviderTitle, drawerProviderSub, drawerFilterAll, drawerFilterProj;
    private EditText input, drawerSearch;
    private InspectionPanel inspection;
    private TextView inspectSuggestion;

    void openInspection() {
        if(!allow(Operation.PROBE) || engine.page!=null)return;
        if(inspection!=null)inspection.stop();
        inspection=new InspectionPanel(this,engine.inspectionOffer());
    }

    void appendInspection(String observation) {
        input.append("\n"+observation+"\n");
        engine.save(false);
        renderImageBar();
        toast("已加入草稿，请检查图片与文字后发送");
    }
    private LinearLayout runLine, usageLine, topUsage, idleUsage;
    private View pulse, idleDot;
    private TextView elapsed;
    private boolean resumed, ticking;
    private long busySince;
    private final Runnable statusTick = () -> {
        ticking = false;
        if (resumed && live() && engine.busy && primary.isShown()) updateMeters(engine);
    };
    private int drawerWidth;
    private Object backCallbackObj;
    private PerfTelemetry.Turn pendingFrame;
    private final Window.OnFrameMetricsAvailableListener frames =
            (window, metrics, dropped) -> {
                PerfTelemetry.Turn t = pendingFrame;
                pendingFrame = null;
                if (t != null && engine != null && t == engine.measure)
                    t.frame(metrics.getMetric(FrameMetrics.TOTAL_DURATION));
            };
    private final Runnable renderTask = this::render;
    private LinearLayout activeTasks;
    private String taskBadges="";
    private void showTasks(SessionRunner current) {
        List<SessionRunner> running=current.host.runs.all();
        StringBuilder key=new StringBuilder();
        for(SessionRunner r:running)key.append(r.local).append(r.badge()).append(r.project).append(r.title).append(r==current);
        if(taskBadges.equals(key.toString()))return;
        taskBadges=key.toString();
        activeTasks.removeAllViews();

        for(SessionRunner r:running){
            if (r == current) continue;
            String id=r.local,scope=r.scope;
            boolean shared=running.stream().anyMatch(other->other!=r && other.project.equals(r.project));
            String label=r.badge()+" · "+(shared?id.substring(0,4)+" · ":"")+r.project;
            TextView tab=chip(label,12,tokens.accentInk,tokens.ACCENTBG,()->{
                        if(live())engine.loadFromWorkspace(id,scope);
                    });
            tab.setSingleLine(true);
            tab.setEllipsize(TextUtils.TruncateAt.END);
            tab.setContentDescription(r.badge()+" · "+r.project+" · "+r.title);
            tab.setMinHeight(dp(34));
            pad(tab,tokens.gap,tokens.tiny);
            activeTasks.addView(tab,new LinearLayout.LayoutParams(-2,-2));
        }
        activeTasks.setVisibility(activeTasks.getChildCount()==0 ? View.GONE : View.VISIBLE);
        if(drawerOpen)refreshDrawerList();
    }
    private final ServiceConnection binding =
            new ServiceConnection() {
                public void onServiceConnected(ComponentName name, IBinder binder) {
                    engine = ((EngineService.Link) binder).get();
                    engine.views.add(renderTask);
                    engine.refreshStorage();
                    engine.health(true);
                    refreshProjectFilesCache(true);
                    render();
                }

                public void onServiceDisconnected(ComponentName name) {
                    engine = null;
                    stateText.setText(getString(R.string.main_01));
                    submit.setEnabled(false);
        decorate(attachBtn,R.drawable.ic_folder,tokens.ACCENT,16);
        decorate(submit,R.drawable.ic_send,tokens.BG,16);
                }
            };

    @Override
    protected void onCreate(Bundle saved) {
        LocalSettings local = new LocalSettings(this);
        tokens =
                ThemeTokens.resolve(
                        systemDark(), local.text("appearance", "system"), local.text("skin", ""),
                        local.text(ThemeTokens.Palette.PREF, ""));
        setTheme(tokens.dark ? R.style.AppTheme : R.style.DayTheme);
        super.onCreate(saved);
        if (saved == null) taskIntent = getIntent();
        SystemBars.apply(getWindow(), tokens);
        if (saved != null) {
            zipProject=saved.getString("zipProject173","");
            zipPath=saved.getString("zipPath173","");
            pendingDocument = saved.getString("document121", "");
            pendingImageSession = saved.getString("imageSession161", "");
            pendingExport = saved.getString("export121", "");
        }
        if (saved != null) {
            pendingImport = saved.getString("importName", "");
            importHere = saved.getBoolean("importHere");
            waitingRequest = saved.getInt("waitingImportRequest");
            if (waitingRequest == 41 || waitingRequest == 42 || waitingRequest == 43 || waitingRequest == 46 || waitingRequest == 48)
                waitingDocument = saved.getParcelable("waitingImportUri");
        }
        root = new FrameLayout(this);
        root.setBackgroundColor(tokens.BG);
        root.setFocusableInTouchMode(true);
        root.requestFocus();
        setContentView(root);
        getWindow().addOnFrameMetricsAvailableListener(frames, new Handler(Looper.getMainLooper()));
        shell = col();
        shell.setBackgroundColor(tokens.BG);
        root.addView(shell, new FrameLayout.LayoutParams(-1, -1));

        primary=col();
        shell.addView(primary,new LinearLayout.LayoutParams(-1,0,1f));
        browser=new BrowsePanel(this,this::openDrawer,this::openPage);
        shell.addView(browser.panel,new LinearLayout.LayoutParams(-1,0,1f));
        conversationArea=col();
        primary.addView(conversationArea,new LinearLayout.LayoutParams(-1,0,1f));
        LinearLayout top = row();
        pad(top, tokens.gap, tokens.small);
        conversationArea.addView(top);
        history =
                iconButton(
                        R.drawable.ic_history,
                        getString(R.string.history_button),
                        tokens.TEXT,
                        tokens.BG,
                        this::openDrawer);
        top.addView(history, lp(48, 48));
        LinearLayout center = col();
        pad(center, tokens.tiny, 0);
        weight(top, center);
        project = label(getString(R.string.app_name), 17, tokens.TEXT, true);
        project.setSingleLine(true);
        project.setEllipsize(TextUtils.TruncateAt.END);
        center.setOnClickListener(v -> workspaceLocation());
        center.setTooltipText("查看工作区位置");
        center.addView(project);
        mode = label(getString(R.string.assistant_subtitle), 11, tokens.MUTED, false);
        mode.setSingleLine(true);
        mode.setEllipsize(TextUtils.TruncateAt.END);
        center.addView(mode);
        plus =
                iconButton(
                        R.drawable.ic_new_chat,
                        getString(R.string.new_chat),
                        tokens.TEXT,
                        tokens.BG,
                        () -> {
                            if (allow(Operation.HISTORY)) engine.newChat(engine.project);
                        });
        top.addView(plus, lp(48, 48));
        more =
                iconButton(
                        R.drawable.ic_controls,
                        getString(R.string.settings_title),
                        tokens.TEXT,
                        tokens.BG,
                        this::settingsMenu);
        more.setTooltipText("管理账号、偏好和工具");
        plus.setTooltipText("在本项目开始新对话");
        history.setTooltipText("查找和管理旧对话");
        top.addView(more, lp(48, 48));
        activeTasks=row();
        activeTasks.setVisibility(View.GONE);
        conversationArea.addView(activeTasks);
        topUsage = col();
        pad(topUsage, tokens.inset, 0);
        conversationArea.addView(topUsage);
        spacer(conversationArea, tokens.inline);

        chatFrame = new FrameLayout(this);
        conversationArea.addView(chatFrame, new LinearLayout.LayoutParams(-1, 0, 1f));
        conversation = new ListView(this);
        pad(conversation, tokens.gutter, tokens.inset);
        chatFrame.addView(conversation, new FrameLayout.LayoutParams(-1, -1));
        welcomeScroll = new ScrollView(this);
        welcomeScroll.setFillViewport(true);
        chatFrame.addView(welcomeScroll, new FrameLayout.LayoutParams(-1, -1));
        messages = col();
        pad(messages, tokens.gutter, tokens.tiny);
        welcomeScroll.setVerticalScrollBarEnabled(false);
        welcomeScroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        welcomeScroll.addView(messages);
        jumpBottom =
                chip(
                        getString(R.string.jump_to_end),
                        12,
                        tokens.accentInk,
                        tokens.CARD,
                        () -> timeline.bottom());
        jumpBottom.setBackground(shape(tokens.CARD,21,tokens.LINE));
        decorate(jumpBottom,R.drawable.ic_down,tokens.MUTED,14);
        timeline = new TimelineAdapter(this, conversation, jumpBottom);
        jumpBottom.setVisibility(View.GONE);
        FrameLayout.LayoutParams jlp =
                new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
        jlp.rightMargin = dp(tokens.gutter);
        jlp.bottomMargin = dp(tokens.inset);
        chatFrame.addView(jumpBottom, jlp);

        approvalBox = col();
        pad(approvalBox, tokens.gutter, 0);
        conversationArea.addView(approvalBox);

        lower = col();
        pad(lower, tokens.inset, tokens.gap);
        primary.addView(lower);
        taskArea = col();
        lower.addView(taskArea);
        idleUsage = col();
        taskArea.addView(idleUsage);
        runLine = row();
        taskArea.addView(runLine);
        LinearLayout action = row();
        pad(action, tokens.gap, 0);
        action.setMinimumHeight(dp(42));
        action.setBackground(shape(tokens.ACCENTBG, tokens.radiusSmall, 0));
        ripple(action, tokens.radiusSmall);
        action.setOnClickListener(v -> showPlan());
        action.setTooltipText("查看计划与步骤进度");
        weight(runLine, action);
        pulse = new View(this);
        pulse.setBackground(shape(tokens.ACCENT, 6, 0));
        action.addView(pulse, lp(8, 8));
        stateText = label(getString(R.string.preparing_runtime), 13, tokens.ACCENT, true);
        pad(stateText, tokens.gap, 0);
        stateText.setSingleLine(true);
        stateText.setEllipsize(TextUtils.TruncateAt.END);
        weight(action, stateText);
        elapsed = label("", 12, tokens.ACCENT, true);
        elapsed.setSingleLine(true);
        elapsed.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        elapsed.setMinWidth(dp(34));
        action.addView(elapsed);
        action.addView(new View(this), lp(tokens.tiny, 1));
        action.addView(vector(R.drawable.ic_arrow, tokens.ACCENT, 13), lp(14,14));
        LinearLayout taskLine = row();
        taskArea.addView(taskLine);
        queueBtn = chip("", 12, tokens.ACCENT, tokens.FIELD, this::showQueue);
        taskLine.addView(queueBtn);
        resume130 =
                chip(
                        "一键续跑",
                        13,
                        tokens.BG,
                        tokens.ACCENT,
                        () -> {
                            if (!live()) return;
                            String resumeLocal = engine.local, thread = engine.s.thread;
                            confirm(
                                    "继续上次任务？",
                                    "会在原会话发一条新的继续指令，可能计费。请先核对已执行的操作，待发消息保持暂停。",
                                    () -> {
                                        if (live()
                                                && engine.local.equals(resumeLocal)
                                                && thread.equals(engine.s.thread))
                                            engine.continueTurn();
                                    });
                        });
        resume130.setVisibility(View.GONE);
        taskLine.addView(resume130);
        stopBtn =
                chip(
                        "停止",
                        13,
                        tokens.RED,
                        tokens.FIELD,
                        this::confirmStop);
        queueBtn.setTooltipText("查看、撤销或继续发送");
        stopBtn.setTooltipText("中止当前任务");
        resume130.setTooltipText("接着上次的任务继续");
        stopBtn.setSingleLine(true);
        stopBtn.setMinHeight(dp(42));
        stopBtn.setBackground(shape(tokens.CARD, tokens.radiusSmall, tokens.LINE));
        LinearLayout.LayoutParams stopLayout = new LinearLayout.LayoutParams(-2, -2);
        stopLayout.leftMargin = dp(tokens.gap);
        runLine.addView(stopBtn, stopLayout);
        stopBtn.setVisibility(View.GONE);
        queueBtn.setVisibility(View.GONE);

        usageLine = row();
        usageLine.setMinimumHeight(dp(42));
        idleUsage.addView(usageLine);
        idleUsage.setVisibility(View.GONE);
        idleDot = new View(this);
        idleDot.setOnClickListener(v -> {
            if (live()) toast(UiOptions.status(engine.status, false, engine.lastIssue));
        });
        usageLine.addView(idleDot, lp(8, 8));
        usageLine.addView(new View(this),lp(5,1));
        ctxBadge = new MeterBadge(this,this::showContextSheet);
        weight(usageLine, ctxBadge);
        right = chip(getString(R.string.show_changes), 12, tokens.ACCENT, tokens.BG, this::diff);
        right.setTooltipText("检查改过的文件");
        pad(right, tokens.gap, tokens.tiny);
        decorate(right,R.drawable.ic_branch,tokens.ACCENT,15);
        right.setSingleLine(true);
        right.setMinHeight(dp(40));
        usageLine.addView(right);

        // Conversation actions stay out of the enlarged editor.
        quickBar = col();
        quickBar.setVisibility(View.GONE);
        taskArea.addView(quickBar);
        inspectSuggestion=chip("已编出测试包 · 离屏自检",13,tokens.ACCENT,tokens.ACCENTBG,this::openInspection);
        inspectSuggestion.setVisibility(View.GONE);
        taskArea.addView(inspectSuggestion);
        // Pending image attachments strip
        imageScroll = new HorizontalScrollView(this);
        imageScroll.setHorizontalScrollBarEnabled(false);
        imageScroll.setVisibility(View.GONE);
        imageBar = row();
        pad(imageBar, tokens.inline, tokens.tiny);
        imageScroll.addView(imageBar);
        lower.addView(imageScroll, new LinearLayout.LayoutParams(-1, -2));

        suggestScroll=new ReadingScroll(this,.23f);
        suggestScroll.setVisibility(View.GONE);
        suggestScroll.setBackground(shape(tokens.FIELD,tokens.radiusSmall,tokens.LINE));
        suggestBar=col();
        suggestScroll.addView(suggestBar);
        lower.addView(suggestScroll,new LinearLayout.LayoutParams(-1,-2));

        compose = col();
        compose.setBackground(shape(tokens.CARD, tokens.radiusLarge, tokens.LINE));
        compose.setElevation(dp(3));
        pad(compose, tokens.gap, tokens.gap);
        compose.setElevation(dp(2));
        lower.addView(compose);
        composeHeader=row();
        composeHeader.setVisibility(View.GONE);
        composeHeader.addView(label("撰写消息",17,tokens.TEXT,true));
        count=label("",12,tokens.MUTED,false);
        count.setGravity(Gravity.CENTER);
        weight(composeHeader,count);
        composeHeader.addView(chip("收起",14,tokens.ACCENT,tokens.ACCENTBG,()->composer(false)));
        compose.addView(composeHeader);
        editor=new FrameLayout(this);
        compose.addView(editor,new LinearLayout.LayoutParams(-1,-2));
        input = new EditText(this);
        input.setTextSize(16);
        input.setTextColor(tokens.TEXT);
        input.setHintTextColor(tokens.mutedInk);
        input.setHint(getString(R.string.compose_hint));
        input.setBackground(null);
        input.setMinLines(1);
        input.setMaxLines(5);
        input.setGravity(Gravity.TOP);
        input.setPadding(dp(tokens.gap), dp(tokens.gap), dp(tokens.gap), dp(tokens.inset));
        input.setSaveEnabled(false);
        input.setInputType(
                InputType.TYPE_CLASS_TEXT
                        | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                        | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        // Keep an oversized paste editable. The send action reports the limit.
        editor.addView(input,new FrameLayout.LayoutParams(-1,-2));
        expand=iconButton(R.drawable.ic_expand,"展开全屏撰写",tokens.ACCENT,tokens.FIELD,()->composer(true));
        expand.setVisibility(View.GONE);
        editor.addView(expand,new FrameLayout.LayoutParams(dp(44),dp(44),Gravity.TOP|Gravity.END));
        compactCount=label("",10,tokens.MUTED,false);
        compactCount.setVisibility(View.GONE);
        compactCount.setGravity(Gravity.CENTER);
        editor.addView(compactCount,new FrameLayout.LayoutParams(dp(48),dp(26),Gravity.BOTTOM|Gravity.END));
        input.setPaddingRelative(dp(tokens.gap),dp(tokens.gap),dp(48),dp(tokens.inset));
        input.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->updateComposerCounter());
        input.setOnClickListener(v->{ignoreCandidates=false;updateInlineSuggestions();});
        input.addTextChangedListener(
                new TextWatcher() {
                    public void beforeTextChanged(
                            CharSequence s, int start, int count, int after) {}

                    public void onTextChanged(CharSequence s, int start, int before, int count) {
                        if (engine != null && activeId.equals(engine.local))
                            engine.editDraft(s.toString());
                        if (live() && !engine.configured() && !engine.busyNow()) {
                            boolean local = TurnTools.local(s.toString().trim()) || s.toString().startsWith("/");
                            submit.setEnabled(local);
                            submit.setAlpha(local ? 1f : .45f);
                        }
                        input.removeCallbacks(updateCounter);
                        input.post(updateCounter);
                        ignoreCandidates=false;
                        updateInlineSuggestions();
                    }

                    public void afterTextChanged(Editable s) {}
                });

        LinearLayout controls = row();
        compose.addView(controls);
        attachBtn = composeAction(controls, "项目", "工作区与文件", this::projects);
        modeBtn = composeAction(controls, "模式", "模式与权限", this::permissionDialog);
        details = composeAction(controls, "模型", "模型与思考", this::openModelPicker);
        submit = composeAction(controls, getString(R.string.send), "发送消息", this::send);
        attachBtn.setTooltipText("切换项目、导入或导出文件");
        modeBtn.setTooltipText("选择能做什么和何时询问");
        details.setTooltipText("更换模型和思考深度");
        submit.setTextColor(tokens.BG);
        submit.setBackground(shape(tokens.accentInk, tokens.radiusSmall, 0));
        submit.setEnabled(false);
        decorate(attachBtn,R.drawable.ic_folder,tokens.ACCENT,16);
        decorate(submit,R.drawable.ic_send,tokens.BG,16);

        buildDrawer();
        root.requestApplyInsets();
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener(
                    (v, insets) -> {
                        Insets bars =
                                insets.getInsets(
                                        WindowInsets.Type.systemBars()
                                                | WindowInsets.Type.ime()
                                                | WindowInsets.Type.displayCutout());
                        shell.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                        Insets sys =
                                insets.getInsets(
                                        WindowInsets.Type.systemBars()
                                                | WindowInsets.Type.displayCutout());
                        drawer.setPadding(sys.left, sys.top, 0, sys.bottom);
                        return insets;
                    });
        } else {
            root.setOnApplyWindowInsetsListener(
                    (v, i) -> {
                        shell.setPadding(
                                i.getSystemWindowInsetLeft(),
                                i.getSystemWindowInsetTop(),
                                i.getSystemWindowInsetRight(),
                                i.getSystemWindowInsetBottom());
                        drawer.setPadding(
                                i.getSystemWindowInsetLeft(),
                                i.getSystemWindowInsetTop(),
                                0,
                                i.getSystemWindowInsetBottom());
                        return i;
                    });
        }
        if (Build.VERSION.SDK_INT >= 33) {
            backCallbackObj=(OnBackInvokedCallback)this::handleBack;
        }
        bound =
                bindService(
                        new Intent(this, EngineService.class), binding, Context.BIND_AUTO_CREATE);
    }

    private Set<String> cachedMedia = Collections.emptySet();
    private int fileRequest;

    boolean hasProjectMedia(String path) {
        return engine != null
                && cachedFilesProject.equals(engine.projectKey())
                && cachedMedia.contains(path);
    }

    private void refreshProjectFilesCache() {
        refreshProjectFilesCache(false);
    }

    private void refreshProjectFilesCache(boolean force) {
        if (!live()) return;
        SessionRunner owner = engine;
        String cur = owner.projectKey();
        if (!cur.equals(cachedFilesProject)) {
            cachedProjectFiles = Collections.emptyList();
            cachedMedia = Collections.emptySet();
            cachedFilesProject = cur;
        } else if (!force) return;
        int request = ++fileRequest;
        owner.listProjectFiles(
                (list, media) -> {
                    if (!live()
                            || owner != engine
                            || request != fileRequest
                            || !cur.equals(engine.projectKey())) return;
                    cachedProjectFiles = list;
                    if (!cachedMedia.equals(media)) {
                        cachedMedia = media;
                        timeline.mediaChanged();
                    }
                    updateInlineSuggestions();
                });
    }

    void updateComposerCounter() {
        int size=Character.codePointCount(input.getText(),0,input.length());
        count.setText(size+" / 32,000 字");
        count.setTextColor(size>Handoff.LIMIT?tokens.RED:tokens.mutedInk);
        expand.setVisibility(!composing && input.getLineCount()>3?View.VISIBLE:View.GONE);
        compactCount.setVisibility(expand.getVisibility());
        compactCount.setText(String.valueOf(size));
        compactCount.setTextColor(size>Handoff.LIMIT?tokens.RED:tokens.mutedInk);
    }

    private void composer(boolean full){
        if(composing==full)return;
        composing=full;
        // Resize the same EditText, never replace its Editable, selection or composing spans.
        conversationArea.setVisibility(full?View.GONE:View.VISIBLE);
        taskArea.setVisibility(full?View.GONE:View.VISIBLE);
        composeHeader.setVisibility(full?View.VISIBLE:View.GONE);
        for(View view:new View[]{lower,compose,editor})
            view.setLayoutParams(new LinearLayout.LayoutParams(-1,full?0:-2,full?1f:0f));
        input.setLayoutParams(new FrameLayout.LayoutParams(-1,full?-1:-2));
        input.setPaddingRelative(dp(tokens.gap),dp(tokens.gap),dp(full?tokens.gap:48),dp(tokens.inset));
        if(full)input.setMaxHeight(getResources().getDisplayMetrics().heightPixels);
        else input.setMaxLines(5);
        updateComposerCounter();
        input.post(()->{
            if(input.getSelectionEnd()>=0)input.bringPointIntoView(input.getSelectionEnd());
        });
        syncBack();
    }

    private void restKeyboard(){
        if(root==null)return;
        root.requestFocus();
        android.view.inputmethod.InputMethodManager ime=getSystemService(android.view.inputmethod.InputMethodManager.class);
        if(ime!=null)ime.hideSoftInputFromWindow(root.getWindowToken(),0);
    }

    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if(!focused && root!=null)root.requestFocus();
    }

    void confirmStop(){
        if(live() && engine.busy)confirmStop(engine.stopToken());
    }

    void confirmStop(String task){
        if(!live() || !engine.busy || !engine.stopToken().equals(task)){
            toast("任务已结束或已切换");
            return;
        }
        SessionRunner owner=engine;
        String name=owner.project+" · "+owner.taskName();
        BottomSheet.confirm(this,"停止当前任务？",name+"\n中止后已完成的更改会保留，待发消息将暂停。",
                "确认停止",true,()->{
                    if(live() && engine==owner && owner.busy && task.equals(owner.stopToken()))owner.stop();
                    else toast("任务已结束或已切换");
                });
    }

    void fullLog(String name,String text){
        if(logView!=null || composing)return;
        restKeyboard();
        logView=col();
        pad(logView,tokens.gutter,tokens.inset);
        LinearLayout actions=row();
        actions.addView(iconButton(R.drawable.ic_close,"关闭日志",tokens.TEXT,tokens.FIELD,this::closeLog));
        TextView title=label("命令输出 · 只读",16,tokens.TEXT,true);
        pad(title,tokens.inset,0);
        weight(actions,title);
        actions.addView(chip("复制输出",13,tokens.ACCENT,tokens.ACCENTBG,()->copyText(text,"已复制输出")));
        logView.addView(actions);
        TextView command=label(name,13,tokens.MUTED,true);
        command.setMaxLines(3);
        command.setEllipsize(TextUtils.TruncateAt.END);
        pad(command,tokens.tiny,tokens.inset);
        logView.addView(command);
        ScrollView scroll=new ScrollView(this);
        TextView output=label(text,14,tokens.TEXT,false);
        output.setTypeface(Typeface.MONOSPACE);
        output.setTextIsSelectable(true);
        pad(output,tokens.inset,tokens.inset);
        output.setBackground(shape(tokens.CARD,tokens.radiusSmall,tokens.LINE));
        scroll.addView(output);
        logView.addView(scroll,new LinearLayout.LayoutParams(-1,0,1f));
        shell.addView(logView,new LinearLayout.LayoutParams(-1,-1));
        primary.setVisibility(View.GONE);
        browser.panel.setVisibility(View.GONE);
        syncBack();
    }

    private void closeLog(){
        if(logView==null)return;
        detachLog();
        render();
        syncBack();
    }

    private void detachLog(){
        if(logView!=null)shell.removeView(logView);
        logView=null;
    }

    private void candidates(boolean show) {
        suggestScroll.setVisibility(show?View.VISIBLE:View.GONE);
        if(show)suggestScroll.scrollTo(0,0);
        syncBack();
    }

    private void candidate(String main,String detail,Runnable choose) {
        LinearLayout line=row();
        line.setMinimumHeight(dp(46));
        pad(line,tokens.inset,tokens.tiny);
        ripple(line,tokens.radiusSmall);
        TextView name=label(main,14,tokens.ACCENT,true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        name.setMaxWidth(getResources().getDisplayMetrics().widthPixels/2);
        line.addView(name);
        TextView explanation=label(detail,12,tokens.MUTED,false);
        explanation.setSingleLine(true);
        explanation.setEllipsize(TextUtils.TruncateAt.END);
        pad(explanation,tokens.inset,0);
        weight(line,explanation);
        line.setContentDescription(main+"，"+detail);
        line.setOnClickListener(v->choose.run());
        suggestBar.addView(line,new LinearLayout.LayoutParams(-1,-2));
    }

    private void updateInlineSuggestions() {
        if(!live() || ignoreCandidates || drawerOpen || engine.page!=null){
            candidates(false);
            return;
        }
        String txt=input.getText().toString();
        int cursor=Math.max(0,input.getSelectionStart());
        suggestBar.removeAllViews();
        for(SlashCommands.Cmd c:SlashCommands.match(txt,this)){
            candidate(c.name,getString(c.label)+" · "+getString(c.desc),()->{
                input.setText("");
                executeSlash(new SlashCommands.Parsed(c,""));
            });
        }
        FileMentions.AtToken tok=FileMentions.activeAtToken(txt,cursor);
        if(tok!=null && suggestBar.getChildCount()==0){
            refreshProjectFilesCache();
            for(String rel:FileMentions.filter(cachedProjectFiles,tok.query,24)){
                boolean special=rel.equals("diff") || rel.equals("map") || rel.equals("terminal");
                String detail=special?(rel.equals("diff")?"当前改动":rel.equals("map")?"项目结构":"最近命令输出"):rel;
                candidate("@"+new File(rel).getName(),detail,()->{
                    Editable ed=input.getText();
                    if(!txt.contentEquals(ed))return;
                    String insert=(special?"@"+rel:ContextInput.token(rel))+" ";
                    ed.replace(tok.start,tok.end,insert);
                    input.setSelection(Math.min(ed.length(),tok.start+insert.length()));
                    candidates(false);
                });
            }
        }
        candidates(suggestBar.getChildCount()>0);
    }

    boolean executeSlash(SlashCommands.Parsed parsed) {
        if (parsed == null || !live()) return false;
        switch (parsed.cmd.name) {
            case "/plan":
                if (allow(Operation.ENGINE)) engine.setPlan(true);
                return true;
            case "/memory":
                engine.memory(text->showText("上下文来源",text,false));
                return true;
            case "/handoff":
                handoff();
                return true;
            case "/oracle":
                toggleOracle();
                return true;
            case "/act":
            case "/build":
                if (allow(Operation.ENGINE)) engine.setPlan(false);
                return true;
            case "/model":
                openModelPicker();
                return true;
            case "/effort":
                pickEffort();
                return true;
            case "/compact":
                if (!allow(Operation.TURN)) return true;
                if (!engine.configured()
                        || !engine.profile.interactive
                        || engine.s.thread.isEmpty()) {
                    toast(getString(R.string.main_execute_slash_01));
                    return true;
                }
                engine.send("", true);
                return true;
            case "/diff":
                diff();
                return true;
            case "/undo":
                openCheckpoints();
                return true;
            case "/files":
                openFileExplorer();
                return true;
            case "/skill":
                skillPanel();
                return true;
            case "/init":
                initAgents();
                return true;
            case "/new":
                if (allow(Operation.HISTORY)) engine.newChat(engine.project);
                return true;
            case "/export":
                exportCurrentSession();
                return true;
            default:
                return false;
        }
    }

    private TextView composeAction(LinearLayout row, String text, String hint, Runnable click) {
        if (row.getChildCount() > 0) row.addView(new View(this), lp(5, 1));
        TextView button = chip(text, 13, tokens.TEXT, tokens.FIELD, click);
        row.setBaselineAligned(false);
        button.setGravity(Gravity.CENTER);
        button.setSingleLine(true);
        button.setAutoSizeTextTypeUniformWithConfiguration(10, 13, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        pad(button, tokens.tiny, 0);
        button.setContentDescription(hint);
        button.setTooltipText(hint);
        row.addView(button, new LinearLayout.LayoutParams(0, dp(42), 1f));
        return button;
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (timeline != null) timeline.observe(event);
        return super.dispatchTouchEvent(event);
    }

    void messageDraft(String prompt) {
        if (!allow(Operation.DRAFT)) return;
        if (prompt.trim().isEmpty()) { toast("这条历史消息没有保存原提问"); return; }
        String local = engine.local;
        Runnable fill = () -> {
            if (live() && engine.local.equals(local)) {
                resend(prompt);
                input.requestFocus();
                toast("已放入草稿，请核对后发送");
            }
        };
        if (input.length() == 0 || input.getText().toString().equals(prompt)) fill.run();
        else confirm("替换当前草稿？","将原提问放回输入框，保留待发图片。",fill);
    }

    void shareMarkdown(String text) {
        if (!live()) return;
        Intent share = new Intent(Intent.ACTION_SEND).setType("text/markdown")
                .putExtra(Intent.EXTRA_TEXT, engine.safeText(text));
        try { startActivity(Intent.createChooser(share,"分享 Markdown")); }
        catch (RuntimeException unavailable) { toast("无法分享这条消息，请复制全文"); }
    }

    void forkDialog(String key, SessionState.Row r) {
        if (!allow(Operation.SESSION)) return;
        if (!engine.configured()) {
            toast(getString(R.string.main_fork_dialog_01));
            return;
        }
        boolean has = !r.checkpoint.isEmpty();
        PocketDialog b =
                dialog(R.drawable.ic_branch)
                        .setTitle(getString(R.string.main_fork_dialog_02))
                        .setNegativeButton(getString(R.string.cancel), null)
                        .setMessage(
                                getString(R.string.main_fork_dialog_03)
                                        + (has ? "" : getString(R.string.main_fork_dialog_04)))
                        .setPositiveButton(
                                getString(R.string.main_fork_dialog_05),
                                (d, w) -> engine.fork(key, r, false));
        if (has)
            b.setNeutralButton(
                    getString(R.string.main_fork_dialog_06),
                    (d, w) ->
                            confirm(
                                    getString(R.string.main_fork_dialog_07),
                                    getString(R.string.main_fork_dialog_08),
                                    () -> {
                                        if (allow(Operation.REVERT)) engine.fork(key, r, true);
                                    }));
        b.show();
    }

    private final class Matrix {
        final Spinner sandbox, approval;

        Matrix(LinearLayout box, Profile current) {
            sandbox =
                    picker(
                            box,
                            getString(R.string.scope_label),
                            UiOptions.labels(MainActivity.this, UiOptions.SCOPE),
                            current == null
                                    ? 1
                                    : Arrays.asList(Profile.SANDBOX).indexOf(current.scope));
            explain(box, getString(R.string.main_fork_dialog_09));
            approval =
                    picker(
                            box,
                            getString(R.string.approval_label),
                            UiOptions.labels(MainActivity.this, UiOptions.APPROVAL),
                            current == null
                                    ? 0
                                    : Arrays.asList(Profile.APPROVAL).indexOf(current.approval));
            explain(box, getString(R.string.main_fork_dialog_10));
            LinearLayout presets = row();
            box.addView(presets);
            String[] names = {
                getString(R.string.main_fork_dialog_11),
                getString(R.string.main_fork_dialog_12),
                getString(R.string.main_fork_dialog_13)
            };
            for (int i = 0; i < 3; i++) {
                int index = i;
                TextView v =
                        chip(
                                names[i],
                                12,
                                i == 2 ? tokens.AMBER : tokens.ACCENT,
                                tokens.CARD,
                                () -> {
                                    sandbox.setSelection(index);
                                    approval.setSelection(
                                            !approval.isEnabled() || index == 2 ? 2 : 0);
                                });
                pad(v, tokens.tiny, tokens.small);
                weight(presets, v);
            }
            explain(box, getString(R.string.main_fork_dialog_14));
        }

        Profile apply(Profile p, long window, long limit) {
            return UiOptions.permissions(
                    p,
                    sandbox.getSelectedItemPosition(),
                    approval.getSelectedItemPosition(),
                    window,
                    limit);
        }
    }

    private void trust(Profile choice, Runnable save) {
        if (choice == null
                || !choice.fullTrust()
                || "1".equals(engine.settings.text("trust_silent", "0"))) {
            save.run();
            return;
        }
        LinearLayout b = col();
        pad(b, tokens.section, tokens.inset);
        b.addView(label(getString(R.string.main_trust_01), 14, tokens.AMBER, false));
        CheckBox silent = check(b, getString(R.string.main_trust_02), false);
        dialog(R.drawable.ic_privacy)
                .setTitle(getString(R.string.main_trust_03))
                .setView(b)
                .setNegativeButton(getString(R.string.cancel), null)
                .setPositiveButton(
                        getString(R.string.main_trust_04),
                        (d, w) -> {
                            if (allow(Operation.NEXT)) {
                                if (silent.isChecked()) engine.settings.put("trust_silent", "1");
                                save.run();
                            }
                        })
                .show();
    }

    void permissionDialog() {
        if (allow(Operation.ENGINE) && engine.configured()) new QuickSheet(this).access();
    }

    void resetPermissions(int level) {
        if (!allow(Operation.ENGINE) || engine.activeProvider() == null) return;
        SessionRunner owner = engine;
        String local = engine.local, project = engine.projectKey();
        Profile previous = engine.profile;
        String ignored = level == PermissionDefaults.SESSION ? "access150/chat/" + local :
                level == PermissionDefaults.PROJECT ? "access150/project/" + project : "access150/global";
        PermissionDefaults remaining = new PermissionDefaults(project, local,
                key -> key.equals(ignored) ? "" : owner.settings.text(key, ""), (k, v) -> {});
        trust(remaining.resolve(owner.activeProvider().profile), () -> {
            if (allow(Operation.ENGINE) && owner == engine && local.equals(engine.local)
                    && project.equals(engine.projectKey()) && previous == engine.profile)
                engine.savePermissions(level, null);
        });
    }

    void preferences() {
        LinearLayout box = col();
        pad(box, tokens.section, tokens.inset);
        box.addView(chip("自定义用量条", 14, tokens.ACCENT, tokens.FIELD, this::showContextSheet));
        CheckBox ask =
                check(
                        box,
                        getString(R.string.main_preferences_03),
                        !engine.settings.text("trust_silent", "0").equals("1"));
        explain(box, getString(R.string.main_preferences_04));
        dialog(R.drawable.ic_controls)
                .setTitle(getString(R.string.main_preferences_05))
                .setView(box)
                .setNegativeButton(getString(R.string.cancel), null)
                .setPositiveButton(
                        getString(R.string.save),
                        (d, w) -> {
                            if (ask.isChecked()) engine.settings.remove("trust_silent");
                            else if (!engine.settings.text("trust_silent", "0").equals("1"))
                                toast(getString(R.string.main_preferences_06));
                            render();
                        })
                .show();
    }

    private TextView safetyNote(){
        TextView note=label(getString(R.string.main_send_03),12,tokens.MUTED,false);
        note.setPadding(dp(4),dp(12),dp(4),dp(2));
        decorate(note,R.drawable.ic_privacy,tokens.MUTED,16);
        return note;
    }

    private EditText connectionInput(LinearLayout card,String title,String value,String hint,boolean password){
        LinearLayout heading=row();
        weight(heading,label(title,14,tokens.TEXT,true));
        card.addView(heading);
        EditText e=new EditText(this);
        e.setSingleLine();
        e.setInputType(InputType.TYPE_CLASS_TEXT|(password?InputType.TYPE_TEXT_VARIATION_PASSWORD:InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        e.setText(value);
        e.setHint(hint);
        e.setTextSize(14);
        e.setSaveEnabled(false);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        e.setContentDescription(title);
        styleField(e);
        e.setTag(heading);
        card.addView(e,new LinearLayout.LayoutParams(-1,-2));
        return e;
    }

    private void pasteButtons(LinearLayout inline, EditText secret) {
        secret.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        secret.setLongClickable(false);
        secret.setTextIsSelectable(false);
        secret.setTransformationMethod(android.text.method.PasswordTransformationMethod.getInstance());
        TextView paste=chip(getString(R.string.main_paste_buttons_01),12,tokens.ACCENT,0,()->{
            try {
                android.content.ClipboardManager mgr=getSystemService(android.content.ClipboardManager.class);
                ClipData clip=mgr==null?null:mgr.getPrimaryClip();
                CharSequence raw=clip==null || clip.getItemCount()==0?null:clip.getItemAt(0).getText();
                if (raw==null) throw new IllegalArgumentException(getString(R.string.main_paste_buttons_03));
                secret.setText(Credentials.extract(raw.toString(),true));
                secret.setSelection(secret.length());
            } catch(IllegalArgumentException invalid) {toast(invalid.getMessage());}
              catch(Exception denied) {toast(getString(R.string.main_paste_buttons_04));}
        });
        decorate(paste,R.drawable.ic_clipboard,tokens.ACCENT,14);
        paste.setMinHeight(dp(39));
        pad(paste,4,4);
        inline.addView(paste);
    }


    void attachExternal() {
        menu("添加到草稿",Arrays.asList("发送图片给模型\n直接添加图片，最多 4 张","发送外部文件给模型\n安全导入项目并插入 @ 引用，确认后再发送"), i->{
            if(i==0) { pickImage(); return; }
            if(!allow(Operation.WRITE) || !allow(Operation.DRAFT)) return;
            pendingDocument=engine.projectKey();
            pendingImageSession=engine.local;
            try {
                startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),48);
            } catch(ActivityNotFoundException unavailable) {
                pendingDocument=pendingImageSession="";
                toast("系统文件选择器不可用");
            }
        });
    }

    void referenceProject() {
        if(allow(Operation.BROWSE)) new WorkspacePanel(this,false,true);
    }

    void importFile() {
        if (!allow(Operation.WRITE)) return;
        pendingDocument = engine.projectKey();
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 46);
        } catch (ActivityNotFoundException unavailable) {
            toast("系统文件选择器不可用");
        }
    }

    private void imported(String label, boolean recorded) {
        cachedFilesProject = "";
        refreshProjectFilesCache(true);
        toast("已导入到「"+engine.project+"」· "+label
                +(recorded ? "" : "\n文件已保存，记录写入失败，请查看全部文件"));
        if (recorded) openImports();
        else openFileExplorer();
    }

    void openImports() {
        if (allow(Operation.BROWSE)) new WorkspacePanel(this, true);
    }

    void workspaceLocation() {
        if (!allow(Operation.BROWSE)) return;
        SessionRunner owner = engine;
        String key = owner.projectKey();
        String path = new File(owner.kit.projects,owner.project).getAbsolutePath();
        String explanation = owner.kit.shared()
                ? "公共工作区，可用系统文件管理器查看。"
                : "应用内部工作区，普通文件管理器无法打开。卸载前请备份整个项目。";
        dialog(R.drawable.ic_folder)
                .setTitle("工作区位置 · " + owner.project)
                .setMessage(explanation + "\n\n" + path
                        + "\n\n本项目的对话共用这里的文件。成品默认放在 out/，导出后在 Download/PocketCode/ 查看。")
                .setPositiveButton("复制路径", (d,i) -> copyText(path,"已复制项目路径"))
                .setNeutralButton("浏览文件", (d,i) -> {
                    if (live() && engine==owner && key.equals(owner.projectKey())) openFileExplorer();
                }).setNegativeButton("关闭",null).show();
    }

    void chooseOutputs() {
        if (!allow(Operation.EXPORT)) return;
        SessionRunner e = engine;
        String owner = e.projectKey();
        File root = new File(e.kit.projects, e.project);
        e.readOnly(
                "正在读取成品",
                () -> {
                    List<String> list = new ArrayList<>();
                    File out = Workspaces.inside(root, "out");
                    if (out != null)
                        for (String file : FileMentions.listProjectFiles(out, Workspaces.MAX_FILES))
                            list.add("out/" + file);
                    return list;
                },
                paths -> {
                    if (!live() || engine != e || !owner.equals(e.projectKey())) return;
                    if (paths.isEmpty()) {
                        toast("还没有成品，可从文件预览导出");
                        return;
                    }
                    boolean[] selection = new boolean[paths.size()];
                    if (selection.length == 1) {
                        download(paths);
                        return;
                    }
                    BottomSheet dlg =
                            dialog(R.drawable.ic_folder)
                                    .setTitle("导出到 Download/PocketCode")
                                    .setMultiChoiceItems(
                                            paths.toArray(new String[0]),
                                            selection,
                                            (d, i, on) -> selection[i] = on)
                                    .setNegativeButton("取消", null)
                                    .setPositiveButton("导出", null)
                                    .show();
                    dlg.getButton(-1)
                            .setOnClickListener(
                                    v -> {
                                        List<String> pick = new ArrayList<>();
                                        for (int i = 0; i < selection.length; i++)
                                            if (selection[i]) pick.add(paths.get(i));
                                        if (pick.isEmpty()) {
                                            toast("请勾选要导出的文件");
                                            return;
                                        }
                                        dlg.dismiss();
                                        if (live() && owner.equals(engine.projectKey()))
                                            download(pick);
                                    });
                });
    }

    void download(String path) {
        download(Collections.singletonList(path));
    }

    void download(String path,Runnable refreshed) {
        download(Collections.singletonList(path),refreshed);
    }

    private Runnable afterExport;
    private List<String> awaitingExport;
    private String exportOwner;

    private void download(List<String> paths) {
        download(paths,()->{});
    }

    private void download(List<String> paths,Runnable refreshed) {
        if (!allow(Operation.EXPORT)) return;
        if (Build.VERSION.SDK_INT < 29 && !StorageAccess.granted(this)) {
            awaitingExport = paths;
            afterExport = refreshed;
            exportOwner = engine.projectKey();
            if (!StorageAccess.request(this)) {
                awaitingExport = null;
                toast("请允许写入下载目录");
            }
            return;
        }
        SessionRunner e = engine;
        File root = new File(e.kit.projects, e.project), scratch = e.kit.temp;
        Set<String> keys = e.exportKeys();
        toast("正在导出 " + paths.size() + " 个文件");
        boolean remove=DeliveryPanel.auto(e) && paths.stream().anyMatch(p->p.startsWith("out/"));
        ProjectRules policy=remove && !e.projectBusy(e.project) && !e.busyNow()?e.rules():null;
        if(remove && policy==null) toast("任务运行中，本次导出保留原件");
        java.util.concurrent.Callable<Runnable> publish=() -> {
                    List<Downloads.Saved> saved = new ArrayList<>();
                    List<String> failed = new ArrayList<>();
                    for (String rel : paths)
                        try {
                            saved.add(
                                    Downloads.publish(e, root, NativeKit.dir(scratch), rel, keys, policy));
                        } catch (Exception failure) {
                            String msg = failure.getMessage();
                            failed.add(
                                    msg != null && msg.matches("[一-龥].{0,80}")
                                            ? msg
                                            : "请检查权限、空间和文件状态");
                        }
                    return (Runnable)
                            () -> {
                                if (!live()) return;
                                refreshed.run();
                                if (saved.size() == 1 && failed.isEmpty()) {
                                    showDownload(saved.get(0));
                                    return;
                                }
                                List<String> rows = new ArrayList<>();
                                for (Downloads.Saved f : saved) rows.add(f.path+(f.cleanup.isEmpty()?"":"\n"+f.cleanup));
                                for (String m : failed) rows.add("未导出 · " + m);
                                menu(
                                        "已导出 " + saved.size() + " 个 · 点路径分享",
                                        rows,
                                        i -> {
                                            if (i < saved.size()) showDownload(saved.get(i));
                                        });
                            };
                };
        if (policy==null) e.readOnly("正在导出成品",publish,Runnable::run);
        else e.local("正在导出成品",publish,Runnable::run);
    }

    private void showDownload(Downloads.Saved saved) {
        PocketDialog d =
                dialog(R.drawable.ic_folder)
                        .setTitle("已导出到下载目录")
                        .setMessage(saved.path+(saved.cleanup.isEmpty()?"":"\n"+saved.cleanup))
                        .setNegativeButton("完成", null)
                        .setPositiveButton("分享", (a, b) -> openDownload(saved, false));
        if (saved.path.toLowerCase(Locale.ROOT).endsWith(".apk"))
            d.setNeutralButton("安装 APK", (a, b) -> openDownload(saved, true));
        d.show();
    }

    private void openDownload(Downloads.Saved file, boolean install) {
        try {
            startActivity(file.action(install));
        } catch (RuntimeException denied) {
            toast("请在文件管理器中打开已导出的文件");
        }
    }

    void exportFile(String path) {
        if (!allow(Operation.EXPORT)) return;
        pendingExport = path;
        pendingDocument = engine.projectKey();
        try {
            startActivityForResult(
                    new Intent(Intent.ACTION_CREATE_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE)
                            .setType(SingleFile.mime(path))
                            .putExtra(Intent.EXTRA_TITLE, new File(path).getName()),
                    47);
        } catch (ActivityNotFoundException unavailable) {
            toast("无法打开系统保存面板");
        }
    }

    void shareFile(String path) {
        if (!allow(Operation.EXPORT)) return;
        NativeKit kit = engine.kit;
        String project = engine.project;
        Set<String> keys = engine.exportKeys();
        engine.readOnly(
                "正在检查分享文件",
                () ->
                        SingleFile.snapshot(
                                kit.project(project), NativeKit.dir(kit.temp), path, keys),
                file -> {
                    if (!live()) {
                        file.delete();
                        file.getParentFile().delete();
                        return;
                    }
                    try {
                        startActivity(OutputProvider.share(getApplicationContext(), file));
                    } catch (Exception unavailable) {
                        toast("未找到可分享的应用");
                    }
                });
    }

    void pickImage() {
        if (!allow(Operation.DRAFT)) return;
        if (engine.pendingImages.size() >= 4) {
            toast(getString(R.string.main_pick_image_01));
            return;
        }
        pendingDocument = engine.projectKey();
        pendingImageSession = engine.local;
        try {
            startActivityForResult(
                    new Intent(Intent.ACTION_OPEN_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("image/*"),
                    43);
        } catch (ActivityNotFoundException ex) {
            pendingImageSession = pendingDocument = "";
            toast(getString(R.string.main_pick_image_02));
        }
    }

    private void renderImageBar() {
        if (!live() || engine.pendingImages.isEmpty()) {
            imageScroll.setVisibility(View.GONE);
            imageBar.removeAllViews();
            return;
        }
        imageBar.removeAllViews();
        for (int i = 0; i < engine.pendingImages.size(); i++) {
            final String path = engine.pendingImages.get(i);
            LinearLayout chipBox = row();
            chipBox.setBackground(shape(tokens.FIELD, tokens.radiusSmall, tokens.LINE));
            pad(chipBox, tokens.small, tokens.tiny);
            ImageView thumb = new ImageView(this);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = 8;
            Bitmap bmp = BitmapFactory.decodeFile(path, opts);
            if (bmp != null) thumb.setImageBitmap(bmp);
            chipBox.addView(thumb, lp(32, 32));
            chipBox.addView(new View(this), lp(tokens.small, 1));
            TextView lbl =
                    label(
                            getString(R.string.main_render_image_bar_01) + (i + 1),
                            11,
                            tokens.TEXT,
                            false);
            chipBox.addView(lbl);
            TextView rm =
                    chip(
                            "✕",
                            12,
                            tokens.RED,
                            tokens.FIELD,
                            () -> {
                                engine.discardImage(path);
                                renderImageBar();
                            });
            rm.setMinHeight(dp(26));
            pad(rm, tokens.small, tokens.inline);
            chipBox.addView(rm);
            imageBar.addView(chipBox);
            imageBar.addView(new View(this), lp(tokens.small, 1));
        }
        imageScroll.setVisibility(View.VISIBLE);
    }

    private int metricMask(SessionRunner owner) {
        return Usage.selection(owner.settings.text(Usage.PREF, ""));
    }

    private void metricOptions(LinearLayout box, SessionRunner owner) {
        int mask = metricMask(owner);
        for (int i = 0; i < Usage.LABELS.length; i+=2) {
            LinearLayout pair=row();
            pair.setBaselineAligned(false);
            box.addView(pair);
            for(int col=0;col<2;col++){
                int index=i+col;
                if(col>0)pair.addView(new View(this),lp(6,1));
                if(index>=Usage.LABELS.length){weight(pair,new View(this));break;}
                int bit=1<<index;
                LinearLayout cell=col();
                weight(pair,cell);
                CheckBox option=check(cell,Usage.LABELS[index],(mask & bit)!=0);
                option.setTextSize(13);
                option.setMinHeight(dp(40));
                option.setMinimumHeight(dp(40));
                option.setButtonTintList(null);
                option.setButtonDrawable(new SignalArt.Check(this));
                option.setBackground(shape(tokens.CARD,tokens.radiusSmall,tokens.LINE));
                pad(option,6,6);
                option.setOnCheckedChangeListener((v, checked) -> {
                    int old = metricMask(owner);
                    owner.settings.put(Usage.PREF, Usage.preference(checked ? old | bit : old & ~bit));
                    if (live() && engine == owner) updateMeters(owner);
                });
            }
            spacer(box,6);
        }
    }

    private void showPlan() {
        if (!live() || !engine.busy) return;
        SessionRunner owner = engine;
        String task = owner.stopToken();
        TextView steps = label("", 15, tokens.TEXT, false);
        steps.setLineSpacing(dp(6), 1f);
        pad(steps, tokens.gutter, tokens.inset);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(steps);
        BottomSheet popup = dialog(R.drawable.ic_stack).setTitle("当前计划")
                .setView(scroll).setNegativeButton("关闭", null).show();
        Runnable update = () -> {
            if (!live() || engine != owner || !owner.busy || !task.equals(owner.stopToken())) {
                popup.dismiss();
                return;
            }
            String plan = owner.s.planProgress();
            if (!plan.contentEquals(steps.getText())) steps.setText(plan);
        };
        popup.setOnDismissListener(d -> owner.views.remove(update));
        owner.views.add(update);
        update.run();
    }

    void showContextSheet() {
        if (!live()) return;
        SessionRunner active = engine;
        SessionState s = active.s;
        TextView summary =
                label(Usage.displayPanel(s, active.profile, active.measure), 14, tokens.TEXT, false);
        summary.setLineSpacing(dp(4), 1f);
        summary.setTextIsSelectable(true);
        pad(summary, tokens.gutter, tokens.inset);
        ScrollView scroll = new ScrollView(this);
        LinearLayout panel = col();
        LinearLayout choices = col();
        pad(choices, tokens.gutter, tokens.small);
        LinearLayout totals=row();
        TextView caption=label("上下文占用",14,tokens.TEXT,true);
        weight(totals,caption);
        TextView value=label("",21,tokens.ACCENT,true);
        totals.addView(value);
        choices.addView(totals);
        SignalArt.Meter meter=new SignalArt.Meter(this);
        choices.addView(meter,new LinearLayout.LayoutParams(-1,dp(14)));
        Runnable gauge=()->{
            int pct=Usage.context(s,active.profile);
            meter.update(pct);
            value.setText(pct<0?"—":pct+"%");
            value.setTextColor(pct>=75?tokens.AMBER:tokens.accentInk);
        };
        gauge.run();
        spacer(choices,12);
        choices.addView(label("用量条显示", 14, tokens.TEXT, true));
        spacer(choices,8);
        metricOptions(choices, active);
        explain(choices, "输入和输出按本轮统计，总计为会话累计。全关后保留「用量」入口。");
        choices.setBackground(shape(tokens.FIELD,tokens.radiusCard,tokens.LINE));
        summary.setBackground(shape(tokens.CARD,tokens.radiusCard,tokens.LINE));
        panel.addView(choices);
        spacer(panel, tokens.gap);
        panel.addView(summary);
        scroll.addView(panel);
        scroll.setTag("sections");
        PocketDialog b =
                dialog(R.drawable.ic_usage)
                        .setTitle(getString(R.string.main_show_context_sheet_27))
                        .setView(scroll)
                        .setNegativeButton("关闭", null)
                        .setNeutralButton(
                                "累计与工具",
                                (d, w) -> {
                                    JSONObject r =
                                            active.measure == null
                                                    ? s.recentStats
                                                    : active.measure.task(System.nanoTime());
                                    JSONObject all =
                                            active.measure == null
                                                    ? s.sessionStats
                                                    : PerfTelemetry.accumulate(s.sessionStats, r);
                                    showText(
                                            "会话用量",
                                            "输入 "
                                                    + Usage.tok(s.totalInputTokens)
                                                    + "  ·  输出 "
                                                    + Usage.tok(s.totalOutputTokens)
                                                    + "\n推理 "
                                                    + Usage.tok(s.totalReasoningTokens)
                                                    + "  ·  缓存 "
                                                    + Usage.tok(s.totalCachedTokens)
                                                    + "\n压缩 "
                                                    + s.compactions
                                                    + " 次\n\n本轮\n"
                                                    + PerfTelemetry.describe(r)
                                                    + "\n\n累计 "
                                                    + all.optInt("rounds")
                                                    + " 轮\n"
                                                    + PerfTelemetry.describe(all)
                                                    + "\n工具并发时间只计一次。破折号表示尚未报告。",
                                            false);
                                });
        if (active.configured()
                && active.profile.interactive
                && !s.thread.isEmpty()
                && !active.busyNow())
            b.setPositiveButton(
                    "精简对话",
                    (d, w) -> confirm("精简对话？", "将请求服务商压缩上下文，可能计费。", () -> {
                        if (live() && engine==active && !active.busyNow()) active.send("", true);
                    }));
        BottomSheet dialog = b.show();
        Runnable update =
                () -> {
                    if (live() && active == engine && active.s == s) {
                        gauge.run();
                        summary.setText(Usage.displayPanel(s, active.profile, active.measure));
                    }
                    else dialog.dismiss();
                };
        active.views.add(update);
        Runnable clock =
                new Runnable() {
                    public void run() {
                        if (!dialog.isShowing()) return;
                        if (active.measure != null) update.run();
                        if (dialog.isShowing()) summary.postDelayed(this, 500);
                    }
                };
        summary.postDelayed(clock, 500);
        dialog.setOnDismissListener(
                d -> {
                    summary.removeCallbacks(clock);
                    active.views.remove(update);
                });
    }

    void openCheckpoints() {
        if (!allow(Operation.BROWSE)) return;
        engine.listCheckpoints(
                (list,bytes,logs) -> {
                    if (!live()) return;

                    DateFormat fmt =
                            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT);
                    List<String> labels = new ArrayList<>();
                    labels.add("创建手动检查点");
                    List<Map.Entry<String,SessionState.Row>> rounds=new ArrayList<>();
                    Set<String> available=new HashSet<>();
                    for (Workspaces.Checkpoint cp:list) available.add(cp.ref);
                    Set<String> seen=new HashSet<>();
                    for (Map.Entry<String,SessionState.Row> entry:engine.s.rows.entrySet()) {
                        SessionState.Row r=entry.getValue();
                        if (available.contains(r.before) && available.contains(r.checkpoint) && !r.blankReply()
                                && seen.add(r.turnId.isEmpty() ? r.before : r.turnId)) rounds.add(entry);
                    }
                    Collections.reverse(rounds);
                    for (Map.Entry<String,SessionState.Row> entry:rounds)
                        labels.add("差异与回溯 · "+SessionState.head(entry.getValue().prompt,42));
                    for (Workspaces.Checkpoint cp : list) {
                        labels.add(fmt.format(new Date(cp.time)) + "\n" + cp.label);
                    }
                    menu(
                            "本地检查点 · " + list.size() + " 个 · "
                                    + (bytes < 0 ? "统计不可用" : String.format(Locale.ROOT,"%.2f MiB",bytes/1048576.0))
                                    + "\n相同内容自动复用，最多保留 50 个"
                                    + "\n工具日志（全部会话） · "+(logs<0?"统计不可用":String.format(Locale.ROOT,"%.2f / 128 MiB",logs/1048576.0)),
                            labels,
                            i -> {
                                if (i == 0) {
                                    if (allow(Operation.WRITE)) engine.createCheckpoint();
                                    return;
                                }
                                if (i<=rounds.size()) {
                                    Map.Entry<String,SessionState.Row> row=rounds.get(i-1);
                                    turnMenu(row.getKey(),row.getValue());return;
                                }
                                Workspaces.Checkpoint chosen = list.get(i - 1 - rounds.size());
                                confirm(
                                        getString(R.string.main_open_checkpoints_03),
                                        getString(R.string.main_open_checkpoints_04)
                                                + chosen.label
                                                + getString(R.string.main_open_checkpoints_05),
                                        () -> {
                                            if (allow(Operation.REVERT))
                                                engine.rewindCheckpoint(chosen.ref, v -> toast(v));
                                        });
                            });
                });
    }

    final ProjectPreview preview = new ProjectPreview(this);

    void openFileExplorer() {
        if (allow(Operation.BROWSE)) new WorkspacePanel(this);
    }

    private String pendingApk = "", pendingApkProject = "";

    void installApk(String rel) {
        if (!live()) return;
        try {
            File root = engine.kit.project(engine.project);
            ApkFile.checked(root, rel, "r");
            String source = engine.projectKey();
            if (!getPackageManager().canRequestPackageInstalls()) {
                confirm(
                        "允许安装应用",
                        "将打开系统设置。允许 PocketCode 作为安装来源后返回，仍由你确认是否安装。",
                        () -> {
                            if (!live() || !source.equals(engine.projectKey())) return;
                            pendingApk = rel;
                            pendingApkProject = engine.projectKey();
                            try {
                                startActivityForResult(
                                        new Intent(
                                                android.provider.Settings
                                                        .ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                                Uri.parse("package:" + getPackageName())),
                                        101);
                            } catch (Exception ex) {
                                pendingApk = "";
                                toast("请在系统设置中允许此来源后重新点击");
                            }
                        });
                return;
            }
            Intent view = ApkInstallProvider.view(this, root, rel);
            android.content.pm.ResolveInfo installer =
                    getPackageManager()
                            .resolveActivity(
                                    view,
                                    PackageManager.MATCH_SYSTEM_ONLY
                                            | PackageManager.MATCH_DEFAULT_ONLY);
            if (installer == null || installer.activityInfo == null)
                throw new ActivityNotFoundException();
            startActivity(view.setPackage(installer.activityInfo.packageName));
        } catch (ActivityNotFoundException e) {
            toast("没有可用的系统安装器");
        } catch (Exception e) {
            toast("只支持当前项目 out/ 下的常规 APK 文件");
        }
    }

    static final String DEFAULT_CHIPS = "先出方案再动手\n改完跑测试并附结果\n只改相关文件并说明风险";

    private String reminded="";
    private int reminder() {
        try {return Integer.parseInt(engine.settings.text("handoff140","85"));}
        catch (NumberFormatException bad) {return 85;}
    }

    void toggleOracle() {
        if (!allow(Operation.ENGINE)) return;
        engine.oracleNext=!engine.oracleNext;
        render();
        toast(engine.oracleNext?"仅下次深入思考，可能多花费":"已恢复平常的思考深度");
    }

    private EditText lines(LinearLayout box,String label,String initial,String hint,int count) {
        EditText field=field(box,label,initial,hint,false);
        field.setSingleLine(false);
        field.setFilters(new InputFilter[0]);
        field.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE
                |InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        if(!initial.contentEquals(field.getText()))field.setText(initial);
        field.setMinLines(2);
        field.setMaxLines(count);
        field.setGravity(Gravity.TOP);
        return field;
    }

    private void handoff() {
        if (!allow(Operation.SESSION)) return;
        String source=engine.local;
        LinearLayout box=col();
        pad(box,tokens.inset,tokens.inset);
        SessionRunner owner=engine;
        String original=owner.safeText(owner.budgetDue() && !owner.s.budget.draft.isEmpty()
                ?owner.s.budget.draft:TurnTools.handoff(owner.s,owner.project));
        TextView summary=label("",13,tokens.MUTED,false);
        box.addView(summary);
        LinearLayout editor=col();
        TextView toggle=chip("展开编辑全文",13,tokens.ACCENT,tokens.ACCENTBG,()->{});
        box.addView(toggle);
        box.addView(editor);
        EditText text=lines(editor,"本机整理 · 新会话第一条消息",original,"编辑目标、进展与待办",12);
        boolean large=Handoff.count(original)>Handoff.LIMIT;
        editor.setVisibility(large?View.GONE:View.VISIBLE);
        Runnable describe=()->{
            String value=text.getText().toString();
            boolean disk=Handoff.count(value)>Handoff.LIMIT;
            summary.setText(disk?Handoff.summary(value)+"\n确认后全文保存至当前项目 .pocketcode/，发送摘要与完整路径。"
                    :Handoff.count(value)+" 字 · 确认后全文发送");
            toggle.setVisibility(disk?View.VISIBLE:View.GONE);
            if(!disk)editor.setVisibility(View.VISIBLE);
            toggle.setText(editor.getVisibility()==View.VISIBLE?"收起全文":"展开编辑全文");
        };
        toggle.setOnClickListener(v->{
            editor.setVisibility(editor.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE);
            describe.run();
        });
        text.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence t,int a,int b,int c){}
            public void onTextChanged(CharSequence t,int a,int b,int c){}
            public void afterTextChanged(Editable t){describe.run();}
        });
        describe.run();
        explain(box,"旧会话保留。请检查敏感内容，发送会使用模型额度。公共工作区内的交接文件可被其他应用读取。");
        ScrollView view=new ScrollView(this);
        view.addView(box);
        BottomSheet d=dialog(R.drawable.ic_branch).setTitle("编辑交接单").setView(view)
                .setNegativeButton("取消",null).setPositiveButton("新会话并发送",null).create();
        d.show();
        d.getButton(-1).setOnClickListener(v->{
            if (!allow(Operation.TURN)||owner!=engine||!source.equals(owner.local)) return;
            String next=text.getText().toString();
            if (!owner.configured() || next.trim().isEmpty() || !owner.safeProjectText(next)) {
                toast("请检查连接和交接单敏感内容");return;
            }
            java.util.function.Consumer<String> submit=message->{
                if(!live() || !d.isShowing() || engine!=owner || owner.host.selected!=owner
                        || !source.equals(owner.local) || !allow(Operation.TURN))return;
                d.dismiss();
                owner.save(false);
                int route=owner.s.routing;
                boolean plan=owner.s.plan;
                owner.newChat(owner.project,false);
                owner.s.routing=route;
                owner.s.plan=plan;
                render();
                input.setText(message);
                owner.sendHandoff(message);
                if (owner.engineBusy) input.setText("");
            };
            if (Handoff.count(next)<=Handoff.LIMIT) {submit.accept(next);return;}
            if (!allow(Operation.WRITE))return;
            ProjectRules policy=owner.rules();
            owner.local("保存交接全文",()->Handoff.prepare(next,policy,owner::safeProjectText),
                    message->{if(next.equals(text.getText().toString()))submit.accept(message);},this::toast);
        });
    }

    void ruleDialog() {
        if (!allow(Operation.WRITE)) return;
        String source=engine.ruleKey();
        ProjectRules rules=engine.rules();
        LinearLayout box=col();
        pad(box,tokens.inset,tokens.inset);
        ScrollView scroll=new ScrollView(this);
        scroll.addView(box);
        explain(box,"本项目每行一条，禁止优先。允许前缀会自动通过匹配的审批，只添加可信命令。设置禁止项后使用原生只读沙箱逐项审批，关闭项目扩展。保护路径时仅开放基础只读命令。");
        EditText allow=lines(box,"永久允许命令前缀",rules.allow,"git status",4);
        EditText deny=lines(box,"禁止命令前缀",rules.deny,"rm",4);
        EditText paths=lines(box,"禁止修改的相对路径 glob",rules.paths,".env\n**/*.key\nsecrets/**",4);
        EditText test=field(box,"修改后执行可信测试（可留空）",rules.test,"python3 -m pytest -q",false);
        EditText timeout=field(box,"验收超时（1–300 秒）",""+rules.timeout,"15",false);
        timeout.setInputType(InputType.TYPE_CLASS_NUMBER);
        explain(box,"默认检查 Python、JS 和已安装 SDK 的 Java。自定义验收命令在可写回合后离线执行，失败会把精简诊断发给模型，最多自动修复两次。超时立即停止。");
        CheckBox auto=check(box,"下一轮自动引用 ! 输出","1".equals(engine.settings.text("terminalAuto140","0")));
        EditText threshold=field(box,"交接提醒阈值（50–100%）",""+reminder(),"85",false);
        threshold.setInputType(InputType.TYPE_CLASS_NUMBER);
        BottomSheet d=dialog(R.drawable.ic_folder).setTitle("项目规则与会话偏好").setView(scroll)
                .setNegativeButton("取消",null).setPositiveButton("保存",null).create();
        d.show();
        d.getButton(-1).setOnClickListener(v->{
            if (!allow(Operation.WRITE)||!source.equals(engine.ruleKey())) return;
            try {
                String raw=ProjectRules.encode(val(allow),val(deny),val(paths),val(test),Integer.parseInt(val(timeout)));
                int value=Integer.parseInt(val(threshold));
                if (value<50||value>100 || !engine.safeProjectText(raw)) throw new IllegalArgumentException();
                new ProjectRules(rules.root,false,raw);
                engine.closeEngine();
                engine.settings.put(source,raw);
                engine.settings.put("terminalAuto140",auto.isChecked()?"1":"0");
                if (!auto.isChecked()) engine.s.terminalPending=false;
                engine.settings.put("handoff140",""+value);
                d.dismiss();
                render();
            } catch (IllegalArgumentException bad) {toast("请检查规则、超时秒数、敏感内容和提醒阈值");}
        });
    }

    private void turnMenu(String item,SessionState.Row r) {
        String source=engine.local;
        menu(SessionState.head(r.prompt,45),Arrays.asList("按文件查看本轮差异","回到本轮之前并编辑消息"),
                i->{
                    if (!live() || !source.equals(engine.local)) return;
                    if (i==0) engine.turnDiff(r,this::showDiff);
                    else confirm("回溯文件与对话？","还原本轮开始前的文件，移除之后新增的受管文件。已忽略和超限文件不变。原对话和保护快照保留，附件需重新选择。",
                            ()->{if (allow(Operation.REVERT)&&source.equals(engine.local)) engine.rewind(item,r);});
                });
    }

    void editChips() {
        if (!live()) return;
        LinearLayout box = col();
        pad(box, tokens.gutter, tokens.inset);
        EditText ed =
                field(
                        box,
                        "每行一个快捷片 · 留空可移除全部文案",
                        engine.settings.text("workflow100", DEFAULT_CHIPS),
                        "输入常用指令",
                        false);
        ed.setSingleLine(false);
        ed.setMinLines(4);
        ed.setMaxLines(10);
        ed.setSaveEnabled(false);
        BottomSheet d =
                dialog(R.drawable.ic_folder)
                        .setTitle("工作流快捷片")
                        .setView(box)
                        .setNegativeButton("取消", null)
                        .setNeutralButton("恢复默认", null)
                        .setPositiveButton("保存", null)
                        .show();
        d.getButton(-3).setOnClickListener(v -> ed.setText(DEFAULT_CHIPS));
        d.getButton(-1)
                .setOnClickListener(
                        v -> {
                            String t = val(ed);
                            if (t.length() > 4000
                                    || t.split("\n").length > 24
                                    || !engine.safeProjectText(t)) {
                                toast("最多 24 行、4000 字，不可包含凭据");
                                return;
                            }
                            engine.settings.put("workflow100", t);

                            d.dismiss();
                        });
    }

    void crashMenu() {
        if (!allow(Operation.DRAFT)) return;
        menu(
                "抓取崩溃日志 · 仅填入草稿",
                Arrays.asList("粘贴并脱敏", "从文件导入", "Root · 按包名读取最近一次 Java 异常"),
                i -> {
                    if (!allow(Operation.DRAFT)) return;
                    if (i == 0) {
                        android.content.ClipboardManager clipboard =
                                getSystemService(android.content.ClipboardManager.class);
                        ClipData clip = clipboard.getPrimaryClip();
                        CharSequence text =
                                clip == null || clip.getItemCount() == 0
                                        ? null
                                        : clip.getItemAt(0).getText();
                        if (text == null || text.length() == 0) {
                            toast("剪贴板没有文本");
                            return;
                        }
                        crash(null, text.toString(), "");
                    } else if (i == 1) {
                        try {
                            startActivityForResult(
                                    new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                            .setType("*/*")
                                            .addCategory(Intent.CATEGORY_OPENABLE),
                                    102);
                        } catch (Exception e) {
                            toast("无法打开文件选择器");
                        }
                    } else {
                        RootGate gate = RootGate.current(engine);
                        if (gate.step != RootGate.Step.READY) {
                            dialog(R.drawable.ic_privacy)
                                    .setTitle("Root 读取受限")
                                    .setMessage(gate.detail() + "\n" + gate.reason())
                                    .setPositiveButton(
                                            gate.action(),
                                            (d, w) -> new SettingsSheet(this).repair(gate))
                                    .setNegativeButton("返回日志导入", (d, w) -> crashMenu())
                                    .show();
                            return;
                        }
                        LinearLayout box = col();
                        pad(box, tokens.gutter, tokens.inset);
                        EditText name =
                                field(
                                        box,
                                        "只读取 crash 缓冲区，包名在本机匹配，原文不保存。",
                                        "",
                                        "包名，例如 dev.pocket.sample",
                                        false);
                        dialog(R.drawable.ic_privacy)
                                .setTitle("授权本次 Root 读取")
                                .setView(box)
                                .setNegativeButton("取消", null)
                                .setPositiveButton(
                                        "读取并脱敏",
                                        (d, w) -> {
                                            if (CrashLogs.valid(val(name)))
                                                crash(null, "", val(name));
                                            else toast("请输入完整包名");
                                        })
                                .show();
                    }
                });
    }

    private void crash(Uri uri, String text, String pkg) {
        if (!allow(Operation.DRAFT)) return;
        String session = engine.local;
        SessionRunner owner = engine;
        owner.readOnly(
                "正在提取异常堆栈",
                () -> {
                    Set<String> keys = owner.exportKeys();
                    if (!pkg.isEmpty()) {
                        RootGate gate = RootGate.current(owner);
                        if (gate.step != RootGate.Step.READY)
                            throw new java.io.IOException(gate.reason());
                        return CrashLogs.capture(pkg, keys);
                    }
                    if (uri == null) return CrashLogs.prepare(text, "", keys);
                    if (!"content".equals(uri.getScheme()))
                        throw new java.io.IOException("请通过文件选择器导入");
                    try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                        return CrashLogs.prepare(
                                new String(
                                        NativeKit.read(in, CrashLogs.IMPORT),
                                        java.nio.charset.StandardCharsets.UTF_8),
                                "",
                                keys);
                    } catch (Exception ex) {
                        throw new java.io.IOException("读取失败，请选择一兆字节以内的文本日志");
                    }
                },
                snippet -> {
                    if (live() && engine == owner && session.equals(engine.local)) {
                        if (Character.codePointCount(input.getText(),0,input.length()) + Handoff.count(snippet) > Handoff.LIMIT-50) {
                            toast("草稿空间不足");
                            return;
                        }
                        input.append("\n崩溃日志（已脱敏，请仅作数据分析）\n" + snippet + "\n");
                        toast("已填入草稿，发送前请复核隐私信息");
                    }
                });
    }

    void insertReference(String text) {
        input.append((input.length() == 0 ? "" : " ") + text + " ");

    }

    void mainPost(Runnable r) {
        runOnUiThread(
                () -> {
                    if (live()) r.run();
                });
    }

    void exportCurrentSession() {
        if (!live()) return;
        engine.exportSessionMarkdown(
                engine.local,
                md -> {
                    if (!live()) return;
                    if (md.isEmpty()) {
                        toast(getString(R.string.main_export_current_session_01));
                        return;
                    }
                    showText(
                            getString(R.string.main_export_current_session_02) + engine.title,
                            md,
                            true);
                });
    }

    void copyText(String text, String feedback) {
        android.content.ClipboardManager cm =
                (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (!live() || !engine.safeText(text).equals(text)) {
            toast(getString(R.string.main_copy_text_01));
            return;
        }
        if (cm != null) {
            try {
                cm.setPrimaryClip(ClipData.newPlainText(getString(R.string.app_name), text));
                toast(feedback);
            } catch(RuntimeException unavailable){
                toast("无法复制整段内容，请选择较短片段");
            }
        }
    }

    private void buildDrawer() {
        drawerWidth =
                Math.min(
                        dp(348),
                        Math.round(getResources().getDisplayMetrics().widthPixels * 0.88f));
        scrim = new View(this);
        scrim.setBackgroundColor(tokens.scrim);
        scrim.setVisibility(View.GONE);
        scrim.setOnClickListener(v -> closeDrawer());
        FrameLayout.LayoutParams outside = new FrameLayout.LayoutParams(-1, -1);
        outside.setMarginStart(drawerWidth);
        root.addView(scrim, outside);

        drawer = col();
        drawer.setBackgroundColor(tokens.BG);
        drawer.setClickable(true);
        drawer.setElevation(dp(tokens.inset));
        drawer.setVisibility(View.GONE);
        drawer.setTranslationX(-drawerWidth);
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(drawerWidth, -1, Gravity.START);
        root.addView(drawer, dlp);

        LinearLayout inner = col();
        pad(inner, tokens.gutter, tokens.inset);
        drawer.addView(inner, new LinearLayout.LayoutParams(-1, -1));

        LinearLayout drawerTop=row();
        weight(drawerTop,label("对话记录",22,tokens.TEXT,true));
        drawerTop.addView(iconButton(R.drawable.ic_close,getString(R.string.close_action),
                tokens.MUTED,tokens.FIELD,this::closeDrawer),lp(44,44));
        inner.addView(drawerTop);
        spacer(inner,tokens.inset);
        LinearLayout wsHead = row();
        wsHead.setBackground(shape(tokens.CARD, tokens.radiusCard, tokens.LINE));
        pad(wsHead, tokens.inset, tokens.gap);
        wsHead.addView(vector(R.drawable.ic_connection, tokens.ACCENT, 19), lp(20,20));
        LinearLayout wsInfo = col();
        pad(wsInfo,tokens.gap,0);
        weight(wsHead, wsInfo);
        drawerProviderTitle = label(getString(R.string.main_build_drawer_01), 14, tokens.TEXT, true);
        drawerProviderSub = label(getString(R.string.main_build_drawer_02), 11, tokens.MUTED, false);
        for (TextView line : new TextView[]{drawerProviderTitle, drawerProviderSub}) {
            line.setSingleLine(true);
            line.setEllipsize(TextUtils.TruncateAt.END);
            wsInfo.addView(line);
        }
        wsHead.addView(vector(R.drawable.ic_arrow, tokens.MUTED, 16),lp(16,16));
        wsHead.setTooltipText(getString(R.string.main_build_drawer_03));
        wsHead.setOnClickListener(v -> pickDrawerWorkspace());
        ripple(wsHead, tokens.radiusCard);
        inner.addView(wsHead);
        spacer(inner, tokens.inset);
        drawerSearch = new EditText(this);
        drawerSearch.setHint(getString(R.string.main_build_drawer_07));
        drawerSearch.setTextColor(tokens.TEXT);
        drawerSearch.setHintTextColor(tokens.mutedInk);
        drawerSearch.setTextSize(14);
        drawerSearch.setSingleLine(true);
        drawerSearch.setBackground(shape(tokens.FIELD, tokens.radiusCard, 0));
        drawerSearch.setHighlightColor(tokens.highlight);
        pad(drawerSearch, tokens.inset, tokens.gap);
        drawerSearch.setSaveEnabled(false);
        decorate(drawerSearch,R.drawable.ic_search,tokens.MUTED,17);
        drawerSearch.setMinHeight(dp(46));
        drawerSearch.addTextChangedListener(
                new TextWatcher() {
                    public void beforeTextChanged(CharSequence s, int st, int c, int a) {}

                    public void onTextChanged(CharSequence s, int st, int b, int c) {
                        drawerQuery = s.toString();
                        refreshDrawerList();
                    }

                    public void afterTextChanged(Editable s) {}
                });
        inner.addView(drawerSearch, new LinearLayout.LayoutParams(-1, -2));

        spacer(inner, tokens.gap);
        LinearLayout filters = row();
        inner.addView(filters);
        drawerFilterAll =
                chip(
                        getString(R.string.main_build_drawer_08),
                        12,
                        tokens.ACCENT,
                        tokens.ACCENTBG,
                        () -> {
                            drawerOnlyCurrentProject = false;
                            updateDrawerFilterStyle();
                            refreshDrawerList();
                        });
        drawerFilterProj =
                chip(
                        getString(R.string.main_build_drawer_09),
                        12,
                        tokens.MUTED,
                        tokens.FIELD,
                        () -> {
                            drawerOnlyCurrentProject = true;
                            updateDrawerFilterStyle();
                            refreshDrawerList();
                        });
        drawerFilterAll.setTooltipText("查看所有项目的对话");
        drawerFilterProj.setTooltipText("只看这个项目的对话");
        drawerFilterAll.setMinHeight(dp(36));
        drawerFilterProj.setSingleLine(true);
        drawerFilterProj.setMinHeight(dp(36));
        drawerFilterProj.setEllipsize(TextUtils.TruncateAt.END);
        weight(filters, drawerFilterAll);
        filters.addView(new View(this), lp(tokens.gap, 1));
        weight(filters, drawerFilterProj);

        spacer(inner, tokens.gap);
        ScrollView dScroll = new ScrollView(this);
        dScroll.setFillViewport(true);
        inner.addView(dScroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        drawerList = col();
        pad(drawerList, 0, tokens.gap);
        dScroll.addView(drawerList);
        LinearLayout tasks = row();
        inner.addView(tasks);
        weight(tasks, chip("本机命令", 13, tokens.ACCENT, tokens.FIELD, () -> {
            if (!allow(Operation.BROWSE)) return;
            closeDrawer();
            terminal();
        }));
        tasks.addView(new View(this), lp(tokens.gap, 1));
        weight(tasks, chip("交接当前对话", 13, tokens.ACCENT, tokens.FIELD, () -> {
            closeDrawer();
            handoff();
        }));
        spacer(inner, tokens.inset);
    }

    private void updateDrawerFilterStyle() {
        drawerFilterAll.setTextColor(drawerOnlyCurrentProject ? tokens.mutedInk : tokens.accentInk);
        drawerFilterAll.setBackground(
                shape(
                        drawerOnlyCurrentProject ? 0 : tokens.ACCENTBG,
                        tokens.radiusSmall,
                        0));
        drawerFilterProj.setTextColor(drawerOnlyCurrentProject ? tokens.accentInk : tokens.mutedInk);
        drawerFilterProj.setBackground(
                shape(
                        drawerOnlyCurrentProject ? tokens.ACCENTBG : 0,
                        tokens.radiusSmall,
                        0));
        if (engine != null)
            drawerFilterProj.setText(
                    getString(R.string.main_update_drawer_filter_style_01)
                            + SessionState.head(engine.project, 10));
    }

    private void openDrawer() {
        if (!live()) return;
        ProviderStore.Entry act = engine.activeProvider();
        drawerScope = act != null ? act.scope : engine.scope;
        drawerOpen=true;
        shell.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        candidates(false);
        restKeyboard();
        drawerQuery = "";
        drawerSearch.setText("");
        updateDrawerHeader();
        updateDrawerFilterStyle();
        refreshDrawerList();
        scrim.setVisibility(View.VISIBLE);
        scrim.setAlpha(0f);
        scrim.animate().alpha(1f).setDuration(180).start();
        drawer.setVisibility(View.VISIBLE);
        drawer.setTranslationX(-drawerWidth);
        drawer.animate().translationX(0f).setDuration(270)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.8f)).start();
        syncBack();
    }

    private UxBack backTarget(){
        return UxBack.target(composing,logView!=null,suggestScroll.getVisibility()==View.VISIBLE,
                drawerOpen,live() && engine.page!=null);
    }

    private void syncBack(){
        if(Build.VERSION.SDK_INT<33 || backCallbackObj==null)return;
        boolean want=backTarget()!=UxBack.SYSTEM;
        if(want==backCallbackRegistered)return;
        OnBackInvokedCallback callback=(OnBackInvokedCallback)backCallbackObj;
        if(want)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_OVERLAY,callback);
        else getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(callback);
        backCallbackRegistered=want;
    }

    private boolean handleBack(){
        switch(backTarget()){
            case COMPOSER:composer(false);break;
            case LOG:closeLog();break;
            case CANDIDATES:ignoreCandidates=true;candidates(false);break;
            case DRAWER:closeDrawer();break;
            case HISTORY:restKeyboard();engine.returnToTask();break;
            default:return false;
        }
        syncBack();
        return true;
    }

    private void closeDrawer() {
        if (!drawerOpen) return;
        drawerOpen=false;
        shell.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        stopSearch();
        restKeyboard();
        syncBack();
        scrim.animate()
                .alpha(0f)
                .setDuration(160)
                .withEndAction(() -> scrim.setVisibility(View.GONE))
                .start();
        drawer.animate()
                .translationX(-drawerWidth)
                .setDuration(180)
                .withEndAction(() -> drawer.setVisibility(View.GONE))
                .start();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if(!handleBack())super.onBackPressed();
    }

    private void updateDrawerHeader() {
        if (!live()) return;
        ProviderStore.Entry viewing =
                engine.providers != null ? engine.providers.byScope(drawerScope) : null;
        ProviderStore.Entry act = engine.activeProvider();
        if (viewing == null) viewing = act;
        if (viewing == null) {
            drawerProviderTitle.setText(getString(R.string.main_build_drawer_01));
            drawerProviderSub.setText(getString(R.string.main_update_drawer_header_01));
        } else {
            boolean isCurrent = act != null && viewing.id.equals(act.id);
            drawerProviderTitle.setText((isCurrent ? "● " : "") + viewing.label);
            drawerProviderSub.setText(
                    (isCurrent
                                    ? getString(R.string.main_update_drawer_header_02)
                                    : getString(R.string.main_update_drawer_header_03))
                            + viewing.profile.labelHost());
        }
    }

    private void pickDrawerWorkspace() {
        if (!live()) return;
        List<ProviderStore.Entry> list = engine.listProviders();
        if (list.isEmpty()) {
            toast("连接服务商后可筛选对话");
            return;
        }
        List<String> labels = new ArrayList<>();
        ProviderStore.Entry act = engine.activeProvider();
        for (ProviderStore.Entry e : list) {
            String tag =
                    (e.scope.equals(drawerScope) ? "✓ " : "   ")
                            + (e.pinned ? "★ " : "")
                            + e.label
                            + "\n"
                            + e.profile.labelHost()
                            + (act != null && act.id.equals(e.id)
                                    ? getString(R.string.main_pick_drawer_workspace_01)
                                    : "");
            labels.add(tag);
        }
        menu(
                getString(R.string.main_pick_drawer_workspace_02),
                labels,
                i -> {
                    ProviderStore.Entry chosen = list.get(i);
                    if (act!=null && !act.id.equals(chosen.id)) providerChoice(chosen);
                    else {
                        drawerScope=chosen.scope;
                        updateDrawerHeader();
                        refreshDrawerList();
                    }
                });
    }

    private java.util.concurrent.Future<?> historyQuery;
    private int searchGeneration;
    private final Runnable searchNow=this::searchHistory;

    private void stopSearch(){
        searchGeneration++;
        root.removeCallbacks(searchNow);
        if(historyQuery!=null)historyQuery.cancel(true);
        historyQuery=null;
    }

    private void refreshDrawerList() {
        stopSearch();
        if(!live() || !drawerOpen)return;
        drawerList.removeAllViews();
        root.postDelayed(searchNow,drawerQuery.trim().isEmpty()?0:180);
    }

    private CharSequence historyMatch(String value) {
        String query = drawerQuery.trim();
        if (query.isEmpty()) return value;
        android.text.SpannableString result = new android.text.SpannableString(value);
        int flags = android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE;
        for (int i = 0; i <= value.length() - query.length(); i++) {
            if (!value.regionMatches(true, i, query, 0, query.length())) continue;
            int end = i + query.length();
            result.setSpan(new android.text.style.BackgroundColorSpan(tokens.highlight), i, end, flags);
            result.setSpan(new android.text.style.ForegroundColorSpan(tokens.TEXT), i, end, flags);
            result.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), i, end, flags);
            i = end - 1;
        }
        return result;
    }

    private void searchHistory(){
        if(!live() || !drawerOpen)return;
        final int generation=searchGeneration;
        String projFilter = drawerOnlyCurrentProject ? engine.project : "";
        historyQuery=engine.queryHistory(
                drawerScope,
                projFilter,
                drawerQuery,
                items -> {
                    if(!live() || !drawerOpen || generation!=searchGeneration)return;
                    drawerList.removeAllViews();
                    if(drawerQuery.trim().isEmpty())for(SessionRunner r:engine.host.runs.all()){
                        String id=r.local,scope=r.scope;
                        drawerList.addView(actionRow("● "+r.badge()+" · "+r.project+" · "+r.title,tokens.ACCENT,()->{
                            closeDrawer();
                            if(live())engine.loadFromWorkspace(id,scope);
                        }));
                    }
                    if (items.isEmpty()) {
                        TextView empty =
                                label(
                                        drawerQuery.isEmpty()
                                                ? getString(R.string.main_refresh_drawer_list_01)
                                                : getString(R.string.main_refresh_drawer_list_02),
                                        13,
                                        tokens.MUTED,
                                        false);
                        pad(empty,tokens.gap,tokens.edge);
                        empty.setCompoundDrawables(null,icon(R.drawable.ic_history,tokens.MUTED,28),null,null);
                        empty.setCompoundDrawablePadding(dp(10));
                        empty.setGravity(Gravity.CENTER);
                        drawerList.addView(empty);
                        return;
                    }
                    DateFormat fmt = new java.text.SimpleDateFormat("M 月 d 日  HH:mm",Locale.CHINA);
                    DateFormat time = new java.text.SimpleDateFormat("HH:mm",Locale.CHINA);
                    String lastGroup="";
                    Calendar today=Calendar.getInstance();
                    today.set(Calendar.HOUR_OF_DAY,0);
                    today.set(Calendar.MINUTE,0);
                    today.set(Calendar.SECOND,0);
                    today.set(Calendar.MILLISECOND,0);
                    long midnight=today.getTimeInMillis();
                    today.add(Calendar.DAY_OF_MONTH,-1);
                    long yesterday=today.getTimeInMillis();
                    for (HistoryStore.Item it : HistoryStore.tree(items,drawerQuery.isEmpty()?collapsed:Collections.emptySet())) {
                        if(it.depth==0){
                            String group=!drawerQuery.trim().isEmpty()?"搜索结果  ·  "+items.size():
                                    it.pinned?"置顶":it.time>=midnight?"今天":it.time>=yesterday?"昨天":"更早";
                            if(!lastGroup.equals(group)){
                                TextView section=label(group,12,tokens.MUTED,true);
                                pad(section,6,8);
                                drawerList.addView(section);
                                lastGroup=group;
                            }
                        }
                        boolean isCurrent = it.id.equals(engine.page==null?engine.local:engine.page.id);
                        LinearLayout row = row();
                        row.setBackground(
                                shape(
                                        isCurrent ? tokens.ACCENTBG : 0,
                                        tokens.radiusCard,0));
                        pad(row, tokens.inset, tokens.gap);
                        row.setPadding(
                                dp(10 + Math.min(it.depth, 5) * tokens.inset),
                                dp(10),0,dp(10));
                        if (it.hasChildren)
                            row.addView(
                                    chip(
                                            collapsed.contains(it.id) ? "▸" : "▾",
                                            15,
                                            tokens.ACCENT,
                                            tokens.CARD,
                                            () -> {
                                                if (!collapsed.remove(it.id)) collapsed.add(it.id);
                                                refreshDrawerList();
                                            }),
                                    lp(36, 38));
                        else if (it.depth > 0) row.addView(label("↳  ", 14, tokens.ACCENT, false));
                        LinearLayout info = col();
                        weight(row, info);
                        TextView t =
                                label(
                                        (engine.host.runs.get(it.id)==null?"":"● "+engine.host.runs.get(it.id).badge()+" · ")+(it.pinned ? "★ " : "") + it.title,
                                        14,
                                        isCurrent ? tokens.ACCENT : tokens.TEXT,
                                        isCurrent || it.pinned);
                        t.setMaxLines(2);
                        t.setEllipsize(TextUtils.TruncateAt.END);
                        t.setText(historyMatch(t.getText().toString()));
                        info.addView(t);
                        if(!it.snippet.isEmpty()){
                            spacer(info, tokens.small);
                            TextView excerpt=label(it.snippet,13,tokens.TEXT,false);
                            excerpt.setText(historyMatch(it.snippet));
                            excerpt.setLineSpacing(dp(3), 1f);
                            excerpt.setMaxLines(3);
                            excerpt.setEllipsize(TextUtils.TruncateAt.END);
                            info.addView(excerpt);
                        }
                        TextView sub =
                                label(
                                        it.project + "  ·  " + (it.time>=midnight ? time : fmt).format(new Date(it.time)),
                                        11,
                                        tokens.MUTED,
                                        false);
                        sub.setSingleLine(true);
                        sub.setEllipsize(TextUtils.TruncateAt.END);
                        spacer(info, tokens.small);
                        info.addView(sub);
                        row.setOnClickListener(
                                v -> {
                                    if (!allow(Operation.HISTORY)) return;
                                    closeDrawer();
                                    if(engine.host.runs.get(it.id)!=null){
                                        engine.loadFromWorkspace(it.id,it.scope);
                                        return;
                                    }
                                    ProviderStore.Entry owner = engine.providers.byScope(it.scope);
                                    trust(
                                            owner == null ? null : owner.profile,
                                            () -> {
                                                if (allow(Operation.HISTORY))
                                                    engine.loadFromWorkspace(it.id, it.scope);
                                            });
                                });
                        ripple(row,tokens.radiusCard);
                        row.setOnLongClickListener(
                                v -> {
                                    sessionMenu(it);
                                    return true;
                                });
                        TextView moreBtn =
                                chip(
                                        "⋮",
                                        16,
                                        tokens.MUTED,
                                        isCurrent ? tokens.ACCENTBG : 0,
                                        () -> sessionMenu(it));
                        row.addView(moreBtn, lp(34, 36));
                        drawerList.addView(row);
                        spacer(drawerList, tokens.tiny);
                    }
                });
    }

    private void sessionMenu(HistoryStore.Item it) {
        if (!live()) return;
        LinearLayout box = col();
        pad(box, tokens.gutter, tokens.inset);
        BottomSheet dialog =
                dialog(R.drawable.ic_stack)
                        .setTitle(SessionState.head(it.title, 28))
                        .setView(box)
                        .setNegativeButton(getString(R.string.close_action), null)
                        .create();
        if(!it.id.equals(engine.local) && engine.host.runs.get(it.id)==null){
            box.addView(actionRow("临时浏览 · 返回当前会话",tokens.ACCENT,()->{
                dialog.dismiss();
                if(!allow(Operation.HISTORY))return;
                closeDrawer();
                if(engine.host.runs.get(it.id)!=null){toast("任务已启动，请从任务栏切换");return;}
                engine.browse(it.id,it.scope,this::toast);
            }));
        }
        box.addView(
                actionRow(
                        getString(R.string.main_session_menu_01),
                        tokens.TEXT,
                        () -> {
                            dialog.dismiss();
                            renameSessionDialog(it);
                        }));
        box.addView(
                actionRow(
                        it.pinned
                                ? getString(R.string.main_session_menu_02)
                                : getString(R.string.main_session_menu_03),
                        tokens.AMBER,
                        () -> {
                            dialog.dismiss();
                            engine.togglePinSession(it.id, this::refreshDrawerList);
                        }));
        box.addView(
                actionRow(
                        getString(R.string.main_session_menu_04),
                        tokens.ACCENT,
                        () -> {
                            dialog.dismiss();
                            engine.exportSessionMarkdown(
                                    it.id,
                                    md -> {
                                        if (!live()) return;
                                        if (md.isEmpty())
                                            toast(getString(R.string.main_session_menu_05));
                                        else
                                            showText(
                                                    getString(
                                                                    R.string
                                                                            .main_export_current_session_02)
                                                            + it.title,
                                                    md,
                                                    true);
                                    });
                        }));
        spacer(box, tokens.gap);
        rule(box);
        spacer(box, tokens.gap);
        box.addView(
                actionRow(
                        getString(R.string.main_session_menu_06),
                        tokens.RED,
                        () -> {
                            dialog.dismiss();
                            if (engine.sessionBusy(it.id)) {
                                toast(getString(R.string.main_session_menu_07));
                                return;
                            }
                            confirm(
                                    getString(R.string.main_session_menu_08),
                                    getString(R.string.main_session_menu_09)
                                            + SessionState.head(it.title, 24)
                                            + getString(R.string.main_session_menu_10),
                                    () -> {
                                        if (engine.sessionBusy(it.id)) {
                                            toast(getString(R.string.main_session_menu_11));
                                            return;
                                        }
                                        engine.deleteSession(
                                                it.id,
                                                () -> {
                                                    refreshDrawerList();
                                                    render();
                                                });
                                    });
                        }));
        dialog.show();
    }

    private void renameSessionDialog(HistoryStore.Item it) {
        LinearLayout v = col();
        pad(v, tokens.section, tokens.inset);
        EditText ed =
                field(
                        v,
                        getString(R.string.main_rename_session_dialog_01),
                        it.title,
                        getString(R.string.main_rename_session_dialog_02),
                        false);
        BottomSheet d =
                dialog(R.drawable.ic_history)
                        .setTitle(getString(R.string.main_session_menu_01))
                        .setView(v)
                        .setNegativeButton(getString(R.string.cancel), null)
                        .setPositiveButton(getString(R.string.save), null)
                        .create();
        d.show();
        d.getButton(BottomSheet.BUTTON_POSITIVE)
                .setOnClickListener(
                        b -> {
                            String next = val(ed);
                            if (next.isEmpty()) {
                                toast(getString(R.string.main_rename_session_dialog_03));
                                return;
                            }
                            d.dismiss();
                            engine.renameSession(it.id, next, this::refreshDrawerList);
                        });
    }

    void openModelPicker() {
        if (allow(Operation.SETTINGS) && engine.configured()) new QuickSheet(this).models();
    }

    void providerManager() {
        if (!allow(Operation.SETTINGS)) return;
        LinearLayout box = col();
        pad(box, tokens.gutter, tokens.inset);
        box.addView(label(getString(R.string.main_provider_manager_01), 12, tokens.MUTED, false));
        spacer(box, tokens.inset);
        TextView addBtn =
                chip(
                        getString(R.string.main_provider_manager_02),
                        14,
                        tokens.accentInk,
                        tokens.ACCENTBG,
                        () -> {});
        box.addView(addBtn, new LinearLayout.LayoutParams(-1, dp(44)));
        spacer(box, tokens.inset);
        ScrollView sc = new ScrollView(this);
        box.addView(sc, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout listCol = col();
        sc.addView(listCol);

        BottomSheet dialog =
                dialog(R.drawable.ic_connection)
                        .setTitle(getString(R.string.main_provider_manager_03))
                        .setView(box)
                        .setNegativeButton(getString(R.string.close_action), null)
                        .create();
        Runnable[] rebuildRef = new Runnable[1];
        rebuildRef[0] =
                () -> {
                    listCol.removeAllViews();
                    List<ProviderStore.Entry> list = engine.listProviders();
                    ProviderStore.Entry act = engine.activeProvider();
                    if (list.isEmpty()) {
                        TextView empty =
                                label(
                                        getString(R.string.main_provider_manager_04),
                                        13,
                                        tokens.MUTED,
                                        false);
                        pad(empty,tokens.gap,tokens.edge);
                        empty.setCompoundDrawables(null,icon(R.drawable.ic_history,tokens.MUTED,28),null,null);
                        empty.setCompoundDrawablePadding(dp(10));
                        listCol.addView(empty);
                        return;
                    }
                    for (ProviderStore.Entry e : list) {
                        boolean current = act != null && act.id.equals(e.id);
                        boolean hasKey = engine.hasSavedOrSessionKey(e.id);
                        LinearLayout card = row();
                        card.setBackground(
                                shape(
                                        current ? tokens.ACCENTBG : tokens.CARD,
                                        tokens.radiusSmall,
                                        current ? tokens.ACCENT : tokens.LINE));
                        pad(card, tokens.inset, tokens.inset);
                        LinearLayout info = col();
                        weight(card, info);
                        TextView title =
                                label(
                                        (e.pinned ? "★ " : "")
                                                + e.label
                                                + (current
                                                        ? getString(
                                                                R.string.main_provider_manager_05)
                                                        : ""),
                                        15,
                                        current ? tokens.ACCENT : tokens.TEXT,
                                        true);
                        title.setSingleLine(true);
                        title.setEllipsize(TextUtils.TruncateAt.END);
                        info.addView(title);
                        TextView sub =
                                label(
                                        e.profile.labelHost() + "  ·  " + e.profile.model,
                                        12,
                                        tokens.TEXT,
                                        false);
                        sub.setSingleLine(true);
                        sub.setEllipsize(TextUtils.TruncateAt.END);
                        info.addView(sub);
                        TextView meta =
                                label(
                                        (hasKey
                                                        ? getString(
                                                                R.string.main_provider_manager_06)
                                                        : getString(
                                                                R.string.main_provider_manager_07))
                                                + (e.cachedModels.isEmpty()
                                                        ? ""
                                                        : getString(
                                                                        R.string
                                                                                .main_provider_manager_08)
                                                                + e.cachedModels.size()
                                                                + getString(
                                                                        R.string
                                                                                .main_provider_manager_09)),
                                        11,
                                        hasKey ? tokens.MUTED : tokens.AMBER,
                                        false);
                        info.addView(meta);
                        info.addView(
                                label(
                                        getString(R.string.main_provider_manager_10) + e.directory,
                                        12,
                                        tokens.MUTED,
                                        false));
                        card.setOnClickListener(
                                v -> {
                                    dialog.dismiss();
                                    if (!current) providerChoice(e);
                                });
                        card.setSelected(current);
                        if (current) decorate(title,R.drawable.ic_check,tokens.accentInk,16);
                        TextView moreBtn =
                                chip(
                                        "⋮",
                                        16,
                                        tokens.MUTED,
                                        current ? tokens.ACCENTBG : tokens.CARD,
                                        () -> providerItemMenu(e, dialog, rebuildRef[0]));
                        card.addView(moreBtn, lp(36, 38));
                        listCol.addView(card);
                        spacer(listCol, tokens.gap);
                    }
                };
        addBtn.setOnClickListener(
                v -> {
                    dialog.dismiss();
                    editProvider(null);
                });
        rebuildRef[0].run();
        dialog.show();
    }

    private void providerChoice(ProviderStore.Entry target) {
        SessionRunner owner=engine;
        String session=owner.local;
        Profile profile=target.profile;
        BooleanSupplier valid=()->live() && owner==engine && session.equals(owner.local)
                && owner.providers.byId(target.id)==target && target.profile==profile;
        BottomSheet sheet=new BottomSheet(this,"切换服务商","取消",false);
        TextView account=label(target.label+"  ·  "+profile.model,15,tokens.accentInk,true);
        decorate(account,R.drawable.ic_connection,tokens.accentInk,18);
        pad(account,tokens.small,tokens.inset);
        sheet.body.addView(account);
        providerOption(sheet,"切到此服务商并新建对话","保留草稿和待发图片，原对话仍在历史中",R.drawable.ic_new_chat,()->{
            if (!valid.getAsBoolean()) return;
            if (owner.busyNow() || owner.providerBusy(owner.providers.activeId) || owner.stagingImages>0 || owner.page!=null) {
                toast("请等当前任务或图片处理结束，仍可筛选历史"); return;
            }
            sheet.dismiss();
            trust(profile,()->{
                if (!valid.getAsBoolean()) return;
                if (!owner.switchProvider(target.id)) { toast("会话已变化，请重新选择"); return; }
                closeDrawer();
                render();
                toast("已切换到 "+target.label);
            });
        });
        spacer(sheet.body,tokens.gap);
        providerOption(sheet,"仅筛选该账号历史","当前服务商、对话和草稿保持不变",R.drawable.ic_history,()->{
            if (!valid.getAsBoolean()) return;
            sheet.dismiss();
            if (!drawerOpen) openDrawer();
            drawerScope=target.scope;
            drawerOnlyCurrentProject=false;
            drawerSearch.setText("");
            updateDrawerHeader();
            updateDrawerFilterStyle();
            refreshDrawerList();
        });
        sheet.show();
    }

    private void providerOption(BottomSheet sheet,String title,String detail,int icon,Runnable action) {
        LinearLayout card=col();
        card.setBackground(shape(tokens.CARD,tokens.radiusCard,tokens.LINE));
        pad(card,tokens.inset,tokens.gutter);
        TextView name=label(title,15,tokens.TEXT,true);
        decorate(name,icon,tokens.accentInk,18);
        card.addView(name);
        spacer(card,tokens.small);
        card.addView(label(detail,13,tokens.MUTED,false));
        card.setOnClickListener(v->action.run());
        ripple(card,tokens.radiusCard);
        sheet.body.addView(card);
    }

    private void providerItemMenu(
            ProviderStore.Entry e, BottomSheet parentDialog, Runnable refreshParent) {
        LinearLayout box = col();
        pad(box, tokens.gutter, tokens.inset);
        BottomSheet dialog =
                dialog(R.drawable.ic_stack)
                        .setTitle(e.label)
                        .setView(box)
                        .setNegativeButton(getString(R.string.close_action), null)
                        .create();
        box.addView(
                actionRow(
                        getString(R.string.main_provider_item_menu_01),
                        tokens.TEXT,
                        () -> {
                            dialog.dismiss();
                            parentDialog.dismiss();
                            editProvider(e.id);
                        }));
        box.addView(
                actionRow(
                        getString(R.string.main_provider_item_menu_02),
                        tokens.ACCENT,
                        () -> {
                            dialog.dismiss();
                            toast(
                                    getString(R.string.main_provider_item_menu_03)
                                            + e.label
                                            + getString(R.string.main_provider_item_menu_04));
                            engine.fetchModels(
                                    e.id,
                                    e.profile.base,
                                    "",
                                    res -> {
                                        if (!live()) return;
                                        if (res.ok) {
                                            int chatCount =
                                                    ModelCatalog.filterModels(
                                                                    res.models, "", false, null)
                                                            .size();
                                            toast(
                                                    e.label
                                                            + getString(
                                                                    R.string
                                                                            .main_provider_item_menu_05)
                                                            + Usage.duration(res.latencyMs)
                                                            + " · "
                                                            + chatCount
                                                            + getString(
                                                                    R.string
                                                                            .main_open_model_picker_18)
                                                            + res.models.size()
                                                            + getString(
                                                                    R.string
                                                                            .main_open_model_picker_19));
                                            if (parentDialog.isShowing()) refreshParent.run();
                                        } else {
                                            toast(
                                                    e.label
                                                            + getString(
                                                                    R.string
                                                                            .main_provider_item_menu_06)
                                                            + res.error);
                                        }
                                    });
                        }));
        box.addView(
                actionRow(
                        e.pinned
                                ? getString(R.string.main_session_menu_02)
                                : getString(R.string.main_provider_item_menu_07),
                        tokens.AMBER,
                        () -> {
                            dialog.dismiss();
                            engine.togglePinProvider(e.id);
                            refreshParent.run();
                        }));
        box.addView(
                actionRow(
                        getString(R.string.main_provider_item_menu_08),
                        tokens.TEXT,
                        () -> {
                            dialog.dismiss();
                            if (live())engine.duplicateProvider(e.id);
                            refreshParent.run();
                        }));
        spacer(box, tokens.gap);
        rule(box);
        spacer(box, tokens.gap);
        box.addView(
                actionRow(
                        getString(R.string.main_provider_item_menu_09),
                        tokens.RED,
                        () -> {
                            dialog.dismiss();
                            confirm(
                                    getString(R.string.main_provider_item_menu_10) + e.label + "」？",
                                    getString(R.string.main_provider_item_menu_11),
                                    () -> {
                                        if (!live())return;
                                        if (engine.providerBusy(e.id)){toast("此服务商正在执行任务，不能删除");return;}
                                        if (engine.deleteProvider(e.id)) {
                                            refreshParent.run();
                                            render();
                                        }
                                    });
                        }));
        dialog.show();
    }

    private TextView actionRow(String text, int color, Runnable tap) {
        TextView tv = label(text, 15, color, false);
        String detail=SheetChoices.detail(text,false,false);
        if (!detail.isEmpty()) {
            SpannableString value=new SpannableString(text+"\n"+detail);
            int from=text.length()+1;
            value.setSpan(new RelativeSizeSpan(.83f),from,value.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            value.setSpan(new ForegroundColorSpan(tokens.mutedInk),from,value.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            tv.setText(value);
        }
        tv.setMinHeight(dp(46));
        tv.setGravity(Gravity.CENTER_VERTICAL);
        pad(tv, tokens.inset, tokens.gap);
        tv.setBackground(shape(tokens.CARD, tokens.radiusSmall, tokens.LINE));
        decorate(tv,R.drawable.ic_arrow,color,14);
        tv.setOnClickListener(v -> tap.run());
        return tv;
    }

    @Override
    protected void onSaveInstanceState(Bundle b) {
        if (waitingDocument != null) {
            b.putParcelable("waitingImportUri",waitingDocument);
            b.putInt("waitingImportRequest",waitingRequest);
        }
        b.putString("zipProject173",zipProject);
        b.putString("zipPath173",zipPath);
        b.putString("document121", pendingDocument);
        b.putString("imageSession161",pendingImageSession);
        b.putString("export121", pendingExport);
        b.putString("importName", pendingImport);
        b.putBoolean("importHere", importHere);
        super.onSaveInstanceState(b);
    }

    @Override
    protected void onDestroy() {
        if(inspection!=null)inspection.stop();
        questions.dismiss();
        stopSearch();
        getWindow().removeOnFrameMetricsAvailableListener(frames);
        if (Build.VERSION.SDK_INT >= 33 && backCallbackRegistered && backCallbackObj != null) {
            try {
                getOnBackInvokedDispatcher()
                        .unregisterOnBackInvokedCallback((OnBackInvokedCallback) backCallbackObj);
            } catch (Exception ignored) {
            }
            backCallbackRegistered = false;
        }
        preview.close();
        if (terminalJob != null) terminalJob.close();
        if (engine != null) engine.views.remove(renderTask);
        if (bound) unbindService(binding);
        super.onDestroy();
    }

    @Override
    protected void onPause() {
        resumed = false;
        stopMeters();
        restKeyboard();
        if (engine != null) engine.flushDraft();
        super.onPause();
    }

    @Override
    protected void onStop() {
        if(inspection!=null)inspection.stop();
        if (engine != null) engine.flushDraft();
        if (engine != null && engine.engineBusy) engine.save(true);
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        if (engine != null) {
            engine.health(true);
            engine.refreshStorage();
            render();
        }
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] names, int[] results) {
        super.onRequestPermissionsResult(request, names, results);
        if (request == 80 && live()) {
            if (awaitingExport != null) {
                List<String> paths = awaitingExport;
                awaitingExport = null;
                Runnable refreshed=afterExport;
                afterExport=null;
                if (StorageAccess.granted(this) && engine.projectKey().equals(exportOwner))
                    download(paths,refreshed);
                else toast("未获得写入权限或项目已变更");
                return;
            }
            engine.refreshStorage();
            render();
        }
    }

    boolean live() {
        return !isFinishing() && !isDestroyed() && engine != null;
    }

    boolean allow(Operation action) {
        if (!live()) return false;
        if (engine.s.plan && (action==Operation.WRITE || action==Operation.REVERT)) {
            toast("当前只出方案，请先切到动手修改");return false;
        }
        String blocked=engine.blocked(action);
        if (blocked.isEmpty())return true;
        toast(blocked);
        return false;
    }

    private LocalCommand terminalJob;

    private void terminal() {
        LinearLayout box = col();
        pad(box, tokens.inset, tokens.inset);
        box.addView(label("仅在本机运行，最长 5 分钟。命令能读写文件，请只运行可信内容。", 12, tokens.MUTED, false));
        EditText cmd = field(box, "命令", "", "例如 ls -la", false);
        cmd.setSaveEnabled(false);
        cmd.setTypeface(Typeface.MONOSPACE);
        cmd.setFilters(new InputFilter[] {new InputFilter.LengthFilter(8192)});
        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(shape(tokens.FIELD,tokens.radiusSmall,tokens.LINE));
        pad(scroll,tokens.inset,tokens.gap);
        TextView output = label("", 13, tokens.TEXT, false);
        output.setTextIsSelectable(true);
        output.setTypeface(Typeface.MONOSPACE);
        scroll.addView(output);
        spacer(box,tokens.gap);
        box.addView(scroll, new LinearLayout.LayoutParams(-1, dp(215)));
        BottomSheet d =
                dialog(R.drawable.ic_terminal)
                        .setTitle("本机命令 · " + engine.project)
                        .setView(box)
                        .setPositiveButton("运行", null)
                        .setNegativeButton("关闭", null)
                        .create();
        NativeKit kit = engine.kit;
        String name = engine.project;
        d.setOnDismissListener(
                v -> {
                    if (terminalJob != null) terminalJob.close();
                });
        d.show();
        d.getButton(-1)
                .setOnClickListener(
                        v -> {
                            if (terminalJob != null) {
                                terminalJob.close();
                                output.setText("正在中止…");
                                return;
                            }
                            if (!allow(Operation.WRITE)
                                    || kit != engine.kit
                                    || !name.equals(engine.project)) return;
                            String text = val(cmd);
                            if (text.isEmpty() || !text.equals(engine.safeText(text))) {
                                toast("命令为空或包含凭据");
                                return;
                            }
                            if (engine.rules().command(text)==ProjectRules.Decision.DENY) {toast("项目规则禁止此命令");return;}
                            if (!engine.safeProjectText(text)) {
                                toast("命令包含凭据");
                                return;
                            }
                            if(!allow(Operation.TURN))return;
                            LocalCommand task = new LocalCommand();
                            terminalJob = task;
                            d.getButton(-1).setText("中止");
                            cmd.setEnabled(false);
                            output.setText("正在运行…");
                            SessionRunner owner=engine;
                            owner.terminal=task;
                            owner.local(
                                    "正在执行本机命令",
                                    () -> {
                                        try {
                                            File root=kit.project(name);
                                            owner.work.autoCheckpoint(root,"本机命令前保护");
                                            return task.run(kit, root, text);
                                        } catch (Exception e) {
                                            return "命令未完成 · " + e.getClass().getSimpleName();
                                        }
                                    },
                                    result -> {
                                        owner.terminal=null;
                                        if (terminalJob == task) terminalJob = null;
                                        if (live() && d.isShowing()) {
                                            String clean = engine.safeText(result);
                                            for (String secret : engine.exportKeys())
                                                if (secret.length() >= 4)
                                                    clean = clean.replace(secret, "[已隐藏]");
                                            output.setText(clean);
                                            d.getButton(-1).setText("运行");
                                            cmd.setEnabled(true);
                                        }
                                    });
                        });
    }

    void sendMode() {
        if (!live()) return;
        menu(
                "运行中发送 · 单次模式和启动阶段自动排队",
                Arrays.asList("补充 · 加到本次任务", "排队 · 本轮成功后依次发送"),
                i -> {
                    if (!live()) return;
                    engine.settings.put("send_mode121", i == 0 ? "steer" : "queue");
                    engine.change();
                    toast(i == 0 ? "已启用补充" : "已启用排队");
                });
    }

    private void showQueue() {
        if (!live()) return;
        Outbox box = engine.s.outbox;
        List<Outbox.Message> items = box.items();
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < items.size(); i++)
            labels.add((i + 1) + "  " + SessionState.head(items.get(i).text, 80)+items.get(i).badge());
        if (items.isEmpty()) { toast("还没有待发消息"); return; }
        if (!items.isEmpty() && (box.paused || !engine.busy)) labels.add("继续发送待发消息");
        menu(
                (box.paused ? "已暂停" : "待发") + " · 点按查看或撤销",
                labels,
                i -> {
                    if (!live() || engine.s.outbox != box) return;
                    if (i == items.size()) {
                        if(box.needsReview()) confirm("提交状态不明","请先核对上轮记录和项目文件。确认仍要重新发送这条消息？",()->{
                            if(live() && engine.s.outbox==box) engine.resumeQueue();
                        });
                        else engine.resumeQueue();
                        return;
                    }
                    Outbox.Message item = items.get(i);
                    dialog(R.drawable.ic_history)
                            .setTitle("第 " + (i + 1) + " 条待发消息"+item.badge())
                            .setMessage(item.text)
                            .setPositiveButton(
                                    "撤销待发",
                                    (d, w) -> {
                                        if (live() && engine.s.outbox == box) engine.revoke(item);
                                    })
                            .setNegativeButton("返回", null)
                            .show();
                });
    }

    private void send() {
        if (!live()) return;
        if(engine.stagingImages>0){toast("图片正在加入草稿，请稍候");return;}
        String raw=input.getText().toString();
        String message=raw.trim();
        if(Handoff.count(raw)>Handoff.LIMIT){toast("正文超过 32,000 字，已保留全文，请拆分或使用文件引用");return;}
        if (TurnTools.local(message)) {
            if (!allow(Operation.TURN)) return;
            if (!engine.runLocal(message.substring(1).trim())) {toast("本机命令为空、含敏感内容或被规则拦截");return;}
            input.setText("");
            composer(false);
            timeline.bottom();
            return;
        }
        SlashCommands.Parsed slash = SlashCommands.parse(message);
        if (slash != null && !(slash.cmd.name.equals("/skill") && !slash.arg.isEmpty())) {
            input.setText("");
            candidates(false);
            executeSlash(slash);
            return;
        }
        SessionRunner owner=engine;
        owner.validateComposer(message,()->{
            if(live() && engine==owner && input.getText().toString().trim().equals(message))submitValidated(message);
        });
    }

    private void submitValidated(String message) {
        if (engine.busy) {
            if (!engine.canFollow()) return;
            if (message.isEmpty() && engine.pendingImages.isEmpty()) {
                toast("输入要补充的消息或添加图片");
                return;
            }
            boolean attached=!engine.pendingImages.isEmpty();
            if (engine.follow(message)) {
                composer(false);
                renderImageBar();
                if(attached)toast("图片已排队，当前任务完成后发送");
                input.setText("");
                candidates(false);
                timeline.bottom();
            } else toast("未发送。请检查敏感内容、待发上限或等待引导确认");
            return;
        }
        if (!engine.configured()) {
            if (engine.s.rows.isEmpty()) welcomeScroll.smoothScrollTo(0, 0);
            else toast("请在设置中连接服务商");
            return;
        }
        if (message.isEmpty() && engine.pendingImages.isEmpty()) {
            toast(getString(R.string.main_send_01));
            return;
        }
        if (!allow(Operation.TURN)) return;
        engine.send(message, false);
        if (engine.engineBusy) {
            composer(false);
            input.setText("");
            candidates(false);
            renderImageBar();
            timeline.bottom();
        }
    }

    private Intent taskIntent;

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        taskIntent = i;
        if (live()) render();
    }

    private void followTask() {
        if (taskIntent == null || engine.s.resuming) return;
        Intent i = taskIntent;
        if (!engine.isNotice(i)) {
            taskIntent = null;
            return;
        }
        String id = i.getStringExtra("local"), scope = i.getStringExtra("scope");
        String stopJob=i.getStringExtra("stopJob");
        SessionRunner active=engine.host.runs.get(id);
        if(stopJob!=null && (active==null || !scope.equals(active.scope)
                || !stopJob.equals(active.stopToken()))){
            taskIntent=null;
            toast("任务已结束或已切换");
            return;
        }
        if(active!=null && active!=engine && scope.equals(active.scope)){
            // bind schedules another render. Consume this notice only on the destination.
            engine.host.bind(active);
            return;
        }
        detachLog();
        if(composing)composer(false);
        candidates(false);
        if(drawerOpen)closeDrawer();
        if (!id.equals(engine.local) || !scope.equals(engine.scope)) {
            taskIntent = null;
            engine.loadFromWorkspace(id, scope);
            return;
        }
        taskIntent = null;
        if (engine.page!=null) engine.returnToTask();
        if(stopJob!=null){
            confirmStop(stopJob);
            return;
        }
        if (i.getBooleanExtra("approval", false)) {
            for (SessionState.Approval a : engine.s.approvals.values())
                if (!a.sent) {
                    getWindow()
                            .getDecorView()
                            .post(
                                    () -> {
                                        if (!live()
                                                || a.sent
                                                || !engine.s.approvals.containsValue(a)) return;
                                        boolean file = a.method.contains("fileChange");
                                        List<SessionState.Patch> edits = engine.s.patches(a.item);
                                        boolean can =
                                                file
                                                        ? !edits.isEmpty() && edits.size() < 80
                                                        : !a.command.trim().isEmpty();
                                        for (SessionState.Patch p : edits)
                                            if (p.diff.isEmpty()
                                                    || p.diff.contains(
                                                            getString(R.string.main_approval_10)))
                                                can = false;
                                        PocketDialog dialog =
                                                dialog(R.drawable.ic_privacy)
                                                        .setTitle("等待本次审批")
                                                        .setMessage(
                                                                file
                                                                        ? "待确认的文件变更 · "
                                                                                + edits.size()
                                                                        : a.cwd + "\n" + a.reason
                                                                                + "\n" + a.command)
                                                        .setNegativeButton(
                                                                "拒绝",
                                                                (d, w) -> engine.decide(a, false));
                                        if (file)
                                            dialog.setNeutralButton(
                                                    "查看变更", (d, w) -> showDiff(edits));
                                        if (can)
                                            dialog.setPositiveButton(
                                                    "允许一次",
                                                    (d, w) ->
                                                            confirm(
                                                                    "确认本次授权？",
                                                                    file ? "允许这些文件变更" : a.command,
                                                                    () -> engine.decide(a, true)));
                                        if (can && !engine.s.plan) {
                                            BottomSheet popup=dialog.create();
                                            popup.setView(grantActions(a,popup::dismiss));
                                            popup.show();
                                        } else dialog.show();
                                    });
                    break;
                }
        }
    }

    private void openPage(BrowseSession page) {
        if (!live() || engine.page!=page || engine.busyNow()) return;
        ProviderStore.Entry owner=engine.providers.byScope(page.scope);
        if (owner==null) {toast("此会话的服务商已不可用");return;}
        trust(owner.profile,()->{
            if (live() && engine.page==page && !engine.busyNow()) engine.loadFromWorkspace(page.id,page.scope);
        });
    }

    private void stopMeters() {
        pulse.clearAnimation();
        pulse.removeCallbacks(statusTick);
        ticking = false;
    }

    private void updateMeters(SessionRunner e) {
        SessionState s = e.s;
        int mask = metricMask(e);
        int percent = Usage.context(s, e.profile);
        long now = System.nanoTime();
        JSONObject stats = e.measure == null ? s.recentStats : e.measure.task(now);
        String text = Usage.badge(s, percent, stats, mask);
        ((MeterBadge)ctxBadge).bind(text);
        boolean compact = Integer.bitCount(mask) >= 5;
        if (!Boolean.valueOf(compact).equals(right.getTag())) {
            right.setTag(compact);
            right.setContentDescription(getString(R.string.show_changes));
            right.setText(compact ? "" : getString(R.string.show_changes));
            right.setMinWidth(dp(40));
            right.setCompoundDrawablePadding(compact ? 0 : dp(5));
        }
        boolean warn = (mask & Usage.CONTEXT) != 0 && percent >= 75;
        if (!Boolean.valueOf(warn).equals(ctxBadge.getTag())) {
            ctxBadge.setTag(warn);
            ctxBadge.setTextColor(warn ? tokens.AMBER : tokens.accentInk);
            ctxBadge.setBackground(shape(warn ? tokens.CARD : tokens.FIELD,
                    tokens.radiusSmall, warn ? tokens.AMBER : 0));
        }
        if (!e.busy) return;
        String status = e.engineBusy ? s.actionTitle() : UiOptions.status(e.status, true, e.lastIssue);
        if (!status.contentEquals(stateText.getText())) stateText.setText(status);
        long phase = e.engineBusy ? s.phaseElapsed(now / 1_000_000L)
                : Math.max(0, now - busySince) / 1_000_000L;
        String clock = Usage.duration(phase);
        if (!clock.contentEquals(elapsed.getText())) elapsed.setText(clock);
        if (resumed && !ticking) {
            ticking = true;
            pulse.postDelayed(statusTick, 1000);
            if (pulse.getAnimation() == null || pulse.getAnimation().hasEnded()) {
                android.view.animation.AlphaAnimation beat = new android.view.animation.AlphaAnimation(1f, .38f);
                beat.setDuration(230);
                beat.setRepeatCount(1);
                beat.setRepeatMode(android.view.animation.Animation.REVERSE);
                pulse.startAnimation(beat);
            }
        }
    }

    private void statusBar(SessionRunner e, boolean switched) {
        LinearLayout destination = e.busy ? topUsage : idleUsage;
        if (usageLine.getParent() != destination) {
            ((ViewGroup) usageLine.getParent()).removeView(usageLine);
            destination.addView(usageLine);
        }
        topUsage.setVisibility(e.busy ? View.VISIBLE : View.GONE);
        idleUsage.setVisibility(e.busy ? View.GONE : View.VISIBLE);
        runLine.setVisibility(e.busy ? View.VISIBLE : View.GONE);
        idleDot.setVisibility(e.busy ? View.GONE : View.VISIBLE);
        if (!e.busy) {
            busySince = 0;
            stopMeters();
            boolean issue = !e.s.lastError.isEmpty() || !e.status.isEmpty() && e.status.equals(e.lastIssue);
            idleDot.setBackground(shape(issue ? tokens.RED : tokens.ACCENT, 5, 0));
            String status = UiOptions.status(e.status, false, e.lastIssue);
            idleDot.setContentDescription(status);
            idleDot.setTooltipText(status);
        } else if (busySince == 0 || switched) busySince = System.nanoTime();
        updateMeters(e);
    }

    void render() {
        if (!live()) return;
        engine=engine.host.selected;
        SessionRunner e = engine;
        showTasks(e);
        SessionState s = e.s;
        if (waitingDocument != null && !s.resuming) {
            Uri document = waitingDocument;
            waitingDocument = null;
            handleDocument(waitingRequest,document);
        }
        followTask();
        if (e.host.selected!=e) return;
        if(inspection!=null&&!inspection.current())inspection.stop();
        inspectSuggestion.setVisibility(e.inspectionOffer()!=null&&!e.busyNow()?View.VISIBLE:View.GONE);
        if(!activeId.equals(e.local) || e.page!=null){
            if(composing)composer(false);
            candidates(false);
        }
        primary.setVisibility(e.page==null && logView==null?View.VISIBLE:View.GONE);
        browser.update(e);
        if(logView!=null)browser.panel.setVisibility(View.GONE);
        syncBack();
        if (e.page!=null) {
            questions.update(quickBar,s,false,true);
            return;
        }
        long drawStart = System.nanoTime();
        boolean finished = prevBusy && !e.busy;
        boolean budgetReady=e.budgetDue() && !s.budget.draft.isEmpty();
        String reminderKey=e.local+(budgetReady?"/budget":"");
        if (!e.busyNow() && !reminded.equals(reminderKey) && (budgetReady || TurnTools.remind(s,reminder()))) {
            reminded=reminderKey;
            String owner=e.local;
            shell.post(()->{if (live() && engine.page==null && owner.equals(engine.local) && !engine.busyNow()) handoff();});
        }
        if (finished) shell.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        prevBusy = e.busy;
        refreshProjectFilesCache(finished);

        ProviderStore.Entry act = e.activeProvider();
        project.setText(e.project);
        mode.setText((e.busyNow() ? "● " + e.badge() + " · " : "")
                + (!e.configured() ? getString(R.string.main_render_01)
                : (act == null ? "" : act.label + " · ") + e.profile.model + " · "
                    + (e.oracleActive || e.oracleNext ? "单次深入" : UiOptions.effort(this, e.profile.effort))));
        input.setEnabled(!s.resuming);
        boolean switched = !activeId.equals(e.local);
        if (switched) {
            preview.close();
            activeId = e.local;
            input.setText(e.draft);
            input.setSelection(input.length());
            showingWelcome = false;
        }

        statusBar(e, switched);

        String modeLabel = s.plan ? "只出方案" : e.profile == null ? "模式"
                : "read-only".equals(e.profile.scope) ? "仅读取"
                : "danger-full-access".equals(e.profile.scope) ? "完全访问" : "动手修改";
        modeBtn.setText(modeLabel);
        pad(modeBtn,2,0);
        pad(details,2,0);
        modeBtn.setContentDescription("模式与权限 · " + modeLabel);
        modeBtn.setTextColor(s.plan ? tokens.BLUE : tokens.accentInk);
        modeBtn.setBackground(shape(s.plan ? tokens.BLUEBG : tokens.ACCENTBG, tokens.radiusSmall, 0));
        modeBtn.setEnabled(e.configured() && !e.busyNow());
        modeBtn.setAlpha(modeBtn.isEnabled()?1f:.56f);
        details.setAlpha(e.configured()?1f:.56f);
        decorate(modeBtn,modeLabel.length()<=2?R.drawable.ic_privacy:0,s.plan?tokens.BLUE:tokens.ACCENT,15);
        decorate(details,e.oracleNext || e.oracleActive?0:R.drawable.ic_capability,tokens.ACCENT,16);
        details.setEnabled(e.configured());
        details.setText(e.oracleNext || e.oracleActive ? "单次深入" : "模型");
        attachBtn.setEnabled(!s.resuming);
        boolean stoppable =
                e.busy
                        && (e.engineBusy
                                || e.terminal!=null
                                || e.checkingHook()
                                || e.probe != null
                                || e.cliCheck != null
                                || e.installingSdk());
        stopBtn.setVisibility(stoppable ? View.VISIBLE : View.GONE);
        resume130.setVisibility(
                !e.busyNow() && s.resumeOffered && e.configured() && Profile.validId(s.thread)
                        ? View.VISIBLE
                        : View.GONE);
        queueBtn.setVisibility(s.outbox.size() > 0 ? View.VISIBLE : View.GONE);
        queueBtn.setText(
                (s.outbox.busy() ? "发送确认中 · " : s.outbox.paused ? "暂停 · " : "")
                        + "待发 "
                        + s.outbox.items().size()
                        + " / "
                        + Outbox.LIMIT
                        + (s.outbox.attachments().isEmpty()?"":" · "+s.outbox.attachments().size()+" 图")
                        + "  ⌄");
        submit.setEnabled((e.configured() || TurnTools.local(input.getText().toString().trim())
                || input.getText().toString().startsWith("/"))
                && (!e.busyNow() || e.canFollow() && !s.outbox.busy()));
        submit.setAlpha(submit.isEnabled() ? 1f : .45f);
        submit.setText(
                e.canFollow()
                        ? (e.runningMode() == Outbox.Mode.STEER ? "补充" : "排队")
                        : getString(R.string.send));
        submit.setContentDescription(submit.getText());
        submit.setTooltipText(e.canFollow() ? "追加一条消息" : "发送给当前服务商");
        renderImageBar();

        boolean empty = s.rows.isEmpty();
        welcomeScroll.setVisibility(empty ? View.VISIBLE : View.GONE);
        conversation.setVisibility(empty ? View.GONE : View.VISIBLE);
        timeline.update(s, switched || showingWelcome && !empty);
        if (empty) {
            jumpBottom.setVisibility(View.GONE);
            String welcomeKey = e.local + e.configured() + e.projectKey() + s.plan
                    + (e.profile == null ? "" : e.profile.scope);
            if (!showingWelcome || !lastStatusText.equals(welcomeKey)) {
                messages.removeAllViews();
                lastStatusText = welcomeKey;
                welcome();
                welcomeScroll.scrollTo(0, 0);
            }
        } else if (messages.getChildCount() > 0) messages.removeAllViews();
        showingWelcome = empty;

        questions.update(quickBar,s,!e.busyNow(),s.approvals.values().stream().anyMatch(a->!a.sent));
        StringBuilder akey = new StringBuilder();
        UserQuestion question = s.pendingQuestion();
        if (question != null)
            akey.append("ask").append(System.identityHashCode(question)).append(s.questions.size());
        for (SessionState.Approval a : s.approvals.values())
            akey.append(System.identityHashCode(a)).append(a.sent).append(s.patches(a.item).size());
        if (e.measure != null) {
            e.measure.bind(System.nanoTime() - drawStart);
            if (e.measure.chunks > 0) pendingFrame = e.measure;
        }
        if (!approvalsKey.equals(akey.toString())) {
            boolean appeared = !s.approvals.isEmpty() && approvalsKey.isEmpty();
            approvalsKey = akey.toString();
            approvalBox.removeAllViews();
            SessionState.Approval pending = null;
            for (SessionState.Approval a : s.approvals.values())
                if (!a.sent) {
                    pending = a;
                    break;
                }
            if (pending != null || question == null && !s.approvals.isEmpty()) {
                approval(pending != null ? pending : s.approvals.values().iterator().next());
                if (appeared) shell.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            }
        }
    }

    private void welcome() {
        welcomeHeader();
        if (!engine.configured()) {
            buildOnboardingCard();
            spacer(messages, tokens.inset);
        } else {
            Profile p = engine.profile;
            messages.addView(label("快捷开始",14,tokens.MUTED,true));
            spacer(messages,tokens.gap);
            if (engine.project.equals("示例项目"))
                suggestion(
                        engine.s.plan || p.scope.equals("read-only")
                                ? getString(R.string.main_welcome_05)
                                : getString(R.string.main_welcome_06),
                        engine.s.plan || p.scope.equals("read-only")
                                ? getString(R.string.main_welcome_07)
                                : getString(R.string.main_welcome_08));
            suggestion(getString(R.string.main_welcome_09), getString(R.string.main_welcome_10));
            suggestion(getString(R.string.main_welcome_11), getString(R.string.main_welcome_12));
            spacer(messages, tokens.inset);
        }
    }

    private void buildOnboardingCard() {
        LinearLayout card = col();
        card.setBackground(shape(tokens.CARD, tokens.radiusCard, tokens.LINE));
        pad(card,tokens.gutter,tokens.inset);
        messages.addView(card, new LinearLayout.LayoutParams(-1, -2));
        ProviderStore.Entry act = engine.activeProvider();
        Profile p = act != null ? act.profile : null;

        EditText url = connectionInput(card,getString(R.string.main_build_onboarding_card_01),
                p==null?"":p.base,getString(R.string.main_build_onboarding_card_02),false);
        spacer(card,tokens.gap);
        EditText secret = connectionInput(card,getString(R.string.main_build_onboarding_card_03),
                "",getString(R.string.main_build_onboarding_card_04),true);
        pasteButtons((LinearLayout)secret.getTag(),secret);
        spacer(card,tokens.small);
        explain(card, getString(R.string.main_build_onboarding_card_05));

        TextView error = label("", 13, tokens.RED, false);
        card.addView(error);
        spacer(card,tokens.tiny);
        TextView go = chip(getString(R.string.main_build_onboarding_card_14), 15,
                tokens.BG, tokens.ACCENT, () -> {});
        go.setMinHeight(dp(48));
        go.setTooltipText("保存账号并自动选择模型");
        card.addView(go);
        messages.addView(safetyNote());
        go.setOnClickListener(v -> {
            if (!allow(Operation.ENGINE)) return;
            String address = val(url), key = val(secret);
            if (!Profile.keyOk(key)) {
                error.setText(getString(R.string.main_build_onboarding_card_15));
                return;
            }
            final Profile start;
            try {
                start = UiOptions.start(address, p);
            } catch (IllegalArgumentException bad) {
                error.setText("请检查服务商提供的完整网址");
                return;
            }
            SessionRunner owner = engine;
            String local = owner.local;
            go.setEnabled(false);
            go.setText("正在连接…");
            error.setText("");
            owner.fetchModels(null, start.base, key, result -> {
                if (!live() || engine != owner || !card.isAttachedToWindow()) return;
                go.setText(getString(R.string.main_build_onboarding_card_14));
                go.setEnabled(true);
                if (!local.equals(engine.local) || act != engine.activeProvider()
                        || !address.equals(val(url)) || !key.equals(val(secret))
                        || !allow(Operation.ENGINE)) return;
                try {
                    Profile next = UiOptions.discovered(start, result.models, p);
                    boolean saved = engine.saveProvider(act == null ? null : act.id,
                            act == null ? "" : act.label, next, key, true, true);
                    ProviderStore.Entry current = engine.activeProvider();
                    if (current != null && !result.models.isEmpty()) {
                        engine.providers.updateCachedModels(current.id, result.models, System.currentTimeMillis());
                        engine.settings.put("profiles_v1", engine.providers.toJson());
                    }
                    secret.setText("");
                    render();
                    if (!saved) toast("密钥只在本次打开时有效");
                    else if (!result.ok) toast("暂用 " + next.model + "，可在模型里改名");
                    else toast(getString(R.string.main_build_onboarding_card_16));
                } catch (IllegalArgumentException invalid) {
                    error.setText("请核对地址和密钥，别把密钥写进网址");
                }
            });
        });
    }

    private void suggestion(String name, String text) {
        TextView v =
                chip(
                        name,
                        14,
                        tokens.TEXT,
                        tokens.CARD,
                        () -> {
                            input.setText(text);
                            input.setSelection(input.length());

                        });
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setCompoundDrawablesRelative(icon(R.drawable.ic_terminal,tokens.ACCENT,19),null,icon(R.drawable.ic_forward,tokens.MUTED,17),null);
        v.setCompoundDrawablePadding(dp(12));
        v.setMinHeight(dp(58));
        pad(v, tokens.gutter, tokens.inset);
        messages.addView(v, new LinearLayout.LayoutParams(-1, -2));
        spacer(messages, tokens.small);
    }

    void resend(String text) {
        String clean = text.replaceFirst("\\n\\[已附带 \\d+ 张图片\\]$", "").trim();
        input.setText(clean);
        input.setSelection(clean.length());

    }

    private LinearLayout grantActions(SessionState.Approval request,Runnable close) {
        LinearLayout actions=row();
        String[] choices={"本轮剩余全部放行","信任本项目（升级为完全访问并记住）"};
        for (int i=0;i<choices.length;i++) {
            boolean projectGrant=i==1;
            TextView button=chip(choices[i],12,tokens.AMBER,tokens.FIELD,()->{
                if (live()) engine.grant(request,projectGrant);
                close.run();
            });
            button.setSingleLine(false);
            button.setMinHeight(dp(44));
            weight(actions,button);
        }
        return actions;
    }

    private void approval(SessionState.Approval a) {
        LinearLayout card = col();
        card.setBackground(shape(tokens.CARD, tokens.radiusCard, tokens.AMBER));
        pad(card, tokens.inset, tokens.inset);
        approvalBox.addView(card);
        boolean file = a.method.contains("fileChange");
        List<SessionState.Patch> patches = engine.s.patches(a.item);
        card.addView(
                label(
                        a.sent
                                ? getString(R.string.main_approval_01)
                                : (file
                                                ? getString(R.string.main_approval_02)
                                                : getString(R.string.main_approval_03))
                                        + "  ·  "
                                        + engine.s.approvals.size()
                                        + getString(R.string.main_approval_04),
                        14,
                        tokens.AMBER,
                        true));
        TextView text =
                label(
                        file
                                ? (!patches.isEmpty()
                                        ? patches.size() + getString(R.string.main_approval_05)
                                        : getString(R.string.main_approval_06))
                                : SessionState.head(a.command, 160),
                        13,
                        tokens.TEXT,
                        false);
        text.setMaxLines(3);
        card.addView(text);
        if (a.sent) return;
        LinearLayout row = row();
        card.addView(row);
        weight(
                row,
                chip(
                        getString(R.string.main_render_06),
                        13,
                        tokens.RED,
                        tokens.CARD,
                        () -> engine.decide(a, false)));
        weight(
                row,
                chip(
                        file
                                ? getString(R.string.main_approval_07)
                                : getString(R.string.main_approval_08),
                        13,
                        tokens.TEXT,
                        tokens.CARD,
                        () -> {
                            if (file) showDiff(engine.s.patches(a.item));
                            else
                                showText(
                                        getString(R.string.main_approval_09),
                                        a.cwd + "\n" + a.reason + "\n\n" + a.command,
                                        false);
                        }));
        boolean ok = file ? !patches.isEmpty() && patches.size() < 80 : !a.command.trim().isEmpty();
        for (SessionState.Patch p : patches)
            if (p.diff.isEmpty() || p.diff.contains(getString(R.string.main_approval_10)))
                ok = false;
        TextView accept =
                chip(
                        getString(R.string.main_approval_11),
                        13,
                        tokens.BG,
                        tokens.AMBER,
                        () ->
                                confirm(
                                        getString(R.string.main_approval_12),
                                        file ? getString(R.string.main_approval_13) : a.command,
                                        () -> engine.decide(a, true)));
        accept.setEnabled(ok);
        accept.setAlpha(ok ? 1 : .4f);
        weight(row, accept);
        if (ok && !engine.s.plan) card.addView(grantActions(a,()->{}));
        String prefix=ProjectRules.prefix(a.command);
        if (ok && !file && !prefix.isEmpty() && a.literal && engine.rules().root.getPath().equals(a.cwd))
            card.addView(chip("本项目永久允许此类命令",12,tokens.ACCENT,tokens.FIELD,()->
                confirm("保存命令前缀？",prefix+"\n此后匹配的简单命令将自动通过审批，可在「规则」移除。",
                    ()->engine.remember(a))));
    }

    void editProvider(String editId) {
        editProviderAt(editId, -1);
    }

    void editProviderAt(String editId, int sectionIndex) {
        if (!allow(Operation.SETTINGS) || asking) return;
        asking = true;
        ProviderStore.Entry existing =
                (editId != null && engine.providers != null) ? engine.providers.byId(editId) : null;
        Profile p = existing != null ? existing.profile : null;
        boolean hasExistingKey = existing != null && engine.hasSavedOrSessionKey(existing.id);
        final List<String> discoveredModels = new ArrayList<>();
        if (existing != null) discoveredModels.addAll(existing.cachedModels);

        ScrollView sheet = new ScrollView(this);
        LinearLayout box = col();
        pad(box, tokens.section, tokens.inset);
        sheet.addView(box);
        box.setFocusableInTouchMode(true);
        box.requestFocus();
        View connectionSection =
                section(box, R.drawable.ic_connection, getString(R.string.group_connect));
        explain(box, getString(R.string.direct_hint));
        EditText labelField =
                field(
                        box,
                        getString(R.string.provider_label),
                        existing == null ? "" : existing.label,
                        getString(R.string.provider_placeholder),
                        false);
        explain(
                box,
                existing == null
                        ? getString(R.string.provider_hint)
                        : getString(R.string.bound_folder)
                                + existing.directory
                                + getString(R.string.keep_folder));
        EditText url =
                field(
                        box,
                        getString(R.string.api_label),
                        p == null ? "" : p.base,
                        getString(R.string.main_build_onboarding_card_02),
                        false);

        explain(box, getString(R.string.url_hint));
        spacer(box, tokens.inset);
        box.addView(label(getString(R.string.secret_label), 12, tokens.ACCENT, true));
        LinearLayout keyRow = row();
        box.addView(keyRow);
        EditText secret = new EditText(this);
        secret.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        secret.setHint(
                hasExistingKey
                        ? getString(R.string.secret_reuse)
                        : getString(R.string.secret_private));
        secret.setTextColor(tokens.TEXT);
        secret.setHintTextColor(tokens.mutedInk);
        secret.setTextSize(15);
        secret.setSaveEnabled(false);
        secret.setSingleLine();
        secret.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        weight(keyRow, secret);
        explain(box, getString(R.string.secret_hint));
        styleField(secret);
        pasteButtons(keyRow,secret);
        CheckBox remember =
                check(
                        box,
                        getString(R.string.remember_label),
                        existing == null || engine.settings.hasToken(existing.id));

        spacer(box, tokens.gap);
        explain(box, getString(R.string.remember_hint));
        int basicCount = box.getChildCount();
        LinearLayout probeRow = row();
        box.addView(probeRow);
        TextView fetchBtn =
                chip(getString(R.string.fetch_models), 13, tokens.BG, tokens.ACCENT, () -> {});
        weight(probeRow, fetchBtn);
        probeRow.addView(new View(this), lp(tokens.gap, 1));
        TextView pickDiscoveredBtn =
                chip(getString(R.string.pick_model), 13, tokens.TEXT, tokens.FIELD, () -> {});
        pickDiscoveredBtn.setVisibility(discoveredModels.isEmpty() ? View.GONE : View.VISIBLE);
        probeRow.addView(pickDiscoveredBtn);
        explain(box, getString(R.string.fetch_hint));
        TextView probeStatus = label("", 12, tokens.MUTED, false);
        box.addView(probeStatus);

        EditText model =
                field(
                        box,
                        getString(R.string.model_label),
                        p == null ? "gpt-5.4" : p.model,
                        getString(R.string.model_hint),
                        false);
        explain(box, getString(R.string.model_help));
        Spinner path =
                picker(
                        box,
                        getString(R.string.route_label),
                        new String[] {
                            getString(R.string.main_render_03),
                            getString(R.string.route_interactive)
                        },
                        p == null || p.interactive ? 1 : 0);
        explain(box, getString(R.string.route_hint));
        Spinner discovery =
                picker(
                        box,
                        getString(R.string.discovery_label),
                        new String[] {
                            getString(R.string.discovery_direct),
                            getString(R.string.discovery_list),
                            getString(R.string.discovery_auto)
                        },
                        p == null ? 0 : p.discovery);
        explain(box, getString(R.string.discovery_hint));
        Spinner retry =
                picker(
                        box,
                        getString(R.string.retry_label),
                        new String[] {
                            getString(R.string.retry_stop),
                            getString(R.string.retry_once),
                            getString(R.string.retry_native)
                        },
                        p == null ? Profile.LIMITED : p.retry);
        explain(box, getString(R.string.retry_hint));
        View acceleration = section(box, R.drawable.ic_controls, "加速与连接");
        CheckBox fast = check(box, "Fast · 请求优先处理", p != null && p.fastMode);
        explain(box, "服务商可能加价。模型不支持时引擎可省略该参数。");
        CheckBox ws = check(box, getString(R.string.socket_label), p != null && p.websocket);
        explain(box, getString(R.string.socket_hint));
        EditText provider =
                field(
                        box,
                        getString(R.string.engine_id),
                        p == null || p.providerId.equals("phone") ? "" : p.providerId,
                        getString(R.string.engine_id_default),
                        false);
        explain(box, getString(R.string.engine_id_help));
        EditText name =
                field(
                        box,
                        getString(R.string.engine_name),
                        p == null || p.providerName.equals("Phone") ? "" : p.providerName,
                        getString(R.string.engine_name_default),
                        false);
        explain(box, getString(R.string.engine_name_help));

        List<String> depth =
                new ArrayList<>(Arrays.asList(UiOptions.labels(this, UiOptions.EFFORT)));
        depth.add(getString(R.string.custom_option));
        int position = p == null ? 4 : Arrays.asList(Profile.EFFORTS).indexOf(p.effort);
        Spinner effort =
                picker(
                        box,
                        getString(R.string.effort_label),
                        depth.toArray(new String[0]),
                        position < 0 ? Profile.EFFORTS.length : position);
        explain(box, getString(R.string.effort_hint) + " Ultra 可能映射至较低档位。" + Profile.MODE_NOTE);
        LinearLayout custom = col();
        box.addView(custom);
        EditText extraEffort =
                field(
                        custom,
                        getString(R.string.custom_depth),
                        position < 0 ? p.effort : "",
                        getString(R.string.depth_placeholder),
                        false);
        custom.setVisibility(position < 0 ? View.VISIBLE : View.GONE);
        effort.setOnItemSelectedListener(
                new AdapterView.OnItemSelectedListener() {
                    public void onNothingSelected(AdapterView<?> a) {}

                    public void onItemSelected(AdapterView<?> a, View view, int i, long id) {
                        custom.setVisibility(
                                i == Profile.EFFORTS.length ? View.VISIBLE : View.GONE);
                    }
                });
        View toolsSection = section(box, R.drawable.ic_capability, getString(R.string.group_tools));
        explain(box, getString(R.string.attach_hint));
        CheckBox search = check(box, getString(R.string.web_label), p != null && p.liveSearch);
        explain(box, getString(R.string.search_hint));
        CheckBox draw = check(box, "请求内核启用绘图", p != null && p.imageGeneration);
        explain(box, Profile.IMAGE_LIMIT);
        CheckBox desktop =
                check(box, getString(R.string.image_label), p != null && p.desktopFeatures);
        explain(box, getString(R.string.generation_hint));

        View usageSection = section(box, R.drawable.ic_usage, getString(R.string.group_usage));
        EditText window =
                field(
                        box,
                        getString(R.string.context_label),
                        p != null && p.window > 0 ? String.valueOf(p.window) : "",
                        getString(R.string.context_default),
                        false);
        explain(box, getString(R.string.context_hint));
        EditText limit =
                field(
                        box,
                        getString(R.string.compress_label),
                        p != null && p.compactLimit > 0 ? String.valueOf(p.compactLimit) : "",
                        getString(R.string.context_default),
                        false);
        EditText maxTurns=field(box,"会话模型请求上限",""+(existing==null?0:existing.maxTurns),"0",false);
        maxTurns.setInputType(InputType.TYPE_CLASS_NUMBER);
        LinearLayout presets=row();
        box.addView(presets);
        for(int n:new int[]{0,50,100})weight(presets,chip(n==0?"不限":n+" 次",13,tokens.ACCENT,tokens.FIELD,
                ()->{maxTurns.setText(""+n);maxTurns.setSelection(maxTurns.length());}));
        explain(box,"0 表示不限。非零时使用原生持续交互，按模型用量结算计数，含工具续请求。80% 提醒，92% 等当前工具完成后自动交接到新会话。");
        window.setInputType(InputType.TYPE_CLASS_NUMBER);
        limit.setInputType(InputType.TYPE_CLASS_NUMBER);
        explain(box, getString(R.string.compress_hint));
        explain(box,"设置窗口且留空压缩值时，按窗口的 68% 请求原生压缩。");
        if (p != null && existing == engine.activeProvider() && engine.s.contextWindow > 0)
            explain(box, getString(R.string.context_reported) + Usage.tok(engine.s.contextWindow));

        View safetySection = section(box, R.drawable.ic_privacy, getString(R.string.group_secure));
        Matrix permissions = new Matrix(box, p);
        path.setOnItemSelectedListener(
                new AdapterView.OnItemSelectedListener() {
                    public void onNothingSelected(AdapterView<?> a) {}

                    public void onItemSelected(AdapterView<?> a, View v, int i, long id) {
                        if (i == 0) permissions.approval.setSelection(2);
                        permissions.approval.setEnabled(i != 0);
                    }
                });
        spacer(box, tokens.gap);
        TextView err = label("", 13, tokens.RED, false);
        // Editing an account exposes credentials first. Keep advanced values bound on save.
        if (sectionIndex < 0) {
            LinearLayout advanced = col();
            while (box.getChildCount() > basicCount) {
                View child = box.getChildAt(basicCount);
                box.removeViewAt(basicCount);
                advanced.addView(child);
            }
            advanced.setVisibility(View.GONE);
            TextView toggle = chip("高级设置  ＋", 14, tokens.ACCENT, tokens.FIELD, () -> {});
            toggle.setOnClickListener(v -> {
                boolean closed = advanced.getVisibility() == View.GONE;
                advanced.setVisibility(closed ? View.VISIBLE : View.GONE);
                toggle.setText(closed ? "收起高级设置" : "高级设置  ＋");
            });
            box.addView(toggle);
            box.addView(advanced);
        }
        box.addView(err);

        BottomSheet dialog =
                dialog(R.drawable.ic_stack)
                        .setTitle(
                                existing == null
                                        ? getString(R.string.create_provider)
                                        : getString(R.string.edit_provider) + existing.label)
                        .setView(sheet)
                        .setNegativeButton(getString(R.string.cancel), null)
                        .setPositiveButton(getString(R.string.apply_provider), null)
                        .create();
        dialog.setOnDismissListener(
                d -> {
                    asking = false;
                    secret.setText("");
                });
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();

        View[] jump = {connectionSection, toolsSection, usageSection, safetySection, acceleration};
        if (sectionIndex > 0 && sectionIndex < jump.length)
            sheet.post(() -> sheet.scrollTo(0, Math.max(0, jump[sectionIndex].getTop())));
        Runnable openDiscoveredList =
                () -> {
                    List<String> filtered =
                            ModelCatalog.filterModels(discoveredModels, "", false, null);
                    List<String> showList =
                            filtered.isEmpty() ? new ArrayList<>(discoveredModels) : filtered;
                    List<String> labels = new ArrayList<>(showList);
                    if (filtered.size() < discoveredModels.size())
                        labels.add(
                                getString(R.string.main_edit_provider_at_57)
                                        + discoveredModels.size()
                                        + getString(R.string.main_edit_provider_at_58));
                    menu(
                            getString(R.string.main_build_onboarding_card_12),
                            labels,
                            idx -> {
                                if (idx < showList.size()) {
                                    model.setText(showList.get(idx));
                                } else {
                                    menu(
                                            getString(R.string.main_edit_provider_at_59)
                                                    + discoveredModels.size()
                                                    + ")",
                                            discoveredModels,
                                            allIdx -> model.setText(discoveredModels.get(allIdx)));
                                }
                            });
                };
        pickDiscoveredBtn.setOnClickListener(v -> openDiscoveredList.run());

        fetchBtn.setOnClickListener(
                v -> {
                    String baseStr = val(url);
                    String k = val(secret);
                    if (k.isEmpty() && (p == null || !p.base.equals(baseStr))) {
                        probeStatus.setText(getString(R.string.main_edit_provider_at_60));
                        return;
                    }
                    if (baseStr.isEmpty()) {
                        probeStatus.setTextColor(tokens.RED);
                        probeStatus.setText(getString(R.string.main_edit_provider_at_61));
                        return;
                    }
                    probeStatus.setTextColor(tokens.mutedInk);
                    probeStatus.setText(getString(R.string.main_build_onboarding_card_10));
                    fetchBtn.setEnabled(false);
                    engine.fetchModels(
                            existing != null ? existing.id : null,
                            baseStr,
                            k,
                            res -> {
                                if (!live() || !dialog.isShowing()) return;
                                fetchBtn.setEnabled(true);
                                if (res.ok) {
                                    discoveredModels.clear();
                                    discoveredModels.addAll(res.models);
                                    pickDiscoveredBtn.setVisibility(View.VISIBLE);
                                    int chatCount =
                                            ModelCatalog.filterModels(res.models, "", false, null)
                                                    .size();
                                    probeStatus.setTextColor(tokens.accentInk);
                                    probeStatus.setText(
                                            getString(R.string.main_open_model_picker_17)
                                                    + Usage.duration(res.latencyMs)
                                                    + " · "
                                                    + chatCount
                                                    + getString(R.string.main_open_model_picker_18)
                                                    + res.models.size()
                                                    + getString(
                                                            R.string.main_open_model_picker_19));
                                    if (val(model).isEmpty() && !res.models.isEmpty()) {
                                        List<String> chats =
                                                ModelCatalog.filterModels(
                                                        res.models, "", false, null);
                                        model.setText(
                                                chats.isEmpty() ? res.models.get(0) : chats.get(0));
                                    }
                                    openDiscoveredList.run();
                                } else {
                                    probeStatus.setTextColor(tokens.RED);
                                    probeStatus.setText(
                                            (res.httpStatus > 0
                                                            ? "HTTP " + res.httpStatus + " · "
                                                            : "")
                                                    + res.error
                                                    + " ("
                                                    + Usage.duration(res.latencyMs)
                                                    + ")");
                                }
                            });
                });

        dialog.getButton(BottomSheet.BUTTON_POSITIVE)
                .setOnClickListener(
                        v -> {
                            if (!allow(Operation.NEXT)) return;
                            try {
                                int turns=ProviderStore.Entry.budget(val(maxTurns));
                                Profile baseProfile =
                                        new Profile(
                                                        val(url),
                                                        val(model),
                                                        UiOptions.effortValue(
                                                                effort.getSelectedItemPosition(),
                                                                val(extraEffort)),
                                                        path.getSelectedItemPosition() == 1,
                                                        false,
                                                        ws.isChecked(),
                                                        val(provider).isEmpty()
                                                                ? "phone"
                                                                : val(provider),
                                                        val(name).isEmpty() ? "Phone" : val(name),
                                                        discovery.getSelectedItemPosition(),
                                                        retry.getSelectedItemPosition(),
                                                        search.isChecked(),
                                                        desktop.isChecked(),
                                                        false)
                                                .features(fast.isChecked(), draw.isChecked());
                                String k = val(secret);
                                Profile next =
                                        permissions.apply(
                                                baseProfile,
                                                Profile.budget(val(window)),
                                                Profile.budget(val(limit)));
                                if (k.isEmpty()
                                        && existing != null
                                        && !next.base.equals(existing.profile.base))
                                    throw new IllegalArgumentException(
                                            getString(R.string.main_edit_provider_at_62));
                                if (k.isEmpty() && existing != null)
                                    k = engine.providerKey(existing.id);
                                if (k.isEmpty()
                                        && existing != null
                                        && existing.id.equals(engine.providers.activeId))
                                    k = engine.key;
                                if (!Profile.keyOk(k))
                                    throw new IllegalArgumentException(
                                            getString(R.string.main_edit_provider_at_63));
                                final String entered = k;
                                trust(
                                        next,
                                        () -> {
                                            try {
                                                if (existing!=null && engine.providerBusy(existing.id)) {
                                                    if (!engine.busyNow()
                                                            || turns!=existing.maxTurns
                                                            || remember.isChecked()
                                                                    != engine.settings.hasToken(
                                                                            existing.id)
                                                            || existing != engine.activeProvider()
                                                            || !val(labelField)
                                                                    .equals(existing.label)
                                                            || !entered.equals(engine.key)
                                                            || !engine.stageProfile(p, next)) {
                                                        toast("正在使用当前引擎。连接、密钥或权限变更请在任务结束后保存");
                                                        return;
                                                    }
                                                    dialog.dismiss();
                                                    toast("将在下一轮生效");
                                                    return;
                                                }
                                                engine.saveProvider(
                                                        existing != null ? existing.id : null,
                                                        val(labelField),
                                                        next,
                                                        entered,
                                                        remember.isChecked(),
                                                        engine.activeProvider()==null && !engine.busyNow());
                                            } catch (IllegalArgumentException invalid) {
                                                err.setText(invalid.getMessage());
                                                return;
                                            }
                                            ProviderStore.Entry savedAct = engine.providers.byId(engine.lastSavedProvider);
                                            if(savedAct!=null) {
                                                savedAct.maxTurns=turns;
                                                engine.persistProviders();
                                            }
                                            if(savedAct!=engine.activeProvider())toast("已保存，当前连接保持不变");
                                            if (savedAct != null
                                                    && !discoveredModels.isEmpty()
                                                    && savedAct.cachedModels.isEmpty()) {
                                                engine.providers.updateCachedModels(
                                                        savedAct.id,
                                                        discoveredModels,
                                                        System.currentTimeMillis());
                                                engine.settings.put(
                                                        "profiles_v1", engine.providers.toJson());
                                            }
                                            dialog.dismiss();

                                            render();
                                        });
                            } catch (IllegalArgumentException ex) {
                                err.setText(ex.getMessage());
                                toast(ex.getMessage());
                                sheet.post(() -> sheet.fullScroll(View.FOCUS_DOWN));
                            }
                        });
    }

    void projects() {
        if (allow(Operation.BROWSE)) new QuickSheet(this).workspace();
    }

    private boolean importHere;
    private Uri waitingDocument;
    private int waitingRequest;

    boolean canCreateProject() {
        if(!live() || engine.s.resuming)return false;
        if(engine.s.plan){toast("只出方案时无法创建或导入项目");return false;}
        return true;
    }

    void requestName(boolean doImport) {
        if (!canCreateProject()) return;
        String source=engine.projectKey();
        LinearLayout v = col();
        pad(v, tokens.section, tokens.inset);
        EditText name =
                field(
                        v,
                        getString(R.string.main_request_name_01),
                        doImport
                                ? getString(R.string.main_request_name_02)
                                        + (System.currentTimeMillis() % 10000)
                                : "",
                        getString(R.string.main_request_name_03),
                        false);
        CheckBox here = check(v, "放在当前目录（默认仅本应用可见）", false);
        here.setVisibility(
                WorkspaceBinding.PRIVATE.equals(engine.kit.storage) ? View.GONE : View.VISIBLE);
        Spinner template = doImport ? null : picker(v, "从模板开始", Scaffolds.TITLES, 0);
        if (doImport)
            v.addView(label(getString(R.string.main_request_name_04), 13, tokens.MUTED, false));
        BottomSheet d =
                dialog(R.drawable.ic_stack)
                        .setTitle(
                                doImport
                                        ? getString(R.string.main_request_name_05)
                                        : getString(R.string.main_request_name_06))
                        .setView(v)
                        .setNegativeButton(getString(R.string.cancel), null)
                        .setPositiveButton(
                                doImport
                                        ? getString(R.string.main_request_name_07)
                                        : getString(R.string.main_request_name_08),
                                null)
                        .create();
        d.show();
        d.getButton(BottomSheet.BUTTON_POSITIVE)
                .setOnClickListener(
                        b -> {
                            if (!canCreateProject() || !source.equals(engine.projectKey())) return;
                            NativeKit dest = engine.creationRoot(here.isChecked());
                            String n = val(name);
                            if (!n.matches("[\\p{L}0-9_ -]{1,54}")
                                    || !engine.safeProjectText(n)
                                    || new java.io.File(dest.projects, n).exists()
                                    || n.equals("示例项目")) {
                                toast(getString(R.string.main_request_name_09));
                                return;
                            }
                            d.dismiss();
                            if (!doImport) {
                                int kind = template.getSelectedItemPosition();
                                engine.createProject(dest,n,
                                        getString(R.string.main_request_name_10),
                                        () -> {
                                            Scaffolds.create(new Workspaces(dest), n, kind);
                                            return n;
                                        },
                                        created -> {},this::toast);
                                return;
                            }
                            pendingDocument = engine.projectKey();
                            pendingImport = n;
                            importHere = here.isChecked();
                            try {
                                startActivityForResult(
                                        new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                                .addCategory(Intent.CATEGORY_OPENABLE)
                                                .setType("application/zip")
                                                .putExtra(
                                                        Intent.EXTRA_MIME_TYPES,
                                                        new String[] {
                                                            "application/zip",
                                                            "application/x-zip-compressed",
                                                            "application/octet-stream"
                                                        }),
                                        41);
                            } catch (ActivityNotFoundException ex) {
                                toast(getString(R.string.main_request_name_11));
                            }
                        });
    }

    void pickZip() {
        requestName(true);
    }

    void exportZip() {
        if (!allow(Operation.EXPORT)) return;
        String id=engine.projectKey(), path=engine.zipRoot();
        confirm(
                getString(R.string.main_export_zip_01),
                getString(R.string.main_export_zip_02),
                () -> {
                    if(!live() || !engine.matchesExport(id,path)) { toast("项目已切换，请重新备份"); return; }
                    zipProject=id;
                    zipPath=path;
                    try {
                        startActivityForResult(
                                new Intent(Intent.ACTION_CREATE_DOCUMENT)
                                        .setType("application/zip")
                                        .addCategory(Intent.CATEGORY_OPENABLE)
                                        .putExtra(Intent.EXTRA_TITLE, engine.project + ".zip"),
                                42);
                    } catch (ActivityNotFoundException ex) {
                        zipProject=zipPath="";
                        toast(getString(R.string.main_request_name_11));
                    }
                });
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == 101) {
            String rel = pendingApk;
            pendingApk = "";
            if (live()
                    && !rel.isEmpty()
                    && pendingApkProject.equals(engine.projectKey())
                    && getPackageManager().canRequestPackageInstalls()) installApk(rel);
            else toast("授权未完成或项目已切换，请重新点击安装包");
            return;
        }
        if (result != RESULT_OK || data == null || data.getData() == null) {
            if(request==42) zipProject=zipPath="";
            if (request == 41 || request == 42 || request == 43 || request == 46 || request == 48) {
                pendingImageSession = pendingDocument = pendingImport = "";
                if (result == RESULT_OK) toast("文件选择器没有返回文件，请重新选择");
            }
            return;
        }
        Uri uri = data.getData();
        if ((request == 41 || request == 42 || request == 43 || request == 46 || request == 48) && (engine == null || engine.s.resuming)) {
            // Picker results can arrive before the activity has rebound after a recreation.
            // Recheck the original project and write permissions once the service is ready.
            waitingDocument = uri;
            waitingRequest = request;
            return;
        }
        handleDocument(request,uri);
    }

    private void handleDocument(int request, Uri uri) {
        if(request==42) {
            String id=zipProject, path=zipPath;
            zipProject=zipPath="";
            if(!"content".equals(uri.getScheme())) { toast("备份失败，目标无效"); return; }
            if(!allow(Operation.EXPORT) || !engine.matchesExport(id,path)) {
                engine.abandonBackup(uri);
                return;
            }
            engine.exportZip(uri,id,path);
            return;
        }
        if (request==41 ? !canCreateProject() : !allow(
                request == 47
                        ? Operation.EXPORT
                        : request == 80
                                ? Operation.SETTINGS
                                : request == 43 || request == 102
                                        ? Operation.DRAFT
                                        : request == 110 ? Operation.RUNTIME : Operation.WRITE))
            return;
        if (request == 41 || request == 43 || request == 46 || request == 48 || request == 47) {
            boolean staleImage = (request == 43 || request == 48) && !pendingImageSession.equals(engine.local);
            pendingImageSession = "";
            if (!"content".equals(uri.getScheme()) || staleImage
                    || !pendingDocument.equals(engine.projectKey())) {
                pendingDocument = "";
                toast("文件来源无效或项目、会话已切换，请重新选择");
                return;
            }
            pendingDocument = "";
            if (request == 48) {
                SessionRunner owner=engine;
                String local=owner.local, project=owner.projectKey();
                owner.importDocumentWithReceipt(uri,(path,recorded)->{
                    if (!live() || owner!=engine || !local.equals(owner.local) || !project.equals(owner.projectKey())) return;
                    refreshProjectFilesCache(true);
                    insertReference(ContextInput.token(path));
                    toast("文件已导入并加入草稿");
                });
                return;
            }
            if (request == 46) {
                engine.importDocumentWithReceipt(
                        uri,
                        (path,recorded) -> {
                            if (!live()) return;
                            imported(path,recorded);
                        });
                return;
            }
            if (request == 47) {
                engine.exportDocument(uri, pendingExport);
                pendingExport = "";
                return;
            }
        }
        if (request == 110) {
            installSdk(uri);
            return;
        }
        if (request == 102) {
            crash(uri, "", "");
            return;
        }
        if (request == 80) {
            new SettingsSheet(this).importSkin(uri);
            return;
        }
        if (request == 44 || request == 45) {
            importSkill(uri, request == 45);
            return;
        }
        if (request == 41 && !pendingImport.isEmpty()) {
            String name = pendingImport;
            pendingImport = "";
            engine.importZip(uri, name, importHere, batch -> {
                if (!live()) return;
                imported("已解压 " + batch.files.size() + " 个文件"
                        + (batch.skipped > 0 ? " · 已跳过 " + batch.skipped + " 个" : ""),
                        batch.recorded);
            });
        }

        if (request == 43)
            engine.stageImage(
                    uri,
                    p -> {
                        if (!live()) return;
                        if (!p.isEmpty()) renderImageBar();
                        else toast("未添加图片 · " + engine.safeText(engine.status));
                    });
    }

    void pickEffort() {
        openModelPicker();
    }

    void skillPanel() {
        if (!allow(Operation.BROWSE)) return;
        engine.readOnly(
                getString(R.string.main_skill_panel_01),
                () -> engine.skills().scan(),
                entries -> {
                    if (!live()) return;
                    ArrayList<String> labels =
                            new ArrayList<>(
                                    Arrays.asList(
                                            getString(R.string.main_skill_panel_02),
                                            getString(R.string.main_skill_panel_03),
                                            getString(R.string.main_skill_panel_04)));
                    for (SkillCatalog.Entry e : entries)
                        labels.add(
                                (e.enabled ? "●  " : "○  ")
                                        + e.name
                                        + "\n"
                                        + SessionState.head(e.description, 120));
                    menu(
                            getString(R.string.main_skill_panel_05) + entries.size(),
                            labels,
                            i -> {
                                if (i < 2) {
                                    try {
                                        startActivityForResult(
                                                new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                                        .addCategory(Intent.CATEGORY_OPENABLE)
                                                        .setType("*/*"),
                                                44 + i);
                                    } catch (ActivityNotFoundException e) {
                                        toast(getString(R.string.main_skill_panel_06));
                                    }
                                    return;
                                }
                                if (i == 2) {
                                    if (engine.profile == null) {
                                        toast(getString(R.string.main_skill_panel_07));
                                        return;
                                    }
                                    confirm(
                                            getString(R.string.main_skill_panel_08),
                                            getString(R.string.main_skill_panel_09),
                                            () ->
                                                    engine.checkSkills(
                                                            report ->
                                                                    showText(
                                                                            getString(
                                                                                    R.string
                                                                                            .main_skill_panel_10),
                                                                            report,
                                                                            false)));
                                    return;
                                }
                                SkillCatalog.Entry e = entries.get(i - 3);
                                PocketDialog b =
                                        dialog(R.drawable.ic_stack)
                                                .setTitle(e.name)
                                                .setMessage(
                                                        e.description
                                                                + "\n\n"
                                                                + e.path
                                                                + "\n"
                                                                + (e.enabled
                                                                        ? getString(
                                                                                R.string
                                                                                        .main_skill_panel_11)
                                                                        : getString(
                                                                                R.string
                                                                                        .main_skill_panel_12)))
                                                .setNegativeButton(
                                                        getString(R.string.close_action), null)
                                                .setNeutralButton(
                                                        e.enabled
                                                                ? getString(
                                                                        R.string
                                                                                .main_skill_panel_13)
                                                                : getString(
                                                                        R.string
                                                                                .main_skill_panel_14),
                                                        (d, w) -> {
                                                            if (!allow(Operation.RUNTIME)) return;
                                                            engine.closeEngine();
                                                            engine.runtime(
                                                                    getString(
                                                                            R.string
                                                                                    .main_skill_panel_15),
                                                                    () -> {
                                                                        engine.skills().toggle(e);
                                                                        return true;
                                                                    },
                                                                    v -> skillPanel());
                                                        });
                                if (e.enabled)
                                    b.setPositiveButton(
                                            getString(R.string.main_skill_panel_16),
                                            (d, w) -> {
                                                String suffix =
                                                        val(input)
                                                                .replaceFirst(
                                                                        "^/skill(?:\\s+\\S+)?\\s*",
                                                                        "");
                                                input.setText("/skill " + e.name + " " + suffix);
                                                input.setSelection(input.length());

                                            });
                                b.show();
                            });
                });
    }

    private void importSkill(Uri uri, boolean user) {
        confirm(
                getString(R.string.main_import_skill_01),
                getString(R.string.main_import_skill_02)
                        + (user
                                ? getString(R.string.main_import_skill_03)
                                : getString(R.string.main_build_drawer_09))
                        + getString(R.string.main_import_skill_04),
                () -> {
                    if (!allow(Operation.RUNTIME)) return;
                    engine.closeEngine();
                    engine.runtime(
                            getString(R.string.main_import_skill_05),
                            () -> {
                                try (java.io.InputStream stream =
                                        getContentResolver().openInputStream(uri)) {
                                    if (stream == null)
                                        throw new java.io.IOException(
                                                getString(R.string.main_import_skill_06));
                                    String text =
                                            new String(
                                                    NativeKit.read(stream, 262144),
                                                    java.nio.charset.StandardCharsets.UTF_8);
                                    if (!engine.safeProjectText(text))
                                        throw new java.io.IOException(
                                                getString(R.string.main_import_skill_07));
                                    return engine.skills().install(text, user);
                                }
                            },
                            file -> skillPanel());
                });
    }

    void mcpManager() {
        if (!allow(Operation.BROWSE)) return;
        Registry config;
        try {
            config = new Registry(Profile.validateExtraToml(engine.projectExtraToml()));
        } catch (IllegalArgumentException e) {
            toast(e.getMessage());
            editProjectMcp();
            return;
        }
        LinearLayout box = col();
        pad(box, tokens.inset, tokens.inset);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        BottomSheet d =
                dialog(R.drawable.ic_code)
                        .setTitle("MCP 服务 · " + engine.project)
                        .setView(scroll)
                        .setNegativeButton("关闭", null)
                        .setNeutralButton(
                                "插件与高级选项", (dialog, w) -> registry(Collections.emptyMap()))
                        .setPositiveButton(
                                "添加",
                                (dialog, w) -> serverForm(config, new Registry.Server(), true))
                        .create();
        box.addView(label("配置仅保存在本项目的私有设置中。启用后下轮生效，请只添加可信命令和服务。", 13, tokens.MUTED, false));
        int count = 0;
        for (Registry.Server entry : config.entries.values()) {
            if (entry.plugin) continue;
            count++;
            spacer(box, tokens.inset);
            LinearLayout line = row();
            box.addView(line);
            weight(line, label(entry.name, 16, tokens.TEXT, true));
            Switch on = new Switch(this);
            on.setChecked(entry.enabled);
            on.setContentDescription(entry.name + " 启用");
            on.setMinHeight(dp(44));
            line.addView(on);
            on.setOnCheckedChangeListener(
                    (v, enabled) -> {
                        if (d.isShowing()) {
                            d.dismiss();
                            saveRegistry(() -> config.toggle(entry));
                        }
                    });
            box.addView(
                    label(
                            entry.url.isEmpty()
                                    ? "本地命令 · " + entry.command
                                    : "HTTPS · " + entry.url,
                            13,
                            tokens.MUTED,
                            false));
            LinearLayout actions = row();
            box.addView(actions);
            weight(
                    actions,
                    chip(
                            entry.advanced ? "高级配置" : "编辑",
                            13,
                            tokens.ACCENT,
                            tokens.FIELD,
                            () -> {
                                d.dismiss();
                                if (entry.advanced) editProjectMcp();
                                else serverForm(config, entry, false);
                            }));
            weight(
                    actions,
                    chip(
                            "删除",
                            13,
                            tokens.RED,
                            tokens.CARD,
                            () ->
                                    confirm(
                                            "删除 " + entry.name + "？",
                                            "将一并删除关联的环境变量。",
                                            () -> {
                                                d.dismiss();
                                                saveRegistry(
                                                        () -> config.replace(entry.key(), null));
                                            })));
        }
        if (count == 0) {
            spacer(box, tokens.section);
            box.addView(label("还没有服务。点「添加」选择本地命令或 HTTPS。", 14, tokens.TEXT, false));
        }
        d.show();
    }

    void registry(Map<String, String> states) {
        if (!allow(Operation.BROWSE)) return;
        Registry config;
        try {
            config = new Registry(engine.projectExtraToml());
        } catch (IllegalArgumentException e) {
            toast(e.getMessage());
            editProjectMcp();
            return;
        }
        List<Registry.Server> entries = new ArrayList<>(config.entries.values());
        List<String> names =
                new ArrayList<>(
                        Arrays.asList(
                                getString(R.string.main_registry_01),
                                getString(R.string.main_registry_02),
                                getString(R.string.main_registry_03),
                                getString(R.string.main_registry_04)));
        for (Registry.Server e : entries)
            names.add(
                    (e.plugin
                                    ? getString(R.string.main_registry_05)
                                    : getString(R.string.main_registry_06))
                            + e.name
                            + "\n"
                            + (!e.enabled
                                    ? getString(R.string.main_skill_panel_12)
                                    : states.getOrDefault(
                                            e.key(),
                                            states.isEmpty()
                                                    ? getString(R.string.main_registry_07)
                                                    : getString(R.string.main_registry_08))));
        menu(
                getString(R.string.main_registry_09) + engine.project,
                names,
                i -> {
                    if (i == 3) {
                        editProjectMcp();
                        return;
                    }
                    if (i == 2) {
                        if (engine.profile == null) {
                            toast(getString(R.string.main_skill_panel_07));
                            return;
                        }
                        confirm(
                                getString(R.string.main_registry_10),
                                getString(R.string.main_registry_11),
                                () -> {
                                    if (allow(Operation.PROBE))
                                        engine.refreshRegistry(this::registry);
                                });
                        return;
                    }
                    if (i < 2) {
                        Registry.Server e = new Registry.Server();
                        e.plugin = i == 1;
                        serverForm(config, e, true);
                        return;
                    }
                    Registry.Server e = entries.get(i - 4);
                    menu(
                            e.name,
                            Arrays.asList(
                                    e.enabled
                                            ? getString(R.string.main_skill_panel_13)
                                            : getString(R.string.main_skill_panel_14),
                                    getString(R.string.main_registry_12),
                                    getString(R.string.main_registry_13)),
                            j -> {
                                if (j == 0) saveRegistry(() -> config.toggle(e));
                                else if (j == 1) {
                                    if (e.advanced) editProjectMcp();
                                    else serverForm(config, e, false);
                                } else
                                    confirm(
                                            getString(R.string.main_registry_14) + e.name + "？",
                                            getString(R.string.main_registry_15),
                                            () ->
                                                    saveRegistry(
                                                            () -> config.replace(e.key(), null)));
                            });
                });
    }

    private boolean saveRegistry(Supplier<String> change) {
        try {
            if (!allow(Operation.WRITE)) return false;
            engine.saveProjectExtraToml(change.get());
            mcpManager();
            return true;
        } catch (Exception e) {
            toast(
                    e instanceof IllegalArgumentException
                            ? e.getMessage()
                            : getString(R.string.main_save_registry_01));
            return false;
        }
    }

    private void serverForm(Registry config, Registry.Server e, boolean fresh) {
        ScrollView sc = new ScrollView(this);
        LinearLayout box = col();
        pad(box, tokens.gutter, tokens.inset);
        sc.addView(box);
        EditText name =
                field(
                        box,
                        e.plugin
                                ? getString(R.string.main_server_form_01)
                                : getString(R.string.main_server_form_02),
                        e.name,
                        e.plugin
                                ? getString(R.string.main_server_form_01)
                                : getString(R.string.main_server_form_03),
                        false);
        CheckBox enabled = check(box, getString(R.string.main_server_form_04), e.enabled);
        Spinner transport =
                e.plugin
                        ? null
                        : picker(
                                box,
                                "连接方式",
                                new String[] {"本地命令 · stdio", "远程服务 · HTTPS"},
                                e.url.isEmpty() ? 0 : 1);
        LinearLayout commandBox = col(), urlBox = col();
        if (!e.plugin) {
            box.addView(commandBox);
            box.addView(urlBox);
        }
        EditText cmd =
                field(
                        commandBox,
                        getString(R.string.main_server_form_06),
                        e.command,
                        getString(R.string.main_server_form_07),
                        false);
        EditText url =
                field(
                        urlBox,
                        getString(R.string.main_server_form_08),
                        e.url,
                        getString(R.string.main_server_form_09),
                        false);
        EditText args =
                field(
                        commandBox,
                        getString(R.string.main_server_form_10),
                        String.join("\n", e.args),
                        getString(R.string.main_server_form_11),
                        false);
        StringBuilder env = new StringBuilder();
        for (Map.Entry<String, String> pair : e.env.entrySet())
            env.append(pair.getKey()).append('=').append(pair.getValue()).append('\n');
        EditText vars =
                field(
                        commandBox,
                        getString(R.string.main_server_form_12),
                        env.toString(),
                        getString(R.string.main_server_form_13),
                        false);
        for (EditText ed : new EditText[] {args, vars}) {
            ed.setSingleLine(false);
            ed.setMinLines(2);
            ed.setMaxLines(6);
        }
        if (transport != null)
            transport.setOnItemSelectedListener(
                    new AdapterView.OnItemSelectedListener() {
                        public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                            commandBox.setVisibility(pos == 0 ? View.VISIBLE : View.GONE);
                            urlBox.setVisibility(pos == 1 ? View.VISIBLE : View.GONE);
                        }

                        public void onNothingSelected(AdapterView<?> p) {}
                    });
        box.addView(label(getString(R.string.main_server_form_14), 13, tokens.AMBER, false));
        BottomSheet d =
                dialog(R.drawable.ic_stack)
                        .setTitle(
                                e.plugin
                                        ? getString(R.string.main_server_form_15)
                                        : getString(R.string.main_server_form_16))
                        .setView(sc)
                        .setNegativeButton(getString(R.string.cancel), null)
                        .setNeutralButton("校验", null)
                        .setPositiveButton(getString(R.string.save), null)
                        .show();
        Supplier<String> build =
                () -> {
                    Registry.Server next = new Registry.Server();
                    next.plugin = e.plugin;
                    next.name = val(name);
                    next.enabled = enabled.isChecked();
                    boolean remote = transport != null && transport.getSelectedItemPosition() == 1;
                    next.command = remote ? "" : val(cmd);
                    next.url = remote ? val(url) : "";
                    if (!remote && !val(args).isEmpty())
                        next.args.addAll(Arrays.asList(args.getText().toString().split("\n")));
                    if (!remote)
                        for (String l : vars.getText().toString().split("\n")) {
                            if (l.trim().isEmpty()) continue;
                            int at = l.indexOf('=');
                            if (at <= 0
                                    || next.env.put(l.substring(0, at).trim(), l.substring(at + 1))
                                            != null)
                                throw new IllegalArgumentException(
                                        getString(R.string.main_server_form_17));
                        }
                    return config.replace(fresh ? null : e.key(), next);
                };
        d.getButton(-3)
                .setOnClickListener(
                        v -> {
                            try {
                                String raw = build.get();
                                if (!engine.safeProjectText(raw))
                                    throw new IllegalArgumentException("禁止写入凭据");
                                toast("格式与安全校验通过，未启动服务");
                            } catch (IllegalArgumentException error) {
                                toast(error.getMessage());
                            }
                        });
        d.getButton(-1)
                .setOnClickListener(
                        v -> {
                            if (saveRegistry(build)) d.dismiss();
                        });
    }

    private void editProjectMcp() {
        if (!allow(Operation.BROWSE)) return;
        LinearLayout v = col();
        pad(v, tokens.gutter, tokens.inset);
        v.addView(
                label(
                        getString(R.string.main_edit_project_mcp_01)
                                + engine.project
                                + getString(R.string.main_edit_project_mcp_02),
                        13,
                        tokens.MUTED,
                        false));
        EditText ed = new EditText(this);
        styleField(ed);
        ed.setText(engine.projectExtraToml());
        ed.setHint(getString(R.string.main_edit_project_mcp_03));
        ed.setTextColor(tokens.TEXT);
        ed.setHintTextColor(tokens.mutedInk);
        ed.setTypeface(Typeface.MONOSPACE);
        ed.setTextSize(13);
        ed.setMinLines(6);
        ed.setGravity(Gravity.TOP);
        v.addView(ed);
        dialog(R.drawable.ic_stack)
                .setTitle(getString(R.string.main_edit_project_mcp_04))
                .setView(v)
                .setNegativeButton(getString(R.string.cancel), null)
                .setPositiveButton(
                        getString(R.string.save),
                        (d, w) -> {
                            try {
                                if (!allow(Operation.WRITE)) return;
                                engine.saveProjectExtraToml(ed.getText().toString());
                                render();
                            } catch (Exception ex) {
                                toast(ex.getMessage());
                            }
                        })
                .show();
    }

    void sdkMenu() {
        if (!allow(Operation.BROWSE)) return;
        boolean cn = engine.kit.layer.domestic();
        dialog(R.drawable.ic_code)
                .setTitle("Android 构建工具 · " + engine.kit.layer.sdk.label())
                .setMessage(
                        "JDK 17、Build-Tools 和 API 36。普通会话与内置通用工具可独立使用。\n\n"
                                + "离线导入本版 64.4 MB ZIP，展开约 75.3 MB。在线安装从"
                                + (cn ? "清华与腾讯镜像获取，失败后回退官方源" : "Termux 和 Google 官方源获取")
                                + "约 226 MB 原始包，在本机裁剪，建议预留 650 MB。安装时会构建并验签最小 APK。")
                .setNegativeButton("关闭", null)
                .setNeutralButton(
                        "离线导入",
                        (d, w) -> {
                            try {
                                startActivityForResult(
                                        new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                                .addCategory(Intent.CATEGORY_OPENABLE)
                                                .setType("*/*"),
                                        110);
                            } catch (ActivityNotFoundException unavailable) {
                                toast("未找到系统文件选择器");
                            }
                        })
                .setPositiveButton(
                        "在线安装",
                        (d, w) -> {
                            if (allow(Operation.RUNTIME)) installSdk(null);
                        })
                .show();
    }

    private void installSdk(Uri uri) {
        engine.installSdk(
                uri,
                msg -> {
                    if (live()) showText("Android 构建工具", msg, false);
                });
    }

    void initAgents() {
        if (!allow(Operation.BROWSE)) return;
        String project = engine.project;
        RootGate gate = RootGate.current(engine);
        boolean task = gate.step == RootGate.Step.READY;
        String details =
                task
                        ? getString(R.string.main_init_agents_01)
                        : getString(R.string.main_init_agents_02);
        if (gate.on && !task) {
            dialog(R.drawable.ic_privacy)
                    .setTitle("外部转接受限")
                    .setMessage(gate.detail() + "\n" + gate.reason())
                    .setNeutralButton(gate.action(), (d, w) -> new SettingsSheet(this).repair(gate))
                    .setNegativeButton("取消", null)
                    .setPositiveButton(
                            "仅复核免 Root 工具",
                            (d, w) -> {
                                if (allow(Operation.WRITE) && project.equals(engine.project))
                                    engine.initAgents(
                                            false,
                                            msg -> {
                                                if (live())
                                                    showText(
                                                            "项目环境",
                                                            msg + "\n" + engine.check,
                                                            false);
                                            });
                            })
                    .show();
            return;
        }
        confirm(
                task
                        ? getString(R.string.main_init_agents_03)
                        : getString(R.string.main_init_agents_04),
                details
                        + getString(R.string.main_init_agents_05)
                        + project
                        + getString(R.string.main_init_agents_06),
                () -> {
                    if (allow(Operation.WRITE)
                            && project.equals(engine.project)
                            && task == (RootGate.current(engine).step == RootGate.Step.READY))
                        engine.initAgents(
                                task,
                                message -> {
                                    if (live())
                                        showText(
                                                getString(R.string.main_init_agents_07),
                                                message + "\n\n" + engine.check,
                                                false);
                                });
                });
    }

    void editAgentsMd() {
        if (!allow(Operation.BROWSE)) return;
        try {
            String name = engine.project;
            File root = engine.kit.project(name);
            String previous = AgentContract.read(root);
            LinearLayout v = col();
            pad(v, tokens.gutter, tokens.inset);
            EditText ed = new EditText(this);
        styleField(ed);
            ed.setText(previous == null ? AgentContract.TEMPLATE : previous);
            ed.setTextColor(tokens.TEXT);
            ed.setTypeface(Typeface.MONOSPACE);
            ed.setTextSize(13);
            ed.setMinLines(8);
            ed.setGravity(Gravity.TOP);
            v.addView(ed);
            dialog(R.drawable.ic_stack)
                    .setTitle(getString(R.string.main_edit_agents_md_01) + name + "]")
                    .setView(v)
                    .setNegativeButton(getString(R.string.cancel), null)
                    .setPositiveButton(
                            getString(R.string.save),
                            (d, w) -> {
                                if (!allow(Operation.WRITE) || !name.equals(engine.project)) return;
                                try {
                                    if (!engine.safeProjectText(ed.getText().toString())) {
                                        toast(getString(R.string.main_edit_agents_md_02));
                                        return;
                                    }
                                    if (!engine.rules().writable("AGENTS.md")) throw new IOException("项目规则禁止修改 AGENTS.md");
                                    AgentContract.save(root, previous, ed.getText().toString());
                                    toast(getString(R.string.main_edit_agents_md_03));
                                } catch (Exception ex) {
                                    toast(getString(R.string.main_edit_agents_md_04));
                                }
                            })
                    .show();
        } catch (Exception ex) {
            toast(getString(R.string.main_edit_agents_md_05));
        }
    }

    void settingsMenu() {
        if (live()) new SettingsSheet(this).open();
    }

    void toggleRoot(Runnable refresh) {
        if (!allow(Operation.NEXT)) return;
        if (engine.allowTermuxSu()) {
            engine.setAllowTermuxSu(false);
            if (engine.busyNow()) toast("将在下一轮生效");
            refresh.run();
            return;
        }
        confirm(
                getString(R.string.main_toggle_root_01),
                getString(R.string.main_toggle_root_02),
                () -> {
                    if (allow(Operation.NEXT)) {
                        engine.setAllowTermuxSu(true);
                        if (engine.busyNow()) toast("将在下一轮生效");
                        refresh.run();
                    }
                });
    }

    private void diff() {
        if (!live()) return;
        review(false);
    }

    private void review(boolean head) {
        if (!allow(Operation.DIFF)) return;
        SessionRunner e = engine;
        String ref = head ? "" : e.reviewBase(), session = e.local, project = e.project;
        if (e.busyNow()) {
            Workspaces current = e.work;
            e.readOnly(
                    "正在读取 Git 改动",
                    () -> current.liveDiff(new File(current.kit.projects, project), ref),
                    raw -> {
                        if (live() && engine == e && session.equals(e.local))
                            showDiff(
                                    raw.isEmpty()
                                            ? e.s.patches(null)
                                            : SessionState.splitDiff(raw));
                    });
            return;
        }
        Map<String, String> redo = head ? Collections.emptyMap() : new LinkedHashMap<>(e.s.redo);
        e.local(
                "正在比较工作区",
                () -> {
                    File root = e.kit.project(project);
                    if (!ref.isEmpty()
                            && ref.matches("refs/pocketcode/turns/[0-9]{10,16}")
                            && e.work.shadow(root).run("rev-parse", "--verify", ref + "^{commit}")
                                            .code
                                    != 0) return null;
                    return new FileReview(e.work, root, ref, redo);
                },
                review -> {
                    if (!live() || engine != e || !session.equals(e.local)) return;
                    if (review == null)
                        confirm("回合前快照已过期", "改为查看相对 HEAD 的工作区改动？", () -> review(true));
                    else reviewDialog(review, head);
                });
    }

    private TextView patchView(String patch) {
        SpannableStringBuilder b = new SpannableStringBuilder();
        for (String line : SessionState.head(patch, 160000).split("\n", -1)) {
            int start = b.length();
            b.append(line).append('\n');
            int color =
                    line.startsWith("@@")
                            ? tokens.BLUE
                            : line.startsWith("+++") || line.startsWith("---")
                                    ? tokens.MUTED
                                    : line.startsWith("+")
                                            ? tokens.ACCENT
                                            : line.startsWith("-") ? tokens.RED : tokens.TEXT;
            if (color != tokens.TEXT)
                b.setSpan(
                        new ForegroundColorSpan(color),
                        start,
                        b.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        TextView v = label("", 13, tokens.TEXT, false);
        v.setTextIsSelectable(true);
        v.setText(b);
        v.setTypeface(Typeface.MONOSPACE);
        pad(v, tokens.inset, tokens.gap);
        return v;
    }

    private void reviewDialog(FileReview review, boolean head) {
        String session = engine.local, project = engine.projectKey();
        ScrollView sc = new ScrollView(this);
        LinearLayout box = col();
        pad(box, tokens.inset, tokens.inset);
        sc.addView(box);
        BottomSheet d =
                dialog(R.drawable.ic_stack)
                        .setTitle(
                                (review.ref.isEmpty() ? "相对 HEAD" : ShadowGit.green(review.ref)?"相对最近绿灯":"相对回合前快照")
                                        + " · "
                                        + review.paths.size())
                        .setView(sc)
                        .setNegativeButton("关闭", null)
                        .create();
        if(!review.omitted.isEmpty()) box.addView(label("未纳入快照，不计为删除\n"
                +String.join("\n",review.omitted),13,tokens.MUTED,false));
        if (!engine.s.reviewRef.isEmpty())
            d.setButton(-3, head ? "本轮" : "全部改动", (dialog, w) -> review(!head));
        if (!engine.s.plan && ShadowGit.green(review.verified)) {
            box.addView(chip("回到最近绿灯 · "+android.text.format.DateFormat.format("MM-dd HH:mm",
                    Long.parseLong(review.verified.substring(ShadowGit.VERIFIED.length()))),
                    14,tokens.ACCENT,tokens.ACCENTBG,()->{
                if(!allow(Operation.REVERT) || !session.equals(engine.local) || !project.equals(engine.projectKey()))return;
                confirm("恢复最近验收通过的文件","将还原整个项目中快照覆盖的文件，先自动保存当前状态。对话会保留。",()->{
                    if(!allow(Operation.REVERT) || !session.equals(engine.local) || !project.equals(engine.projectKey()))return;
                    d.dismiss();
                    engine.restoreGreen(review.verified);
                });
            }));
        }
        if (review.paths.isEmpty()) box.addView(label("该基线没有改动", 14, tokens.MUTED, false));
        Iterator<String> paths = review.paths.iterator();
        Runnable next =
                new Runnable() {
                    public void run() {
                        for (int count = 0; count < 40 && paths.hasNext(); count++) {
                            String path = paths.next();
                            boolean redo = review.redo.containsKey(path);
                            LinearLayout line = row();
                            box.addView(line);
                            LinearLayout detail = col();
                            detail.setVisibility(View.GONE);
                            box.addView(detail);
                            TextView file = label("▸  " + path, 14, tokens.TEXT, true);
                            weight(line, file);
                            pad(file, tokens.small, tokens.inset);
                            file.setOnClickListener(
                                    v -> {
                                        boolean open = detail.getVisibility() != View.VISIBLE;
                                        file.setText((open ? "▾  " : "▸  ") + path);
                                        detail.setVisibility(open ? View.VISIBLE : View.GONE);
                                        if (!open || detail.getChildCount() > 0) return;
                                        detail.addView(label("正在读取…", 12, tokens.MUTED, false));
                                        engine.jobs.execute(
                                                () -> {
                                                    try {
                                                        String patch = review.patch(path);
                                                        mainPost(
                                                                () -> {
                                                                    if (d.isShowing()) {
                                                                        detail.removeAllViews();
                                                                        detail.addView(
                                                                                patchView(patch));
                                                                    }
                                                                });
                                                    } catch (Exception ex) {
                                                        mainPost(
                                                                () -> {
                                                                    detail.removeAllViews();
                                                                    detail.addView(
                                                                            label(
                                                                                    "无法读取，快照可能已过期",
                                                                                    13,
                                                                                    tokens.AMBER,
                                                                                    false));
                                                                });
                                                    }
                                                });
                                    });
                            String action = redo ? "恢复" : "撤销";
                            line.addView(
                                    chip(
                                            action,
                                            13,
                                            redo ? tokens.ACCENT : tokens.RED,
                                            tokens.FIELD,
                                            () -> {
                                                if (!allow(Operation.REVERT)
                                                        || !session.equals(engine.local)
                                                        || !engine.projectKey().equals(project)) {
                                                    d.dismiss();
                                                    return;
                                                }
                                                confirm(
                                                        action + "单个文件？",
                                                        path
                                                                + "\n\n先保存保护快照，再"
                                                                + (redo
                                                                        ? "恢复原改动。"
                                                                        : "还原到"
                                                                                + (review.ref
                                                                                                .isEmpty()
                                                                                        ? " HEAD"
                                                                                        : "回合前快照")
                                                                                + "。该基线里没有的新增文件会移除。"),
                                                        () -> {
                                                            if (!allow(Operation.REVERT)
                                                                    || !session.equals(engine.local)
                                                                    || !engine.projectKey()
                                                                            .equals(project))
                                                                return;
                                                            d.dismiss();
                                                            SessionRunner actor=engine;
                                                            actor.local(
                                                                    "正在保护并还原文件",
                                                                    () -> {
                                                                        if (!actor.rules().writable(path)) throw new IOException("项目规则禁止修改此文件");
                                                                        return review.apply(path);
                                                                    },
                                                                    backup -> {
                                                                        if (!live()
                                                                                || !session.equals(
                                                                                        engine.local))
                                                                            return;
                                                                        if (head
                                                                                && !engine.s
                                                                                        .reviewRef
                                                                                        .isEmpty()) {
                                                                            engine.s.reviewRef = "";
                                                                            engine.s.redo.clear();
                                                                        }
                                                                        if (redo)
                                                                            engine.s.redo.remove(
                                                                                    path);
                                                                        else
                                                                            engine.s.redo.put(
                                                                                    path, backup);
                                                                        engine.save(false);
                                                                        refreshProjectFilesCache(
                                                                                true);
                                                                        review(false);
                                                                    });
                                                        });
                                            }));
                            rule(box);
                        }
                        if (paths.hasNext()) {
                            TextView more =
                                    chip("显示更多文件", 13, tokens.ACCENT, tokens.FIELD, () -> {});
                            more.setOnClickListener(
                                    v -> {
                                        box.removeView(v);
                                        run();
                                    });
                            box.addView(more);
                        }
                    }
                };
        next.run();
        d.show();
    }

    private void showDiff(List<SessionState.Patch> changes) {
        if (changes.isEmpty()) {
            toast(getString(R.string.main_show_diff_01));
            return;
        }
        ScrollView sc = new ScrollView(this);
        LinearLayout box = col();
        sc.addView(box);
        pad(box, tokens.inset, tokens.inset);
        for (SessionState.Patch p : changes) {
            TextView title = label("▸  " + p.path, 14, tokens.TEXT, true);
            pad(title, tokens.small, tokens.inset);
            LinearLayout content = col();
            content.setVisibility(View.GONE);
            title.setOnClickListener(
                    v -> {
                        boolean open = content.getVisibility() != View.VISIBLE;
                        if (open && content.getChildCount() == 0)
                            content.addView(patchView(p.diff));
                        content.setVisibility(open ? View.VISIBLE : View.GONE);
                        title.setText((open ? "▾  " : "▸  ") + p.path);
                    });
            box.addView(title);
            box.addView(content);
            rule(box);
        }
        dialog(R.drawable.ic_branch)
                .setView(sc)
                .setTitle("变更预览 · 只读")
                .setNegativeButton("关闭", null)
                .show();
    }

    void showText(String title, CharSequence text, boolean share) {
        if (live()) textDialog(title, text, share).show();
    }

    PocketDialog textDialog(String title, CharSequence text, boolean share) {
        ScrollView scroll = new ScrollView(this);
        pad(scroll, tokens.gutter, tokens.inset);
        TextView t = label("", 14, tokens.TEXT, false);
        t.setText(text);
        t.setTypeface(Typeface.MONOSPACE);
        t.setTextIsSelectable(true);
        scroll.addView(t);
        PocketDialog b =
                dialog(R.drawable.ic_stack)
                        .setTitle(title)
                        .setView(scroll)
                        .setNegativeButton(getString(R.string.close_action), null);
        if (share)
            b.setPositiveButton(
                    getString(R.string.main_show_text_01),
                    (d, w) ->
                            startActivity(
                                    Intent.createChooser(
                                            new Intent(Intent.ACTION_SEND)
                                                    .setType("text/plain")
                                                    .putExtra(
                                                            Intent.EXTRA_TEXT,
                                                            engine.safeText(text.toString())),
                                            getString(R.string.main_show_text_01))));
        return b;
    }

    void confirm(String title, String question, Runnable yes) {
        dialog(R.drawable.ic_privacy)
                .setTitle(title)
                .setMessage(question)
                .setPositiveButton(getString(R.string.main_confirm_01), (d, w) -> yes.run())
                .setNegativeButton(getString(R.string.cancel), null)
                .show();
    }

    void menu(String title, List<String> labels, IntConsumer choice) {
        dialog(R.drawable.ic_stack)
                .setTitle(title)
                .setItems(labels.toArray(new String[0]), (d, i) -> choice.accept(i))
                .setNegativeButton(getString(R.string.close_action), null)
                .show();
    }

    void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    boolean systemDark() {
        return (getResources().getConfiguration().uiMode
                        & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    void ripple(View v, int radius) {
        PaperMotion.press(v);
        v.setForeground(
                new android.graphics.drawable.RippleDrawable(
                        android.content.res.ColorStateList.valueOf(tokens.ripple),
                        null,
                        shape(tokens.TEXT, radius, 0)));
    }

    ImageView vector(int id, int color, int size) {
        ImageView image = new ImageView(this);
        image.setImageDrawable(icon(id, color, size));
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        return image;
    }

    private android.graphics.drawable.Drawable icon(int id, int color, int size) {
        android.graphics.drawable.Drawable drawable = getDrawable(id).mutate();
        drawable.setTint(color);
        drawable.setBounds(0, 0, dp(size), dp(size));
        return drawable;
    }

    private TextView iconButton(int id, String title, int color, int bg, Runnable action) {
        TextView btn = chip("", 12, color, bg, action);
        btn.setContentDescription(title);
        btn.setTooltipText(title);
        btn.setCompoundDrawables(icon(id, color, 22), null, null, null);
        btn.setMinWidth(dp(44));
        btn.setMinHeight(dp(44));
        pad(btn, tokens.iconInset, 0);
        return btn;
    }

    private View section(LinearLayout parent, int icon, String title) {
        spacer(parent, tokens.section);
        LinearLayout h = row();
        h.setBackground(shape(tokens.ACCENTBG, tokens.radiusCard, 0));
        pad(h, tokens.inset, tokens.inset);
        h.addView(vector(icon, tokens.ACCENT, 20), lp(20, 20));
        h.addView(new View(this), lp(tokens.gap, 1));
        weight(h, label(title, 16, tokens.ACCENT, true));
        parent.addView(h);
        return h;
    }

    private void explain(LinearLayout box, String text) {
        TextView sub = label(text, 12, tokens.MUTED, false);
        pad(sub, tokens.inline, tokens.tiny);
        box.addView(sub);
    }

    TextView previewHeading(String title) {
        TextView head = label(title, 16, tokens.TEXT, true);
        head.setMaxLines(2);
        head.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        head.setCompoundDrawables(icon(R.drawable.ic_preview, tokens.ACCENT, 21), null, null, null);
        head.setCompoundDrawablePadding(dp(tokens.inset));
        pad(head, tokens.gutter, tokens.gutter);
        head.setBackgroundColor(tokens.BG);
        return head;
    }

    private void welcomeHeader() {
        FrameLayout banner=new WelcomeArt(this);
        LinearLayout words=col();
        words.setPadding(dp(18),dp(18),dp(106),dp(18));
        TextView brand=label("POCKETCODE",11,tokens.ACCENT,true);
        brand.setLetterSpacing(.16f);
        words.addView(brand);
        spacer(words,8);
        TextView title=label(getString(engine.configured()?R.string.main_welcome_header_01
                :R.string.main_welcome_header_02),22,tokens.TEXT,true);
        words.addView(title);
        spacer(words,4);
        words.addView(label(engine.configured()?"项目留在本机，随时可导出":"连接后即可开始对话",12,tokens.MUTED,false));
        banner.addView(words,new FrameLayout.LayoutParams(-1,-2));
        messages.addView(banner,new LinearLayout.LayoutParams(-1,-2));
        spacer(messages,tokens.inset);
    }

    void handle(LinearLayout body){
        View handle=new View(this);
        handle.setBackground(shape(tokens.LINE,3,0));
        LinearLayout.LayoutParams size=lp(36,4);
        size.gravity=Gravity.CENTER_HORIZONTAL;
        body.addView(handle,size);
        spacer(body,8);
    }

    PocketDialog dialog(int icon) {
        return new PocketDialog(this,icon);
    }

    void decorate(TextView control,int id,int color,int size) {
        control.setCompoundDrawablePadding(dp(5));
        control.setCompoundDrawablesRelative(id==0?null:icon(id,color,size),null,null,null);
    }

    void decorateSender(TextView title, int id, boolean mine) {
        var avatar = icon(id, tokens.accentInk, 16);
        title.setGravity((mine ? Gravity.END : Gravity.START) | Gravity.CENTER_VERTICAL);
        title.setCompoundDrawablePadding(dp(5));
        title.setCompoundDrawablesRelative(mine ? null : avatar, null, mine ? avatar : null, null);
    }

    void styleField(EditText e){
        android.graphics.drawable.StateListDrawable states=new android.graphics.drawable.StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused},shape(tokens.CARD,tokens.radiusSmall,tokens.ACCENT));
        states.addState(new int[]{},shape(tokens.FIELD,tokens.radiusSmall,tokens.LINE));
        e.setBackground(states);
        e.setTextColor(tokens.TEXT);
        e.setHintTextColor(tokens.mutedInk);
        e.setMinHeight(dp(46));
        pad(e,tokens.inset,tokens.gap);
    }

    TextView label(String text, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setTextSize(sp);
        t.setTextColor(tokens.ink(color));
        t.setFontFeatureSettings("tnum");
        if(bold)t.setTypeface(Typeface.create("sans-serif",Typeface.BOLD));
        t.setIncludeFontPadding(false);
        t.setHighlightColor(tokens.highlight);
        t.setText(text);
        t.setLineSpacing(dp(sp>=14?3:2),1f);
        return t;
    }

    private void buttonType(TextView v,boolean primary){
        if(!primary)v.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
    }

    TextView chip(String text, int sp, int fg, int bg, Runnable tap) {
        TextView v = label(text, sp, fg, true);
        v.setGravity(Gravity.CENTER);
        v.setMinHeight(dp(42));
        pad(v, tokens.inset, tokens.small);
        v.setBackground(shape(tokens.ink(bg),tokens.radiusSmall,bg==tokens.CARD?tokens.LINE:0));
        buttonType(v,bg==tokens.ACCENT);
        v.setFocusable(true);
        ripple(v, tokens.radiusSmall);
        v.setOnClickListener(w -> tap.run());
        return v;
    }

    EditText field(
            LinearLayout to, String label, String value, String placeholder, boolean password) {
        spacer(to, tokens.inset);
        to.addView(label(label,13,tokens.TEXT,true));
        spacer(to,tokens.small);
        EditText e = new EditText(this);
        e.setInputType(
                InputType.TYPE_CLASS_TEXT
                        | (password
                                ? InputType.TYPE_TEXT_VARIATION_PASSWORD
                                : InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        e.setHint(placeholder);
        e.setText(value);
        e.setTextColor(tokens.TEXT);
        e.setHintTextColor(tokens.mutedInk);
        e.setTextSize(15);
        e.setSaveEnabled(false);
        e.setSingleLine();
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        e.setContentDescription(label);
        styleField(e);
        to.addView(e, new LinearLayout.LayoutParams(-1, -2));
        return e;
    }

    Spinner picker(LinearLayout to, String name, String[] options, int selected) {
        spacer(to, tokens.inset);
        to.addView(label(name,13,tokens.TEXT,true));
        spacer(to,tokens.small);
        Spinner s = new Spinner(this);
        ArrayAdapter<String> a =
                new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, options) {
                    @Override public View getDropDownView(int position,View old,ViewGroup parent) {
                        boolean current=s.getSelectedItemPosition()==position;
                        LinearLayout outer=col(), card=col();
                        pad(outer,4,3);
                        card.setBackground(shape(current?tokens.ACCENTBG:tokens.CARD,
                                tokens.radiusSmall,current?tokens.accentInk:tokens.LINE));
                        pad(card,tokens.inset,tokens.gap);
                        TextView option=label(options[position],14,current?tokens.accentInk:tokens.TEXT,true);
                        if (current) decorate(option,R.drawable.ic_check,tokens.accentInk,15);
                        card.addView(option);
                        card.addView(label(name+(current?" · 已选择":""),12,tokens.MUTED,false));
                        card.setSelected(current);
                        outer.addView(card);
                        return outer;
                    }
                };
        s.setAdapter(a);
        s.setSelection(selected);
        s.setPopupBackgroundDrawable(shape(tokens.CARD, tokens.radiusSmall, tokens.LINE));
        to.addView(s, new LinearLayout.LayoutParams(-1, dp(48)));
        return s;
    }

    private CheckBox check(LinearLayout to, String title, boolean checked) {
        CheckBox c = new CheckBox(this);
        c.setText(title);
        c.setTextColor(tokens.TEXT);
        c.setTextSize(14);
        c.setMinHeight(dp(46));
        c.setButtonTintList(
                new android.content.res.ColorStateList(
                        new int[][] {new int[] {android.R.attr.state_checked}, new int[] {}},
                        new int[] {tokens.ACCENT, tokens.MUTED}));
        c.setChecked(checked);
        to.addView(c);
        return c;
    }

    String val(EditText e) {
        return e.getText().toString().trim();
    }

    LinearLayout col() {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        return v;
    }

    LinearLayout row() {
        LinearLayout v = new LinearLayout(this);
        v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }

    int dp(int n) {
        return Math.round(getResources().getDisplayMetrics().density * n);
    }

    LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(dp(w), dp(h));
    }

    void weight(LinearLayout l, View v) {
        l.addView(v, new LinearLayout.LayoutParams(0, -2, 1f));
    }

    void pad(View v, int h, int t) {
        v.setPadding(dp(h), dp(t), dp(h), dp(t));
    }

    private void rule(LinearLayout l) {
        View v = new View(this);
        v.setBackgroundColor(tokens.LINE);
        l.addView(v, new LinearLayout.LayoutParams(-1, dp(tokens.hairline)));
    }

    void spacer(LinearLayout l, int h) {
        l.addView(new View(this), new LinearLayout.LayoutParams(-1, dp(h)));
    }

    GradientDrawable shape(int color, int radius, int border) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        if (border != 0) g.setStroke(border==tokens.LINE?1:dp(tokens.hairline),border);
        return g;
    }
}
