package dev.spike.codex;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.*;

/** Install a non-executable Bash startup file in private storage. Runs after
 * native approval in the original sandbox, before Codex sees any tool output. */
final class ToolSwap {
    private ToolSwap() {}
    static final long TOTAL=128L<<20, AGE=7L*86400000;
    static File logs(File temp){ return new File(temp,"tool-logs"); }

    // lockf in filter.py and FileChannel both use POSIX record locks.
    static synchronized long maintain(File temp,boolean clear) throws IOException {
        File root=logs(temp);
        if(!root.exists())return 0;
        if(!root.equals(root.getCanonicalFile()))throw new IOException("日志目录异常");
        try(FileChannel guard=FileChannel.open(new File(root,".rotation").toPath(),
                StandardOpenOption.CREATE,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
            FileLock lease=guard.lock()) {
            List<File> logs=new ArrayList<>();
            long total=0;
            File[] dirs=root.listFiles();
            if(dirs==null)throw new IOException("无法读取日志目录");
            for(File d:dirs){
                if(!d.getName().matches("[a-f0-9]{32}") || !Files.isDirectory(d.toPath(),LinkOption.NOFOLLOW_LINKS))continue;
                File[] files=d.listFiles();
                if(files==null)continue;
                for(File f:files)if(f.getName().matches("tool-[a-zA-Z0-9_-]+[.]log")
                        && Files.isRegularFile(f.toPath(),LinkOption.NOFOLLOW_LINKS)){
                    total+=f.length();
                    logs.add(f);
                }
            }
            long before=total, expiry=System.currentTimeMillis()-AGE;
            logs.sort(Comparator.comparingLong(File::lastModified));
            for(File f:logs) {
                if(!clear && total<=TOTAL && f.lastModified()>=expiry) break;
                try(FileChannel file=FileChannel.open(f.toPath(),StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
                    FileLock lock=file.tryLock()){
                    if(lock==null)continue;
                    long size=file.size();
                    if(Files.deleteIfExists(f.toPath())) total-=size;
                } catch(OverlappingFileLockException | NoSuchFileException active) { /* in use */ }
            }
            return clear?before-total:total;
        }
    }


    static File install(NativeKit kit, String slot) throws IOException {
        if (!slot.matches("[a-f0-9]{32}")) throw new IOException("输出目录标识无效");
        File dir = RuntimeLayer.privateDir(new File(logs(kit.temp),slot));
        File script = new File(dir,"filter.py");
        File start = new File(dir,"bash-env");
        NativeKit.putIfChanged(script, FILTER.getBytes(StandardCharsets.UTF_8));
        // Only intercept a top-level -c. Children and user scripts inherit no startup override.
        String env = "unset BASH_ENV\n"
                + "if [[ -n $BASH_EXECUTION_STRING && ! -t 0 ]]; then\n"
                + "  file=${BASH_SOURCE[0]}\n"
                + "  dir=${file%/*}\n"
                + "  export PC_CHILD_PATH=\"$PYTHONPATH\" PYTHONPATH=\"$PREFIX/py-extensions\"\n"
                + "  exec \"$PREFIX/bin/python3\" -P -S \"$dir/filter.py\" \"$dir\" \"$PREFIX/bin/bash\" \"$BASH_EXECUTION_STRING\"\n"
                + "fi\n";
        NativeKit.putIfChanged(start,env.getBytes(StandardCharsets.UTF_8));
        return start;
    }

    static String config(NativeKit kit, File home) throws IOException {
        return "\n[shell_environment_policy.set]\nBASH_ENV = "
                + Registry.quote(install(kit,home.getName()).getPath()) + "\n";
    }

    // A bounded preview in RAM, an exclusive private file only after overflow.
    // The reader drains both streams even if writing the full log fails.
    private static final String FILTER = String.join("\n",
            "# Run inside the original shell's sandbox. Do not change approval or transport.",
            "import os, sys, re, subprocess, tempfile, collections",
            "directory, bash, command = sys.argv[1:]",
            "os.environ['PYTHONPATH'] = os.environ.pop('PC_CHILD_PATH', '')",
            "import fcntl, time, stat",
            "root = os.path.dirname(directory)",
            "def append_log(file, block):",
            "    # Serialize only the space check and write. Keep a lock on this writer until close.",
            "    with open(os.path.join(root,'.rotation'),'a',opener=lambda p,f: os.open(p,f|os.O_NOFOLLOW,0o600)) as guard:",
            "        fcntl.lockf(guard,fcntl.LOCK_EX)",
            "        logs = []",
            "        size = len(block)",
            "        for folder in os.scandir(root):",
            "            if not folder.is_dir(follow_symlinks=False) or not re.fullmatch('[a-f0-9]{32}',folder.name): continue",
            "            for entry in os.scandir(folder.path):",
            "                if not re.fullmatch('tool-[a-zA-Z0-9_-]+[.]log',entry.name): continue",
            "                try: info = entry.stat(follow_symlinks=False)",
            "                except FileNotFoundError: continue",
            "                if not stat.S_ISREG(info.st_mode): continue",
            "                size += info.st_size",
            "                if file is None or entry.path != file.name: logs.append((info.st_mtime,entry.path,info.st_size))",
            "        expiry = time.time() - 7*86400",
            "        for modified,path,n in sorted(logs):",
            "            if size <= 128*1024*1024 and modified >= expiry: break",
            "            try:",
            "                with open(path,'r+b',opener=lambda p,f: os.open(p,f|os.O_NOFOLLOW)) as prior:",
            "                    fcntl.lockf(prior,fcntl.LOCK_EX | fcntl.LOCK_NB)",
            "                    os.unlink(path)",
            "                    size -= n",
            "            except OSError: pass",
            "        if size > 128*1024*1024: raise OSError()",
            "        if file is None:",
            "            file = tempfile.NamedTemporaryFile(mode='w+b',dir=directory,prefix='tool-',suffix='.log',delete=False)",
            "            fcntl.lockf(file,fcntl.LOCK_EX)",
            "        try:",
            "            file.write(block)",
            "            file.flush()",
            "            return file",
            "        except OSError:",
            "            file.close()",
            "            os.unlink(file.name)",
            "            raise",
            "stream = sys.stdout.buffer",
            "child = subprocess.Popen([bash,'--noprofile','--norc','-c',command],",
            "                         stdout=subprocess.PIPE, stderr=subprocess.STDOUT)",
            "limit, lines = 12288, 240",
            "head, tail = 2560, 2560",
            "prefix = bytearray()",
            "end = bytearray()",
            "total = count = emitted = 0",
            "file = None",
            "lost = False",
            "while True:",
            "    block = child.stdout.read1(32768)",
            "    if not block: break",
            "    total += len(block)",
            "    count += block.count(b'\\n')",
            "    end.extend(block)",
            "    del end[:-tail]",
            "    if not file and not lost:",
            "        prefix.extend(block)",
            "        if total <= limit and count + int(not block.endswith(b'\\n')) <= lines:",
            "            # Deliver initial output immediately, including interactive prompts.",
            "            stop = min(head, len(prefix), len(b''.join(prefix.splitlines(True)[:48])))",
            "            stream.write(prefix[emitted:stop])",
            "            stream.flush()",
            "            emitted = stop",
            "            continue",
            "        block = bytes(prefix)",
            "    if not lost:",
            "        try:",
            "            if total > 64*1024*1024: raise OSError()",
            "            file = append_log(file,block)",
            "        except OSError:",
            "            lost = True",
            "            if file:",
            "                try: os.unlink(file.name)",
            "                except OSError: pass",
            "                try: file.close()",
            "                except OSError: pass",
            "            file = None",
            "code = child.wait()",
            "if not file and not lost:",
            "    stream.write(prefix[emitted:])",
            "else:",
            "    stream.write(b''.join(prefix[:head].splitlines(True)[:48])[emitted:])",
            "    path = 'unavailable (storage or 64 MiB limit)'",
            "    if file:",
            "        try:",
            "            file.flush()",
            "            file.seek(0)",
            "            path = file.name",
            "            # Keep diagnostic blocks, including source, carets and stack frames.",
            "            key = re.compile(r'error\\b|error\\[|exception|traceback|caused by:|panic|failed|fatal|compiler[.]err|assertion|\\berrno\\b|错误'.encode(),re.I)",
            "            prior = collections.deque(maxlen=2)",
            "            after = used = 0",
            "            stream.write(b'\\n[diagnostics]\\n')",
            "            while used < 5600:",
            "                line = file.readline(2048)",
            "                if not line: break",
            "                if key.search(line): after = 24",
            "                if after:",
            "                    part = (b''.join(prior)+line[:768])[:5600-used]",
            "                    stream.write(part)",
            "                    prior.clear()",
            "                    after -= 1",
            "                    used += len(part)",
            "                else: prior.append(line[:240])",
            "        except OSError:",
            "            path = 'unavailable (I/O)'",
            "        finally:",
            "            try: file.close()",
            "            except OSError: pass",
            "    stream.write(('\\n[输出已截断 / %d bytes / exit %d / full log: %s]\\n' % (total,code,path)).encode())",
            "    stream.write(b''.join(end.splitlines(True)[-48:]).decode('utf-8','ignore').encode())",
            "sys.exit(code if code >= 0 else 128-code)");
}
