package dev.spike.codex;

import org.json.*;

/** Main-thread lease and bounded, read-only v2 progress probes. */
final class TurnGuard {
    static final long LEASE = 180000, RENEW = 90000, QUIET = 90000, DEADLINE = 15000;

    /** One sequence per session and failure source. Tree IDs measure net contents,
     * independent of timestamps, transient edits, Git index or checkpoint labels. */
    static final class Thrash {
        private String last="", tree="", event="";
        private int repeats;
        private static final java.util.regex.Pattern ERROR=java.util.regex.Pattern.compile(
                "(?i)error\\b|exception|panic|fatal|compiler\\.err|失败|错误|failed|cannot find|not found");
        static String fingerprint(String detail) {
            String text=J.clean(Credentials.redact(detail,""))
                    .replaceAll("\\x1b\\[[0-9;]*m","")
                    .replaceAll("(?i)\\b(?:\\d{4}-\\d\\d-\\d\\d[T ])?\\d\\d:\\d\\d:\\d\\d(?:\\.\\d+)?Z?","")
                    .replaceAll("(?i)\\b\\d+(?:\\.\\d+)?\\s*(ms|seconds?|s)\\b","")
                    .replaceAll("(?i)\\b(pid|line)\\s*[=: ]\\s*\\d+","$1")
                    .replaceAll(":\\d+(?::\\d+)?(?=[: )]|$)",":#")
                    .replaceAll("tool-[A-Za-z0-9_-]+\\.log","tool.log");
            StringBuilder errors=new StringBuilder();
            for(String line:text.split("\\n")) {
                if(ERROR.matcher(line).find() || line.trim().startsWith("symbol:"))
                    errors.append(line.trim()).append(' ');
                if(errors.length()>420)break;
            }
            return SessionState.head((errors.length()==0?text:errors.toString())
                    .replaceAll("\\s+"," ").trim(),420);
        }
        synchronized void reset() {last=tree=event="";repeats=0;}
        synchronized String observe(String id,String message,String netTree) {
            if(id.isEmpty() || id.equals(event))return "";
            String next=fingerprint(message);
            if(next.isEmpty() || netTree.isEmpty()){reset();return "";}
            repeats=last.equals(next) && tree.equals(netTree)?repeats+1:1;
            last=next;
            tree=netTree;
            event=id;
            return repeats==3?"连续 3 次同类失败，项目内容没有变化，已暂停。\n"+next:"";
        }
    }

    interface Power {
        void acquire(long millis);

        void release();
    }

    private final Power power;
    long generation, lastEvent, lastProbe;
    int misses;
    boolean active, checking;

    TurnGuard(Power power) {
        this.power = power;
    }

    long start(long now) {
        stop();
        active = true;
        lastEvent = now;
        lastProbe = 0;
        misses = 0;
        return generation;
    }

    boolean renew(long token) {
        if (!active || token != generation) return false;
        power.acquire(LEASE);
        return true;
    }

    void stop() {
        generation++;
        checking = false;
        if (active) {
            active = false;
            power.release();
        }
    }

    void progress(long now) {
        lastEvent = now;
        misses = 0;
    }

    boolean probe(long now, boolean forced) {
        if (!active
                || checking
                || !forced && now - lastEvent < QUIET
                || lastProbe > 0 && now - lastProbe < 10000) return false;
        lastProbe = now;
        checking = true;
        return true;
    }

    boolean missed(long token) {
        if (token != generation || !active) return false;
        checking = false;
        return ++misses >= 2;
    }

    static JSONObject params(String thread, boolean full) {
        return J.obj(
                "threadId",
                thread,
                "limit",
                1,
                "sortDirection",
                "desc",
                "itemsView",
                full ? "full" : "notLoaded");
    }

    static JSONObject matching(JSONObject result, String turn) {
        JSONObject latest = J.array(result, "data").optJSONObject(0);
        return !turn.isEmpty() && turn.equals(J.s(latest, "id")) ? latest : null;
    }

    static boolean terminal(JSONObject turn) {
        String status = J.s(turn, "status");
        return status.equals("completed")
                || status.equals("failed")
                || status.equals("interrupted");
    }
}
