package dev.spike.codex;

import android.app.Dialog;
import android.content.*;
import android.net.Uri;
import android.webkit.MimeTypeMap;
import android.content.res.ColorStateList;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.text.DateFormat;
import java.util.*;
import java.util.concurrent.Callable;

/** Actions belong to the project and conversation that opened the sheet. */
final class DeliveryPanel {
    private final MainActivity ui;
    private final SessionRunner engine;
    private final ThemeTokens t;
    private final NativeKit kit;
    private final String local,key,name;
    private final Dialog owner;
    private LinearLayout entries;
    private TextView heading;
    private final DeliveryGroup group = new DeliveryGroup();
    private int request;
    private static String preference(SessionRunner e){return "removeAfterExport/"+e.projectKey();}
    static boolean auto(SessionRunner e){return "1".equals(e.settings.text(preference(e),"1"));}

    DeliveryPanel(MainActivity ui, Dialog owner) {
        this.ui=ui;
        this.owner=owner;
        engine=ui.engine;
        kit=engine.kit;
        t=ui.tokens;
        key=engine.projectKey();
        local=engine.local;
        name=engine.project;
    }

    private boolean current(){
        return ui.live() && engine==ui.engine && kit==engine.kit && key.equals(engine.projectKey())
                && local.equals(engine.local);
    }

    static void tint(Switch toggle,ThemeTokens t) {
        int[][] states={{android.R.attr.state_checked},{}};
        toggle.setThumbTintList(new ColorStateList(states,new int[]{t.ACCENT,t.MUTED}));
        toggle.setTrackTintList(new ColorStateList(states,new int[]{t.ACCENTBG,t.LINE}));
    }

    void addTo(LinearLayout body) {
        LinearLayout box=ui.col();
        box.setBackground(ui.shape(t.CARD,t.radiusCard,t.LINE));
        ui.pad(box,t.inset,t.small);
        body.addView(box);
        heading=ui.label(group.heading(),15,t.TEXT,true);
        heading.setMinHeight(ui.dp(40));
        heading.setGravity(Gravity.CENTER_VERTICAL);
        ui.decorate(heading,R.drawable.ic_archive,t.accentInk,18);
        box.addView(heading);
        LinearLayout contents=ui.col();
        contents.setVisibility(View.GONE);
        box.addView(contents);
        heading.setOnClickListener(v->{
            if(!current()) return;
            group.toggle();
            heading.setText(group.heading());
            contents.setVisibility(group.expanded ? View.VISIBLE : View.GONE);
        });
        preferenceSwitch(contents);
        entries=ui.col();
        contents.addView(entries);
        contents.addView(link("清空 out/",t.RED,()->clear(false)));
        load();
    }

    void addPreference(LinearLayout parent) {
        LinearLayout box = ui.col();
        ui.pad(box, t.inset, t.gap);
        box.setBackground(ui.shape(t.CARD, t.radiusCard, t.LINE));
        preferenceSwitch(box);
        box.addView(ui.label("仅适用于当前项目，成功导出后才清理 out/ 中的对应文件。", 13, t.MUTED, false));
        parent.addView(box);
    }

    private void preferenceSwitch(LinearLayout box) {
        Switch toggle=new Switch(ui);
        tint(toggle,t);
        toggle.setText("导出后自动删除原产物");
        toggle.setTextColor(t.TEXT);
        toggle.setTextSize(13);
        toggle.setMinHeight(ui.dp(40));
        toggle.setChecked(auto(engine));
        toggle.setOnCheckedChangeListener((v,on)->{
            if(current()) engine.settings.put(preference(engine),on?"1":"0");
        });
        box.addView(toggle);
    }

    private TextView link(String text,int color,Runnable run) {
        TextView b=ui.chip(text,13,color,t.CARD,()->{if(current() && owner.isShowing()) run.run();});
        b.setBackground(ui.shape(0,t.radiusSmall,0));
        ui.pad(b,4,4);
        return b;
    }

    private void load() {
        int seq=++request;
        entries.removeAllViews();
        entries.addView(ui.label("正在读取产物…",13,t.MUTED,false));
        engine.net.execute(()->{
            try {
                List<WorkspaceCleanup.Artifact> items=WorkspaceCleanup.outputs(new File(kit.projects,name));
                ui.runOnUiThread(()->{
                    if(seq!=request || !current() || !owner.isShowing()) return;
                    entries.removeAllViews();
                    group.count=items.size();
                    heading.setText(group.heading());
                    if(items.isEmpty()) {
                        TextView empty=ui.label("这里还没有产物，构建完成后可直接安装或导出。",12,t.MUTED,false);
                        ui.pad(empty,0,8);
                        entries.addView(empty);
                    } else page(items,0);
                });
            } catch(IOException failure) {
                ui.runOnUiThread(()->{
                    if(seq!=request || !current()) return;
                    entries.removeAllViews();
                    heading.setText("交付产物箱 · 读取失败  ▸");
                    entries.addView(ui.label("无法列出产物，请检查目录与访问权限",13,t.RED,false));
                });
            }
        });
    }

