package dev.spike.codex;

import org.json.*;

import java.util.*;
import java.util.regex.*;

/** In-memory v2 server request. There is no multiSelect field in 0.180.0. */
final class UserQuestion {
    static final String METHOD = "item/tool/requestUserInput";
    final Object id;
    final String turn, thread, item;
    final boolean blocking;
    final List<Prompt> prompts = new ArrayList<>();
    boolean sent;

    static String required(JSONObject o, String k, int limit) {
        String v = J.s(o, k);
        if (!(o.opt(k) instanceof String)
                || v.trim().isEmpty()
                || v.length() > limit
                || !v.equals(J.clean(v))) throw new IllegalArgumentException();
        return v;
    }

    static final class Prompt {
        final String id, header, text;
        final boolean other, secret;
        final LinkedHashMap<String, String> options = new LinkedHashMap<>();
        final Set<String> selected = new LinkedHashSet<>();
        boolean multiple;
        String extra = "";

        Prompt(JSONObject q) {
            id = required(q, "id", 256);
            header = J.clean(J.s(q, "header"));
            text = required(q, "question", 4096);
            secret = q.optBoolean("isSecret");
            other = q.optBoolean("isOther");
            JSONArray list = J.array(q, "options");
            if (list.length() > 24) throw new IllegalArgumentException();
            for (int i = 0; i < list.length(); i++) {
                JSONObject o = list.optJSONObject(i);
                String label = required(o, "label", 512);
                if (options.put(label, J.clean(J.s(o, "description")))
                        != null) throw new IllegalArgumentException();
            }
        }

        void choose(String label) {
            if (!options.containsKey(label)) throw new IllegalArgumentException();
            if (selected.remove(label)) return;
            if (!multiple) selected.clear();
            selected.add(label);
        }

        void multi(boolean enabled) {
            multiple = enabled;
            if (!enabled && selected.size() > 1) selected.clear();
        }

        JSONObject answer() {
            JSONArray a = new JSONArray();
            for (String label : selected) a.put(label);
            String free = extra.trim();
            if (!free.isEmpty()) a.put(free);
            if (a.length() == 0) throw new IllegalArgumentException("请完成每道题，或点跳过");
            return J.obj("answers", a);
        }
    }

