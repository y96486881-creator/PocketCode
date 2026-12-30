package dev.spike.codex;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

/** Main-thread reducer. Server snapshots replace individual items. */
final class SessionState {
    static final int DIFF_CHARS = 160000;
    final RepoMap.Cache map=new RepoMap.Cache();
    final TurnGuard.Thrash thrash=new TurnGuard.Thrash();
    final TurnGuard.Thrash gateThrash=new TurnGuard.Thrash();
    final Handoff.Budget budget=new Handoff.Budget();
    int routing;
    String verification="",greenRef="";
    final Outbox outbox = new Outbox();
    final StepFocus focus = new StepFocus();

    enum Phase { FIRST("等待首字"), GENERATING("正在生成"), TOOL("执行工具"), NEXT("等待下一轮");
        final String label;
        Phase(String label) { this.label = label; }
    }
    Phase phaseKind = Phase.NEXT;
    long phaseStartedMs;
    private String phaseOwner = "";

    static long monotonicMs() { return System.nanoTime() / 1_000_000L; }

    void transition(Phase next, String owner, boolean delta, long nowMs) {
        if (delta || next != phaseKind || !phaseOwner.equals(owner) || phaseStartedMs == 0) {
            phaseKind = next;
            phaseOwner = owner;
            phaseStartedMs = nowMs;
        }
    }

    void beginPhase() { transition(Phase.FIRST, "", true, monotonicMs()); }
    long phaseElapsed(long nowMs) { return phaseStartedMs == 0 ? 0 : Math.max(0, nowMs - phaseStartedMs); }

    void progress(String method, JSONObject event) {
        String tid = J.s(event, "turnId");
        if (turn.isEmpty() || !tid.isEmpty() && !tid.equals(turn)) return;
        String current = focus.current();
        boolean output = method.contains("outputDelta") || method.contains("patchUpdated");
        boolean delta = !J.s(event,"delta").isEmpty();
        String item = J.s(event,"itemId");
        if (!current.isEmpty() && !current.equals(item)) return;
        if (delta || output)
            transition(output ? Phase.TOOL : Phase.GENERATING, item, true, monotonicMs());
    }

    String phase() {
        for (Approval a : approvals.values()) if (!a.sent) return "等待批准";
        if (pendingQuestion() != null) return "等待回答";
        Row row = rows.get(focus.current());
        return row == null
                ? phaseKind.label
                : row.type.equals("文件") ? "正在修改文件" : row.type.equals("命令") ? "正在执行命令" : row.type.equals("思考") ? "正在思考" : "正在执行步骤";
    }

    String actionTitle() {
        String label = phase();
        Row row = rows.get(focus.current());
        if (row == null || label.startsWith("等待")) return label;
        switch (row.kind) {
            case READ: return "读取文件";
            case LIST: return "查看目录";
            case SEARCH: return "搜索";
            default: return label.startsWith("正在") ? label.substring(2) : label;
        }
    }

    String planProgress() {
        Row plan = rows.get("plan-" + turn);
        if (plan == null && !turn.isEmpty()) {
            for (Row row : rows.values())
                if ("计划".equals(row.type) && turn.equals(row.turnId)) plan = row;
        }
        TurnTrace trace = traces.get(turn);
        int count = trace == null ? 0 : trace.steps.size();
        int running = 0;
        if (trace != null) for (String key : trace.steps) if (focus.running(key)) running++;
        String status = actionTitle() + " · 已结束 " + (count - running) + " / " + count + " 步";
        return status + "\n\n" + (plan == null || plan.value.trim().isEmpty()
                ? "本轮尚未提供计划" : plan.value.trim());
    }

    long revision;
    final Map<String, Row> rows =
            new LinkedHashMap<String, Row>() {
                @Override
                public Row put(String key, Row row) {
                    revision++;
                    return super.put(key, row);
                }

                @Override
                public Row remove(Object key) {
                    revision++;
                    return super.remove(key);
                }

                @Override
                public void clear() {
                    revision++;
                    super.clear();
                }
            };
    final Map<String, TurnTrace> traces = new LinkedHashMap<>();
    String latest = "";
    Boolean boundFast; // Last thread binding, never a preference.
    String reviewRef = "";
    final Map<String, String> redo = new LinkedHashMap<>();
    JSONObject recentStats = new JSONObject(), sessionStats = new JSONObject();

