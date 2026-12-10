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

import network.ike.dashboard.download.ArtifactCoordinates;
import network.ike.dashboard.download.DownloadListener;
import network.ike.dashboard.download.MavenDataStoreDownloadTask;
import network.ike.dashboard.journal.UsageJournal;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Installs a Komet build beside the ones already installed, never over one, so any version stays
 * available to open what it reads. A jlink image from Nexus is unpacked into
 * {@code <install location>/komet-<version>} and run by its own launcher; an installer package from
 * GitHub has its application taken out, signature checked, and placed in the install location, with
 * no installer and no administrator password. On macOS unpacking uses the macOS tools, which keep the
 * launcher's execute bit and the image's symbolic links; on Windows, which has neither, Java unpacks
 * it. A package from GitHub is a macOS {@code .pkg}, so only macOS installs from GitHub.
 */
public final class KometInstaller {

    /** The file an installed image keeps its provenance in; its presence marks a Komet image. */
    public static final String PROPERTIES = "komet-app.properties";

    /**
     * The key of {@value #PROPERTIES} that marks a Komet built on this computer and installed from its
     * folder ({@link #installFolder}); {@code true} there.
     */
    public static final String BUILT_HERE = "builtHere";

    /** Where a working set's build leaves Komet's image, below the working set's folder. */
    static final String BUILD_IMAGES = "komet-desktop/target/jreleaser-jlink/assemble/komet-standard/jlink";

    /** The line JReleaser writes at the head of {@code launchKomet}, which ends with the time of the build. */
    private static final java.util.regex.Pattern GENERATED = java.util.regex.Pattern.compile(
            "Generated with JReleaser \\S+ at (\\S+)");

    /** A Komet version: numbers with full stops between, such as {@code 26.1203.1802}. */
    private static final java.util.regex.Pattern VERSION = java.util.regex.Pattern.compile("\\d+(\\.\\d+)+");

    private static final Duration TIMEOUT = Duration.ofMinutes(30);

    private KometInstaller() {
    }

    /**
     * Installs a Komet build.
     *
     * @param http            the client
     * @param release         the build
     * @param installLocation where Komets are installed
     * @param localRepository the local Maven repository, which keeps a Nexus download
     * @param progress        told what is happening, in words
     * @return the installed Komet
     * @throws Exception if it cannot be downloaded, checked or unpacked
     */
    public static KometInstallation install(HttpClient http, KometRelease release, Path installLocation,
                                            Path localRepository, Consumer<String> progress) throws Exception {
        return install(http, release, installLocation, localRepository, progress,
                new Progress(progress, "Downloading Komet " + release.version()), cancel -> { });
    }

    /**
     * Installs a Komet build, showing its progress on a transfer the person can cancel while it downloads.
     *
     * @param http            the client
     * @param release         the build
     * @param installLocation where Komets are installed
     * @param localRepository the local Maven repository, which keeps a Nexus download
     * @param transfer        shows the progress, and cancels the download when asked
     * @return the installed Komet
     * @throws Exception if it cannot be downloaded, checked or unpacked, or was cancelled
     */
    public static KometInstallation install(HttpClient http, KometRelease release, Path installLocation,
                                            Path localRepository, Transfer transfer) throws Exception {
        return install(http, release, installLocation, localRepository, transfer::phase, transfer, transfer::cancelWith);
    }

    private static KometInstallation install(HttpClient http, KometRelease release, Path installLocation,
                                             Path localRepository, Consumer<String> progress,
                                             DownloadListener<Path> listener, Consumer<Runnable> cancelWith)
            throws Exception {
        Files.createDirectories(installLocation);
        return switch (release.source()) {
            case NEXUS -> installImage(http, release, installLocation, localRepository, progress, listener, cancelWith);
            case GITHUB -> installPackage(release, installLocation, progress);
        };
    }

