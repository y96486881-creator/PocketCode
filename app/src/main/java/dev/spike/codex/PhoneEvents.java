package dev.spike.codex;

import org.json.*;

import java.util.*;

/** Translate CLI JSONL events. Item numbers start again after every exec resume. */
final class PhoneEvents {
    final SessionState s;
    final String prefix;
    boolean terminal, failed;
    String problem = "", lastReconnect = "";
    int reconnects;
    JSONObject lastUsage = new JSONObject();
    final boolean resumed;

    PhoneEvents(SessionState s, String turn) {
        this.s = s;
        resumed = !s.thread.isEmpty();
        prefix = "cli-" + turn + "-";
    }

    void emit(String label, String id, String text) {
        emit(label, id, text, "");
    }

    void emit(String label, String id, String text, String title) {
        if (text.isEmpty()) return;
        SessionState.Row row = new SessionState.Row(label, J.clean(text));
        if (row.blankReply()) return;
        row.title = J.clean(title).replace("\n", " ").trim();
        row.turnId = prefix;
        s.rows.put(prefix + id, row);
    }

    void receive(JSONObject o) {
        String type = J.s(o, "type");
        JSONObject item = J.object(o, "item");
        String id = J.s(item, "id");
        switch (type) {
            case "thread.started":
                String tid = J.s(o, "thread_id");
                if (Profile.validId(tid)) {
                    if (!s.thread.isEmpty() && !s.thread.equals(tid)) {
                        failed = true;
                        problem = "会话标识已改变，请检查历史记录";
                    } else s.thread = tid;
                }
                break;
            case "turn.started":
                s.start(prefix);
                s.active = true;
                s.cached = -1;
                break;
            case "turn.completed":
                if (terminal) break;
                terminal = true;
                s.focus.clear();
                s.transition(SessionState.Phase.NEXT,"",false,SessionState.monotonicMs());
                s.trace(prefix).finish(true, -1);
                s.revision++;
                s.turn = "";
                JSONObject raw = J.object(o, "usage"), totals = PerfTelemetry.execTotals(raw);
                lastUsage = PerfTelemetry.execDelta(totals, s.execTotals, resumed);
                s.execTotals = totals;
                Usage.setTurn(s, lastUsage);
                Usage.setTotal(s, totals);
                JSONObject last = PerfTelemetry.execTotals(J.object(raw, "last_token_usage"));
                s.approxContext = last.length() == 0;
                Usage.setLast(s, s.approxContext ? lastUsage : last);
                long win = Usage.window(raw);
                if (win <= 0) win = Usage.window(o);
                if (win > 0) s.contextWindow = win;
                break;
            case "turn.failed":
                s.focus.clear();
                s.transition(SessionState.Phase.NEXT,"",false,SessionState.monotonicMs());
                s.trace(prefix).finish(false, -1);
                s.revision++;
                s.turn = "";
                failed = true;
                terminal = true;
                String outcome = Profile.errorEvent(J.object(o, "error"));
                if (!outcome.isEmpty()) problem = outcome;
                break;
            case "error":
                if (J.s(o, "message").toLowerCase(Locale.ROOT).startsWith("reconnecting")
                        || o.optBoolean("willRetry")) {
                    reconnects++;
                    lastReconnect = J.clean(J.s(o, "message"));
                    break;
                }
                String issue = Profile.errorEvent(o);
                if (!issue.isEmpty()) problem = issue;
                break;
            case "item.updated":
            case "item.started":
            case "item.completed":
                String kind = J.s(item, "type");
                switch (kind) {
                    case "agent_message":
                        emit("回复", id, J.s(item, "text"));
                        break;
                    case "reasoning":
                        emit("思考",id,J.s(item,"text"));
                        break;
                    case "mcp_tool_call":
                    case "web_search":
                        emit("工具",id,kind+" · "+SessionState.stepStatus(J.s(item,"status")));
                        break;
                    case "command_execution":
                        {
                            String hdr =
                                    J.s(item, "command")
                                            + (item.isNull("exit_code")
                                                    ? ""
                                                    : "  ·  退出码 " + item.optInt("exit_code"));
                            emit("命令", id, hdr + "\n" + J.s(item, "aggregated_output"), hdr);
                            break;
                        }
                    case "file_change":
                        JSONArray a = J.array(item, "changes");
                        StringBuilder b = new StringBuilder();
                        for (int i = 0; i < a.length(); i++) {
                            JSONObject change = a.optJSONObject(i);
                            b.append(J.s(change, "kind"))
                                    .append("   ")
                                    .append(J.s(change, "path"))
                                    .append('\n');
                        }
                        emit("文件", id, b.length() == 0 ? "文件变更" : b.toString());
                        break;
                    case "error":
                        if (!"warning".equalsIgnoreCase(J.s(item, "severity")))
                            error(J.s(item, "message"));
                        else if (J.s(item, "message").contains("service tier")
                                && J.s(item, "message").contains("omitted"))
                            s.notice("当前模型未声明支持 Fast，本轮已降级。可在模型组关闭 Fast。");
                        break;
                    case "collab_tool_call":
                    case "sub_agent_activity":
                        emit("子任务", id, "子任务 · " + SessionState.stepStatus(J.s(item, "status")));
                        break;
                    case "todo_list":
                        StringBuilder todo = new StringBuilder();
                        JSONArray items = J.array(item, "items");
                        for (int i = 0; i < items.length(); i++) {
                            JSONObject x = items.optJSONObject(i);
                            if (x != null)
                                todo.append(x.optBoolean("completed") ? "✓  " : "○  ")
                                        .append(J.s(x, "text"))
                                        .append('\n');
                        }
                        emit("计划", id, todo.toString());
                        break;
                }
                s.track(prefix + id, prefix, item, type.equals("item.completed"));
                if ("item.updated".equals(type) && prefix.equals(s.turn))
                    s.transition(s.phaseKind,prefix+id,true,SessionState.monotonicMs());
                break;
        }
    }

