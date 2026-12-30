package dev.spike.codex;

import java.io.File;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import static dev.spike.codex.ToolchainProbe.*;

/** Read-only readiness check. It cannot promote an SDK slot or execute project code. */
final class QuickProbe {
    private final NativeKit kit;
    private final ToolRunner runner;
    private final File cwd;

    QuickProbe(NativeKit kit, ToolRunner runner, File cwd) {
        this.kit=kit;
        this.runner=runner;
        this.cwd=cwd;
    }

    static Status path(File file, boolean executable) {
        if(file==null || Files.notExists(file.toPath()))return Status.NOT_INSTALLED;
        if(!file.canRead() || executable && !file.canExecute())return Status.BLOCKED;
        return file.isFile() && file.length()>0 ? Status.PASS : Status.FAIL;
    }

    private File script(String name) {
        File slot=kit.layer.active();
        if(name.equals("pytest"))return new File(kit.base,"pytest.zip");
        if(name.startsWith("pip")){
            File manager=new File(slot,"manager/pip/__main__.py");
            return manager.isFile()?manager:new File(slot,"core/pip/pip/__main__.py");
        }
        String cli=name+"-cli.js";
        File manager=new File(slot,"node/lib/node_modules/npm/bin");
        return new File(new File(manager,"npm-cli.js").isFile()?manager:new File(slot,"core/npm/bin"),cli);
    }

    private Row check(String name) {
        long start=System.nanoTime();
        boolean sdk=AndroidSdk.COMMANDS.contains(name)||name.equals("android.jar");
        String source=sdk?SDK:CORE;
        Status status;
        String detail="路径和权限正常";
        if(name.equals("su")){
            status=Status.NOT_INSTALLED;
            for(String path:InspectionClient.SU_PATHS){
                Status candidate=path(new File(path),true);
                if(candidate==Status.PASS){status=Status.PATH_ONLY;break;}
                if(candidate==Status.BLOCKED)status=Status.BLOCKED;
            }
            detail=status==Status.PATH_ONLY?"仅检查路径，未请求提权":"未确认可执行的 su";
            source=EXTERNAL;
        }else if(name.equals("Termux")){
            status=kit.absentTermux()?Status.NOT_INSTALLED:Status.SKIP;
            detail=status==Status.SKIP?"未请求授权，也未执行外部工具":"未安装 Termux";
            source=EXTERNAL;
        }else if(sdk){
            File slot=kit.layer.sdk.active();
            boolean platform=name.equals("android.jar");
            status=slot==null?kit.layer.sdk.status():path(new File(slot,
                    platform?AndroidSdk.PLATFORM:AndroidSdk.BUILD+"/"+name),!platform);
            if(status==Status.PASS){
                status=Status.PATH_ONLY;
                detail="路径和权限正常，构建与验签见深度实测";
            }else detail="SDK 组件不可用";
        }else{
            status=path(new File(kit.bin,name.equals("pytest")?"python3":name),true);
            if(status==Status.PASS){
                if(Arrays.asList("npm","npx","pip","pip3","pytest").contains(name)){
                    status=path(script(name),false);
                    detail="启动脚本与解释器路径";
                }else if(!name.equals("codex-code-mode-host")&&!name.equals("apply_patch")){
                    // Separate reducers avoid sharing mutable row lists between workers.
                    return new ToolchainProbe(runner,null).versionCheck(cwd,name);
                }
            }else detail="可执行文件或访问权限异常";
        }
        return new Row(name,name,source,status,"",(System.nanoTime()-start)/1000000,detail);
    }

    Report run(File project) throws InterruptedException {
        long start=System.nanoTime();
        List<String> names=new ArrayList<>(Arrays.asList("codex","codex-code-mode-host","git","rg","apply_patch"));
        names.addAll(BUILTINS);
        names.addAll(GENERAL);
        names.addAll(AndroidSdk.COMMANDS);
        names.add("android.jar");
        names.add("Termux");
        names.add("su");
        List<Callable<Row>> tasks=new ArrayList<>();
        for(String name:names)tasks.add(()->check(name));
        List<Row> rows=new ArrayList<>();
        ExecutorService pool=Executors.newFixedThreadPool(4);
        try {
            List<Future<Row>> results=pool.invokeAll(tasks,1600,TimeUnit.MILLISECONDS);
            for(int i=0;i<names.size();i++){
                String name=names.get(i);
                try {rows.add(results.get(i).get());}
                catch(ExecutionException | CancellationException unavailable){
                    String source=name.equals("Termux")||name.equals("su")?EXTERNAL:
                            AndroidSdk.COMMANDS.contains(name)||name.equals("android.jar")?SDK:CORE;
                    rows.add(new Row(name,name,source,Status.WARN,"",(System.nanoTime()-start)/1000000,
                            "本次快检超时或无法确认"));
                }
            }
        } finally {
            pool.shutdownNow();
            pool.awaitTermination(120,TimeUnit.MILLISECONDS);
        }
        return new Report(rows,ToolchainProbe.entry(project),false);
    }
}