    TurnTrace trace(String id) {
        return traces.computeIfAbsent(id, TurnTrace::new);
    }

    void start(String id) {
        if (!id.isEmpty()) {
            if (!id.equals(turn)) {
                transition(Phase.FIRST, "", false, monotonicMs());
                focus.clear();
                for(UserQuestion q:questions.values())q.clear();
                questions.clear();
            }
            Usage.started(this, id);
            turn = latest = id;
            trace(id);
        }
    }

    private void setStreaming(Row row, boolean streaming) {
        if (row.streaming == streaming) return;
        row.streaming = streaming;
        revision++;
    }

    void track(String key, String id, JSONObject item, boolean completed) {
        Row row = rows.get(key);
        if (row == null) return;
        if (id.isEmpty()) {
            if (completed && row.type.equals("回复")) setStreaming(row, false);
            return;
        }
        row.turnId = id;
        TurnTrace t = trace(id);
        if (row.type.equals("回复")) {
            setStreaming(row, !completed && !t.closed);
            if (!J.s(item,"phase").isEmpty())
                row.processNote = "commentary".equals(J.s(item, "phase"));
            if (completed && row.blankReply() && row.before.isEmpty() && row.checkpoint.isEmpty()) {
                rows.remove(key);
                return;
            }
        }
        if (row.tool()) {
            long now = System.nanoTime();
            if (item.has("type")) row.kind = ActivityBatch.classify(item, row);
            if (completed) {
                row.complete = true;
                row.durationMs = item.optLong("durationMs", item.optLong("duration_ms", row.durationMs));
                if (row.durationMs < 0 && focus.running(key)) row.durationMs = focus.millis(key, now);
            }
            if (id.equals(turn) && !t.closed) {
                if(completed && row.command() && focus.running(key))focus.auto(key);
                focus.update(key, completed, now);
            }
            t.step(
                    key,
                    item.optInt("exitCode", item.optInt("exit_code", 0)),
                    J.array(item, "changes"));
            String status=J.s(item,"status");
            boolean error="failed".equals(status) || "error".equals(status) || "declined".equals(status)
                    || !item.isNull("error");
            if(row.command() && (!item.isNull("exitCode") || !item.isNull("exit_code")))
                row.exitCode=item.optInt("exitCode",item.optInt("exit_code",0));
            row.failed |= error || item.optInt("exitCode",item.optInt("exit_code",0))!=0;
            t.failed |= error;
        } else if (completed && row.type.equals("回复") && !row.processNote && !row.blankReply())
            t.answer(J.s(item, "phase"));
        if (id.equals(turn)) {
            String current = focus.current();
            Row live = rows.get(current);
            if (live != null)
                transition("思考".equals(live.type) ? Phase.GENERATING : Phase.TOOL, current, false, monotonicMs());
            else if (completed && (row.tool() || row.type.equals("回复")))
                transition(Phase.NEXT, "", false, monotonicMs());
            else if (row.type.equals("回复") && visibleText(row.value))
                transition(Phase.GENERATING, key, false, monotonicMs());
        }
        revision++;
    }

    // A request may be delivered before turn/start has returned its authoritative id.
    final Map<String, UserQuestion> earlyQuestions=new LinkedHashMap<>();
    boolean acceptQuestion(Object id,JSONObject p) {
        if(!turn.isEmpty())return question(id,p);
        if(!active || !same(p) || !(id instanceof String || id instanceof Number)
                || earlyQuestions.size()>=16 || approvals.containsKey(idKey(id)))return false;
        try {
            UserQuestion q=new UserQuestion(id,p);
            UserQuestion previous=earlyQuestions.putIfAbsent(idKey(id),q);
            return previous==null || previous.item.equals(q.item) && previous.turn.equals(q.turn);
        } catch(RuntimeException malformed){return false;}
    }
    void settleQuestions(java.util.function.Consumer<Object> reject) {
        if(turn.isEmpty())return;
        for(UserQuestion q:earlyQuestions.values()){
            String key=idKey(q.id);
            if(q.thread.equals(thread) && q.turn.equals(turn) && !approvals.containsKey(key)
                    && questions.size()<16)questions.putIfAbsent(key,q);
            else reject.accept(q.id);
        }
        earlyQuestions.clear();
    }

