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

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.prefs.Preferences;
import java.util.stream.Collectors;

/**
 * The window's actions on the command line (KEC, 2026-12-03, decision 25 of the {@code dev-ike-dashboard}
 * topic; IKE-Network/ike-issues#1422): a folder of a knowledge base copied, opened in a Komet, or moved to
 * the Trash; a trial copy reset from the folder it was copied from (KEC, 2026-12-20); an installed Komet
 * moved to the Trash; a Komet that was built on this computer installed
 * from its folder; the Komets that are running listed (addition 3 of that decision;
 * IKE-Network/ike-issues#1425); and one of them asked to quit (IKE-Network/ike-issues#1427). Each command
 * runs what the window runs, with the window's refusals.
 *
 * <pre>
 * copy &lt;folder&gt; &lt;new-name&gt; [for=&lt;a few words&gt;] [by=person|assistant]
 *                                         copy a folder of ~/Solor into a new folder beside it, with its
 *                                         change sets, preferences and repositories; for= says what the copy
 *                                         is for, which makes it a trial copy with a small file of its own;
 *                                         by= says who makes it, the person unless it says the assistant
 * open &lt;folder&gt; [komet=&lt;version&gt;] [assistant=yes|no] [memory=full|less] [for=&lt;a few words&gt;] [driver]
 *                                         open a folder of ~/Solor in Komet: the Komet it is set to, else the
 *                                         latest, unless komet= names another; as the person with the
 *                                         assistant or with no assistant, as the folder is set unless
 *                                         assistant= says; what the command line says is used once, not kept;
 *                                         for= says what the Komet is started for, which running then shows;
 *                                         driver starts Komet with its UI driver on a port the system gives,
 *                                         and the reply gives the port and says whether a driver answers on it
 * trash &lt;folder&gt; … [unsaved=trash]        move folders of ~/Solor to the Trash
 * reset &lt;folder&gt; [unsaved=trash] [by=person|assistant]
 *                                         reset a trial copy: the folder as it is moves to the Trash, and a
 *                                         new copy of the folder it was copied from takes its name; by= says
 *                                         who resets it, the person unless it says the assistant
 * komet-trash &lt;version&gt; … [unopenable=accept]  move installed Komets to the Trash
 * komet-install-folder &lt;folder&gt; [version=&lt;version&gt;]
 *                                         install a Komet that was built on this computer, from its folder or
 *                                         from the working set that built it; it is listed as built on this
 *                                         computer and is never the latest Komet
 * running                                 the Komets that are running: for each, its folder, its version, when
 *                                         it started, its memory, its process, its driver port when it has
 *                                         one, with no answer beside it when nothing answers there, and what
 *                                         it was started for
 * quit &lt;process&gt; [for=none] [signal=terminate] [threads=komet|dashboard|both|none]
 *                                         ask a Komet of that list to quit, as its own Quit does, and wait
 *                                         for it to end; for=none answers for a Komet that was started with
 *                                         no words for what it is for; signal=terminate sends the terminate
 *                                         signal to a Komet that is still running after the wait, and
 *                                         threads= first writes what its threads are doing
 * </pre>
 *
 * <p>The window asks a question before some of these: whether to open a knowledge base that does not fit
 * in the memory that is free, whether to move work that is saved nowhere else to the Trash. A command
 * asks nothing. Where the window would ask, the command refuses, and its refusal contains the word that
 * answers the question when it is given on the command line.
 *
 * <p>A folder is named by its name in the knowledge-base folder, or by its path there. A command acts on
 * no folder anywhere else: Komet opens only what is in that folder, and nothing else is the dashboard's to
 * move to the Trash.
 */
final class WindowCommands {

    private WindowCommands() {
    }

    /** The commands, each with the word that names it and how it is written. */
    enum Command {
        /** Copies a folder of a knowledge base. */
        COPY("copy", "copy <folder> <new-name> [for=<a few words>] [by=person|assistant]"),
        /** Opens a folder of a knowledge base in a Komet. */
        OPEN("open", "open <folder> [komet=<version>] [assistant=yes|no] [memory=full|less] [for=<a few words>] [driver]"),
        /** Moves folders of knowledge bases to the Trash. */
        TRASH("trash", "trash <folder> … [unsaved=trash]"),
        /** Resets a trial copy from the folder it was copied from. */
        RESET("reset", "reset <folder> [unsaved=trash] [by=person|assistant]"),
        /** Moves installed Komets to the Trash. */
        KOMET_TRASH("komet-trash", "komet-trash <version> … [unopenable=accept]"),
        /** Installs a Komet that was built on this computer. */
        KOMET_INSTALL_FOLDER("komet-install-folder", "komet-install-folder <folder> [version=<version>]"),
        /** Lists the Komets that are running. */
        RUNNING("running", "running"),
        /** Asks a Komet that is running to quit. */
        QUIT("quit", "quit <process> [for=none] [signal=terminate] [threads=komet|dashboard|both|none]");

