package dev.spike.codex;

import android.text.*;
import android.view.View;
import android.widget.*;
import java.io.File;
import java.util.*;
import java.util.function.Consumer;

/** Separate composer and list ensure that switching pages cannot mutate the live composer. */
final class BrowsePanel {
    private final MainActivity ui;
    final LinearLayout panel;
    private final TextView banner,title,hint,activate;
    private final EditText editor;
    private final TimelineAdapter timeline;
    private BrowseSession shown;

    BrowsePanel(MainActivity ui,Runnable history,Consumer<BrowseSession> enter) {
        this.ui=ui;
        panel=ui.col();
        panel.setVisibility(View.GONE);
        ui.pad(panel,ui.tokens.inset,ui.tokens.small);
        banner=ui.chip("",14,ui.tokens.ACCENT,ui.tokens.ACCENTBG,()->{
            if (ui.live()) ui.engine.returnToTask();
        });
        panel.addView(banner,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout bar=ui.row();
        bar.setBackground(ui.shape(ui.tokens.CARD,ui.tokens.radiusCard,ui.tokens.LINE));
        ui.spacer(panel,ui.tokens.gap);
        panel.addView(bar);
        ui.spacer(panel,ui.tokens.inset);
        bar.addView(ui.chip("会话",14,ui.tokens.ACCENT,ui.tokens.CARD,history));
        title=ui.label("",14,ui.tokens.TEXT,true);
        title.setMaxLines(2);
        ui.weight(bar,title);
        bar.addView(ui.chip("文件",14,ui.tokens.ACCENT,ui.tokens.CARD,this::files));
        bar.addView(ui.chip("新建",14,ui.tokens.ACCENT,ui.tokens.CARD,()->{
            if (ui.live()) ui.engine.newChat(ui.engine.project);
        }));
        ListView list=new ListView(ui);
        panel.addView(list,new LinearLayout.LayoutParams(-1,0,1f));
        timeline=new TimelineAdapter(ui,list,new View(ui),true);
        hint=ui.label("",12,ui.tokens.MUTED,false);
        ui.pad(hint,6,8);
        panel.addView(hint);
        editor=new EditText(ui);
        ui.styleField(editor);
        editor.setHint("编辑此会话的草稿");
        editor.setHintTextColor(ui.tokens.mutedInk);
        editor.setTextColor(ui.tokens.TEXT);
        editor.setMaxLines(5);
        editor.setSaveEnabled(false);
        editor.setFilters(new InputFilter[]{new InputFilter.LengthFilter(32000)});
        editor.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            public void afterTextChanged(Editable e) {}
            public void onTextChanged(CharSequence s,int start,int before,int count) {
                if (current()) ui.engine.editBrowse(shown,s.toString());
            }
        });
        panel.addView(editor);
        LinearLayout actions=ui.row();
        ui.spacer(panel,8);
        panel.addView(actions);
        ui.weight(actions,ui.chip("预排消息",14,ui.tokens.BG,ui.tokens.ACCENT,()->{
            if (!current()) return;
            if (!ui.engine.safeProjectText(shown.draft)) {ui.toast("请移除敏感信息");return;}
            if (!shown.enqueue()) {ui.toast("请填写消息或检查队列容量");return;}
            editor.setText("");
            ui.engine.flushBrowse();
            update(ui.engine);
        }));
        activate=ui.chip("进入会话",14,ui.tokens.ACCENT,ui.tokens.ACCENTBG,()->{
            if (current()) enter.accept(shown);
        });
        actions.addView(new View(ui),ui.lp(8,1));
        ui.weight(actions,activate);
    }

    private boolean current() {return ui.live() && shown!=null && shown==ui.engine.page;}

    void update(SessionRunner e) {
        BrowseSession page=e.page;
        panel.setVisibility(page==null?View.GONE:View.VISIBLE);
        if (page==null) {
            if (shown!=null) {
                shown=null;
                editor.setText("");
                timeline.update(new SessionState(),true);
            }
            return;
        }
        if (shown!=page) {
            shown=page;
            title.setText(page.project+" · "+page.title);
            editor.setText(page.draft);
            editor.setSelection(editor.length());
            timeline.update(page.state,true);
        }
        boolean busy=e.busyNow();
        banner.setText((busy?"● 后台 · "+UiOptions.status(e.engineBusy?e.s.phase():e.status, true, e.lastIssue):"后台任务已结束")
                +" · 返回 "+SessionState.head(e.title,16).split("\\n")[0]);
        activate.setVisibility(busy?View.GONE:View.VISIBLE);
        hint.setText(page.warning.isEmpty()?"待发 "+page.state.outbox.size()+" / "+Outbox.LIMIT
                +(busy?" · 任务结束后可进入此会话继续队列":" · 进入会话后点「待发」确认继续"):page.warning);
    }

    private void files() {
        if (!current()) return;
        BrowseSession request=shown;
        SessionRunner e=ui.engine;
        ProviderStore.Entry provider=e.providers.byScope(request.scope);
        e.net.execute(()->{
            try {
                File root=e.browseRoot(request,provider);
                List<String> list=FileMentions.listProjectFiles(root,Workspaces.MAX_FILES);
                String[] files=list.toArray(new String[0]);
                e.main.post(()->{
                    if (!current() || request!=shown) return;
                    if (files.length==0) {ui.toast("项目中暂无文件");return;}
                    ui.dialog(R.drawable.ic_folder).setTitle(request.project+" · 只读")
                            .setItems(files,(d,i)->preview(e,request,provider,files[i])).show();
                });
            } catch (Exception unavailable) {
                e.main.post(()->{if (current() && request==shown) ui.toast("工作区不可访问");});
            }
        });
    }

    private void preview(SessionRunner e,BrowseSession request,ProviderStore.Entry provider,String path) {
        if (!current() || shown!=request) return;
        e.net.execute(()->{
            try {
                File f=WorkspaceFiles.resolve(e.browseRoot(request,provider),path);
                String content=NativeKit.readFile(f,512*1024);
                if (content.indexOf(0)>=0) throw new java.io.IOException();
                e.main.post(()->{if (current() && request==shown) ui.showText(path,content,true);});
            } catch (Exception unavailable) {
                e.main.post(()->{if (current() && request==shown) ui.toast("仅预览 512 KiB 以内的文本");});
            }
        });
    }
}