    final Map<String, UserQuestion> questions = new LinkedHashMap<>();

    boolean question(Object id, JSONObject p) {
        if (!same(p)
                || turn.isEmpty()
                || !turn.equals(J.s(p, "turnId"))
                || !(id instanceof String || id instanceof Number)) return false;
        String k = idKey(id);
        if (approvals.containsKey(k)) return false;
        if (questions.containsKey(k)) return questions.get(k).item.equals(J.s(p, "itemId"));
        if (questions.size() >= 16) return false;
        try {
            questions.put(k, new UserQuestion(id, p));
            return true;
        } catch (RuntimeException invalid) {
            return false;
        }
    }

    UserQuestion pendingQuestion() {
        for (UserQuestion q : questions.values()) if (!q.sent) return q;
        return null;
    }

    boolean current(UserQuestion q) {
        return !q.sent
                && turn.equals(q.turn)
                && thread.equals(q.thread)
                && questions.get(idKey(q.id)) == q;
    }

    void clearQuestions() {
        earlyQuestions.clear();
        for (UserQuestion q : questions.values()) q.clear();
        questions.clear();
    }

    final Map<String, Approval> approvals = new LinkedHashMap<>();
    final Map<String, List<Patch>> itemPatches = new LinkedHashMap<>();
    final Map<String, String> turnDiffs = new LinkedHashMap<>();
    JSONObject execTotals = new JSONObject();
    String forkedFromId = "", parentLocal = "";
    String thread = "",
            cwd = "",
            turn = "",
            remoteStatus = "",
            model = "",
            effort = "",
            lastError = "";
    int resumed, compactions, deltas, replays, approvalsShown, approvalAcks;
    long cached = -1,
            inputTokens = -1,
            outputTokens = -1,
            reasoningTokens = -1,
            contextWindow = -1,
            lastCompactedInput = -1;
    long totalInputTokens = -1,
            totalCachedTokens = -1,
            totalOutputTokens = -1,
            totalReasoningTokens = -1;
    long turnInputTokens = -1,
            turnCachedTokens = -1,
            turnOutputTokens = -1,
            turnReasoningTokens = -1;
    String usageTurn = "", usageModel = "";
    JSONObject usageBase = new JSONObject();
    long usageLimit = -1;
    boolean waitingUsage, approxContext;
    boolean plan,terminalPending;
    boolean active, ready, resuming, awaitingOutcome, resumeOffered;

    static final class Row {
        final String type;
        String value, title = "", turnId = "", checkpoint = "";
        String before="", prompt="";
        boolean streaming, processNote, failed;
        Integer exitCode;
        ActivityBatch.Kind kind = ActivityBatch.Kind.NONE;
        boolean complete;
        long durationMs = -1;

        Row(String type, String value) {
            this.type = type;
            this.value = value;
            processNote = type.equals("计划");
        }

        boolean blankReply() { return "回复".equals(type) && !visibleText(value); }

        boolean command() {return type.equals("命令");}
        boolean progress() {return type.equals("回复") && processNote;}
        boolean step() { return tool() || processNote && !progress(); }

        int outputStart() {
            if(!command() || title.isEmpty())return 0;
            if(value.startsWith(title+"\n"))return title.length()+1;
            int split=value.indexOf('\n');
            return split<0?value.length():split+1;
        }

        String commandTail(int count) {
            if(count<=0)return "";
            int from=outputStart(),end=value.length();
            while(end>from && (value.charAt(end-1)=='\n'||value.charAt(end-1)=='\r'))end--;
            int i=end, budget=count*512;
            while(i>from && end-i<budget){
                char ch=value.charAt(--i);
                if(ch=='\n'||ch=='\r'){
                    if(--count==0){i++;break;}
                    if(ch=='\n' && i>from && value.charAt(i-1)=='\r')i--;
                }
            }
            if(i<end && Character.isLowSurrogate(value.charAt(i)))i++;
            return value.substring(i,end).replace("\r\n","\n").replace('\r','\n');
        }

