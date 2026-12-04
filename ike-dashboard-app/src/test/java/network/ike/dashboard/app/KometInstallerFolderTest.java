package network.ike.dashboard.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Install from a folder (KEC, 2026-12-03, decision 25 of {@code dev-ike-dashboard}; IKE-Network/ike-issues#1422):
 * a Komet that was built on this computer is copied beside the Komets installed, marked as built here, and
 * never chosen as the latest Komet.
 */
class KometInstallerFolderTest {

    /** The time JReleaser wrote into the launcher of Komet 26.1203.1802. */
    static final String GENERATED = "2026-12-03T10:02:57.128638-08:00";

    private static final KnowledgeBase STORE = new KnowledgeBase("pizza-kb", Path.of("pizza-kb"), StoreKind.ROCKS, 10,
            Optional.empty(), Map.of(), Instant.parse("2026-11-01T00:00:00Z"));

    @TempDir
    Path dir;

    @Test
    void theKometIsCopiedBesideTheOthersWithTheTimeItWasBuiltAsItsVersion() throws Exception {
        Path built = image(dir.resolve("build/kometRuntimeImage-osx-aarch64"), GENERATED);
        Path install = dir.resolve("install");
        List<String> said = new ArrayList<>();

        KometInstallation installed = KometInstaller.installFolder(built, Optional.empty(), install, said::add);

        assertThat(installed.version()).as("10:02 in California is 18:02 UTC").isEqualTo("26.1203.1802");
        assertThat(installed.bundle()).isEqualTo(install.resolve("komet-26.1203.1802"));
        assertThat(installed.builtHere()).isTrue();
        assertThat(installed.label()).isEqualTo("Komet 26.1203.1802, built on this computer");
        assertThat(installed.executable()).exists();
        assertThat(installed.bundle().resolve("lib/modules")).as("everything in the folder is copied").hasContent("the runtime");
        Properties written = properties(installed.bundle());
        assertThat(written.getProperty("version")).isEqualTo("26.1203.1802");
        assertThat(written.getProperty(KometInstaller.BUILT_HERE)).isEqualTo("true");
        assertThat(written.getProperty("source")).isEqualTo(built.toUri().toString());
        assertThat(written.getProperty("builtAt")).isEqualTo("2026-12-03T18:02:57.128638Z");
        assertThat(built.resolve(KometInstaller.PROPERTIES)).as("the folder it came from is left as it was").doesNotExist();
        assertThat(said).singleElement().asString().startsWith("Copying Komet 26.1203.1802 from ");
        try (var left = Files.list(install)) {
            assertThat(left.map(path -> path.getFileName().toString())).as("nothing half made is left")
                    .containsExactly("komet-26.1203.1802");
        }
        assertThat(KometInstallations.find(List.of(install))).containsExactly(installed);
    }

    @Test
    void aKometAlreadyInstalledIsNeverWrittenOver() throws Exception {
        Path built = image(dir.resolve("image"), GENERATED);
        Path install = dir.resolve("install");
        KometInstaller.installFolder(built, Optional.empty(), install, words -> { });
        Files.writeString(install.resolve("komet-26.1203.1802/lib/modules"), "the installed one");

        assertThatThrownBy(() -> KometInstaller.installFolder(built, Optional.empty(), install, words -> { }))
                .isInstanceOf(IOException.class).hasMessageContaining("komet-26.1203.1802 is already installed");
        assertThat(install.resolve("komet-26.1203.1802/lib/modules")).hasContent("the installed one");
    }

    @Test
    void aVersionGivenIsUsedAndOneThatIsNoVersionIsRefused() throws Exception {
        Path built = image(dir.resolve("image"), GENERATED);
        Path install = dir.resolve("install");

        assertThat(KometInstaller.installFolder(built, Optional.of(" 26.1204.900 "), install, words -> { }).version())
                .isEqualTo("26.1204.900");
        assertThatThrownBy(() -> KometInstaller.installFolder(built, Optional.of("today's"), install, words -> { }))
                .isInstanceOf(IOException.class).hasMessageContaining("today's is not a Komet version");
    }

    @Test
    void aLauncherThatDoesNotSayWhenItWasBuiltNeedsAVersion() throws Exception {
        Path built = image(dir.resolve("image"), null);

        assertThat(KometInstaller.builtAt(built)).isEmpty();
        assertThatThrownBy(() -> KometInstaller.installFolder(built, Optional.empty(), dir.resolve("install"), words -> { }))
                .isInstanceOf(IOException.class).hasMessageContaining("does not say when it was built. Give its version");
        assertThat(KometInstaller.installFolder(built, Optional.of("26.1204.900"), dir.resolve("install"), words -> { })
                .builtHere()).isTrue();
    }

    @Test
    void aKometThatIsInstalledElsewhereKeepsItsOwnVersion() throws Exception {
        Path other = image(dir.resolve("other/komet-26.1120.2027"), GENERATED);
        Files.writeString(other.resolve(KometInstaller.PROPERTIES), "version=26.1120.2027\nsource=https\\://nexus.example/komet-app.zip\n");

        KometInstallation installed = KometInstaller.installFolder(other, Optional.empty(), dir.resolve("install"), words -> { });

        assertThat(installed.version()).isEqualTo("26.1120.2027");
        assertThat(installed.builtHere()).as("installed from a folder, whatever the folder's own file said").isTrue();
        assertThat(properties(installed.bundle()).getProperty("source")).isEqualTo(other.toUri().toString());
    }

    @Test
    void theFolderOfAWorkingSetGivesTheKometItsBuildLeft() throws Exception {
        Path workingSet = dir.resolve("ike-komet-wsr");
        Path images = workingSet.resolve(KometInstaller.BUILD_IMAGES);
        Path built = image(images.resolve("work-osx-aarch_64/kometRuntimeImage-osx-aarch64"), GENERATED);
        // What JReleaser assembles the image from, as a real build leaves it: the launcher, and no runtime.
        Path inputs = image(images.resolve("inputs"), GENERATED);
        Files.delete(inputs.resolve("bin").resolve(OperatingSystem.current() == OperatingSystem.WINDOWS ? "java.exe" : "java"));
        Files.createDirectories(workingSet.resolve("komet/target"));

        assertThat(KometInstaller.imageIn(workingSet)).isEqualTo(built);
        assertThat(KometInstaller.imageIn(workingSet.resolve("komet-desktop/target"))).isEqualTo(built);
        assertThat(KometInstaller.imageIn(built)).isEqualTo(built);
        assertThat(KometInstaller.runs(inputs)).isFalse();
        assertThatThrownBy(() -> KometInstaller.imageIn(inputs)).isInstanceOf(IOException.class)
                .hasMessageContaining("has Komet's launcher and no Java runtime");
    }

    @Test
    void aFolderWithNoKometOrWithSeveralIsRefusedWithWhatToDo() throws Exception {
        Path empty = Files.createDirectories(dir.resolve("empty"));
        Path two = dir.resolve("two");
        image(two.resolve("a"), GENERATED);
        image(two.resolve("b"), GENERATED);

        assertThatThrownBy(() -> KometInstaller.imageIn(empty)).isInstanceOf(IOException.class)
                .hasMessageContaining("contains no Komet").hasMessageContaining("Build Komet first");
        assertThatThrownBy(() -> KometInstaller.imageIn(two)).isInstanceOf(IOException.class)
                .hasMessageContaining("contains 2 Komets. Name the folder of one");
        assertThatThrownBy(() -> KometInstaller.imageIn(dir.resolve("missing"))).isInstanceOf(IOException.class)
                .hasMessageContaining("is not a folder");
    }

    @Test
    void aVersionIsTheTimeInUtcWithoutLeadingZeros() {
        assertThat(KometInstaller.versionAt(Instant.parse("2026-12-03T18:02:57Z"))).isEqualTo("26.1203.1802");
        assertThat(KometInstaller.versionAt(Instant.parse("2026-11-25T02:28:00Z"))).isEqualTo("26.1125.228");
        assertThat(KometInstaller.versionAt(Instant.parse("2026-01-05T00:07:00Z"))).isEqualTo("26.105.7");
    }

    @Test
    void aKometBuiltHereIsNeverTheLatestAndOpensAStoreOnlyWhenTheStoreIsSetToIt() {
        KometInstallation builtHere = new KometInstallation("Komet 26.1203.1802", "26.1203.1802", Path.of("built"),
                Path.of("built/bin/launchKomet"), true);
        KometInstallation released = new KometInstallation("Komet 26.1125.228", "26.1125.228", Path.of("released"),
                Path.of("released/bin/launchKomet"));
        List<KometInstallation> komets = List.of(builtHere, released);

        assertThat(LauncherChoice.choose(komets, STORE)).as("the newest version is the one built here").contains(released);
        assertThat(LauncherChoice.choose(komets, STORE, Optional.empty())).contains(released);
        assertThat(LauncherChoice.choose(komets, STORE, Optional.of("26.1203.1802"))).as("set to it").contains(builtHere);
        assertThat(LauncherChoice.chooseForLoad(komets, STORE)).as("an upgrade is checked by a Komet from a release")
                .contains(released);
        assertThat(LauncherChoice.choose(List.of(builtHere), STORE)).as("alone, it is still not the latest").isEmpty();
        assertThat(KometInstallations.newestReleased(komets)).contains(released);
        assertThat(KometInstallations.released(komets)).containsExactly(released);
        assertThat(released.label()).isEqualTo("Komet 26.1125.228");
    }

    @Test
    void aKometCopiedInByHandIsReadAsBuiltHereFromItsSource() throws Exception {
        Path byHand = image(dir.resolve("install/komet-26.1112.1434"), GENERATED);
        Files.writeString(byHand.resolve(KometInstaller.PROPERTIES),
                "version=26.1112.1434\nsource=file\\:/Users/someone/ike-dev/ike-komet-wsr (built in a scratch replica)\n");
        Path released = image(dir.resolve("install/komet-26.1120.2027"), GENERATED);
        Files.writeString(released.resolve(KometInstaller.PROPERTIES),
                "version=26.1120.2027\nsource=https\\://nexus.example/komet-app-26.1120.2027.zip\n");

        List<KometInstallation> found = KometInstallations.find(List.of(dir.resolve("install")));

        assertThat(found).extracting(KometInstallation::version, KometInstallation::builtHere)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("26.1120.2027", false),
                        org.assertj.core.groups.Tuple.tuple("26.1112.1434", true));
    }

    /**
     * A folder that is a Komet image as the dashboard reads one: its launcher, with the line JReleaser
     * writes when a time is given and the variables a Komet takes its heap through, and its Java runtime.
     *
     * @param folder    the image's folder, made here
     * @param generated the time in the launcher's line, or {@code null} for a launcher without the line
     * @return the folder
     * @throws IOException if it cannot be written
     */
    static Path image(Path folder, String generated) throws IOException {
        Path bin = Files.createDirectories(folder.resolve("bin"));
        String line = generated == null ? "" : "Generated with JReleaser 1.22.0 at " + generated;
        // The launcher names the variables a Komet takes its heap through, as one built since 2026-10-25 does.
        if (OperatingSystem.current() == OperatingSystem.WINDOWS) {
            Files.writeString(bin.resolve("launchKomet.bat"), "@rem " + line + "\r\n@echo off\r\n@rem %KOMET_JAVA_OPTS%\r\n");
        } else {
            Path launcher = Files.writeString(bin.resolve("launchKomet"), "#!/usr/bin/env sh\n# " + line
                    + "\n# -Xmx${KOMET_MAX_HEAP:-42g} $KOMET_JAVA_OPTS\n");
            assertThat(launcher.toFile().setExecutable(true)).isTrue();
        }
        Files.writeString(bin.resolve(OperatingSystem.current() == OperatingSystem.WINDOWS ? "java.exe" : "java"), "the runtime's java");
        Files.createDirectories(folder.resolve("lib"));
        Files.writeString(folder.resolve("lib/modules"), "the runtime");
        return folder;
    }

    private static Properties properties(Path image) throws IOException {
        Properties properties = new Properties();
        try (InputStream in = Files.newInputStream(image.resolve(KometInstaller.PROPERTIES))) {
            properties.load(in);
        }
        return properties;
    }
}
