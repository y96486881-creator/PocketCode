package dev.spike.codex;

import java.io.IOException;
import okio.BufferedSource;

/** Decodes UTF-8 SSE lines without treating TCP chunks as events. */
final class SseDecoder {
    interface Event { boolean onEvent(String event,String data) throws IOException; }
    private static final long LIMIT=2_000_000L;
    static final class LimitExceeded extends IOException { }
    static void read(BufferedSource source,Event emit) throws IOException {
        StringBuilder data=new StringBuilder(); String event=""; boolean first=true;
        while (!source.exhausted()) {
            String line;
            try { line=source.readUtf8LineStrict(LIMIT); }
            catch (java.io.EOFException e) {
                if (source.getBuffer().size()>LIMIT) throw new LimitExceeded();
                return;
            }
            if (first && line.startsWith("\uFEFF")) line=line.substring(1);
            first=false;
            if (line.isEmpty()) {
                if (data.length()>0) {
                    data.setLength(data.length()-1);
                    if (emit.onEvent(event,data.toString())) return;
                }
                data.setLength(0); event=""; continue;
            }
            if (line.charAt(0)==':') continue;
            int colon=line.indexOf(':');
            String field=colon<0?line:line.substring(0,colon);
            String value=colon<0?"":line.substring(colon+1);
            if (value.startsWith(" ")) value=value.substring(1);
            if (field.equals("event")) event=value;
            if (field.equals("data")) {
                if (data.length()+value.length()+1>LIMIT) throw new LimitExceeded();
                data.append(value).append('\n');
            }
        }
    }
    private SseDecoder() { }
}
