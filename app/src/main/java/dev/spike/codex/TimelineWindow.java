package dev.spike.codex;

import java.util.*;

/** Keys only. Revealing a page never creates Views or alters the saved conversation. */
final class TimelineWindow {
    static final int PAGE = 30;
    private final List<String> keys = new ArrayList<>();
    private final Set<String> endings = new HashSet<>();
    boolean ending(String id) { return endings.contains(id); }
    private final Set<String> open = new HashSet<>();
    static final String FOOTER="\0current";
    private final Set<String> hidden=new HashSet<>();
    private int start;

    boolean detail(String id) {
        SessionState.Row row=state.rows.get(id);
        return state.focus.expanded(id,row!=null && (autoExpanded(id) || !row.command() && row.failed));
    }

    void toggleDetail(String id) {
        SessionState.Row row=state.rows.get(id);
        if (row==null) return;
        state.focus.toggle(id,autoExpanded(id) || !row.command() && row.failed);
        hidden.remove(owner.get(id));
        revision=-1;
    }
    boolean commandVisible(String id) {
        return !FOOTER.equals(id) && detail(id);
    }

    // Buffer size for tail extraction only. A collapsed command never renders it.
    int commandLines(String id) {
        SessionState.Row row=state.rows.get(id);
        if(row==null || !row.command())return 0;
        // A manual expansion reads the complete buffer inside a bounded scroll view.
        if(state.focus.manual(id))return 0;
        if(state.focus.running(id))return 2;
        return row.failed?20:0;
    }

    private final Map<String, ActivityBatch> batches = new HashMap<>();
    private final Set<String> revealed = new HashSet<>();
    ActivityBatch batch(String key) { return batches.get(key); }
    boolean revealed(String key) { return revealed.contains(key); }
    void toggleBatch(String key) {
        if (!revealed.remove(key)) revealed.add(key);
        revision = -1;
    }

    private void flushBatch(ActivityBatch batch) {
        if (batch == null) return;
        if (batch.ids.size() == 1) {
            keys.add(batch.ids.get(0));
            return;
        }
        String key = "\0reads:" + batch.ids.get(0);
        batches.put(key, batch);
        keys.add(key);
        if (revealed(key)) {
            keys.addAll(batch.ids);
            addClose(key);
        }
    }

    private final boolean liveGroups;

    TimelineWindow() {
        this(false);
    }

    TimelineWindow(boolean liveGroups) {
        this.liveGroups = liveGroups;
    }

    boolean autoExpanded(String id) {
        return state != null && !id.isEmpty() && id.equals(state.focus.current());
    }

    private String liveTurn = "";
    private long revision = -1;
    SessionState state;

    int count() {
        return keys.size() - start;
    }

    String key(int index) {
        return keys.get(start + index);
    }

    int position(String key) {
        return keys.indexOf(key) - start;
    }

    boolean older() {
        return start > 0;
    }

    int prepend() {
        int n = Math.min(start, PAGE);
        start -= n;
        return n;
    }

    // Header and footer keys belong to a contiguous run of tools, never to a View position.
    private static final class Section {
        final String key;
        final TurnTrace trace;
        int steps, failures;
        boolean warning;
        Section(String key, TurnTrace trace) {
            this.key = key;
            this.trace = trace;
        }
    }
    private final Map<String,Section> sections = new HashMap<>();
    private final Map<String,String> owner = new HashMap<>(), closes = new HashMap<>();

    private void addClose(String key) {
        String close = "\0close:" + key;
        closes.put(close,key);
        keys.add(close);
    }

    String closeTarget(String id) { return closes.get(id); }
    String closeLabel(String id) {
        return batch(closeTarget(id)) == null ? "收起过程 ▲" : "收起 ▲";
    }
    String header(String id) { return owner.get(id); }

    // A very large expanded group can have its header on a previous page.
    int revealPosition(String id) {
        int at = keys.indexOf(id);
        if (at < 0) return -1;
        if (at < start) start = Math.max(0, at - PAGE);
        return at - start;
    }

    static String summary(String turn) { return "\0trace:" + turn; }
    boolean expanded(String turn) { return open.contains(summary(turn)); }
    void toggle(String turn) { toggleGroup(summary(turn)); }

    void toggleGroup(String key) {
        if (!sections.containsKey(key)) return;
        if (open.remove(key)) hidden.add(key);
        else { open.add(key); hidden.remove(key); }
        revision = -1;
    }

    TurnTrace group(String key) {
        Section section = sections.get(key);
        return section == null ? null : section.trace;
    }

    boolean warning(String key) { return sections.get(key).warning; }

    String caption(String key) {
        Section section = sections.get(key);
        boolean expanded = open.contains(key);
        String title = section.warning ? "有异常" : expanded ? "收起过程" : "查看过程";
        if (!section.trace.closed && key.equals(owner.get(state.focus.current()))) title = "执行中";
        String files = section.steps == section.trace.count() && !section.trace.files.isEmpty()
                ? " · 修改 " + section.trace.files.size() + " 文件" : "";
        if(section.failures>0) title+=" · 失败 "+section.failures;
        return title + " · " + section.steps + " 步" + files + (expanded ? "  ▾" : "  ▸");
    }