        boolean tool() {
            return type.equals("思考") || type.equals("工具") || type.equals("命令") || type.equals("文件") || type.equals("子任务");
        }

        String displayTitle() {
            if (title != null && !title.trim().isEmpty()) return title.trim();
            if (value == null || value.isEmpty()) return "";
            for (String line : head(value, 200).split("\n")) {
                String t = line.trim();
                if (!t.isEmpty() && !t.equals("[前文已截断]")) return t;
            }
            return value.split("\n", 2)[0].trim();
        }
    }

    static final class Approval {
        final Object id;
        final boolean literal;
        final String method, command, cwd, reason, item, turn;
        final String nonce = java.util.UUID.randomUUID().toString();
        boolean sent;

        Approval(Object id, String method, JSONObject p) {
            this.id = id;
            this.method = method;
            command = J.clean(J.s(p, "command"));
            literal=command.equals(J.s(p,"command")) && p.isNull("additionalPermissions")
                    && p.isNull("networkApprovalContext") && J.clean(J.s(p,"cwd")).equals(J.s(p,"cwd"));
            cwd = J.clean(J.s(p, "cwd"));
            reason = J.clean(J.s(p, "reason"));
            item = J.s(p, "itemId");
            turn = J.s(p, "turnId");
        }
    }

    static final class Patch {
        final String path, kind, diff, move;
        final boolean complete;

        Patch(String path, String kind, String diff) {
            this(path,kind,diff,"",true);
        }

        Patch(String path,String kind,String diff,String move,boolean complete) {
            this.path = J.clean(path);
            this.move = J.clean(move);
            this.complete = complete && this.path.equals(path) && this.move.equals(move);
            this.kind = J.clean(kind);
            this.diff = J.clean(diff);
        }
    }

    void clear(String id) {
        map.clear();
        thrash.reset();
        gateThrash.reset();
        budget.clear();
        routing=0;
        verification=greenRef="";
        focus.resetSession();
        outbox.clear();
        terminalPending=false;
        plan=false;
        resumeOffered = false;
        boundFast = null;
        reviewRef = "";
        redo.clear();
        recentStats = new JSONObject();
        sessionStats = new JSONObject();
        rows.clear();
        traces.clear();
        latest = "";
        approvals.clear();
        clearQuestions();
        itemPatches.clear();
        transition(Phase.NEXT, "", true, monotonicMs());
        turnDiffs.clear();
        execTotals = new JSONObject();
        parentLocal = "";
        forkedFromId = "";
        thread = id;
        cwd = "";
        turn = "";
        remoteStatus = "";
        model = "";
        effort = "";
        lastError = "";
        resumed = 0;
        compactions = 0;
        deltas = 0;
        replays = 0;
        approvalsShown = 0;
        approvalAcks = 0;
        cached = -1;
        inputTokens = -1;
        outputTokens = -1;
        reasoningTokens = -1;
        contextWindow = -1;
        lastCompactedInput = -1;
        totalInputTokens = -1;
        totalCachedTokens = -1;
        totalOutputTokens = -1;
        totalReasoningTokens = -1;
        turnInputTokens = -1;
        turnCachedTokens = -1;
        turnOutputTokens = -1;
        turnReasoningTokens = -1;
        usageTurn = "";
        usageModel = "";
        usageBase = new JSONObject();
        usageLimit = -1;
        waitingUsage = false;
        approxContext = false;
        ready = false;
        active = false;
        resuming = false;
        awaitingOutcome = false;
    }

    void disconnected() {
        focus.clear();
        revision++;
        for (Row row : rows.values()) row.streaming = false;
        ready = false;
        resuming = false;
        approvals.clear();
        clearQuestions();
    }

