package dev.spike.codex;

import android.app.*;
import android.content.pm.*;
import android.graphics.*;
import android.os.Build;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import org.json.*;
import static dev.spike.codex.InspectionPolicy.*;

/** Local, explicit one-session controls. Only an explicit attach copies observations to the draft. */
final class InspectionPanel {
    private final MainActivity ui;
    private final SessionRunner engine;
    private final String session,project,apkPath;
    private final String suggestedPackage;
    private boolean temporary;
    private InspectionClient client;
    private final BottomSheet dialog;
    private final TextView layout;
    private final Button raw,numbered;
    private final EditText target,value;
    private final TextView status;
    private final LinearLayout actions,nodes;
    private final ImageView picture;
    private final Button start,attach;
    private boolean closed,busy,fused;
    private JSONObject page;
    private byte[] image;
    private boolean marked;

    static String[] candidate(SessionRunner e,File root,long since) {
        File[] files=new File(root,"out").listFiles();
        if(files==null)return null;
        Arrays.sort(files,Comparator.comparingLong(File::lastModified).reversed());
        for(File f:files) {
            if(f.lastModified()<since || !f.getName().endsWith(".apk"))continue;
            try {
                String rel="out/"+f.getName();
                File apk=ApkFile.checked(root,rel,"r");
                PackageInfo pkg=e.getPackageManager().getPackageArchiveInfo(apk.getPath(),0);
                if(pkg!=null&&allowed(pkg.packageName) && pkg.applicationInfo!=null
                        && (preview(pkg.packageName)||(pkg.applicationInfo.flags&ApplicationInfo.FLAG_DEBUGGABLE)!=0))
                    return new String[]{rel,pkg.packageName};
            }catch(Exception ignored){}
        }
        return null;
    }

    InspectionPanel(MainActivity activity,String[] suggestion) {
        ui=activity;engine=ui.engine;session=engine.local;project=engine.projectKey();
        apkPath=suggestion==null?"":suggestion[0];
        suggestedPackage=suggestion==null?"":suggestion[1];
        dialog=new BottomSheet(ui,"离屏 UI 自检","立即停止",true);
        dialog.exit.setOnClickListener(v->stop());
        LinearLayout body=dialog.body;
        TextView note=ui.label("仅检查独立测试包。先读控件树，点原图或编号框查看画面。退到后台即停止。",13,ui.tokens.MUTED,false);
        ui.pad(note,12,10);
        note.setBackground(ui.shape(ui.tokens.BLUEBG,ui.tokens.radiusSmall,0));
        note.setTextColor(ui.tokens.BLUE);
        body.addView(note);
        ui.spacer(body,14);
        body.addView(ui.label("独立测试包",14,ui.tokens.TEXT,true));
        ui.spacer(body,6);
        target=field(body,"包名，例如 dev.spike.codex.preview161");
        if(suggestion!=null)button(body,"临时安装并自检 · "+apkPath,()->{
            if(client!=null && page!=null)return;
            BottomSheet.confirm(ui,"临时安装测试包？",suggestedPackage+" 将通过 Root 安装，仅本次有效。退出后自动卸载。已有同名包不会被覆盖或卸载。",
                    "安装并自检",false,()->{
                        if(!current()||busy||page!=null)return;
                        target.setText(suggestedPackage);
                        temporary=true;
                        try {launch();} finally {temporary=false;}
                    });
        });
        if(suggestion!=null)target.setText(suggestion[1]);
        ui.spacer(body,12);
        start=button(body,"授权并启动离屏自检",this::launch);
        start.setBackground(ui.shape(ui.tokens.accentInk,ui.tokens.radiusSmall,0));
        start.setTextColor(ui.tokens.BG);
        ui.spacer(body,10);
        status=ui.label("",13,ui.tokens.TEXT,false);
        status.setTextIsSelectable(true);
        body.addView(status);
        ui.spacer(body,8);
        LinearLayout line=ui.row();
        line.setBackground(ui.shape(ui.tokens.CARD,ui.tokens.radiusCard,ui.tokens.LINE));
        ui.pad(line,4,4);
        body.addView(line);
        raw=make("原图",()->select(false));
        numbered=make("SoM 编号框",()->select(true));
        ui.weight(line,raw);
        line.addView(new View(ui),ui.lp(6,1));
        ui.weight(line,numbered);
        styleSelection();
        ui.spacer(body,8);
        layout=ui.label("",13,ui.tokens.BLUE,true);
        ui.pad(layout,12,10);
        body.addView(layout);
        preflight(null);
        actions=ui.col();
        actions.setVisibility(View.GONE);
        body.addView(actions);
        button(actions,"更新控件树",()->work(client::tree));
        picture=new ImageView(ui);picture.setAdjustViewBounds(true);
        picture.setMaxHeight(ui.dp(325));
        picture.setBackground(ui.shape(ui.tokens.CARD,ui.tokens.radiusCard,ui.tokens.LINE));
        picture.setClipToOutline(true);
        actions.addView(picture,new LinearLayout.LayoutParams(-1,-2));
        attach=button(actions,"将当前观测附入草稿",this::attach);
        value=field(actions,"测试文字 · 先点击输入框，再写入");
        nodes=ui.col();actions.addView(nodes);
        dialog.setOnDismissListener(d->stop());
        dialog.show();
    }

