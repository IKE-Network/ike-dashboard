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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.jar.Attributes;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The tinkar-service build on Nexus: the newest main-line snapshot is offered, never a feature's, and is
 * downloaded, checked against its SHA-1 and placed where the IKE Service tab finds it, and a newer deploy than that
 * placed has a notice. An {@link HttpServer} stands in for Nexus, serving what it serves for tinkar-service.
 */
class ServiceDownloadTest {

    private static final String DIRECTORY = "/repository/ike-public/dev/ikm/tinkar/tinkar-service/";
    private static final String DEPLOY = "1.0.5-20261217.151136-30";

    @TempDir
    Path folder;

    private HttpServer nexus;
    private final Map<String, byte[]> served = new HashMap<>();

    @AfterEach
    void stopNexus() {
        if (nexus != null) {
            nexus.stop(0);
        }
    }

    @Test
    void offersOnlyMainLineSnapshotsNewestFirst() {
        assertThat(ServiceDownload.snapshots(List.of("1.0.4", "1.0.5-SNAPSHOT", "1.0.5", "1.0.5-tinkar_service_download-SNAPSHOT",
                "1.0.10-SNAPSHOT", "1.0.6-SNAPSHOT"))).containsExactly("1.0.10-SNAPSHOT", "1.0.6-SNAPSHOT", "1.0.5-SNAPSHOT");
    }

    @Test
    void findsTheNewestDeployOfTheNewestSnapshotWithItsChecksum() throws Exception {
        byte[] jar = serviceJar();
        serve(jar, sha1(jar));

        Optional<ServiceDownload.Offer> offer = ServiceDownload.newest(HttpClient.newHttpClient(), repository());

        assertThat(offer).isPresent();
        assertThat(offer.get().version()).isEqualTo("1.0.5-SNAPSHOT");
        assertThat(offer.get().fileVersion()).as("the newer of the two deploys").isEqualTo(DEPLOY);
        assertThat(offer.get().deployed()).isEqualTo(Instant.parse("2026-12-17T15:11:36Z"));
        assertThat(offer.get().sha1()).isEqualTo(sha1(jar));
        assertThat(offer.get().sizeBytes()).isEqualTo(jar.length);
        assertThat(offer.get().fileName()).isEqualTo("tinkar-service-" + DEPLOY + ".jar");
    }

    @Test
    void downloadsChecksAndPlacesTheBuildAndRemovesTheOneBefore() throws Exception {
        byte[] jar = serviceJar();
        serve(jar, sha1(jar));
        Path placedIn = folder.resolve("tinkar-service");
        Path older = Files.createDirectories(placedIn).resolve("tinkar-service-1.0.5-20261201.100000-20.jar");
        Files.write(older, serviceJar());
        Path running = placedIn.resolve("tinkar-service-1.0.5-20261210.100000-25.jar");
        Files.write(running, serviceJar());
        ServiceDownload.Offer offer = ServiceDownload.newest(HttpClient.newHttpClient(), repository()).orElseThrow();

        TinkarService.Build build = ServiceDownload.download(HttpClient.newHttpClient(), offer, placedIn,
                folder.resolve("repository"), new Transfer("tinkar-service"), cancel -> { }, running::equals);

        assertThat(build.jar()).isEqualTo(placedIn.resolve(offer.fileName()));
        assertThat(build.version()).isEqualTo("1.0.5-SNAPSHOT");
        assertThat(build.jdk()).isEqualTo(27);
        assertThat(ServiceDownload.placed(placedIn, offer)).isTrue();
        assertThat(names(placedIn)).as("the older build removed, the one running kept, nothing staged left")
                .containsExactlyInAnyOrder(offer.fileName(), running.getFileName().toString());
        assertThat(folder.resolve("repository/dev/ikm/tinkar/tinkar-service/1.0.5-SNAPSHOT").resolve(offer.fileName()))
                .as("kept in the local repository, as Komet's image is").exists();
        assertThat(TinkarService.builds(placedIn)).extracting(TinkarService.Build::jar).contains(build.jar());
    }

    @Test
    void aDownloadThatDoesNotMatchItsChecksumIsRefusedAndNothingIsPlaced() throws Exception {
        serve(serviceJar(), "0000000000000000000000000000000000000000");
        Path placedIn = folder.resolve("tinkar-service");
        ServiceDownload.Offer offer = ServiceDownload.newest(HttpClient.newHttpClient(), repository()).orElseThrow();

        assertThatThrownBy(() -> ServiceDownload.download(HttpClient.newHttpClient(), offer, placedIn,
                folder.resolve("repository"), new Transfer("tinkar-service"), cancel -> { }, path -> false))
                .hasMessageContaining("does not match its published SHA-1");
        assertThat(names(placedIn)).isEmpty();
    }

    @Test
    void aBuildWithNoPublishedChecksumIsNotOffered() throws Exception {
        serve(serviceJar(), null);

        assertThatThrownBy(() -> ServiceDownload.newest(HttpClient.newHttpClient(), repository()))
                .hasMessageContaining("published no checksum");
    }

