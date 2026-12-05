package network.ike.dashboard.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * A stack trace of Komet's threads before the terminate signal (KEC, 2026-12-04; IKE-Network/ike-issues#1438):
 * a file of its own, beside Komet's logs, in the dashboard's log folder, or in both. Each test starts a Java
 * process of its own, whose command line names a log configuration as Komet's does, asks the JDK's own tool
 * or sends the real quit signal, and reads the files.
 */
class KometThreadsTest {

    private static final String WINDOWS = "Windows gives no command line of another process, and has no quit signal";

    @TempDir
    Path dir;

    /** The dashboard's log folder. */
    private Path logs() {
        return dir.resolve("dashboard-logs");
    }

    /** The folder the stand-in's configuration names for its logs, under a home folder of the test's own. */
    private Path kometLogs() {
        return dir.resolve("home").resolve("Solor").resolve("komet").resolve("logs");
    }

    /** The console output of a Komet that the dashboard started, named as the dashboard names it. */
    private Path console() {
        return logs().resolve("komet-pizza-hung-20261204-171400.log");
    }

    /** The options that make the stand-in's command line name its logs as Komet's does. */
    private List<String> options() throws IOException {
        Path configuration = dir.resolve("image").resolve("conf").resolve("log4j2.xml");
        Files.createDirectories(configuration.getParent());
        Files.writeString(configuration, KometLogsTest.configuration("${sys:user.home}/Solor/komet/logs"));
        return List.of("-Duser.home=" + dir.resolve("home"), KometLogs.CONFIGURATION_OPTION + configuration);
    }