    private void select(boolean som) {
        image=null;
        picture.setImageDrawable(null);
        marked=som;
        styleSelection();
        if(page!=null) capture(som);
    }
    private void styleSelection() {
        for(Button b:new Button[]{raw,numbered}) {
            boolean selected=image!=null && (b==numbered)==marked;
            b.setSelected(selected);
            b.setTextColor(selected?ui.tokens.BG:ui.tokens.mutedInk);
            b.setBackground(ui.shape(selected?ui.tokens.accentInk:ui.tokens.CARD,ui.tokens.radiusSmall,0));
        }
    }
    private void preflight(JSONArray issues) {
        boolean warn=issues!=null && issues.length()>0;
        layout.setTextColor(warn?ui.tokens.AMBER:ui.tokens.BLUE);
        layout.setBackground(ui.shape(warn?ui.tokens.CARD:ui.tokens.BLUEBG,ui.tokens.radiusSmall,0));
        StringBuilder line=new StringBuilder("本地布局预检  ·  ");
        if(issues==null) line.append("等待启动");
        else if(!warn) line.append("未发现越界、截断或重叠");
        else {
            line.append(issues.length()).append(" 处疑点");
            for(int i=0;i<issues.length();i++)line.append("\n").append(issues.optString(i));
        }
        layout.setText(line.toString());
    }

    private EditText field(LinearLayout parent,String hint) {
        EditText e=new EditText(ui);e.setSingleLine();e.setHint(hint);e.setTextSize(14);
        ui.styleField(e);
        e.setShowSoftInputOnFocus(false);
        e.setOnClickListener(v->{
            e.setShowSoftInputOnFocus(true);
            ui.getSystemService(android.view.inputmethod.InputMethodManager.class).showSoftInput(e,0);
        });
        parent.addView(e);
        return e;
    }
    private Button make(String label,Runnable job) {
        Button b=new Button(ui);b.setAllCaps(false);b.setText(label);
        b.setTextColor(ui.tokens.accentInk);
        b.setTextSize(14);b.setMinHeight(ui.dp(46));
        b.setStateListAnimator(null);
        b.setBackground(ui.shape(ui.tokens.CARD,ui.tokens.radiusSmall,ui.tokens.LINE));
        ui.ripple(b,ui.tokens.radiusSmall);
        b.setOnClickListener(v->{if(!busy&&current())job.run();});
        return b;
    }
    private Button button(LinearLayout parent,String label,Runnable job) {
        Button b=make(label,job);
        parent.addView(b);
        ui.spacer(parent,6);
        return b;
    }
    boolean current() {
        return !closed && ui.live() && engine==ui.engine && session.equals(engine.local)
                && project.equals(engine.projectKey()) && engine.page==null && !engine.busyNow();
    }
    void stop(){
        if(closed)return;
        closed=true;
        if(client!=null)client.close();
        image=null;page=null;
        if(dialog.isShowing())dialog.dismiss();
    }

    private void launch() {
        String pkg=target.getText().toString().trim();
        if(Build.VERSION.SDK_INT<34 || Build.VERSION.SDK_INT>36){status.setText("仅支持 Android 14–16");return;}
        if(!allowed(pkg)||pkg.equals(ui.getPackageName())){status.setText("已拦截。请使用独立 .preview 或 .uitest 调试包");return;}
        RootGate gate=RootGate.current(engine);
        if(gate.step!=RootGate.Step.READY){status.setText(gate.reason());return;}
        ProjectRules rules=engine.rules();
        if(rules.plan || rules.command("su")==ProjectRules.Decision.DENY
                || rules.command("app_process")==ProjectRules.Decision.DENY){
            status.setText("当前项目规则限制高权限自检");return;
        }
        if(client!=null)client.close();
        client=new InspectionClient();
        fused=false;
        start.setEnabled(false);target.setEnabled(false);
        String base=ui.getApplicationInfo().sourceDir;
        if(temporary)temporaryLaunch(base,pkg,rules);
        else work(()->client.start(base,pkg));
    }

    private void temporaryLaunch(String base,String pkg,ProjectRules rules){
        if(!pkg.equals(suggestedPackage) || !rules.writable(apkPath)
                || rules.command("pm install")==ProjectRules.Decision.DENY
                || rules.command("pm uninstall")==ProjectRules.Decision.DENY){
            client.close();
            start.setEnabled(true);target.setEnabled(true);
            status.setText("项目规则不允许临时安装或卸载");return;
        }
        NativeKit kit=engine.kit;
        String name=engine.project;
        Set<String> keys=engine.exportKeys();
        InspectionClient owner=client;
        work(()->{
            File root=kit.project(name);
            ApkFile.checked(root,apkPath,"r");
            File snapshot=SingleFile.snapshot(root,kit.temp,apkPath,keys);
            try {
                PackageInfo info=engine.getPackageManager().getPackageArchiveInfo(snapshot.getPath(),0);
                if(info==null || !pkg.equals(info.packageName) || info.applicationInfo==null
                        || (!preview(pkg) && (info.applicationInfo.flags&ApplicationInfo.FLAG_DEBUGGABLE)==0))
                    throw new SecurityException();
                owner.install(snapshot,pkg);
                return owner.start(base,pkg);
            } finally {Workspaces.purgeStage(snapshot.getParentFile());}
        });
    }

