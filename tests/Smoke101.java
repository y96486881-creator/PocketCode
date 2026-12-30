package dev.spike.codex;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Small JVM/R8 regression checks for the code-mode host configuration boundary. */
public final class Smoke101 {
  static final List<String> names = new ArrayList<>();

  static void check(boolean value, String name) {
    if (!value) throw new AssertionError(name);
    names.add(name);
  }

  public static void main(String[] args) throws Exception {
    Profile profile =
        new Profile("https://pocketcode.local/v1", "gpt-6.3-astra", "low", true, false, false);
    String normal = profile.toml();
    check(normal.contains("code_mode = false"), "code mode remains disabled by default");
    check(normal.contains("code_mode_only = false"), "code-mode-only remains disabled");
    check(normal.contains("code_mode_host = true"), "host enabled for normal turns");
    check(
        profile.checkToml().contains("code_mode_host = false"),
        "host disabled for connectivity check");
    Profile cli = new Profile(profile.base, profile.model, profile.effort, false, false, false);
    check(cli.toml().contains("code_mode_host = true"), "host enabled for CLI turns");
    check(
        cli.checkToml().contains("code_mode_host = false"), "CLI connectivity check disables host");
    Profile legacy =
        Profile.read(new org.json.JSONObject(profile.data()).put("codeMode", true).toString());
    check(
        legacy != null && !legacy.codeMode && legacy.toml().contains("code_mode_host = true"),
        "legacy code mode stays retired while host is restored");
    File temp = Files.createTempDirectory("pc-host-links101-").toFile();
    try {
      NativeKit kit = new NativeKit(temp, temp, new File(temp, "native"), null);
      NativeKit.dir(kit.nativeDir);
      NativeKit.dir(kit.bin);
      File current = new File(kit.nativeDir, "libcodexhost.so");
      NativeKit.write(current, "current fixture");
      kit.link(kit.bin, "codex-code-mode-host", current);
      Path link = new File(kit.bin, "codex-code-mode-host").toPath();
      kit.purgeStaleLinks(kit.bin);
      check(
          Files.isSymbolicLink(link) && Files.isSameFile(link, current.toPath()),
          "current installed host link survives cleanup");
      File prior = new File(temp, "prior-native-host");
      NativeKit.write(prior, "prior fixture");
      kit.link(kit.bin, "codex-code-mode-host", prior);
      kit.purgeStaleLinks(kit.bin);
      check(
          !Files.isSymbolicLink(link) && prior.isFile(),
          "upgrade removes prior host link without deleting its target");
      kit.link(kit.bin, "codex-code-mode-host", current);
      Files.delete(current.toPath());
      kit.purgeStaleLinks(kit.bin);
      check(!Files.isSymbolicLink(link), "missing host target removes dangling link");
    } finally {
      Workspaces.purgeStage(temp);
    }
    System.out.println(
        J.obj("checks", names.size(), "names", new org.json.JSONArray(names)).toString(2));
  }
}
