package dev.spike.codex;

import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

/**
 * Real ARM64 engine, loopback model, real read-only command, and the original disabled-host
 * failure.
 */
public final class OfflineToolCall101 {
  static final String MARKER = "host-marker-101";
  static final String HOST_SHA = "4122682b3d0606e3136163fdd2afeaaddb61141ac6f8104a08013a27d5470d73";
  static final List<String> names = new ArrayList<>();

  static void check(boolean value, String name) {
    if (!value || names.contains(name)) throw new AssertionError(name);
    names.add(name);
  }

  static final class Fixture implements AutoCloseable {
    final HttpServer server;
    final boolean enabled;
    final List<JSONObject> requests = Collections.synchronizedList(new ArrayList<>());
    final List<String> failures = Collections.synchronizedList(new ArrayList<>());
    volatile String returned = "";

    final String command;
    Fixture(boolean enabled) throws IOException {this(enabled,"cat marker.txt");}
    Fixture(boolean enabled,String command) throws IOException {
      this.command=command;
      this.enabled = enabled;
      server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 4);
      server.setExecutor(
          Executors.newCachedThreadPool(
              r -> {
                Thread t = new Thread(r, "host101-loopback");
                t.setDaemon(true);
                return t;
              }));
      server.createContext(
          "/v1/responses",
          exchange -> {
            try {
              JSONObject request =
                  new JSONObject(
                      new String(
                          NativeKit.read(exchange.getRequestBody(), 2 * 1024 * 1024),
                          StandardCharsets.UTF_8));
              requests.add(request);
              String body;
              if (requests.size() == 1) {
                body = call();
              } else if (requests.size() == 2) {
                JSONArray input = J.array(request, "input");
                boolean found = false;
                for (int i = 0; i < input.length(); i++) {
                  JSONObject item = input.optJSONObject(i);
                  if ("custom_tool_call_output".equals(J.s(item, "type"))
                      && "call-host-101".equals(J.s(item, "call_id"))) {
                    returned = String.valueOf(item.opt("output"));
                    found = true;
                  }
                }
                if (!found) throw new IOException("missing matching tool output");
                boolean disabled = returned.contains("code-mode host is disabled");
                if (enabled && (!returned.contains(MARKER) || disabled))
                  throw new IOException("real read command did not return its marker");
                if (!enabled && (!disabled || returned.contains(MARKER)))
                  throw new IOException("disabled-host control did not reject the tool");
                body = OfflineCheck.Fixture.sse();
              } else {
                throw new IOException("unexpected retry or extra model request");
              }
              byte[] data = body.getBytes(StandardCharsets.UTF_8);
              exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
              exchange.sendResponseHeaders(200, data.length);
              exchange.getResponseBody().write(data);
            } catch (Throwable failure) {
              failures.add(failure.getClass().getSimpleName() + ": " + failure.getMessage());
              exchange.sendResponseHeaders(500, -1);
            } finally {
              exchange.close();
            }
          });
      server.start();
    }

    String url() {
      return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }

    String call() {
      JSONObject item =
          J.obj(
              "type",
              "custom_tool_call",
              "id",
              "call-host-101",
              "call_id",
              "call-host-101",
              "name",
              "exec",
              "input",
              "const r = await tools.exec_command({cmd:"+JSONObject.quote(command)+",shell:'bash',login:false,yield_time_ms:25000});"
                  + " text(r.output);",
              "status",
              "completed");
      JSONObject response =
          J.obj(
              "id", "resp-host-101",
              "object", "response",
              "status", "completed",
              "model", "gpt-6.3-astra",
              "output", J.arr(item),
              "usage", J.obj("input_tokens", 40, "output_tokens", 12, "total_tokens", 52));
      return OfflineCheck.Fixture.event(
              0,
              "response.created",
              J.obj("response", J.obj("id", "resp-host-101", "status", "in_progress")))
          + OfflineCheck.Fixture.event(
              1, "response.output_item.added", J.obj("output_index", 0, "item", item))
          + OfflineCheck.Fixture.event(
              2, "response.output_item.done", J.obj("output_index", 0, "item", item))
          + OfflineCheck.Fixture.event(3, "response.completed", J.obj("response", response));
    }

    void verify(String label) {
      check(
          requests.size() == 2
              && failures.isEmpty()
              && returned.contains(enabled ? MARKER : "code-mode host is disabled"),
          label + " matching tool output returned to the model without retry");
    }

