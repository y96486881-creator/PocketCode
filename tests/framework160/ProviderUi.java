package dev.spike.codex;

import java.util.*;
import android.view.WindowManager;
import static dev.spike.codex.Framework160.ok;

/** Simulated clipboard and window only. No device credentials or network. */
final class ProviderUi {
    private static List<EditText> fields(View root) {
        List<EditText> result=new ArrayList<>();
        for(View v:root.visible())if(v instanceof EditText)result.add((EditText)v);
        return result;
    }
    private static void paste(MainActivity host,View form,EditText url,EditText secret){
        String key=UUID.randomUUID().toString();
        host.clipboard.content=key;
        form.click("粘贴密钥");
        if(!secret.text.equals(key) || !url.text.isEmpty())throw new AssertionError("secret target");
        String where=form==host.messages?"home":"editor";
        ok(form.find("粘贴地址")==null && url.longClick,where+" native address paste only");
        url.setText("https://"+WorkspaceFiles.HOST+"/v1");
        ok(secret.text.equals(key),where+" changing URL preserves entered key");
        host.clipboard.content=url.text;
        form.click("粘贴密钥");
        ok(secret.text.equals(key),where+" invalid clipboard does not erase key");
    }
    static void check(){
        MainActivity host=new MainActivity();
        host.start();
        View home=host.messages;
        List<EditText> first=fields(home);
        ok(home.find("粘贴密钥").parent==first.get(1).getTag()
                && !first.get(1).longClick,"only secret has inline paste");
        paste(host,home,first.get(0),first.get(1));
        ok(first.get(1).masked && !first.get(1).save,"home paste targets and password mask");
        host.editProviderAt(null,-1);
        Dialog dialog=Dialog.active;
        View form=dialog.content;
        List<EditText> basic=fields(form);
        ok(basic.size()==3 && form.find("服务商名称")!=null && form.find("在本机加密保存密钥")!=null,
                "account name address and secret first");
        EditText secret=basic.get(2);
        ok((dialog.window.flags & WindowManager.LayoutParams.FLAG_SECURE)!=0 && secret.masked
                && !secret.save && !secret.longClick && !secret.selectable
                && secret.autofill==View.IMPORTANT_FOR_AUTOFILL_NO,"secure account editor");
        paste(host,form,basic.get(1),secret);
        ok(secret.parent==form.find("粘贴密钥").parent,"account paste targets");
        form.click("高级设置  ＋");
        ok(fields(form).size()>3 && form.find(host.getString(R.string.fetch_models))!=null,
                "reveal provider model options");
        form.click("收起高级设置");
        ok(fields(form).equals(basic) && form.find(host.getString(R.string.fetch_models))==null,
                "collapse advanced options without losing fields");
        secret.setText(UUID.randomUUID().toString());
        dialog.dismiss();
        ok(secret.text.isEmpty() && !host.asking,"dismiss clears account input");
    }
}
