package dev.spike.codex;

public class Smoke073 {
    static int pass = 0, fail = 0;
    static void check(String name, boolean cond) {
        if (cond) pass++;
        else { fail++; System.err.println("FAIL: " + name); }
    }
    public static void main(String[] args) {
        // 1. Normal turns enable the execution host while keeping code mode off.
        Profile pOff = new Profile("https://192.0.2.3/v1", "gpt-6.3-astra", "medium", true, true, false,
            "phone", "Phone", Profile.DIRECT, Profile.LIMITED, false, false, false);
        String tomlOff = pOff.toml();
        check("code_mode false", tomlOff.contains("code_mode = false"));
        check("code_mode_host enabled", tomlOff.contains("code_mode_host = true"));
        check("stream_idle_timeout_ms present", tomlOff.contains("stream_idle_timeout_ms = 300000"));
        check("websocket_connect_timeout_ms present", tomlOff.contains("websocket_connect_timeout_ms = 30000"));

        // 2. Legacy code_mode=true is downgraded; its execution host remains available.
        Profile pOn = new Profile("https://192.0.2.3/v1", "gpt-6.3-astra", "medium", true, true, false,
            "phone", "Phone", Profile.DIRECT, Profile.LIMITED, false, false, true);
        String tomlOn = pOn.toml();
        check("legacy mode disabled", tomlOn.contains("code_mode = false"));
        check("legacy profile host enabled", tomlOn.contains("code_mode_host = true"));

        // 3. checkToml omits stream_idle_timeout_ms and keeps code_mode=false
        String chk = pOn.checkToml();
        check("checkToml code_mode false", chk.contains("code_mode = false"));
        check("checkToml code_mode_host false", chk.contains("code_mode_host = false"));

        // 4. MarkdownLite.localPath file:// handling
        check("localPath relative", MarkdownLite.localPath("./pelican-ride.svg").equals("pelican-ride.svg"));
        check("localPath file uri", MarkdownLite.localPath("file:///data/user/0/dev.spike.codex/pelican.svg").equals("/data/user/0/dev.spike.codex/pelican.svg"));
        check("localPath query strip", MarkdownLite.localPath("./index.html?v=1#top").equals("index.html"));
        check("localPath rejects https", MarkdownLite.localPath("https://192.0.2.8/a.svg").isEmpty());

        // 5. MarkdownLite.wrapSvgHtml strips xml & doctype and uses non-collapsing CSS
        String wrapped = MarkdownLite.wrapSvgHtml("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE svg PUBLIC \"-//W3C//DTD SVG 1.1//EN\">\n<svg viewBox=\"0 0 800 500\"><circle r=\"10\"/></svg>");
        check("wrapSvgHtml strips xml decl", !wrapped.contains("<?xml"));
        check("wrapSvgHtml strips doctype", !wrapped.contains("<!DOCTYPE svg"));
        check("wrapSvgHtml keeps svg tag", wrapped.contains("<svg viewBox=\"0 0 800 500\">"));
        check("wrapSvgHtml non-collapsing width 100%", wrapped.contains(".stage>svg{width:100%;max-width:100%;height:auto;display:block}"));

        System.out.println("Smoke073: " + pass + "/" + (pass + fail) + " passed");
        if (fail > 0) System.exit(1);
    }
}