    private static KometInstallation installImage(HttpClient http, KometRelease release, Path installLocation,
                                                  Path localRepository, Consumer<String> progress,
                                                  DownloadListener<Path> listener, Consumer<Runnable> cancelWith)
            throws Exception {
        Path target = installLocation.resolve(imageFolder(release.version()));
        refuseExisting(target);
        if (target.toAbsolutePath().toString().chars().anyMatch(Character::isWhitespace)) {
            // JReleaser's launchKomet puts $APP_HOME/conf/log4j2.xml in its Java options unquoted, so a
            // space anywhere in the path splits it and Java takes the rest for the main class.
            throw new IOException("Komet's launcher cannot run from a path with a space in it: " + target
                    + ". Choose an install location without one.");
        }
        Coordinate coordinate = release.coordinate().orElseThrow();
        ArtifactCoordinates artifact = new ArtifactCoordinates(coordinate.groupId(), coordinate.artifactId());
        Path cached = MavenDataStoreDownloadTask.localRepositoryPath(localRepository, artifact, coordinate.version(),
                coordinate.version(), release.classifier());
        Path staging = Files.createTempDirectory(installLocation, ".komet-" + release.version() + "-");
        try {
            Path zip = staging.resolve("komet-app.zip");
            MavenDataStoreDownloadTask task = MavenDataStoreDownloadTask.placeAsFileTask(http, release.uri(), cached, zip,
                    MavenDataStoreDownloadTask.AssetVerification.NONE);
            task.addListener(listener);
            cancelWith.accept(task::cancel);
            task.call();
            verify(cached, release);
            progress.accept("Unpacking Komet " + release.version() + " …");
            Path unpacked = Files.createDirectories(staging.resolve("unpacked"));
            unpack(zip, unpacked);
            Path image = only(unpacked, path -> KometInstallations.imageLauncher(path).isPresent(),
                    "no Komet image with bin/launchKomet");
            Properties properties = new Properties();
            properties.setProperty("version", release.version());
            properties.setProperty("coordinate", coordinate + ":zip:" + release.classifier());
            properties.setProperty("source", release.uri().toString());
            release.checksum().ifPresent(checksum -> properties.setProperty("checksum", checksum));
            properties.setProperty("installedAt", Instant.now().toString());
            try (OutputStream out = Files.newOutputStream(image.resolve(PROPERTIES))) {
                properties.store(out, "Installed by the IKE Dashboard");
            }
            Files.move(image, target);
            UsageJournal.record(localRepository, UsageJournal.DASHBOARD, LocalDate.now(), List.of(cached));
        } finally {
            deleteTree(staging);
        }
        return KometInstallations.read(target)
                .orElseThrow(() -> new IOException("Installed " + target + " but cannot read it back"));
    }

    private static KometInstallation installPackage(KometRelease release, Path installLocation,
                                                    Consumer<String> progress) throws Exception {
        if (OperatingSystem.current() != OperatingSystem.MAC) {
            throw new IOException("Komet " + release.version() + " from GitHub is a macOS package; on this machine"
                    + " Komet installs from Nexus");
        }
        Path staging = Files.createTempDirectory(installLocation, ".komet-" + release.version() + "-");
        try {
            Path pkg = staging.resolve("komet.pkg");
            progress.accept("Downloading Komet " + release.version() + " from GitHub"
                    + (release.sizeBytes() > 0 ? " (" + DashboardCommand.size(release.sizeBytes()) + ")" : "") + " …");
            // GitHub serves release assets through a redirect to its storage host.
            HttpClient redirecting = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build();
            HttpResponse<Path> response = redirecting.send(HttpRequest.newBuilder(release.uri()).timeout(TIMEOUT).GET().build(),
                    HttpResponse.BodyHandlers.ofFile(pkg));
            if (response.statusCode() != 200) {
                throw new IOException("GitHub answered " + response.statusCode() + " for " + release.uri());
            }
            verify(pkg, release);
            progress.accept("Unpacking Komet " + release.version() + " …");
            Path expanded = staging.resolve("expanded");
            run(List.of("pkgutil", "--expand-full", pkg.toString(), expanded.toString()));
            Path app;
            try (Stream<Path> found = Files.find(expanded, 3, (path, attributes) -> attributes.isDirectory()
                    && path.getFileName().toString().endsWith(".app"))) {
                app = found.findFirst().orElseThrow(() -> new IOException("The package contains no application"));
            }
            run(List.of("codesign", "--verify", "--deep", "--strict", app.toString()));
            Path target = installLocation.resolve(app.getFileName().toString());
            refuseExisting(target);
            Files.move(app, target);
            return KometInstallations.read(target)
                    .orElseThrow(() -> new IOException("Installed " + target + " but it is not a Komet"));
        } finally {
            deleteTree(staging);
        }
    }