    private RunningKometsTest.Stand stand(Optional<Path> console) throws Exception {
        return RunningKometsTest.Stand.start(dir, dir.resolve("pizza-hung"), options(), console);
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = WINDOWS)
    void aStackTraceIsAFileBesideKometsLogsNamedAsKometNamesThem() throws Exception {
        try (RunningKometsTest.Stand stand = stand(Optional.of(console()))) {
            assumeTrue(KometThreads.ownJcmd().isPresent(), "this JDK has no jcmd");

            KometThreads.Taken taken = KometThreads.take(stand.row(), KometThreads.Where.KOMET, logs());

            Path file = taken.besideKomet().orElseThrow();
            assertThat(file.getParent()).as("the folder that the stand-in's own configuration names").isEqualTo(kometLogs());
            assertThat(file.getFileName().toString()).as("the time, as Komet writes it, then what the file is")
                    .matches("\\d{8}T\\d{6},\\d{3}-threads\\.log");
            assertThat(Files.readString(file)).startsWith("What the threads of Komet's process " + stand.process().pid()
                    + " were doing, taken by the IKE Dashboard before the terminate signal.").contains(KometThreads.HEADING)
                    .contains("\"main\"");
            assertThat(taken.inDashboard()).isEmpty();
            assertThat(taken.said()).containsExactly("A stack trace of Komet's threads is beside Komet's logs: " + file + ".");
            assertThat(Files.readString(console())).as("the tool gives the text, and Komet's own output is left as it was")
                    .doesNotContain(KometThreads.HEADING);
            assertThat(stand.process().isAlive()).isTrue();
        }
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = WINDOWS)
    void aStackTraceIsAFileInTheDashboardsLogFolderOrInBoth() throws Exception {
        try (RunningKometsTest.Stand stand = stand(Optional.of(console()))) {
            assumeTrue(KometThreads.ownJcmd().isPresent(), "this JDK has no jcmd");

            KometThreads.Taken own = KometThreads.take(stand.row(), KometThreads.Where.DASHBOARD, logs());
            KometThreads.Taken both = KometThreads.take(stand.row(), KometThreads.Where.BOTH, logs());

            Path file = own.inDashboard().orElseThrow();
            assertThat(file.getParent()).isEqualTo(logs());
            assertThat(file.getFileName().toString()).startsWith(KometThreads.FILE_PREFIX + "pizza-hung-").endsWith(".log");
            assertThat(Files.readString(file)).contains(KometThreads.HEADING).contains("\"main\"");
            assertThat(own.besideKomet()).isEmpty();
            assertThat(own.said()).containsExactly("A stack trace of Komet's threads is in the dashboard's log folder: " + file + ".");
            assertThat(both.said()).containsExactly(
                    "A stack trace of Komet's threads is beside Komet's logs: " + both.besideKomet().orElseThrow() + ".",
                    "A stack trace of Komet's threads is in the dashboard's log folder: " + both.inDashboard().orElseThrow() + ".");
            assertThat(Files.readString(both.besideKomet().orElseThrow())).contains(KometThreads.HEADING);
        }
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = WINDOWS)
    void withNoToolTheTextIsWhatKometWritesToItsOwnOutputOnTheQuitSignal() throws Exception {
        try (RunningKometsTest.Stand stand = stand(Optional.of(console()))) {
            // Neither runtime has a jcmd, as an installed Komet's has not.
            KometThreads.Taken taken = KometThreads.take(stand.row(), KometThreads.Where.BOTH, logs(), List.of(),
                    Optional.of(kometLogs()));

            Path beside = taken.besideKomet().orElseThrow();
            Path own = taken.inDashboard().orElseThrow();
            assertThat(Files.readString(beside)).contains(KometThreads.HEADING).contains("\"main\"");
            assertThat(Files.readString(own)).contains(KometThreads.HEADING).contains("\"main\"");
            assertThat(taken.said()).containsExactly(
                    "A stack trace of Komet's threads is beside Komet's logs: " + beside + ".",
                    "A stack trace of Komet's threads is in the dashboard's log folder: " + own + ".",
                    "The text is what Komet wrote to its own output, " + console() + ", on the quit signal, because neither"
                            + " runtime has a jcmd here.");
            assertThat(Files.readString(console())).as("so Komet's own output has it too").contains(KometThreads.HEADING);
            assertThat(stand.process().isAlive()).as("the quit signal does not end a Java program").isTrue();
        }
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = WINDOWS)
    void theDashboardSaysSoWhenItCannotGetTheTextAndWritesNoFile() throws Exception {
        // No tool, and the stand-in's output goes to the test, as a Komet's goes to the terminal that started it.
        try (RunningKometsTest.Stand stand = stand(Optional.empty())) {
            KometThreads.Taken taken = KometThreads.take(stand.row(), KometThreads.Where.BOTH, logs(), List.of(),
                    Optional.of(kometLogs()));

            assertThat(taken.besideKomet()).isEmpty();
            assertThat(taken.inDashboard()).isEmpty();
            assertThat(taken.said()).containsExactly("The dashboard could not get what Komet's threads are doing, so it wrote no"
                    + " stack trace. It has no jcmd here, and Komet's runtime has none. Komet was sent the quit signal, on which"
                    + " it writes its threads to its own output, and that output goes to no log that the dashboard can read.");
            assertThat(kometLogs()).doesNotExist();
            assertThat(stand.process().isAlive()).isTrue();
        }
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = WINDOWS)
    void whenTheDashboardCannotReadWhereKometWritesItsLogsTheFileIsInItsOwnFolder() throws Exception {
        try (RunningKometsTest.Stand stand = stand(Optional.of(console()))) {
            assumeTrue(KometThreads.ownJcmd().isPresent(), "this JDK has no jcmd");

            KometThreads.Taken taken = KometThreads.take(stand.row(), KometThreads.Where.KOMET, logs(),
                    List.of(KometThreads.ownJcmd().orElseThrow()), Optional.empty());

            Path own = taken.inDashboard().orElseThrow();
            assertThat(taken.besideKomet()).isEmpty();
            assertThat(taken.said()).containsExactly(
                    "The dashboard could not read where this Komet writes its logs. The stack trace is in the dashboard's log folder.",
                    "A stack trace of Komet's threads is in the dashboard's log folder: " + own + ".");
            assertThat(Files.readString(own)).contains(KometThreads.HEADING);
        }
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = WINDOWS)
    void kometsOwnSystemPropertiesAreReadFromTheRunningKometAndNotAssumed() throws Exception {
        try (RunningKometsTest.Stand stand = stand(Optional.of(console()))) {
            assumeTrue(KometThreads.ownJcmd().isPresent(), "this JDK has no jcmd");

            java.util.Properties komet = KometThreads.properties(KometThreads.ownJcmd().orElseThrow(), stand.process().pid())
                    .orElseThrow();

            assertThat(komet.getProperty("user.home")).as("the home folder the stand-in was started with")
                    .isEqualTo(dir.resolve("home").toString());
            assertThat(komet.getProperty("java.version")).as("and what its command line does not say")
                    .isEqualTo(System.getProperty("java.version"));
            assertThat(KometThreads.properties(KometThreads.ownJcmd().orElseThrow(), 1)).as("a process that is no Java program")
                    .isEmpty();
        }
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = WINDOWS)
    void noStackTraceIsTakenWhenNoneIsAskedFor() throws Exception {
        try (RunningKometsTest.Stand stand = stand(Optional.of(console()))) {
            assertThat(KometThreads.take(stand.row(), KometThreads.Where.NONE, logs())).isEqualTo(KometThreads.Taken.NOTHING);
            assertThat(Files.readString(console())).doesNotContain(KometThreads.HEADING);
            assertThat(kometLogs()).doesNotExist();
        }
    }

    @Test
    void thePlacesAreNamedByOneWordEach() {
        assertThat(KometThreads.Where.of("komet")).isEqualTo(KometThreads.Where.KOMET);
        assertThat(KometThreads.Where.of("Dashboard")).isEqualTo(KometThreads.Where.DASHBOARD);
        assertThat(KometThreads.Where.of("both")).isEqualTo(KometThreads.Where.BOTH);
        assertThat(KometThreads.Where.of("none")).isEqualTo(KometThreads.Where.NONE);
        assertThatThrownBy(() -> KometThreads.Where.of("all")).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("threads=all is not understood. Write threads=komet, threads=dashboard, threads=both or threads=none.");
        assertThat(List.of(KometThreads.Where.values())).extracting(KometThreads.Where::shown)
                .containsExactly("None", "Beside Komet's logs", "Beside the dashboard's logs", "Beside both");
    }
}