    private static String size(long bytes) {
        if(bytes<1024)return bytes+" B";
        if(bytes<1048576)return String.format(Locale.ROOT,"%.1f KiB",bytes/1024.0);
        return String.format(Locale.ROOT,"%.2f MiB",bytes/1048576.0);
    }

    private void page(List<WorkspaceCleanup.Artifact> items,int index) {
        DateFormat date=DateFormat.getDateTimeInstance(DateFormat.MEDIUM,DateFormat.SHORT);
        int end=Math.min(index+5,items.size());
        for(int i=index;i<end;i++){
            WorkspaceCleanup.Artifact file=items.get(i);
            String path=file.path;
            boolean apk=path.toLowerCase(Locale.ROOT).endsWith(".apk");
            ui.spacer(entries,t.gap);
            TextView label=ui.label(path.substring(4),15,t.TEXT,true);
            ui.decorate(label,R.drawable.ic_file,t.ACCENT,17);
            entries.addView(label);
            ui.spacer(entries,t.tiny);
            entries.addView(ui.label(size(file.bytes)+"  ·  "+date.format(new Date(file.modified)),12,t.MUTED,false));
            ui.spacer(entries,t.small);
            LinearLayout actions=ui.row();
            TextView open=link(apk?"安装":"打开",t.accentInk,()->open(file,apk));
            open.setBackground(ui.shape(t.ACCENTBG,t.radiusSmall,0));
            ui.weight(actions,open);
            actions.addView(link("导出到 Download",t.ACCENT,()->ui.download(path,this::load)));
            ui.weight(actions,link("删除",t.RED,()->delete(path,this::load)));
            entries.addView(actions);
        }
        if(end<items.size()){
            TextView more=link("查看更多 · 还剩 "+(items.size()-end)+" 件",t.BLUE,()->{
                entries.removeViewAt(entries.getChildCount()-1);
                page(items,end);
            });
            entries.addView(more);
        }
    }

