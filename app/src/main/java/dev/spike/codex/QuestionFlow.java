package dev.spike.codex;

import java.util.function.BiConsumer;
import java.util.function.Predicate;

/** One popup per request. A dismissed dialog remains accessible through its entry. */
final class QuestionFlow {
    UserQuestion current;
    private SessionState.Row source;
    private UserQuestion parsed;
    private final java.util.Map<SessionState.Row,UserQuestion> answers=new java.util.WeakHashMap<>();

    boolean update(SessionState s,boolean idle,boolean blocked) {
        UserQuestion next=s.pendingQuestion();
        if (next==null && idle && !blocked && !s.active && !s.resuming) {
            SessionState.Row row=UserQuestion.lastReply(s);
            if (source!=row) {
                source=row;
                parsed=row==null?null:answers.get(row);
                if(row!=null && parsed==null){
                    parsed=UserQuestion.parse(row.value);
                    if(parsed!=null)answers.put(row,parsed);
                }
            }
            if (parsed!=null && !parsed.sent) next=parsed;
        }
        // An approval may coexist with an independent native question.
        if (next==current) return false;
        current=next;
        return true;
    }

    boolean submit(UserQuestion q,SessionState s,boolean idle,boolean skip,
            BiConsumer<UserQuestion,Boolean> reply,Predicate<String> send) {
        if (q==null || current!=q || q.sent) return false;
        if (q.id!=null) {
            if (!s.current(q)) return false;
            reply.accept(q,skip);
        } else {
            if (!idle || s.pendingQuestion()!=null || s.active || source!=UserQuestion.lastReply(s)) return false;
            if (!skip && !send.test(q.message())) return false;
            q.sent=true;
            q.clear();
        }
        return q.sent;
    }
}