    void error(String text) {
        String e = Profile.issue(text);
        if (!e.isEmpty()) problem = Profile.choose(e, problem);
    }

    boolean ok(int exit) {
        return terminal && !failed && exit == 0 && !s.thread.isEmpty();
    }

    static String localizeStatus(String value) {
        return value.replaceFirst("^((?:[0-9]+ 个变更 · |子任务 · |(?:web_search|mcp_tool_call) · |(?:mcpToolCall|webSearch|dynamicToolCall|imageGeneration|imageView) · [^\\n]* )?)completed(?=\\n|$)", "$1已完成");
    }

    static JSONObject save(
            SessionState s,
            String local,
            String scope,
            String project,
            String title,
            boolean busy) {
        return freeze(s, local, scope, project, title, busy).get();
    }

    // Capture immutable references on the reducer thread. Build row JSON and encode on archive.
    static java.util.function.Supplier<JSONObject> freeze(
            SessionState s,
            String local,
            String scope,
            String project,
            String title,
            boolean busy) {
        return freeze(s,local,scope,project,title,busy,text->Credentials.redact(text,""));
    }

    static java.util.function.Supplier<JSONObject> freeze(
            SessionState s,String local,String scope,String project,String title,boolean busy,
            java.util.function.UnaryOperator<String> clean) {
        List<String[]> snapshot = new ArrayList<>(s.rows.size());
        s.rows.forEach(
                (k, r) -> {
                    if (!r.blankReply() || !r.before.isEmpty() || !r.checkpoint.isEmpty())
                        snapshot.add(
                                new String[] {
                                    k,
                                    r.type,
                                    r.title,
                                    r.value,
                                    r.turnId,
                                    r.checkpoint,
                                    r.processNote ? "1" : "", r.before, r.prompt, r.failed ? "1" : "",
                                    r.exitCode==null?"":r.exitCode.toString(),
                                    r.kind.name(), Long.toString(r.durationMs), r.complete ? "1" : "", r.command()?"1":""
                                });
                });
        JSONArray traces = new JSONArray();
        for (TurnTrace t : s.traces.values()) traces.put(t.json());
        JSONObject meta =
                J.obj(
                        "id",
                        local,
                        "scope",
                        scope,
                        "project",
                        project,
                        "title",
                        title,
                        "thread",
                        s.thread,
                        "execTotals",
                        s.execTotals,
                        "forkedFromId",
                        s.forkedFromId,
                        "parentLocal",
                        s.parentLocal,
                        "running",
                        busy,
                        "time",
                        System.currentTimeMillis(),
                        "traces",
                        traces,
                        "latest",
                        s.latest);
        J.put(meta,"harness170",J.obj("turns",s.budget.turns,"warned",s.budget.warned,
                "requests173",s.budget.turns,"usageTurn173",s.budget.settledTurn,"usageTotal173",s.budget.tokens,
                "settlement173",s.budget.settlement,"usageItem173",s.budget.item,
                "handoff",clean.apply(s.budget.draft),"routing",s.routing,
                "verified",s.greenRef,"status",clean.apply(s.verification),"map",s.map.saved()));
        J.put(meta,"pendingTerminal140",s.terminalPending);
        J.put(meta, "plan140", s.plan);
        J.put(meta, "resume130", s.resumeOffered);
        J.put(meta, "outbox121", s.outbox.freeze());
        // The request belongs to the live transport. Save context, never form values or a reusable RPC.
        JSONArray waiting=new JSONArray();
        for(UserQuestion q:s.questions.values())if(!q.sent){
            JSONArray prompts=new JSONArray();
            for(UserQuestion.Prompt p:q.prompts){
                JSONArray choices=new JSONArray();
                if(!p.secret)for(String label:p.options.keySet())choices.put(clean.apply(label));
                prompts.put(J.obj("question",p.secret?"私密问题":clean.apply(p.text),"choices",choices));
            }
            waiting.put(J.obj("turn",clean.apply(q.turn),"blocking",q.blocking,"prompts",prompts));
        }
        if(waiting.length()>0)J.put(meta,"waiting163",waiting);
        if (s.boundFast != null) J.put(meta, "boundFast", s.boundFast);
        J.put(meta, "usage110", Usage.save(s));
        J.put(meta, "reviewRef", s.reviewRef);
        J.put(meta, "redo", new JSONObject(s.redo));
        J.put(meta, "lastStats", s.recentStats);
        J.put(meta, "sessionStats", s.sessionStats);
        return () -> {
            // Keep the newest command tails first. Never shrink user messages or replies.
            int remaining=4<<20;
            for(int i=snapshot.size()-1;i>=0;i--) {
                String[] row=snapshot.get(i);
                if(!"1".equals(row[14])) continue;
                String value=row[3];
                int keep=Math.min(remaining,16384);
                if(value.length()>keep) {
                    int at=value.length()-keep;
                    if(at<value.length() && Character.isLowSurrogate(value.charAt(at))) at++;
                    row[3]="[历史命令输出已截短]\n"+value.substring(at);
                }
                remaining-=Math.min(keep,value.length());
            }
            JSONArray rows = new JSONArray();
            for (String[] r : snapshot)
                rows.put(
                        J.obj(
                                "id",
                                r[0],
                                "label",
                                r[1],
                                "title",
                                r[2],
                                "text",
                                r[3],
                                "turnId",
                                r[4],
                                "checkpoint",
                                r[5],
                                "process121",
                                "1".equals(r[6]), "before140", r[7], "prompt140", r[8], "failed150", "1".equals(r[9]),
                                "commandExit",r[10].isEmpty()?null:Integer.valueOf(r[10]),
                                "activity164", r[11], "duration164", Long.valueOf(r[12]),
                                "done164", "1".equals(r[13])));
            return J.put(meta, "rows", rows);
        };
    }