        private final String word;
        private final String usage;

        Command(String word, String usage) {
            this.word = word;
            this.usage = usage;
        }

        /**
         * The word that names the command on the command line.
         *
         * @return such as {@code copy}
         */
        String word() {
            return word;
        }

        /**
         * How the command is written, with its words.
         *
         * @return such as {@code copy <folder> <new-name>}
         */
        String usage() {
            return usage;
        }

        /**
         * The command a word names.
         *
         * @param word the first word of the command line
         * @return the command, or empty when the word names none of these
         */
        static Optional<Command> named(String word) {
            return Arrays.stream(values()).filter(command -> command.word.equals(word)).findFirst();
        }
    }

    /** The words that name the commands, for the message that lists every command. */
    static final String WORDS = Arrays.stream(Command.values()).map(Command::word).collect(Collectors.joining(", "));

    /** The answers to the window's question about memory, as the command line gives them. */
    enum Memory {
        /** Open with what the knowledge base needs, beside the Komets that are running. */
        FULL,
        /** Open with the most that fits. */
        LESS;

        static Memory of(String word) {
            return switch (word.toLowerCase(Locale.ROOT)) {
                case "full" -> FULL;
                case "less" -> LESS;
                default -> throw new IllegalArgumentException("memory=" + word + " is not understood. Write memory=full or memory=less.");
            };
        }
    }

    /** Moves folders to the Trash; the Recycle Bin on Windows. */
    @FunctionalInterface
    interface Trash {

        /**
         * Moves folders to the Trash, where the person can still restore them.
         *
         * @param paths the folders
         * @throws IOException          if one cannot be moved
         * @throws InterruptedException if the wait for the move is interrupted
         */
        void move(List<Path> paths) throws IOException, InterruptedException;
    }

    /**
     * What the commands work with: where things are, and what the person has set in the window.
     *
     * @param settings   the dashboard's settings: the knowledge-base folder, the install location, the logs
     * @param kometRoots the folders Komet versions are looked for in
     * @param pins       the Komet each knowledge base is set to open in
     * @param openAs     who Komet opens as, kept for each folder
     * @param history    when each knowledge base was last opened
     * @param heapRule   the memory rule's preferences
     * @param heapStores each folder's own memory, where the person set one
     * @param authors    what the file of authors gives
     * @param git        the git command, if one was found
     * @param machine    this machine, with the Komets running on it, given the Komets installed
     * @param trash      moves folders to the Trash
     * @param quit       how a Komet is asked to quit, and how long it is waited for
     * @param driverWait how long a Komet that was given a driver port is waited for, until its driver answers
     */
    record Context(DashboardSettings settings, List<Path> kometRoots, KometPins pins, OpenAsChoices openAs,
                   OpenHistory history, Preferences heapRule, Preferences heapStores, Authors.Reading authors,
                   Optional<RepositorySync.Git> git, Function<List<KometInstallation>, HeapSizing.Machine> machine,
                   Trash trash, KometQuit.Means quit, java.time.Duration driverWait) {

        /**
         * Copies the folders.
         *
         * @param settings   the dashboard's settings
         * @param kometRoots the folders Komet versions are looked for in
         * @param pins       the Komet each knowledge base is set to open in
         * @param openAs     who Komet opens as, kept for each folder
         * @param history    when each knowledge base was last opened
         * @param heapRule   the memory rule's preferences
         * @param heapStores each folder's own memory
         * @param authors    what the file of authors gives
         * @param git        the git command, if one was found
         * @param machine    this machine, given the Komets installed
         * @param trash      moves folders to the Trash
         * @param quit       how a Komet is asked to quit
         * @param driverWait how long a driver is waited for
         */
        Context {
            kometRoots = List.copyOf(kometRoots);
        }

        /**
         * What the window works with on this machine, for the person using it.
         *
         * @param settings the dashboard's settings
         * @return the context
         */
        static Context current(DashboardSettings settings) {
            DashboardPreferences preferences = DashboardPreferences.current();
            return new Context(settings,
                    KometInstallations.defaultRoots(Path.of(System.getProperty("user.home")), settings.installLocation()),
                    KometPins.current(), OpenAsChoices.current(), OpenHistory.current(),
                    preferences.node(DashboardPreferences.Node.HEAP), preferences.node(DashboardPreferences.Node.HEAP_STORES),
                    Authors.current(), RepositorySync.Git.find(), HeapSizing.Machine::current, Finder::trash,
                    KometQuit.Means.current(), DriverPort.PATIENCE);
        }

        /**
         * The Komets installed, newest first.
         *
         * @return the Komets
         * @throws IOException if a folder cannot be listed
         */
        List<KometInstallation> komets() throws IOException {
            return KometInstallations.find(kometRoots);
        }
    }

