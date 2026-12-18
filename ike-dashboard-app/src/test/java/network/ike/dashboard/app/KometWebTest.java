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

import com.sun.net.httpserver.HttpServer;
import javafx.application.Platform;
import javafx.scene.Parent;
import javafx.scene.Scene;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Komet Web run from the dashboard: the newest main-line build on Nexus is offered, downloaded, checked against its
 * SHA-1 and unpacked beside the Komets; it is served on the loopback address, telling the app where the service the
 * dashboard runs is; a newer deploy has a notice; and the tab starts it once the service runs. An {@link HttpServer}
 * stands in for Nexus. The tab is drawn headless with Monocle and written to {@code target/dashboard-komet-web.png}.
 */
class KometWebTest {

    private static final String DIRECTORY = "/repository/ike-public/network/ike/komet/komet-web/";
    private static final String DEPLOY = "1-20261218.090000-26";

    @TempDir
    Path folder;

    private HttpServer nexus;
    private KometWebServer web;
    private Process sleeper;
    private final Map<String, byte[]> served = new HashMap<>();

    @BeforeAll
    static void startHeadless() throws Exception {
        System.setProperty("glass.platform", "Monocle");
        System.setProperty("monocle.platform", "Headless");
        System.setProperty("prism.order", "sw");
        CompletableFuture<Void> started = new CompletableFuture<>();
        try {
            Platform.startup(() -> started.complete(null));
        } catch (IllegalStateException alreadyStarted) {
            started.complete(null);
        }
        started.get(30, TimeUnit.SECONDS);
    }

    @AfterEach
    void stop() {
        if (nexus != null) {
            nexus.stop(0);
        }
        if (web != null) {
            web.stop();
        }
        if (sleeper != null) {
            sleeper.destroyForcibly();
        }
    }

    @Test
    void findsTheNewestDeployOfTheDistZipWithItsChecksum() throws Exception {
        byte[] zip = appZip();
        serve(zip, sha1(zip));

        Optional<KometWebDownload.Offer> offer = KometWebDownload.newest(HttpClient.newHttpClient(), repository());

        assertThat(offer).isPresent();
        assertThat(offer.get().version()).as("the main line's, never a feature's").isEqualTo("1-SNAPSHOT");
        assertThat(offer.get().fileVersion()).as("the newest deploy of the zip, not of the pom").isEqualTo(DEPLOY);
        assertThat(offer.get().uri().getPath()).endsWith("/1-SNAPSHOT/komet-web-" + DEPLOY + "-dist.zip");
        assertThat(offer.get().sizeBytes()).isEqualTo(zip.length);
        assertThat(offer.get().sha1()).isEqualTo(sha1(zip));
    }

    @Test
    void downloadsChecksAndUnpacksTheBuildAndRemovesTheOneBeforeButNotTheOneServed() throws Exception {
        byte[] zip = appZip();
        serve(zip, sha1(zip));
        Path placedIn = folder.resolve("komet-web");
        Path older = Files.createDirectories(placedIn.resolve("komet-web-1-20261201.100000-20"));
        Files.writeString(older.resolve("index.html"), "<html>old</html>");
        Path serving = Files.createDirectories(placedIn.resolve("komet-web-1-20261210.100000-25"));
        Files.writeString(serving.resolve("index.html"), "<html>served</html>");
        KometWebDownload.Offer offer = KometWebDownload.newest(HttpClient.newHttpClient(), repository()).orElseThrow();

        KometWebDownload.Installed installed = KometWebDownload.download(HttpClient.newHttpClient(), offer, placedIn,
                folder.resolve("repository"), new Transfer("Komet Web"), cancel -> { }, serving::equals);

        assertThat(installed).isEqualTo(new KometWebDownload.Installed(placedIn.resolve("komet-web-" + DEPLOY), DEPLOY));
        assertThat(installed.folder().resolve("index.html")).hasContent("<html><body>Komet Web</body></html>");
        assertThat(installed.folder().resolve("assets/index-abc.js")).exists();
        assertThat(names(placedIn)).as("the older build removed, the one served kept, nothing staged left")
                .containsExactlyInAnyOrder("komet-web-" + DEPLOY, serving.getFileName().toString());
        assertThat(folder.resolve("repository/network/ike/komet/komet-web/1-SNAPSHOT").resolve(offer.fileName())).exists();
        assertThat(KometWebDownload.installed(placedIn)).contains(installed);
        assertThat(KometWebDownload.placed(placedIn, offer)).isTrue();
    }

