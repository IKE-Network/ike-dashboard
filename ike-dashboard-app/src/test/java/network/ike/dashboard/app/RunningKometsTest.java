package network.ike.dashboard.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The Komets that are running (KEC, 2026-12-03, addition 3 of decision 25 of {@code dev-ike-dashboard};
 * IKE-Network/ike-issues#1425): a row is read from a process and its command line alone, and what a Komet
 * was started for is found again there.
 */
class RunningKometsTest {

    private static final long GIB = HeapSizing.GIB;

    @TempDir
    Path dir;

    @Test
    void aRowIsReadFromTheCommandLineOfAKomet() {
        Path solor = dir.resolve("Solor");
        KometInstallation released = komet("26.1203.1802", false);
        KometInstallation builtHere = komet("26.1204.57", true);
        Instant started = Instant.parse("2026-12-04T15:15:02Z");
        List<String> arguments = List.of("-Xmx8g", "-Drocks.blockCache.bytes=" + GIB, "-Ddriver.port=47990",
                RunningKomets.option("trial of the Running list"), "-p", "jars", "-m",
                "dev.ikm.komet.desktop/dev.ikm.komet.desktop.KometLauncher", "--kb=" + solor.resolve("pizza-trial"));
        String java = builtHere.bundle().resolve("bin").resolve("java").toString();

        RunningKomets.Row row = RunningKomets.row(HeapSizing.running(4242, arguments, 64 * GIB), Optional.of(java), arguments,
                Optional.of(started), List.of(builtHere, released));

        assertThat(row.pid()).isEqualTo(4242);
        assertThat(row.folder()).contains(solor.resolve("pizza-trial"));
        assertThat(row.komet()).as("the installed Komet its program is in").contains(builtHere);
        assertThat(row.driverPort()).contains(47990);
        assertThat(row.purpose()).contains("trial of the Running list");
        assertThat(row.versionText()).isEqualTo("26.1204.57, built on this computer");
        assertThat(row.line(row.folderText(solor), ZoneOffset.UTC)).isEqualTo("pizza-trial  Komet 26.1204.57, built on this computer"
                + "  started 2026-12-04 15:15  8 GB heap, 1 GB cache  process 4242  driver port 47990"
                + "  for: trial of the Running list");
    }

    @Test
    void aRowShowsOnlyWhatTheCommandLineGives() {
        Path solor = dir.resolve("Solor");
        Path elsewhere = dir.resolve("elsewhere").resolve("pizza-kb");
        Path java = dir.resolve("jdk").resolve("bin").resolve("java");
        List<String> plain = List.of("-Xmx42g", "-m", "dev.ikm.komet.desktop/dev.ikm.komet.desktop.KometLauncher", "--kb=" + elsewhere);
        List<String> noFolder = List.of("-Xmx42g", "-Ddriver.port=none", "-m", "dev.ikm.komet.desktop/dev.ikm.komet.desktop.KometLauncher");

        RunningKomets.Row row = RunningKomets.row(HeapSizing.running(7, plain, 64 * GIB), Optional.of(java.toString()), plain,
                Optional.empty(), List.of(komet("26.1203.1802", false)));
        RunningKomets.Row bare = RunningKomets.row(HeapSizing.running(8, noFolder, 64 * GIB), Optional.empty(), noFolder,
                Optional.empty(), List.of());

        assertThat(row.komet()).as("its program is in no installed Komet").isEmpty();
        assertThat(row.driverPort()).isEmpty();
        assertThat(row.purpose()).isEmpty();
        assertThat(row.line(row.folderText(solor), ZoneOffset.UTC)).as("a folder outside the knowledge-base folder, by its path")
                .isEqualTo(elsewhere + "  a Komet that is not installed (" + java + ")  42 GB heap  process 7");
        assertThat(bare.driverPort()).as("a port that is no number").isEmpty();
        assertThat(bare.line(bare.folderText(solor), ZoneOffset.UTC))
                .isEqualTo("not given at its start  a Komet that is not installed  42 GB heap  process 8");
    }

    @Test
    void whatAKometIsStartedForIsOneWordOnItsCommandLineAndIsReadBackAsItWasGiven() {
        String given = "try #1425's list & \"Quit\"; 50% * $HOME";

        String option = RunningKomets.option(given);

        assertThat(option).startsWith("-Dike.started.for=").doesNotContain(" ");
        assertThat(option.substring("-Dike.started.for=".length())).as("nothing a shell reads as its own")
                .matches("[A-Za-z0-9+%._-]+");
        List<String> arguments = List.of("-Xmx8g", option, "-m", "dev.ikm.komet.desktop/x");
        assertThat(RunningKomets.row(HeapSizing.running(9, arguments, 64 * GIB), Optional.empty(), arguments, Optional.empty(),
                List.of()).purpose()).contains(given);
        assertThat(RunningKomets.with(java.util.Map.of(HeapSizing.MAX_HEAP_VARIABLE, "8g",
                HeapSizing.JAVA_OPTS_VARIABLE, "-Drocks.blockCache.bytes=1073741824"), "a trial"))
                .containsEntry(HeapSizing.MAX_HEAP_VARIABLE, "8g")
                .containsEntry(HeapSizing.JAVA_OPTS_VARIABLE, "-Drocks.blockCache.bytes=1073741824 -Dike.started.for=a+trial");
        assertThat(RunningKomets.with(java.util.Map.of(), "a trial"))
                .containsEntry(HeapSizing.JAVA_OPTS_VARIABLE, "-Dike.started.for=a+trial");
    }

    @Test
    void whatAKometIsStartedForIsAFewWords() {
        assertThat(RunningKomets.purpose("  trial of\n the   list ")).contains("trial of the list");
        assertThat(RunningKomets.purpose("   ")).isEmpty();
        assertThat(RunningKomets.purpose("x".repeat(RunningKomets.PURPOSE_LENGTH))).isPresent();
        assertThatThrownBy(() -> RunningKomets.purpose("x".repeat(RunningKomets.PURPOSE_LENGTH + 1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("for= takes a few words, 80 characters at most. These are 81.");
    }

    @Test
    void theListSaysHowManyAreRunning() {
        Path solor = dir.resolve("Solor");
        List<String> arguments = List.of("-Xmx8g", "-m", "dev.ikm.komet.desktop/x", "--kb=" + solor.resolve("pizza-kb"));
        RunningKomets.Row row = RunningKomets.row(HeapSizing.running(11, arguments, 64 * GIB), Optional.empty(), arguments,
                Optional.empty(), List.of());

        assertThat(RunningKomets.lines(List.of(), solor, ZoneOffset.UTC)).containsExactly("No Komet is running");
        assertThat(RunningKomets.lines(List.of(row), solor, ZoneOffset.UTC)).containsExactly("1 Komet is running",
                "pizza-kb  a Komet that is not installed  8 GB heap  process 11");
        assertThat(RunningKomets.lines(List.of(row, row), solor, ZoneOffset.UTC)).first().isEqualTo("2 Komets are running");
    }

    @Test
    void aCommandThatOnlyMentionsKometIsNotAKomet() {
        List<String> looking = List.of("-c", "ps -ax | grep dev.ikm.komet.desktop");
        List<String> komet = List.of("-Xmx8g", "-m", "dev.ikm.komet.desktop/dev.ikm.komet.desktop.KometLauncher");
        String java = Path.of("komet", "bin", "java").toString();
        String javaExe = Path.of("komet", "bin", "java.exe").toString();
        Path bundle = dir.resolve("Komet.app").resolve("Contents").resolve("MacOS").resolve("Komet");

        assertThat(HeapSizing.claim(1, Optional.of(Path.of("bin", "zsh").toString()), looking, List.of(), 64 * GIB)).isEmpty();
        assertThat(HeapSizing.claim(2, Optional.empty(), komet, List.of(), 64 * GIB)).as("no program given").isEmpty();
        assertThat(HeapSizing.claim(3, Optional.of(java), List.of("-jar", "other.jar"), List.of(), 64 * GIB)).isEmpty();
        assertThat(HeapSizing.claim(4, Optional.of(java), komet, List.of(), 64 * GIB)).map(HeapSizing.Running::heap).contains(8 * GIB);
        assertThat(HeapSizing.claim(5, Optional.of(javaExe), komet, List.of(), 64 * GIB)).isPresent();
        assertThat(HeapSizing.claim(6, Optional.of(bundle.toString()), List.of(), List.of(bundle), 64 * GIB))
                .as("an application bundle's launcher, whose command line shows no options")
                .map(HeapSizing.Running::heap).contains(HeapSizing.FIXED_HEAP);
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = "Windows gives no command line of another process")
    void aKometThatIsRunningIsFoundAmongTheProcessesOfThisComputer() throws Exception {
        Path store = Files.createDirectories(dir.resolve("Solor").resolve("pizza-trial"));
        Instant before = Instant.now().minusSeconds(2);

        try (Stand stand = Stand.start(dir, store, 47990, "a test of the Running list")) {
            RunningKomets.Row row = stand.row();

            assertThat(row.pid()).isEqualTo(stand.process().pid());
            assertThat(row.folder()).contains(store);
            assertThat(row.claim().heap()).isEqualTo(64L << 20);
            assertThat(row.driverPort()).contains(47990);
            assertThat(row.purpose()).contains("a test of the Running list");
            assertThat(row.started()).get().matches(started -> !started.isBefore(before.minusSeconds(60))
                    && started.isBefore(Instant.now().plusSeconds(1)), "started just now");
            assertThat(row.program()).contains(Stand.java());
            assertThat(row.komet()).as("the JDK that runs the test is no installed Komet").isEmpty();
            assertThat(HeapSizing.Machine.current(List.of()).running()).as("the memory budget counts the same process")
                    .extracting(HeapSizing.Running::pid).contains(stand.process().pid());
        }
    }

    private KometInstallation komet(String version, boolean builtHere) {
        Path bundle = dir.resolve("install").resolve("komet-" + version);
        return new KometInstallation("Komet " + version, version, bundle, bundle.resolve("bin").resolve("launchKomet"), builtHere);
    }

    /**
     * A process of this test's own that the operating system shows as it shows a Komet: the Java launcher,
     * with Komet's module named on its command line, a folder after {@code --kb=}, a driver port and what it
     * was started for. It is a real process, started and ended by the test, and it opens nothing.
     *
     * @param process the process
     */
    record Stand(Process process) implements AutoCloseable {

        /**
         * The Java launcher that runs this test.
         *
         * @return its path
         */
        static Path java() {
            return Path.of(ProcessHandle.current().info().command().orElseThrow());
        }

        /**
         * Starts the process. It waits until its input ends, which {@link #close} brings about.
         *
         * @param dir     a folder of the test's own
         * @param store   the folder its command line names
         * @param port    the driver port its command line names
         * @param purpose what its command line says it was started for
         * @return the process, once it is among the Komets that are running
         * @throws IOException          if it cannot be started
         * @throws InterruptedException if the wait for it is interrupted
         */
        static Stand start(Path dir, Path store, int port, String purpose) throws IOException, InterruptedException {
            return start(dir, store, List.of("-D" + RunningKomets.DRIVER_PORT_PROPERTY + "=" + port, RunningKomets.option(purpose)));
        }

        /**
         * Starts the process with options of the test's choosing, so one can be started with no driver port
         * and no words for what it was started for.
         *
         * @param dir     a folder of the test's own
         * @param store   the folder its command line names
         * @param options the options on its command line, before its program
         * @return the process, once it is among the Komets that are running
         * @throws IOException          if it cannot be started
         * @throws InterruptedException if the wait for it is interrupted
         */
        static Stand start(Path dir, Path store, List<String> options) throws IOException, InterruptedException {
            return start(dir, store, options, Optional.empty());
        }

        /**
         * Starts the process with its output sent to a log, as the dashboard sends a Komet's.
         *
         * @param dir     a folder of the test's own
         * @param store   the folder its command line names
         * @param options the options on its command line, before its program; {@code -Dstays=true} makes a
         *                process that the terminate signal does not end
         * @param log     the file its output goes to, or empty when the test reads its output itself
         * @return the process, once it is among the Komets that are running
         * @throws IOException          if it cannot be started
         * @throws InterruptedException if the wait for it is interrupted
         */
        static Stand start(Path dir, Path store, List<String> options, Optional<Path> log)
                throws IOException, InterruptedException {
            // The folder's name puts Komet's module on the command line, as Komet's own launcher does.
            Path source = Files.createDirectories(dir.resolve(KometInstallation.BUNDLE_IDENTIFIER)).resolve("Waits.java");
            Files.writeString(source, """
                    public class Waits {
                        public static void main(String[] args) throws Exception {
                            if (Boolean.getBoolean("stays")) {
                                // A program whose step at a shutdown never ends is not ended by the terminate signal.
                                Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                                    try {
                                        Thread.sleep(Long.MAX_VALUE);
                                    } catch (InterruptedException e) {
                                        Thread.currentThread().interrupt();
                                    }
                                }));
                            }
                            System.out.println("waiting");
                            System.in.read();
                        }
                    }
                    """);
            List<String> command = new java.util.ArrayList<>(List.of(java().toString(), "-Xmx64m"));
            command.addAll(options);
            command.addAll(List.of(source.toString(), "--kb=" + store));
            ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
            if (log.isPresent()) {
                Files.createDirectories(log.get().getParent());
                builder.redirectOutput(log.get().toFile());
            }
            Process process = builder.start();
            Stand stand = new Stand(process);
            Instant patience = Instant.now().plus(Duration.ofSeconds(30));
            while (stand.found().isEmpty() && process.isAlive() && Instant.now().isBefore(patience)) {
                Thread.sleep(100);
            }
            if (stand.found().isEmpty()) {
                stand.close();
                throw new IllegalStateException("The process was not found among the Komets that are running: "
                        + new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            }
            // The program has started once it says so: a signal sent before then meets a launcher that is still
            // compiling it, and not the program.
            if (log.isPresent()) {
                while (!Files.readString(log.get()).contains("waiting") && process.isAlive() && Instant.now().isBefore(patience)) {
                    Thread.sleep(50);
                }
            } else {
                for (int read = process.getInputStream().read(); read != '\n' && read != -1; ) {
                    read = process.getInputStream().read();
                }
            }
            return stand;
        }

        private Optional<RunningKomets.Row> found() {
            return RunningKomets.current(List.of()).stream().filter(row -> row.pid() == process.pid()).findFirst();
        }

        /**
         * The row the list of the Komets that are running has for this process.
         *
         * @return the row
         */
        RunningKomets.Row row() {
            return found().orElseThrow();
        }

        /** Ends the process: its input ends, and it returns from its wait. */
        @Override
        public void close() throws IOException, InterruptedException {
            process.getOutputStream().close();
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroyForcibly();               // this test's own process, which opened nothing
            }
        }
    }
}
