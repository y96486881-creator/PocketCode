package dev.spike.codex;

import android.app.*;
import android.content.*;
import android.net.wifi.WifiManager;
import android.os.*;
import java.util.*;
import java.util.concurrent.*;

/** Service lifetime and presentation only. All calls except RunRegistry operations run on main. */
public final class EngineService extends Service {
    final RunRegistry<SessionRunner> runs=new RunRegistry<>();
    final Set<String> deleting=new HashSet<>();
    final List<Runnable> views=new ArrayList<>();
    final Map<String,String> keys=new ConcurrentHashMap<>();
    final ExecutorService archive=Executors.newSingleThreadExecutor();
    private final Set<SessionRunner> foreground=new LinkedHashSet<>(), power=new HashSet<>();
    private PowerManager.WakeLock wake;
    private WifiManager.WifiLock wifi;
    SessionRunner selected;
    int nextAlert=811;

    final class Link extends Binder {
        SessionRunner get(){return selected;}
    }
    @Override public IBinder onBind(Intent intent){return new Link();}
    @Override public void onCreate(){
        super.onCreate();
        wake=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"PocketCode:turn");
        wake.setReferenceCounted(false);
        try {
            WifiManager manager=getApplicationContext().getSystemService(WifiManager.class);
            if(manager!=null) {
                wifi=manager.createWifiLock(Build.VERSION.SDK_INT>=29?WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                        :WifiManager.WIFI_MODE_FULL_HIGH_PERF,"PocketCode:wifi");
                wifi.setReferenceCounted(false);
            }
        } catch(RuntimeException denied){wifi=null;}
        selected=new SessionRunner(this);
        selected.initialize();
    }

    SessionRunner fresh(SessionRunner from){
        SessionRunner next=new SessionRunner(this);
        next.inherit(from);
        bind(next);
        return next;
    }
    void bind(SessionRunner next){
        if(selected==next)return;
        SessionRunner old=selected;
        old.flushDraft();
        selected=next;
        ProviderStore.Entry entry=next.activeProvider();
        if(entry!=null && !entry.id.equals(next.providers.activeId)){
            next.providers.setActive(entry.id);
            next.persistProviders();
        }
        next.settings.put("last",next.local);
        old.retire();
        next.main.post(()->{
            if(selected==next)for(Runnable view:new ArrayList<>(views))view.run();
        });
        next.change();
        refresh();
    }
    void runningRecord(){
        List<String> ids=new ArrayList<>();
        for(SessionRunner runner:runs.all()) if(runner.measure!=null)ids.add(runner.local+runner.scope);
        selected.settings.put("active162",String.join(",",ids));
    }
    String notificationPrefix(){return foreground.size()>1?foreground.size()+" 项任务 · ":"";}
    @Override public int onStartCommand(Intent intent,int flags,int id){
        if(intent!=null && "approve".equals(intent.getAction()))
            for(SessionRunner runner:runs.all())if(runner.approveFromNotification(intent))break;
        if(foreground.isEmpty())stopSelf(id);
        else refresh();
        return START_NOT_STICKY;
    }
    void enter(SessionRunner runner){
        if(foreground.isEmpty()){
            startForegroundService(new Intent(this,EngineService.class));
            startForeground(810,runner.notification(false));
        }
        foreground.add(runner);
        refresh();
    }
    void refresh(){
        if(foreground.isEmpty())return;
        SessionRunner primary=foreground.contains(selected)?selected:foreground.iterator().next();
        try {primary.notes.notify(810,primary.notification(false));}catch(SecurityException denied){}
    }
    void leave(SessionRunner runner){
        if(foreground.remove(runner) && foreground.isEmpty()){
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        } else refresh();
        // Allow a completion callback to start a queued turn or an explicit repair first.
        runner.main.post(runner::retire);
        if(selected!=runner)selected.change();
    }
    boolean awake(){return wake.isHeld();}
    void renew(SessionRunner runner,long millis){
        power.add(runner);
        wake.acquire(millis);
        try {if(wifi!=null && !wifi.isHeld())wifi.acquire();}catch(RuntimeException denied){}
    }
    void releasePower(SessionRunner runner){
        if(!power.remove(runner) || !power.isEmpty())return;
        try {if(wake.isHeld())wake.release();}catch(RuntimeException ignored){}
        try {if(wifi!=null && wifi.isHeld())wifi.release();}catch(RuntimeException ignored){}
    }
    @Override public void onDestroy(){
        Set<SessionRunner> all=new HashSet<>(foreground);
        all.add(selected);
        for(SessionRunner runner:all)runner.destroy();
        archive.shutdown();
        views.clear();
        super.onDestroy();
    }
    static boolean compatible(Profile before,Profile after){return SessionRunner.compatible(before,after);}
}
