package dev.spike.codex;

import java.util.regex.*;

/** Clipboard parsing is explicit, local and read only. Never echo invalid input. */
final class Credentials {
    static final Pattern KEY=Pattern.compile("(?i)(?<![A-Za-z0-9_])sk-[A-Za-z0-9._-]{4,}");
    static final Pattern URL=Pattern.compile("(?i)https?://[^\\s\\\"'<>，,；;]+");
    static boolean containsKey(String text){return KEY.matcher(text).find();}
    static String redact(String text,String key){
        if(key!=null&&!key.isEmpty())text=text.replace(key,"[已隐藏]");
        return KEY.matcher(text).replaceAll("[已隐藏]");
    }
    static String extract(String clip,boolean secret){
        String value=clip.trim();
        if(value.isEmpty()||value.length()>32768)throw new IllegalArgumentException("剪贴板为空或过长");
        Matcher m=(secret?KEY:URL).matcher(value);
        if(m.find()){
            value=m.group();
            if(m.find())throw new IllegalArgumentException("发现多个候选值，请单独复制目标字段");
        }else if(!secret||URL.matcher(value).find()||!Profile.keyOk(value))throw new IllegalArgumentException("未识别到对应字段");
        if(secret){if(!Profile.keyOk(value))throw new IllegalArgumentException("密钥格式有误");return value;}
        return new Profile(value,"check","default",true,false,false).base;
    }
    private Credentials(){}
}
