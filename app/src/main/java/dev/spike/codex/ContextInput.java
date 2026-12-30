package dev.spike.codex;

import java.io.*;
import java.util.*;
import java.util.regex.*;

/** Expand only explicit mentions in the requesting user turn. Never edit instructions. */
final class ContextInput {
    static String pathOnly(String rel) {
        // A path may itself contain a space and an @mention. Keep it literal on expansion.
        return "项目相对路径「" + rel.replace("」","」」") + "」";
    }

    static String token(String rel) {
        if (rel.indexOf('"') >= 0) return pathOnly(rel);
        return "@"
                + (rel.matches("(?s).*[\\s，。；].*") || rel.equals("diff") || rel.equals("map") || rel.equals("terminal")
                        ? "\"" + rel + "\""
                        : rel);
    }

    static String range(String rel, int first, int last, int count) {
        if (first < 1 || first > last || last > count)
            throw new IllegalArgumentException("请选择文件内有效的起止行");
        return token(rel) + ":L" + first + "-L" + last;
    }

    private static final Pattern REF =
            Pattern.compile(
                    "项目相对路径「(?:[^」\\n]++|」」)*+」|(?<!\\S)@(?:\"([^\"\\n"
                            + "]+)\"|([^\\s:\"，。；]+))(?::L([0-9]+)-L([0-9]+))?(?=$|[\\s，。；])");

    static String expand(String text, Workspaces work, File root) throws Exception {
        return expand(text,work,root,"");
    }

    static String prepare(String text,Workspaces work,File root,String terminal,boolean literal) throws Exception {
        // An edited summary or a tool diagnostic may quote an old reference verbatim.
        return prepare(text,work,root,terminal,literal,null);
    }

    static String prepare(String text,Workspaces work,File root,String terminal,boolean literal,RepoMap.Cache cache) throws Exception {
        if(literal) Handoff.checkBody(text);
        return literal ? text : expand(text,work,root,terminal,cache);
    }

    static String prepareMessage(String body,Workspaces work,File root,String terminal,RepoMap.Cache cache,
            boolean appendTerminal) throws Exception {
        String text=expand(body,work,root,terminal,cache);
        if(!appendTerminal)return text;
        String extension="\n\n@terminal\n"+terminal;
        if(terminal.indexOf(0)>=0 || Handoff.count(text)-Handoff.count(body)+Handoff.count(extension)>Handoff.REFERENCES)
            throw new IOException("命令输出使引用扩展超过 24,000 字，未发送");
        return text+extension;
    }

    static String expand(String text,Workspaces work,File root,String terminal) throws Exception {
        return expand(text,work,root,terminal,null);
    }