    interface Task {JSONObject run() throws Exception;}
    private void work(Task task) {
        if(!current()||busy)return;
        busy=true;
        status.setText("正在核对目标窗口与画面…");
        engine.net.execute(()->{
            try {
                JSONObject result=task.run();
                ui.runOnUiThread(()->{
                    busy=false;
                    if(!current()){stop();return;}
                    if(result.has("image")){
                        byte[] data=android.util.Base64.decode(J.s(result,"image"),android.util.Base64.NO_WRAP);
                        if(data.length>LIMIT || !J.s(result,"hash").equals(J.s(page,"hash"))){
                            status.setText("页面已变化，请更新控件树再截图");return;
                        }
                        marked=result.optBoolean("som");
                        image=data;
                        styleSelection();
                        picture.setImageBitmap(BitmapFactory.decodeByteArray(data,0,data.length));
                        status.setText((marked?"SoM":"原图")+" · "+data.length+" B · "+WARNING);
                    }else render(result);
                });
            } catch(Exception error){
                client.close();
                ui.runOnUiThread(()->{
                    busy=false;
                    if(!current()){stop();return;}
                    page=null;image=null;styleSelection();preflight(null);
                    picture.setImageDrawable(null);
                    nodes.removeAllViews();
                    actions.setVisibility(View.GONE);
                    target.setEnabled(true);start.setEnabled(true);
                    status.setText(error instanceof TemporaryApk.AlreadyInstalled?"同名包已存在，未修改。可直接启动已安装的测试包。":
                            error instanceof SecurityException?"已拦截，检查独立包、节点与窗口归属":"启动或取样失败，已停止。请核对安装、授权和系统支持");
                });
            }
        });
    }
    private void capture(boolean som){work(()->client.frame(som));}
    private void render(JSONObject result) {
        page=result;image=null;styleSelection();picture.setImageDrawable(null);
        actions.setVisibility(View.VISIBLE);nodes.removeAllViews();
        JSONArray list=J.array(result,"nodes");
        String code=J.s(result,"status");
        fused|="FUSED".equals(code);
        String state=fused?"连续两次无变化，操作已熔断":code.equals("UNCHANGED")?"未检测到变化":"已稳定";
        preflight(J.array(result,"layout"));
        status.setText(state+" · 屏幕 "+result.optInt("displayId")+" · "+list.length()+" 个节点\n"
                +WARNING);
        // Capturing pixels is always an explicit tap, including after actions.
        for(int i=0;i<list.length();i++){
            JSONObject n=list.optJSONObject(i);
            int index=i+1;
            String label="#"+index+" "+SessionState.head(J.s(n,"text"),55);
            if(!fused && n.optBoolean("click"))button(nodes,"点击 "+label,()->work(()->client.action(index,J.s(result,"hash"),null)));
            else if(!J.s(n,"text").isEmpty())nodes.addView(ui.label(label,14,ui.tokens.TEXT,false));
            if(!fused && n.optBoolean("edit")&&n.optBoolean("focus"))
                button(nodes,"写入 #"+index,()->{
                    String text=value.getText().toString();
                    if(text.length()>256){ui.toast("测试文字最多 256 个字符");return;}
                    work(()->client.action(index,J.s(result,"hash"),text));
                });
        }
    }
    private void attach(){
        if(!current()||page==null||!ui.allow(Operation.DRAFT))return;
        if(engine.draft.trim().startsWith("!") || engine.draft.trim().startsWith("/")){
            ui.toast("请先清空草稿里的命令，再添加不可信观测");return;
        }
        if(image!=null&&engine.pendingImages.size()>=4){ui.toast("图片附件已满");return;}
        String summary=WARNING+"\n"+(image==null?"仅控件树":marked?"SoM 编号图":"原图")+"\n"
                +page.toString();
        String safe=engine.safeText(summary.replace("@","\\u0040"));
        if(safe.length()+engine.draft.length()>31500){ui.toast("请先缩短草稿");return;}
        try {
            if(image!=null) {
                File dir=NativeKit.dir(new File(engine.kit.temp,"imgs"));
                File dst=new File(dir,"img-inspect-"+UUID.randomUUID()+".webp");
                if(!dst.createNewFile())throw new IOException();
                try(FileOutputStream stream=new FileOutputStream(dst)){stream.write(image);}
                catch(IOException fail){dst.delete();throw fail;}
                engine.pendingImages.add(dst.getCanonicalPath());
            }
            ui.appendInspection(safe);
            stop();
        } catch(IOException e){ui.toast("无法保存图片");}
    }
}