    String retryPrompt(String id) {
        SessionState.Row row = state.rows.get(id);
        if (row == null) return "";
        if ("你".equals(row.type)) return row.value;
        if (!ending(id) || row.progress() || row.streaming) return "";
        if (!row.prompt.isEmpty()) return row.prompt;
        String prompt = "";
        for (SessionState.Row earlier : state.rows.values()) {
            if (earlier == row) break;
            if ("你".equals(earlier.type)) prompt = earlier.value;
        }
        return prompt;
    }

    private void finishSection(Section section, ActivityBatch batch) {
        flushBatch(batch);
        if (section != null && open.contains(section.key)) addClose(section.key);
    }

    boolean sync(SessionState s, boolean reset) {
        reset |= state != s;
        if (!reset && revision == s.revision) return false;
        if (reset) {
            open.clear();
            hidden.clear();
            revealed.clear();
            liveTurn = "";
        }
        TurnTrace current = s.traces.get(s.turn);
        String active = current != null && !current.closed ? s.turn : "";
        if (!liveTurn.isEmpty() && !liveTurn.equals(active)) {
            for (Section section : sections.values()) {
                if (section.trace.id.equals(liveTurn)) {
                    open.remove(section.key);
                    hidden.remove(section.key);
                }
            }
            for (Map.Entry<String, ActivityBatch> entry : batches.entrySet()) {
                SessionState.Row first = s.rows.get(entry.getValue().ids.get(0));
                if (first == null || first.turnId.equals(liveTurn)) revealed.remove(entry.getKey());
            }
        }
        liveTurn = active;
        String first = reset || count() == 0 ? null : key(0);
        int previous = count();
        state = s;
        revision = s.revision;
        keys.clear();
        batches.clear();
        sections.clear();
        owner.clear();
        closes.clear();
        endings.clear();
        Map<String,String> answers = new HashMap<>();
        // Completed batches stay between their two messages even in folded history.
        String latest = s.focus.current(), last = "", lastReport = "";
        if (!active.isEmpty()) {
            for (Map.Entry<String,SessionState.Row> e : s.rows.entrySet()) {
                SessionState.Row row = e.getValue();
                if (active.equals(row.turnId) && "回复".equals(row.type) && !row.blankReply())
                    lastReport = e.getKey();
            }
        }
        boolean past = !lastReport.isEmpty();
        Section section = null;
        ActivityBatch batch = null;
        for (Map.Entry<String, SessionState.Row> entry : s.rows.entrySet()) {
            String id = entry.getKey();
            SessionState.Row row = entry.getValue();
            if (row.blankReply()) continue;
            String turn = row.turnId;
            TurnTrace trace = s.traces.get(turn);
            if (id.equals(lastReport)) past = false;
            if (row.type.equals("回复") && !turn.isEmpty()) answers.put(turn,id);
            boolean grouped = trace != null && (liveGroups ? row.step() : row.tool() && trace.closed);
            if (section != null && (!grouped || section.trace != trace)) {
                finishSection(section,batch);
                section = null;
                batch = null;
            }
            if (!grouped) {
                if (!(liveGroups && row.type.equals("状态") && row.value.equals("[本轮完成]"))) keys.add(id);
                continue;
            }
            if (section == null) {
                String key = summary(turn);
                if (sections.containsKey(key)) key = "\0segment:" + id;
                section = new Section(key,trace);
                sections.put(key,section);
                keys.add(key);
            }
            section.steps++;
            if(row.failed || row.exitCode!=null && row.exitCode!=0) {
                section.warning=true;
                section.failures++;
            }
            owner.put(id,section.key);
            boolean expanded = open.contains(section.key);
            boolean preview = !trace.closed && !hidden.contains(section.key)
                    && (!past || autoExpanded(id) || s.focus.pinned(id));
            boolean read = (expanded || preview) && row.complete && !row.failed && row.kind != ActivityBatch.Kind.NONE;
            if (batch != null && (!read || batch.kind != row.kind)) {
                flushBatch(batch);
                batch = null;
            }
            if (read) {
                if (batch == null) batch = new ActivityBatch(row.kind);
                batch.add(id,row);
            } else if (expanded || preview && (autoExpanded(id) || row.failed || s.focus.pinned(id)
                    || row.command() && row.exitCode != null)) {
                keys.add(id);
                if (turn.equals(active)) last = id;
            }
        }
        finishSection(section,batch);
        for (Map.Entry<String,String> answer : answers.entrySet()) {
            TurnTrace trace = s.traces.get(answer.getKey());
            if (trace != null && trace.closed && !answer.getKey().equals(s.turn))
                endings.add(answer.getValue());
        }
        if (liveGroups && !latest.isEmpty() && !latest.equals(last) && keys.contains(latest))
            keys.add(FOOTER);
        start = first == null ? -1 : keys.indexOf(first);
        if (start < 0) start = Math.max(0, keys.size() - (reset ? PAGE : Math.max(previous, PAGE)));
        return true;
    }
}
