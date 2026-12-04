package network.ike.dashboard.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Quit for a Komet that is running (KEC, 2026-12-04; IKE-Network/ike-issues#1427): the dashboard asks the
 * Komet to quit and waits for it to end, and it sends no signal, whatever becomes of the request. Each test
 * starts a process of its own that the operating system shows as it shows a Komet.
 */
class KometQuitTest {

    private static final String WINDOWS = "Windows gives no command line of another process";

    @TempDir
    Path dir;

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = WINDOWS)
    void aKometThatQuitsWhenItIsAskedIsSaidToHaveEnded() throws Exception {
        try (RunningKometsTest.Stand stand = RunningKometsTest.Stand.start(dir, dir.resolve("pizza-trial"), 47995, "a Quit")) {
            long pid = stand.process().pid();
            List<Long> asked = new ArrayList<>();
            // The stand-in quits as an application does when it is asked: by itself.
            KometQuit.Means means = new KometQuit.Means(Optional.of(process -> {
                asked.add(process);
                stand.process().getOutputStream().close();
                return KometQuit.Asked.ASKED;
            }), Duration.ofSeconds(20));

            KometQuit.Outcome outcome = KometQuit.quit(stand.row(), "pizza-trial", means);

            assertThat(outcome).isEqualTo(new KometQuit.Outcome(KometQuit.State.ENDED, "Quit a Komet that is not installed on"
                    + " pizza-trial, process " + pid + ". It was asked to quit as its own Quit does, and it ended."));
            assertThat(asked).containsExactly(pid);
            assertThat(stand.process().isAlive()).isFalse();
        }
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = WINDOWS)
    void aKometThatStaysOpenIsSaidToBeStillRunningAndIsSentNothingMore() throws Exception {
        try (RunningKometsTest.Stand stand = RunningKometsTest.Stand.start(dir, dir.resolve("pizza-trial"), 47996, "a Quit")) {
            KometQuit.Means means = new KometQuit.Means(Optional.of(process -> KometQuit.Asked.ASKED), Duration.ofSeconds(1));

            KometQuit.Outcome outcome = KometQuit.quit(stand.row(), "pizza-trial", means);

            assertThat(outcome.state()).isEqualTo(KometQuit.State.STILL_RUNNING);
            assertThat(outcome.text()).isEqualTo("Asked a Komet that is not installed on pizza-trial, process " + stand.process().pid()
                    + " to quit. It is still running after 1 second. It may be showing a question in a window of its own, and it"
                    + " quits when that is answered. Nothing more was sent.");
            assertThat(stand.process().isAlive()).as("the dashboard never ends a Komet itself").isTrue();
        }
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = WINDOWS)
    void aKometIsNotAskedWhereTheSystemGivesNoWayOrListsNoApplication() throws Exception {
        try (RunningKometsTest.Stand stand = RunningKometsTest.Stand.start(dir, dir.resolve("pizza-trial"), 47997, "a Quit")) {
            String named = "a Komet that is not installed on pizza-trial, process " + stand.process().pid();

            assertThat(KometQuit.quit(stand.row(), "pizza-trial", new KometQuit.Means(Optional.empty(), Duration.ofSeconds(1))))
                    .isEqualTo(new KometQuit.Outcome(KometQuit.State.REFUSED, "The dashboard asks a Komet to quit through macOS."
                            + " On this system, quit " + named + " in its own window."));
            assertThat(KometQuit.quit(stand.row(), "pizza-trial",
                    new KometQuit.Means(Optional.of(process -> KometQuit.Asked.NOT_AN_APPLICATION), Duration.ofSeconds(1))))
                    .isEqualTo(new KometQuit.Outcome(KometQuit.State.REFUSED, "The system does not list " + named
                            + " as an application, so it cannot be asked to quit. Quit it in its own window."));
            assertThat(stand.process().isAlive()).isTrue();
        }
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = WINDOWS)
    void aKometThatHasQuitAlreadyIsNotAsked() throws Exception {
        RunningKomets.Row row;
        long pid;
        try (RunningKometsTest.Stand stand = RunningKometsTest.Stand.start(dir, dir.resolve("pizza-trial"), 47998, "a Quit")) {
            row = stand.row();
            pid = stand.process().pid();
        }
        List<Long> asked = new ArrayList<>();

        KometQuit.Outcome outcome = KometQuit.quit(row, "pizza-trial", new KometQuit.Means(Optional.of(process -> {
            asked.add(process);
            return KometQuit.Asked.ASKED;
        }), Duration.ofSeconds(1)));

        assertThat(outcome).isEqualTo(new KometQuit.Outcome(KometQuit.State.REFUSED,
                "Process " + pid + " is not a Komet that is running. It may have quit already."));
        assertThat(asked).isEmpty();
    }

    @Test
    @EnabledOnOs(OS.MAC)
    void macOsIsAskedAndAProcessWithNoWindowIsNotAnApplicationItCanAsk() throws Exception {
        // The stand-in has no window, so macOS lists no application for it: the real request is made and ends nothing.
        try (RunningKometsTest.Stand stand = RunningKometsTest.Stand.start(dir, dir.resolve("pizza-trial"), 47999, "a Quit")) {
            KometQuit.Means means = KometQuit.Means.current();
            assertThat(means.asker()).isPresent();
            assertThat(means.patience()).isEqualTo(KometQuit.WAIT);

            KometQuit.Outcome outcome = KometQuit.quit(stand.row(), "pizza-trial", means);

            assertThat(outcome.state()).isEqualTo(KometQuit.State.REFUSED);
            assertThat(outcome.text()).endsWith("Quit it in its own window.");
            assertThat(stand.process().isAlive()).isTrue();
        }
    }

    @Test
    void theDashboardHasAWayToAskOnMacOsOnly() {
        assertThat(KometQuit.Means.current().asker().isPresent()).isEqualTo(OperatingSystem.current() == OperatingSystem.MAC);
    }

    @Test
    void theWindowSaysWhatAQuitKeepsAndWhatItLoses() {
        assertThat(KometQuit.whatAQuitDoes()).isEqualTo("Komet is asked to quit, as its own Quit does. It saves its journals and"
                + " their windows, and it closes the knowledge base. Text that is typed into a form and not submitted is lost."
                + " If Komet is showing a question in a window of its own, it quits when that is answered.");
    }
}