    static void restore(SessionState s, JSONObject o) {
        String id = J.s(o, "thread");
        s.clear(Profile.validId(id) ? id : "");
        s.terminalPending=o.optBoolean("pendingTerminal140");
        s.plan=o.optBoolean("plan140");
        s.execTotals = PerfTelemetry.execTotals(J.object(o, "execTotals"));
        s.forkedFromId = J.s(o, "forkedFromId");
        s.parentLocal = J.s(o, "parentLocal");
        s.latest = J.s(o, "latest");
        s.resumeOffered =
                !s.thread.isEmpty() && (o.optBoolean("running") || o.optBoolean("resume130"));
        s.outbox.restore(J.array(o, "outbox121"));
        if (o.opt("boundFast") instanceof Boolean) s.boundFast = o.optBoolean("boundFast");
        s.reviewRef = J.s(o, "reviewRef");
        JSONObject redo = J.object(o, "redo");
        for (Iterator<String> keys = redo.keys(); keys.hasNext(); ) {
            String name = keys.next();
            s.redo.put(name, J.s(redo, name));
        }
        s.recentStats = J.object(o, "lastStats");
        s.sessionStats = J.object(o, "sessionStats");
        JSONObject h=J.object(o,"harness170");
        s.budget.turns=Math.max(0,h.optInt("requests173",h.optInt("turns",s.sessionStats.optInt("rounds"))));
        s.budget.settledTurn=J.s(h,"usageTurn173");
        s.budget.tokens=h.optLong("usageTotal173");
        s.budget.settlement=J.s(h,"settlement173");
        s.budget.item=J.s(h,"usageItem173");
        s.budget.warned=h.optInt("warned");
        String prepared=J.s(h,"handoff");
        if(Handoff.count(prepared)<=Handoff.LIMIT)s.budget.draft=prepared;
        s.routing=Math.max(0,Math.min(3,h.optInt("routing")));
        s.greenRef=J.s(h,"verified");
        s.verification=J.s(h,"status");
        if(!h.isNull("map"))s.map.restore(J.s(h,"map"));
        Usage.restore(s, o);
        JSONArray traces = J.array(o, "traces");
        for (int i = 0; i < traces.length(); i++) {
            TurnTrace t = TurnTrace.read(traces.optJSONObject(i));
            s.traces.put(t.id, t);
        }
        JSONArray rows = J.array(o, "rows");
        for (int i = 0; i < rows.length(); i++) {
            JSONObject r = rows.optJSONObject(i);
            SessionState.Row row =
                    new SessionState.Row(J.clean(J.s(r, "label")), J.clean(J.s(r, "text")));
            row.processNote = r.optBoolean("process121", row.processNote);
            row.failed=r.optBoolean("failed150");
            if(!r.isNull("commandExit"))row.exitCode=r.optInt("commandExit");
            row.title = J.clean(J.s(r, "title"));
            // Migrate generated status labels in older timelines, never command output or paths.
            if (row.type.equals("文件") || row.type.equals("工具") || row.type.equals("子任务")) {
                row.value = localizeStatus(row.value);
                row.title = localizeStatus(row.title);
            }
            row.durationMs = r.optLong("duration164", -1);
            row.complete = r.optBoolean("done164", row.exitCode != null);
            if (r.has("activity164")) {
                try { row.kind = ActivityBatch.Kind.valueOf(J.s(r, "activity164")); }
                catch (IllegalArgumentException ignored) {}
            } else if (row.command()) {
                row.kind = ActivityBatch.classify(J.obj("command", row.title), row);
            }
            row.turnId = J.s(r, "turnId");
            row.before=J.s(r,"before140");
            row.prompt=J.s(r,"prompt140");
            row.checkpoint = J.s(r, "checkpoint");
            String key = J.s(r, "id");
            if (row.blankReply() && row.before.isEmpty() && row.checkpoint.isEmpty()) continue;
            s.rows.put(key, row);
            if (row.tool() && !row.turnId.isEmpty()) s.trace(row.turnId).steps.add(key);
        }
        if (s.latest.isEmpty() && !s.traces.isEmpty()) {
            for (String traceId : s.traces.keySet()) s.latest = traceId;
        }
        JSONArray pending=J.array(o,"waiting163");
        for(int n=0;n<pending.length();n++){
            JSONArray prompts=J.array(pending.optJSONObject(n),"prompts");
            StringBuilder message=new StringBuilder("上次任务等待回答，原请求已失效");
            for(int i=0;i<prompts.length();i++){
                JSONObject prompt=prompts.optJSONObject(i);
                message.append('\n').append(J.clean(J.s(prompt,"question")));
                JSONArray labels=J.array(prompt,"choices");
                for(int k=0;k<labels.length();k++)message.append("\n · ").append(J.clean(labels.optString(k)));
            }
            s.notice(message.toString());
        }
        if (o.optBoolean("running")) s.notice("上次运行未收到结束确认。已恢复本地对话，没有重新提交任务。");
    }
}
