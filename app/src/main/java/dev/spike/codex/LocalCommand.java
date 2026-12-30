package dev.spike.codex;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** One supervised shell, no provider session. The parent owns the control pipe. */
final class LocalCommand implements AutoCloseable {
    static final int LIMIT = 65536;
    private volatile Process child;
    private volatile boolean cancelled;
    static final String SUPERVISOR =
            String.join(
                    "\n",
                    "import ctypes as c,os,select,signal,subprocess,sys,time",
                    "class Filter(c.Structure):"
                        + " _fields_=[('code',c.c_ushort),('jt',c.c_ubyte),('jf',c.c_ubyte),('k',c.c_uint)]",
                    "class Program(c.Structure):"
                        + " _fields_=[('length',c.c_ushort),('filter',c.POINTER(Filter))]",
                    "# ARM64 seccomp. Refuse sockets, socket I/O and io_uring. Do not run if"
                        + " unavailable.",
                    "ops=[Filter(32,0,0,0)]",
                    "for n in"
                        + " (198,200,201,203,206,211,269,425,426,427):ops.extend((Filter(21,0,1,n),Filter(6,0,0,0x50001)))",
                    "ops.append(Filter(6,0,0,0x7fff0000))",
                    "prog=Program(len(ops),(Filter*len(ops))(*ops))",
                    "import shlex,errno",
                    "lib=c.CDLL(None,use_errno=True)",
                    "armed=(os.uname().machine in ('aarch64','arm64') and not lib.prctl(38,1,0,0,0)"
                        + " and not lib.prctl(22,2,c.byref(prog),0,0))",
                    "# Invalid domain/type/protocol cannot create a socket. Only EPERM proves the"
                        + " filter ran.",
                    "armed=armed and lib.syscall(198,-1,-1,-1)==-1 and c.get_errno()==errno.EPERM",
                    "if armed:",
                    " args=[os.environ['PREFIX']+'/bin/bash','--noprofile','--norc','-c',sys.argv[1]]",
                    "else:",
                    " print('离线限制未生效 · 仅可运行单条基础命令',flush=True)",
                    " args=shlex.split(sys.argv[1])",
                    " if not args or args[0] not in"
                        + " ('echo','pwd','ls','wc','head','tail','cat','sort','sleep','date','true','false','env','id','uname','zip','unzip','diff','patch','tar'):sys.exit('仅支持基础命令及微工具')",
                    " if args[0]=='env' and len(args)!=1:sys.exit('仅允许查看环境')",
                    " if args[0] in ('diff','patch','tar'):sys.exit('需要完整离线限制')",
                    " if any(t.startswith('/') or '..' in t.split('/') or '/proc/' in t for t in"
                        + " args[1:]):sys.exit('仅允许项目相对路径')",
                    " if args[0] in ('zip','unzip'):args[0]=os.environ['PREFIX']+'/bin/'+args[0]",
                    " else:args[0]='/system/bin/'+args[0]",
                    "packages=os.environ.pop('PC_LOCAL_PYTHON')",
                    "if armed:os.environ['PYTHONPATH']=packages",
                    "p=subprocess.Popen(args,stdin=subprocess.DEVNULL,start_new_session=True)",
                    "try:",
                    " while p.poll() is None:",
                    "  if select.select([0],[],[],0.1)[0]:break",
                    "finally:",
                    " try:os.killpg(p.pid,signal.SIGKILL)",
                    " except ProcessLookupError:pass",
                    "sys.exit(p.wait())");

    static void scrub(Map<String, String> env) {
        env.keySet()
                .removeIf(
                        k -> {
                            String u = k.toUpperCase(Locale.ROOT);
                            return u.startsWith("CODEX_")
                                    || u.startsWith("OPENAI_")
                                    || u.endsWith("_PROXY")
                                    || u.contains("TOKEN")
                                    || u.contains("SECRET")
                                    || u.contains("AUTH") && !u.startsWith("GIT_AUTHOR_")
                                    || u.contains("PASS")
                                    || u.contains("CREDENTIAL")
                                    || u.endsWith("KEY")
                                    || u.equals("SSH_AUTH_SOCK")
                                    || u.equals("LD_PRELOAD")
                                    || u.equals(ToolchainProbe.ALLOW_SU)
                                    || u.equals("POCKETCODE_SELF_EXE");
                        });
        env.put(ToolchainProbe.NO_SU, "1");
        env.put("PIP_NO_INDEX", "1");
        env.put("NPM_CONFIG_OFFLINE", "true");
        env.put("NPM_CONFIG_USERCONFIG", "/dev/null");
        env.put("GIT_ALLOW_PROTOCOL", "file");
    }

    String run(NativeKit kit, File root, String cmd) throws Exception {
        return run(kit,root,cmd,300);
    }

    String run(NativeKit kit, File root, String cmd,int seconds) throws Exception {
        if (cmd.isEmpty()
                || cmd.length() > 8192
                || Credentials.containsKey(cmd)
                || SingleFile.GIT_TOKEN.matcher(cmd).find()) throw new IOException("命令无效或含疑似密钥");
        kit.prepare();
        File temp = Files.createTempDirectory(kit.temp.toPath(), "local-").toFile();
        try {
            if (cancelled) return "已中止";
            Process p = kit.localShell(root, temp, cmd);
            child = p;
            if (cancelled) close();
            FutureTask<String> read = new FutureTask<>(() -> output(p.getInputStream()));
            Thread reader = new Thread(read, "local-output");
            reader.setDaemon(true);
            reader.start();
            boolean timeout = !p.waitFor(seconds, TimeUnit.SECONDS);
            if (timeout) {
                close();
                if (!p.waitFor(2, TimeUnit.SECONDS)) p.destroyForcibly();
            }
            String tail;
            try {
                tail = read.get(3, TimeUnit.SECONDS);
            } catch (TimeoutException ex) {
                tail = "输出管道已关闭";
            }
            return (timeout ? "超时已停止" : cancelled ? "已中止" : "退出码 " + p.exitValue()) + "\n" + tail;
        } finally {
            Process p = child;
            if (p != null) {
                close();
                if (p.isAlive() && !p.waitFor(2, TimeUnit.SECONDS)) p.destroyForcibly();
                p.getInputStream().close();
            }
            child = null;
            Workspaces.purgeStage(temp);
        }
    }

    static String output(InputStream source) throws IOException {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        boolean truncated = false;
        try (InputStream in = source) {
            while ((n = in.read(buf)) != -1) {
                int count = Math.min(n, LIMIT - data.size());
                data.write(buf, 0, count);
                truncated |= n > count;
            }
        }
        String body =
                SingleFile.GIT_TOKEN
                        .matcher(J.clean(Credentials.redact(data.toString("UTF-8"), "")))
                        .replaceAll("[已隐藏]");
        return body + (truncated ? "\n[输出已截断 · 64 KiB]" : "");
    }

    public void close() {
        cancelled = true;
        Process p = child;
        if (p != null)
            try {
                p.getOutputStream().close();
            } catch (IOException ignored) {
            }
    }
}