    @Test
    void aDownloadThatDoesNotMatchItsChecksumIsRefusedAndNothingIsUnpacked() throws Exception {
        serve(appZip(), "0000000000000000000000000000000000000000");
        Path placedIn = folder.resolve("komet-web");
        KometWebDownload.Offer offer = KometWebDownload.newest(HttpClient.newHttpClient(), repository()).orElseThrow();

        assertThatThrownBy(() -> KometWebDownload.download(HttpClient.newHttpClient(), offer, placedIn,
                folder.resolve("repository"), new Transfer("Komet Web"), cancel -> { }, path -> false))
                .hasMessageContaining("does not match its published SHA-1");
        assertThat(names(placedIn)).isEmpty();
    }

    @Test
    void aZipNamingAFileOutsideItsFolderIsRefused() throws IOException {
        Path zip = Files.write(folder.resolve("evil.zip"), zip(Map.of("index.html", "<html></html>", "../outside.txt", "x")));

        assertThatThrownBy(() -> KometWebDownload.unzip(zip, folder.resolve("unpacked")))
                .hasMessageContaining("outside its folder");
        assertThat(folder.resolve("outside.txt")).doesNotExist();
    }

    @Test
    void servesTheAppAndTellsItWhereTheServiceRunsNowWhateverItsPort() throws Exception {
        Path app = Files.createDirectories(folder.resolve("komet-web-" + DEPLOY));
        KometWebDownload.unzip(Files.write(folder.resolve("app.zip"), appZip()), app);
        Files.writeString(folder.resolve("secret.txt"), "not served");
        AtomicReference<Optional<String>> service = new AtomicReference<>(Optional.empty());
        web = KometWebServer.start(app, 0, service::get);
        HttpClient http = HttpClient.newHttpClient();

        assertThat(web.url().toString()).as("by name: the service accepts localhost pages")
                .isEqualTo("http://localhost:" + web.port() + "/");
        HttpResponse<String> page = get(http, "/");
        assertThat(page.statusCode()).isEqualTo(200);
        assertThat(page.headers().firstValue("Content-Type")).contains("text/html; charset=utf-8");
        assertThat(page.headers().firstValue("Cache-Control")).contains("no-cache");
        assertThat(page.body()).contains("Komet Web");

        HttpResponse<String> script = get(http, "/assets/index-abc.js");
        assertThat(script.headers().firstValue("Content-Type")).contains("text/javascript; charset=utf-8");
        assertThat(script.headers().firstValue("Cache-Control")).contains("public, max-age=31536000, immutable");

        assertThat(get(http, KometWebServer.CONFIG).body()).as("no service running")
                .contains("window.KOMET_WEB_CONFIG = {};").doesNotContain("localhost:8085");
        service.set(Optional.of("http://localhost:18085"));
        assertThat(get(http, KometWebServer.CONFIG).body()).as("the service, asked again at each load, not the build's own file")
                .contains("window.KOMET_WEB_CONFIG = { serviceUrl: 'http://localhost:18085' };");

        assertThat(get(http, "/patterns/new").body()).as("a path the app routes itself").contains("Komet Web");
        assertThat(get(http, "/assets/missing.js").statusCode()).isEqualTo(404);
        assertThat(get(http, "/%2e%2e/secret.txt").statusCode()).as("nothing outside the build").isEqualTo(404);
        assertThat(http.send(HttpRequest.newBuilder(web.url()).POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(405);
    }

    @Test
    void aNewerDeployIsAnUpdateOnlyForSomeoneWhoDownloadedAnOlderOneAndHasANotice() throws IOException {
        KometWebDownload.Offer offer = offer(DEPLOY);
        Path placedIn = folder.resolve("komet-web");

        assertThat(KometWebDownload.update(placedIn, offer)).as("nothing downloaded: Komet Web is not in use here").isEmpty();
        Path yours = Files.createDirectories(placedIn.resolve("komet-web-1-20261217.151136-25"));
        Files.writeString(yours.resolve("index.html"), "<html></html>");
        Files.createDirectories(placedIn.resolve(".komet-web-" + DEPLOY + ".unpacking"));
        assertThat(KometWebDownload.update(placedIn, offer)).contains(new KometWebDownload.Update(offer, "1-20261217.151136-25"));

        Notices.Inputs inputs = new Notices.Inputs(List.of(), List.of(), Map.of(), Optional.empty(), List.of(), Optional.empty(),
                Optional.empty(), Map.of(), java.util.Set.of(), java.util.Set.of(), Optional.empty(), List.of(),
                Instant.parse("2026-12-18T12:00:00Z"), Optional.empty(), Optional.empty(),
                KometWebDownload.update(placedIn, offer));
        assertThat(Notices.compute(inputs, id -> false)).singleElement().satisfies(notice -> {
            assertThat(notice.id()).isEqualTo("komet-web:" + DEPLOY);
            assertThat(notice.title()).isEqualTo("A newer Komet Web is available");
            assertThat(notice.detail()).startsWith("Build 26 of 1-SNAPSHOT, deployed ").contains("You have build 25.");
            assertThat(notice.action()).contains(new NoticeAction.DownloadKometWeb(offer));
        });

        Path newest = Files.createDirectories(placedIn.resolve(offer.folderName()));
        Files.writeString(newest.resolve("index.html"), "<html></html>");
        assertThat(KometWebDownload.update(placedIn, offer)).as("the newest is downloaded").isEmpty();
    }

    @Test
    void downloadedBuildsAreUnpackedBesideTheKometsInstalled() {
        DashboardSettings settings = new DashboardSettings(Path.of("/Users/a/Solor"), Path.of("/Users/a/Applications/IKE/Komet"),
                "https://nexus", "id", Path.of("/Users/a/.m2/repository"), Path.of("/Users/a/Library/Logs"), java.util.Set.of(),
                Path.of("/Users/a/knowledge-bases"));

        assertThat(KometWebDownload.folder(settings)).isEqualTo(Path.of("/Users/a/Applications/IKE/komet-web").toAbsolutePath());
    }

    @Test
    void theTabWaitsForTheServiceThenDownloadsAndStartsOnThePortChosen() throws Exception {
        KometWebDownload.Offer offer = offer(DEPLOY);
        ServiceRun run = readyService();
        List<Integer> asked = new ArrayList<>();
        List<Boolean> shownToService = new ArrayList<>();

        List<Object> shown = onFx(() -> {
            DashboardView view = new DashboardView();
            new Scene(view, 1080, 640);
            view.showKometWeb();
            KometWebPane pane = view.kometWeb();
            pane.setOnStart(asked::add);
            pane.setOnShowService(() -> shownToService.add(true));
            pane.setNexus(Optional.of(offer), false, Optional.empty());
            layout(view);
            boolean waitsForService = button(pane, "Download and Start").isDisable();
            String before = String.join(" ", Words.of(pane));
            button(pane, "Open Service Tab").fire();

            pane.setService(Optional.of(run));
            pane.setPort(18086);
            layout(view);
            boolean startable = !button(pane, "Download and Start").isDisable();
            String after = String.join(" ", Words.of(pane));
            write(view.getScene().snapshot(null), Path.of("target", "dashboard-komet-web.png"));
            button(pane, "Download and Start").fire();
            return List.of(waitsForService, before, startable, after, view.showingKometWeb());
        });

        assertThat(shown.get(0)).as("no service: nothing for Komet Web to call").isEqualTo(true);
        assertThat((String) shown.get(1)).contains("Komet Web 1-SNAPSHOT, deployed", "None downloaded yet.",
                "tinkar-service is not running.");
        assertThat(shownToService).containsExactly(true);
        assertThat(shown.get(2)).isEqualTo(true);
        assertThat((String) shown.get(3)).contains("tinkar-service at http://localhost:18085, on SOLOR-GUDID");
        assertThat(shown.get(4)).isEqualTo(true);
        assertThat(asked).containsExactly(18086);
    }

    @Test
    void whileServedTheTabLinksToItAndStopsIt() throws Exception {
        Path app = Files.createDirectories(folder.resolve("komet-web-" + DEPLOY));
        Files.writeString(app.resolve("index.html"), "<html></html>");
        web = KometWebServer.start(app, 0, Optional::empty);
        List<URI> opened = new ArrayList<>();
        List<Boolean> stopped = new ArrayList<>();

        List<Object> shown = onFx(() -> {
            KometWebPane pane = new KometWebPane();
            new Scene(pane, 1080, 640);
            pane.setOnOpenLink(opened::add);
            pane.setOnStop(() -> stopped.add(true));
            pane.setInstalled(Optional.of(new KometWebDownload.Installed(app, DEPLOY)));
            pane.setServing(Optional.of(web));
            layout(pane);
            String words = String.join(" ", Words.of(pane));
            boolean startDisabled = button(pane, "Running").isDisable();
            button(pane, "Open in Browser").fire();
            button(pane, "Stop").fire();
            return List.of(words, startDisabled);
        });

        assertThat((String) shown.get(0)).contains("Serving Komet Web since", DEPLOY);
        assertThat(shown.get(1)).isEqualTo(true);
        assertThat(opened).containsExactly(web.url());
        assertThat(stopped).containsExactly(true);
    }

    /** A service that has started: a real process, whose log says what tinkar-service's says once ready. */
    private ServiceRun readyService() throws IOException {
        Path source = Files.writeString(folder.resolve("Sleep.java"),
                "class Sleep { public static void main(String[] args) throws Exception { Thread.sleep(60_000); } }");
        String java = ProcessHandle.current().info().command().orElseThrow();
        sleeper = new ProcessBuilder(java, source.toString()).start();
        Path log = Files.writeString(folder.resolve("service.log"), "… " + TinkarService.READY_LINE + " in 9.1 seconds\n");
        KnowledgeBase gudid = new KnowledgeBase("SOLOR-GUDID-FULL-20250915 RocksKb", Path.of("/Solor/gudid"), StoreKind.ROCKS,
                3_000_000_000L, Optional.empty(), Map.of(), Instant.parse("2026-11-02T17:05:55Z"));
        TinkarService.Launch launch = new TinkarService.Launch(new TinkarService.Build(Path.of("/a/tinkar-service.jar"), "", 27,
                Instant.EPOCH), new TinkarService.Jdk(Path.of("/jdk"), 27), gudid, new HeapSizing.Need(8 * HeapSizing.GIB, 0),
                18085, 19095);
        ServiceRun run = new ServiceRun(launch, sleeper, log, Instant.now());
        assertThat(run.state()).isEqualTo(ServiceRun.State.READY);
        return run;
    }

    /** Serves Komet Web as Nexus does: its versions, a snapshot's deploys (the pom and the zip), the zip and its SHA-1. */
    private void serve(byte[] zip, String sha1) throws IOException {
        served.put(DIRECTORY + "maven-metadata.xml", """
                <metadata><groupId>network.ike.komet</groupId><artifactId>komet-web</artifactId><versioning>
                <versions><version>1-SNAPSHOT</version><version>1-komet_web_download-SNAPSHOT</version></versions>
                </versioning></metadata>
                """.getBytes(StandardCharsets.UTF_8));
        served.put(DIRECTORY + "1-SNAPSHOT/maven-metadata.xml", """
                <metadata><versioning><snapshotVersions>
                <snapshotVersion><classifier>dist</classifier><extension>zip</extension><value>1-20261217.151136-25</value><updated>20261217151136</updated></snapshotVersion>
                <snapshotVersion><extension>pom</extension><value>1-20261219.000000-27</value><updated>20261219000000</updated></snapshotVersion>
                <snapshotVersion><classifier>dist</classifier><extension>zip</extension><value>%s</value><updated>20261218090000</updated></snapshotVersion>
                </snapshotVersions></versioning></metadata>
                """.formatted(DEPLOY).getBytes(StandardCharsets.UTF_8));
        String file = DIRECTORY + "1-SNAPSHOT/komet-web-" + DEPLOY + "-dist.zip";
        served.put(file, zip);
        served.put(file + ".sha1", sha1.getBytes(StandardCharsets.US_ASCII));
        nexus = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        nexus.createContext("/", exchange -> {
            byte[] body = served.get(exchange.getRequestURI().getPath());
            if (body == null) {
                exchange.sendResponseHeaders(404, -1);
            } else if (exchange.getRequestMethod().equals("HEAD")) {
                exchange.getResponseHeaders().add("Content-Length", String.valueOf(body.length));
                exchange.sendResponseHeaders(200, -1);
            } else {
                exchange.sendResponseHeaders(200, body.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(body);
                }
            }
            exchange.close();
        });
        nexus.start();
    }

    private String repository() {
        return "http://127.0.0.1:" + nexus.getAddress().getPort() + "/repository/ike-public/";
    }

    private HttpResponse<String> get(HttpClient http, String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + web.port() + path)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static KometWebDownload.Offer offer(String fileVersion) {
        return new KometWebDownload.Offer("1-SNAPSHOT", fileVersion, URI.create("https://nexus/komet-web-" + fileVersion + "-dist.zip"),
                Instant.parse("2026-12-18T09:00:00Z"), 311_507L, "9cf6fcf53f6de9fe8e2e800d2d7f9d27154e16fe");
    }

    /** What Komet Web's build zips: index.html, its assets, and the config script it loads first. */
    private static byte[] appZip() throws IOException {
        Map<String, String> files = new java.util.LinkedHashMap<>();
        files.put("assets/", "");
        files.put("assets/index-abc.js", "console.log('Komet Web');");
        files.put("index.html", "<html><body>Komet Web</body></html>");
        files.put("komet-web-config.js", "window.KOMET_WEB_CONFIG = {};");
        return zip(files);
    }

    private static byte[] zip(Map<String, String> files) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, String> file : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(file.getKey()));
                zip.write(file.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private String sha1(byte[] bytes) throws IOException {
        Path file = Files.write(Files.createTempFile(folder, "sha1", ".bin"), bytes);
        try {
            return KometInstaller.digest(file, "SHA-1");
        } finally {
            Files.delete(file);
        }
    }

    private static List<String> names(Path folder) throws IOException {
        if (Files.notExists(folder)) {
            return List.of();
        }
        try (Stream<Path> list = Files.list(folder)) {
            return list.map(path -> path.getFileName().toString()).toList();
        }
    }

    private static javafx.scene.control.Button button(javafx.scene.Node root, String text) {
        return all(root).stream().filter(node -> node instanceof javafx.scene.control.Button button && text.equals(button.getText()))
                .map(javafx.scene.control.Button.class::cast).findFirst().orElseThrow(() -> new AssertionError("no button " + text));
    }

    private static List<javafx.scene.Node> all(javafx.scene.Node root) {
        List<javafx.scene.Node> found = new ArrayList<>();
        found.add(root);
        if (root instanceof javafx.scene.control.ScrollPane scroll && scroll.getContent() != null) {
            found.addAll(all(scroll.getContent()));
        }
        if (root instanceof Parent parent) {
            parent.getChildrenUnmodifiable().forEach(child -> found.addAll(all(child)));
        }
        return found;
    }

    private static void layout(Parent root) {
        root.applyCss();
        root.layout();
    }

    private static void write(javafx.scene.image.WritableImage image, Path png) throws IOException {
        java.awt.image.BufferedImage buffered = new java.awt.image.BufferedImage((int) image.getWidth(),
                (int) image.getHeight(), java.awt.image.BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < buffered.getHeight(); y++) {
            for (int x = 0; x < buffered.getWidth(); x++) {
                buffered.setRGB(x, y, image.getPixelReader().getArgb(x, y));
            }
        }
        Files.createDirectories(png.getParent());
        javax.imageio.ImageIO.write(buffered, "png", png.toFile());
    }

    private static <T> T onFx(Callable<T> work) throws Exception {
        CompletableFuture<T> result = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                result.complete(work.call());
            } catch (Throwable e) {
                result.completeExceptionally(e);
            }
        });
        return result.get(30, TimeUnit.SECONDS);
    }
}
