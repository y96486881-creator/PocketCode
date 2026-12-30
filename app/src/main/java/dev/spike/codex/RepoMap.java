package dev.spike.codex;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

/** Explicit user context. UTF-8 bytes bound the token count of byte-based BPE from above. */
final class RepoMap {
    static final int LIMIT = 2000, MAX_FILE = 98304;
    private static final String ID = "([\\p{L}_$][\\p{L}\\p{N}_$]{0,63})";
    private static final Pattern JAVA =
            Pattern.compile(
                    "^(?:(?:public|protected|private|static|abstract|final|default|synchronized|native|strictfp|sealed)\\s+)*(?:(?:class|interface|enum|record)\\s+"
                            + ID
                            + "|(?!(?:return|throw|new|case|yield)\\b)[\\w.$<>?,\\[\\]]+\\s+"
                            + ID
                            + "\\s*\\()");
    private static final Pattern KT =
            Pattern.compile(
                    "^(?:(?:private|internal|public|open|override|protected|abstract|data|suspend|sealed|inline|enum|value|actual|expect)\\s+)*(?:class|interface|object|fun|typealias)\\s+(?:[\\w.]+\\.)?"
                            + ID);
    private static final Pattern PY = Pattern.compile("^(?:async\\s+)?(?:class|def)\\s+" + ID);
    private static final Pattern JS =
            Pattern.compile(
                    "^(?:export\\s+)?(?:default\\s+)?(?:declare\\s+)?(?:async\\s+)?(?:(?:function\\s*\\*?|class|interface|type|enum)\\s+"
                            + ID
                            + "|(?:const|let|var)\\s+"
                            + ID
                            + "\\s*=\\s*(?:async\\s*)?(?:function|[^;]{1,128}=>))");
    private static final Pattern GO =
            Pattern.compile("^(?:type|func)\\s+(?:\\([^)]{1,96}\\)\\s*)?" + ID);

    static Pattern rule(String path) {
        switch (path.substring(path.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT)) {
            case "java":
                return JAVA;
            case "kt":
            case "kts":
                return KT;
            case "py":
                return PY;
            case "js":
            case "jsx":
            case "mjs":
            case "ts":
            case "tsx":
                return JS;
            case "go":
                return GO;
            default:
                return null;
        }
    }

    static List<String> symbols(String path, String text) {
        Pattern p = rule(path);
        Set<String> set = new LinkedHashSet<>();
        if (p != null && text.indexOf(0) < 0) {
            int i = 0;
            while (i < text.length() && set.size() < 12) {
                int end = text.indexOf('\n', i);
                if (end < 0) end = text.length();
                if (end - i < 512) {
                    Matcher m = p.matcher(text.substring(i, end).trim());
                    if (m.find())
                        for (int g = 1; g <= m.groupCount(); g++)
                            if (m.group(g) != null) set.add(m.group(g));
                }
                i = end + 1;
            }
        }
        return new ArrayList<>(set);
    }

    private static final String IGNORED =
            "node_modules,build,dist,out,vendor,target,__pycache__,generated,coverage,bin,obj,Pods";
    private static final Set<String> SKIP=new HashSet<>(Arrays.asList(IGNORED.split(",")));

    static boolean ignored(String rel) {
        for(String part:rel.split("/")) if(part.startsWith(".") || SKIP.contains(part))return true;
        return false;
    }

    /** One immutable @map per native context. On explicit refresh after a
     * boundary, enumerate again for adds/deletes and reuse unchanged symbols. */
    static final class Cache {
        private final Map<String,Entry> files=new LinkedHashMap<>();
        private volatile String pinned;
        int scans, reads;
        synchronized String get(NativeKit kit, File root) throws Exception {
            if(pinned==null) pinned=generate(kit,root,LIMIT,this);
            return pinned;
        }
        synchronized void restore(String value) {
            if(bytes(value)<=LIMIT)pinned=value;
        }
        String saved(){return pinned;}
        synchronized void boundary(){pinned=null;}
        synchronized void clear(){pinned=null;files.clear();scans=reads=0;}
        synchronized void changed(Collection<String> paths){
            for(String path:paths)files.remove(path);
        }
    }

