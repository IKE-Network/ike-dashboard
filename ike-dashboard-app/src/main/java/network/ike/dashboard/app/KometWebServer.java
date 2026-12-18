/*
 * Copyright © 2026 IKE Network (support@ike.network)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package network.ike.dashboard.app;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/**
 * Komet Web, served from this machine: the folder a build was unpacked into ({@link KometWebDownload}), on the
 * loopback address only. It answers {@value #CONFIG} itself, naming the tinkar-service the dashboard runs, so the
 * app calls that service whatever port it was started on; the service accepts calls from any
 * {@code http://localhost:*} page. A path with no file, such as one the app routes itself, is answered with
 * {@code index.html}. It runs in the dashboard, and stops when the dashboard quits.
 */
public final class KometWebServer {

    /** The script Komet Web's {@code index.html} loads first, to learn where tinkar-service is. */
    static final String CONFIG = "/komet-web-config.js";

    /** The port Komet Web is served on unless the person chose another: the one after tinkar-service's REST port. */
    public static final int DEFAULT_PORT = TinkarService.DEFAULT_REST_PORT + 1;

    private static final Map<String, String> TYPES = Map.ofEntries(
            Map.entry("html", "text/html; charset=utf-8"),
            Map.entry("js", "text/javascript; charset=utf-8"),
            Map.entry("mjs", "text/javascript; charset=utf-8"),
            Map.entry("css", "text/css; charset=utf-8"),
            Map.entry("json", "application/json"),
            Map.entry("map", "application/json"),
            Map.entry("svg", "image/svg+xml"),
            Map.entry("png", "image/png"),
            Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"),
            Map.entry("gif", "image/gif"),
            Map.entry("ico", "image/x-icon"),
            Map.entry("webp", "image/webp"),
            Map.entry("woff", "font/woff"),
            Map.entry("woff2", "font/woff2"),
            Map.entry("txt", "text/plain; charset=utf-8"));

    private final HttpServer server;
    private final ExecutorService threads;
    private final Path root;
    private final Supplier<Optional<String>> serviceUrl;
    private final Instant started = Instant.now();

    private KometWebServer(HttpServer server, ExecutorService threads, Path root, Supplier<Optional<String>> serviceUrl) {
        this.server = server;
        this.threads = threads;
        this.root = root;
        this.serviceUrl = serviceUrl;
    }

    /**
     * Serves a build.
     *
     * @param root       the folder holding its {@code index.html}
     * @param port       the port, on the loopback address
     * @param serviceUrl where tinkar-service is now, such as {@code http://localhost:8085}, or empty when none runs;
     *                   asked each time the app loads, so a service started later, or on another port, is found
     * @return the server, serving
     * @throws IOException if the port is in use
     */
    public static KometWebServer start(Path root, int port, Supplier<Optional<String>> serviceUrl) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
        KometWebServer web = new KometWebServer(server, threads, root.toAbsolutePath().normalize(), serviceUrl);
        server.createContext("/", web::handle);
        server.setExecutor(threads);
        server.start();
        return web;
    }

    /**
     * Where Komet Web is, by name rather than address: tinkar-service accepts calls from {@code http://localhost:*}
     * pages, not from {@code http://127.0.0.1:*} ones.
     *
     * @return such as {@code http://localhost:8086/}
     */
    public URI url() {
        return URI.create("http://localhost:" + port() + "/");
    }

    /**
     * The port it serves on.
     *
     * @return the port
     */
    public int port() {
        return server.getAddress().getPort();
    }

    /**
     * The folder it serves.
     *
     * @return the build's folder
     */
    public Path root() {
        return root;
    }

    /**
     * When it was started.
     *
     * @return the time
     */
    public Instant started() {
        return started;
    }

    /**
     * Stops serving. A page already open in the browser keeps working until it is reloaded.
     */
    public void stop() {
        server.stop(0);
        threads.shutdownNow();
    }

    /**
     * The script naming where tinkar-service is.
     *
     * @param serviceUrl the service, or empty when none runs
     * @return the script
     */
    static String config(Optional<String> serviceUrl) {
        return "// Served by the IKE dashboard: the tinkar-service it runs.\n"
                + "window.KOMET_WEB_CONFIG = " + serviceUrl.map(url -> "{ serviceUrl: '" + url.replace("\\", "").replace("'", "") + "' }")
                .orElse("{}") + ";\n";
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String method = exchange.getRequestMethod();
            if (!"GET".equals(method) && !"HEAD".equals(method)) {
                exchange.getResponseHeaders().set("Allow", "GET, HEAD");
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            String path = URLDecoder.decode(exchange.getRequestURI().getRawPath(), StandardCharsets.UTF_8);
            if (CONFIG.equals(path)) {
                send(exchange, 200, "text/javascript; charset=utf-8", config(serviceUrl.get()).getBytes(StandardCharsets.UTF_8), false);
                return;
            }
            Path file = root.resolve(path.replaceFirst("^/+", "")).normalize();
            if (!file.startsWith(root)) {
                send(exchange, 404, "text/plain; charset=utf-8", "Not found".getBytes(StandardCharsets.UTF_8), false);
                return;
            }
            if (Files.isDirectory(file)) {
                file = file.resolve("index.html");
            }
            if (!Files.isRegularFile(file)) {
                // A path the app routes itself has no file: answer with the app. A missing asset is a 404.
                if (extension(path).isEmpty()) {
                    file = root.resolve("index.html");
                } else {
                    send(exchange, 404, "text/plain; charset=utf-8", "Not found".getBytes(StandardCharsets.UTF_8), false);
                    return;
                }
            }
            String type = TYPES.getOrDefault(extension(file.getFileName().toString()), "application/octet-stream");
            // Vite names each asset by its content, so an asset may be kept; the page itself is asked for each time.
            boolean immutable = root.relativize(file).startsWith("assets");
            send(exchange, 200, type, Files.readAllBytes(file), immutable);
        }
    }

    private static void send(HttpExchange exchange, int status, String type, byte[] body, boolean immutable) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.getResponseHeaders().set("Cache-Control", immutable ? "public, max-age=31536000, immutable" : "no-cache");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        boolean head = "HEAD".equals(exchange.getRequestMethod());
        exchange.sendResponseHeaders(status, head ? -1 : body.length == 0 ? -1 : body.length);
        if (!head && body.length > 0) {
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        }
    }

    private static String extension(String name) {
        String last = name.substring(name.lastIndexOf('/') + 1);
        int dot = last.lastIndexOf('.');
        return dot < 0 ? "" : last.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