    /**
     * What a command line gave after the command's own word: the words that stand alone, and those of the
     * form {@code name=value} whose name the command knows.
     *
     * @param plain the words that stand alone, in their order
     * @param named each known name with its value
     */
    record Given(List<String> plain, Map<String, String> named) {

        /**
         * Copies both.
         *
         * @param plain the words that stand alone
         * @param named each known name with its value
         */
        Given {
            plain = List.copyOf(plain);
            named = Map.copyOf(named);
        }

        /**
         * Reads a command's words. A word is taken for {@code name=value} only when the command knows the
         * name, so a folder whose name contains {@code =} is still a folder.
         *
         * @param words the words after the command's own
         * @param names the names the command knows
         * @return the words
         */
        static Given of(List<String> words, String... names) {
            List<String> known = List.of(names);
            List<String> plain = new ArrayList<>();
            Map<String, String> named = new LinkedHashMap<>();
            for (String word : words) {
                int equals = word.indexOf('=');
                if (equals > 0 && known.contains(word.substring(0, equals))) {
                    named.put(word.substring(0, equals), word.substring(equals + 1));
                } else {
                    plain.add(word);
                }
            }
            return new Given(plain, named);
        }

        /**
         * The value given for a name.
         *
         * @param name the name
         * @return the value, or empty when the command line did not give one
         */
        Optional<String> value(String name) {
            return Optional.ofNullable(named.get(name));
        }
    }

    /**
     * Runs a command, if the word names one of these.
     *
     * @param word    the first word of the command line
     * @param words   the words after it
     * @param out     where the command says what it did
     * @param context what it works with
     * @return {@code false} when the word names none of these commands, and nothing was done
     * @throws IllegalArgumentException when the command is not written as it must be
     * @throws IllegalStateException    when the command is refused, so a script stops there
     * @throws Exception                when it fails
     */
    static boolean run(String word, List<String> words, PrintStream out, Context context) throws Exception {
        Optional<Command> command = Command.named(word);
        if (command.isEmpty()) {
            return false;
        }
        // What a command that changes something replies is what the dashboard did, so it goes to its log too.
        PrintStream said = DashboardLog.logging(out);
        switch (command.get()) {
            case COPY -> copy(words, said, context);
            case OPEN -> open(words, said, context);
            case TRASH -> trash(words, said, context);
            case RESET -> reset(words, said, context);
            case KOMET_TRASH -> kometTrash(words, said, context);
            case KOMET_INSTALL_FOLDER -> kometInstallFolder(words, said, context);
            case RUNNING -> running(words, out, context);
            case QUIT -> quit(words, said, context);
        }
        return true;
    }

    /** Copies a folder into a new folder beside it, as Copy to a new folder… does. */
    private static void copy(List<String> words, PrintStream out, Context context) throws IOException {
        Given given = Given.of(words, "for", "by");
        if (given.plain().size() != 2) {
            throw new IllegalArgumentException(Command.COPY.usage());
        }
        // What the copy is for makes it a trial copy, as the window's field What is it for? does.
        Optional<String> purpose = given.value("for").flatMap(RunningKomets::purpose);
        if (given.value("by").isPresent() && purpose.isEmpty()) {
            throw new IllegalArgumentException("by= says who makes a trial copy, so it needs for=<a few words>.");
        }
        boolean assistant = given.value("by").map(WindowCommands::byAssistant).orElse(false);
        KnowledgeBase store = folder(context, given.plain().getFirst());
        String name = given.plain().get(1);
        Optional<TrialCopy.Note> trial = purpose.map(words1 -> TrialCopy.made(words1, java.time.Instant.now(),
                TrialCopy.maker(context.authors(), assistant, System.getProperty("user.name")), store.name()));
        List<String> refusals = StoreCopy.refusals(store, context.machine().apply(context.komets()).running());
        if (!refusals.isEmpty()) {
            throw new IllegalStateException(Names.plain(String.join(" ", refusals)));
        }
        Optional<String> problem = StoreCopy.nameProblem(store.path(), name);
        if (problem.isPresent()) {
            throw new IllegalStateException(Names.plain(problem.get()));
        }
        Path copy = StoreCopy.copy(store.path(), name, trial);
        out.printf("Copied %s to %s, with its change sets, preferences and repositories: %s%n",
                store.name(), copy.getFileName(), copy);
        trial.ifPresent(note -> out.println(note.text(ZoneId.systemDefault())));
    }