    void snapshot(JSONObject result, boolean continued) {
        JSONObject t = J.object(result, "thread");
        String id = J.s(t, "id");
        if (id.isEmpty()) throw new IllegalArgumentException("missing thread id");
        if (!thread.equals(id)) clear(id);
        forkedFromId = J.s(t, "forkedFromId");
        cwd = J.clean(J.s(t, "cwd"));
        model = J.clean(J.s(result, "model"));
        effort = J.clean(J.s(result, "reasoningEffort"));
        String status = J.clean(J.s(J.object(t, "status"), "type"));
        if (!status.isEmpty()) {
            remoteStatus = status;
            active = "active".equals(status);
            if (!active) turn = "";
        }
        JSONArray turns = J.array(t, "turns");
        for (int i = 0; i < turns.length(); i++) rememberTurn(turns.optJSONObject(i), active);
        if (continued) {
            resumed++;
            if (!active && !"active".equals(remoteStatus)) awaitingOutcome = false;
        }
        resuming = false;
    }

    void rememberTurn(JSONObject t, boolean mayBeActive) {
        if (t == null) return;
        String tid = J.s(t, "id"), status = J.s(t, "status");
        if (!tid.isEmpty() && (turn.isEmpty() || turn.equals(tid))) latest = tid;
        JSONArray items = J.array(t, "items");
        for (int i = 0; i < items.length(); i++) {
            JSONObject it = items.optJSONObject(i);
            updateItem(it);
            if (it != null) track(J.s(it, "id"), tid, it, true);
        }
        if (!tid.isEmpty() && !status.isEmpty() && !status.equals("inProgress")) {
            trace(tid).finish(status.equals("completed"), t.optLong("durationMs", t.optLong("duration_ms", -1)));
            revision++;
        }
        if (mayBeActive && "inProgress".equals(J.s(t, "status"))) {
            turn = J.s(t, "id");
            active = true;
        }
    }

    int cacheHitPct() {
        return (cached >= 0 && inputTokens > 0)
                ? (int) Math.min(100, (cached * 100L) / inputTokens)
                : -1;
    }

    int totalCacheHitPct() {
        return (totalCachedTokens >= 0 && totalInputTokens > 0)
                ? (int) Math.min(100, (totalCachedTokens * 100L) / totalInputTokens)
                : -1;
    }

    int turnCacheHitPct() {
        return turnCachedTokens > turnInputTokens ? -1 : Usage.percent(turnCachedTokens, turnInputTokens);
    }

    boolean shouldAutoCompact() {
        if (approxContext || inputTokens <= 0 || inputTokens == lastCompactedInput) return false;
        long threshold = contextWindow > 0 ? (contextWindow * 68L) / 100L : 120000L;
        return inputTokens >= threshold;
    }

    boolean same(JSONObject p) {
        return !thread.isEmpty() && thread.equals(J.s(p, "threadId"));
    }

    boolean ask(Object id, String method, JSONObject p) {
        if (!same(p) || !(id instanceof String || id instanceof Number)) return false;
        String key = idKey(id);
        if (questions.containsKey(key) || earlyQuestions.containsKey(key)) return false;
        if (!approvals.containsKey(key)) {
            approvals.put(key, new Approval(id, method, p));
            approvalsShown++;
        }
        return true;
    }

    static String idKey(Object id) {
        return (id instanceof Number ? "n:" : "s:") + id;
    }

