package dev.spike.codex;

import android.content.DialogInterface;
import android.view.*;
import android.widget.*;

/** Each recycled row binds both its selection and its secondary text. */
final class SheetChoices extends ListView {
    SheetChoices(BottomSheet sheet, String[] names, DialogInterface.OnClickListener pick,
            boolean[] checked, DialogInterface.OnMultiChoiceClickListener toggle) {
        super(sheet.ui);
        MainActivity ui = sheet.ui;
        ThemeTokens t = sheet.t;
        setDivider(new android.graphics.drawable.ColorDrawable(0));
        setDividerHeight(ui.dp(7));
        setSelector(ui.shape(t.ACCENTBG,t.radiusCard,0));
        setAdapter(new BaseAdapter() {
            public int getCount() { return names.length; }
            public String getItem(int i) { return names[i]; }
            public long getItemId(int i) { return i; }
            public View getView(int i, View recycled, ViewGroup parent) {
                LinearLayout card=(LinearLayout)recycled;
                if(card==null) {
                    card=ui.row();
                    ui.pad(card,t.inset,t.inset);
                    LinearLayout info=ui.col();
                    ui.weight(card,info);
                    info.addView(ui.label("",15,t.TEXT,true));
                    TextView sub=ui.label("",12,t.MUTED,false);
                    sub.setPadding(0,ui.dp(4),0,0);
                    info.addView(sub);
                    TextView mark=ui.label("",17,t.accentInk,true);
                    mark.setGravity(Gravity.CENTER);
                    card.addView(mark,ui.lp(28,32));
                }
                String raw=names[i].trim();
                boolean selected=checked!=null?checked[i]:raw.startsWith("✓");
                String[] parts=raw.replaceFirst("^✓ *","").split("\n",2);
                LinearLayout info=(LinearLayout)card.getChildAt(0);
                TextView name=(TextView)info.getChildAt(0), sub=(TextView)info.getChildAt(1);
                name.setText(parts[0]);
                name.setTextColor(selected?t.accentInk:t.TEXT);
                sub.setText(parts.length>1 ? parts[1] : detail(parts[0],checked!=null,selected));
                sub.setVisibility(sub.length()==0?GONE:VISIBLE);
                ((TextView)card.getChildAt(1)).setText(selected?"✓":checked!=null?"○":"›");
                card.setActivated(selected);
                card.setBackground(ui.shape(selected?t.ACCENTBG:t.CARD,t.radiusCard,selected?t.accentInk:t.LINE));
                return card;
            }
        });
        setOnItemClickListener((parent,v,i,id)->{
            if (checked == null) {
                sheet.dismiss();
                pick.onClick(sheet,i);
            } else {
                checked[i]=!checked[i];
                ((BaseAdapter)getAdapter()).notifyDataSetChanged();
                toggle.onClick(sheet,i,checked[i]);
            }
        });
    }

    static String detail(String name,boolean multi,boolean selected) {
        if(multi)return selected?"已选择 · 点按取消":"点按加入选择";
        if(selected)return "当前选择";
        if(name.equals("重命名对话"))return "更改历史列表中的标题";
        if(name.equals("取消置顶"))return "恢复按时间排序";
        if(name.startsWith("置顶"))return "移到列表顶部";
        if(name.equals("导出对话文档"))return "生成 Markdown 文档";
        if(name.startsWith("删除对话"))return "删除本地历史记录，无法撤销";
        if(name.startsWith("编辑服务商"))return "连接地址、模型与默认权限";
        if(name.startsWith("测速并"))return "向当前服务商请求模型列表";
        if(name.startsWith("复制为新配置"))return "新建一份独立的连接设置";
        if(name.startsWith("删除服务商"))return "同时移除本机保存的密钥";
        if(name.startsWith("按文件"))return "逐项检查本轮修改";
        if(name.startsWith("回到本轮"))return "恢复检查点并编辑原提问";
        if(name.contains("下载") || name.contains("Download"))return "保存到本机下载目录";
        if(name.contains("分享"))return "选择接收应用";
        if(name.contains("另存"))return "使用系统文件选择器";
        if(name.contains("预览") || name.contains("查看文本"))return "在应用内打开文件";
        if(name.contains("安装 APK"))return "交给系统确认安装";
        if(name.contains("检查点"))return "管理项目快照";
        if(name.contains("分叉"))return "保留原对话记录";
        return "";
    }
}
