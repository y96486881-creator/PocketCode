package dev.spike.codex;

import okhttp3.*;

import org.json.*;

import java.io.IOException;
import java.net.Proxy;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Direct-connect GET {base}/models discovery with non-chat filtering and strict secret redaction.
 */
final class ModelCatalog {
    private static final int MAX_BODY_BYTES = 4 * 1024 * 1024;
    private static final Pattern NON_CHAT =
            Pattern.compile(
                    "(?i)(^|[-_/.:])(whisper|tts|text-embedding|embedding|embed|dall-e|dalle|gpt-image|image-gen|moderation|omni-moderation|realtime|transcribe|audio|speech|babbage|davinci|rerank|reranker|flux|sdxl|midjourney|sora|veo|imagen|lyria|chirp)($|[-_/.:0-9])");

    static final class Result {
        final boolean ok;
        final int httpStatus;
        final long latencyMs;
        final List<String> models;
        final String error;

        Result(boolean ok, int httpStatus, long latencyMs, List<String> models, String error) {
            this.ok = ok;
            this.httpStatus = httpStatus;
            this.latencyMs = latencyMs;
            this.models =
                    models == null ? Collections.emptyList() : Collections.unmodifiableList(models);
            this.error = error == null ? "" : error;
        }
    }

    static boolean isChatModel(String id) {
        if (id == null || id.trim().isEmpty()) return false;
        return !NON_CHAT.matcher(id.trim()).find();
    }

    static List<String> filterModels(
            List<String> all, String query, boolean showAll, List<String> pinnedModels) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        Set<String> pinSet = new LinkedHashSet<>();
        if (pinnedModels != null)
            for (String p : pinnedModels)
                if (p != null && !p.trim().isEmpty()) pinSet.add(p.trim());

        List<String> pinnedOut = new ArrayList<>();
        List<String> restOut = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();