    void event(String method, JSONObject p) {
        if (!same(p)) return;
        // A buffered delta can arrive after the authoritative final text.
        if ("item/agentMessage/delta".equals(method)) {
            String tid = J.s(p, "turnId");
            if (tid.isEmpty()) {
                Row row = rows.get(J.s(p, "itemId"));
                tid = row != null && !row.turnId.isEmpty() ? row.turnId : turn;
            }
            TurnTrace owner = traces.get(tid);
            if (owner != null && owner.closed) return;
        }
        if (method.startsWith("item/")) progress(method,p);
        switch (method) {
            case "thread/status/changed":
                remoteStatus = J.s(J.object(p, "status"), "type");
                active = "active".equals(remoteStatus);
                break;
            case "turn/started":
                awaitingOutcome = false;
                active = true;
                start(J.s(J.object(p, "turn"), "id"));
                break;
            case "turn/completed":
                {
                    JSONObject t = J.object(p, "turn");
                    String done = J.s(t, "id");
                    if (!turn.isEmpty() && !turn.equals(done)) return;
                    rememberTurn(t, false);
                    if (turn.isEmpty() || turn.equals(done)) {
                        focus.clear();
                        transition(Phase.NEXT, "", false, monotonicMs());
                        turn = "";
                        active = false;
                    }
                    for (Row row : rows.values())
                        if (row.type.equals("回复") && (done.equals(row.turnId) || row.turnId.isEmpty()))
                            setStreaming(row, false);
                    clearQuestions();
                    awaitingOutcome = false;
                    approvals.entrySet().removeIf(e -> done.equals(e.getValue().turn));
                    if ("failed".equals(J.s(t, "status"))) {
                        lastError = "本轮未完成";
                        notice("[本轮失败，请核对引擎或中转站报告]");
                    } else if ("interrupted".equals(J.s(t, "status"))) notice("[本轮已中止]");
                    else if ("completed".equals(J.s(t, "status"))) notice("[本轮完成]");
                    else notice("[本轮状态未确认]");
                    break;
                }
            case "item/started":
            case "item/completed":
                {
                    JSONObject item = J.object(p, "item");
                    String key = J.s(item, "id"), tid = J.s(p, "turnId");
                    boolean complete = method.equals("item/completed");
                    if (!complete && rows.containsKey(key)) {
                        replays++;
                        break;
                    }
                    updateItem(item);
                    track(key, tid.isEmpty() ? turn : tid, item, complete);
                    break;
                }
            case "item/reasoning/summaryTextDelta":
            case "item/plan/delta":
                {
                    String key=J.s(p,"itemId");
                    if (key.isEmpty()) break;
                    boolean thinking=method.contains("reasoning");
                    append(key,thinking?"思考":"计划",J.s(p,"delta"));
                    Row r=rows.get(key);
                    if (r!=null && r.turnId.isEmpty()) r.turnId=turn;
                    if (thinking && r!=null && !turn.isEmpty() && turn.equals(r.turnId)) {
                        if (!trace(turn).steps.contains(key)) track(key,turn,p,false);
                        else focus.update(key,false,System.nanoTime());
                    }
                    break;
                }
            case "item/agentMessage/delta":
            case "item/commandExecution/outputDelta":
            case "item/fileChange/outputDelta":
                {
                    String key = J.s(p, "itemId"), tid = J.s(p, "turnId");
                    boolean reply = method.contains("agentMessage");
                    deltas++;
                    append(
                            key,
                            reply ? "回复" : method.contains("command") ? "命令" : "文件",
                            J.s(p, "delta"));
                    Row row = rows.get(key);
                    if (row != null) {
                        if (row.turnId.isEmpty()
                                || row.tool() && !trace(row.turnId).steps.contains(key))
                            track(key, tid.isEmpty() ? turn : tid, p, false);
                        if (row.tool() && !turn.isEmpty() && turn.equals(row.turnId))
                            focus.update(key, false, System.nanoTime());
                        setStreaming(row, reply);
                    }
                    break;
                }
            case "item/fileChange/patchUpdated":
                {
                    String key = J.s(p, "itemId");
                    setPatches(key, J.array(p, "changes"));
                    StringBuilder names = new StringBuilder("文件变更");
                    for (Patch patch : patches(key)) names.append('\n').append(patch.path);
                    replace(key, "文件", names.toString(), false);
                    track(key, J.s(p, "turnId").isEmpty() ? turn : J.s(p, "turnId"), p, false);
                    break;
                }
            case "turn/diff/updated":
                {
                    String id = J.s(p, "turnId");
                    if (!id.isEmpty()) {
                        turnDiffs.remove(id);
                        String diff = J.s(p, "diff");
                        if (!diff.isEmpty()) {
                            turnDiffs.put(id, head(diff, DIFF_CHARS));
                            for (Patch patch : splitDiff(diff))
                                if (!patch.path.equals("本轮变更")) trace(id).add(patch.path);
                            revision++;
                        }
                        while (turnDiffs.size() > 2)
                            turnDiffs.remove(turnDiffs.keySet().iterator().next());
                    }
                    break;
                }
            case "thread/tokenUsage/updated":
                Usage.rpc(this, p);
                break;
            case "thread/compacted":
                map.boundary();
                compactions++;
                notice("[上下文已压缩]");
                break;
            case "serverRequest/resolved":
                if (approvals.remove(idKey(p.opt("requestId"))) != null) approvalAcks++;
                earlyQuestions.remove(idKey(p.opt("requestId")));
                UserQuestion resolved = questions.remove(idKey(p.opt("requestId")));
                if (resolved != null) resolved.clear();
                break;
            case "error":
                lastError = p.optBoolean("willRetry", false) ? "引擎正在重试" : "引擎报告错误";
                break;
            default:
                break;
        }
    }