    private static boolean byAssistant(String word) {
        return switch (word.toLowerCase(Locale.ROOT)) {
            case "assistant" -> true;
            case "person" -> false;
            default -> throw new IllegalArgumentException("by=" + word + " is not understood. Write by=person or by=assistant.");
        };
    }

    /**
     * What a launch from the command line starts: decided without starting anything, so the decision can
     * be read apart from the Komet it starts.
     *
     * @param komet   the Komet
     * @param store   the folder it opens
     * @param plan    the memory it is started with
     * @param openAs  who Komet opens as
     * @param purpose what the Komet is started for, when the command says
     * @param driver  whether Komet is started with its UI driver, on a port chosen at the launch
     */
    record Launch(KometInstallation komet, KnowledgeBase store, HeapSizing.Plan plan, OpenAs openAs,
                  Optional<String> purpose, boolean driver) {

        /**
         * The variables the launch sets, with the port of the UI driver when Komet is started with one.
         *
         * @param driverPort the port, when the launch has one
         * @return the variables
         */
        Map<String, String> environment(Optional<Integer> driverPort) {
            Map<String, String> variables = environment();
            return driverPort.map(port -> RunningKomets.withOption(variables, DriverPort.option(port))).orElse(variables);
        }

        /** The same launch with the memory it was asked to open with. */
        private Launch with(HeapSizing.Plan chosen) {
            return new Launch(komet, store, chosen, openAs, purpose, driver);
        }

        /**
         * The variables the launch sets: those that size the memory, and what the Komet is started for,
         * for a Komet whose launcher passes it on ({@link KometLauncher#takesPurpose}).
         *
         * @return the variables
         */
        Map<String, String> environment() {
            return purposeKept() ? RunningKomets.with(plan.environment(), purpose.get()) : plan.environment();
        }

        /**
         * Whether what the Komet is started for reaches its command line, where the list of the Komets
         * that are running reads it.
         *
         * @return {@code true} when the command gave some words and the Komet's launcher passes them on
         */
        boolean purposeKept() {
            return purpose.isPresent() && KometLauncher.takesPurpose(komet);
        }
    }

    /** Opens a folder in a Komet, as the Open row does. */
    private static void open(List<String> words, PrintStream out, Context context) throws IOException, InterruptedException {
        Launch launch = launch(words, context);
        // The port is asked for at the last moment, so that no other program takes it before Komet does.
        Optional<Integer> driverPort = launch.driver() ? Optional.of(DriverPort.free()) : Optional.empty();
        KometLauncher.Started started = KometLauncher.start(launch.komet(), launch.store(), launch.environment(driverPort),
                launch.openAs(), context.settings().logFolder());
        context.history().opened(KnowledgeBaseFamily.familyName(launch.store()));
        out.printf("Opening %s in Komet %s%s with %s%s%n", launch.store().name(), launch.komet().version(),
                launch.komet().builtHere() ? ", which was " + KometInstallation.BUILT_HERE_LABEL + "," : "",
                launch.plan().need().text(), launch.openAs().label().map(who -> ", as " + who).orElse(""));
        out.printf("Komet's log: %s%n", started.log());
        // The process says which row of the Running list is this Komet, to whoever started it.
        if (KometLauncher.startsAsKomet(launch.komet())) {
            out.printf("Komet's process: %d%n", started.pid());
        }
        launch.purpose().ifPresent(purpose -> out.println(launch.purposeKept() ? "Started for: " + purpose
                : "What it is started for is not kept for Komet " + launch.komet().version()
                + ", so the list of the Komets that are running shows none."));
        if (driverPort.isPresent()) {
            int port = driverPort.get();
            out.printf("UI driver port: %d%n", port);
            // A Komet that has no UI driver ignores the port, so the reply says what answers, not what was given.
            Optional<ProcessHandle> process = ProcessHandle.of(started.pid());
            DriverPort.Answer answer = DriverPort.await(port, context.driverWait(),
                    () -> process.map(ProcessHandle::isAlive).orElse(false));
            out.println(DriverPort.said(answer, port, context.driverWait(), launch.komet().version()));
        }
    }

