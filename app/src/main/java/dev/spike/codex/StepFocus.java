package dev.spike.codex;

import java.util.*;

/** Parallel tools may finish out of order. Only the last started live tool owns focus. */
final class StepFocus {
    private final LinkedHashMap<String, long[]> running = new LinkedHashMap<>();
    private final Set<String> finished = new HashSet<>();
    private String current = "";
    // UI choices belong to the row, not to the lifetime of the running process.
    private final Map<String,Boolean> locks=new HashMap<>();

    boolean expanded(String id,boolean fallback) {
        return locks.getOrDefault(id,fallback);
    }
    void auto(String id) {locks.remove(id);}
    boolean manual(String id) {return locks.containsKey(id);}
    boolean running(String id) {return running.containsKey(id);}
    long seconds(String id,long now) {
        return millis(id, now) / 1000;
    }
    long millis(String id,long now) {
        long[] t=running.get(id);
        return t==null?0:Math.max(0,now-t[0])/1000000L;
    }
    boolean pinned(String id) {return Boolean.TRUE.equals(locks.get(id));}
    void toggle(String id,boolean fallback) {locks.put(id,!expanded(id,fallback));}
    void resetSession() {clear();locks.clear();}

    static String preview(SessionState.Row row) {
        String tail=J.tail(row.value,240).trim();
        int split=tail.lastIndexOf('\n');
        return SessionState.head(tail.substring(split+1).trim(),120).split("\\n")[0];
    }

    void update(String id, boolean done, long now) {
        if (id.isEmpty() || finished.contains(id)) return;
        if (done) {
            finished.add(id);
            running.remove(id);
            if (id.equals(current)) {
                current = "";
                for (String key : running.keySet()) current = key;
            }
        } else {
            long[] times = running.get(id);
            if (times == null) {
                current = id;
                running.put(id, new long[] {now, now});
            } else times[1] = now;
        }
    }

    void clear() {
        running.clear();
        finished.clear();
        current = "";
    }

    String current() {
        return current;
    }

    String timing(long now) {
        long[] time = running.get(current);
        if (time == null) return "";
        return "已用 "
                + Math.max(0, now - time[0]) / 1000000000L
                + " 秒 · 静默 "
                + Math.max(0, now - time[1]) / 1000000000L
                + " 秒";
    }
}