    @Override
    public void close() {
      server.stop(0);
    }
  }

  static final class ExecResult {
    final int code;
    final List<JSONObject> events = new ArrayList<>();

    ExecResult(int code, String output) {
      this.code = code;
      for (String line : output.split("\n"))
        if (line.startsWith("{")) events.add(new JSONObject(line));
    }

    boolean completed() {
      for (JSONObject event : events) if ("turn.completed".equals(J.s(event, "type"))) return true;
      return false;
    }

    boolean commandSucceeded() {
      for (JSONObject event : events) {
        JSONObject item = J.object(event, "item");
        if ("item.completed".equals(J.s(event, "type"))
            && "command_execution".equals(J.s(item, "type"))
            && item.optInt("exit_code", -1) == 0
            && "completed".equals(J.s(item, "status"))
            && J.s(item, "aggregated_output").contains(MARKER)) return true;
      }
      return false;
    }

    boolean commandAttempted() {
      for (JSONObject event : events)
        if ("command_execution".equals(J.s(J.object(event, "item"), "type"))) return true;
      return false;
    }
  }

  static ExecResult exec(
      NativeKit kit, File project, File session, Map<String, String> env, String label)
      throws Exception {
    return exec(kit,project,session,env,label,true);
  }
  static ExecResult exec(NativeKit kit,File project,File session,Map<String,String> env,String label,boolean ephemeral)throws Exception{
    List<String> args=new ArrayList<>(Arrays.asList(
                "exec",
                "--json",
                "--ephemeral",
                "--strict-config",
                "--skip-git-repo-check",
                "--no-subagents",
                "--no-read-memories",
                "--sandbox",
                "read-only",
                "-"));
    if(!ephemeral)args.remove("--ephemeral");
    Process child=kit.start("codex",args,
            project,
            session,
            OfflineCheck.DUMMY,
            true,
            env);
    FutureTask<String> output =
        new FutureTask<>(
            () -> {
              try (InputStream stream = child.getInputStream()) {
                return new String(NativeKit.read(stream, 1024 * 1024), StandardCharsets.UTF_8);
              }
            });
    Thread drain = new Thread(output, "host101-command-output");
    drain.setDaemon(true);
    drain.start();
    try {
      try (OutputStream input = child.getOutputStream()) {
        input.write("Read marker.txt with a local tool.".getBytes(StandardCharsets.UTF_8));
      }
      check(child.waitFor(30, TimeUnit.SECONDS), label + " command process completed on time");
      return new ExecResult(child.exitValue(), output.get(5, TimeUnit.SECONDS));
    } finally {
      if (child.isAlive()) child.destroyForcibly();
      output.cancel(true);
    }
  }

  static boolean successfulCommand(JSONArray items) {
    for (int i = 0; i < items.length(); i++) {
      JSONObject item = items.optJSONObject(i);
      if ("commandExecution".equals(J.s(item, "type"))
          && item.optInt("exitCode", -1) == 0
          && "completed".equals(J.s(item, "status"))
          && J.s(item, "aggregatedOutput").contains(MARKER)) return true;
    }
    return false;
  }

  public static void main(String[] args) throws Exception {
    File runtime = new File(args[0]);
    File temp = Files.createTempDirectory("pc-host101-").toFile();
    File dl = Files.createTempDirectory(Paths.get(args[1]), "pc-host101-public-").toFile();
    try {
      NativeKit app =
          new NativeKit(
              temp,
              temp,
              new File(runtime, "arm64-v8a"),
              name ->
                  new FileInputStream(
                      new File(runtime, name.equals("cert.pem") ? "cacerts.pem" : name)));
      String scope = "01010101010101010101010101010101";
      NativeKit kit = new NativeKit(app, scope, dl, false);
      kit.prepare();
      check(
          HOST_SHA.equals(RuntimeLayer.hash(new File(kit.nativeDir, "libcodexhost.so"))),
          "host bytes match the 0.8.0 baseline");
      Path hostLink = new File(kit.bin, "codex-code-mode-host").toPath();
      kit.purgeStaleLinks(kit.bin);
      check(
          Files.isSymbolicLink(hostLink)
              && Files.isSameFile(hostLink, new File(kit.nativeDir, "libcodexhost.so").toPath()),
          "prepared host alias survives cleanup");
      // Use the same installed Bash as production, including on public noexec storage.
      Map<String, String> env = new HashMap<>(ToolchainProbe.SAFE);

      File project = kit.project("Code Host Fixture"), session = kit.profile(scope);
      NativeKit.write(new File(project, "marker.txt"), MARKER + "\n");
      NativeKit.Result help = kit.runEnv(project, env, "codex-code-mode-host", "--help");
      check(
          help.code == 0
              && help.output.contains("codex-code-mode-host")
              && help.output.contains("--listen"),
          "installed host help executes");
      Profile cfg =
          new Profile("https://pocketcode.local/v1", "gpt-6.3-astra", "low", false, false, false);
      String normal = cfg.toml();
      check(normal.contains("code_mode = false"), "code mode stays off");
      check(normal.contains("code_mode_only = false"), "code-mode-only stays off");
      check(normal.contains("code_mode_host = true"), "normal turn enables the host");
      check(
          cfg.checkToml().contains("code_mode_host = false"),
          "connectivity-only check disables the host");

      try (Fixture fixture = new Fixture(true)) {
        NativeKit.write(new File(session, "config.toml"), normal.replace(cfg.base, fixture.url()));
        JSONObject completed = null;
        try (NativeRpc rpc = new NativeRpc(kit, project, session, OfflineCheck.DUMMY, env)) {
          JSONObject start = rpc.call("thread/start", cfg.attachment(project, ""));
          String id = J.s(J.object(start, "thread"), "id");
          rpc.call("turn/start", cfg.turn(id, "Read marker.txt with a local tool."));
          for (int i = 0; i < 120; i++) {
            Thread.sleep(75);
            JSONObject thread =
                J.object(
                    rpc.call("thread/read", J.obj("threadId", id, "includeTurns", true)), "thread");
            JSONArray turns = J.array(thread, "turns");
            JSONObject turn = turns.optJSONObject(turns.length() - 1);
            String status = J.s(turn, "status");
            if ("completed".equals(status) || "failed".equals(status)) {
              completed = turn;
              break;
            }
          }
        }
        check("completed".equals(J.s(completed, "status")), "app-server tool turn completes");
        JSONArray items = J.array(completed, "items");
        boolean reply = false;
        for (int i = 0; i < items.length(); i++) {
          JSONObject item = items.optJSONObject(i);
          if ("agentMessage".equals(J.s(item, "type"))
              && "POCKET_OFFLINE_OK".equals(J.s(item, "text"))) reply = true;
        }
        check(reply, "app-server receives final model reply");
        check(successfulCommand(items), "app-server records a successful real read command");
        fixture.verify("app-server");
      }

      ExecResult positive;
      try (Fixture fixture = new Fixture(true)) {
        NativeKit.write(new File(session, "config.toml"), normal.replace(cfg.base, fixture.url()));
        positive = exec(kit, project, session, env, "enabled host");
        check(positive.code == 0, "enabled-host exec exits zero");
        check(positive.completed(), "enabled-host exec records turn completion");
        check(positive.commandSucceeded(), "exec records exit zero and the real file marker");
        fixture.verify("exec");
      }
      try (Fixture fixture = new Fixture(false)) {
        NativeKit.write(
            new File(session, "config.toml"),
            normal
                .replace(cfg.base, fixture.url())
                .replace("code_mode_host = true", "code_mode_host = false"));
        ExecResult disabled = exec(kit, project, session, env, "disabled host");
        check(!disabled.commandAttempted(), "disabled host cannot execute the read command");
        fixture.verify("disabled-host control");
      }
      check(
          (MARKER + "\n").equals(NativeKit.readFile(new File(project, "marker.txt"), 1024)),
          "public workspace marker remains unchanged");
      System.out.println(
          J.obj(
                  "checks",
                  names.size(),
                  "names",
                  new JSONArray(names),
                  "model",
                  cfg.model,
                  "hostSha256",
                  HOST_SHA,
                  "appServerToolReturned",
                  true,
                  "execCommandExit",
                  positive.code,
                  "disabledHostRejected",
                  true,
                  "publicWorkspace",
                  true,
                  "providerTraffic",
                  false)
              .toString(2));
    } finally {
      Workspaces.purgeStage(dl);
      Workspaces.purgeStage(temp);
    }
  }
}
