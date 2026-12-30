package dev.spike.codex;
import java.util.*;
import java.util.concurrent.*;
import java.io.*;
import org.json.*;

public final class SmokeConcurrency {
    static final Set<String> names=new LinkedHashSet<>();
    static void ok(boolean value,String label){if(!value||!names.add(label))throw new AssertionError(label);}
    static RunRegistry.Lease<String> task(String session,String project,boolean plan){
        return new RunRegistry.Lease<>(session,session,project,"provider-"+session,plan,true,false);
    }
    public static void main(String[] args)throws Exception{
        RunRegistry<String> runs=new RunRegistry<>();
        RunRegistry.Lease<String> a=task("A","alpha",false),b=task("B","beta",false),
                c=task("C","gamma",false),runtime=new RunRegistry.Lease<>("tool","tool","root","",false,false,true);
        ok(runs.acquire(a).isEmpty(),"first actor");
        ok(!runs.acquire(task("A","beta",false)).isEmpty(),"same session rejected");
        ok(!runs.acquire(task("D","alpha",false)).isEmpty(),"second writer rejected");
        ok(!runs.acquire(task("D","alpha",true)).isEmpty(),"no read under writer");
        ok(runs.provider("provider-A") && !runs.provider("idle")&&!runs.provider(null),"provider lock by id");
        ok(runs.get("A").equals("A")&&runs.get("B")==null,"runner routing");
        for(Operation action:List.of(Operation.BROWSE,Operation.EXPORT,Operation.HISTORY,Operation.NEXT,Operation.DRAFT))
            ok(action.blocked(runs,"A","alpha",false,true).isEmpty(),"non destructive "+action);
        for(Operation action:List.of(Operation.WRITE,Operation.REVERT,Operation.STORAGE))
            ok(!action.blocked(runs,"B","alpha",false,false).isEmpty()
                    && action.blocked(runs,"B","beta",false,false).isEmpty(),"only matching directory "+action);
        ok(Operation.DELETE.blocked(runs,"B","alpha",false,false).isEmpty() &&
                !Operation.DELETE.blocked(runs,"A","beta",false,false).isEmpty(),"delete by target session");
        ok(!runs.acquire(runtime).isEmpty(),"shared toolchain blocked");
        ok(runs.acquire(b).isEmpty()&&runs.all().equals(List.of("A","B")),"two projects active");
        ok(RunRegistry.FULL.equals(runs.acquire(c)),"third preserves draft");
        ok(runs.reserve("idle")&&!runs.reserve("alpha"),"idle cleanup while full");
        runs.unreserve("idle");
        runs.release(task("A","alpha",false));
        ok(runs.all().size()==2,"stale token cannot free current slot");
        runs.release(a);runs.release(a);
        ok(runs.get("B").equals("B")&&runs.acquire(c).isEmpty()&&!runs.acquire(a).isEmpty(),"single release and permit balance");
        runs.release(b);runs.release(c);
        ok(runs.acquire(runtime).isEmpty() && !runs.acquire(a).isEmpty(),"install excludes new task");
        runs.release(runtime);
        a=task("first","shared",true);b=task("second","shared",true);
        ok(runs.acquire(a).isEmpty()&&runs.acquire(b).isEmpty(),"shared Plan readers");
        runs.release(a);runs.release(b);
        ok(runs.reserve("alpha")&&!runs.acquire(task("X","alpha",false)).isEmpty(),"background maintenance excludes turn");
        runs.unreserve("alpha");
        ok(RunRegistry.directory(new File("work/../work")).equals(RunRegistry.directory(new File("work"))),"same canonical directory");
        Object alpha=ShadowGit.lockFor(new File("alpha"));
        ok(alpha==ShadowGit.lockFor(new File("other/../alpha")) && alpha!=ShadowGit.lockFor(new File("beta")),
                "ShadowGit lock follows canonical directory");
        ExecutorService pool=Executors.newFixedThreadPool(8);
        try {
            for(int round=0;round<40;round++){
                List<RunRegistry.Lease<String>> admitted=Collections.synchronizedList(new ArrayList<>());
                CyclicBarrier ready=new CyclicBarrier(8);
                List<Future<?>> futures=new ArrayList<>();
                for(int i=0;i<8;i++){
                    RunRegistry.Lease<String> l=task(""+i,"root"+(i%2),false);
                    futures.add(pool.submit(()->{ready.await(5,TimeUnit.SECONDS);if(runs.acquire(l).isEmpty())admitted.add(l);return null;}));
                }
                for(Future<?> future:futures)future.get();
                if(admitted.size()!=2||admitted.get(0).directory.equals(admitted.get(1).directory))throw new AssertionError();
                for(RunRegistry.Lease<String> l:admitted)runs.release(l);
            }
            ok(!runs.occupied(),"40 races x 8 concurrent admissions");
        } finally{pool.shutdownNow();}
        List<String> one=new ArrayList<>(),two=new ArrayList<>();
        RpcPeer left=new RpcPeer(one::add,(i,m,p)->{},"same"),right=new RpcPeer(two::add,(i,m,p)->{},"same");
        left.reply(0,J.obj("answer","A"));right.reply(0,J.obj("answer","B"));
        ok(one.size()==1&&two.size()==1&&one.get(0).contains("A")&&two.get(0).contains("B"),"RPC ids independent");
        System.out.println(J.obj("checks",names.size(),"names",new JSONArray(names),"providerTraffic",false));
    }
}
