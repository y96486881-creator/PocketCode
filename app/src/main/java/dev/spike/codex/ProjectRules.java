package dev.spike.codex;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import org.json.*;

/** Host decisions on original requests. A grant is scoped to one root and never overrides a denial. */
final class ProjectRules {
    enum Decision { ASK, DENY, ACCEPT }
    final String allow,deny,paths,test;
    final boolean plan;
    final int timeout;
    final File root;
    private final List<PathMatcher> blocked=new ArrayList<>();
    private static final Pattern SIMPLE=Pattern.compile("[\\p{L}0-9_+./=@,: -]+");
    ProjectRules(File root,boolean plan,String raw) {
        this.root=root;
        this.plan=plan;
        try {
            JSONObject data=new JSONObject(raw.isEmpty()?"{}":raw);
            allow=J.s(data,"allow"); deny=J.s(data,"deny");
            paths=J.s(data,"paths"); test=J.s(data,"test").trim();
            timeout=data.has("timeout") ? Integer.parseInt(data.optString("timeout","")) : StopHook.TIMEOUT;
            if(timeout<1 || timeout>StopHook.MAX_SECONDS)throw new IllegalArgumentException();
            if (raw.length()>8192 || test.length()>1024) throw new IllegalArgumentException();
            for (String line:paths.split("\n")) {
                String glob=line.trim();
                if (glob.isEmpty()) continue;
                if (glob.length()>180 || glob.startsWith("/") || glob.contains(".."))
                    throw new IllegalArgumentException();
                blocked.add(FileSystems.getDefault().getPathMatcher("glob:"+glob));
                if (glob.startsWith("**/")) blocked.add(FileSystems.getDefault().getPathMatcher("glob:"+glob.substring(3)));
                if (!glob.contains("/")) blocked.add(FileSystems.getDefault().getPathMatcher("glob:**/"+glob));
            }
            for (String prefix:(allow+"\n"+deny).split("\n"))
                if (!prefix.trim().isEmpty() && !simple(prefix.trim())) throw new IllegalArgumentException();
        } catch (Exception bad) {throw new IllegalArgumentException("请检查路径 glob、命令前缀和长度");}
    }

    static String encode(String allow,String deny,String paths,String test) {
        return encode(allow,deny,paths,test,StopHook.TIMEOUT);
    }

    static String encode(String allow,String deny,String paths,String test,int seconds) {
        return J.obj("timeout",seconds,"allow",allow.trim(),"deny",deny.trim(),"paths",paths.trim(),"test",test.trim()).toString();
    }

    boolean protectedMode() { return plan || !paths.isEmpty() || !deny.isEmpty(); }

    String restrictedConfig(Profile cfg) {
        return cfg.toml().replace("shell_snapshot = false",
                "shell_snapshot = false\nhooks = false\nmulti_agent = false");
    }

    boolean writable(String name) {
        if (plan || name==null || name.isEmpty()) return false;
        try {
            String path=WorkspaceFiles.relative(root,name);
            File file=Workspaces.inside(root,path);
            if (file==null || !file.equals(file.getCanonicalFile())) return false;
            return permits(Paths.get(path));
        } catch (Exception e) { return false; }
    }

    boolean permits(Path relative) {
        if (plan || relative.isAbsolute() || relative.startsWith("..")) return false;
        for (PathMatcher glob:blocked)
            for (Path p=relative;p!=null;p=p.getParent()) if (glob.matches(p)) return false;
        return true;
    }

    static boolean simple(String cmd) {
        return !cmd.isEmpty() && cmd.length()<=1024 && SIMPLE.matcher(cmd).matches()
                && !cmd.contains("..") && !cmd.startsWith("/") && !cmd.split(" ")[0].contains("=");
    }

    private static boolean match(String list,String cmd) {
        for (String raw:list.split("\n")) {
            String prefix=raw.trim().replaceAll(" +"," ");
            if (!prefix.isEmpty() && (cmd.equals(prefix)||cmd.startsWith(prefix+" "))) return true;
        }
        return false;
    }

    static String prefix(String command) {
        if (!simple(command)) return "";
        String[] args=command.trim().split(" +");
        if (!args[0].matches("[a-zA-Z0-9_+-]+")) return "";
        if (Arrays.asList("bash","sh","env","su","exec","eval","xargs","source").contains(args[0])) return "";
        return args.length>1 ? args[0]+" "+args[1] : args[0];
    }

    // Only fixed read utilities with literal arguments. No shell expansion, scripts or output flags.
    boolean readOnly(String cmd) {
        if (!simple(cmd)) return false;
        String[] a=cmd.split(" +");
        if (!Arrays.asList("pwd","ls","cat","wc","head","tail","echo","uname","id","true","false").contains(a[0])) return false;
        for (int i=1;i<a.length;i++) {
            String arg=a[i];
            if (arg.startsWith("/") || arg.contains("=") || arg.contains(":")) return false;
            if (arg.startsWith("-") && !arg.matches("-[alnhc0-9]+")) return false;
            if (arg.equals("..") || arg.startsWith(".git/")) return false;
        }
        return true;
    }

    Decision command(String raw) {
        if (raw==null || raw.trim().isEmpty() || !raw.equals(J.clean(raw))) return Decision.DENY;
        if (protectedMode() && !simple(raw.trim())) return Decision.DENY;
        String cmd=raw.trim().replaceAll(" +"," ");
        if (match(deny,cmd)) return Decision.DENY;
        if (plan || !paths.isEmpty()) {
            // Opaque programs can write paths which are absent from argv.
            if (!readOnly(cmd)) return Decision.DENY;
            if (plan) return Decision.ACCEPT;
        }
        if (!deny.isEmpty() && (cmd.split(" ")[0].contains("/") || prefix(cmd).isEmpty()))
            return Decision.DENY;
        if (simple(cmd) && !prefix(cmd).isEmpty() && match(allow,cmd)) return Decision.ACCEPT;
        return Decision.ASK;
    }

    Decision approval(SessionState.Approval a,List<SessionState.Patch> patches) {
        if (a.method.contains("fileChange")) {
            if (plan || patches.isEmpty() || patches.size()>=80) return Decision.DENY;
            for (SessionState.Patch p:patches)
                if (!p.complete || !writable(p.path) || p.diff.isEmpty()
                        || !p.move.isEmpty() && !writable(p.move)) return Decision.DENY;
            return Decision.ASK;
        }
        if (!a.method.equals("item/commandExecution/requestApproval")
                || !root.getAbsolutePath().equals(a.cwd) || !a.literal)
            return protectedMode()?Decision.DENY:Decision.ASK;
        return command(a.command);
    }

    Decision decide(SessionState.Approval request,List<SessionState.Patch> patches,String grantedTurn) {
        Decision d=approval(request,patches);
        if (d!=Decision.ASK || plan || grantedTurn.isEmpty() || !grantedTurn.equals(request.turn)) return d;
        if (!request.method.equals("item/commandExecution/requestApproval")
                && !request.method.equals("item/fileChange/requestApproval")) return d;
        return Decision.ACCEPT;
    }

    Profile profile(Profile base, boolean oracle) {
        if (oracle) base=base.withEffort("xhigh");
        if (!protectedMode()) return base;
        // A workspace-write sandbox may apply patches without emitting an approval RPC.
        return new Profile(base.base,base.model,base.effort,true,"read-only",base.websocket,
                base.providerId,base.providerName,base.discovery,base.retry,base.liveSearch,
                false,false,"untrusted",base.window,base.compactLimit,base.fastMode,base.imageGeneration);
    }
}
