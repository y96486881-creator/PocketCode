package dev.spike.codex;

import java.util.function.Function;
import java.util.function.BiConsumer;

/** Private preferences only. Never consume grants from a project file or imported history. */
final class PermissionDefaults {
    static final int SESSION=0, PROJECT=1, GLOBAL=2;
    static final String[] LABELS={"仅此会话（记住）","本项目默认权限","全局默认权限"};
    private final String[] keys;
    private final Function<String,String> get;
    private final BiConsumer<String,String> put;

    PermissionDefaults(String project,String local,Function<String,String> get,BiConsumer<String,String> put) {
        this.get=get;
        this.put=put;
        keys=new String[]{"access150/chat/"+local,"access150/project/"+project,"access150/global"};
    }

    int level() {
        for (int i=0;i<keys.length;i++) if (!get.apply(keys[i]).isEmpty()) return i;
        return -1;
    }

    Profile resolve(Profile base) {
        int i=level();
        if (i<0 || base==null) return base;
        String[] values=get.apply(keys[i]).split("/",-1);
        if (values.length!=2) return base;
        try {
            return base.options(values[0],base.interactive?values[1]:"never",base.window,base.compactLimit);
        } catch (IllegalArgumentException damaged) {return base;}
    }

    void save(int level,Profile selected) {
        put.accept(keys[level],selected==null?"":selected.scope+"/"+selected.approval);
        if (level!=SESSION && selected!=null) put.accept(keys[SESSION],"");
    }
}