    /**
     * Decides what {@code open} starts, with every refusal the window makes and the ones a command needs
     * because it asks nothing.
     *
     * @param words   the words after {@code open}
     * @param context what the command works with
     * @return what to start
     * @throws IOException           if the folder or the Komets cannot be read
     * @throws IllegalStateException when the launch is refused
     */
    static Launch launch(List<String> words, Context context) throws IOException {
        Given given = Given.of(words, "komet", "assistant", "memory", "for");
        // The folder comes first; the one word that may follow it is driver.
        boolean driver = given.plain().size() == 2 && given.plain().get(1).equals(DRIVER);
        if (given.plain().isEmpty() || given.plain().size() > 2 || (given.plain().size() == 2 && !driver)) {
            throw new IllegalArgumentException(Command.OPEN.usage());
        }
        Optional<String> purpose = given.value("for").flatMap(RunningKomets::purpose);
        KnowledgeBase store = folder(context, given.plain().getFirst());
        String shown = store.name();
        if (!store.kind().opensInKomet()) {
            throw new IllegalStateException(shown + " is not a knowledge base that Komet opens.");
        }
        List<KometInstallation> komets = context.komets();
        HeapSizing.Machine machine = context.machine().apply(komets);
        // The window leaves this to Komet, which says so in a dialog of its own; a command has nobody to read one.
        Path path = store.path().toAbsolutePath().normalize();
        Optional<HeapSizing.Running> holder = machine.running().stream()
                .filter(running -> running.store().map(open -> open.toAbsolutePath().normalize()).filter(path::equals).isPresent())
                .findFirst();
        if (holder.isPresent() || StoreLock.openInKomet(store.path())) {
            throw new IllegalStateException(shown + " is open in Komet" + holder.map(running -> ", process " + running.pid()).orElse("")
                    + ". A folder is open in one Komet at a time.");
        }
        KometInstallation komet = komet(given.value("komet"), komets, store, context);
        if (driver && !KometLauncher.takesOptions(komet)) {
            throw new IllegalStateException("Komet " + komet.version() + " takes no option from the dashboard, so it"
                    + " cannot be given the port of a UI driver.");
        }
        OpenAs openAs = given.value("assistant")
                .map(word -> OpenAs.of(context.authors(), assistant(word)))
                .orElseGet(() -> context.openAs().openAs(context.authors(), store.path()));
        HeapSizing.Plan plan = HeapSizing.plan(HeapSizing.Rule.read(context.heapRule()), store, HeapSizing.dataBytes(store),
                HeapSizing.override(context.heapStores(), store), komet, machine);
        Optional<HeapSizing.Question> question = HeapSizing.question(store, komet, plan);
        if (question.isEmpty()) {
            return new Launch(komet, store, plan, openAs, purpose, driver);
        }
        HeapSizing.Question asked = question.get();
        Optional<Memory> answer = given.value("memory").map(Memory::of);
        if (answer.filter(Memory.FULL::equals).isPresent() && asked.full().isPresent()) {
            return new Launch(komet, store, plan, openAs, purpose, driver);
        }
        if (answer.filter(Memory.LESS::equals).isPresent() && asked.reduced().isPresent()) {
            return new Launch(komet, store, plan, openAs, purpose, driver).with(plan.with(asked.reduced().get()));
        }
        List<String> ways = new ArrayList<>();
        asked.full().ifPresent(need -> ways.add("memory=full opens it with " + HeapSizing.gb(need.total()) + " all the same"));
        asked.reduced().ifPresent(need -> ways.add("memory=less opens it with " + HeapSizing.gb(need.total())));
        throw new IllegalStateException(asked.header() + "\n" + asked.content() + "\n"
                + (ways.isEmpty() ? "It cannot be opened on this machine as it is."
                : "Added to the command, " + String.join(", and ", ways) + "."));
    }

    /** The word that starts Komet with its UI driver (decision 25, addition 5). */
    static final String DRIVER = "driver";

    /** The Komet a launch uses: the one the command names, else the one the knowledge base is set to, else the latest. */
    private static KometInstallation komet(Optional<String> named, List<KometInstallation> komets, KnowledgeBase store,
                                           Context context) {
        String shown = store.name();
        if (named.isPresent()) {
            String version = named.get();
            KometInstallation komet = komets.stream().filter(candidate -> candidate.version().equals(version)).findFirst()
                    .orElseThrow(() -> new IllegalStateException("Komet " + version + " is not installed. Installed: "
                            + (komets.isEmpty() ? "none" : komets.stream().map(KometInstallation::version)
                            .collect(Collectors.joining(", "))) + "."));
            if (!LauncherChoice.reads(komet, store)) {
                throw new IllegalStateException("Komet " + komet.version() + " cannot open " + shown
                        + LauncherChoice.requirement(store).map(need -> ", which needs " + need).orElse("") + ".");
            }
            return komet;
        }
        Optional<KometInstallation> chosen = LauncherChoice.choose(komets, store,
                context.pins().of(KnowledgeBaseFamily.familyName(store)));
        if (chosen.isPresent()) {
            return chosen.get();
        }
        // A Komet built on this computer is never the latest, so it opens a folder only when it is named.
        Optional<KometInstallation> builtHere = komets.stream()
                .filter(candidate -> candidate.builtHere() && LauncherChoice.reads(candidate, store)).findFirst();
        throw new IllegalStateException("No Komet from a release is installed that opens " + shown
                + LauncherChoice.requirement(store).map(need -> ", which needs " + need).orElse("") + "."
                + builtHere.map(komet -> " " + komet.label() + ", opens it: add komet=" + komet.version() + ".").orElse(""));
    }

