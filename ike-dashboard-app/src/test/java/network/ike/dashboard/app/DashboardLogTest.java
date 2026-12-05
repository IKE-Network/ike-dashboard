package network.ike.dashboard.app;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The dashboard's own log (KEC, 2026-12-04: "we should have a dashboard log analogous to the komet log";
 * IKE-Network/ike-issues#1438): the day's file in the dashboard's log folder, with what the window and the
 * commands did and what went wrong, kept for 30 days as Komet keeps its logs.
 */
class DashboardLogTest {

    private static final ZoneId UTC = ZoneId.of("UTC");
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-04T17:27:25.046Z"), UTC);
    private static final long PID = ProcessHandle.current().pid();

    @TempDir
    Path folder;

    @AfterEach
    void stop() {
        DashboardLog.stop();
    }

    @Test
    void eachLineHasTheTimeTheLevelTheProgramItsProcessAndWhatWasDone() throws IOException {
        DashboardLog.start(folder, DashboardLog.WINDOW, CLOCK);

        DashboardLog.info("Opening pizza-kb in Komet 26.1203.1802 with 8 GB heap");
        DashboardLog.warn("Copy pizza-kb did not start: pizza-kb is open in Komet.");
        DashboardLog.error("Could not read the knowledge bases.", new IOException("no such folder"));
        DashboardLog.info("   ");

        Path file = folder.resolve("dashboard-20261204.log");
        assertThat(DashboardLog.file()).contains(file);
        List<String> lines = Files.readAllLines(file);
        assertThat(lines.subList(0, 4)).containsExactly(
                "17:27:25,046 [INFO ] window " + PID + " - Opening pizza-kb in Komet 26.1203.1802 with 8 GB heap",
                "17:27:25,046 [WARN ] window " + PID + " - Copy pizza-kb did not start: pizza-kb is open in Komet.",
                "17:27:25,046 [ERROR] window " + PID + " - Could not read the knowledge bases.",
                "java.io.IOException: no such folder");
        assertThat(lines.get(4)).as("with where in the dashboard it went wrong").startsWith("\tat ");
        assertThat(lines).as("an empty line is not written").noneMatch(line -> line.endsWith(" - "));
    }

    @Test
    void nothingIsWrittenUntilAProgramOfTheDashboardStartsTheLog() throws IOException {
        DashboardLog.info("a line before the start");
        assertThat(DashboardLog.file()).isEmpty();

        DashboardLog.start(folder, DashboardLog.COMMAND, CLOCK);
        DashboardLog.stop();
        DashboardLog.info("a line after the stop");

        try (java.util.stream.Stream<Path> files = Files.list(folder)) {
            assertThat(files).isEmpty();
        }
    }

    @Test
    void theWindowAndTheCommandsWriteToTheSameFileOfTheDay() throws IOException {
        DashboardLog.start(folder, DashboardLog.WINDOW, CLOCK);
        DashboardLog.info("The window opened.");
        DashboardLog.start(folder, DashboardLog.COMMAND, CLOCK);
        DashboardLog.info("Command: running");
        DashboardLog.start(folder, DashboardLog.COMMAND, Clock.fixed(Instant.parse("2026-12-05T00:00:01Z"), UTC));
        DashboardLog.info("Command: running");

        assertThat(Files.readAllLines(folder.resolve("dashboard-20261204.log"))).containsExactly(
                "17:27:25,046 [INFO ] window " + PID + " - The window opened.",
                "17:27:25,046 [INFO ] command " + PID + " - Command: running");
        assertThat(Files.readAllLines(folder.resolve("dashboard-20261205.log"))).as("the next day has a file of its own")
                .containsExactly("00:00:01,000 [INFO ] command " + PID + " - Command: running");
    }

