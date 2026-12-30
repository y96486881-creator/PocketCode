package dev.spike.codex;

import java.io.File;
import org.json.*;

/** Independent history page. Does not own an RPC, native handle, or the running session. */
final class BrowseSession {
    final SessionState state=new SessionState();
    final String id,scope,project,title,storage,directory;
    String draft;
    boolean dirty;
    String warning="";

    BrowseSession(String running,String expected,String slot,JSONObject data) {
        id=J.s(data,"id");
        scope=J.s(data,"scope");
        project=J.s(data,"project");
        if (id.equals(running) || !expected.equals(id) || !slot.equals(scope)
                || !id.matches("[a-f0-9]{32}") || !scope.matches("[a-f0-9]{32}")
                || !project.matches("[\\p{L}0-9_ -]{1,54}")) throw new IllegalArgumentException();
        title=HistoryStore.Item.cleanTitle(J.s(data,"title"));
        draft=J.s(data,"draft");
        storage=data.optString("storage",WorkspaceBinding.LEGACY);
        directory=J.s(data,"directory");
        PhoneEvents.restore(state,data);
    }

    boolean enqueue() {
        if (Credentials.containsKey(draft) || state.outbox.offer(draft.trim(),Outbox.Mode.QUEUE)==null)
            return false;
        state.outbox.pause(); // Tapping Resume in B is the only action that submits these messages.
        draft="";
        dirty=true;
        return true;
    }

    // Run only on the serialized archive executor. Preserve attachments, pin, rename, and all
    // engine-owned metadata. An old running marker must not be erased by a draft edit.
    Runnable save(File history,String safeDraft,java.util.function.Consumer<Exception> error) {
        JSONArray messages=state.outbox.freeze();
        boolean plan=state.plan;
        return ()->{
            try {
                File file=new File(history,id+".json");
                JSONObject data;
                if (file.isFile()) {
                    data=HistoryStore.read(file);
                    if (!id.equals(J.s(data,"id")) || !scope.equals(J.s(data,"scope"))
                            || !project.equals(J.s(data,"project"))) throw new IllegalArgumentException();
                } else {
                    SessionState fresh=new SessionState();
                    fresh.plan=plan;
                    data=PhoneEvents.save(fresh,id,scope,project,title,false);
                    J.put(data,"storage",storage);
                    J.put(data,"directory",directory);
                }
                J.put(data,"time",System.currentTimeMillis());
                J.put(data,"draft",safeDraft);
                J.put(data,"outbox121",messages);
                HistoryStore.persist(history,data);
            } catch (Exception e) {error.accept(e);}
        };
    }
}