    private static String expand(String text,Workspaces work,File root,String terminal,RepoMap.Cache cache) throws Exception {
        Handoff.checkBody(text);
        int body=Handoff.count(text);
        Matcher m = REF.matcher(text);
        String suffix="";
        StringBuilder b = new StringBuilder(text);
        Set<String> seen = new HashSet<>();
        while (m.find()) {
            if (m.group().startsWith("项目相对路径「") || seen.contains(m.group())) continue;
            if(seen.size()>=8)throw new IOException("引用超过八项，请拆分消息");
            String rel = m.group(1) != null ? m.group(1) : m.group(2);
            String snippet;
            if (m.group().equals("@map")) snippet = "项目结构摘要（非全量）\n"+(cache==null?RepoMap.generate(work.kit,root,RepoMap.LIMIT):cache.get(work.kit,root));
            else if (m.group().equals("@diff")) {
                snippet = work.diff(root);
                if (snippet.isEmpty()) snippet="没有可用的未提交差异";
            } else if (m.group().equals("@terminal")) {
                if (terminal.isEmpty()) throw new IOException("当前会话没有本机命令输出");
                suffix="\n\n@terminal\n"+terminal;
                seen.add(m.group());
                continue;
            }
            else if (rel.endsWith("/") || m.group(3) != null) {
                File f = Workspaces.inside(root, rel);
                if (f == null || !f.exists()) throw new IOException("引用不可用，请核对项目路径");
                if (rel.endsWith("/")) {
                    if (!f.isDirectory()) throw new IOException("无效的目录引用");
                    FileMentions.Scan listing=FileMentions.scan(f,200);
                    snippet=listing.incomplete || listing.limited?pathOnly(rel)+"（目录过大或无法完整读取，请按路径查看）"
                            :String.join("\n",listing.files);
                } else {
                    if(f.length()>SingleFile.EDIT) {
                        b.append("\n\n").append(m.group()).append("（仅引用路径和行号，请从工作区读取指定范围）");
                        seen.add(m.group());
                        continue;
                    }
                    String[] lines = NativeKit.readFile(f, SingleFile.EDIT).split("\n", -1);
                    int a = Integer.parseInt(m.group(3)), z = Integer.parseInt(m.group(4));
                    range(rel, a, z, lines.length);
                    snippet = String.join("\n", Arrays.copyOfRange(lines, a - 1, z));
                }
            } else {
                File f=Workspaces.inside(root,rel);
                if (f==null || !f.isFile()) continue;
                // Binary and oversized project files stay on disk. Never decode a ZIP as text.
                if (f.length() > SingleFile.EDIT || rel.toLowerCase(Locale.ROOT).endsWith(".zip"))
                    snippet = pathOnly(rel) + "（仅引用路径，未附内容）";
                else {
                    try (InputStream in = java.nio.file.Files.newInputStream(
                            f.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                        byte[] bytes = NativeKit.read(in,SingleFile.EDIT);
                        snippet = java.nio.charset.StandardCharsets.UTF_8.newDecoder()
                                .decode(java.nio.ByteBuffer.wrap(bytes)).toString();
                        if (snippet.indexOf(0) >= 0) snippet = pathOnly(rel) + "（仅引用路径，未附内容）";
                    } catch (java.nio.charset.CharacterCodingException binary) {
                        snippet = pathOnly(rel) + "（仅引用路径，未附内容）";
                    }
                }
            }
            seen.add(m.group());
            if (snippet.indexOf(0) >= 0) throw new IOException("不能引用二进制内容");
            if (Handoff.count(snippet)>12000) {
                if(m.group().equals("@diff")) {
                    // Keep only whole file sections and tell the model which source to consult.
                    if(Handoff.count(snippet)>Handoff.REFERENCES-128) {
                        int split=snippet.lastIndexOf("\ndiff --git ",snippet.offsetByCodePoints(0,Handoff.REFERENCES-128));
                        snippet=(split>0?snippet.substring(0,split):"")+"\n差异过长，以上仅为部分完整文件差异，请在项目中核对其余变更。";
                    }
                } else snippet=pathOnly(rel)+"（内容过长，仅引用路径，未附内容。请按原引用范围分段读取全文）";
            }
            b.append("\n\n")
                    .append(m.group())
                    .append("\n")
                    .append(snippet);
            if (b.codePointCount(0,b.length())-body>Handoff.REFERENCES) throw new IOException("引用扩展超过 24,000 字，请减少范围");
        }
        if (b.codePointCount(0,b.length())-body>Handoff.REFERENCES) throw new IOException("引用扩展超过 24,000 字，请减少范围");
        if(suffix.indexOf(0)>=0 || b.codePointCount(0,b.length())-body+Handoff.count(suffix)>Handoff.REFERENCES)
            throw new IOException("命令输出使引用扩展超过 24,000 字，未发送");
        return b.append(suffix).toString();
    }

    static List<String> choices(List<String> files) {
        Set<String> out = new LinkedHashSet<>();
        out.add("diff");
        out.add("map");
        out.add("terminal");
        for (String rel : files) {
            for (int i = rel.indexOf('/'); i >= 0; i = rel.indexOf('/', i + 1))
                out.add(rel.substring(0, i + 1));
            out.add(rel);
        }
        return new ArrayList<>(out);
    }

    private ContextInput() {}
}
