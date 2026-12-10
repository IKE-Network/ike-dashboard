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

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * On Windows, Java unpacks what the dashboard downloads: every entry lands inside the folder it is
 * unpacked in, whichever separator the zip's tool wrote. A Komet is installed only when its download
 * matches the checksum its source published, and never when the source published none; a
 * {@link HttpServer} stands in for Nexus.
 */
class KometInstallerTest {

    private static final String VERSION = "26.1101.900";
    private static final String CLASSIFIER = "osx-aarch64";

    @TempDir
    Path folder;

    private HttpServer nexus;

    @AfterEach
    void stopNexus() {
        if (nexus != null) {
            nexus.stop(0);
        }
    }

    @Test
    void aKometWhoseSourcePublishedNoChecksumIsRefusedAndNothingIsInstalled() throws IOException {
        KometRelease release = served(Optional.empty());

        assertThatThrownBy(() -> KometInstaller.install(HttpClient.newHttpClient(), release,
                folder.resolve("Komets"), folder.resolve("repository"), message -> { }))
                .hasMessage("Nexus published no checksum for Komet " + VERSION
                        + "; the dashboard installs nothing it cannot check");
        assertThat(entries(folder.resolve("Komets"))).as("nothing installed, nothing left staged").isEmpty();
    }

    @Test
    void aKometThatMatchesItsChecksumIsInstalled() throws Exception {
        Path zip = image();
        KometRelease release = served(Optional.of("sha1:" + KometInstaller.digest(zip, "SHA-1")));

        KometInstallation installed = KometInstaller.install(HttpClient.newHttpClient(), release,
                folder.resolve("Komets"), folder.resolve("repository"), message -> { });

        assertThat(installed.bundle()).isEqualTo(folder.resolve("Komets/komet-" + VERSION));
        assertThat(entries(folder.resolve("Komets"))).containsExactly("komet-" + VERSION);
    }

    @Test
    void aKometThatDoesNotMatchItsChecksumIsRefusedAndNothingIsInstalled() throws IOException {
        KometRelease release = served(Optional.of("sha256:" + "0".repeat(64)));

        assertThatThrownBy(() -> KometInstaller.install(HttpClient.newHttpClient(), release,
                folder.resolve("Komets"), folder.resolve("repository"), message -> { }))
                .hasMessageContaining("The download of Komet " + VERSION + " does not match its published sha256");
        assertThat(entries(folder.resolve("Komets"))).as("nothing installed, nothing left staged").isEmpty();
    }

    @Test
    void aZipIsUnpackedWhicheverSeparatorItsNamesUse() throws IOException {
        Path zip = zip("komet-26.1101.900/bin/launchKomet.bat", "komet-26.1101.900\\conf\\log4j2.xml");

        KometInstaller.unzip(zip, folder.resolve("unpacked"));

        assertThat(folder.resolve("unpacked/komet-26.1101.900/bin/launchKomet.bat")).hasContent("komet-26.1101.900/bin/launchKomet.bat");
        assertThat(folder.resolve("unpacked/komet-26.1101.900/conf/log4j2.xml")).exists();
        assertThat(KometInstallations.imageLauncher(folder.resolve("unpacked/komet-26.1101.900")))
                .contains(folder.resolve("unpacked/komet-26.1101.900/bin/launchKomet.bat"));
    }

    @Test
    void anEntryOutsideTheFolderIsRefused() throws IOException {
        Path zip = zip("komet/bin/launchKomet.bat", "../escaped.txt");

        assertThatThrownBy(() -> KometInstaller.unzip(zip, folder.resolve("unpacked")))
                .hasMessageContaining("names a path outside the folder it is unpacked in: ../escaped.txt");
        assertThat(folder.resolve("escaped.txt")).doesNotExist();
    }

    private Path zip(String... names) throws IOException {
        Path zip = folder.resolve("komet-app.zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            for (String name : names) {
                out.putNextEntry(new ZipEntry(name));
                out.write(name.getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        return zip;
    }

    /** A Komet image zipped as Nexus serves it, with its Windows launcher, which needs no execute bit. */
    private Path image() throws IOException {
        Path zip = folder.resolve("served.zip");
        if (Files.notExists(zip)) {
            try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
                out.putNextEntry(new ZipEntry("komet-" + VERSION + "/bin/launchKomet.bat"));
                out.write("@echo off".getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        return zip;
    }

    /** Serves the image as Nexus does, and the release that names it with a checksum, if any. */
    private KometRelease served(Optional<String> checksum) throws IOException {
        byte[] body = Files.readAllBytes(image());
        nexus = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        nexus.createContext("/", exchange -> {
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
            exchange.close();
        });
        nexus.start();
        URI uri = URI.create("http://127.0.0.1:" + nexus.getAddress().getPort()
                + "/repository/ike-public/network/ike/komet/komet-app/" + VERSION + "/komet-app-" + VERSION + "-"
                + CLASSIFIER + ".zip");
        return new KometRelease(VERSION, KometRelease.Source.NEXUS, uri, body.length, checksum, Optional.empty(),
                Optional.of(new Coordinate("network.ike.komet", "komet-app", VERSION)), CLASSIFIER);
    }

    private static java.util.List<String> entries(Path folder) throws IOException {
        if (Files.notExists(folder)) {
            return java.util.List.of();
        }
        try (Stream<Path> list = Files.list(folder)) {
            return list.map(path -> path.getFileName().toString()).toList();
        }
    }
}