    void notice(String text) {
        append("@" + System.nanoTime(), "状态", text);
    }

    static String stepStatus(String status) {
        switch (status) {
            case "completed": return "已完成";
            case "in_progress": case "inProgress": return "进行中";
            case "failed": return "失败";
            case "declined": return "已拒绝";
            default: return J.safeCode(status);
        }
    }

    private void updateItem(JSONObject item) {
        if (item == null) return;
        String id = J.s(item, "id");
        if (id.isEmpty()) return;
        String type = J.s(item, "type");
        switch (type) {
            case "userMessage":
                {
                    JSONArray text = J.array(item, "content");
                    StringBuilder b = new StringBuilder();
                    for (int i = 0; i < text.length(); i++) {
                        JSONObject v = text.optJSONObject(i);
                        if ("text".equals(J.s(v, "type"))) b.append(J.s(v, "text")).append('\n');
                    }
                    replace(id, "你", b.toString(), false);
                    break;
                }
            case "agentMessage":
                replace(id, "回复", J.s(item, "text"), true);
                break;
            case "commandExecution":
                {
                    String cmd = J.s(item, "command"), out = J.s(item, "aggregatedOutput");
                    Row old=rows.get(id);
                    if(cmd.isEmpty() && old!=null)cmd=old.title;
                    String exit=item.isNull("exitCode")?"":"（退出码 "+J.s(item,"exitCode")+"）";
                    String hdr=J.clean(cmd).trim();
                    if(!exit.isEmpty() && !hdr.endsWith(exit))hdr+=exit;
                    if(out.isEmpty() && old!=null)out=old.value.substring(old.outputStart());
                    replace(id,"命令",hdr.isEmpty()?out:hdr+"\n"+out,false);
                    rows.get(id).title=hdr;
                    break;
                }
            case "fileChange":
                {
                    JSONArray patches = J.array(item, "changes");
                    setPatches(id, patches);
                    StringBuilder description =
                            new StringBuilder()
                                    .append(patches.length())
                                    .append(" 个变更 · ")
                                    .append(stepStatus(J.s(item, "status")));
                    for (int i = 0; i < patches.length(); i++)
                        description.append('\n').append(J.s(patches.optJSONObject(i), "path"));
                    replace(id, "文件", description.toString(), false);
                    break;
                }
            case "reasoning":
                // Only public summaries, never raw model reasoning.
                JSONArray summaries=J.array(item,"summary");
                StringJoiner summary=new StringJoiner("\n");
                for (int i=0;i<summaries.length();i++) summary.add(summaries.optString(i,""));
                replace(id,"思考",summary.toString(),true);
                break;
            case "mcpToolCall":
            case "dynamicToolCall":
            case "webSearch":
            case "imageView":
            case "imageGeneration":
                replace(id,"工具",type+" · "+J.s(item,"tool")+" "+stepStatus(J.s(item,"status")),true);
                break;
            case "subAgentActivity":
            case "collabAgentToolCall":
                replace(id, "子任务", stepStatus(J.s(item, "status")), true);
                break;
            case "plan":
                replace(id, "计划", J.s(item, "text"), true);
                break;
            default:
                break;
        }
    }

