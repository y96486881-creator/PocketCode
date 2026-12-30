package dev.spike.codex;

import org.json.JSONObject;

/** Merge adjacent deltas up to the next UI tick. Preserve ordering at every other event. */
final class StreamBatch {
    private final StringBuilder text=new StringBuilder();
    private String method="",item="",turn="";
    private int count;
    boolean offer(SessionState state,String kind,JSONObject p){
        if(!kind.equals("item/reasoning/summaryTextDelta")&&!kind.equals("item/plan/delta")&&!kind.equals("item/agentMessage/delta")&&!kind.equals("item/commandExecution/outputDelta")&&!kind.equals("item/fileChange/outputDelta"))return false;
        String key=J.s(p,"itemId"),tid=J.s(p,"turnId");
        if(!method.equals(kind)||!item.equals(key)||!turn.equals(tid))flush(state);
        method=kind;item=key;turn=tid;text.append(J.s(p,"delta"));count++;
        if(text.length()>=65536)flush(state);return true;
    }
    void flush(SessionState state){
        if(count==0)return;
        state.event(method,J.obj("threadId",state.thread,"turnId",turn,"itemId",item,"delta",text.toString()));
        state.deltas+=count-1;
        text.setLength(0);count=0;
    }
}
