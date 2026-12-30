package dev.spike.codex;

import java.io.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** One bounded chain per user send. The engine owns the queue and the next turn. */
final class StopHook {
    static final int MAX_REPAIRS=2, MAX_FILES=24, TIMEOUT=15, MAX_SECONDS=300;
    private final Set<String> pending=new LinkedHashSet<>();
    int failures;
    private long expires;
    private volatile boolean cancelled;
    private volatile LocalCommand running;
    String error="";
    boolean timedOut, passed;
    private boolean ran;

    private static String diagnostic(String value) {
        String clean=J.clean(Credentials.redact(value,""));
        if(clean.length()<=1500) return clean;
        int start=clean.indexOf("[diagnostics]");
        return SessionState.head(clean,320)+"\n"
                +(start<0?"":SessionState.head(clean.substring(start),650)+"\n")
                +J.tail(clean,start<0?1050:400);
    }

    boolean retry(String detail,boolean timeout) {
        passed=false;
        error=diagnostic(detail);
        timedOut=timeout;
        if (error.isEmpty()) { failures=0; return false; }
        return !cancelled && !timeout && ++failures<=MAX_REPAIRS;
    }

    void stop() {
        cancelled=true;
        LocalCommand job=running;
        if (job!=null) job.close();
    }

    boolean cancelled() { return cancelled; }

    private int remaining() throws IOException {
        long ms=TimeUnit.NANOSECONDS.toMillis(expires-System.nanoTime());
        if (cancelled || ms<=0) throw new IOException("校验超时或已中止");
        return (int)Math.max(1,ms/1000);
    }

    boolean check(NativeKit kit, File root, Set<String> changed, ProjectRules rules) {
        passed=ran=false;
        if (rules.plan || cancelled || failures>MAX_REPAIRS || timedOut) return false;
        expires=System.nanoTime()+TimeUnit.SECONDS.toNanos(rules.timeout);
        try {
            int count=0;
            List<String> javaFiles = new ArrayList<>();
            pending.addAll(changed);
            if (pending.isEmpty() && rules.test.isEmpty()) return retry("",false);
            for (String path:pending) {
                if (!path.matches("(?s).*\\.(py|js|mjs|cjs|java)$")) continue;
                File f=Workspaces.inside(root,path);
                if (f==null || !f.isFile()) continue;
                if (++count>MAX_FILES) return retry("文件过多，自动检查已暂停",true);
                NativeKit.Result result;
                if (path.endsWith(".py"))
                    result=kit.runTimed(root,ToolchainProbe.SAFE,remaining(),"python3","-P","-S","-c",
                            "import sys; p=sys.argv[1]; compile(open(p,'rb').read(),p,'exec')",path);
                else if (path.endsWith(".java")) {
                    if (kit.layer.sdk.active()==null) continue;
                    javaFiles.add(f.getPath());
                    continue;
                } else result=kit.runTimed(root,ToolchainProbe.SAFE,remaining(),"node","--check",f.getPath());
                ran=true;
                if (result.code!=0) return retry(path+"\n"+result.stderr+result.output,false);
            }
            if (!javaFiles.isEmpty()) {
                ran=true;
                NativeKit.Result parsed=kit.parseJava(root,javaFiles,remaining());
                if (parsed.code==3 && parsed.stderr.contains("compiler.err."))
                    return retry(parsed.stderr,false);
                if (parsed.code!=0) return retry("Java 语法检查工具不可用，已暂停",true);
            }
            if (!rules.test.isEmpty()) {
                if (rules.command(rules.test)==ProjectRules.Decision.DENY)
                    return retry("测试命令被项目规则拦截",true);
                try (LocalCommand job=new LocalCommand()) {
                    running=job;
                    ran=true;
                    String output=job.run(kit,root,rules.test,remaining());
                    if (!output.startsWith("退出码 0\n"))
                        return retry(output,output.startsWith("超时")||cancelled);
                } finally { running=null; }
            }
            pending.clear();
            retry("",false);
            passed=ran && !cancelled;
            return false;
        } catch (Exception e) {
            return retry("校验超时或工具不可用，已熔断",true);
        }
    }
}