    private static final class Entry {
        final long size;
        final java.nio.file.attribute.FileTime time;
        final List<String> names;
        Entry(long size,java.nio.file.attribute.FileTime time,List<String> names){
            this.size=size;this.time=time;this.names=names;
        }
    }

    static String generate(NativeKit kit, File root, int limit) throws Exception {
        return generate(kit,root,limit,null);
    }

    private static String generate(NativeKit kit,File root,int limit,Cache cache) throws Exception {
        if(cache!=null)cache.scans++;
        NativeKit.Result r =
                kit.run(
                        root,
                        "rg",
                        "--files",
                        "--null",
                        "--no-config",
                        "--no-follow",
                        "--max-depth",
                        "18",
                        "--glob",
                        "!**/{.git,"+IGNORED+"}/**");
        if (r.code > 1) throw new IOException("无法枚举项目文件");
        return render(root, Arrays.asList(r.output.split("\0")), limit,cache);
    }

    static int bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8).length;
    }

    static String render(File root, Collection<String> paths, int budget) throws IOException {
        return render(root,paths,budget,null);
    }

    private static String render(File root,Collection<String> paths,int budget,Cache cache) throws IOException {
        if (budget < 1 || budget > LIMIT || Files.isSymbolicLink(root.toPath()))
            throw new IOException("图谱范围无效");
        List<StringBuilder> lines = new ArrayList<>();
        List<List<String>> names = new ArrayList<>();
        int left = budget, read = 0;
        for (String raw : new TreeSet<>(paths)) {
            if (lines.size() >= 180 || left < 3 || read >= 4194304) break;
            String rel = raw.startsWith("./") ? raw.substring(2) : raw;
            if (rel.isEmpty()
                    || rel.length() > 160
                    || ignored(rel)
                    || Credentials.containsKey(rel)
                    || bytes(rel) + 1 > left
                    || rule(rel) == null) continue;
            try {
                File f = Workspaces.inside(root, rel);
                if (f == null
                        || !Files.isRegularFile(f.toPath(), LinkOption.NOFOLLOW_LINKS)
                        || f.length() > MAX_FILE) continue;
                long size=f.length();
                if(read+size>4194304)continue;
                java.nio.file.attribute.FileTime time=Files.getLastModifiedTime(f.toPath(),LinkOption.NOFOLLOW_LINKS);
                Entry hit=cache==null?null:cache.files.get(rel);
                if(hit!=null && hit.time.equals(time) && hit.size==size) {
                    names.add(hit.names);
                    read+=size;
                    lines.add(new StringBuilder(rel));
                    left-=bytes(rel)+1;
                    continue;
                }
                try (InputStream in = Files.newInputStream(f.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                    if(cache!=null)cache.reads++;
                    byte[] data = NativeKit.read(in, MAX_FILE);
                    read += data.length;
                    String body = new String(data, StandardCharsets.UTF_8);
                    if (body.indexOf(0) >= 0) continue;
                    List<String> list=symbols(rel,body);
                    names.add(list);
                    if(cache!=null) {
                        if(cache.files.size()>=180)cache.files.remove(cache.files.keySet().iterator().next());
                        cache.files.put(rel,new Entry(size,time,list));
                    }
                    lines.add(new StringBuilder(rel));
                    left -= bytes(rel) + 1;
                }
            } catch (IOException ignored) {
                /* Skip disappearing, oversized or unsafe entries. */
            }
        }
        // Spread the remaining space over files before spending it on deep lists of methods.
        for (int k = 0; k < 12; k++)
            for (int i = 0; i < lines.size(); i++) {
                if (names.get(i).size() <= k) continue;
                String s = names.get(i).get(k);
                if (bytes(s) + 1 > left) continue;
                lines.get(i).append(' ').append(s);
                left -= bytes(s) + 1;
            }
        StringBuilder b = new StringBuilder();
        for (StringBuilder l : lines) b.append(l).append('\n');
        return b.toString();
    }
}
