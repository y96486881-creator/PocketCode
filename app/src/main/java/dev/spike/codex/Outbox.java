package dev.spike.codex;

import org.json.*;

import java.util.*;
import java.io.*;
import java.nio.file.*;
import java.util.regex.Pattern;

/** Owned by a single conversation on the reducer thread. Restore never submits work. */
final class Outbox {
    static final int LIMIT = 8;

    enum Mode {
        STEER,
        QUEUE
    }

    static final class Message {
        final String text;
        boolean uncertain;

        // Only private basenames survive a snapshot. Resolve again at dispatch, never from a URI.
        final List<String> images;

        private Message(String text,List<String> names) {
            this.text=text;
            images=Collections.unmodifiableList(new ArrayList<>(names));
        }

        String badge(){return (uncertain?" · 提交未确认":"")+(images.isEmpty()?"":" · "+images.size()+" 张图片");}

        List<String> resolve(File dir) throws IOException {
            List<String> result=new ArrayList<>();
            for(String name:images){
                File f=WorkspaceFiles.resolve(dir,name);
                if(!Files.isRegularFile(f.toPath(),LinkOption.NOFOLLOW_LINKS)
                        || f.length()==0 || f.length()>12L*1024*1024)throw new IOException();
                result.add(f.getPath());
            }
            return result;
        }

        Object snapshot(){
            return images.isEmpty() && !uncertain?text:J.obj("text",text,"images",new JSONArray(images),"uncertain",uncertain);
        }
    }
    static final Pattern IMAGE=Pattern.compile("img-([0-9]+-[a-f0-9]{6}[.](jpg|webp|png)|inspect-[a-f0-9-]{36}[.]webp)");

    static void dispose(File dir,Collection<String> names){
        for(String name:names)try{
            if(IMAGE.matcher(name).matches() && dir.getAbsoluteFile().equals(dir.getCanonicalFile()))
                Files.deleteIfExists(new File(dir,name).toPath());
        }catch(IOException ignored){ /* orphan cleanup can retry */ }
    }

    Set<String> attachments(){
        Set<String> images=new HashSet<>();
        for(Message m:waiting)images.addAll(m.images);
        if(sending!=null)images.addAll(sending.images);
        return images;
    }

    private final ArrayDeque<Message> waiting = new ArrayDeque<>();
    private Message sending;
    boolean paused;

    static Mode mode(boolean queue, boolean interactive, boolean attached, String turn) {
        return !queue && interactive && attached && !turn.isEmpty() ? Mode.STEER : Mode.QUEUE;
    }

    int size() {
        return waiting.size() + (sending == null ? 0 : 1);
    }

    List<Message> items() {
        return new ArrayList<>(waiting);
    }

    boolean busy() {
        return sending != null;
    }

    boolean current(Message m) {
        return m != null && sending == m;
    }

    Message offer(String text, Mode mode) {
        return offer(text,Collections.emptyList(),mode);
    }

    Message offer(String text,List<String> names,Mode mode) {
        if ((text.trim().isEmpty() && names.isEmpty()) || Handoff.count(text)>Handoff.LIMIT
                || size()>=LIMIT || names.size()>4 || !names.isEmpty() && mode==Mode.STEER)return null;
        Set<String> used=attachments();
        for(String name:names)if(!IMAGE.matcher(name).matches() || !used.add(name))return null;
        Message m = new Message(text,names);
        if (mode == Mode.STEER) {
            if (busy()) return null;
            sending = m;
        } else waiting.addLast(m);
        return m;
    }

    boolean stage(Message m) {
        if(m==null || next()!=m) return false;
        sending=waiting.removeFirst();
        sending.uncertain=false;
        return true;
    }

    boolean needsReview() {
        return !waiting.isEmpty() && waiting.getFirst().uncertain;
    }

    void failedStart(Message m,boolean submitted) {
        if(m==null) return;
        m.uncertain=submitted;
        if(current(m))resolve(m,false);
        paused=true;
    }

    boolean resolve(Message m, boolean success) {
        if (!current(m)) return false;
        sending = null;
        if (!success) {
            waiting.addFirst(m);
            paused = true;
        }
        return true;
    }

    void pause() {
        if (sending != null) resolve(sending, false);
        paused = !waiting.isEmpty();
    }

    boolean revoke(Message m) {
        boolean removed = waiting.remove(m);
        if (waiting.isEmpty()) paused = false;
        return removed;
    }

    Message next() {
        return paused || busy() ? null : waiting.peekFirst();
    }

    void clear() {
        waiting.clear();
        sending = null;
        paused = false;
    }

    JSONArray freeze() {
        JSONArray result = new JSONArray();
        if (sending != null) result.put(J.obj("text",sending.text,"images",new JSONArray(sending.images),
                "sending173",true));
        for (Message m : waiting) result.put(m.snapshot());
        return result;
    }

    void restore(JSONArray rows) {
        clear();
        for (int i = 0; i < Math.min(rows.length(), LIMIT); i++) {
            JSONObject obj=rows.optJSONObject(i);
            if(obj==null){
                String text=rows.opt(i) instanceof String?rows.optString(i,""):"";
                if(!Credentials.containsKey(text))offer(text,Mode.QUEUE);
                continue;
            }
            String text=J.s(obj,"text");
            JSONArray a=J.array(obj,"images");
            boolean uncertain=obj.optBoolean("sending173") || obj.optBoolean("uncertain");
            if(a.length()==0 && !uncertain || a.length()>4 || Credentials.containsKey(text))continue;
            List<String> names=new ArrayList<>();
            for(int n=0;n<a.length();n++)names.add(a.optString(n,""));
            Message restored=offer(text,names,Mode.QUEUE);
            if(restored!=null)restored.uncertain=uncertain;
        }
        paused = !waiting.isEmpty();
    }
}
