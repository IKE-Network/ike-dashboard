package network.ike.dashboard.app;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.prefs.Preferences;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The window's actions on the command line (KEC, 2026-12-03, decision 25 of {@code dev-ike-dashboard};
 * IKE-Network/ike-issues#1422): copy, open, trash and komet-trash do what the window does, refuse what it
 * refuses, and where the window asks a question, refuse with the word that answers it. The command
 * {@code running} lists the Komets that are running, and {@code open} takes what a Komet is started for
 * (addition 3 of the same decision; IKE-Network/ike-issues#1425).
 */
class WindowCommandsTest {

    private static final long GIB = HeapSizing.GIB;

    /** A machine with room for any small knowledge base, and no Komet running. */
    private static final HeapSizing.Machine IDLE = new HeapSizing.Machine(64 * GIB, List.of());

    /** A node of its own, removed after the tests, so a test never touches the person's preferences. */
    private static final Preferences TEST_NODE = Preferences.userRoot()
            .node("network/ike/dashboard-test/window-commands-" + UUID.randomUUID());

    private static final Authors.Reading AUTHORS = new Authors.Found(Path.of("authors.properties"),
            new Authors(new Authors.Author("Test Person", "person@example.org"),
                    Optional.of(new Authors.Author("Test Assistant", "assistant@example.org")), List.of()));

    @TempDir
    Path dir;

    private final ByteArrayOutputStream printed = new ByteArrayOutputStream();
    private final PrintStream out = new PrintStream(printed, true, StandardCharsets.UTF_8);
    private final List<Path> trashed = new ArrayList<>();

    /** How a test's Komets are asked to quit: no way to ask, until a test gives one. */
    private KometQuit.Means quit = new KometQuit.Means(Optional.empty(), java.time.Duration.ofSeconds(1));

    /** How long a test's Komet is waited for, until its UI driver answers. */
    private java.time.Duration driverWait = java.time.Duration.ofSeconds(1);

    @AfterAll
    static void removeTestNode() throws Exception {
        TEST_NODE.removeNode();
    }

    @Test
    void copyMakesANewFolderBesideTheFirstWithEverythingInIt() throws Exception {
        Path store = store("pizza-kb");
        write(store.resolve("changeSets/src/main/resources/mine.zip"), "mine");

        assertThat(WindowCommands.run("copy", List.of("pizza-kb", "pizza-trial"), out, context(IDLE))).isTrue();

        assertThat(solor().resolve("pizza-trial/rocks/CURRENT")).hasContent("data");
        assertThat(solor().resolve("pizza-trial/changeSets/src/main/resources/mine.zip")).hasContent("mine");
        assertThat(store.resolve("rocks/CURRENT")).as("the first folder is as it was").hasContent("data");
        assertThat(said()).startsWith("Copied pizza-kb to pizza-trial, with its change sets, preferences and repositories: ");
    }

    @Test
    void copyRefusesWhatTheWindowRefuses() throws Exception {
        Path store = store("pizza-kb");
        store("pizza-taken");

        assertThatThrownBy(() -> WindowCommands.run("copy", List.of("pizza-kb", "pizza-taken"), out, context(IDLE)))
                .isInstanceOf(IllegalStateException.class).hasMessage("pizza-taken is already in " + solor() + ".");
        try (Held held = Held.on(store)) {
            assertThatThrownBy(() -> WindowCommands.run("copy", List.of("pizza-kb", "pizza-trial"), out, context(IDLE)))
                    .isInstanceOf(IllegalStateException.class).hasMessage("pizza-kb is open in Komet. Quit Komet, then try again.");
        }
        assertThat(solor().resolve("pizza-trial")).doesNotExist();
        assertThatThrownBy(() -> WindowCommands.run("copy", List.of("pizza-kb"), out, context(IDLE)))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("copy <folder> <new-name> [for=<a few words>] [by=person|assistant]");
    }

    @Test
    void aCommandActsOnlyOnAFolderOfTheKnowledgeBaseFolder() throws Exception {
        Path store = store("pizza-kb");
        Path elsewhere = Files.createDirectories(dir.resolve("elsewhere/rocks")).getParent();
        WindowCommands.Context context = context(IDLE);

        assertThat(WindowCommands.folder(context, "pizza-kb").path()).isEqualTo(store);
        assertThat(WindowCommands.folder(context, store.toString()).path()).as("by its path").isEqualTo(store);
        assertThatThrownBy(() -> WindowCommands.folder(context, elsewhere.toString()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("is no folder in " + solor());
        assertThatThrownBy(() -> WindowCommands.folder(context, Path.of("..", "elsewhere").toString()))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> WindowCommands.folder(context, "no-such-kb")).isInstanceOf(IllegalStateException.class);
        assertThat(WindowCommands.run("list", List.of(), out, context)).as("not one of these commands").isFalse();
    }

    @Test
    void openStartsTheLatestKometFromAReleaseAsTheFolderIsSet() throws Exception {
        store("pizza-kb");
        KometInstallation older = released("26.1122.2259");
        KometInstallation latest = released("26.1125.228");
        KometInstallation builtHere = builtHere("26.1203.1802");
        WindowCommands.Context context = context(IDLE);

        WindowCommands.Launch launch = WindowCommands.launch(List.of("pizza-kb"), context);

        assertThat(context.komets()).containsExactly(builtHere, latest, older);
        assertThat(launch.komet()).as("the one built here is the newest, and is not the latest").isEqualTo(latest);
        assertThat(launch.openAs().assistant()).as("a folder starts with the assistant").isEqualTo(OpenAs.Assistant.NAMED);
        assertThat(launch.plan().fit()).isEqualTo(HeapSizing.Fit.FITS);
        assertThat(launch.plan().environment()).containsEntry(HeapSizing.MAX_HEAP_VARIABLE, "8g");

        context.pins().pin("pizza-kb", Optional.of("26.1122.2259"));
        assertThat(WindowCommands.launch(List.of("pizza-kb"), context).komet()).as("the Komet it is set to").isEqualTo(older);
    }

    @Test
    void aKometBuiltHereOpensAFolderOnlyWhenTheCommandNamesIt() throws Exception {
        store("pizza-kb");
        KometInstallation builtHere = builtHere("26.1203.1802");
        WindowCommands.Context context = context(IDLE);

        assertThatThrownBy(() -> WindowCommands.launch(List.of("pizza-kb"), context)).isInstanceOf(IllegalStateException.class)
                .hasMessage("No Komet from a release is installed that opens pizza-kb."
                        + " Komet 26.1203.1802, built on this computer, opens it: add komet=26.1203.1802.");
        assertThat(WindowCommands.launch(List.of("pizza-kb", "komet=26.1203.1802"), context).komet()).isEqualTo(builtHere);
        assertThatThrownBy(() -> WindowCommands.launch(List.of("pizza-kb", "komet=26.1.1"), context))
                .isInstanceOf(IllegalStateException.class).hasMessage("Komet 26.1.1 is not installed. Installed: 26.1203.1802.");
    }

    @Test
    void aKometTooOldForTheFolderIsRefusedWithWhatTheFolderNeeds() throws Exception {
        Path store = store("pizza-kb");
        write(store.resolve("META-INF/MANIFEST.MF"), "Manifest-Version: 1.0\nIke-Entity-Format: 3\n");
        released("26.1016.346");

        assertThatThrownBy(() -> WindowCommands.launch(List.of("pizza-kb", "komet=26.1016.346"), context(IDLE)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Komet 26.1016.346 cannot open pizza-kb, which needs Komet 26.1021 or later.");
        assertThatThrownBy(() -> WindowCommands.launch(List.of("pizza-kb"), context(IDLE)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("No Komet from a release is installed that opens pizza-kb, which needs Komet 26.1021 or later.");
    }

    @Test
    void whoKometOpensAsOnTheCommandLineIsUsedOnceAndNotKept() throws Exception {
        Path store = store("pizza-kb");
        released("26.1125.228");
        WindowCommands.Context context = context(IDLE);

        WindowCommands.Launch alone = WindowCommands.launch(List.of("pizza-kb", "assistant=no"), context);

        assertThat(alone.openAs().assistant()).isEqualTo(OpenAs.Assistant.NONE);
        assertThat(alone.openAs().label()).contains("Test Person, with no assistant");
        assertThat(context.openAs().of(store)).as("the folder's own choice is as it was").isEqualTo(OpenAs.Assistant.NAMED);
        assertThat(WindowCommands.launch(List.of("pizza-kb"), context).openAs().assistant()).isEqualTo(OpenAs.Assistant.NAMED);
        context.openAs().choose(store, OpenAs.Assistant.NONE);
        assertThat(WindowCommands.launch(List.of("pizza-kb"), context).openAs().assistant()).as("as the folder is set")
                .isEqualTo(OpenAs.Assistant.NONE);
        assertThat(WindowCommands.launch(List.of("pizza-kb", "assistant=yes"), context).openAs().assistant())
                .isEqualTo(OpenAs.Assistant.NAMED);
        assertThatThrownBy(() -> WindowCommands.launch(List.of("pizza-kb", "assistant=maybe"), context))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Write assistant=yes or assistant=no.");
    }

    @Test
    void aFolderThatAKometHasOpenIsNotOpenedAgain() throws Exception {
        Path store = store("pizza-kb");
        released("26.1125.228");
        HeapSizing.Machine busy = new HeapSizing.Machine(64 * GIB,
                List.of(new HeapSizing.Running(4242, Optional.of(store), 8 * GIB, GIB)));

        assertThatThrownBy(() -> WindowCommands.launch(List.of("pizza-kb"), context(busy))).isInstanceOf(IllegalStateException.class)
                .hasMessage("pizza-kb is open in Komet, process 4242. A folder is open in one Komet at a time.");
        try (Held held = Held.on(store)) {
            assertThatThrownBy(() -> WindowCommands.launch(List.of("pizza-kb"), context(IDLE))).isInstanceOf(IllegalStateException.class)
                    .hasMessage("pizza-kb is open in Komet. A folder is open in one Komet at a time.");
        }
    }

    @Test
    void whereTheWindowAsksAboutMemoryTheCommandRefusesWithTheWordsThatAnswer() throws Exception {
        store("pizza-kb");
        released("26.1125.228");
        // 64 GB, of which 9.6 is kept back and another Komet claims 50: 4.4 is free, and the folder asks 9.
        HeapSizing.Machine busy = new HeapSizing.Machine(64 * GIB,
                List.of(new HeapSizing.Running(4242, Optional.of(solor().resolve("another-kb")), 50 * GIB, 0)));
        WindowCommands.Context context = context(busy);

        assertThatThrownBy(() -> WindowCommands.launch(List.of("pizza-kb"), context)).isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("pizza-kb needs 9 GB; 4.4 GB is free beside what is running.")
                .hasMessageContaining("Closing one of these makes room:")
                .hasMessageEndingWith("Added to the command, memory=full opens it with 9 GB all the same,"
                        + " and memory=less opens it with 4.4 GB.");

        WindowCommands.Launch full = WindowCommands.launch(List.of("pizza-kb", "memory=full"), context);
        assertThat(full.plan().need()).isEqualTo(new HeapSizing.Need(8 * GIB, GIB));
        WindowCommands.Launch less = WindowCommands.launch(List.of("pizza-kb", "memory=less"), context);
        assertThat(less.plan().need().heap()).isEqualTo(4 * GIB);
        assertThat(less.plan().need().total()).isLessThanOrEqualTo(busy.physical() - 50 * GIB);
        assertThat(less.plan().environment()).containsEntry(HeapSizing.MAX_HEAP_VARIABLE, "4g");
        assertThatThrownBy(() -> WindowCommands.launch(List.of("pizza-kb", "memory=some"), context))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Write memory=full or memory=less.");
    }

    @Test
    void aFolderTooLargeForTheMachineHasNoWordThatOpensItWhole() throws Exception {
        store("pizza-kb");
        released("26.1125.228");
        // 12 GB, of which 8 is kept back: Komet can be given 4, and the folder asks 9.
        WindowCommands.Context context = context(new HeapSizing.Machine(12 * GIB, List.of()));

        assertThatThrownBy(() -> WindowCommands.launch(List.of("pizza-kb", "memory=full"), context))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("pizza-kb needs 9 GB, more than this machine gives Komet (4 GB).")
                .hasMessageEndingWith("Added to the command, memory=less opens it with 4 GB.");
        assertThat(WindowCommands.launch(List.of("pizza-kb", "memory=less"), context).plan().need().total()).isEqualTo(4 * GIB);
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = "the launcher that records how it was started is a shell script")
    void openRunsTheKometOnTheFolderWithItsMemoryAndItsAuthor() throws Exception {
        Path store = store("pizza-kb");
        KometInstallation komet = released("26.1125.228");
        Path started = dir.resolve("started.txt");
        Files.writeString(komet.executable(), "#!/bin/sh\n# -Xmx${KOMET_MAX_HEAP:-42g} $KOMET_JAVA_OPTS\n"
                + "{ echo \"$@\"; echo \"heap=$KOMET_MAX_HEAP\"; echo \"author=$GIT_AUTHOR_NAME\";"
                + " echo \"options=$KOMET_JAVA_OPTS\"; echo \"process=$$\"; } > '" + started + ".part'\n"
                + "mv '" + started + ".part' '" + started + "'\n");
        WindowCommands.Context context = context(IDLE);

        assertThat(WindowCommands.run("open", List.of("pizza-kb", "for=a trial of #1425"), out, context)).isTrue();

        for (int waited = 0; !Files.exists(started) && waited < 200; waited++) {
            Thread.sleep(50);
        }
        assertThat(started).as("Komet was started, as a process of its own").exists();
        List<String> lines = Files.readAllLines(started);
        assertThat(lines.subList(0, 4)).containsExactly("--kb=" + store + " --user=Test Person", "heap=8g",
                "author=Test Person", "options=-Drocks.blockCache.bytes=1073741824 -Dike.started.for=a+trial+of+%231425");
        String said = said();
        assertThat(said).startsWith("Opening pizza-kb in Komet 26.1125.228 with 8 GB heap, 1 GB cache,"
                + " as Test Person, assisted by Test Assistant").contains("Komet's log: " + dir.resolve("logs"))
                .as("the process that was started, which is Komet's own").contains("Komet's " + lines.get(4).replace("=", ": "))
                .endsWith("Started for: a trial of #1425");
        assertThat(context.history().lastOpened("pizza-kb")).as("the window shows when it was last opened").isPresent();
    }

    @Test
    void whatAKometIsStartedForIsGivenOnceAndRefusedWhenItIsNoFewWords() throws Exception {
        store("pizza-kb");
        KometInstallation komet = released("26.1125.228");
        WindowCommands.Context context = context(IDLE);

        WindowCommands.Launch plain = WindowCommands.launch(List.of("pizza-kb"), context);
        WindowCommands.Launch told = WindowCommands.launch(List.of("pizza-kb", "for=  the Running   list "), context);

        assertThat(plain.purpose()).isEmpty();
        assertThat(plain.environment()).as("a launch that says nothing adds nothing").isEqualTo(plain.plan().environment());
        assertThat(told.purpose()).contains("the Running list");
        assertThat(WindowCommands.launch(List.of("pizza-kb", "for="), context).purpose()).isEmpty();
        assertThatThrownBy(() -> WindowCommands.launch(List.of("pizza-kb", "for=" + "word ".repeat(20)), context))
                .isInstanceOf(IllegalArgumentException.class).hasMessageStartingWith("for= takes a few words, 80 characters at most.");
        if (OperatingSystem.current() == OperatingSystem.WINDOWS) {
            assertThat(told.purposeKept()).as("Windows gives no command line of another process to read them from").isFalse();
            assertThat(told.environment()).isEqualTo(told.plan().environment());
        } else {
            assertThat(told.purposeKept()).isTrue();
            assertThat(told.environment().get(HeapSizing.JAVA_OPTS_VARIABLE)).endsWith(" -Dike.started.for=the+Running+list");
            // A launcher that takes no options from a launch: the words cannot reach Komet's command line.
            Files.writeString(komet.executable(), "#!/bin/sh\n# -Xmx${KOMET_MAX_HEAP:-42g}\n");
            WindowCommands.Launch old = WindowCommands.launch(List.of("pizza-kb", "for=the Running list"), context);
            assertThat(old.purposeKept()).isFalse();
            assertThat(old.environment()).isEqualTo(old.plan().environment());
        }
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = "Windows gives no command line of another process")
    void runningListsAKometWithItsFolderItsProcessItsDriverPortAndWhatItWasStartedFor() throws Exception {
        Path store = store("pizza-trial");

        // A port that is free now, so that nothing on this computer answers on it: the stand-in has no driver.
        int port = DriverPort.free();
        try (RunningKometsTest.Stand stand = RunningKometsTest.Stand.start(dir, store, port, "the command running")) {
            assertThat(WindowCommands.run("running", List.of(), out, context(IDLE))).isTrue();

            List<String> lines = said().lines().toList();
            assertThat(lines.getFirst()).matches("1 Komet is running|\\d+ Komets are running");
            assertThat(lines).filteredOn(line -> line.contains("process " + stand.process().pid() + " ")).singleElement().asString()
                    .startsWith("pizza-trial  a Komet that is not installed (" + RunningKometsTest.Stand.java() + ")  started ")
                    .contains("  0.1 GB heap, 1 GB cache  process " + stand.process().pid() + "  ")
                    .as("nothing listens on the port of this stand-in, and the line says so")
                    .endsWith("  driver port " + port + ", no answer  for: the command running");
        }
        assertThatThrownBy(() -> WindowCommands.run("running", List.of("pizza-trial"), out, context(IDLE)))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("running takes no other word.");
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = "the launcher that stands in for Komet is a shell script")
    void openWithDriverGivesKometAFreePortAndSaysThatADriverAnswers() throws Exception {
        store("pizza-kb");
        KometInstallation komet = released("26.1125.228");
        // A Komet with a UI driver: it listens on the port its command line gives, as the driver does.
        Path listens = dir.resolve("Listens.java");
        Files.writeString(listens, """
                public class Listens {
                    public static void main(String[] args) throws Exception {
                        try (java.net.ServerSocket socket = new java.net.ServerSocket(Integer.getInteger("driver.port"), 5,
                                java.net.InetAddress.getLoopbackAddress())) {
                            socket.setSoTimeout(20000);
                            socket.accept().close();
                        }
                    }
                }
                """);
        Path options = dir.resolve("options.txt");
        Files.writeString(komet.executable(), "#!/bin/sh\n# -Xmx${KOMET_MAX_HEAP:-42g} $KOMET_JAVA_OPTS\n"
                + "echo \"$KOMET_JAVA_OPTS\" > '" + options + "'\n"
                + "exec '" + RunningKometsTest.Stand.java() + "' $KOMET_JAVA_OPTS '" + listens + "'\n");
        driverWait = java.time.Duration.ofSeconds(30);

        assertThat(WindowCommands.run("open", List.of("pizza-kb", "driver"), out, context(IDLE))).isTrue();

        List<String> lines = said().lines().toList();
        String port = lines.stream().filter(line -> line.startsWith("UI driver port: ")).findFirst().orElseThrow()
                .substring("UI driver port: ".length());
        assertThat(Integer.parseInt(port)).isBetween(1024, 65535);
        assertThat(Files.readString(options).strip()).as("the port reaches Komet as an option on its command line")
                .isEqualTo("-Drocks.blockCache.bytes=1073741824 -Ddriver.port=" + port);
        assertThat(lines.getLast()).isEqualTo("A UI driver answers on port " + port + ".");
        assertThat(lines.get(lines.size() - 2)).isEqualTo("UI driver port: " + port);
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = "the launcher that stands in for Komet is a shell script")
    void openWithDriverSaysSoWhenNoDriverAnswers() throws Exception {
        store("pizza-kb");
        KometInstallation komet = released("26.1125.228");
        // A Komet with no UI driver ignores the port and runs on.
        Files.writeString(komet.executable(), "#!/bin/sh\n# -Xmx${KOMET_MAX_HEAP:-42g} $KOMET_JAVA_OPTS\nexec sleep 4\n");

        assertThat(WindowCommands.run("open", List.of("pizza-kb", "driver", "for=a driver trial"), out, context(IDLE))).isTrue();

        List<String> lines = said().lines().toList();
        String port = lines.get(lines.size() - 2).substring("UI driver port: ".length());
        assertThat(lines.get(lines.size() - 3)).isEqualTo("Started for: a driver trial");
        assertThat(lines.getLast()).isEqualTo("No UI driver answers on port " + port + " after 1 second. Komet 26.1125.228 may have"
                + " no UI driver. A Komet that has none ignores the port.");

        // A Komet that ends at once, as one does that cannot listen, is not waited for.
        store("pizza-other");
        Files.writeString(komet.executable(), "#!/bin/sh\n# -Xmx${KOMET_MAX_HEAP:-42g} $KOMET_JAVA_OPTS\nexit 3\n");
        driverWait = java.time.Duration.ofSeconds(30);
        assertThat(WindowCommands.run("open", List.of("pizza-other", "driver"), out, context(IDLE))).isTrue();
        assertThat(said().lines().toList().getLast()).startsWith("Komet ended before a UI driver answered on port ")
                .endsWith(". Its log says why.");
    }

    @Test
    void openTakesTheWordDriverAfterTheFolderAndRefusesAKometThatTakesNoOption() throws Exception {
        store("pizza-kb");
        store("driver");
        KometInstallation komet = released("26.1125.228");
        WindowCommands.Context context = context(IDLE);

        assertThat(WindowCommands.launch(List.of("pizza-kb"), context).driver()).isFalse();
        assertThat(WindowCommands.launch(List.of("driver"), context).store().name()).as("a folder may be named driver")
                .isEqualTo("driver");
        assertThatThrownBy(() -> WindowCommands.launch(List.of("pizza-kb", "pizza-kb"), context))
                .isInstanceOf(IllegalArgumentException.class).hasMessage(WindowCommands.Command.OPEN.usage());
        assertThatThrownBy(() -> WindowCommands.launch(List.of("driver", "pizza-kb"), context))
                .isInstanceOf(IllegalArgumentException.class).hasMessage(WindowCommands.Command.OPEN.usage());
        assertThat(WindowCommands.Command.OPEN.usage()).endsWith("[for=<a few words>] [driver]");

        WindowCommands.Launch launch = WindowCommands.launch(List.of("pizza-kb", "driver"), context);
        assertThat(launch.driver()).isTrue();
        assertThat(launch.environment(Optional.of(47790)).get(HeapSizing.JAVA_OPTS_VARIABLE)).endsWith("-Ddriver.port=47790");
        assertThat(launch.environment(Optional.empty())).isEqualTo(launch.environment());

        // A launcher that names no options of the dashboard's passes none on.
        Files.writeString(komet.executable(), "a launcher that takes no options");
        assertThatThrownBy(() -> WindowCommands.launch(List.of("pizza-kb", "driver"), context))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Komet 26.1125.228 takes no option from the dashboard, so it cannot be given the port of a UI driver.");
    }

    @Test
    void copyWithWhatItIsForMakesATrialCopyAndSaysWhoMadeIt() throws Exception {
        Path store = store("pizza-kb");
        WindowCommands.Context context = context(IDLE);

        assertThat(WindowCommands.run("copy", List.of("pizza-kb", "pizza-trial", "for=a trial   of the upgrade", "by=assistant"),
                out, context)).isTrue();

        Path trial = solor().resolve("pizza-trial");
        TrialCopy.Note note = TrialCopy.read(trial).orElseThrow();
        assertThat(note.purpose()).isEqualTo("a trial of the upgrade");
        assertThat(note.dated()).isEqualTo(TrialCopy.Dated.MADE);
        assertThat(note.maker()).isEqualTo("Test Assistant");
        assertThat(note.source()).contains("pizza-kb");
        assertThat(said().lines().toList()).containsExactly(
                "Copied pizza-kb to pizza-trial, with its change sets, preferences and repositories: " + trial,
                note.text(java.time.ZoneId.systemDefault()));
        assertThat(TrialCopy.read(store)).isEmpty();

        assertThat(WindowCommands.run("copy", List.of("pizza-trial", "pizza-mine", "for=mine"), out, context)).isTrue();
        assertThat(TrialCopy.read(solor().resolve("pizza-mine")).orElseThrow().maker()).as("the person, unless by= says the assistant")
                .isEqualTo("Test Person");
        said();
        assertThat(WindowCommands.run("copy", List.of("pizza-trial", "pizza-plain"), out, context)).isTrue();
        assertThat(solor().resolve("pizza-plain").resolve(TrialCopy.FILE)).as("a copy of a trial copy, with no words, is an ordinary copy")
                .doesNotExist();
        assertThat(said()).doesNotContain("Trial copy");

        assertThatThrownBy(() -> WindowCommands.run("copy", List.of("pizza-kb", "pizza-x", "by=assistant"), out, context))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("by= says who makes a trial copy, so it needs for=<a few words>.");
        assertThatThrownBy(() -> WindowCommands.run("copy", List.of("pizza-kb", "pizza-x", "for=x", "by=kec"), out, context))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("by=kec is not understood. Write by=person or by=assistant.");
        assertThatThrownBy(() -> WindowCommands.run("copy", List.of("pizza-kb", "pizza-x", "for=" + "x".repeat(81)), out, context))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("for= takes a few words, 80 characters at most. These are 81.");
        assertThat(solor().resolve("pizza-x")).doesNotExist();
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = "Windows gives no command line of another process")
    void quitAsksAKometByItsProcessAndWaitsForItToEnd() throws Exception {
        Path store = store("pizza-trial");

        try (RunningKometsTest.Stand stand = RunningKometsTest.Stand.start(dir, store, 47994, "the command quit")) {
            long pid = stand.process().pid();
            List<Long> asked = new ArrayList<>();
            // The stand-in quits as an application does when it is asked: by itself, with no signal.
            quit = new KometQuit.Means(Optional.of(process -> {
                asked.add(process);
                stand.process().getOutputStream().close();
                return KometQuit.Asked.ASKED;
            }), java.time.Duration.ofSeconds(20));

            assertThat(WindowCommands.run("quit", List.of(Long.toString(pid)), out, context(IDLE))).isTrue();

            assertThat(said()).isEqualTo("Quit a Komet that is not installed on pizza-trial, process " + pid
                    + ". It was asked to quit as its own Quit does, and it ended.");
            assertThat(asked).containsExactly(pid);
            assertThat(stand.process().isAlive()).isFalse();
        }
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = "Windows gives no command line of another process")
    void quitRefusesAKometWithNoWordsForWhatItIsForUntilToldAndSendsNothingToOneThatStaysOpen() throws Exception {
        Path store = store("pizza-own");

        try (RunningKometsTest.Stand stand = RunningKometsTest.Stand.start(dir, store, List.of())) {
            String pid = Long.toString(stand.process().pid());
            List<Long> asked = new ArrayList<>();
            // A Komet that is showing a question of its own takes the request and stays open.
            quit = new KometQuit.Means(Optional.of(process -> {
                asked.add(process);
                return KometQuit.Asked.ASKED;
            }), java.time.Duration.ofSeconds(1));

            assertThatThrownBy(() -> WindowCommands.run("quit", List.of(pid), out, context(IDLE)))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageStartingWith("pizza-own  a Komet that is not installed (")
                    .hasMessageContaining("  process " + pid)
                    .hasMessageEndingWith("This Komet was started with no words for what it is for, so it may be a person's own."
                            + " It was not asked to quit. Added to the command, for=none asks it all the same.");
            assertThat(asked).as("a Komet that may be a person's own is not asked").isEmpty();

            assertThatThrownBy(() -> WindowCommands.run("quit", List.of(pid, "for=none"), out, context(IDLE)))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Asked a Komet that is not installed on pizza-own, process " + pid + " to quit. It is still running"
                            + " after 1 second. It may be showing a question in a window of its own, and it quits when that is"
                            + " answered. Nothing more was sent.\n" + KometQuit.signalOffer());
            assertThat(asked).hasSize(1);
            assertThat(stand.process().isAlive()).as("no signal is sent to a Komet that stays open").isTrue();
            assertThat(said()).isEmpty();
        }
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = "Windows gives no command line of another process")
    void quitSendsTheTerminateSignalOnlyWhenTheCommandSaysSoAndWritesTheThreadsFirst() throws Exception {
        Path store = store("pizza-hung");
        // The stand-in's command line names where it writes its logs, as Komet's does, under a home of the test's own.
        Path configuration = dir.resolve("image").resolve("conf").resolve("log4j2.xml");
        write(configuration, KometLogsTest.configuration("${sys:user.home}/Solor/komet/logs"));
        Path kometLogs = dir.resolve("home").resolve("Solor").resolve("komet").resolve("logs");
        // Its output goes to a file in the dashboard's log folder, as a Komet's does that the dashboard started.
        Path log = dir.resolve("logs").resolve("komet-pizza-hung-20261204-171400.log");
        try (RunningKometsTest.Stand stand = RunningKometsTest.Stand.start(dir, store,
                List.of(RunningKomets.option("a Komet that does not answer"), "-Duser.home=" + dir.resolve("home"),
                        KometLogs.CONFIGURATION_OPTION + configuration), Optional.of(log))) {
            String pid = Long.toString(stand.process().pid());
            String named = "a Komet that is not installed on pizza-hung, process " + pid;
            // A Komet whose window no longer answers takes the request and stays open.
            quit = new KometQuit.Means(Optional.of(process -> KometQuit.Asked.ASKED), java.time.Duration.ofSeconds(1));

            assertThatThrownBy(() -> WindowCommands.run("quit", List.of(pid), out, context(IDLE)))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageStartingWith("Asked " + named + " to quit. It is still running after 1 second.")
                    .hasMessageEndingWith("Nothing more was sent.\n" + KometQuit.signalOffer());
            assertThat(stand.process().isAlive()).as("no signal without the word that asks for it").isTrue();
            assertThat(kometLogs).as("and no stack trace").doesNotExist();

            quit = new KometQuit.Means(Optional.of(process -> KometQuit.Asked.ASKED), java.time.Duration.ofSeconds(2));
            assertThat(WindowCommands.run("quit", List.of(pid, "signal=terminate", "threads=both"), out, context(IDLE))).isTrue();

            List<String> lines = said().lines().toList();
            assertThat(lines.getFirst()).startsWith("Asked " + named + " to quit. It is still running after 2 seconds.");
            assertThat(lines.get(1)).startsWith("A stack trace of Komet's threads is beside Komet's logs: " + kometLogs);
            assertThat(lines.get(2)).startsWith("A stack trace of Komet's threads is in the dashboard's log folder: "
                    + dir.resolve("logs").resolve(KometThreads.FILE_PREFIX + "pizza-hung-"));
            assertThat(lines.getLast()).isEqualTo("Sent the terminate signal to " + named + ". It ended.");
            assertThat(stand.process().isAlive()).isFalse();
            try (java.util.stream.Stream<Path> files = Files.list(kometLogs)) {
                Path beside = files.filter(file -> file.getFileName().toString().endsWith(KometThreads.KOMET_SUFFIX)).findFirst()
                        .orElseThrow();
                assertThat(Files.readString(beside)).as("a file of its own beside the stand-in's logs").contains(KometThreads.HEADING)
                        .contains("\"main\"").startsWith("What the threads of Komet's process " + pid + " were doing");
            }
            try (java.util.stream.Stream<Path> files = Files.list(dir.resolve("logs"))) {
                Path own = files.filter(file -> file.getFileName().toString().startsWith(KometThreads.FILE_PREFIX)).findFirst()
                        .orElseThrow();
                assertThat(Files.readString(own)).as("and one in the dashboard's log folder").contains(KometThreads.HEADING)
                        .contains("\"main\"");
            }
        }
    }

    @Test
    void quitTakesTheProcessOfAKometThatIsRunning() {
        assertThatThrownBy(() -> WindowCommands.run("quit", List.of(), out, context(IDLE)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("quit <process> [for=none] [signal=terminate] [threads=komet|dashboard|both|none]");
        assertThatThrownBy(() -> WindowCommands.run("quit", List.of("pizza-kb"), out, context(IDLE)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage(WindowCommands.Command.QUIT.usage() + ". The process is the number that running prints.");
        assertThatThrownBy(() -> WindowCommands.run("quit", List.of("12", "signal=kill"), out, context(IDLE)))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("signal=kill is not understood. Write signal=terminate.");
        assertThatThrownBy(() -> WindowCommands.run("quit", List.of("12", "threads=both"), out, context(IDLE)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("threads= goes with signal=terminate. It says where Komet's threads are written before the signal.");
        assertThatThrownBy(() -> WindowCommands.run("quit", List.of("12", "signal=terminate", "threads=everywhere"), out, context(IDLE)))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("threads=everywhere is not understood. Write threads=komet,"
                        + " threads=dashboard, threads=both or threads=none.");
        assertThatThrownBy(() -> WindowCommands.run("quit", List.of("12", "for=all"), out, context(IDLE)))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("for=all is not understood. Write for=none.");
        // This test's own process is running, and it is no Komet.
        long self = ProcessHandle.current().pid();
        assertThatThrownBy(() -> WindowCommands.run("quit", List.of(Long.toString(self)), out, context(IDLE)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Process " + self + " is not a Komet that is running. The command running lists the Komets that are.");
    }

    @Test
    void trashMovesFoldersAndRefusesWorkThatIsSavedNowhereElseUntilToldTo() throws Exception {
        Path plain = store("pizza-kb");
        Path worked = store("pizza-worked");
        write(worked.resolve("changeSets/src/main/resources/mine.zip"), "mine");
        WindowCommands.Context context = context(IDLE);

        assertThatThrownBy(() -> WindowCommands.run("trash", List.of("pizza-kb", "pizza-worked"), out, context))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("pizza-worked has work that is saved nowhere else:")
                .hasMessageContaining("1 change set is in no git repository, so it is only in this folder.")
                .hasMessageEndingWith("Nothing was moved. Added to the command, unsaved=trash moves the folders all the same.");
        assertThat(trashed).isEmpty();
        assertThat(plain).exists();

        WindowCommands.run("trash", List.of("pizza-kb"), out, context);
        assertThat(trashed).containsExactly(plain);
        assertThat(plain).doesNotExist();
        assertThat(said()).isEqualTo("Moved pizza-kb to the " + Finder.trashName() + ". You can restore it from there if you need to.");

        WindowCommands.run("trash", List.of("pizza-worked", "unsaved=trash"), out, context);
        assertThat(trashed).containsExactly(plain, worked);
        assertThat(worked).doesNotExist();
    }

    @Test
    void trashRefusesAFolderThatKometHasOpen() throws Exception {
        Path store = store("pizza-kb");

        try (Held held = Held.on(store)) {
            assertThatThrownBy(() -> WindowCommands.run("trash", List.of("pizza-kb", "unsaved=trash"), out, context(IDLE)))
                    .isInstanceOf(IllegalStateException.class).hasMessage("pizza-kb is open in Komet. Quit Komet, then try again.");
        }
        assertThat(trashed).isEmpty();
        assertThatThrownBy(() -> WindowCommands.run("trash", List.of("unsaved=trash"), out, context(IDLE)))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("trash <folder> … [unsaved=trash]");
    }

    @Test
    void resetPutsANewCopyOfItsSourceInATrialCopysPlaceAndMovesTheOldToTheTrash() throws Exception {
        Path source = store("pizza-kb");
        write(source.resolve("preferences/journals/first.xml"), "as the demonstration starts");
        // A change set the copy is made with is in both folders, so a reset does not put it at stake.
        write(source.resolve("changeSets/src/main/resources/first.zip"), "written before the copy");
        WindowCommands.Context context = context(IDLE);
        WindowCommands.run("copy", List.of("pizza-kb", "pizza-demo", "for=a demonstration", "by=assistant"), out, context);
        Path demo = solor().resolve("pizza-demo");
        write(demo.resolve("preferences/journals/first.xml"), "as the demonstration ended");
        write(demo.resolve("rocks/answers"), "what was answered");
        said();

        assertThat(WindowCommands.run("reset", List.of("pizza-demo"), out, context)).isTrue();

        assertThat(demo.resolve("preferences/journals/first.xml")).as("the folder is a new copy of the one it was copied from")
                .hasContent("as the demonstration starts");
        assertThat(demo.resolve("rocks/answers")).doesNotExist();
        assertThat(demo.resolve("changeSets/src/main/resources/first.zip")).hasContent("written before the copy");
        assertThat(trashed).as("the folder as it was is in the Trash, where it can be restored").containsExactly(demo);
        assertThat(dir.resolve("trash/pizza-demo/rocks/answers")).hasContent("what was answered");
        assertThat(source.resolve("preferences/journals/first.xml")).as("the folder it is copied from is as it was")
                .hasContent("as the demonstration starts");
        assertThat(solor().resolve("pizza-demo" + StoreCopy.PARTIAL_SUFFIX)).doesNotExist();
        TrialCopy.Note note = TrialCopy.read(demo).orElseThrow();
        assertThat(note.purpose()).as("it is for what it was for").isEqualTo("a demonstration");
        assertThat(note.source()).contains("pizza-kb");
        assertThat(note.dated()).isEqualTo(TrialCopy.Dated.MADE);
        assertThat(note.maker()).as("the person resets it, unless by= says the assistant").isEqualTo("Test Person");
        assertThat(said().lines().toList()).containsExactly(
                "Reset pizza-demo: a new copy of pizza-kb has its name, and the folder as it was is in the " + Finder.trashName()
                        + ", where you can restore it if you need to: " + demo,
                note.text(java.time.ZoneId.systemDefault()));

        WindowCommands.run("copy", List.of("pizza-kb", "pizza-second", "for=a second one"), out, context);
        WindowCommands.run("reset", List.of("pizza-second", "by=assistant"), out, context);
        assertThat(TrialCopy.read(solor().resolve("pizza-second")).orElseThrow().maker()).isEqualTo("Test Assistant");
        assertThat(TrialCopy.read(source)).as("the folder it is copied from is no trial copy").isEmpty();
    }

    @Test
    void resetRefusesAFolderWithNothingToBeResetFromOrOpenInKometOrWithUnsavedWork() throws Exception {
        Path source = store("pizza-kb");
        WindowCommands.Context context = context(IDLE);
        WindowCommands.run("copy", List.of("pizza-kb", "pizza-demo", "for=a demonstration"), out, context);
        Path demo = solor().resolve("pizza-demo");
        write(demo.resolve("rocks/answers"), "what was answered");

        assertThatThrownBy(() -> WindowCommands.run("reset", List.of("pizza-kb"), out, context))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("pizza-kb is not a trial copy, so nothing says which folder it would be reset from.");
        Path marked = store("pizza-marked");
        TrialCopy.write(marked, TrialCopy.marked("the course", java.time.Instant.now(), "Test Person"));
        assertThatThrownBy(() -> WindowCommands.run("reset", List.of("pizza-marked"), out, context))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("pizza-marked was marked as a trial copy after it was made, so nothing says which folder it was"
                        + " copied from. It cannot be reset.");
        Path orphan = store("pizza-orphan");
        TrialCopy.write(orphan, TrialCopy.made("a trial", java.time.Instant.now(), "Test Person", "pizza-gone"));
        assertThatThrownBy(() -> WindowCommands.run("reset", List.of("pizza-orphan"), out, context))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("pizza-orphan was copied from pizza-gone, which is no longer in " + solor().toAbsolutePath().normalize()
                        + ". It cannot be reset.");

        try (Held held = Held.on(demo)) {
            assertThatThrownBy(() -> WindowCommands.run("reset", List.of("pizza-demo"), out, context))
                    .isInstanceOf(IllegalStateException.class).hasMessage("pizza-demo is open in Komet. Quit Komet, then try again.");
        }
        try (Held held = Held.on(source)) {
            assertThatThrownBy(() -> WindowCommands.run("reset", List.of("pizza-demo"), out, context))
                    .as("the folder it is copied from would be copied half-way")
                    .isInstanceOf(IllegalStateException.class).hasMessage("pizza-kb is open in Komet. Quit Komet, then try again.");
        }

        write(demo.resolve("changeSets/src/main/resources/mine.zip"), "mine");
        assertThatThrownBy(() -> WindowCommands.run("reset", List.of("pizza-demo"), out, context))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("pizza-demo as it is now moves to the " + Finder.trashName() + ", and a new copy of pizza-kb"
                        + " takes its name")
                .hasMessageContaining("Everything done in pizza-demo since it was copied goes to the " + Finder.trashName()
                        + " with it. That includes work that is saved nowhere else:")
                .hasMessageContaining("• 1 change set is in no git repository, so it is only in this folder.")
                .hasMessageEndingWith("Nothing was changed. Added to the command, unsaved=trash resets the folder all the same.");
        assertThat(trashed).as("a refusal changes nothing").isEmpty();
        assertThat(demo.resolve("rocks/answers")).hasContent("what was answered");
        assertThat(solor().resolve("pizza-demo" + StoreCopy.PARTIAL_SUFFIX)).doesNotExist();

        WindowCommands.run("reset", List.of("pizza-demo", "unsaved=trash"), out, context);
        assertThat(trashed).containsExactly(demo);
        assertThat(demo.resolve("rocks/answers")).doesNotExist();
        assertThat(demo.resolve("changeSets")).doesNotExist();

        assertThatThrownBy(() -> WindowCommands.run("reset", List.of(), out, context))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("reset <folder> [unsaved=trash] [by=person|assistant]");
        assertThatThrownBy(() -> WindowCommands.run("reset", List.of("pizza-demo", "unsaved=yes"), out, context))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("unsaved=yes is not understood. Write unsaved=trash.");
    }

    @Test
    void kometTrashMovesAKometAndRefusesToLeaveAKnowledgeBaseThatNoKometOpens() throws Exception {
        Path store = store("pizza-kb");
        write(store.resolve("META-INF/MANIFEST.MF"), "Manifest-Version: 1.0\nIke-Entity-Format: 3\n");
        KometInstallation old = released("26.1016.346");
        KometInstallation latest = released("26.1125.228");
        WindowCommands.Context context = context(IDLE);

        assertThatThrownBy(() -> WindowCommands.run("komet-trash", List.of("26.1.1"), out, context))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Komet 26.1.1 is not installed. Installed: 26.1125.228, 26.1016.346.");
        assertThatThrownBy(() -> WindowCommands.run("komet-trash", List.of("26.1125.228"), out, context))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("After this, no installed Komet can open pizza-kb. Keep the Komet they need, or install a newer"
                        + " one first. Nothing was moved. Added to the command, unopenable=accept moves it all the same.");
        assertThat(trashed).isEmpty();

        WindowCommands.run("komet-trash", List.of("26.1016.346"), out, context);
        assertThat(trashed).containsExactly(old.bundle());
        assertThat(said()).isEqualTo("Moved Komet 26.1016.346 to the " + Finder.trashName()
                + ". Your knowledge bases are not changed. You can restore a Komet from there if you need it.");

        WindowCommands.run("komet-trash", List.of("26.1125.228", "unopenable=accept"), out, context);
        assertThat(trashed).containsExactly(old.bundle(), latest.bundle());
        assertThat(context.komets()).isEmpty();
    }

    @Test
    void kometInstallFolderInstallsAKometBuiltHereAndSaysHowItIsOpened() throws Exception {
        store("pizza-kb");
        released("26.1125.228");
        Path built = KometInstallerFolderTest.image(dir.resolve("built/kometRuntimeImage"), KometInstallerFolderTest.GENERATED);
        WindowCommands.Context context = context(IDLE);

        WindowCommands.run("komet-install-folder", List.of(built.toString()), out, context);

        assertThat(said()).contains("Installed Komet 26.1203.1802, built on this computer: ")
                .contains("open <folder> komet=26.1203.1802");
        assertThat(context.komets()).extracting(KometInstallation::version).containsExactly("26.1203.1802", "26.1125.228");
        assertThat(WindowCommands.launch(List.of("pizza-kb"), context).komet().version())
                .as("a knowledge base still opens in the latest from a release").isEqualTo("26.1125.228");
        assertThatThrownBy(() -> WindowCommands.run("komet-install-folder", List.of(built.toString()), out, context))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("komet-26.1203.1802 is already installed");
        assertThatThrownBy(() -> WindowCommands.run("komet-install-folder", List.of(), out, context))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("komet-install-folder <folder> [version=<version>]");
    }

    @Test
    void aWordIsANameAndValueOnlyWhenTheCommandKnowsTheName() {
        WindowCommands.Given given = WindowCommands.Given.of(List.of("a=b", "komet=26.1", "memory=less"), "komet", "memory");

        assertThat(given.plain()).as("a folder may have = in its name").containsExactly("a=b");
        assertThat(given.value("komet")).contains("26.1");
        assertThat(given.value("memory")).contains("less");
        assertThat(given.value("assistant")).isEmpty();
        assertThat(WindowCommands.WORDS).isEqualTo("copy, open, trash, reset, komet-trash, komet-install-folder, running, quit");
    }

    private Path solor() {
        return dir.resolve("Solor");
    }

    private Path install() {
        return dir.resolve("install");
    }

    /** A folder the dashboard reads as a Rocks knowledge base. */
    private Path store(String name) throws IOException {
        Path store = solor().resolve(name);
        write(store.resolve("rocks/CURRENT"), "data");
        return store;
    }

    /** A Komet in the install location, as a download from a release leaves one. */
    private KometInstallation released(String version) throws IOException {
        Path image = KometInstallerFolderTest.image(install().resolve("komet-" + version), KometInstallerFolderTest.GENERATED);
        Files.writeString(image.resolve(KometInstaller.PROPERTIES),
                "version=" + version + "\nsource=https\\://nexus.example/komet-app-" + version + ".zip\n");
        return KometInstallations.read(image).orElseThrow();
    }

    /** A Komet in the install location that was installed from a folder. */
    private KometInstallation builtHere(String version) throws Exception {
        Path built = KometInstallerFolderTest.image(dir.resolve("built-" + version), KometInstallerFolderTest.GENERATED);
        return KometInstaller.installFolder(built, Optional.of(version), install(), words -> { });
    }

    /** What a test's commands work with: this test's folders, preferences of its own, and a Trash that is a list. */
    private WindowCommands.Context context(HeapSizing.Machine machine) {
        DashboardSettings settings = new DashboardSettings(solor(), install(), "https://nexus.example/repository/none", "none",
                dir.resolve("m2"), dir.resolve("logs"), Set.of(), dir.resolve("projects"));
        Preferences node = TEST_NODE.node(dir.getFileName().toString());
        return new WindowCommands.Context(settings, List.of(install()), new KometPins(node.node("komet-pins")),
                new OpenAsChoices(node.node("open-as")), new OpenHistory(node.node("opened")), node.node("heap"),
                node.node("heap/stores"), AUTHORS, Optional.empty(), komets -> machine, paths -> {
                    // The Trash of a test is a folder of its own, so nothing reaches the person's.
                    Path trash = Files.createDirectories(dir.resolve("trash"));
                    for (Path path : paths) {
                        Files.move(path, trash.resolve(path.getFileName()));
                        trashed.add(path);
                    }
                }, quit, driverWait);
    }

    private String said() {
        String text = printed.toString(StandardCharsets.UTF_8).strip();
        printed.reset();
        return text;
    }

    private static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    /** A store's search index lock, held as a Komet that has the store open holds it. */
    private record Held(FileChannel channel, FileLock lock) implements AutoCloseable {

        static Held on(Path store) throws IOException {
            Path file = store.resolve(StoreLock.LUCENE_LOCK);
            Files.createDirectories(file.getParent());
            FileChannel channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            return new Held(channel, channel.lock());
        }

        @Override
        public void close() throws IOException {
            lock.release();
            channel.close();
        }
    }
}
