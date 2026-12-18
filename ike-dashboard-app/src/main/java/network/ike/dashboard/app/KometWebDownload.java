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

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Komet Web as deployed to Nexus: the newest snapshot of {@code network.ike.komet:komet-web}, whose build attaches
 * the app it bundles as {@code komet-web-<version>-dist.zip}. It downloads into the local Maven repository, as
 * tinkar-service's jar does ({@link ServiceDownload}), and is unpacked into a folder of its own,
 * {@code komet-web-<timestamped version>}, beside the Komets installed ({@link #folder}), where {@link KometWebServer}
 * serves it. A feature branch's snapshot is never offered.
 */
public final class KometWebDownload {

    /** Komet Web's group. */
    public static final String GROUP = "network.ike.komet";

    /** Komet Web's artifact. */
    public static final String ARTIFACT = "komet-web";

    /** The classifier of the zip holding the built app. */
    static final String CLASSIFIER = "dist";

    /** The folder, beside the Komets installed, a downloaded build is unpacked in. */
    static final String FOLDER = "komet-web";

    /** A build this class unpacked: the artifact, then the deploy's timestamped version. */
    private static final Pattern PLACED = Pattern.compile(ARTIFACT + "-(.+)");

    private KometWebDownload() {
    }

    /**
     * One deploy of the zip.
     *
     * @param version     the snapshot version, such as {@code 1-SNAPSHOT}
     * @param fileVersion the deploy's timestamped version, such as {@code 1-20261217.151136-25}
     * @param uri         where the zip is
     * @param deployed    when it was deployed
     * @param sizeBytes   its size, or -1 when Nexus did not say
     * @param sha1        the SHA-1 Nexus keeps beside it
     */
    public record Offer(String version, String fileVersion, URI uri, Instant deployed, long sizeBytes, String sha1) {

        /**
         * The name the zip is kept under in the local repository.
         *
         * @return such as {@code komet-web-1-20261217.151136-25-dist.zip}
         */
        public String fileName() {
            return ARTIFACT + "-" + fileVersion + "-" + CLASSIFIER + ".zip";
        }

        /**
         * The folder the zip is unpacked into, unique to its deploy.
         *
         * @return such as {@code komet-web-1-20261217.151136-25}
         */
        public String folderName() {
            return ARTIFACT + "-" + fileVersion;
        }
    }

    /**
     * A build unpacked here.
     *
     * @param folder      the folder holding its {@code index.html}
     * @param fileVersion its deploy's timestamped version
     */
    public record Installed(Path folder, String fileVersion) {
    }

    /**
     * A newer deploy on Nexus than the one downloaded, for the notice that offers it.
     *
     * @param offer the newer deploy
     * @param yours the timestamped version of the deploy downloaded
     */
    public record Update(Offer offer, String yours) {
    }

    /**
     * Where downloaded builds are unpacked: a {@value #FOLDER} folder beside the folder Komets install in, so
     * {@code ~/Applications/IKE/komet-web}, or on Windows {@code %LOCALAPPDATA%\Programs\IKE\komet-web}.
     *
     * @param settings the dashboard's settings
     * @return the folder
     */
    public static Path folder(DashboardSettings settings) {
        Path install = settings.installLocation().toAbsolutePath();
        return (install.getParent() == null ? install : install.getParent()).resolve(FOLDER);
    }

    /**
     * The newest main-line snapshot on Nexus that has the zip.
     *
     * @param http          the client
     * @param repositoryUrl the repository, such as {@link KometReleases#PUBLIC_URL}
     * @return the deploy, or empty when none is deployed
     * @throws IOException          if Nexus cannot be asked, or published no checksum
     * @throws InterruptedException if interrupted
     */
    public static Optional<Offer> newest(HttpClient http, String repositoryUrl) throws IOException, InterruptedException {
        return ServiceDownload.newestDeploy(http, repositoryUrl, GROUP, ARTIFACT, CLASSIFIER, "zip")
                .map(found -> new Offer(found.version(), found.fileVersion(), found.uri(), found.deployed(),
                        found.sizeBytes(), found.sha1()));
    }

    /**
     * The newest build unpacked in the folder.
     *
     * @param folder the folder downloaded builds are unpacked in
     * @return the build, or empty when none is
     */
    public static Optional<Installed> installed(Path folder) {
        if (!Files.isDirectory(folder)) {
            return Optional.empty();
        }
        try (Stream<Path> children = Files.list(folder)) {
            return children.filter(path -> Files.isRegularFile(path.resolve("index.html")))
                    .map(path -> {
                        Matcher matcher = PLACED.matcher(path.getFileName().toString());
                        return matcher.matches() ? Optional.of(new Installed(path, matcher.group(1))) : Optional.<Installed>empty();
                    })
                    .flatMap(Optional::stream)
                    .max(Comparator.comparing(found -> ServiceDownload.stamp(found.fileVersion())));
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    /**
     * Whether a deploy is already unpacked in the folder.
     *
     * @param folder the folder
     * @param offer  the deploy
     * @return {@code true} when its {@code index.html} is there
     */
    public static boolean placed(Path folder, Offer offer) {
        return Files.isRegularFile(folder.resolve(offer.folderName()).resolve("index.html"));
    }

    /**
     * Whether Nexus has a newer deploy than the one downloaded. Only someone who has downloaded Komet Web is told.
     *
     * @param folder the folder downloaded builds are unpacked in
     * @param offer  the newest deploy on Nexus
     * @return the update, or empty when none is downloaded or the newest is
     */
    public static Optional<Update> update(Path folder, Offer offer) {
        if (placed(folder, offer)) {
            return Optional.empty();
        }
        return installed(folder).map(Installed::fileVersion)
                .filter(yours -> ServiceDownload.stamp(yours).compareTo(ServiceDownload.stamp(offer.fileVersion())) < 0)
                .map(yours -> new Update(offer, yours));
    }

    /**
     * Downloads a deploy, checks it against its SHA-1, and unpacks it into the folder; then removes the builds
     * unpacked there before, except any still in use.
     *
     * @param http            the client
     * @param offer           the deploy
     * @param folder          the folder
     * @param localRepository the local Maven repository, which keeps the zip
     * @param listener        told how the download goes
     * @param cancelWith      given the way to cancel it
     * @param inUse           whether an unpacked build is in use (being served), so not to be removed
     * @return the build unpacked
     * @throws Exception if it cannot be downloaded, does not match its checksum, or holds no Komet Web
     */
    public static Installed download(HttpClient http, Offer offer, Path folder, Path localRepository,
                                     DownloadListener<Path> listener, Consumer<Runnable> cancelWith,
                                     Predicate<Path> inUse) throws Exception {
        Path cached = localRepository.resolve(GROUP.replace('.', '/')).resolve(ARTIFACT).resolve(offer.version())
                .resolve(offer.fileName());
        Path target = folder.resolve(offer.folderName());
        Files.createDirectories(folder);
        Path staging = folder.resolve("." + offer.fileName() + ".download");
        Path unpacking = folder.resolve("." + offer.folderName() + ".unpacking");
        try {
            MavenDataStoreDownloadTask task = MavenDataStoreDownloadTask.placeAsFileTask(http, offer.uri(), cached, staging,
                    MavenDataStoreDownloadTask.AssetVerification.NONE);
            task.addListener(listener);
            cancelWith.accept(task::cancel);
            task.call();
            String actual = KometInstaller.digest(cached, "SHA-1");
            if (!actual.equalsIgnoreCase(offer.sha1())) {
                Files.deleteIfExists(cached);
                throw new IOException("The download of Komet Web " + offer.fileVersion() + " does not match its published"
                        + " SHA-1 (" + offer.sha1() + "); got " + actual + ". It was removed; try again.");
            }
            deleteTree(unpacking);
            unzip(staging, unpacking);
            if (!Files.isRegularFile(unpacking.resolve("index.html"))) {
                throw new IOException(offer.uri() + " is not a Komet Web build: it has no index.html at its top");
            }
            deleteTree(target);
            Files.move(unpacking, target, StandardCopyOption.ATOMIC_MOVE);
            UsageJournal.record(localRepository, UsageJournal.DASHBOARD, LocalDate.now(), List.of(cached));
            removeOlder(folder, target, inUse);
            return new Installed(target, offer.fileVersion());
        } finally {
            Files.deleteIfExists(staging);
            deleteTree(unpacking);
        }
    }

    /**
     * Unpacks a zip into a folder, refusing any entry that would land outside it.
     *
     * @param zip    the zip
     * @param folder the folder, created
     * @throws IOException if it cannot be read or written, or an entry points outside the folder
     */
    static void unzip(Path zip, Path folder) throws IOException {
        Path root = folder.toAbsolutePath().normalize();
        Files.createDirectories(root);
        try (InputStream in = Files.newInputStream(zip); ZipInputStream entries = new ZipInputStream(in)) {
            for (ZipEntry entry = entries.getNextEntry(); entry != null; entry = entries.getNextEntry()) {
                Path to = root.resolve(entry.getName()).normalize();
                if (!to.startsWith(root) || to.equals(root) && !entry.isDirectory()) {
                    throw new IOException("The zip names a file outside its folder: " + entry.getName());
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(to);
                } else {
                    Files.createDirectories(to.getParent());
                    Files.copy(entries, to, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    /** Removes the builds unpacked before the one kept, leaving any in use; the local repository keeps its zips. */
    static void removeOlder(Path folder, Path kept, Predicate<Path> inUse) {
        try (Stream<Path> children = Files.list(folder)) {
            children.filter(path -> PLACED.matcher(path.getFileName().toString()).matches() && Files.isDirectory(path))
                    .filter(path -> !path.equals(kept) && !inUse.test(path))
                    .forEach(path -> {
                        try {
                            deleteTree(path);
                        } catch (IOException e) {
                            // an older build left behind is removed at the next download
                        }
                    });
        } catch (IOException e) {
            // nothing removed
        }
    }

    private static void deleteTree(Path path) throws IOException {
        if (!Files.exists(path)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(path)) {
            for (Path each : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(each);
            }
        }
    }
}