        for (String p : pinSet) {
            if (seen.add(p) && (q.isEmpty() || p.toLowerCase(Locale.ROOT).contains(q)))
                pinnedOut.add(p);
        }
        if (all != null) {
            for (String m : all) {
                if (m == null) continue;
                String t = m.trim();
                if (t.isEmpty() || !seen.add(t)) continue;
                if (!showAll && !isChatModel(t)) continue;
                if (!q.isEmpty() && !t.toLowerCase(Locale.ROOT).contains(q)) continue;
                restOut.add(t);
            }
        }
        List<String> merged = new ArrayList<>(pinnedOut.size() + restOut.size());
        merged.addAll(pinnedOut);
        merged.addAll(restOut);
        return merged;
    }

    static HttpUrl modelsEndpoint(String base) {
        try {
            if (base == null
                    || base.length() > 4096
                    || !base.regionMatches(true, 0, "https://", 0, 8)
                    || base.matches("(?s).*[^\\x21-\\x7E].*")
                    || base.startsWith("/", 8)) throw new IllegalArgumentException();
            HttpUrl parsed = HttpUrl.get(base.trim());
            if (!parsed.isHttps()
                    || !parsed.username().isEmpty()
                    || !parsed.password().isEmpty()
                    || parsed.query() != null
                    || parsed.fragment() != null
                    || base.indexOf('\\') >= 0) throw new IllegalArgumentException();
            String host = parsed.host().toLowerCase(Locale.ROOT);
            if (host.equals("localhost")
                    || host.equals("[::1]")
                    || host.startsWith("127.")
                    || host.equals("0.0.0.0")) throw new IllegalArgumentException();
            String path = parsed.encodedPath();
            while (path.endsWith("/")) path = path.substring(0, path.length() - 1);
            if (path.toLowerCase(Locale.ROOT).endsWith("/responses"))
                path = path.substring(0, path.length() - 10);
            while (path.endsWith("/")) path = path.substring(0, path.length() - 1);
            if (path.toLowerCase(Locale.ROOT).endsWith("/models"))
                return parsed.newBuilder().encodedPath(path).build();
            return parsed.newBuilder().encodedPath(path + "/models").build();
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("请输入合法的 安全服务地址（HTTPS）");
        }
    }

    static OkHttpClient directClient() {
        return new OkHttpClient.Builder()
                .proxy(Proxy.NO_PROXY)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .callTimeout(10, TimeUnit.SECONDS)
                .build();
    }

    static Result fetch(String baseUrl, String apiKey, OkHttpClient client) {
        HttpUrl url;
        try {
            url = modelsEndpoint(baseUrl);
        } catch (IllegalArgumentException e) {
            return new Result(false, 0, 0, Collections.emptyList(), e.getMessage());
        }
        return fetchUrl(url, apiKey, client);
    }

    static Result fetchUrl(HttpUrl url, String apiKey, OkHttpClient client) {
        if (!Profile.keyOk(apiKey))
            return new Result(false, 0, 0, Collections.emptyList(), "请输入有效的访问密钥");
        long start = System.nanoTime();
        OkHttpClient c = client != null ? client : directClient();
        boolean ownClient = client == null;
        Request req =
                new Request.Builder()
                        .url(url)
                        .header("Authorization", "Bearer " + apiKey)
                        .header("Accept", "application/json")
                        .header("User-Agent", "codex_cli_rs/0.180.0")
                        .header("originator", "codex_cli_rs")
                        .get()
                        .build();
        try (Response resp = c.newCall(req).execute()) {
            long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            int code = resp.code();
            if (!resp.isSuccessful()) {
                String msg = Profile.issue("HTTP " + code);
                if (msg.isEmpty()) msg = "HTTP " + code + " · 无法拉取模型列表";
                return new Result(false, code, ms, Collections.emptyList(), redact(msg, apiKey));
            }
            ResponseBody body = resp.body();
            if (body == null)
                return new Result(false, code, ms, Collections.emptyList(), "服务商返回空响应");
            okio.Buffer sink = new okio.Buffer();
            long remaining = MAX_BODY_BYTES;
            while (remaining > 0) {
                long n = body.source().read(sink, Math.min(remaining, 32768));
                if (n <= 0) break;
                remaining -= n;
            }
            String text = sink.readUtf8();
            List<String> parsed = parseModels(text);
            if (parsed == null)
                return new Result(false, code, ms, Collections.emptyList(), "返回内容不是有效的模型列表 JSON");
            if (parsed.stream()
                    .anyMatch(
                            m ->
                                    Credentials.containsKey(m)
                                            || apiKey.length() >= 6 && m.contains(apiKey)))
                return new Result(false, code, ms, Collections.emptyList(), "模型目录含敏感数据，已拒绝");
            if (parsed.isEmpty())
                return new Result(
                        false, code, ms, Collections.emptyList(), "已连通，但服务商返回的模型列表为空，可手动填写模型名");
            return new Result(true, code, ms, parsed, "");
        } catch (IOException e) {
            long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            String why = Profile.issue(e.getMessage());
            if (why.isEmpty())
                why =
                        (e instanceof java.io.InterruptedIOException)
                                ? "请求超时（10秒），请检查网络或服务商地址"
                                : "网络请求失败，请检查地址与网络连通性";
            return new Result(false, 0, ms, Collections.emptyList(), redact(why, apiKey));
        } catch (Exception e) {
            long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            return new Result(false, 0, ms, Collections.emptyList(), "拉取模型失败，请手动输入模型名");
        } finally {
            if (ownClient) {
                c.dispatcher().executorService().shutdown();
                c.connectionPool().evictAll();
            }
        }
    }

    static List<String> parseModels(String jsonText) {
        if (jsonText == null || jsonText.trim().isEmpty()) return null;
        try {
            JSONObject root = new JSONObject(jsonText);
            JSONArray arr = root.optJSONArray("data");
            if (arr == null) arr = root.optJSONArray("models");
            if (arr == null) return null;
            Set<String> set = new LinkedHashSet<>();
            for (int i = 0; i < arr.length() && set.size() < 5000; i++) {
                Object item = arr.opt(i);
                String id = "";
                if (item instanceof JSONObject) {
                    JSONObject o = (JSONObject) item;
                    id = J.s(o, "id");
                    if (id.isEmpty()) id = J.s(o, "name");
                } else if (item instanceof String) {
                    id = (String) item;
                }
                id = id.trim();
                if (id.matches("[a-zA-Z0-9_][a-zA-Z0-9_./:+@-]{0,149}")) set.add(id);
            }
            List<String> out = new ArrayList<>(set);
            out.sort(String.CASE_INSENSITIVE_ORDER);
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    static String redact(String text, String secret) {
        if (text == null) return "";
        if (secret != null && secret.length() > 4) return text.replace(secret, "[已隐藏]");
        return text;
    }

    private ModelCatalog() {}
}
