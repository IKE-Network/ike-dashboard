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
                .isInstanceOf(IllegalArgumentException.class).hasMessage("copy <folder> <new-name>");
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

        try (RunningKometsTest.Stand stand = RunningKometsTest.Stand.start(dir, store, 47991, "the command running")) {
            assertThat(WindowCommands.run("running", List.of(), out, context(IDLE))).isTrue();

            List<String> lines = said().lines().toList();
            assertThat(lines.getFirst()).matches("1 Komet is running|\\d+ Komets are running");
            assertThat(lines).filteredOn(line -> line.contains("process " + stand.process().pid() + " ")).singleElement().asString()
                    .startsWith("pizza-trial  a Komet that is not installed (" + RunningKometsTest.Stand.java() + ")  started ")
                    .contains("  0.1 GB heap, 1 GB cache  process " + stand.process().pid() + "  ")
                    .endsWith("  driver port 47991  for: the command running");
        }
        assertThatThrownBy(() -> WindowCommands.run("running", List.of("pizza-trial"), out, context(IDLE)))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("running takes no other word.");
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
        assertThat(WindowCommands.WORDS).isEqualTo("copy, open, trash, komet-trash, komet-install-folder, running");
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
                });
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