    UserQuestion(Object key, JSONObject p) {
        id = key;
        thread = required(p, "threadId", 256);
        turn = required(p, "turnId", 256);
        item = required(p, "itemId", 512);
        blocking = p.optBoolean("isBlocking");
        JSONArray qs = J.array(p, "questions");
        if (qs.length() < 1 || qs.length() > 12) throw new IllegalArgumentException();
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < qs.length(); i++) {
            Prompt q = new Prompt(qs.optJSONObject(i));
            if (!ids.add(q.id)) throw new IllegalArgumentException();
            prompts.add(q);
        }
    }

    JSONObject result(boolean skip) {
        JSONObject map = new JSONObject();
        if (!skip) for (Prompt q : prompts) J.put(map, q.id, q.answer());
        return J.obj("answers", map);
    }

    void clear() {
        for (Prompt q : prompts) {
            q.extra = "";
            q.selected.clear();
        }
    }

    private static final Pattern OPTION=Pattern.compile(
            "^(?:([-*+•●▪])\\s*|([1-9]|[A-Za-z])[.、)）:：]\\s*)(.{1,210})$");
    private static final Pattern ASK = Pattern.compile(
            "(?i)(请选择|请选|你选|你想要|你希望|选择哪|希望选|你想选|怎么(处理|展示|选)|如何(处理|展示|选择)|设为多少|上限多少|如何安排|选几|你想|哪一|倾向哪|是否需要|要不要|可以吗|要用|哪档|想要哪|选哪|选一个|选几|更喜欢|偏好|更倾向|希望我|要哪|哪个|哪一个|哪种|哪项|哪套|哪条|哪款|回复.{0,5}(编号|数字|序号|字母|选项)|输入编号|\\b(which|choose|pick|prefer)\\b)");
    private static final Pattern DOC = Pattern.compile("(?i)(步骤|清单|原因|日志|操作说明|使用说明|示例|教程|安装指南|配置选项|参数选项|步骤如下|出错|错误原因|为什么|\\b(steps|instructions|example)\\b)");
    private static final Pattern DETAIL = Pattern.compile(
            "^(?:\\*\\*(.+?)\\*\\*\\s*(.*)|(.{1,40}?)(?:[：:]|\\s+[—–-]\\s+)(.+))$");
    private static boolean asks(String text) {
        if (text.length()>256 || DOC.matcher(text).find())return false;
        // “偏好设置” and “如何处理历史记录” alone are headings in ordinary documentation.
        boolean prompt=text.matches("(?i).*(请选择|请选|请告诉我|选一个|回复.{0,5}(编号|数字|序号|字母|选项)|输入编号|\\b(choose|pick)\\b).*");
        if (!prompt && !text.matches(".*[？?]$") &&
                !text.matches(".*(你希望|你想|选哪|你选|要不要|你更倾向|哪个|哪项|哪种).*[：:]$"))return false;
        return ASK.matcher(text).find() || text.matches(".{1,60}(模式|主题|风格|方式|策略|方案|上限|数量|并发数|配色|布局|目录|尺寸|选项)[？?]");
    }

    private static String normalize(String line) {
        // Markdown can put the number inside the bold span: **1. Title** or **A)** Title.
        return line.replaceFirst("^\\*\\*([1-6A-Fa-f][.、)）:：])\\s*([^*]+?)\\*\\*","$1 **$2**")
                .replaceFirst("^\\*\\*([1-6A-Fa-f][.、)）:：])\\*\\*","$1 ");
    }

    private static String heading(String line) {
        return line.replace("**","").replaceFirst("^#{1,6}\\s+","")
                .replaceFirst("^(?:问题\\s*|[Qq])?\\d{1,2}[.、)）：:]\\s*","").trim();
    }

    // A question starts a new block even when its heading is itself numbered.
    // A suffix such as "回复编号" can authorize one otherwise untitled list.
    static UserQuestion parse(String raw) {
        if (raw==null || raw.length()>12000 || raw.contains("~~~") || raw.contains("```")) return null;
        List<String> lines=new ArrayList<>();
        for (String line:raw.split("\\r?\\n")) {
            line=normalize(line.trim());
            if(line.matches("^[-*+•]\\s+(?:[1-6]|[a-fA-F])[.、)）:：].+"))line=line.substring(1).trim();
            if (!line.isEmpty()) lines.add(line);
        }
        int end=lines.size();
        String tail="";
        if (end>0 && asks(lines.get(end-1)) && !OPTION.matcher(lines.get(end-1)).matches())
            tail=lines.get(--end);
        JSONArray prompts=new JSONArray();
        int i=0;
        while (i<end) {
            String title=heading(lines.get(i));
            if (prompts.length()==0 && DOC.matcher(title).find() && i+1<end
                    && OPTION.matcher(lines.get(i+1)).matches() && !tail.isEmpty())return null;
            if (asks(title) && i+1<end && OPTION.matcher(lines.get(i+1)).matches()) i++;
            else if (prompts.length()==0 && !tail.isEmpty() && OPTION.matcher(lines.get(i)).matches()) {
                if (i>0 && DOC.matcher(lines.get(i-1)).find()) return null;
                title=tail;
            } else if (prompts.length()==0) {
                if (asks(title) && title.matches(".*[？?]$"))return null;
                i++;continue;
            }
            else return null;
            JSONArray options=new JSONArray();
            Set<String> unique=new HashSet<>();
            int base=-1;
            while (i<end) {
                String line=lines.get(i);
                if (asks(heading(line)) && i+1<end && OPTION.matcher(lines.get(i+1)).matches()
                        && (options.length()>=2 || line.matches(".*[？?](?:[*]{2})?$"))) break;
                Matcher m=OPTION.matcher(line);
                if (!m.matches()) break;
                String marker=m.group(2);
                int index=marker==null?0:Character.toUpperCase(marker.charAt(0));
                if (base==-1) base=index;
                if (options.length()>=6 || base!=0 && base!='1' && base!='A'
                        || index!=(base==0?0:base+options.length())) return null;
                String label=m.group(3).trim(),detail="";
                Matcher parts=DETAIL.matcher(label);
                if (parts.matches()) {
                    boolean bold=parts.group(1)!=null;
                    label=parts.group(bold?1:3).trim();
                    detail=parts.group(bold?2:4).replaceFirst("^[：:—–-]\\s*","").trim();
                    if (bold && i+1<end && !OPTION.matcher(lines.get(i+1)).matches()
                            && !asks(heading(lines.get(i+1))))
                        detail=(detail+" "+lines.get(++i)).trim();
                }
                if (label.isEmpty() || label.length()>40 || detail.length()>160
                        || label.matches(".*[。；;！!?？/].*") || label.contains("**")
                        || label.startsWith("[") || (label+detail).contains("`")
                        || (label+detail).contains("http") || !unique.add(label)) return null;
                options.put(J.obj("label",label,"description",detail));
                i++;
            }
            if (options.length()<2 || prompts.length()>=12) return null;
            prompts.put(J.obj("id","choice"+prompts.length(),"question",title,"isOther",true,"options",options));
        }
        if (prompts.length()==0) return null;
        try{return new UserQuestion(null,J.obj("threadId","text","turnId","text","itemId","text","questions",prompts));}
        catch(IllegalArgumentException malformed){return null;}
    }

    String message() {
        List<String> replies=new ArrayList<>();
        for (Prompt q:prompts) {
            q.answer();
            String answer=String.join("、",q.selected)
                    +(q.selected.isEmpty() || q.extra.trim().isEmpty()?"":"\n")+q.extra.trim();
            replies.add(prompts.size()==1?answer:(replies.size()+1)+". "+q.text+"  "+answer);
        }
        return String.join("\n",replies);
    }

    static List<String> quick(String raw) {
        UserQuestion q=parse(raw);
        return q==null?Collections.emptyList():new ArrayList<>(q.prompts.get(0).options.keySet());
    }

    static List<String> quick(SessionState s) {
        SessionState.Row row=lastReply(s);
        return row==null?Collections.emptyList():quick(row.value);
    }

    static SessionState.Row lastReply(SessionState s) {
        SessionState.Row last = null;
        for (SessionState.Row row : s.rows.values())
            if (row.type.equals("你") || row.type.equals("回复") && !row.blankReply()) last = row;
        if (last == null
                || last.failed
                || last.streaming
                || last.processNote
                || !last.type.equals("回复")
                || (!s.latest.isEmpty() && !s.latest.equals(last.turnId)))
            return null;
        TurnTrace trace = s.traces.get(last.turnId);
        return trace!=null && trace.failed ? null : last;
    }
}