    /**
     * Installs a Komet that was built on this computer, from its folder (KEC, 2026-12-03, decision 25 of
     * the {@code dev-ike-dashboard} topic): the folder is copied into {@code <install location>/komet-<version>},
     * beside the Komets installed and never over one, and marked {@value #BUILT_HERE}, so it is listed as
     * built on this computer and is never chosen as the latest Komet. The folder itself is left as it is, so
     * a later build that writes over it does not change the installed copy. On macOS the files are cloned,
     * as a store's are ({@link StoreCopy}).
     *
     * @param folder          a Komet image, with {@code bin/launchKomet}; or a working set's folder, or a
     *                        folder of its build, with one such image below it ({@link #imageIn})
     * @param version         the version to install it as, or empty for the image's own: the one its
     *                        {@value #PROPERTIES} gives, else the time it was built ({@link #builtAt})
     * @param installLocation where Komets are installed
     * @param progress        told what is happening, in words
     * @return the installed Komet
     * @throws IOException          if the folder contains no Komet, no version can be read and none was
     *                              given, that version is installed already, or the copy fails
     * @throws InterruptedException if the wait for the copy is interrupted
     */
    public static KometInstallation installFolder(Path folder, Optional<String> version, Path installLocation,
                                                  Consumer<String> progress) throws IOException, InterruptedException {
        Path image = imageIn(folder);
        Properties own = new Properties();
        if (Files.isRegularFile(image.resolve(PROPERTIES))) {
            try (InputStream in = Files.newInputStream(image.resolve(PROPERTIES))) {
                own.load(in);
            }
        }
        Optional<Instant> built = builtAt(image);
        String installed = version.map(String::strip).or(() -> Optional.ofNullable(own.getProperty("version")))
                .or(() -> built.map(KometInstaller::versionAt))
                .orElseThrow(() -> new IOException(image + " does not say when it was built. Give its version, such as "
                        + versionAt(Instant.now()) + ", which is the date and time now."));
        if (!VERSION.matcher(installed).matches()) {
            throw new IOException(installed + " is not a Komet version. A version is numbers with full stops between,"
                    + " such as " + versionAt(Instant.now()) + ".");
        }
        Files.createDirectories(installLocation);
        Path target = installLocation.resolve(imageFolder(installed));
        refuseExisting(target);
        if (target.toAbsolutePath().toString().chars().anyMatch(Character::isWhitespace)) {
            throw new IOException("Komet's launcher cannot run from a path with a space in it: " + target
                    + ". Choose an install location without one.");
        }
        Path staging = Files.createTempDirectory(installLocation, ".komet-" + installed + "-");
        try {
            progress.accept("Copying Komet " + installed + " from " + image + " …");
            Path copy = staging.resolve("image");
            if (!(OperatingSystem.current() == OperatingSystem.MAC && StoreCopy.clone(image, copy))) {
                deleteTree(copy);
                StoreCopy.copyTree(image, copy);
            }
            Properties properties = new Properties();
            properties.setProperty("version", installed);
            properties.setProperty(BUILT_HERE, "true");
            properties.setProperty("source", image.toUri().toString());
            built.ifPresent(at -> properties.setProperty("builtAt", at.toString()));
            properties.setProperty("installedAt", Instant.now().toString());
            try (OutputStream out = Files.newOutputStream(copy.resolve(PROPERTIES))) {
                properties.store(out, "Installed by the IKE Dashboard from a folder");
            }
            Files.move(copy, target);
        } finally {
            deleteTree(staging);
        }
        return KometInstallations.read(target)
                .orElseThrow(() -> new IOException("Installed " + target + " but cannot read it back"));
    }

