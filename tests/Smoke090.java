package dev.spike.codex;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.json.*;

public final class Smoke090 {
  static final List<String> names = new ArrayList<>();

  static void ok(boolean pass, String label) {
    if (!pass || names.contains(label)) throw new AssertionError(label);
    names.add(label);
  }

  interface Attempt {
    void run() throws Exception;
  }

  static void rejects(String label, Attempt work) throws Exception {
    try {
      work.run();
    } catch (IOException expected) {
      ok(true, label);
      return;
    }
    throw new AssertionError(label);
  }

  public static void main(String[] args) throws Exception {
    File root = Files.createTempDirectory(Paths.get(args[0]), "qa090").toFile().getCanonicalFile();
    File publicRoot = NativeKit.dir(new File(root, "public"));
    File privateRoot = NativeKit.dir(new File(root, "internal"));
    Profile p = new Profile("https://192.0.2.3/v1", "model", "medium", true, true, false);
    JSONObject old = new JSONObject(p.data()).put("codeMode", true);
    Profile safe = Profile.read(old.toString());
    ok(safe != null && !safe.codeMode, "legacy true downgraded");
    ok(!new JSONObject(safe.data()).optBoolean("codeMode"), "resave retired field");
    ok(
        safe.toml().contains("code_mode_host = true") && safe.toml().contains("code_mode = false"),
        "execution host enabled with code mode disabled");
    ok(safe.toml().contains("wire_api = \"responses\""), "direct API");
    byte[] bytes = Files.readAllBytes(Paths.get(args[1]));
    JSONObject m = RuntimeLayer.parse(bytes);
    ok(
        m.getInt("version") == 2 && m.getJSONObject("files").length() == 181,
        "pinned schema and native set");
    ok(
        m.getJSONObject("files").has("libcodexhost.so")
            && "libcodexhost.so"
                .equals(m.getJSONObject("aliases").getString("codex-code-mode-host")),
        "restored execution host mapping");
    ok(
        m.getJSONObject("extensions").has("_ssl.so")
            && m.getJSONObject("extensions").has("_ctypes.so"),
        "module mapping");
    bytes[14] ^= 1;
    rejects("manifest substitution", () -> RuntimeLayer.parse(bytes));
    NativeKit kit = new NativeKit(privateRoot, privateRoot, new File(privateRoot, "native"), null);
    NativeKit.dir(kit.bin);
    NativeKit.dir(kit.nativeDir);
    Path stale = new File(kit.bin, "codex-code-mode-host").toPath();
    Path dest = new File(privateRoot, "old-native-host").toPath();
    Files.write(dest, new byte[] {1});
    Files.createSymbolicLink(stale, dest);
    kit.purgeStaleLinks(kit.bin);
    ok(
        !Files.isSymbolicLink(stale) && Files.exists(dest),
        "stale link removed without deleting target");
    File slots = NativeKit.dir(new File(privateRoot, "slots"));
    RuntimeLayer.Action install = f -> NativeKit.write(new File(f, "pkg"), "one");
    File first =
        RuntimeLayer.transaction(
            slots,
            null,
            install,
            f -> ok(!new File(slots, "active").exists(), "cold activation waits for test"));
    File pointer = new File(slots, "active");
    ok(first.getName().equals("A") && NativeKit.readFile(pointer, 4).equals("A"), "published A");
    rejects(
        "interrupted install rejected",
        () ->
            RuntimeLayer.transaction(
                slots,
                first,
                f -> {
                  install.run(f);
                  throw new IOException();
                },
                f -> {
                  throw new AssertionError();
                }));
    ok(NativeKit.readFile(pointer, 4).equals("A"), "install failure retains A");
    rejects(
        "self test failure",
        () ->
            RuntimeLayer.transaction(
                slots,
                first,
                install,
                f -> {
                  throw new IOException();
                }));
    ok(
        !new File(slots, "B").exists() && NativeKit.readFile(pointer, 4).equals("A"),
        "failed self test removes B");
    File second =
        RuntimeLayer.transaction(
            slots,
            first,
            f -> NativeKit.write(new File(f, "pkg"), "two"),
            f -> {
              ok(NativeKit.readFile(pointer, 4).equals("A"), "old slot visible until tested");
              ok(NativeKit.readFile(new File(f, "pkg"), 4).equals("two"), "test sees candidate");
            });
    ok(
        second.getName().equals("B") && NativeKit.readFile(pointer, 4).equals("B"),
        "atomic switch to B");
    ok(
        NativeKit.readFile(new File(first, "pkg"), 4).equals("one"),
        "old process snapshot retained");
    File factory = RuntimeLayer.transaction(slots, second, install, f -> {});
    ok(
        factory.equals(first) && NativeKit.readFile(new File(factory, "pkg"), 4).equals("one"),
        "restore factory via inactive slot");
    File tree = NativeKit.dir(new File(root, "tree"));
    File asset = new File(tree, "file.py");
    NativeKit.write(asset, "print(42)");
    JSONObject ledger = new JSONObject().put("file.py", RuntimeLayer.hash(asset));
    RuntimeLayer.verifyTree(tree, ledger);
    ok(true, "asset integrity");
    NativeKit.write(asset, "print(24)");
    rejects("altered asset", () -> RuntimeLayer.verifyTree(tree, ledger));
    Files.delete(asset.toPath());
    rejects("missing asset", () -> RuntimeLayer.verifyTree(tree, ledger));
    Files.createSymbolicLink(asset.toPath(), dest);
    rejects("symlink refused", () -> RuntimeLayer.verifyTree(tree, ledger));
    ok(RuntimeLayer.binary(new byte[] {127, 69, 76, 70}), "ELF recognized");
    ok(
        !RuntimeLayer.packageName("--prefix=bad", false)
            && !RuntimeLayer.packageName("../outside", true),
        "option and path injection");
    ok(
        RuntimeLayer.packageName("demo==1.2", true)
            && RuntimeLayer.packageName("@scope/demo@2", false),
        "versioned names");
    Map<String, String> env = new HashMap<>();
    RuntimeEnv.apply(env, kit.base, first, kit.lib, second, false);
    for (String key :
        Arrays.asList(
            "PYTHONHOME",
            "PYTHONPATH",
            "PYTHONUSERBASE",
            "SSL_CERT_FILE",
            "NODE_PATH",
            "NODE_EXTRA_CA_CERTS",
            "NPM_CONFIG_CACHE",
            "NPM_CONFIG_PREFIX",
            "PIP_CACHE_DIR")) {
      ok(
          Arrays.stream(env.get(key).split(":")).allMatch(v -> v.startsWith(privateRoot + "/")),
          "private " + key);
    }
    ok(
        env.get("PYTHONDONTWRITEBYTECODE").equals("1")
            && env.get("NPM_CONFIG_BIN_LINKS").equals("false"),
        "no bytecode or public symlinks");
    ok(
        env.get("PIP_INDEX_URL").equals("https://pypi.org/simple")
            && env.get("NPM_CONFIG_REGISTRY").equals("https://registry.npmjs.org/"),
        "official by default");
    RuntimeEnv.apply(env, kit.base, first, kit.lib, second, true);
    ok(
        env.get("PIP_INDEX_URL").contains("tsinghua")
            && env.get("NPM_CONFIG_REGISTRY").contains("npmmirror"),
        "both mirrors");
    ok(
        publicRoot.list().length == 0 && !env.containsKey("CODEX_PHONE_KEY"),
        "no public writes or credentials");
    PhoneSmoke.FakeRunner fake = new PhoneSmoke.FakeRunner();
    fake.reply("clang --version", 126, "PC_SHIM_BLOCKED");
    ToolchainProbe.Report r = fake.check(root.toPath());
    for (String label :
        Arrays.asList(
            "python3 --version",
            "node -v",
            "pip --version",
            "npm -v",
            "node -e",
            "python3 -c",
            "python3 -m unittest",
            "node --test",
            "npm test")) {
      ToolchainProbe.Row row = r.find(label);
      ok(
          row.source.equals("builtin") && row.status == ToolchainProbe.Status.PASS,
          "isolated builtin " + label);
    }
    ok(
        AgentContract.block(r).contains("py3-none-any")
            && AgentContract.block(r).contains("node-gyp"),
        "document package limits");
    AgentContract.sharedNote(publicRoot);
    AgentContract.sharedNote(publicRoot);
    String instructions = NativeKit.readFile(new File(publicRoot, "AGENTS.md"), 8192);
    ok(
        instructions.contains("py3-none-any")
            && instructions.contains("node-gyp")
            && instructions.indexOf("node-gyp") == instructions.lastIndexOf("node-gyp"),
        "new shared workspace has package policy exactly once");
    ok(
        instructions.contains("python3 -m <mod>") && instructions.contains("node <script>"),
        "shared interpreter examples");
    ok(
        publicRoot.list().length == 1 && !new File(publicRoot, "config.toml").exists(),
        "only checked instructions in public tree");
    ok(
        !env.containsKey("OPENAI_API_KEY")
            && !env.containsKey("CODEX_API_KEY")
            && "true".equals(env.get("NPM_CONFIG_IGNORE_SCRIPTS")),
        "isolated package policy");
    File manager = new File(second, "node/lib/node_modules/npm/bin/npm-cli.js");
    NativeKit.write(manager, "fixture");
    RuntimeEnv.apply(env, kit.base, first, kit.lib, second, false);
    ok(
        env.get("PC_NPM_CLI").equals(manager.getPath()),
        "upgraded manager selected in its own slot");
    RuntimeEnv.apply(env, kit.base, first, kit.lib, first, false);
    ok(
        env.get("PC_NPM_CLI").equals(first + "/npm/bin/npm-cli.js"),
        "factory fallback unaffected by other slot");
    File markerSlot =
        RuntimeLayer.transaction(
            slots, first, f -> NativeKit.write(new File(f, "inventory.json"), "{}"), f -> {});
    ok(
        NativeKit.readFile(new File(markerSlot, "complete"), 64)
            .equals(RuntimeLayer.hash(new File(markerSlot, "inventory.json"))),
        "published inventory checksum");
    NativeKit.write(new File(markerSlot, "inventory.json"), "changed");
    ok(
        !NativeKit.readFile(new File(markerSlot, "complete"), 64)
            .equals(RuntimeLayer.hash(new File(markerSlot, "inventory.json"))),
        "modified ledger does not match marker");
    ok(
        m.getJSONObject("entries").length() == 2608 && m.getJSONObject("extensions").length() == 61,
        "release module counts");
    ok(!m.getJSONObject("entries").toString().contains(".exe\""), "no Windows launchers");
    System.out.println(
        new JSONObject().put("checks", names.size()).put("names", names).toString(2));
  }
}