    private static OpenAs.Assistant assistant(String word) {
        return switch (word.toLowerCase(Locale.ROOT)) {
            case "yes" -> OpenAs.Assistant.NAMED;
            case "no" -> OpenAs.Assistant.NONE;
            default -> throw new IllegalArgumentException("assistant=" + word + " is not understood. Write assistant=yes or assistant=no.");
        };
    }

    /** Moves folders of knowledge bases to the Trash, as Move to Trash… does. */
    private static void trash(List<String> words, PrintStream out, Context context) throws IOException, InterruptedException {
        Given given = Given.of(words, "unsaved");
        if (given.plain().isEmpty()) {
            throw new IllegalArgumentException(Command.TRASH.usage());
        }
        given.value("unsaved").filter(word -> !word.equalsIgnoreCase("trash")).ifPresent(word -> {
            throw new IllegalArgumentException("unsaved=" + word + " is not understood. Write unsaved=trash.");
        });
        List<KnowledgeBase> stores = new ArrayList<>();
        for (String word : given.plain()) {
            stores.add(folder(context, word));
        }
        List<String> open = stores.stream().filter(store -> StoreLock.openInKomet(store.path()))
                .map(StoreLock::refusal).map(Names::plain).toList();
        if (!open.isEmpty()) {
            throw new IllegalStateException(String.join(" ", open));
        }
        Map<KnowledgeBase, UnsavedWork.Report> reports = new LinkedHashMap<>();
        stores.forEach(store -> reports.put(store, UnsavedWork.of(context.git(), store.path())));
        boolean unsaved = reports.values().stream().anyMatch(report -> !report.saved());
        if (unsaved && given.value("unsaved").isEmpty()) {
            throw new IllegalStateException(Names.plain(UnsavedWork.trashText(reports)) + "\n"
                    + "Nothing was moved. Added to the command, unsaved=trash moves "
                    + (stores.size() == 1 ? "the folder" : "the folders") + " all the same.");
        }
        List<Path> paths = stores.stream().map(KnowledgeBase::path).toList();
        context.trash().move(paths);
        out.printf("Moved %s to the %s. You can restore %s from there if you need to.%n",
                stores.stream().map(store -> store.name()).collect(Collectors.joining(", ")),
                Finder.trashName(), stores.size() == 1 ? "it" : "them");
    }

    /**
     * Resets a trial copy, as Reset… does: a new copy of the folder it was copied from takes its place, and
     * the folder as it was moves to the Trash ({@link StoreReset}).
     */
    private static void reset(List<String> words, PrintStream out, Context context) throws IOException, InterruptedException {
        Given given = Given.of(words, "unsaved", "by");
        if (given.plain().size() != 1) {
            throw new IllegalArgumentException(Command.RESET.usage());
        }
        given.value("unsaved").filter(word -> !word.equalsIgnoreCase("trash")).ifPresent(word -> {
            throw new IllegalArgumentException("unsaved=" + word + " is not understood. Write unsaved=trash.");
        });
        boolean assistant = given.value("by").map(WindowCommands::byAssistant).orElse(false);
        KnowledgeBase copy = folder(context, given.plain().getFirst());
        Optional<TrialCopy.Note> note = TrialCopy.read(copy.path());
        List<String> refusals = StoreReset.refusals(copy, note, context.machine().apply(context.komets()).running());
        if (!refusals.isEmpty()) {
            throw new IllegalStateException(Names.plain(String.join(" ", refusals)));
        }
        Path from = StoreReset.source(copy.path(), note.get()).orElseThrow();
        String source = from.getFileName().toString();
        // What the copy has that the folder it was copied from has too is not at stake: the new copy has it.
        UnsavedWork.Report since = UnsavedWork.since(context.git(), copy.path(), from);
        if (!since.saved() && given.value("unsaved").isEmpty()) {
            throw new IllegalStateException(Names.plain(StoreReset.text(copy.name(), source, since)) + "\n"
                    + "Nothing was changed. Added to the command, unsaved=trash resets the folder all the same.");
        }
        Path fresh = StoreReset.reset(copy.path(), note.get(), java.time.Instant.now(),
                TrialCopy.maker(context.authors(), assistant, System.getProperty("user.name")), context.trash());
        out.printf("Reset %s: a new copy of %s has its name, and the folder as it was is in the %s, where you can"
                + " restore it if you need to: %s%n", copy.name(), source, Finder.trashName(), fresh);
        TrialCopy.read(fresh).ifPresent(made -> out.println(made.text(ZoneId.systemDefault())));
    }

