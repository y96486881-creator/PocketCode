package dev.spike.codex;

import java.io.*;
import java.util.*;
import java.util.concurrent.Semaphore;

/** Atomic admission. A real directory owns the write lock even with multiple logical bindings. */
final class RunRegistry<T> {
    static final int LIMIT=2;
    static final String FULL="已有两项任务在运行，草稿已保留，请稍后重试";
    static final String CONFLICT="此项目正在使用中。写入需要独占目录，请等任务结束后重试";
    private final Semaphore slots=new Semaphore(LIMIT);
    private final Map<String,Lease<T>> sessions=new LinkedHashMap<>();
    private final Set<String> maintenance=new HashSet<>();
    static final class Lease<T> {
        final T owner;
        final String session, directory, provider;
        final boolean read, task, runtime;
        Lease(T owner,String session,String directory,String provider,boolean read,boolean task,boolean runtime) {
            this.owner=owner;this.session=session;this.directory=directory;this.provider=provider;
            this.read=read;this.task=task;this.runtime=runtime;
        }
    }

    static String directory(File root) {
        try {return root.getCanonicalPath();}
        catch(IOException | SecurityException unavailable){return root.getAbsolutePath();}
    }

    synchronized boolean provider(String id) {
        if(id==null || id.isEmpty())return false;
        for(Lease<T> l:sessions.values())if(id.equals(l.provider))return true;
        return false;
    }

    synchronized boolean conflict(String path,boolean read) {
        if(maintenance.contains(path))return true;
        for(Lease<T> l:sessions.values())
            if(l.runtime || path.equals(l.directory) && !(read && l.read))return true;
        return false;
    }

    synchronized boolean occupied(){return !sessions.isEmpty() || !maintenance.isEmpty();}
    synchronized String reason(String session,String path,boolean read,boolean task,boolean runtime) {
        if(sessions.containsKey(session))return Operation.TURN.reason;
        if(runtime && occupied())return Operation.RUNTIME.reason;
        if(conflict(path,read))return CONFLICT;
        if(task && slots.availablePermits()==0)return FULL;
        return "";
    }
    synchronized String acquire(Lease<T> l) {
        String why=reason(l.session,l.directory,l.read,l.task,l.runtime);
        if(!why.isEmpty())return why;
        if(l.task && !slots.tryAcquire())return FULL;
        sessions.put(l.session,l);
        return "";
    }
    synchronized void release(Lease<T> lease) {
        if(lease!=null && sessions.remove(lease.session,lease) && lease.task)slots.release();
    }
    synchronized T get(String id) {
        Lease<T> l=sessions.get(id);
        return l==null?null:l.owner;
    }
    synchronized List<T> all() {
        List<T> list=new ArrayList<>();
        for(Lease<T> l:sessions.values())list.add(l.owner);
        return list;
    }
    synchronized boolean reserve(String path) {
        return !conflict(path,false) && maintenance.add(path);
    }
    synchronized void unreserve(String path){maintenance.remove(path);}
}