    @Test
    void aNewerDeployIsAnUpdateOnlyForSomeoneWhoDownloadedAnOlderOne() throws IOException {
        ServiceDownload.Offer offer = offer("1.0.5-20261218.090000-31");
        Path placedIn = folder.resolve("tinkar-service");

        assertThat(ServiceDownload.update(placedIn, offer)).as("nothing downloaded: the service is not in use here").isEmpty();

        Files.createDirectories(placedIn);
        Files.write(placedIn.resolve("tinkar-service-1.0.5-20261217.151136-30.jar"), serviceJar());
        Files.write(placedIn.resolve(".tinkar-service-1.0.5-20261218.090000-31.jar.download"), new byte[0]);
        assertThat(ServiceDownload.update(placedIn, offer)).contains(new ServiceDownload.Update(offer, "1.0.5-20261217.151136-30"));

        Files.write(placedIn.resolve(offer.fileName()), serviceJar());
        assertThat(ServiceDownload.update(placedIn, offer)).as("the newest is downloaded").isEmpty();

        assertThat(ServiceDownload.update(placedIn, offer("1.0.5-20261201.100000-20")))
                .as("an older deploy than the one here is no update").isEmpty();
        assertThat(ServiceDownload.stamp("1.0.10-20261219.080000-1")).isGreaterThan(ServiceDownload.stamp("1.0.9-20261218.080000-40"));
    }

    @Test
    void aNewerBuildHasANoticeWithDownloadOneForEachDeploy() {
        ServiceDownload.Offer offer = offer("1.0.5-20261218.090000-31");
        Notices.Inputs inputs = new Notices.Inputs(List.of(), List.of(), Map.of(), Optional.empty(), List.of(), Optional.empty(),
                Optional.empty(), Map.of(), java.util.Set.of(), java.util.Set.of(), Optional.empty(), List.of(),
                Instant.parse("2026-12-18T12:00:00Z"), Optional.empty(),
                Optional.of(new ServiceDownload.Update(offer, "1.0.5-20261217.151136-30")));

        List<Notice> notices = Notices.compute(inputs, id -> false);

        assertThat(notices).singleElement().satisfies(notice -> {
            assertThat(notice.id()).isEqualTo("tinkar-service:1.0.5-20261218.090000-31");
            assertThat(notice.urgency()).isEqualTo(Notice.Urgency.ACTION);
            assertThat(notice.title()).isEqualTo("A newer tinkar-service is available");
            assertThat(notice.detail()).startsWith("Build 31 of 1.0.5-SNAPSHOT, deployed ").contains("You have build 30.");
            assertThat(notice.action()).contains(new NoticeAction.DownloadService(offer));
        });
        assertThat(Notices.compute(inputs, "tinkar-service:1.0.5-20261218.090000-31"::equals)).as("dismissed").isEmpty();
    }

    @Test
    void downloadedBuildsArePlacedBesideTheKometsInstalled() {
        DashboardSettings settings = new DashboardSettings(Path.of("/Users/a/Solor"), Path.of("/Users/a/Applications/IKE/Komet"),
                "https://nexus", "id", Path.of("/Users/a/.m2/repository"), Path.of("/Users/a/Library/Logs"), java.util.Set.of(),
                Path.of("/Users/a/knowledge-bases"));

        assertThat(ServiceDownload.folder(settings)).isEqualTo(Path.of("/Users/a/Applications/IKE/tinkar-service").toAbsolutePath());
    }

    /** Serves tinkar-service as Nexus does: its versions, a snapshot's two deploys, the newer jar and its SHA-1. */
    private void serve(byte[] jar, String sha1) throws IOException {
        served.put(DIRECTORY + "maven-metadata.xml", """
                <metadata><groupId>dev.ikm.tinkar</groupId><artifactId>tinkar-service</artifactId><versioning>
                <versions><version>1.0.4</version><version>1.0.5-SNAPSHOT</version><version>1.0.5</version>
                <version>1.0.5-tinkar_service_download-SNAPSHOT</version></versions></versioning></metadata>
                """.getBytes(StandardCharsets.UTF_8));
        served.put(DIRECTORY + "1.0.5-SNAPSHOT/maven-metadata.xml", """
                <metadata><versioning><snapshotVersions>
                <snapshotVersion><extension>jar</extension><value>1.0.5-20261210.100000-25</value><updated>20261210100000</updated></snapshotVersion>
                <snapshotVersion><classifier>cyclonedx</classifier><extension>json</extension><value>1.0.5-20261218.000000-31</value><updated>20261218000000</updated></snapshotVersion>
                <snapshotVersion><extension>jar</extension><value>%s</value><updated>20261217151136</updated></snapshotVersion>
                <snapshotVersion><extension>pom</extension><value>%s</value><updated>20261217151136</updated></snapshotVersion>
                </snapshotVersions></versioning></metadata>
                """.formatted(DEPLOY, DEPLOY).getBytes(StandardCharsets.UTF_8));
        String file = DIRECTORY + "1.0.5-SNAPSHOT/tinkar-service-" + DEPLOY + ".jar";
        served.put(file, jar);
        if (sha1 != null) {
            served.put(file + ".sha1", sha1.getBytes(StandardCharsets.US_ASCII));
        }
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

    private static ServiceDownload.Offer offer(String fileVersion) {
        return new ServiceDownload.Offer("1.0.5-SNAPSHOT", fileVersion, java.net.URI.create("https://nexus/" + fileVersion + ".jar"),
                Instant.parse("2026-12-18T09:00:00Z"), 131_280_053L, "9cf6fcf53f6de9fe8e2e800d2d7f9d27154e16fe");
    }

    private String repository() {
        return "http://127.0.0.1:" + nexus.getAddress().getPort() + "/repository/ike-public/";
    }

    /** A jar whose manifest starts tinkar-service, as its Spring Boot build's does. */
    private static byte[] serviceJar() throws IOException {
        Manifest manifest = new Manifest();
        Attributes main = manifest.getMainAttributes();
        main.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        main.putValue("Start-Class", TinkarService.START_CLASS);
        main.putValue("Implementation-Version", "1.0.5-SNAPSHOT");
        main.putValue("Build-Jdk-Spec", "27");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (JarOutputStream jar = new JarOutputStream(bytes, manifest)) {
            jar.flush();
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
}
