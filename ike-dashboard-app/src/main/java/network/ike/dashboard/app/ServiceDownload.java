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

import network.ike.dashboard.download.DownloadListener;
import network.ike.dashboard.download.MavenDataStoreDownloadTask;
import network.ike.dashboard.journal.UsageJournal;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The tinkar-service build deployed to Nexus, for a computer with no tinkar-service checkout: the newest snapshot
 * of {@code dev.ikm.tinkar:tinkar-service}, the Spring Boot jar its build deploys, which carries the RocksDB
 * natives of every platform. It downloads into the local Maven repository, as Komet's image does, and is placed in
 * a folder of its own beside the Komets installed ({@link #folder}), where the IKE Service tab finds it when no folder
 * of builds is chosen. A feature branch's snapshot ({@code 1.0.5-name-SNAPSHOT}) is never offered.
 */
public final class ServiceDownload {

    /** tinkar-service's group. */
    public static final String GROUP = "dev.ikm.tinkar";

    /** tinkar-service's artifact. */
    public static final String ARTIFACT = "tinkar-service";

    /** The folder, beside the Komets installed, a downloaded build is placed in. */
    static final String FOLDER = "tinkar-service";

    /** A snapshot of the main line, such as {@code 1.0.5-SNAPSHOT}; a feature's has its name before the suffix. */
    private static final Pattern MAIN_SNAPSHOT = Pattern.compile("\\d+(\\.\\d+)*-SNAPSHOT");

    /** A jar this class placed: the artifact, then the deploy's timestamped version. */
    private static final Pattern PLACED = Pattern.compile(ARTIFACT + "-(.+)\\.jar");

    private static final Duration TIMEOUT = Duration.ofSeconds(20);

    private ServiceDownload() {
    }

    /**
     * One deploy of the jar.
     *
     * @param version     the snapshot version, such as {@code 1.0.5-SNAPSHOT}
     * @param fileVersion the deploy's timestamped version, such as {@code 1.0.5-20261217.151136-30}
     * @param uri         where the jar is
     * @param deployed    when it was deployed
     * @param sizeBytes   its size, or -1 when Nexus did not say
     * @param sha1        the SHA-1 Nexus keeps beside it
     */
    public record Offer(String version, String fileVersion, URI uri, Instant deployed, long sizeBytes, String sha1) {

        /**
         * The name the jar is placed under, unique to its deploy.
         *
         * @return such as {@code tinkar-service-1.0.5-20261217.151136-30.jar}
         */
        public String fileName() {
            return ARTIFACT + "-" + fileVersion + ".jar";
        }
    }

    /**
     * A newer deploy on Nexus than the one downloaded, for the notice that offers it.
     *
     * @param offer the newer deploy
     * @param yours the timestamped version of the deploy downloaded, such as {@code 1.0.5-20261217.151136-30}
     */
    public record Update(Offer offer, String yours) {
    }

    /**
     * Whether Nexus has a newer deploy than the one downloaded. Only someone who has downloaded tinkar-service is
     * told: with none downloaded, the service is not in use here.
     *
     * @param folder the folder downloaded builds are placed in
     * @param offer  the newest deploy on Nexus
     * @return the update, or empty when none is downloaded or the newest is
     */
    public static Optional<Update> update(Path folder, Offer offer) {
        if (placed(folder, offer) || !Files.isDirectory(folder)) {
            return Optional.empty();
        }
        try (Stream<Path> jars = Files.list(folder)) {
            return jars.map(path -> PLACED.matcher(path.getFileName().toString())).filter(java.util.regex.Matcher::matches)
                    .map(matcher -> matcher.group(1))
                    .max(Comparator.comparing(ServiceDownload::stamp))
                    .filter(yours -> stamp(yours).compareTo(stamp(offer.fileVersion())) < 0)
                    .map(yours -> new Update(offer, yours));
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    /**
     * When a deploy was made, as its timestamped version says: {@code 20261217.151136} of
     * {@code 1.0.5-20261217.151136-30}, which sorts as the deploys were made whatever the version before it.
     *
     * @param fileVersion the timestamped version
     * @return the timestamp, or the whole when it has none
     */
    static String stamp(String fileVersion) {
        String[] parts = fileVersion.split("-");
        return parts.length >= 3 ? parts[parts.length - 2] : fileVersion;
    }

    /**
     * Where downloaded builds are placed: a {@value #FOLDER} folder beside the folder Komets install in, so
     * {@code ~/Applications/IKE/tinkar-service}, or on Windows {@code %LOCALAPPDATA%\Programs\IKE\tinkar-service}.
     *
     * @param settings the dashboard's settings
     * @return the folder
     */
    public static Path folder(DashboardSettings settings) {
        Path install = settings.installLocation().toAbsolutePath();
        return (install.getParent() == null ? install : install.getParent()).resolve(FOLDER);
    }

    /**
     * The newest main-line snapshot on Nexus that has a jar.
     *
     * @param http          the client
     * @param repositoryUrl the repository, such as {@link KometReleases#PUBLIC_URL}
     * @return the deploy, or empty when none is deployed
     * @throws IOException          if Nexus cannot be asked, or published no checksum
     * @throws InterruptedException if interrupted
     */
    public static Optional<Offer> newest(HttpClient http, String repositoryUrl) throws IOException, InterruptedException {
        return newestDeploy(http, repositoryUrl, GROUP, ARTIFACT, "", "jar").map(found -> new Offer(found.version(),
                found.fileVersion(), found.uri(), found.deployed(), found.sizeBytes(), found.sha1()));
    }

    /**
     * The newest deploy of a file on Nexus, of a main-line snapshot.
     *
     * @param version     the snapshot version, such as {@code 1.0.5-SNAPSHOT}
     * @param fileVersion the deploy's timestamped version, such as {@code 1.0.5-20261217.151136-30}
     * @param uri         where the file is
     * @param deployed    when it was deployed
     * @param sizeBytes   its size, or -1 when Nexus did not say
     * @param sha1        the SHA-1 Nexus keeps beside it
     */
    record Found(String version, String fileVersion, URI uri, Instant deployed, long sizeBytes, String sha1) {
    }

    /**
     * The newest main-line snapshot of an artifact that has the file asked for, with the SHA-1 Nexus keeps beside it.
     * Shared by tinkar-service's jar and Komet Web's zip ({@link KometWebDownload}).
     *
     * @param http          the client
     * @param repositoryUrl the repository
     * @param group         the group
     * @param artifact      the artifact
     * @param classifier    the classifier, empty for none
     * @param extension     the extension, such as {@code jar}
     * @return the deploy, or empty when none is deployed
     * @throws IOException          if Nexus cannot be asked, or published no checksum
     * @throws InterruptedException if interrupted
     */
    static Optional<Found> newestDeploy(HttpClient http, String repositoryUrl, String group, String artifact,
                                        String classifier, String extension) throws IOException, InterruptedException {
        String base = repositoryUrl.endsWith("/") ? repositoryUrl : repositoryUrl + "/";
        String directory = base + group.replace('.', '/') + "/" + artifact + "/";
        Optional<byte[]> metadata = get(http, URI.create(directory + "maven-metadata.xml"));
        if (metadata.isEmpty()) {
            return Optional.empty();
        }
        for (String version : snapshots(KometReleases.versions(metadata.get()))) {
            Optional<byte[]> versionMetadata = get(http, URI.create(directory + version + "/maven-metadata.xml"));
            if (versionMetadata.isEmpty()) {
                continue;
            }
            Optional<SnapshotMetadata.Deploy> deploy = SnapshotMetadata.newest(
                    new ByteArrayInputStream(versionMetadata.get()), classifier, extension);
            if (deploy.isEmpty()) {
                continue;
            }
            URI file = URI.create(directory + version + "/" + artifact + "-" + deploy.get().value()
                    + (classifier.isEmpty() ? "" : "-" + classifier) + "." + extension);
            String checksum = get(http, URI.create(file + ".sha1"))
                    .map(bytes -> new String(bytes, java.nio.charset.StandardCharsets.US_ASCII).strip())
                    .map(text -> text.split("\\s+")[0]).filter(text -> text.matches("[0-9a-fA-F]{40}"))
                    .orElseThrow(() -> new IOException("Nexus published no checksum for " + file
                            + "; the dashboard runs nothing it cannot check"));
            HttpResponse<Void> head = http.send(HttpRequest.newBuilder(file).timeout(TIMEOUT)
                    .method("HEAD", HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.discarding());
            return Optional.of(new Found(version, deploy.get().value(), file, deploy.get().updated(),
                    head.statusCode() == 200 ? head.headers().firstValueAsLong("Content-Length").orElse(-1) : -1, checksum));
        }
        return Optional.empty();
    }

    /**
     * The main-line snapshot versions among those listed, newest first.
     *
     * @param versions the versions a {@code maven-metadata.xml} lists
     * @return the main-line snapshots
     */
    static List<String> snapshots(List<String> versions) {
        List<String> snapshots = new ArrayList<>(versions.stream().filter(version -> MAIN_SNAPSHOT.matcher(version).matches()).toList());
        snapshots.sort(Comparator.comparing((String version) -> version.substring(0, version.length() - "-SNAPSHOT".length()),
                KometInstallations::compareVersions).reversed());
        return snapshots;
    }

    /**
     * Whether a deploy is already placed in the folder.
     *
     * @param folder the folder
     * @param offer  the version
     * @return {@code true} when its jar is there
     */
    public static boolean placed(Path folder, Offer offer) {
        return Files.isRegularFile(folder.resolve(offer.fileName()));
    }

    /**
     * Downloads a version, checks it against its SHA-1, and places it in the folder; then removes the builds placed
     * there before, except any still in use.
     *
     * @param http            the client
     * @param offer           the version
     * @param folder          the folder
     * @param localRepository the local Maven repository, which keeps the download
     * @param listener        told how the download goes
     * @param cancelWith      given the way to cancel it
     * @param inUse           whether a jar is in use, so not to be removed
     * @return the build placed
     * @throws Exception if it cannot be downloaded, does not match its checksum, or is not a tinkar-service build
     */
    public static TinkarService.Build download(HttpClient http, Offer offer, Path folder, Path localRepository,
                                               DownloadListener<Path> listener, Consumer<Runnable> cancelWith,
                                               Predicate<Path> inUse) throws Exception {
        Path cached = localRepository.resolve(GROUP.replace('.', '/')).resolve(ARTIFACT).resolve(offer.version())
                .resolve(offer.fileName());
        Path target = folder.resolve(offer.fileName());
        Files.createDirectories(folder);
        Path staging = folder.resolve("." + offer.fileName() + ".download");
        try {
            MavenDataStoreDownloadTask task = MavenDataStoreDownloadTask.placeAsFileTask(http, offer.uri(), cached, staging,
                    MavenDataStoreDownloadTask.AssetVerification.NONE);
            task.addListener(listener);
            cancelWith.accept(task::cancel);
            task.call();
            String actual = KometInstaller.digest(cached, "SHA-1");
            if (!actual.equalsIgnoreCase(offer.sha1())) {
                Files.deleteIfExists(cached);
                throw new IOException("The download of tinkar-service " + offer.fileVersion() + " does not match its published"
                        + " SHA-1 (" + offer.sha1() + "); got " + actual + ". It was removed; try again.");
            }
            TinkarService.Build build = TinkarService.build(staging).orElseThrow(() -> new IOException(
                    offer.uri() + " is not a tinkar-service build: its manifest does not start " + TinkarService.START_CLASS));
            Files.move(staging, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            UsageJournal.record(localRepository, UsageJournal.DASHBOARD, LocalDate.now(), List.of(cached));
            removeOlder(folder, target, inUse);
            return new TinkarService.Build(target, build.version(), build.jdk(), TinkarService.written(target));
        } finally {
            Files.deleteIfExists(staging);
        }
    }

    /** Removes the builds placed before the one kept, leaving any in use; the local repository keeps its copies. */
    static void removeOlder(Path folder, Path kept, Predicate<Path> inUse) {
        try (Stream<Path> jars = Files.list(folder)) {
            jars.filter(path -> PLACED.matcher(path.getFileName().toString()).matches())
                    .filter(path -> !path.equals(kept) && !inUse.test(path))
                    .forEach(path -> {
                        try {
                            Files.deleteIfExists(path);
                        } catch (IOException e) {
                            // an older build left behind is listed, and removed at the next download
                        }
                    });
        } catch (IOException e) {
            // nothing removed; the builds stay listed
        }
    }

    private static Optional<byte[]> get(HttpClient http, URI uri) throws IOException, InterruptedException {
        HttpResponse<byte[]> response = http.send(HttpRequest.newBuilder(uri).timeout(TIMEOUT).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() == 404) {
            return Optional.empty();
        }
        if (response.statusCode() != 200) {
            throw new IOException("Nexus answered " + response.statusCode() + " for " + uri);
        }
        return Optional.of(response.body());
    }
}
