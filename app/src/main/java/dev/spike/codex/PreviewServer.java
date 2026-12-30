package dev.spike.codex;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Optional browser view. A single random loopback origin, read-only and bounded by its owner. */
final class PreviewServer implements AutoCloseable {
    private final ServerSocket listener;
    private final CountDownLatch released = new CountDownLatch(1);
    private final File root;
    private final String prefix = "/" + UUID.randomUUID() + "/";
    private final String host;
    final String url;
    private volatile Socket client;
    private volatile boolean closed;
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();

    PreviewServer(File project, String rel) throws IOException {
        File page = WorkspaceFiles.resolve(project, rel);
        if (!rel.toLowerCase(Locale.ROOT).matches(".*[.]html?")) throw new IOException("请选择 HTML");
        root = page.getParentFile();
        listener = new ServerSocket();
        listener.setReuseAddress(true);
        listener.setSoTimeout(90);
        listener.bind(
                new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), 0), 6);
        host = "127.0.0.1:" + listener.getLocalPort();
        url =
                "http://"
                        + host
                        + prefix
                        + URLEncoder.encode(page.getName(), "UTF-8").replace("+", "%20");
        timer.schedule(this::close, 15, TimeUnit.MINUTES);
        ProbeStage.background(
                "html-view",
                () -> {
                    try {
                        serve();
                    } finally {
                        released.countDown();
                    }
                });
    }

    int port() {
        return listener.getLocalPort();
    }

    private void serve() {
        while (!closed) {
            try (Socket socket = listener.accept()) {
                client = socket;
                if (closed) break;
                socket.setSoTimeout(2500);
                request(socket);
            } catch (Exception ignored) {
            } finally {
                client = null;
            }
        }
    }

    private void request(Socket socket) throws Exception {
        Reader reader =
                new BufferedReader(
                        new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
        String request = NativeRpc.boundedLine(reader, 4096);
        if (request == null) return;
        String[] args = request.trim().split(" ");
        boolean validHost = false;
        for (int i = 0; i < 60; i++) {
            String line = NativeRpc.boundedLine(reader, 4096);
            if (line == null) return;
            if (line.trim().isEmpty()) break;
            if (line.regionMatches(true, 0, "Host:", 0, 5))
                validHost = line.substring(5).trim().equals(host);
        }
        OutputStream out = socket.getOutputStream();
        if (validHost && args.length == 3 && args[0].equals("GET") && args[1].startsWith(prefix)) {
            try {
                String path = URI.create(args[1]).getPath().substring(prefix.length());
                File asset = WorkspaceFiles.resolve(root, path);
                String mime = ProjectPreview.guessMime(path);
                if (mime.equals("application/octet-stream")
                        || asset.length() > Workspaces.MAX_ENTRY) throw new IOException();
                try (InputStream in =
                        Files.newInputStream(asset.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                    out.write(
                            ("HTTP/1.1 200 OK\r\nContent-Type: "
                                            + mime
                                            + "\r\n"
                                            + "Cache-Control: no-store\r\n"
                                            + "Connection: close\r\n"
                                            + "X-Content-Type-Options: nosniff\r\n"
                                            + "Referrer-Policy: no-referrer\r\n"
                                            + "Content-Security-Policy: default-src 'self' data:"
                                            + " blob:; script-src 'self' 'unsafe-inline' blob:;"
                                            + " style-src 'self' 'unsafe-inline'; connect-src"
                                            + " 'self'; frame-ancestors 'none'; worker-src 'none';"
                                            + " object-src 'none'; form-action 'none'; base-uri"
                                            + " 'none'\r\n\r\n")
                                    .getBytes(StandardCharsets.US_ASCII));
                    byte[] b = new byte[16384];
                    int n;
                    long count = 0;
                    while (!closed
                            && (n = in.read(b)) != -1
                            && (count += n) <= Workspaces.MAX_ENTRY) out.write(b, 0, n);
                    return;
                }
            } catch (IllegalArgumentException | IOException invalid) {
            }
        }
        out.write(
                "HTTP/1.1 404 Not Found\r\nConnection: close\r\n\r\n"
                        .getBytes(StandardCharsets.US_ASCII));
    }

    public void close() {
        closed = true;
        timer.shutdownNow();
        try {
            listener.close();
        } catch (IOException ignored) {
        }
        Socket s = client;
        if (s != null)
            try {
                s.close();
            } catch (IOException ignored) {
            }
        try {
            released.await(250, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