    /** Moves installed Komets to the Trash, as the Komet tab's Move to Trash… does. */
    private static void kometTrash(List<String> words, PrintStream out, Context context) throws IOException, InterruptedException {
        Given given = Given.of(words, "unopenable");
        if (given.plain().isEmpty()) {
            throw new IllegalArgumentException(Command.KOMET_TRASH.usage());
        }
        given.value("unopenable").filter(word -> !word.equalsIgnoreCase("accept")).ifPresent(word -> {
            throw new IllegalArgumentException("unopenable=" + word + " is not understood. Write unopenable=accept.");
        });
        List<KometInstallation> komets = context.komets();
        List<KometInstallation> removing = new ArrayList<>();
        for (String version : given.plain()) {
            List<KometInstallation> matches = komets.stream().filter(komet -> komet.version().equals(version)).toList();
            if (matches.isEmpty()) {
                throw new IllegalStateException("Komet " + version + " is not installed. Installed: "
                        + (komets.isEmpty() ? "none" : komets.stream().map(KometInstallation::version)
                        .collect(Collectors.joining(", "))) + ".");
            }
            if (matches.size() > 1) {
                throw new IllegalStateException("Komet " + version + " is installed " + matches.size() + " times: "
                        + matches.stream().map(komet -> komet.bundle().toString()).collect(Collectors.joining(", "))
                        + ". Move the one you mean to the " + Finder.trashName() + " in the window.");
            }
            removing.add(matches.getFirst());
        }
        List<String> running = removing.stream().filter(KometRemoval::running)
                .map(komet -> "Komet " + komet.version() + " is running. Quit it, then try again.").toList();
        if (!running.isEmpty()) {
            throw new IllegalStateException(String.join(" ", running));
        }
        List<KnowledgeBase> stranded = KometRemoval.stranded(komets, removing, KnowledgeBaseScanner.scan(context.settings().solor()));
        if (!stranded.isEmpty() && given.value("unopenable").isEmpty()) {
            throw new IllegalStateException("After this, no installed Komet can open "
                    + stranded.stream().map(store -> store.name()).collect(Collectors.joining(", "))
                    + ". Keep the Komet they need, or install a newer one first. Nothing was moved."
                    + " Added to the command, unopenable=accept moves " + (removing.size() == 1 ? "it" : "them") + " all the same.");
        }
        List<String> set = removing.stream().flatMap(komet -> setTo(komet.version(), context).stream()).distinct().toList();
        context.trash().move(removing.stream().map(KometInstallation::bundle).toList());
        out.printf("Moved %s to the %s. Your knowledge bases are not changed. You can restore a Komet from there if you need it.%n",
                removing.stream().map(komet -> "Komet " + komet.version()).collect(Collectors.joining(", ")), Finder.trashName());
        if (!set.isEmpty()) {
            out.printf("%s %s set to open in %s. After this, %s in the latest Komet.%n", String.join(", ", set),
                    set.size() == 1 ? "is" : "are", removing.size() == 1 ? "this Komet" : "one of these Komets",
                    set.size() == 1 ? "it opens" : "they open");
        }
    }