    @Test
    void aFileIsRemovedThirtyDaysAfterItsDayAndNothingElseInTheFolderIsTouched() throws IOException {
        for (String name : List.of("dashboard-20261103.log", "dashboard-20261104.log", "dashboard-20261203.log",
                "dashboard-notes.log", "dashboard-2026110.log", "komet-pizza-kb-20261001-101010.log", "self-update.log")) {
            Files.writeString(folder.resolve(name), "kept or not");
        }

        DashboardLog.start(folder, DashboardLog.WINDOW, CLOCK);

        try (java.util.stream.Stream<Path> files = Files.list(folder)) {
            assertThat(files.map(file -> file.getFileName().toString())).as("31 days is removed, 30 days is kept")
                    .containsExactlyInAnyOrder("dashboard-20261104.log", "dashboard-20261203.log", "dashboard-notes.log",
                            "dashboard-2026110.log", "komet-pizza-kb-20261001-101010.log", "self-update.log");
        }
        assertThat(DashboardLog.KEPT_DAYS).isEqualTo(30);
        assertThat(DashboardLog.file(folder, LocalDate.of(2026, 12, 4))).isEqualTo(folder.resolve("dashboard-20261204.log"));
    }

    @Test
    void whatALibraryReportsAsAWarningOrWorseIsWrittenToo() throws IOException {
        Logger root = Logger.getLogger("");
        Handler[] others = root.getHandlers();
        Level[] levels = new Level[others.length];
        for (int index = 0; index < others.length; index++) {
            levels[index] = others[index].getLevel();
            others[index].setLevel(Level.OFF);           // the console is not this test's to write on
        }
        try {
            DashboardLog.start(folder, DashboardLog.WINDOW, CLOCK);
            Logger library = Logger.getLogger("network.ike.dashboard.download.Example");
            library.info("a line of progress");
            library.warning("The download was slow.");
            library.log(Level.SEVERE, "The download failed.", new IOException("connection reset"));
        } finally {
            for (int index = 0; index < others.length; index++) {
                others[index].setLevel(levels[index]);
            }
        }

        List<String> lines = Files.readAllLines(folder.resolve("dashboard-20261204.log"));
        assertThat(lines.subList(0, 3)).containsExactly(
                "17:27:25,046 [WARN ] window " + PID + " - network.ike.dashboard.download.Example: The download was slow.",
                "17:27:25,046 [ERROR] window " + PID + " - network.ike.dashboard.download.Example: The download failed.",
                "java.io.IOException: connection reset");
    }

    @Test
    void theReplyOfACommandIsPassedOnAndWrittenLineByLine() throws IOException {
        DashboardLog.start(folder, DashboardLog.COMMAND, CLOCK);
        ByteArrayOutputStream printed = new ByteArrayOutputStream();
        PrintStream out = DashboardLog.logging(new PrintStream(printed, true, StandardCharsets.UTF_8));

        out.printf("Copied %s to %s%n", "pizza-kb", "pizza-trial");
        out.println("Trial copy for: a trial of the upgrade.");

        assertThat(printed.toString(StandardCharsets.UTF_8).lines().toList())
                .containsExactly("Copied pizza-kb to pizza-trial", "Trial copy for: a trial of the upgrade.");
        assertThat(Files.readAllLines(folder.resolve("dashboard-20261204.log"))).containsExactly(
                "17:27:25,046 [INFO ] command " + PID + " - Copied pizza-kb to pizza-trial",
                "17:27:25,046 [INFO ] command " + PID + " - Trial copy for: a trial of the upgrade.");
    }

    @Test
    void aCommandIsWrittenWithHowItEnded() throws IOException {
        DashboardLog.start(folder, DashboardLog.COMMAND, CLOCK);
        ByteArrayOutputStream errors = new ByteArrayOutputStream();

        int status = DashboardCommandLine.run(new String[] {"copy"}, new PrintStream(errors, true, StandardCharsets.UTF_8));

        assertThat(status).isEqualTo(DashboardCommandLine.REFUSED);
        assertThat(Files.readAllLines(folder.resolve("dashboard-20261204.log"))).containsExactly(
                "17:27:25,046 [INFO ] command " + PID + " - Command: copy",
                "17:27:25,046 [WARN ] command " + PID + " - Refused: copy",
                "copy <folder> <new-name> [for=<a few words>] [by=person|assistant]");
    }
}