    private void open(WorkspaceCleanup.Artifact item,boolean apk) {
        String path=item.path;
        if(apk) {
            if(path.lastIndexOf('/')==3 && path.endsWith(".apk")) ui.installApk(path);
            else BottomSheet.confirm(ui,"先导出到下载目录？","此安装包不在标准安装路径，导出后可选择系统安装器。",
                    "导出",false,()->{if(current())ui.download(path,this::load);});
            return;
        }
        String extension=path.substring(path.lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
        String mime=MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
        boolean binary=mime!=null && !mime.startsWith("text/")
                && !mime.matches("application/(json|xml|javascript|x-javascript)");
        if(MarkdownLite.isRenderableMedia(path) || !binary && item.bytes<=SingleFile.EDIT) {
            ui.preview.previewProjectFile(path,owner,false);
            return;
        }
        if(!ui.allow(Operation.EXPORT))return;
        Set<String> keys=engine.exportKeys();
        engine.readOnly("正在检查产物",()->SingleFile.snapshot(new File(kit.projects,name),
                NativeKit.dir(kit.temp),path,keys),snapshot->{
            if(!current() || !owner.isShowing()){
                snapshot.delete();
                snapshot.getParentFile().delete();
                return;
            }
            Uri uri=OutputProvider.grant(ui.getApplicationContext(),snapshot);
            Intent view=new Intent(Intent.ACTION_VIEW).setDataAndType(uri,mime==null?"*/*":mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            view.setClipData(ClipData.newRawUri("output",uri));
            try {ui.startActivity(Intent.createChooser(view,"打开产物"));}
            catch(ActivityNotFoundException unavailable){ui.toast("没有可打开此文件的应用，可导出到下载目录");}
        });
    }

    private void released(long bytes) {
        if(ui.live())ui.toast("已释放 "+size(bytes));
    }

    private void mutate(String label,Callable<Long> task,Runnable refresh) {
        if(!current() || !ui.allow(Operation.WRITE))return;
        engine.local(label,task,bytes->{
            released(bytes);
            if(current() && owner.isShowing())refresh.run();
        });
    }

    void delete(String path,Runnable refresh) {
        if(!current() || !ui.allow(Operation.WRITE))return;
        boolean output=path.startsWith("out/");
        String kind=path.endsWith("/")?"目录及全部内容":"文件";
        Runnable commit=()->{
            if(!current() || !owner.isShowing())return;
            ProjectRules rules=engine.rules();
            mutate("正在删除"+kind,()->WorkspaceCleanup.delete(rules,path),refresh);
        };
        BottomSheet.confirm(ui,"删除"+kind+"？",name+" / "+path,output?"删除":"继续",true,()->{
            if(output)commit.run();
            else if(current())BottomSheet.confirm(ui,"确认永久删除？","将直接删除项目源码或资料，无法撤销。\n"+path,
                    "永久删除",true,commit);
        });
    }

    private void clear(boolean images) {
        if(!current() || !ui.allow(Operation.WRITE))return;
        BottomSheet.confirm(ui,images?"清理废产物与临时图？":"清空 out/？",
                "永久删除「"+name+"」的全部产物。"+(images?"同时清理未被草稿引用的私有图片、离屏截图和所有会话已关闭的工具日志。":""),
                "确认清理",true,()->{
            if(!current())return;
            ProjectRules rules=engine.rules();
            if(images && engine.stagingImages>0){ui.toast("图片正在加入草稿，完成后再清理");return;}
            Set<String> draft=new HashSet<>();
            engine.protectImages(draft);
            for(SessionRunner active:engine.host.runs.all()){
                if(images && active.stagingImages>0){ui.toast("图片正在加入草稿，完成后再清理");return;}
                active.protectImages(draft);
            }
            mutate("正在清理",()->{
                if(images)WorkspaceCleanup.preserveDrafts(kit.history,local,draft,kit.temp);
                return WorkspaceCleanup.clear(rules,images?kit.temp:null,draft);
            },this::load);
        });
    }

    void cleanup() {
        if(!current())return;
        BottomSheet sheet=new BottomSheet(ui,"彻底清理");
        sheet.message("当前项目 · "+name+"\n直接删除本机文件，完成后显示释放体积。");
        sheet.action("清理废产物、未引用临时图与工具日志",t.CARD,()->clear(true));
        sheet.action("仅清理所有会话已关闭的工具日志",t.CARD,()->BottomSheet.confirm(ui,"清理工具日志？",
                "旧对话中的全文日志路径将失效，正在写入的日志会保留。","确认清理",true,()->{
                    if(current() && ui.allow(Operation.WRITE))
                        mutate("正在清理日志",()->ToolSwap.maintain(kit.temp,true),this::load);
                }));
        sheet.action("清理交接单",t.CARD,()->BottomSheet.confirm(ui,"清理项目交接单？",
                "永久删除 .pocketcode/ 下生成的交接单，旧对话中的文件引用将失效。保留其他文件。",
                "确认清理",true,()->{
                    ProjectRules rules=engine.rules();
                    mutate("正在清理交接单",()->Handoff.clear(rules),this::load);
                }));
        sheet.action("压缩检查点",t.CARD,()->BottomSheet.confirm(ui,"只保留最新健康检查点？",
                "其余检查点与旧对象将永久删除。不会修改你的项目文件。","压缩检查点",true,()->{
                    if(!current())return;
                    Workspaces work=engine.work;
                    mutate("正在压缩检查点",()->work.shadow(new File(kit.projects,name)).compact(),()->{});
                }));
        sheet.action("彻底删除废弃项目",t.RED,this::chooseProject);
        sheet.show();
    }

    private void chooseProject(){
        if(!current())return;
        engine.readOnly("正在读取项目",()->WorkspaceCleanup.projects(kit),names->{
            if(!current())return;
            names.removeIf(engine::projectBusy);
            if(names.isEmpty()){ui.toast("没有可删除的闲置项目");return;}
            BottomSheet.choose(ui,"选择要删除的项目",names,i->{
                String selected=names.get(i);
                BottomSheet.confirm(ui,"删除「"+selected+"」？",
                        "将永久删除"+(kit.shared()?"公共目录":"内部存储")+"中的项目、全部检查点和导入记录。对话记录保留。"
                        +(name.equals(selected)?"完成后将自动切换项目。":""),
                        "继续",true,()->BottomSheet.confirm(ui,"最后确认","无法撤销，请确认已备份「"+selected+"」。",
                                "永久删除项目",true,()->removeProject(selected)));
            });
        });
    }

    private void removeProject(String selected){
        if(!current())return;
        if(engine.s.plan){ui.toast("只出方案时无法删除项目");return;}
        boolean busy=engine.busyNow();
        if(engine.projectBusy(selected)){ui.toast("请先停止项目任务");return;}
        String id=engine.rootKey()+"/"+selected;
        ProjectRules rules=new ProjectRules(new File(kit.projects,selected),false,
                engine.settings.text("rules140/"+id,""));
        if(name.equals(selected))engine.closeEngine();
        Callable<WorkspaceCleanup.Removed> remove=()->WorkspaceCleanup.removeProject(kit,rules,name,busy);
        java.util.function.Consumer<WorkspaceCleanup.Removed> done=result->{
            engine.settings.remove("removeAfterExport/"+id);
            if(name.equals(selected) && kit==engine.kit && name.equals(engine.project))engine.newChat(result.next);
            released(result.bytes);
        };
        if(!name.equals(selected))engine.deleteIdleProject(selected,remove,done);
        else engine.local("正在删除项目",remove,done);
    }
}
