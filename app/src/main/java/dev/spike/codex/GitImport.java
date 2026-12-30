package dev.spike.codex;

import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** One HTTPS snapshot. No project config, credential helper, redirects or checkout hooks. */
final class GitImport {
    static String remote(String raw) throws IOException {
        try {
            URI u = URI.create(raw);
            if ("https".equals(u.getScheme())
                    && u.getHost() != null
                    && u.getRawUserInfo() == null
                    && u.getRawQuery() == null
                    && u.getRawFragment() == null
                    && u.getPort() <= 65535
                    && u.getRawPath().matches("/[A-Za-z0-9._~-]+(?:/[A-Za-z0-9._~-]+)+/?")
                    && raw.length() < 2048
                    && u.normalize().equals(u)
                    && !Credentials.containsKey(raw)) return raw;
        } catch (IllegalArgumentException ignored) {
        }
        throw new IOException("请使用不带账号、令牌和参数的 HTTPS 仓库地址");
    }

    static Map<String, String> auth(String account, String token) throws IOException {
        if (!account.matches("[a-zA-Z0-9._@+-]{1,128}") || !token.matches("[!-~]{1,4096}"))
            throw new IOException("用户名或个人访问令牌无效");
        Map<String, String> env = new HashMap<>();
        env.put("GIT_ALLOW_PROTOCOL", "https");
        env.put("GIT_TERMINAL_PROMPT", "0");
        env.put(
                "PC_GIT_AUTH",
                "Authorization: Basic "
                        + Base64.getEncoder()
                                .encodeToString(
                                        (account + ":" + token)
                                                .getBytes(StandardCharsets.US_ASCII)));
        return env;
    }

    static String[] cloneArgs(String url) throws IOException {
        return new String[] {
            "-c",
            "credential.helper=",
            "-c",
            "http.followRedirects=false",
            "-c",
            "http.sslVerify=true",
            "--config-env=http.extraHeader=PC_GIT_AUTH",
            "clone",
            "--quiet",
            "--no-checkout",
            "--depth=1",
            "--single-branch",
            "--no-tags",
            "--",
            remote(url),
            "repo"
        };
    }

    static String fetch(
            Workspaces work,
            String name,
            String url,
            String account,
            String token,
            Set<String> protectedKeys)
            throws Exception {
        if (!name.matches("[\\p{L}0-9_ -]{1,54}")
                || new File(work.kit.projects, name).exists()
                || name.contains(token)
                || url.contains(token)) throw new IOException("请检查项目名与仓库地址，勿在其中填入令牌");
        String[] args = cloneArgs(url);
        Map<String, String> env = auth(account, token);
        try (ProbeStage stage = new ProbeStage(work.kit)) {
            NativeKit.Result result;
            env.put("HOME", stage.home.getPath());
            env.put("GIT_CEILING_DIRECTORIES", stage.root.getPath());
            try {
                result = work.kit.runTimed(stage.cwd, env, 120, "git", args);
            } finally {
                env.clear();
            }
            if (result.code != 0) throw new IOException("私库读取失败，请检查地址、只读权限、网络或证书");
            File archive = new File(stage.root, "snapshot.zip");
            result =
                    work.kit.runTimed(
                            new File(stage.cwd, "repo"),
                            null,
                            60,
                            "git",
                            "archive",
                            "--format=zip",
                            "--output=" + archive,
                            "HEAD");
            if (result.code != 0 || archive.length() > Workspaces.MAX_TOTAL)
                throw new IOException("仓库为空、过大或无法读取快照");
            Set<String> keys = new HashSet<>(protectedKeys);
            keys.add(token);
            try (InputStream in = new FileInputStream(archive)) {
                return work.imported(in,name,keys,new ImportLog.Batch(),"Git 快照").getName();
            }
        }
    }
}