    private void setPatches(String id, JSONArray changes) {
        if (id.isEmpty()) return;
        itemPatches.remove(id);
        if (changes.length() == 0) return;
        List<Patch> list = new ArrayList<>();
        int remaining = DIFF_CHARS;
        for (int i = 0; i < Math.min(80, changes.length()) && remaining > 0; i++) {
            JSONObject f = changes.optJSONObject(i);
            String diff = head(J.s(f, "diff"), Math.min(remaining, 48000));
            String path = J.s(f, "path");
            JSONObject kind=J.object(f,"kind");
            String move=J.s(kind,"movePath");
            if (move.isEmpty()) move=J.s(kind,"move_path");
            boolean complete=!path.isEmpty() && path.length()<=1000 && diff.equals(J.s(f,"diff"))
                    && (diff.length()<remaining || i+1==changes.length());
            list.add(new Patch(head(path,1000),J.s(kind,"type"),diff,move,complete));
            remaining -= diff.length();
        }
        itemPatches.put(id, list);
        while (itemPatches.size() > 5) itemPatches.remove(itemPatches.keySet().iterator().next());
    }

    List<Patch> patches(String itemId) {
        List<Patch> result = new ArrayList<>();
        if (itemId != null) {
            List<Patch> group = itemPatches.get(itemId);
            if (group != null) result.addAll(group);
            return result;
        }
        String latest = "";
        for (String diff:turnDiffs.values()) latest=diff;
        if (!latest.isEmpty()) result.addAll(splitDiff(latest));
        else for (List<Patch> group : itemPatches.values()) result.addAll(group);
        return result;
    }

    static List<Patch> splitDiff(String patch) {
        List<Patch> result = new ArrayList<>();
        String path = patch.startsWith("未纳入快照 · ") ? "未纳入快照" : "本轮变更";
        int start = 0, offset = 0;
        for (String line : patch.split("\n", -1)) {
            if (line.startsWith("diff --git ")) {
                if (offset > start) result.add(new Patch(path, "", patch.substring(start, offset)));
                if (result.size() >= 80) return result;
                start = offset;
                int to = line.lastIndexOf(" b/");
                path = to >= 0 ? line.substring(to + 3) : line.substring(11);
            }
            offset += line.length() + 1;
        }
        if (start < patch.length()) result.add(new Patch(path, "", patch.substring(start)));
        return result;
    }

    static boolean visibleText(String text) {
        for (int i = 0; i < text.length();) {
            int cp = text.codePointAt(i);
            if (!Character.isWhitespace(cp) && !Character.isSpaceChar(cp)
                    && !Character.isISOControl(cp) && Character.getType(cp) != Character.FORMAT)
                return true;
            i += Character.charCount(cp);
        }
        return false;
    }

    private void replace(String id, String label, String value, boolean keepOnEmpty) {
        // Final events and thread snapshots may contain only whitespace after a real stream.
        if (keepOnEmpty && rows.containsKey(id)
                && (value.isEmpty() || "回复".equals(label) && !visibleText(value))) return;
        Row r = new Row(label, J.clean(value));
        r.turnId = turn;
        Row old = rows.get(id);
        if (old != null) {
            if ("回复".equals(label)) r.processNote = old.processNote;
            r.checkpoint = old.checkpoint;
            r.failed=old.failed;
            r.exitCode=old.exitCode;
            r.durationMs = old.durationMs;
            r.kind = old.kind;
            r.complete = old.complete;
            r.before=old.before;
            r.prompt=old.prompt;
            if (r.title.isEmpty()) r.title = old.title;
            if (r.turnId.isEmpty()) r.turnId = old.turnId;
        }
        rows.put(id, r);
    }

    private void append(String id, String label, String delta) {
        if (id.isEmpty() || delta.isEmpty()) return;
        Row row = rows.get(id);
        if (row == null) replace(id, label, delta, false);
        else {
            boolean hidden = row.blankReply();
            row.value = row.value + J.clean(delta);
            // Rebuild the key list only once, when the first visible delta arrives.
            if (hidden && !row.blankReply()) revision++;
        }
    }

    static String head(String s, int max) {
        if (s.length() <= max) return s;
        int end = max;
        if (end > 0 && Character.isHighSurrogate(s.charAt(end - 1))) end--;
        return s.substring(0, end) + "\n[后文已截断]\n";
    }

    String transcript() {
        StringBuilder b = new StringBuilder();
        for (Row row : rows.values())
            if (!row.blankReply()) b.append('〔').append(row.type).append("〕\n").append(row.value.trim()).append("\n\n");
        return b.toString();
    }
}