    /**
     * The Komet image in a folder a person names: the folder itself when it has Komet's launcher; else
     * the one image a build left below it, for a working set's folder ({@value #BUILD_IMAGES}), or any
     * folder on that path, such as {@code komet-desktop} or its {@code target}; else the one image that
     * is in the folder, or in a folder inside it.
     *
     * @param folder the folder
     * @return the image's folder
     * @throws IOException if the folder contains no Komet image, or more than one
     */
    static Path imageIn(Path folder) throws IOException {
        Path named = folder.toAbsolutePath().normalize();
        if (!Files.isDirectory(named)) {
            throw new IOException(named + " is not a folder");
        }
        if (runs(named)) {
            return named;
        }
        if (KometInstallations.imageLauncher(named).isPresent()) {
            throw new IOException(named + " has Komet's launcher and no Java runtime, so it is not a Komet that runs."
                    + " Name the folder of the Komet itself, which has bin/java beside bin/launchKomet.");
        }
        // A build leaves its images two folders below one fixed path of the working set. The folder named
        // may be the working set, or any folder on that path, so the rest of the path is tried from each.
        Path relative = Path.of(BUILD_IMAGES);
        Path start = named;
        for (int from = 0; from < relative.getNameCount(); from++) {
            Path rest = named.resolve(relative.subpath(from, relative.getNameCount()).toString());
            if (Files.isDirectory(rest)) {
                start = rest;
                break;
            }
        }
        List<Path> images;
        try (Stream<Path> found = Files.find(start, 2, (path, attributes) -> attributes.isDirectory() && runs(path))) {
            images = found.sorted().toList();
        }
        if (images.isEmpty()) {
            throw new IOException(named + " contains no Komet: a Komet's folder has bin/launchKomet and bin/java in it."
                    + " Build Komet first, or name the folder of the Komet itself.");
        }
        if (images.size() > 1) {
            throw new IOException(named + " contains " + images.size() + " Komets. Name the folder of one: "
                    + images.stream().map(Path::toString).collect(java.util.stream.Collectors.joining(", ")));
        }
        return images.getFirst();
    }

    /**
     * Whether a folder is a Komet that runs: Komet's launcher, and the Java runtime the launcher starts.
     * A build also leaves the launcher with no runtime beside it, in the folder JReleaser assembles the
     * image from, and that folder is not a Komet.
     *
     * @param folder the folder
     * @return {@code true} when it has {@code bin/launchKomet} and {@code bin/java}
     */
    static boolean runs(Path folder) {
        Path bin = folder.resolve("bin");
        return KometInstallations.imageLauncher(folder).isPresent()
                && (Files.isRegularFile(bin.resolve("java")) || Files.isRegularFile(bin.resolve("java.exe")));
    }

    /**
     * When a Komet image was built, read from the head of its launcher, where JReleaser writes the time
     * it generated {@code launchKomet}. A launcher without that line gives no time.
     *
     * @param image the image's folder
     * @return the time, or empty when the launcher does not say
     */
    static Optional<Instant> builtAt(Path image) {
        Optional<Path> launcher = KometInstallations.imageLauncher(image);
        if (launcher.isEmpty()) {
            return Optional.empty();
        }
        try (Stream<String> lines = Files.lines(launcher.get())) {
            return lines.limit(10).map(GENERATED::matcher).filter(java.util.regex.Matcher::find)
                    .map(matcher -> matcher.group(1)).findFirst()
                    .map(time -> java.time.OffsetDateTime.parse(time).toInstant());
        } catch (IOException | java.io.UncheckedIOException | java.time.format.DateTimeParseException e) {
            return Optional.empty();
        }
    }

    /**
     * The version a Komet built at a time has, as a release's is made ({@code ike:jpackage-props}): the
     * year's last two digits, the month and day as one number, and the hour and minute as one number, in
     * UTC, each without leading zeros.
     *
     * @param built when it was built
     * @return such as {@code 26.1203.1802}, or {@code 26.105.7} for 2026-01-05 00:07 UTC
     */
    static String versionAt(Instant built) {
        java.time.ZonedDateTime utc = built.atZone(java.time.ZoneOffset.UTC);
        return utc.getYear() % 100 + "." + (utc.getMonthValue() * 100 + utc.getDayOfMonth()) + "."
                + (utc.getHour() * 100 + utc.getMinute());
    }

    /**
     * The folder an image of a version is installed in: no spaces, which the image's launcher cannot run
     * from.
     *
     * @param version the app version
     * @return such as {@code komet-26.1024.1356}
     */
    static String imageFolder(String version) {
        return "komet-" + version;
    }

    /**
     * Checks a download against the checksum its source published, and refuses one whose source
     * published none: the dashboard installs nothing it cannot check.
     *
     * @param file    the download
     * @param release what it should be
     * @throws IOException if its source published no checksum, or it does not match
     */
    static void verify(Path file, KometRelease release) throws IOException {
        verify(file, release, "Komet " + release.version());
    }