    /** The knowledge bases set to open in a Komet version, by their names. */
    private static List<String> setTo(String version, Context context) {
        try {
            return KnowledgeBaseFamily.managed(KnowledgeBaseScanner.scan(context.settings().solor())).stream()
                    .filter(family -> context.pins().of(family.name()).filter(version::equals).isPresent())
                    .map(KnowledgeBaseFamily::displayName).toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    /** Installs a Komet that was built on this computer, as Install from a folder… does. */
    private static void kometInstallFolder(List<String> words, PrintStream out, Context context)
            throws IOException, InterruptedException {
        Given given = Given.of(words, "version");
        if (given.plain().size() != 1) {
            throw new IllegalArgumentException(Command.KOMET_INSTALL_FOLDER.usage());
        }
        KometInstallation installed;
        try {
            installed = KometInstaller.installFolder(Path.of(given.plain().getFirst()), given.value("version"),
                    context.settings().installLocation(), out::println);
        } catch (IOException e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
        out.printf("Installed %s: %s%n", installed.label(), installed.executable());
        out.printf("A knowledge base opens in it only when it is chosen: in the window's Open row, or with open <folder> komet=%s%n",
                installed.version());
    }

    /**
     * Lists the Komets that are running, as the window's Running list does: made from the computer's list of
     * processes, so it shows a Komet whoever started it.
     */
    private static void running(List<String> words, PrintStream out, Context context) throws IOException {
        if (!words.isEmpty()) {
            throw new IllegalArgumentException(Command.RUNNING.usage() + " takes no other word.");
        }
        RunningKomets.lines(RunningKomets.current(context.komets()), context.settings().solor(), ZoneId.systemDefault(),
                DriverPort::answers).forEach(out::println);
    }

    /** The word that answers for a Komet that was started with no words for what it is for. */
    static final String NO_PURPOSE = "none";

    /**
     * Asks a Komet of the Running list to quit, as the row's Quit… does, and waits for it to end. The Komet is
     * named by its process, which {@code open} gives in its reply and {@code running} in each line. The
     * window asks before it quits a Komet. A command asks nothing, so it refuses a Komet that was started
     * with no words for what it is for, which may be a person's own, until the command line answers.
     *
     * <p>For a Komet that is still running after the wait, the window asks whether to send the terminate
     * signal, with a stack trace of Komet's threads first (KEC, 2026-12-04; IKE-Network/ike-issues#1438).
     * The command refuses, and its refusal contains the words that answer: {@code signal=terminate}, and
     * {@code threads=} with the place the stack trace goes.
     */
    private static void quit(List<String> words, PrintStream out, Context context) throws IOException, InterruptedException {
        Given given = Given.of(words, "for", "signal", "threads");
        if (given.plain().size() != 1) {
            throw new IllegalArgumentException(Command.QUIT.usage());
        }
        given.value("for").filter(word -> !word.equalsIgnoreCase(NO_PURPOSE)).ifPresent(word -> {
            throw new IllegalArgumentException("for=" + word + " is not understood. Write for=" + NO_PURPOSE + ".");
        });
        given.value("signal").filter(word -> !word.equalsIgnoreCase(TERMINATE)).ifPresent(word -> {
            throw new IllegalArgumentException("signal=" + word + " is not understood. Write signal=" + TERMINATE + ".");
        });
        boolean signal = given.value("signal").isPresent();
        Optional<KometThreads.Where> threads = given.value("threads").map(KometThreads.Where::of);
        if (threads.isPresent() && !signal) {
            throw new IllegalArgumentException("threads= goes with signal=" + TERMINATE
                    + ". It says where Komet's threads are written before the signal.");
        }
        long pid;
        try {
            pid = Long.parseLong(given.plain().getFirst());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(Command.QUIT.usage() + ". The process is the number that running prints.");
        }
        Path solor = context.settings().solor();
        RunningKomets.Row row = RunningKomets.current(context.komets()).stream().filter(running -> running.pid() == pid)
                .findFirst().orElseThrow(() -> new IllegalStateException("Process " + pid
                        + " is not a Komet that is running. The command running lists the Komets that are."));
        String folder = row.folderText(solor);
        if (row.purpose().isEmpty() && given.value("for").isEmpty()) {
            throw new IllegalStateException(row.line(folder, ZoneId.systemDefault()) + "\n"
                    + "This Komet was started with no words for what it is for, so it may be a person's own."
                    + " It was not asked to quit. Added to the command, for=" + NO_PURPOSE + " asks it all the same.");
        }
        KometQuit.Outcome outcome = KometQuit.quit(row, folder, context.quit());
        switch (outcome.state()) {
            case ENDED -> out.println(outcome.text());
            case REFUSED -> throw new IllegalStateException(outcome.text());
            case STILL_RUNNING, NOT_ASKED -> {
                if (!signal) {
                    // Where the window asks about the signal, the refusal has the words that answer.
                    throw new IllegalStateException(outcome.text() + " " + KometQuit.NOTHING_MORE + "\n" + KometQuit.signalOffer());
                }
                out.println(outcome.text());
                KometQuit.Outcome end = KometQuit.terminate(row, folder, threads.orElse(KometThreads.Where.NONE),
                        context.settings().logFolder(), context.quit());
                if (end.state() != KometQuit.State.ENDED) {
                    throw new IllegalStateException(end.text());
                }
                out.println(end.text());
            }
        }
    }

    /** The word that has {@code quit} send the terminate signal to a Komet that is still running after the wait. */
    static final String TERMINATE = "terminate";

    /**
     * The folder of the knowledge-base folder a word names: by its name there, or by its path.
     *
     * @param context what the command works with
     * @param word    the name or the path
     * @return the folder, as the dashboard reads it
     * @throws IOException           if it cannot be read
     * @throws IllegalStateException when the word names no folder of the knowledge-base folder
     */
    static KnowledgeBase folder(Context context, String word) throws IOException {
        Path solor = context.settings().solor().toAbsolutePath().normalize();
        Path named = solor.resolve(word).toAbsolutePath().normalize();
        if (!solor.equals(named.getParent()) || !Files.isDirectory(named)) {
            throw new IllegalStateException(word + " is no folder in " + solor + ".");
        }
        return KnowledgeBaseScanner.inspect(named);
    }
}
