package dev.spike.codex;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import javax.net.ssl.SSLServerSocket;
import org.json.JSONArray;
import org.json.JSONObject;
import okhttp3.OkHttpClient;

/** Offline synthetic-wire tests. This serves ONLY loopback test fixtures and fixed marker text. */
public final class ProbeSmoke {
    private static final String MARKER="codex-android-probe-v1";
    private static final AtomicInteger sseCalls=new AtomicInteger(), wsConnections=new AtomicInteger();
    private static final List<JSONObject> observed=Collections.synchronizedList(new ArrayList<>());
    static X509TrustManager pinnedFixtureTrust;

    private static final String CANARY=java.util.UUID.randomUUID().toString();
    private static final AtomicReference<Throwable> serverIssue=new AtomicReference<>();
    private static final JSONArray checks=new JSONArray();
    private static final AtomicInteger requests=new AtomicInteger();
    private static OkHttpClient client;
    private static String sseUrl, wsUrl;

    public static void main(String[] args) throws Exception {
        if (args.length!=2) throw new IllegalArgumentException("Expected test-only PKCS12 and evidence paths");
        SSLContext context=serverContext(args[0]); SSLContext clientTls=clientContext(args[0]);
        InetSocketAddress address=new InetSocketAddress(InetAddress.getByName("127.0.0.1"),0);
        HttpsServer https=HttpsServer.create(address,32);
        https.setHttpsConfigurator(new HttpsConfigurator(context));
        https.setExecutor(Executors.newCachedThreadPool(r -> { Thread t=new Thread(r,"probe-test-http"); t.setDaemon(true); return t; }));
        https.createContext("/",ProbeSmoke::https); https.start();
        SSLServerSocket websocket=(SSLServerSocket)context.getServerSocketFactory().createServerSocket();
        websocket.bind(address);
        Thread wsLoop=new Thread(() -> acceptWs(websocket),"probe-test-wss"); wsLoop.setDaemon(true); wsLoop.start();
        sseUrl="https://127.0.0.1:"+https.getAddress().getPort();
        wsUrl="https://127.0.0.1:"+websocket.getLocalPort();
        client=ResponsesProbe.directClient().newBuilder().sslSocketFactory(clientTls.getSocketFactory(),pinnedFixtureTrust).build();
        try {
            try (okhttp3.Response check=client.newCall(new okhttp3.Request.Builder().url(sseUrl+"/health").build()).execute()) {
                require(check.code()==404 && check.handshake()!=null,"TLS loopback certificate and status");
            }
            JSONObject sse=run(sseUrl+"/v1/","fixture-ok","sse",10);
            JSONObject ws=run(wsUrl+"/v1/","fixture-ok","ws",10);
            if (serverIssue.get()!=null) throw new AssertionError("fixture failure",serverIssue.get());
            for (JSONObject result:new JSONObject[]{sse,ws}) {
                String mode=result.getString("transport");
                require(result.getInt("roundsRun")==10 && result.getInt("toolEchoPasses")==10 && result.getBoolean("tenRoundGate"),mode+" synthetic echo passes");
                require(result.getInt("roundsWith403Or404")==0 && result.getInt("roundsWithServerError")==0,mode+" no fixture errors");
                require(result.getInt("roundsAfterFirstWithCacheHit")==9 && result.getInt("roundsAfterFirstReportingCachedTokens")==9,mode+" synthetic cache records");
                require(result.getInt("roundsReturningEncryptedReasoning")==10,mode+" opaque item count");
                require(result.getInt("roundsAcceptingEncryptedReplay")==("sse".equals(mode)?10:0),mode+" encrypted replay accounting");
                require(result.getInt("roundsAcceptingPreviousResponseId")==("ws".equals(mode)?10:0),mode+" previous ID accounting");
            }
            require(sseCalls.get()==20 && wsConnections.get()==10,"20 HTTPS requests and 10 WSS upgrades");
            synchronized (observed) {
                require(observed.size()==20,"captured requests");
                String initial=null;
                for (int i=0;i<observed.size();i++) {
                    JSONObject body=observed.get(i);
                    if (!body.getBoolean("stream") || !"high".equals(body.getJSONObject("reasoning").getString("effort")) || body.getBoolean("store")) fail("bad transport parameters");
                    JSONArray input=body.getJSONArray("input");
                    String prefix=input.getJSONObject(0).getString("content");
                    if (initial==null) initial=prefix;
                    if (!prefix.equals(initial)) fail("unstable prefix");
                    if (i%2==0 && input.length()!=1) fail("SSE initial body");
                    if (i%2==1 && (input.length()!=4 || !input.getJSONObject(1).has("encrypted_content") || !"function_call_output".equals(input.getJSONObject(3).getString("type")) || !input.getJSONObject(2).getString("call_id").equals(input.getJSONObject(3).getString("call_id")))) fail("bad opaque history replay");
                }
                checks.put("SSE full history, matching call ID, opaque replay and stable prefix");
            }
            for (String status:new String[]{"401","403","404","429","307"}) {
                int prior=requests.get();
                JSONObject bad=run(sseUrl+"/"+status,"fixture-ok","both",3);
                require(requests.get()==prior+1 && bad.getInt("roundsRun")==1 && bad.getInt("toolEchoPasses")==0 && first(bad).getInt("httpStatus")==Integer.parseInt(status),"HTTP "+status+" stops retries and cross-transport calls");
                if (status.equals("403") || status.equals("404")) require(bad.getInt("roundsWith403Or404")==1,"denied "+status+" counted");
                if (status.equals("429")) require(first(bad).getString("retryAfterSeconds").equals("15"),"retry-after preserved");
            }
            for (String[] entry:new String[][]{{"incomplete","response.incomplete"},{"failed","response.failed"},{"error","error_event"},
                {"done","done_without_completed"},{"truncated","disconnected_before_terminal"},{"malformed","invalid_json_event"},{"wrongtype","unexpected_content_type"},
                {"badcompleted","invalid_completed_event"},{"unpublished","error_event"},{"conflict","conflicting_event_type"},
                {"event-only","error_event"}}) {
                JSONObject bad=run(sseUrl+"/v1","fixture-"+entry[0],"sse",1);
                require(entry[1].equals(first(bad).getString("terminal")) && bad.getInt("toolEchoPasses")==0 && "not_run".equals(row(bad).getJSONObject("continuation").getString("terminal")),"SSE "+entry[0]+" rejected");
                if (entry[0].equals("failed") || entry[0].equals("error")) require(bad.getInt("roundsWithServerError")==1,"server error counted on "+entry[0]);
            }
            JSONObject missing=run(sseUrl+"/v1","fixture-no-cache","sse",2);
            require(missing.getInt("roundsAfterFirstReportingCachedTokens")==0 && first(missing).isNull("cachedTokens"),"missing cache field remains null");
            JSONObject unexpected=run(sseUrl+"/v1","fixture-badtool","sse",1);
            require("unexpected_function_or_arguments".equals(row(unexpected).getString("validation")) && "not_run".equals(row(unexpected).getJSONObject("continuation").getString("terminal")),"unexpected tool refused");
            JSONObject noId=run(wsUrl+"/v1","fixture-no-id","ws",1);
            require("missing_response_id".equals(row(noId).getString("validation")) && noId.getInt("roundsAcceptingPreviousResponseId")==0,"WS missing previous id refused");
            JSONObject wrapped=run(wsUrl+"/v1","fixture-denied","ws",3);
            require(wrapped.getInt("roundsWith403Or404")==1 && first(wrapped).getInt("eventStatus")==403 && wrapped.getInt("roundsRun")==1,"WS event 403 after successful upgrade");
            JSONObject closed=run(wsUrl+"/v1","fixture-closed","ws",1);
            require("disconnected_before_terminal".equals(first(closed).getString("terminal")) && closed.getInt("toolEchoPasses")==0,"WS premature close rejected");
            int priorCount=requests.get(); ResponsesProbe.Control stopped=new ResponsesProbe.Control(); stopped.cancel();
            JSONObject cancelled=ResponsesProbe.run(config(sseUrl+"/v1","fixture-ok","both",10),stopped,(m,n,t)->{},client);
            require(cancelled.getBoolean("cancelled") && requests.get()==priorCount,"cancelled probe starts no request");
            okio.Buffer lines=new okio.Buffer();
            lines.writeUtf8("\uFEFFevent: response.created\r\ndata: 你好\r\ndata: 世界\r\n\r\n: comment\nevent: response.completed\ndata: done\n\n");
            List<String> received=new ArrayList<>();
            SseDecoder.read(lines,(ev,d)->{received.add(ev+"="+d);return false;});
            require(received.equals(List.of("response.created=你好\n世界","response.completed=done")),"SSE CRLF, UTF-8, BOM, comment and multiline payload");
            boolean limited=false;
            try { SseDecoder.read(new okio.Buffer().writeUtf8("data: "+"a".repeat(2_000_001)+"\n\n"),(ev,d)->false); }
            catch (SseDecoder.LimitExceeded expected) { limited=true; }
            require(limited,"oversized SSE stopped");
            require((sseUrl+"/v1/responses").equals(ResponsesProbe.endpoint(sseUrl+"/v1/").toString()),"HTTPS endpoint normalization");
            for (String invalid:new String[]{"http://127.0.0.1/v1",sseUrl+"/v1?key=secret",new java.net.URI("https","name:secret","127.0.0.1",-1,"/v1",null,null).toString(),sseUrl+"/v1/responses/",sseUrl+"/v1/responses",sseUrl+"#token",sseUrl+"\n"}) {
                boolean rejected=false; try { ResponsesProbe.endpoint(invalid); } catch (IllegalArgumentException expected) { rejected=true; }
                if (!rejected) fail("unsafe API base accepted");
            }
            checks.put("7 invalid endpoints rejected");
            checks.put("reports omit keys, prompts, opaque data, endpoint, call IDs, model and untrusted strings");
            if (serverIssue.get()!=null) throw new AssertionError("fixture error",serverIssue.get());
            JSONObject evidence=J.obj("scope","SYNTHETIC_ONLY_JVM_LOOPBACK","realProviderTest",false,"androidDeviceTest",false,"probeVersion",ResponsesProbe.VERSION,
                "measuredUtc",java.time.Instant.now().toString(),"javaRuntime",System.getProperty("java.version"),"checksPassed",checks.length(),"checks",checks,
                "syntheticSummaries",J.arr(summary(sse),summary(ws)),"note","All events and token counts were generated by non-forwarding test fixtures with dummy credentials. No provider calls.");
            Files.writeString(Path.of(args[1]),evidence.toString(2)+"\n",StandardCharsets.UTF_8);
            System.out.println("PASS: "+checks.length()+" synthetic JVM checks, no upstream. 10 SSE and 10 WSS synthetic rounds plus negative fixtures.");
        } finally { https.stop(0); websocket.close(); client.connectionPool().evictAll(); client.dispatcher().executorService().shutdownNow(); }
    }
    private static JSONObject row(JSONObject m) { return m.getJSONArray("results").getJSONObject(0); }
    private static JSONObject first(JSONObject m) { return row(m).getJSONObject("first"); }
    private static JSONObject summary(JSONObject mode) {
        JSONObject res=new JSONObject(mode.toString());res.remove("results");res.remove("tenRoundGate");return res;
    }
    private static void require(boolean condition,String name) { if (!condition) fail(name); checks.put(name); }
    private static void fail(String message) { throw new AssertionError(message); }
    private static ResponsesProbe.Config config(String url,String model,String transport,int count) {
        return new ResponsesProbe.Config(url,CANARY,model,"high",transport,count,10,512);
    }
    private static JSONObject run(String url,String model,String transport,int count) {
        JSONObject report=ResponsesProbe.run(config(url,model,transport,count),new ResponsesProbe.Control(),(mode,round,total)->{},client);
        String json=report.toString();
        for (String secret:new String[]{CANARY,MARKER,url,"resp-fixture-","call-fixture-","c2NyaWJibGVk",model,"127.0.0.1","Fixture record"}) if (json.contains(secret)) fail("private fixture field exposed");
        if (report.getJSONArray("modes").length()!=1) fail("unexpected number of modes");
        return report.getJSONArray("modes").getJSONObject(0);
    }
    static SSLContext serverContext(String path) throws Exception {
        KeyStore keys=KeyStore.getInstance("PKCS12");
        try (InputStream input=java.nio.file.Files.newInputStream(java.nio.file.Path.of(path))) { keys.load(input,System.getenv("PROBE_STORE_PASS").toCharArray()); }
        KeyManagerFactory kmf=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()); kmf.init(keys,System.getenv("PROBE_STORE_PASS").toCharArray());
        SSLContext context=SSLContext.getInstance("TLS"); context.init(kmf.getKeyManagers(),null,null); return context;
    }
    static SSLContext clientContext(String path) throws Exception {
        KeyStore keys=KeyStore.getInstance("PKCS12");
        try (InputStream input=java.nio.file.Files.newInputStream(java.nio.file.Path.of(path))) { keys.load(input,System.getenv("PROBE_STORE_PASS").toCharArray()); }
        KeyStore trust=KeyStore.getInstance(KeyStore.getDefaultType()); trust.load(null,null);
        trust.setCertificateEntry("local-probe-only-loopback-fixture",keys.getCertificate("local-probe"));
        TrustManagerFactory tmf=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()); tmf.init(trust);
        pinnedFixtureTrust=(X509TrustManager)tmf.getTrustManagers()[0];
        SSLContext context=SSLContext.getInstance("TLS"); context.init(null,new javax.net.ssl.TrustManager[]{pinnedFixtureTrust},null); return context;
    }
    private static void https(HttpExchange exchange) throws IOException {
        requests.incrementAndGet();
        try {
            String path=exchange.getRequestURI().getPath();
            if (path.equals("/health")) { reply(exchange,404,"application/json","{}"); return; }
            if (!"codex_cli_rs".equals(exchange.getRequestHeaders().getFirst("originator"))) fail("wrong Responses originator");
            if (!"POST".equals(exchange.getRequestMethod()) || !("Bearer "+CANARY).equals(exchange.getRequestHeaders().getFirst("Authorization"))) fail("missing fixture authorization");
            JSONObject body=new JSONObject(new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));
            if (!path.equals("/v1/responses")) {
                int status=Integer.parseInt(path.split("/")[1]);
                if (status==307) exchange.getResponseHeaders().set("Location",sseUrl+"/v1/responses");
                if (status==429) exchange.getResponseHeaders().set("Retry-After","15");
                reply(exchange,status,"application/json",J.obj("error",J.obj("code",CANARY,"message",CANARY)).toString());return;
            }
            int ordinal=sseCalls.incrementAndGet();String model=body.getString("model");
            if (model.equals("fixture-ok")) observed.add(body);
            String content="text/event-stream; charset=utf-8";
            String text=event("response.created",J.obj("type","response.created","response",J.obj("id","resp-fixture-"+ordinal,"status","in_progress")));
            switch(model) {
                case "fixture-done": text+="data: [DONE]\n\n";break;
                case "fixture-truncated": text+="data: {\"type\":\"response.completed\"}"; break;
                case "fixture-malformed": text+="data: {\n\n"; break;
                case "fixture-conflict": text+=event("response.failed",response(body,ordinal)); break;
                case "fixture-event-only": text+=event("error",J.obj("code","server_error")); break;
                case "fixture-failed": text+=event("response.failed",J.obj("type","response.failed","response",J.obj("error",J.obj("code","server_error","message",CANARY)))); break;
                case "fixture-error": text+=event("error",J.obj("type","error","code","server_error","message",CANARY)); break;
                case "fixture-wrongtype": content="text/event-streamfake"; break;
                case "fixture-unpublished": text+=event(CANARY,J.obj("type",CANARY));text+=event("error",J.obj("type","error","error",J.obj("code",CANARY)));break;
                case "fixture-badcompleted": text+=event("response.completed",J.obj("type","response.completed","response",J.obj("status","completed","output",J.arr(),"error",J.obj("code","server_error")))); break;
                default:
                    JSONObject event=response(body,ordinal);
                    if (model.equals("fixture-no-cache")) event.getJSONObject("response").getJSONObject("usage").remove("input_tokens_details");
                    if (model.equals("fixture-badtool")) event.getJSONObject("response").getJSONArray("output").getJSONObject(1).put("name","unexpected");
                    text+=event(event.getString("type"),event);
            }
            reply(exchange,200,content,text);
        } catch(Throwable failure) {
            serverIssue.compareAndSet(null,failure);
            reply(exchange,500,"application/json","{}");
        } finally { exchange.close(); }
    }
    private static void reply(HttpExchange ex,int status,String content,String text) throws IOException {
        ex.getResponseHeaders().set("Content-Type",content);byte[] bytes=text.getBytes(StandardCharsets.UTF_8);
        ex.sendResponseHeaders(status,bytes.length);
        try (OutputStream out=ex.getResponseBody()) { out.write(bytes); }
    }
    private static String event(String name,JSONObject data) { return "event: "+name+"\n"+"data: "+data+"\n\n"; }
    private static JSONObject response(JSONObject body,int ordinal) {
        boolean incomplete=J.s(body,"model").equals("fixture-incomplete");
        JSONArray output;
        if (incomplete) output=new JSONArray();
        else if (J.s(body,"tool_choice").equals("none")) output=J.arr(J.obj("id","msg-fixture-"+ordinal,"type","message","role","assistant","status","completed",
            "content",J.arr(J.obj("type","output_text","text",MARKER,"annotations",J.arr()))));
        else output=J.arr(J.obj("id","rs-fixture-"+ordinal,"type","reasoning","summary",J.arr(),"encrypted_content","c2NyaWJibGVkLWxvb3RiYWNrLXRlc3Q="),
            J.obj("id","fc-fixture-"+ordinal,"type","function_call","call_id","call-fixture-"+ordinal,
                "name","spike_echo","arguments",J.obj("text",MARKER).toString(),"status","completed"));
        JSONObject obj=J.obj("id","resp-fixture-"+ordinal,"object","response","created_at",1800000000,"status",incomplete?"incomplete":"completed",
            "model",J.s(body,"model"),"output",output,"error",JSONObject.NULL,
            "incomplete_details",incomplete?J.obj("reason","max_output_tokens"):JSONObject.NULL,
            "usage",J.obj("input_tokens",4096,"input_tokens_details",J.obj("cached_tokens",ordinal>2?2048:0),
                "output_tokens",96,"output_tokens_details",J.obj("reasoning_tokens",24),"total_tokens",4192),"store",false);
        return J.obj("type",incomplete?"response.incomplete":"response.completed","response",obj);
    }
    private static void acceptWs(SSLServerSocket server) {
        while (!server.isClosed()) {
            try { javax.net.ssl.SSLSocket connection=(javax.net.ssl.SSLSocket)server.accept();
                Thread t=new Thread(()->websocket(connection),"codex-probe-ws-connection"); t.setDaemon(true); t.start();
            } catch (Exception done) { if (!server.isClosed()) done.printStackTrace(System.err); return; }
        }
    }
    static String readLine(InputStream input) throws IOException {
        ByteArrayOutputStream out=new ByteArrayOutputStream(); int previous=-1;
        for (int i=0;i<8192;i++) { int c=input.read(); if (c<0) throw new EOFException(); if (previous==13 && c==10) { byte[] b=out.toByteArray(); return new String(b,0,Math.max(0,b.length-1),StandardCharsets.ISO_8859_1); }
            out.write(c); previous=c; }
        throw new IOException("websocket header limit");
    }
    private static void websocket(javax.net.ssl.SSLSocket conn) {
        try (conn) {
            conn.setSoTimeout(15000); conn.startHandshake(); InputStream in=conn.getInputStream(); OutputStream out=conn.getOutputStream();
            String request=readLine(in); String key=""; String auth=""; String origin="";
            if (!request.startsWith("GET /v1/responses ")) throw new IOException("unexpected websocket endpoint");
            while (true) { String line=readLine(in); if (line.isEmpty()) break;
                if (line.regionMatches(true,0,"Sec-WebSocket-Key:",0,18)) key=line.substring(18).trim();
                if (line.regionMatches(true,0,"originator:",0,11)) origin=line.substring(11).trim();
                if (line.regionMatches(true,0,"Authorization:",0,14)) auth=line.substring(14).trim(); }
            if(!"codex_cli_rs".equals(origin))throw new IOException("wrong WSS originator");
            if (key.isEmpty() || !("Bearer "+CANARY).equals(auth)) throw new IOException("websocket auth failed");
            String accept=java.util.Base64.getEncoder().encodeToString(java.security.MessageDigest.getInstance("SHA-1")
                .digest((key+"258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII)));
            out.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: "+accept+"\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1)); out.flush();
            int connNum=wsConnections.incrementAndGet();
            for (int step=0;step<2;step++) {
                String requestJson=readWsFrame(in,out); JSONObject input=new JSONObject(requestJson);
                if (!"response.create".equals(J.s(input,"type")) || input.optBoolean("stream")) throw new IOException("invalid native WebSocket response.create");
                int ordinal=(connNum-1)*2+step+1;
                if (step==1) {
                    JSONArray items=input.getJSONArray("input");
                    if (!J.s(input,"previous_response_id").equals("resp-fixture-"+(ordinal-1)) || items.length()!=1
                        || !items.getJSONObject(0).getString("call_id").equals("call-fixture-"+(ordinal-1))
                        || !items.getJSONObject(0).getString("type").equals("function_call_output") || input.toString().contains("c2NyaWJibGVk"))
                        throw new IOException("bad previous_response_id continuation");
                }
                String model=input.getString("model");
                if (model.equals("fixture-denied")) {writeWsFrame(out,J.obj("type","error","status",403,"error",J.obj("code",CANARY)).toString());return;}
                if (model.equals("fixture-closed")) {writeWsFrame(out,J.obj("type","response.created").toString());return;}
                JSONObject payload=response(input,ordinal);
                if (model.equals("fixture-no-id")) {payload.getJSONObject("response").remove("id");writeWsFrame(out,payload.toString());return;}
                writeWsFrame(out,payload.toString());
            }
        } catch (Exception e) { if (!serverClosed(e)) serverIssue.compareAndSet(null,e); }
    }
    private static boolean serverClosed(Exception e) { return e instanceof java.net.SocketException || e instanceof EOFException || e instanceof java.net.SocketTimeoutException; }
    static String readWsFrame(InputStream input,OutputStream output) throws IOException {
        while (true) {
            int a=input.read(),b=input.read(); if (a<0 || b<0) throw new EOFException(); int opcode=a&15;
            long length=b&127; if (length==126) length=(input.read()<<8)|input.read();
            else if (length==127) { length=0; for (int i=0;i<8;i++) length=(length<<8)|input.read(); }
            if (length<0 || length>2_000_000) throw new IOException("bad frame size");
            boolean mask=(b&128)!=0; byte[] masking=mask?input.readNBytes(4):new byte[0]; byte[] bytes=input.readNBytes((int)length);
            if (bytes.length!=length) throw new EOFException();
            if (mask) for (int i=0;i<bytes.length;i++) bytes[i]^=masking[i%4];
            if (opcode==8) throw new EOFException();
            if (opcode==9) { output.write(0x8A); output.write(bytes.length); output.write(bytes); output.flush(); continue; }
            if (opcode!=1) throw new IOException("expected UTF-8 text frame");
            return new String(bytes,StandardCharsets.UTF_8);
        }
    }
    static void writeWsFrame(OutputStream out,String text) throws IOException {
        byte[] b=text.getBytes(StandardCharsets.UTF_8); out.write(0x81);
        if (b.length<126) out.write(b.length); else { out.write(126); out.write((b.length>>>8)&255); out.write(b.length&255); }
        out.write(b); out.flush();
    }
    private ProbeSmoke() { }
}