    /**
     * Checks a download against the checksum its source published, and refuses one whose source
     * published none: the dashboard installs nothing it cannot check.
     *
     * @param file    the download
     * @param release what it should be
     * @param what    what it is, for the refusal
     * @throws IOException if its source published no checksum, or it does not match
     */
    static void verify(Path file, KometRelease release, String what) throws IOException {
        Optional<String> expected = release.checksum();
        if (expected.isEmpty()) {
            throw new IOException(release.source().label() + " published no checksum for " + what
                    + "; the dashboard installs nothing it cannot check");
        }
        String[] parts = expected.get().split(":", 2);
        String algorithm = parts[0].equalsIgnoreCase("sha1") ? "SHA-1" : "SHA-256";
        String actual = digest(file, algorithm);
        if (!actual.equalsIgnoreCase(parts[1])) {
            throw new IOException("The download of " + what + " does not match its published "
                    + parts[0] + " (" + parts[1] + "); got " + actual);
        }
    }

    static String digest(Path file, String algorithm) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance(algorithm);
            try (InputStream in = Files.newInputStream(file)) {
                byte[] buffer = new byte[1 << 16];
                for (int read; (read = in.read(buffer)) > 0; ) {
                    digest.update(buffer, 0, read);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    private static void refuseExisting(Path target) throws IOException {
        if (Files.exists(target)) {
            throw new IOException(target.getFileName() + " is already installed in " + target.getParent());
        }
    }

    /**
     * Unpacks a zip into a folder: with {@code ditto} on macOS, which keeps execute bits, symbolic links
     * and extended attributes; with {@code unzip} on Linux, for the execute bits; in Java on Windows.
     *
     * @param zip  the zip
     * @param into the folder
     * @throws IOException          if it cannot be unpacked
     * @throws InterruptedException if interrupted
     */
    static void unpack(Path zip, Path into) throws IOException, InterruptedException {
        unpack(zip, into, OperatingSystem.current());
    }

    /**
     * Unpacks a zip into a folder the way a platform does.
     *
     * @param zip      the zip
     * @param into     the folder
     * @param platform the platform
     * @throws IOException          if it cannot be unpacked
     * @throws InterruptedException if interrupted
     */
    static void unpack(Path zip, Path into, OperatingSystem platform) throws IOException, InterruptedException {
        switch (platform) {
            case MAC -> run(List.of("ditto", "-x", "-k", zip.toString(), into.toString()));
            case LINUX -> run(List.of("unzip", "-q", zip.toString(), "-d", into.toString()));
            case WINDOWS -> unzip(zip, into);
        }
    }

    /**
     * Unpacks a zip in Java, refusing any entry that would land outside the folder.
     *
     * @param zip  the zip
     * @param into the folder
     * @throws IOException if it cannot be read or names a path outside the folder
     */
    static void unzip(Path zip, Path into) throws IOException {
        Path root = into.toAbsolutePath().normalize();
        try (ZipInputStream in = new ZipInputStream(new BufferedInputStream(Files.newInputStream(zip)))) {
            for (ZipEntry entry; (entry = in.getNextEntry()) != null; ) {
                // Some Windows tools write their own separator into the names.
                String name = entry.getName().replace('\\', '/');
                Path target = root.resolve(name).normalize();
                if (target.equals(root)) {
                    continue;
                }
                if (!target.startsWith(root)) {
                    throw new IOException(zip.getFileName() + " names a path outside the folder it is unpacked in: "
                            + entry.getName());
                }
                if (entry.isDirectory() || name.endsWith("/")) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    static Path only(Path directory, java.util.function.Predicate<Path> test, String missing) throws IOException {
        try (Stream<Path> entries = Files.list(directory)) {
            return entries.filter(test).findFirst().orElseThrow(() -> new IOException(missing));
        }
    }

    static void run(List<String> command) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes()).strip();
        if (process.waitFor() != 0) {
            throw new IOException(command.getFirst() + " failed" + (output.isEmpty() ? "" : ": " + output));
        }
    }

    static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        List<Path> paths;
        try (Stream<Path> walk = Files.walk(root)) {
            paths = new ArrayList<>(walk.toList());
        }
        for (int i = paths.size() - 1; i >= 0; i--) {
            Files.deleteIfExists(paths.get(i));
        }
    }

    /** Turns a download's progress into words. */
    record Progress(Consumer<String> progress, String title) implements DownloadListener<Path> {
        @Override
        public void updateValue(Path result) {
        }

        @Override
        public void updateMessage(String message) {
        }

        @Override
        public void updateTitle(String title) {
        }

        @Override
        public void updateProgress(double workDone, double max) {
            if (max > 0) {
                progress.accept(title + " … " + Math.round(100 * workDone / max) + "%");
            }
        }
    }
}
