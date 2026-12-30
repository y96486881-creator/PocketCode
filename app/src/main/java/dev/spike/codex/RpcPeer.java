package dev.spike.codex;

import java.util.LinkedHashMap;
import java.util.Map;
import org.json.JSONObject;

/** A single JSONL/WS connection. The caller serializes all operations. */
final class RpcPeer {
    interface Wire { boolean send(String s); }
    interface Callback { void accept(JSONObject result, JSONObject error); }
    interface Events { void receive(Object id, String method, JSONObject params); }
    private final Wire wire;
    private final Events events;
    private final Map<String, Callback> pending = new LinkedHashMap<>();
    private final String prefix;
    private long next;

    RpcPeer(Wire wire, Events events, String prefix) {
        this.wire = wire; this.events = events; this.prefix = prefix;
    }
    String call(String method, JSONObject params, Callback callback) {
        String id = prefix + "-" + (++next);
        pending.put(id, callback);
        if (!wire.send(J.obj("id", id, "method", method, "params", params).toString())) {
            fail(id, "socket_not_writable");
        }
        return id;
    }
    void fail(String id, String code) {
        Callback cb = pending.remove(id);
        if (cb != null) cb.accept(null, J.obj("code", -32099, "message", code));
    }
    boolean notify(String method) { return wire.send(J.obj("method", method).toString()); }
    boolean reply(Object id, JSONObject result) {
        return wire.send(J.obj("id", id, "result", result).toString());
    }
    boolean reject(Object id) {
        return wire.send(J.obj("id", id, "error", J.obj("code", -32601,
            "message", "Request type unavailable in this prototype")).toString());
    }
    void accept(JSONObject msg) {
        String method = J.s(msg, "method");
        Object id = msg.isNull("id") ? null : msg.opt("id");
        if (!method.isEmpty()) {
            events.receive(id, method, J.object(msg, "params"));
        } else if (id != null) {
            Callback callback = pending.remove(String.valueOf(id));
            if (callback != null) callback.accept(J.object(msg, "result"), msg.optJSONObject("error"));
        }
    }
    void close() { pending.clear(); }
}
