package dev.spike.codex;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

/** Device-only DEX fixture. Supply the pinned runtime and a dedicated private test directory.
 * Run the legacy control only with ToolSwap.class compiled from the unmodified 1.7.0 tree. */
public final class ArtToml171 {
    private static void require(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
    }

    public static void main(String[] args) throws Exception {
        require("Dalvik".equals(System.getProperty("java.vm.name"))
                && JSONObject.class.getClassLoader() == String.class.getClassLoader(),
                "requires Android ART with boot classpath org.json");
        boolean legacy = args.length == 3 && args[2].equals("legacy");
        File runtime = new File(args[0]), base = new File(args[1]).getCanonicalFile();
        NativeKit kit = new NativeKit(new File(base,"files"), new File(base,"cache"),
                new File(runtime,"arm64-v8a"),
                name -> new FileInputStream(new File(runtime,name.equals("cert.pem") ? "cacerts.pem" : name)));
        verify(kit,legacy);
    }

    static void verify(NativeKit kit, boolean legacy) throws Exception {
        require("Dalvik".equals(System.getProperty("java.vm.name"))
                && JSONObject.class.getClassLoader() == String.class.getClassLoader(), "Android ART");
        kit.prepare();
        File root = kit.project("test171");
        File home = kit.profile("0123456789abcdef0123456789abcdef");
        File config = new File(home,"config.toml");
        boolean upgrade = config.isFile() && NativeKit.readFile(config,65536).contains("\\/");
        Profile profile = new Profile("https://pocketcode.local/v1","gpt-5.4","medium",true,false,false);
        String url = "http://127.0.0.1:1/v1";
        String swap = ToolSwap.config(kit,home);
        String toml = profile.toml(kit.readProjectConfig("test171")).replace(profile.base,url)
                + new SkillCatalog(kit,root,home).config() + swap;
        NativeKit.putIfChanged(config,toml.getBytes(StandardCharsets.UTF_8));
        String saved = NativeKit.readFile(config,65536);
        require(saved.equals(toml) && saved.contains(url),"config.toml readback");
        require(swap.contains("\\/") == legacy && saved.contains("\\/") == legacy,"slash escaping");
        if (legacy) {
            Process proc = kit.start("codex",Arrays.asList("app-server","--stdio","--strict-config"),
                    root,home,"",true,ToolchainProbe.SAFE);
            try {
                proc.getOutputStream().close();
                require(proc.waitFor(15,TimeUnit.SECONDS) && proc.exitValue()!=0,"legacy rejected");
                String error = new String(NativeKit.read(proc.getInputStream(),65536),StandardCharsets.UTF_8);
                require(error.contains("BASH_ENV") && error.toLowerCase(java.util.Locale.ROOT).contains("escape"),
                        "legacy invalid escape at BASH_ENV");
                System.out.println("PASS ART 1.7.0 invalid BASH_ENV escape rejected, exit="+proc.exitValue());
            } finally { proc.destroyForcibly(); }
            return;
        }
        String path = new File(kit.temp,"tool-logs/"+home.getName()+"/bash-env").getPath();
        require(swap.contains("BASH_ENV = \""+path+"\"") && new File(path).isFile(),"BASH_ENV path");
        try (NativeRpc rpc = NativeRpc.inspect(kit,root,home)) {
            String id = rpc.call("thread/start",profile.attachment(root,"")).getJSONObject("thread").getString("id");
            require(!id.isEmpty(),"thread/start");
        }
        require(saved.equals(NativeKit.readFile(config,65536)),"config unchanged on startup");
        System.out.println("PASS ART 1.7.1 config.toml clean, upgrade="+upgrade+", initialize and thread/start");
    }
}
