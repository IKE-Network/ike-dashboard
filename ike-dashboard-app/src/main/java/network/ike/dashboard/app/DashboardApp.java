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

import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.MenuItem;
import javafx.scene.image.Image;
import javafx.scene.layout.BorderPane;
import javafx.stage.Stage;
import network.ike.dashboard.download.Credentials;
import network.ike.dashboard.download.RepositoryHttpClients;
import network.ike.desktop.BuildInfo;
import network.ike.desktop.DesktopApp;
import network.ike.desktop.HelpPage;
import network.ike.desktop.StandardMenus;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.prefs.Preferences;

/**
 * The IKE Dashboard: one window, in its own process, that lists the knowledge bases in
 * {@code ~/Solor} and those Nexus has, asks Nexus whether newer builds exist, and opens any of them
 * in an installed Komet as an independent process. Its design is the {@code dev-ike-dashboard} topic
 * in {@code ike-lab-documents}.
 *
 * <p>It uses the network whenever it can and fails gracefully without it (decision 14): what needs the
 * network, Nexus and the remotes of the repositories inside stores, is checked on start and every
 * {@link #REFRESH_INTERVAL} after; a check that fails keeps what the last one found, shown as of
 * then. Each of those checks first reads {@code ~/Solor} and the installed Komets again, as Refresh does,
 * so a notice never outlasts a change made outside the window by more than that interval.
 */
public final class DashboardApp extends Application {


    /**
     * How often the dashboard refreshes by itself while it runs: {@code ~/Solor} and the installed Komets
     * read again, then everything that needs the network.
     */
    static final Duration REFRESH_INTERVAL = Duration.ofHours(1);

    /** How often the Komets that are running are read again from the computer's list of processes. */
    static final Duration RUNNING_INTERVAL = Duration.ofSeconds(5);

    /** Transfers under way at once; the next waits its turn, saying so. */
    static final int TRANSFERS_AT_ONCE = 3;

    /** {@link DashboardPreferences.Key#KOMET_OPENS} when the Komet tab opens a gRPC service. */
    static final String SERVICE_OPENS = "grpc";

    /** {@link DashboardPreferences.Key#KOMET_OPENS} when the Komet tab opens a knowledge base. */
    static final String KNOWLEDGE_BASE_OPENS = "knowledge-base";

    /**
     * Reading {@code ~/Solor} and the installed Komets, and every check that needs the network, in order.
     * Its own thread, so Refresh and the hourly check never wait behind a transfer.
     */
    private final ExecutorService checks = Executors.newSingleThreadExecutor(daemon("ike-dashboard-checks"));
    /** Downloads, upgrades, reinstalls and installs, {@value #TRANSFERS_AT_ONCE} at a time. */
    private final ExecutorService transfers = Executors.newFixedThreadPool(TRANSFERS_AT_ONCE, daemon("ike-dashboard-transfer"));
    /** Quick changes to stores and to the dashboard itself: restore, move to the Trash, clean up, move. */
    private final ExecutorService files = Executors.newSingleThreadExecutor(daemon("ike-dashboard-files"));
    /** Maven, for a new knowledge base: its draft, its creation, its build. One at a time; the form waits on it. */
    private final ExecutorService maven = Executors.newSingleThreadExecutor(daemon("ike-dashboard-maven"));
    /** The Maven run under way, which Cancel stops. */
    private volatile java.util.concurrent.Future<?> mavenRun;
    private final ScheduledExecutorService clock = Executors.newSingleThreadScheduledExecutor(daemon("ike-dashboard-clock"));
    /**
     * One upgrade's check in Komet at a time: each runs a Komet with the store's heap, and two side by side
     * could take more memory than the machine has.
     */
    private final Semaphore kometCheck = new Semaphore(1);
    /** Stores an upgrade, reinstall, restore, move to the Trash or download is changing; a second is refused. */
    private final Set<Path> busy = ConcurrentHashMap.newKeySet();
    /** Stores still being written into the knowledge-base folder, which a scan leaves out. */
    private final Set<Path> arriving = ConcurrentHashMap.newKeySet();
    /** Transfers submitted and not yet ended, waiting or running. */
    private final AtomicInteger pendingTransfers = new AtomicInteger();
    private final Optional<RepositorySync.Git> git = RepositorySync.Git.find();
    private final Map<Path, Notice.Freshness> remoteChecked = new ConcurrentHashMap<>();
    private volatile Instant nexusChecked;
    private final Map<String, BuildStatus> lastStatuses = new ConcurrentHashMap<>();
    private DashboardSettings settings;
    private OpenHistory history;
    private Preferences heapPreferences;
    private Preferences heapStores;
    private DashboardPreferences servicePreferences;
    /** The tinkar-service the IKE Service tab started, running or ended; one at a time. */
    private volatile ServiceRun serviceRun;
    /** Whether a tinkar-service build is downloading from Nexus; one at a time. */
    private final java.util.concurrent.atomic.AtomicBoolean serviceDownloading = new java.util.concurrent.atomic.AtomicBoolean();
    /** What serves Komet Web, while it is served; one at a time. */
    private volatile KometWebServer kometWebServer;
    /** Whether a Komet Web build is downloading from Nexus; one at a time. */
    private final java.util.concurrent.atomic.AtomicBoolean kometWebDownloading = new java.util.concurrent.atomic.AtomicBoolean();
    /** Who each folder is opened as; a request from a link reads the same choice as the Open button. */
    private OpenAsChoices openAsChoices = OpenAsChoices.NONE;

    /** How long Komet release notes are kept before GitHub is asked again. */
    private static final java.time.Duration NOTES_AGE = java.time.Duration.ofMinutes(10);
    private volatile Instant notesFetched;
    private volatile List<KometInstallation> komets = List.of();
    /** The Komets that are running, as the window last showed them; read and written on the clock's thread. */
    private List<RunningKomets.Row> runningShown;
    private Set<Integer> silentShown = Set.of();
    private final Set<Long> driversAnswered = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Map<Path, Long> dataBytes = new ConcurrentHashMap<>();
    private DashboardView view;
    private volatile String selectAfterRefresh;
    /** A project just created, which the Projects tab shows once it has been read. */
    private volatile Path showProjectAfterRefresh;
    private Optional<SelfUpdate.Placement> placement = Optional.empty();

    /** Creates the application; JavaFX instantiates it. */
    public DashboardApp() {
    }

    /**
     * Starts the dashboard.
     *
     * @param args the command line, passed to JavaFX
     */
    public static void main(String[] args) {
        launch(DashboardApp.class, args);
    }

    /**
     * The window's icon, the IKE pill of the brand guide, at the sizes Windows and Linux choose from;
     * macOS shows the application bundle's icon instead. Rendered by {@code src/main/icons/render-icons.sh}.
     *
     * @return the icon, smallest first
     */
    static List<Image> icons() {
        List<Image> icons = new ArrayList<>();
        for (int pixels : new int[] {16, 32, 48, 64, 128, 256}) {
            try (InputStream png = DashboardApp.class.getResourceAsStream("icon-" + pixels + ".png")) {
                icons.add(new Image(png));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return icons;
    }

    /**
     * The dashboard as the standard menus of IKE's desktop applications know it: its name and icon, and the
     * version its launcher was given, which the About box shows. It has no getting-started page, so Help has
     * no Getting started; About the IKE Network, which every IKE application's Help has, opens the network's
     * site. It has no Settings… of its own, and Quit closes its window as the window's close button does.
     *
     * @param open how the dashboard opens a page in the person's browser
     * @return the application
     */
    static DesktopApp desktopApp(Consumer<URI> open) {
        return desktopApp(open, List::of);
    }

    /**
     * The dashboard as the standard menus know it, taking problem reports: Help has Report a Problem… and
     * Reported Problems, for reports about the dashboard or about Komet, which say which Komets are installed.
     *
     * @param open   how the dashboard opens a page in the person's browser
     * @param komets the Komets installed, as the dashboard last read them
     * @return the application
     */
    static DesktopApp desktopApp(Consumer<URI> open, java.util.function.Supplier<List<KometInstallation>> komets) {
        return DesktopApp.of("IKE Dashboard", BuildInfo.ofApplication())
                .withIcons(icons())
                .withOpen(open)
                .withProblemReports(DashboardReports.settings(komets));
    }

    /**
     * The dashboard's help book, written in ike-user-guide and carried as one page that opens in the person's
     * browser from a copy on their computer, with no network (IKE-Network/ike-issues#1470).
     */
    static final HelpPage HELP_BOOK = HelpPage.of("Using the IKE Dashboard", "ike-dashboard");

    /**
     * Puts the window's content under the menu bar every IKE desktop application has: File, Edit, Window
     * and Help, whose first command opens the dashboard's help book. On macOS the menus are in the screen's
     * menu bar, with About and Quit in the app menu named after the dashboard; on Windows and Linux they are
     * at the top of the window.
     *
     * @param stage   the window
     * @param app     the dashboard, from {@link #desktopApp}
     * @param content what the window shows
     * @return the root of the window's scene
     */
    static BorderPane underMenuBar(Stage stage, DesktopApp app, Node content) {
        return underMenuBar(stage, app, content, List.of());
    }

    /**
     * Puts the window's content under the menu bar, with the dashboard's own settings in File, after Close
     * Window: Sign in to Nexus… (IKE-Network/ike-issues#1484).
     *
     * @param stage    the window
     * @param app      the dashboard, from {@link #desktopApp}
     * @param content  what the window shows
     * @param settings the dashboard's settings items
     * @return the root of the window's scene
     */
    static BorderPane underMenuBar(Stage stage, DesktopApp app, Node content, List<MenuItem> settings) {
        BorderPane window = new BorderPane(content);
        window.setTop(StandardMenus.menuBar(stage, app)
                .settingsItems(settings)
                .helpItems(HELP_BOOK.command(app).stream().toList())
                .build());
        return window;
    }

    /** The File command that opens the window asking for the Nexus login. */
    static final String SIGN_IN_COMMAND = "Sign in to Nexus…";

    private static ThreadFactory daemon(String name) {
        AtomicInteger made = new AtomicInteger();
        return runnable -> {
            int number = made.incrementAndGet();
            Thread thread = new Thread(runnable, number == 1 ? name : name + "-" + number);
            thread.setDaemon(true);
            return thread;
        };
    }

    /** The dashboard's window, once shown. */
    private Stage stage;

    /** What the last check found wrong with the Nexus login, if anything. */
    private volatile Optional<NexusLogin.Problem> loginProblem = Optional.empty();

    @Override
    public void start(Stage stage) {
        settings = DashboardSettings.current();
        // The dashboard's own log: what the window does and what goes wrong (IKE-Network/ike-issues#1438).
        DashboardLog.start(settings.logFolder(), DashboardLog.WINDOW);
        DashboardLog.info("The window opened, on Java " + Runtime.version() + ".");
        Thread.UncaughtExceptionHandler before = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, thrown) -> {
            DashboardLog.error("Something went wrong in the thread " + thread.getName() + ".", thrown);
            if (before != null) {
                before.uncaughtException(thread, thrown);
            } else {
                thrown.printStackTrace();
            }
        });
        history = OpenHistory.current();
        DashboardPreferences preferences = DashboardPreferences.current();
        heapPreferences = preferences.node(DashboardPreferences.Node.HEAP);
        heapStores = preferences.node(DashboardPreferences.Node.HEAP_STORES);
        openAsChoices = new OpenAsChoices(preferences.node(DashboardPreferences.Node.OPEN_AS));
        view = new DashboardView();
        view.setDeveloperOptions(preferences.getBoolean(DashboardPreferences.Key.DEVELOPER_OPTIONS).orElse(false));
        view.setOnDeveloperOptions(on -> {
            preferences.putBoolean(DashboardPreferences.Key.DEVELOPER_OPTIONS, on);
            view.setDeveloperOptions(on);
        });
        view.setCollections(settings.collections());
        view.setLastOpened(history::lastOpened);
        view.setAuthors(Authors::current);
        view.setSortRecent(preferences.getBoolean(DashboardPreferences.Key.SORT_RECENT).orElse(false));
        view.setOnSortChange(recent -> preferences.putBoolean(DashboardPreferences.Key.SORT_RECENT, recent));
        view.setOnRefresh(this::refresh);
        view.setOnOpen(this::open);
        // The Komet tab opens a knowledge base or a gRPC service (IKE-Network/ike-issues#1488), kept between runs.
        view.setKometOpens(preferences.get(DashboardPreferences.Key.KOMET_OPENS).filter(SERVICE_OPENS::equals).isPresent(),
                preferences.get(DashboardPreferences.Key.KOMET_GRPC_HOST).orElse(KometService.DEFAULT_HOST),
                preferences.get(DashboardPreferences.Key.KOMET_GRPC_PORT).orElse(String.valueOf(KometService.DEFAULT_PORT)));
        view.setOnOpensServiceChange(service -> preferences.put(DashboardPreferences.Key.KOMET_OPENS,
                service ? SERVICE_OPENS : KNOWLEDGE_BASE_OPENS));
        view.setOnOpenService((komet, service) -> {
            preferences.put(DashboardPreferences.Key.KOMET_GRPC_HOST, service.host());
            preferences.put(DashboardPreferences.Key.KOMET_GRPC_PORT, String.valueOf(service.port()));
            openService(komet, service);
        });
        view.setHeapPlanner((komet, knowledgeBase) -> Optional.of(heapPlan(komet, knowledgeBase)));
        view.setOnEditHeap(this::editHeap);
        view.browser().setHeapRule(HeapSizing.Rule.read(heapPreferences));
        view.setOnDownload(this::download);
        view.setOnTrash(this::trash);
        view.setOnTrashKomets(this::trashKomets);
        view.setUnsavedWork(copy -> UnsavedWork.of(git, copy.path()));
        view.setWorkSinceCopied((copy, source) -> UnsavedWork.since(git, copy.path(), source));
        view.setOnOpenLink(uri -> getHostServices().showDocument(uri.toString()));
        view.setKometPins(KometPins.current());
        view.setOpenAsChoices(openAsChoices);
        view.setOnBrowse(this::loadCatalog);
        view.setOnRepositoryRemote(this::repositoryRemote);
        view.setOnRepositorySend(this::repositorySend);
        NewKnowledgeBaseForm form = view.newKnowledgeBase();
        form.setProjectsFolder(settings.projects());
        form.setPrerequisites(KnowledgeBaseCreation.prerequisites().missing());
        form.setOnDraft(this::draftKnowledgeBase);
        form.setOnCreate(this::createKnowledgeBase);
        form.setOnCancel(() -> Optional.ofNullable(mavenRun).ifPresent(run -> run.cancel(true)));
        ProjectsPane projects = view.projects();
        projects.setOnBuild(this::buildProject);
        projects.setOnRemote(this::remoteProject);
        projects.setOnNewWorkingSet(this::newWorkingSet);
        projects.setOnMember(this::changeMember);
        projects.setOnReveal(path -> run(() -> Finder.reveal(path), "Could not show " + Names.of(path)));
        projects.setOnCancel(() -> Optional.ofNullable(mavenRun).ifPresent(run -> run.cancel(true)));
        view.setOnInstallKomet(this::installKomet);
        view.setOnDownloadService(offer -> downloadService(offer, Optional.empty()));
        view.setOnDownloadKometWeb(offer -> downloadKometWeb(offer, java.util.OptionalInt.empty()));
        view.setOnInstallKometFolder(this::installKometFolder);
        view.setOnUpgrade(this::upgrade);
        view.setOnReinstall(this::reinstall);
        view.setOnCopy(this::copyStore);
        view.setOnMarkTrialCopy(this::markTrialCopy);
        view.setOnReset(this::resetStore);
        view.setOnQuitKomet(this::quitKomet);
        view.setOnUpdateDashboard(this::updateDashboard);
        view.setOnMoveDashboard(this::moveDashboard);
        view.setOnSignIn(this::signIn);
        view.setOnReveal(path -> run(() -> Finder.reveal(path), "Could not show " + Names.of(path)));
        view.setOnOpenFile(path -> run(() -> Finder.open(path), "Could not open " + Names.of(path)));
        NoticeDismissals dismissals = NoticeDismissals.current();
        view.setDismissed(dismissals::dismissed);
        view.setOnDismiss(dismissals::dismiss);
        view.setOnRestore(dismissals::restore);
        KnownKnowledgeBases known = KnownKnowledgeBases.current();
        view.setKnownKnowledgeBases((onNexus, here) -> known.record(onNexus, here, Instant.now()));
        view.browser().setOnCollections(chosen -> {
            // Kept as the preference names them, so the next start reads the same choice.
            String named = String.join(",", chosen);
            preferences.put(DashboardPreferences.Key.COLLECTIONS, named);
            view.setCollections(DashboardSettings.collections(named));
        });
        wireService(preferences);
        wireKometWeb(preferences);
        stage.setTitle("IKE Dashboard");
        stage.getIcons().setAll(icons());
        DesktopApp dashboard = desktopApp(page -> getHostServices().showDocument(page.toString()), () -> komets);
        this.stage = stage;
        MenuItem signIn = new MenuItem(SIGN_IN_COMMAND);
        signIn.setOnAction(event -> signIn());
        stage.setScene(new Scene(underMenuBar(stage, dashboard, view, List.of(signIn)), 1080, 640));
        stage.show();
        placement = SelfUpdate.running().map(running -> SelfUpdate.place(running, Path.of(System.getProperty("user.home"))));
        view.setDashboard(placement.map(where -> new SelfUpdate.State(where, Optional.empty())));
        placement.ifPresent(where -> files.submit(() -> {
            try {
                SelfUpdate.cleanUp(where);
            } catch (IOException e) {
                Platform.runLater(() -> view.setMessage("Could not remove what the last update left in " + where.work()
                        + ": " + e.getMessage()));
            }
        }));
        refresh();
        // The whole refresh, not the network alone: what changed on disk outside the window since the last
        // one would otherwise keep its notices until Refresh was clicked (KEC, 2026-11-12).
        long interval = REFRESH_INTERVAL.toMinutes();
        clock.scheduleAtFixedRate(() -> Platform.runLater(this::refresh), interval, interval, TimeUnit.MINUTES);
        // A Komet starts and quits outside the window, so the Running list is read again every few seconds.
        clock.scheduleWithFixedDelay(this::readRunning, 0, RUNNING_INTERVAL.toSeconds(), TimeUnit.SECONDS);
    }

    /**
     * Reads the Komets that are running, on the clock's thread, and shows them when they are not the ones
     * shown: a Komet started or quit, or a Komet was installed that gives a running one its version.
     */
    private void readRunning() {
        try {
            List<RunningKomets.Row> rows = RunningKomets.current(komets);
            // A driver that has answered once is not asked again: it listens for as long as its Komet runs.
            driversAnswered.retainAll(rows.stream().map(RunningKomets.Row::pid).toList());
            Set<Integer> silent = new java.util.HashSet<>();
            for (RunningKomets.Row row : rows) {
                if (row.driverPort().isPresent() && !driversAnswered.contains(row.pid())) {
                    if (DriverPort.answers(row.driverPort().get())) {
                        driversAnswered.add(row.pid());
                    } else {
                        silent.add(row.driverPort().get());
                    }
                }
            }
            if (!rows.equals(runningShown) || !silent.equals(silentShown)) {
                runningShown = rows;
                silentShown = silent;
                Platform.runLater(() -> view.setRunning(rows, silent));
            }
        } catch (RuntimeException e) {
            // A reading that fails is tried again at the next one; an exception here would end them all.
        }
    }

    /**
     * Marks a folder that was made before as a trial copy: writes its small file, with today's date and the
     * person's name, and reads the folders again (IKE-Network/ike-issues#1428).
     */
    private void markTrialCopy(KnowledgeBase store, String purpose) {
        TrialCopy.Note note = TrialCopy.marked(purpose, Instant.now(),
                TrialCopy.maker(Authors.current(), false, System.getProperty("user.name")));
        files.submit(() -> {
            try {
                TrialCopy.write(store.path(), note);
                Platform.runLater(() -> {
                    selectAfterRefresh = KnowledgeBaseFamily.familyName(store);
                    refresh();
                    view.setMessage("Marked " + Names.of(store.name()) + " as a trial copy for: " + note.purpose() + ".");
                });
            } catch (IOException e) {
                Platform.runLater(() -> view.setMessage("Could not mark " + Names.of(store.name()) + ": " + e.getMessage()));
            }
        });
    }

    /**
     * Asks a Komet of the Running list to quit, off the JavaFX thread, since the wait for it to end can
     * take as long as {@link KometQuit#WAIT}. The list is read again when the wait ends.
     */
    private void quitKomet(RunningKomets.Row row) {
        String folder = row.folderText(settings.solor());
        view.setMessage("Asking " + KometQuit.named(row, folder) + " to quit …");
        files.submit(() -> {
            KometQuit.Outcome outcome;
            try {
                outcome = KometQuit.quit(row, folder, KometQuit.Means.current());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            readRunning();
            boolean running = outcome.state() == KometQuit.State.STILL_RUNNING || outcome.state() == KometQuit.State.NOT_ASKED;
            Platform.runLater(() -> {
                if (running && KometQuit.signalSupported()) {
                    // The window asks before the signal, and the signal is sent only on that yes (#1438).
                    view.askSignal(row, outcome, threads -> terminateKomet(row, threads));
                } else if (outcome.state() == KometQuit.State.STILL_RUNNING) {
                    view.showQuitOutcome(new KometQuit.Outcome(outcome.state(), outcome.text() + " " + KometQuit.NOTHING_MORE));
                } else {
                    view.showQuitOutcome(outcome);
                }
            });
        });
    }

    /**
     * Sends the terminate signal to a Komet that was asked to quit and is still running, after the stack
     * trace the person chose, off the JavaFX thread. The list is read again when the wait ends.
     */
    private void terminateKomet(RunningKomets.Row row, KometThreads.Where threads) {
        String folder = row.folderText(settings.solor());
        DashboardLog.info("The person chose to send the terminate signal to " + KometQuit.named(row, folder)
                + ", with a stack trace: " + threads.shown() + ".");
        view.setMessage("Sending the terminate signal to " + KometQuit.named(row, folder) + " …");
        files.submit(() -> {
            KometQuit.Outcome outcome;
            try {
                outcome = KometQuit.terminate(row, folder, threads, settings.logFolder(), KometQuit.Means.current());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            readRunning();
            Platform.runLater(() -> view.showSignalOutcome(outcome));
        });
    }

    @Override
    public void stop() {
        DashboardLog.info("The window closed.");
        Optional.ofNullable(kometWebServer).ifPresent(KometWebServer::stop);
        // The dashboard is the only handle on the service it started: stop it gently, so its store is closed.
        ServiceRun running = serviceRun;
        if (running != null && running.exitStatus().isEmpty()) {
            running.stop();
            try {
                running.waitFor(ServicePane.STOP_PATIENCE.toSeconds());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        clock.shutdownNow();
        checks.shutdownNow();
        transfers.shutdownNow();
        files.shutdownNow();
        maven.shutdownNow();
    }

    /** Runs a transfer on the transfer threads, counted from now until it ends. */
    private void submitTransfer(Runnable task) {
        pendingTransfers.incrementAndGet();
        transfers.submit(() -> {
            try {
                task.run();
            } finally {
                pendingTransfers.decrementAndGet();
            }
        });
    }

    /**
     * Claims stores for one operation, so no other changes them meanwhile.
     *
     * @return whether they were all free; when not, the person is told and nothing is claimed
     */
    private boolean claim(String action, Collection<Path> stores) {
        synchronized (busy) {
            Optional<Path> taken = stores.stream().filter(busy::contains).findFirst();
            if (taken.isPresent()) {
                view.setMessage("Cannot " + action + " " + taken.get().getFileName()
                        + " now: something else is changing it. Try again once it has finished.");
                return false;
            }
            busy.addAll(stores);
            return true;
        }
    }

    /** Claims where a download lands, as it is named; refuses it when something else is changing it. */
    private void claimArriving(Path destination) throws IOException {
        synchronized (busy) {
            if (busy.contains(destination)) {
                throw new IOException(destination.getFileName() + " is being changed by another transfer");
            }
            busy.add(destination);
            arriving.add(destination);
        }
    }

    private void release(Collection<Path> stores) {
        synchronized (busy) {
            busy.removeAll(stores);
            arriving.removeAll(stores);
        }
    }

    /** Reads {@code ~/Solor} and the installed Komets, then asks Nexus, in the background. */
    private void refresh() {
        view.setMessage("Reading " + settings.solor() + " …");
        checks.submit(() -> {
            List<KnowledgeBaseFamily> families;
            try {
                // A store a transfer is still writing is not one yet; its transfer refreshes when it ends.
                List<KnowledgeBase> knowledgeBases = KnowledgeBaseScanner.scan(settings.solor()).stream()
                        .filter(knowledgeBase -> !arriving.contains(knowledgeBase.path()))
                        .toList();
                List<KometInstallation> komets = KometInstallations.find(KometInstallations.defaultRoots(
                        Path.of(System.getProperty("user.home")), settings.installLocation()));
                families = KnowledgeBaseFamily.managed(knowledgeBases);
                List<KnowledgeBaseFamily> found = families;
                List<TrialCopy.Found> trialCopies = TrialCopy.find(knowledgeBases);
                List<KnowledgeBase> unmanaged = KnowledgeBaseFamily.unmanaged(knowledgeBases);
                dataBytes.clear();
                this.komets = komets;
                KnowledgeBaseProject.Names names = KnowledgeBaseProject.Names.read(settings.projects(), settings.solor(), Set.of());
                List<KnowledgeBaseProjectFolder> projects = KnowledgeBaseProjectFolder.scan(settings.projects());
                Map<Path, RepositorySync.Status> projectGit = new java.util.HashMap<>();
                if (git.isPresent()) {
                    List<KnowledgeBaseProjectFolder> repositories = new ArrayList<>();
                    for (KnowledgeBaseProjectFolder project : projects) {
                        repositories.add(project);
                        repositories.addAll(project.members());     // each member has a repository of its own
                    }
                    for (KnowledgeBaseProjectFolder project : repositories) {
                        if (Files.exists(project.folder().resolve(".git"))) {
                            projectGit.put(project.folder(), RepositorySync.local(git.get(),
                                    new RepositorySync.Repository(project.folder(), "project")));
                        }
                    }
                }
                Platform.runLater(() -> {
                    view.newKnowledgeBase().setNamesHere(names);
                    view.projects().setNames(names);
                    view.projects().setProjects(settings.projects(), projects, projectGit, git.isPresent());
                    Path created = showProjectAfterRefresh;
                    if (created != null) {
                        showProjectAfterRefresh = null;
                        view.showProjects();
                        view.projects().select(created);
                    }
                    view.setKomets(komets);
                    view.setTrialCopies(trialCopies);
                    view.setFamilies(found);
                    view.setUnmanaged(unmanaged);
                    String select = selectAfterRefresh;
                    if (select != null) {
                        selectAfterRefresh = null;
                        view.select(select);
                    }
                    view.setMessage(found.size() + " knowledge bases · checking Nexus …");
                });
            } catch (Exception e) {
                Platform.runLater(() -> view.setMessage("Could not read " + settings.solor() + ": " + e.getMessage()));
                return;
            }
            checkNetwork(families);
        });
    }

    /**
     * Runs on the checks thread: everything that needs the network. Nexus first, for newer builds, a newer
     * Komet and what is not yet downloaded; then each store's repositories against their remotes.
     */
    private void checkNetwork(List<KnowledgeBaseFamily> families) {
        checkLogin();
        checkNexus(families);
        checkCatalog();
        checkSync(families);
    }

    /**
     * Runs on the checks thread: whether there is a Nexus login, and whether Nexus accepts it, for the notice that
     * asks the person to sign in (IKE-Network/ike-issues#1484). Offline, or when Nexus answers nothing that says,
     * no notice is raised.
     */
    private void checkLogin() {
        try {
            RepositoryAccess access = DashboardCommand.access(settings);
            HttpClient http = RepositoryHttpClients.newClient();
            Optional<NexusLogin.Problem> problem = NexusLogin.problem(access.credentials(),
                    login -> NexusLogin.check(http, access.url(), login));
            loginProblem = problem;
            Platform.runLater(() -> view.setNexusLogin(problem));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            // settings.xml could not be read; checkNexus says Nexus could not be checked.
        }
    }

    /**
     * Opens the window that asks for the Nexus login. A login Nexus accepts is kept in the dashboard's
     * preferences, and everything that reads Nexus is asked again.
     */
    private void signIn() {
        DashboardPreferences preferences = DashboardPreferences.current();
        String serverId = settings.serverId();
        Optional<Credentials> saved = NexusLogin.saved(preferences, serverId);
        Optional<String> username = saved.map(Credentials::username);
        if (username.isEmpty()) {
            try {
                username = DashboardCommand.access(settings).credentials().map(Credentials::username);
            } catch (Exception e) {
                // No user name to start with.
            }
        }
        NexusSignIn.Actions actions = new NexusSignIn.Actions() {
            @Override
            public NexusLogin.Checked check(Credentials login) throws InterruptedException {
                return NexusLogin.check(RepositoryHttpClients.newClient(), settings.repositoryUrl(), login);
            }

            @Override
            public void save(Credentials login) throws Exception {
                NexusLogin.save(preferences, serverId, login);
                DashboardLog.info("Signed in to Nexus as " + login.username() + ".");
            }

            @Override
            public void forget() throws Exception {
                NexusLogin.forget(preferences, serverId);
                DashboardLog.info("Forgot the Nexus login the dashboard kept.");
            }
        };
        NexusSignIn.dialog(Optional.ofNullable(stage), username, saved.isPresent(), loginProblem, actions,
                runnable -> Thread.ofPlatform().daemon().name("nexus-sign-in").start(runnable), () -> {
                    view.setMessage("Nexus login changed · checking Nexus …");
                    refresh();
                }).show();
    }

    /** Runs on the checks thread: what Nexus offers, for the notices of knowledge bases not yet downloaded. */
    private void checkCatalog() {
        try {
            NexusCatalog.Catalog catalog = NexusCatalog.catalog(RepositoryHttpClients.newClient(),
                    DashboardCommand.access(settings));
            Platform.runLater(() -> view.setCatalog(catalog));
        } catch (Exception e) {
            // The notices keep what the last catalog showed; checkNexus has already said Nexus failed.
        }
    }

    /**
     * Runs on the checks thread: the sync state of every git repository inside each store, first from its
     * files, then against its remote.
     */
    private void checkSync(List<KnowledgeBaseFamily> families) {
        if (git.isEmpty()) {
            return;
        }
        for (KnowledgeBaseFamily family : families) {
            Optional<KnowledgeBase> latest = family.latest().filter(copy -> copy.kind().opensInKomet());
            if (latest.isEmpty()) {
                continue;
            }
            Path store = latest.get().path();
            try {
                List<RepositorySync.Status> local = new ArrayList<>();
                for (RepositorySync.Repository repository : RepositorySync.find(store)) {
                    local.add(RepositorySync.local(git.get(), repository));
                }
                // A change-set folder that is no repository yet is shown too, so it can be given a remote.
                RepositorySync.changeSetsNotYet(store).ifPresent(local::add);
                RepositorySync.preferencesNotYet(store).ifPresent(local::add);
                List<RepositorySync.Status> shown = List.copyOf(local);
                Platform.runLater(() -> view.setSync(store, shown));
                List<RepositorySync.Status> checked = new ArrayList<>();
                Instant now = Instant.now();
                for (RepositorySync.Status status : local) {
                    Path folder = status.repository().folder();
                    RepositorySync.Status remote = RepositorySync.remote(git.get(), status,
                            Optional.ofNullable(remoteChecked.get(folder)), now);
                    remote.freshness().filter(Notice.Freshness::current).ifPresent(fresh -> remoteChecked.put(folder, fresh));
                    checked.add(remote);
                }
                List<RepositorySync.Status> answered = List.copyOf(checked);
                Platform.runLater(() -> view.setSync(store, answered));
            } catch (Exception e) {
                Platform.runLater(() -> view.setMessage("Could not read the repositories in " + family.name() + ": "
                        + e.getMessage()));
            }
        }
    }

    /**
     * Runs on the checks thread: the newer-build check for each knowledge base, and the newest Komet. A
     * knowledge base whose check fails keeps the status the last check found, and Nexus counts as
     * reached only when some check was answered, so offline the notices show the last findings as of
     * then rather than errors.
     */
    private void checkNexus(List<KnowledgeBaseFamily> families) {
        int newer = 0;
        int answered = 0;
        int failed = 0;
        String problem = null;
        try {
            HttpClient http = RepositoryHttpClients.newClient();
            RepositoryAccess access = DashboardCommand.access(settings);
            NewerBuildCheck check = new NewerBuildCheck(http, access);
            for (KnowledgeBaseFamily family : families) {
                BuildStatus status = family.latestIdentified().map(check::check)
                        .orElse(BuildStatus.of(BuildStatus.State.UNIDENTIFIED, "no copy says which build it is"));
                if (status.state() == BuildStatus.State.ERROR) {
                    failed++;
                    problem = "could not check Nexus: " + status.detail();
                    BuildStatus last = lastStatuses.get(family.name());
                    if (last != null) {
                        status = last;
                    }
                } else {
                    answered++;
                    lastStatuses.put(family.name(), status);
                }
                if (status.state() == BuildStatus.State.NEWER) {
                    newer++;
                }
                BuildStatus shown = status;
                Platform.runLater(() -> view.setStatus(family.name(), shown));
            }
        } catch (Exception e) {
            failed++;
            problem = "could not check Nexus: " + e.getMessage();
        }
        if (answered > 0 || failed == 0) {
            nexusChecked = Instant.now();
            Notice.Freshness fresh = new Notice.Freshness(nexusChecked, true);
            Platform.runLater(() -> view.setNexusChecked(fresh));
        } else if (nexusChecked != null) {
            Notice.Freshness stale = new Notice.Freshness(nexusChecked, false);
            Platform.runLater(() -> view.setNexusChecked(stale));
        }
        try {
            Optional<KometRelease> release = KometReleases.newest(RepositoryHttpClients.newClient());
            Platform.runLater(() -> view.setKometRelease(release));
        } catch (Exception e) {
            problem = (problem == null ? "" : problem + "; ") + "could not look for a newer Komet: " + e.getMessage();
        }
        checkServiceUpdate();
        checkKometWebUpdate();
        // What changed in each Komet version, from its checkpoint release; asked at most every ten minutes, so
        // GitHub's limit on unsigned requests is never near.
        if (notesFetched == null || notesFetched.isBefore(Instant.now().minus(NOTES_AGE))) {
            try {
                Map<String, KometNotes> notes = KometNotes.fetch(RepositoryHttpClients.newClient(),
                        KometReleases.GITHUB_REPOSITORY);
                notesFetched = Instant.now();
                Platform.runLater(() -> view.setKometNotes(notes));
            } catch (Exception e) {
                // The notes stay as they were; the Komet tab links to the releases page instead.
            }
        }
        if (placement.isPresent()) {
            try {
                Optional<SelfUpdate.State> state = Optional.of(new SelfUpdate.State(placement.get(),
                        SelfUpdate.newest(RepositoryHttpClients.newClient())));
                Platform.runLater(() -> view.setDashboard(state));
            } catch (Exception e) {
                problem = (problem == null ? "" : problem + "; ") + "could not look for a newer dashboard: " + e.getMessage();
            }
        }
        String summary = families.size() + " knowledge bases"
                + (newer == 0 ? " · all up to date" : " · " + newer + " with a newer version")
                + (problem == null ? "" : " · " + problem);
        Platform.runLater(() -> view.setMessage(summary));
    }


    private void loadCatalog() {
        checks.submit(() -> {
            try {
                NexusCatalog.Catalog catalog = NexusCatalog.catalog(RepositoryHttpClients.newClient(),
                        DashboardCommand.access(settings));
                Platform.runLater(() -> view.setCatalog(catalog));
            } catch (Exception e) {
                Platform.runLater(() -> view.setOffersProblem("Could not ask Nexus: " + e.getMessage()));
            }
        });
    }

    /**
     * Downloads a store or a protobuf on a transfer thread, beside other transfers, shown as a transfer the person can
     * watch and cancel: a download waiting its turn says so, and one cancelled before its turn never starts.
     */
    private void download(Coordinate coordinate, String classifier) {
        String layout = NexusCatalog.label(classifier);
        Optional<NexusCatalog.Described> described = view.described(coordinate);
        Transfer transfer = new Transfer(view.nameOf(coordinate) + " (" + layout + ")");
        view.showTransfer(transfer, Optional.of(DashboardView.downloadKey(coordinate, classifier)));
        submitTransfer(() -> {
            if (!transfer.started()) {
                return;
            }
            AtomicReference<Path> placed = new AtomicReference<>();
            try {
                Path store = StoreDownload.download(RepositoryHttpClients.newClient(), DashboardCommand.access(settings),
                        coordinate, classifier, described, settings.solor(), settings.localRepository(), transfer,
                        destination -> {
                            claimArriving(destination);
                            placed.set(destination);
                        });
                release(List.of(store));
                transfer.finished(Transfer.State.DONE, "Downloaded " + Names.of(store.getFileName()));
                Platform.runLater(() -> {
                    selectAfterRefresh = coordinate.artifactId();
                    refresh();
                    view.setMessage("Downloaded " + Names.of(store.getFileName()));
                });
            } catch (CancellationException e) {
                transfer.finished(Transfer.State.CANCELLED, "Cancelled. The part already downloaded is kept, so the next try continues from there.");
            } catch (Exception e) {
                transfer.finished(Transfer.State.FAILED, "Could not download: " + e.getMessage());
            } finally {
                Optional.ofNullable(placed.get()).ifPresent(destination -> release(List.of(destination)));
            }
        });
    }

    /**
     * Upgrades a store in place on a transfer thread (decision 20 of the design): the newest build downloads
     * into a working folder beside it, the person's work is carried in, Komet with no window checks that
     * the new build opens and loads every change set, and the folders swap by rename; the old build, confirmed
     * replaced, goes to the Trash (KEC, 2026-11-08). Every failure leaves the store as it was, carrying the work
     * back; a build that failed its check is kept beside the store for inspection.
     */
    private void upgrade(NoticeAction.Upgrade action) {
        KnowledgeBase store = action.store();
        Optional<KometInstallation> validator = LauncherChoice.chooseForLoad(komets, store);
        if (validator.isEmpty()) {
            view.setMessage("Upgrading needs Komet " + LauncherChoice.LOAD_CHANGE_SETS_SINCE + " or later");
            return;
        }
        List<String> refusals = new ArrayList<>();
        try {
            StoreUpgrade.cannotCarry(store.path()).ifPresent(refusals::add);
            refusals.addAll(StoreUpgrade.refusals(store, syncOf(store.path()), HeapSizing.Machine.current(komets).running()));
        } catch (IOException e) {
            view.setMessage("Could not read " + Names.of(store.name()) + ": " + e.getMessage());
            return;
        }
        if (!refusals.isEmpty()) {
            view.showRefusals("Upgrade " + store.displayName(), refusals);
            return;
        }
        if (!claim("upgrade", List.of(store.path()))) {
            return;
        }
        KometInstallation komet = validator.get();
        List<RepositorySync.Status> sync = syncOf(store.path());
        Path work = StoreUpgrade.workFolder(store.path());
        Path previous = StoreUpgrade.previousFolder(store.path());
        Transfer transfer = new Transfer("Upgrade " + view.nameOf(action.coordinate()));
        view.showTransfer(transfer, Optional.of(DashboardView.upgradeKey(store.path())));
        submitTransfer(() -> {
            if (!transfer.started()) {
                release(List.of(store.path()));
                return;
            }
            StoreUpgrade.Moves moves = new StoreUpgrade.Moves();
            List<Path[]> setAside = List.of();
            try {
                transfer.phase("Downloading the latest version");
                StoreDownload.downloadTo(RepositoryHttpClients.newClient(), DashboardCommand.access(settings), action.coordinate(),
                        action.classifier(), work, settings.localRepository(), transfer);
                transfer.phase("Moving your change sets, preferences and repositories into it");
                StoreUpgrade.Carried carry = StoreUpgrade.carry(store.path(), work, moves);
                if (!carry.conflicts().isEmpty()) {
                    moves.undo();
                    StoreUpgrade.deleteTree(work);
                    transfer.finished(Transfer.State.FAILED, "Not upgraded. The new version has "
                            + carry.conflicts().size() + (carry.conflicts().size() == 1 ? " file" : " files")
                            + " with the same name as yours but different contents. The first is "
                            + Names.of(store.path().relativize(carry.conflicts().getFirst())) + ". Your folder is as it was.");
                    return;
                }
                Optional<KometLauncher.HeadlessRun> checked = check(komet, work, transfer);
                if (checked.isEmpty()) {
                    moves.undo();
                    StoreUpgrade.deleteTree(work);
                    transfer.finished(Transfer.State.CANCELLED, "Cancelled. Nothing in your folder changed. The download"
                            + " is kept, so the next upgrade does not download it again.");
                    return;
                }
                KometLauncher.HeadlessRun run = checked.get();
                List<RefusedChangeSets.Refusal> refused = run.exitStatus() == 1 ? RefusedChangeSets.parse(run.report()) : List.of();
                if (!run.clean() && !refused.isEmpty()) {
                    // Some change sets do not load (ike-issues#1356): the person cancels, or sets them aside and goes on.
                    List<RefusedChangeSets.Summary> summaries = refused.stream()
                            .map(refusal -> RefusedChangeSets.analyze(work, refusal)).toList();
                    Optional<String> whyNoAside = sharedRepository(store.path(), refused, sync);
                    transfer.phase("Waiting for your choice: " + DashboardView.refusedHeader(refused.size()).toLowerCase());
                    CompletableFuture<Boolean> choice = new CompletableFuture<>();
                    KometLauncher.HeadlessRun first = run;
                    Platform.runLater(() -> {
                        view.setLastLog(first.log());
                        choice.complete(view.chooseForRefused(store, summaries, whyNoAside, first));
                    });
                    if (!choice.get()) {
                        moves.undo();
                        StoreUpgrade.deleteTree(work);
                        transfer.finished(Transfer.State.CANCELLED, "Not upgraded. " + DashboardView.refusedHeader(refused.size())
                                + ". Your folder is as it was. The download is kept, so the next upgrade does not download"
                                + " it again.");
                        return;
                    }
                    transfer.phase("Setting aside " + refused.size() + (refused.size() == 1 ? " change set" : " change sets"));
                    setAside = RefusedChangeSets.setAside(work, refused);
                    // What remains must load: the files that did are registered, so Komet loads nothing twice.
                    checked = check(komet, work, transfer);
                    if (checked.isEmpty()) {
                        RefusedChangeSets.putBack(setAside);
                        setAside = List.of();
                        moves.undo();
                        StoreUpgrade.deleteTree(work);
                        transfer.finished(Transfer.State.CANCELLED, "Cancelled. Nothing in your folder changed. The"
                                + " download is kept, so the next upgrade does not download it again.");
                        return;
                    }
                    run = checked.get();
                }
                if (!run.clean()) {
                    RefusedChangeSets.putBack(setAside);
                    setAside = List.of();
                    moves.undo();
                    transfer.finished(Transfer.State.FAILED, "Not upgraded. Komet could not load every change set into the"
                            + " new version. Its exit status was " + run.exitStatus() + ". Your folder is as it was. The new"
                            + " version is kept next to it as " + Names.of(work.getFileName()) + " so you can look at it. Move it to the " + Finder.trashName()
                            + " to upgrade again.");
                    KometLauncher.HeadlessRun failed = run;
                    Platform.runLater(() -> {
                        view.setLastLog(failed.log());
                        view.showRunReport(store, failed);
                    });
                    return;
                }
                transfer.phase("Putting the new version in place");
                if (Files.exists(previous)) {
                    Finder.trash(List.of(previous));
                }
                StoreUpgrade.swap(store.path(), work);
                moves.keep();
                // The new build passed Komet's check and is in place: the old one goes to the Trash, the way back.
                String old;
                try {
                    Finder.trash(List.of(previous));
                    old = "The old version is in the " + Finder.trashName() + ". You can restore it from there if you need it.";
                } catch (IOException | InterruptedException e) {
                    old = "The old version is next to it as " + Names.of(previous.getFileName()) + ". It could not be moved to the "
                            + Finder.trashName() + " (" + e.getMessage() + ").";
                }
                release(List.of(store.path()));
                transfer.finished(Transfer.State.DONE, "Upgraded " + Names.of(store.name()) + ": " + carry.summary()
                        + (setAside.isEmpty() ? "" : "; " + setAside.size() + (setAside.size() == 1 ? " change set" : " change sets")
                        + " set aside in " + Names.of(RefusedChangeSets.UNPROCESSED_FOLDER)) + ". " + old);
                KometLauncher.HeadlessRun done = run;
                Platform.runLater(() -> {
                    selectAfterRefresh = KnowledgeBaseFamily.familyName(store);
                    view.setLastLog(done.log());
                    refresh();
                });
            } catch (CancellationException e) {
                transfer.finished(Transfer.State.CANCELLED, "Cancelled. Nothing in your folder changed. The part already"
                        + " downloaded is kept, so the next upgrade continues from there.");
            } catch (Exception e) {
                String kept = "";
                try {
                    try {
                        RefusedChangeSets.putBack(setAside);
                    } finally {
                        moves.undo();
                    }
                } catch (IOException back) {
                    kept = " Your change sets and preferences may still be in " + Names.of(work.getFileName()) + ": " + back.getMessage();
                }
                release(List.of(store.path()));
                transfer.finished(Transfer.State.FAILED, "Could not upgrade: " + e.getMessage() + "."
                        + (kept.isEmpty() ? " Your folder is as it was." + (Files.exists(work) ? " " + Names.of(work.getFileName())
                        + " is kept next to it so you can look at it." : "") : kept));
                Platform.runLater(this::refresh);
            } finally {
                release(List.of(store.path()));
            }
        });
    }

    /**
     * Checks a new build in Komet with no window, one check at a time across upgrades.
     *
     * @param komet    the Komet that checks it
     * @param work     the new build, with the person's work carried in
     * @param transfer the upgrade
     * @return what Komet reported; empty when the person cancelled while it waited its turn
     */
    private Optional<KometLauncher.HeadlessRun> check(KometInstallation komet, Path work, Transfer transfer)
            throws IOException, InterruptedException {
        if (!kometCheck.tryAcquire()) {
            transfer.phase("Waiting for another upgrade to finish its check in Komet");
            while (!kometCheck.tryAcquire(1, TimeUnit.SECONDS)) {
                if (transfer.cancelled()) {
                    return Optional.empty();
                }
            }
        }
        try {
            transfer.phase("Checking in Komet " + komet.version() + ", in the background, that every change set loads");
            KnowledgeBase staged = KnowledgeBaseScanner.inspect(work);
            return Optional.of(KometLauncher.loadChangeSets(komet, staged, heapPlan(komet, staged).environment(),
                    Authors.current(), settings.logFolder()));
        } finally {
            kometCheck.release();
        }
    }

    /**
     * Why refused change sets cannot be set aside: one is in a git repository with a remote, where moving it
     * out would reach everyone else as a deletion.
     *
     * @param store    the store
     * @param refused  the refused files, relative to the store
     * @param sync     the store's repositories
     * @return the reason, or empty when they can be set aside
     */
    static Optional<String> sharedRepository(Path store, List<RefusedChangeSets.Refusal> refused,
                                             List<RepositorySync.Status> sync) {
        for (RefusedChangeSets.Refusal refusal : refused) {
            Path file = store.resolve(refusal.file()).toAbsolutePath().normalize();
            for (RepositorySync.Status status : sync) {
                if (status.remote() != RepositorySync.Remote.NONE
                        && file.startsWith(status.repository().folder().toAbsolutePath().normalize())) {
                    return Optional.of(Names.of(refusal.file().getFileName()) + " is in the git repository "
                            + status.repository().label() + ", which is shared through a remote. Moving it out would delete"
                            + " it for everyone who shares that repository, so it cannot be set aside. Cancel the upgrade"
                            + " for now.");
                }
            }
        }
        return Optional.empty();
    }

    /**
     * Reinstalls a store on a transfer thread (decision 20): the store goes to the Trash, with everything in
     * it, and the newest build downloads under the same name. The dashboard never writes over a store; the
     * Trash is the way back.
     */
    private void reinstall(NoticeAction.Reinstall action) {
        KnowledgeBase store = action.store();
        List<String> refusals;
        try {
            refusals = StoreUpgrade.refusals(store, syncOf(store.path()), HeapSizing.Machine.current(komets).running());
        } catch (IOException e) {
            view.setMessage("Could not read " + Names.of(store.name()) + ": " + e.getMessage());
            return;
        }
        if (!refusals.isEmpty()) {
            view.showRefusals("Reinstall " + store.displayName(), refusals);
            return;
        }
        if (!claim("reinstall", List.of(store.path()))) {
            return;
        }
        Transfer transfer = new Transfer("Reinstall " + view.nameOf(action.coordinate()));
        view.showTransfer(transfer, Optional.of(DashboardView.upgradeKey(store.path())));
        submitTransfer(() -> {
            if (!transfer.started()) {
                release(List.of(store.path()));
                return;
            }
            try {
                transfer.phase("Moving " + Names.of(store.name()) + " to the " + Finder.trashName());
                // From here until the download ends, a scan leaves the half-written store out.
                arriving.add(store.path());
                Finder.trash(List.of(store.path()));
                Platform.runLater(this::refresh);
                transfer.phase("Downloading the latest version");
                StoreDownload.downloadTo(RepositoryHttpClients.newClient(), DashboardCommand.access(settings), action.coordinate(),
                        action.classifier(), store.path(), settings.localRepository(), transfer);
                release(List.of(store.path()));
                transfer.finished(Transfer.State.DONE, "Reinstalled " + Names.of(store.name()) + ". The old folder is in the "
                        + Finder.trashName() + ".");
                Platform.runLater(() -> {
                    selectAfterRefresh = KnowledgeBaseFamily.familyName(store);
                    refresh();
                });
            } catch (CancellationException e) {
                release(List.of(store.path()));
                transfer.finished(Transfer.State.CANCELLED, "Cancelled. The old folder is in the " + Finder.trashName()
                        + ". The part already downloaded is kept, so the next try continues from there.");
                Platform.runLater(this::refresh);
            } catch (Exception e) {
                release(List.of(store.path()));
                transfer.finished(Transfer.State.FAILED, "Could not reinstall: " + e.getMessage());
                Platform.runLater(this::refresh);
            } finally {
                release(List.of(store.path()));
            }
        });
    }

    /**
     * Copies a store into a new folder beside it, everything in it included (KEC, 2026-11-08): each folder is a
     * copy of its own, with its own change sets, upgraded on its own.
     */
    private void copyStore(KnowledgeBase store, DashboardView.CopyRequest request) {
        String name = request.name();
        // The window is used by the person, so a trial copy made here is made by them (decision 25, addition 4).
        Optional<TrialCopy.Note> trial = request.purpose().map(purpose -> TrialCopy.made(purpose, Instant.now(),
                TrialCopy.maker(Authors.current(), false, System.getProperty("user.name")), store.name()));
        List<String> refusals;
        try {
            refusals = StoreCopy.refusals(store, HeapSizing.Machine.current(komets).running());
        } catch (IOException e) {
            view.setMessage("Could not read " + Names.of(store.name()) + ": " + e.getMessage());
            return;
        }
        if (!refusals.isEmpty()) {
            view.showRefusals("Copy " + store.name(), refusals);
            return;
        }
        Path target = store.path().resolveSibling(name.strip());
        if (!claim("copy", List.of(store.path(), target))) {
            return;
        }
        view.setMessage("Copying " + Names.of(store.name()) + " to " + Names.of(target.getFileName()) + " …");
        files.submit(() -> {
            try {
                StoreCopy.copy(store.path(), name, trial);
                Platform.runLater(() -> {
                    selectAfterRefresh = KnowledgeBaseFamily.familyName(store);
                    refresh();
                    view.setMessage("Copied " + Names.of(store.name()) + " to " + Names.of(target.getFileName()) + ", with its change sets,"
                            + " preferences and repositories." + trial.map(note -> " It is a trial copy for: " + note.purpose() + ".").orElse(""));
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    view.setMessage("Could not copy " + Names.of(store.name()) + ": " + e.getMessage());
                    refresh();
                });
            } finally {
                release(List.of(store.path(), target));
            }
        });
    }

    /**
     * Resets a trial copy (KEC, 2026-12-20): a new copy of the folder it was copied from takes its place, and
     * the folder as it was moves to the Trash ({@link StoreReset}). The window is used by the person, so the
     * new copy's small file names them.
     */
    private void resetStore(KnowledgeBase copy) {
        Optional<TrialCopy.Note> note = TrialCopy.read(copy.path());
        List<String> refusals;
        try {
            refusals = StoreReset.refusals(copy, note, HeapSizing.Machine.current(komets).running());
        } catch (IOException e) {
            view.setMessage("Could not read " + Names.of(copy.name()) + ": " + e.getMessage());
            return;
        }
        if (!refusals.isEmpty()) {
            view.showRefusals("Reset " + copy.name(), refusals);
            return;
        }
        Path source = StoreReset.source(copy.path(), note.orElseThrow()).orElseThrow();
        if (!claim("reset", List.of(copy.path(), source))) {
            return;
        }
        String maker = TrialCopy.maker(Authors.current(), false, System.getProperty("user.name"));
        view.setMessage("Resetting " + Names.of(copy.name()) + " from " + Names.of(source.getFileName()) + " …");
        files.submit(() -> {
            try {
                StoreReset.reset(copy.path(), note.get(), Instant.now(), maker, Finder::trash);
                Platform.runLater(() -> {
                    selectAfterRefresh = KnowledgeBaseFamily.familyName(copy);
                    refresh();
                    view.setMessage("Reset " + Names.of(copy.name()) + ": it is a new copy of " + Names.of(source.getFileName())
                            + ". The folder as it was is in the " + Finder.trashName() + ".");
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    view.setMessage("Could not reset " + Names.of(copy.name()) + ": " + e.getMessage());
                    refresh();
                });
            } finally {
                release(List.of(copy.path(), source));
            }
        });
    }

    private void installKomet(KometRelease release) {
        view.setInstalling(true);
        Transfer transfer = new Transfer("Komet " + release.version() + " from " + release.source().label());
        view.showTransfer(transfer, Optional.empty());
        submitTransfer(() -> {
            if (!transfer.started()) {
                Platform.runLater(() -> view.setInstalling(false));
                return;
            }
            try {
                KometInstallation installed = KometInstaller.install(RepositoryHttpClients.newClient(), release,
                        settings.installLocation(), settings.localRepository(), transfer);
                transfer.finished(Transfer.State.DONE, "Installed Komet " + installed.version());
                Platform.runLater(() -> {
                    view.setInstalling(false);
                    refresh();
                    view.setMessage("Installed Komet " + installed.version() + " in " + installed.bundle().getParent());
                });
            } catch (CancellationException e) {
                transfer.finished(Transfer.State.CANCELLED, "Cancelled. The part already downloaded is kept, so the next try continues from there.");
                Platform.runLater(() -> view.setInstalling(false));
            } catch (Exception e) {
                transfer.finished(Transfer.State.FAILED, "Could not install Komet " + release.version() + ": " + e.getMessage());
                Platform.runLater(() -> view.setInstalling(false));
            }
        });
    }

    /**
     * Installs a Komet that was built on this computer from the folder the person chose (KEC, 2026-12-03,
     * decision 25): copied beside the Komets installed, listed as built on this computer, and never the
     * latest Komet.
     */
    private void installKometFolder(Path folder) {
        view.setMessage("Installing the Komet in " + Names.of(folder) + " …");
        files.submit(() -> {
            try {
                KometInstallation installed = KometInstaller.installFolder(folder, Optional.empty(),
                        settings.installLocation(), words -> Platform.runLater(() -> view.setMessage(words)));
                Platform.runLater(() -> {
                    refresh();
                    view.setMessage("Installed Komet " + installed.version() + ", " + KometInstallation.BUILT_HERE_LABEL
                            + ". A knowledge base opens in it only when you choose it.");
                });
            } catch (Exception e) {
                Platform.runLater(() -> view.setMessage("Could not install a Komet from " + Names.of(folder) + ": "
                        + e.getMessage()));
            }
        });
    }

    /**
     * Downloads and checks a newer dashboard on a transfer thread, as a transfer the person can watch and
     * cancel, waits for every other transfer to end, then starts the helper that swaps it in once this one
     * has quit, and quits.
     */
    private void updateDashboard(KometRelease release) {
        SelfUpdate.Placement where = placement.orElseThrow();
        view.setUpdatingDashboard(true);
        Transfer transfer = new Transfer("IKE Dashboard " + release.version());
        view.showTransfer(transfer, Optional.empty());
        submitTransfer(() -> {
            if (!transfer.started()) {
                Platform.runLater(() -> view.setUpdatingDashboard(false));
                return;
            }
            try {
                Path staged = SelfUpdate.stage(RepositoryHttpClients.newClient(), release, where,
                        settings.localRepository(), transfer);
                // Quitting stops every transfer where it stands, an upgrade midway through its swap included.
                if (othersUnderWay(1)) {
                    transfer.phase("Waiting for the other transfers to finish");
                    while (othersUnderWay(1)) {
                        if (transfer.cancelled()) {
                            throw new CancellationException();
                        }
                        Thread.sleep(1000);
                    }
                }
                restartAs(where, staged);
                transfer.finished(Transfer.State.DONE, "Restarting as the IKE Dashboard " + release.version());
            } catch (CancellationException e) {
                transfer.finished(Transfer.State.CANCELLED, "Cancelled. The part already downloaded is kept, so the next try continues from there.");
                Platform.runLater(() -> view.setUpdatingDashboard(false));
            } catch (Exception e) {
                transfer.finished(Transfer.State.FAILED, "Could not update the dashboard: " + e.getMessage());
                Platform.runLater(() -> view.setUpdatingDashboard(false));
            }
        });
    }

    /**
     * Moves a translocated dashboard into {@code ~/Applications} and restarts it there; when a dashboard
     * as new is already there, opens that one instead.
     */
    private void moveDashboard() {
        SelfUpdate.Placement where = placement.orElseThrow();
        if (othersUnderWay(0)) {
            view.setMessage("Moving the dashboard restarts it. Move it once the downloads have finished.");
            return;
        }
        view.setUpdatingDashboard(true);
        view.setMessage("Moving the IKE Dashboard into " + where.target().getParent() + " …");
        files.submit(() -> {
            try {
                Optional<SelfUpdate.Running> there = SelfUpdate.read(where.target());
                if (there.isPresent()
                        && KometInstallations.compareVersions(there.get().version(), where.running().version()) >= 0) {
                    new ProcessBuilder(SelfUpdate.relaunch(where.target())).start();
                    Platform.runLater(Platform::exit);
                    return;
                }
                restartAs(where, SelfUpdate.stageRunning(where));
            } catch (Exception e) {
                Platform.runLater(() -> {
                    view.setUpdatingDashboard(false);
                    view.setMessage("Could not move the dashboard: " + e.getMessage());
                });
            }
        });
    }

    /**
     * Whether anything besides the caller's own transfers is under way: transfers waiting or running, or a
     * store being changed.
     *
     * @param own how many of the pending transfers are the caller's
     */
    private boolean othersUnderWay(int own) {
        return pendingTransfers.get() > own || !busy.isEmpty();
    }

    /** Starts the helper that swaps a staged dashboard in once this one has quit and opens it, then quits. */
    private void restartAs(SelfUpdate.Placement where, Path staged) throws IOException {
        SelfUpdate.swap(where, staged, ProcessHandle.current().pid(), SelfUpdate.relaunch(where.target()),
                settings.logFolder().resolve("self-update.log"));
        Platform.runLater(Platform::exit);
    }

    /**
     * The git state of the repositories in a store: what the last check found, or, for a folder the check does not
     * cover (any but a knowledge base's newest), read now from the repositories' own files.
     */
    private List<RepositorySync.Status> syncOf(Path store) {
        List<RepositorySync.Status> checked = view.sync(store);
        if (!checked.isEmpty() || git.isEmpty()) {
            return checked;
        }
        try {
            return RepositorySync.find(store).stream().map(repository -> RepositorySync.local(git.get(), repository)).toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    /**
     * Moves Komet versions to the Trash (KEC, 2026-11-08). Knowledge bases are not touched, and the Trash can put a
     * Komet back.
     */
    private void trashKomets(List<KometInstallation> removing) {
        List<Path> bundles = removing.stream().map(KometInstallation::bundle).toList();
        if (!claim("move to the " + Finder.trashName(), bundles)) {
            return;
        }
        String what = removing.size() == 1 ? "Komet " + removing.getFirst().version() : removing.size() + " Komets";
        view.setMessage("Moving " + what + " to the " + Finder.trashName() + " …");
        files.submit(() -> {
            try {
                Finder.trash(bundles);
                Platform.runLater(() -> {
                    refresh();
                    view.setMessage("Moved " + what + " to the " + Finder.trashName() + ". You can restore "
                            + (removing.size() == 1 ? "it" : "them") + " from there if you need to.");
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    view.setMessage("Could not move " + what + " to the " + Finder.trashName() + ": " + e.getMessage());
                    refresh();
                });
            } finally {
                release(bundles);
            }
        });
    }

    private void trash(List<KnowledgeBase> copies) {
        List<String> open = copies.stream().filter(copy -> StoreLock.openInKomet(copy.path())).map(StoreLock::refusal).toList();
        if (!open.isEmpty()) {
            view.showRefusals("Move to " + Finder.trashName(), open);
            return;
        }
        List<Path> paths = copies.stream().map(KnowledgeBase::path).toList();
        if (!claim("move to the " + Finder.trashName(), paths)) {
            return;
        }
        view.setMessage("Moving " + copies.size() + (copies.size() == 1 ? " copy" : " copies") + " to the " + Finder.trashName() + " …");
        files.submit(() -> {
            try {
                Finder.trash(paths);
                release(paths);
                Platform.runLater(this::refresh);
            } catch (Exception e) {
                Platform.runLater(() -> view.setMessage(e.getMessage()));
            } finally {
                release(paths);
            }
        });
    }

    private void open(KometInstallation komet, KnowledgeBase knowledgeBase) {
        HeapSizing.Plan plan = heapPlan(komet, knowledgeBase);
        Optional<HeapSizing.Need> need = HeapView.confirm(view.getScene().getWindow(), knowledgeBase, komet, plan);
        if (need.isEmpty()) {
            view.setMessage("Did not open " + Names.of(knowledgeBase.name()));
            return;
        }
        HeapSizing.Plan launched = need.get().equals(plan.need()) ? plan : plan.with(need.get());
        // With the UI driver (decision 25, addition 5): a port the system gives, passed to Komet at the launch.
        boolean driver = view.withDriver();
        if (driver && !KometLauncher.takesOptions(komet)) {
            view.setMessage("Komet " + komet.version() + " takes no option from the dashboard, so it cannot be given the"
                    + " port of a UI driver. Did not open " + Names.of(knowledgeBase.name()) + ".");
            return;
        }
        try {
            Optional<Integer> driverPort = driver ? Optional.of(DriverPort.free()) : Optional.empty();
            Map<String, String> environment = driverPort
                    .map(port -> RunningKomets.withOption(launched.environment(), DriverPort.option(port)))
                    .orElse(launched.environment());
            KometLauncher.Started started = KometLauncher.start(komet, knowledgeBase, environment,
                    openAsChoices.openAs(Authors.current(), knowledgeBase.path()), settings.logFolder());
            history.opened(KnowledgeBaseFamily.familyName(knowledgeBase));
            view.setLastOpened(history::lastOpened);
            view.setLastLog(started.log());
            String opening = "Opening " + Names.of(knowledgeBase.name()) + " in Komet " + komet.version() + " with "
                    + launched.need().text();
            view.setMessage(opening + driverPort.map(port -> ", with the UI driver on port " + port).orElse(""));
            view.heapChanged();
            driverPort.ifPresent(port -> awaitDriver(port, started.pid(), komet.version()));
        } catch (Exception e) {
            view.setMessage("Could not start Komet " + komet.version() + ": " + e.getMessage());
        }
    }

    /**
     * Opens a tinkar-service over gRPC in a Komet (IKE-Network/ike-issues#1488): Komet's own heap, since the
     * data stays in the service, as the person with the assistant the file of authors names.
     */
    private void openService(KometInstallation komet, KometService service) {
        try {
            OpenAs openAs = OpenAs.of(Authors.current(), OpenAs.Assistant.NAMED);
            KometLauncher.Started started = KometLauncher.start(komet, service, openAs, settings.logFolder());
            view.setLastLog(started.log());
            view.setMessage(KometService.takesArgument(komet)
                    ? "Opening the gRPC service at " + service.text() + " in Komet " + komet.version()
                    : "Starting Komet " + komet.version() + ": choose Connect to gRPC service in its picker, for "
                    + service.text());
        } catch (Exception e) {
            view.setMessage("Could not start Komet " + komet.version() + ": " + e.getMessage());
        }
    }

    /**
     * Waits, on a thread of its own, for the UI driver of a Komet that was given a port, and then says in the
     * footer what answers there. A Komet that has no UI driver ignores the port, so the dashboard says a
     * driver is there only once something answers.
     */
    private void awaitDriver(int port, long pid, String version) {
        Thread.ofPlatform().daemon().name("ike-dashboard-driver-wait").start(() -> {
            try {
                Optional<ProcessHandle> process = ProcessHandle.of(pid);
                DriverPort.Answer answer = DriverPort.await(port, DriverPort.PATIENCE,
                        () -> process.map(ProcessHandle::isAlive).orElse(false));
                readRunning();
                Platform.runLater(() -> view.setMessage(DriverPort.said(answer, port, DriverPort.PATIENCE, version)));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    /** The IKE Service tab: its choices kept in the preferences, and its starts and stops. */
    private void wireService(DashboardPreferences preferences) {
        ServicePane service = view.service();
        servicePreferences = preferences;
        service.setPorts(port(preferences, DashboardPreferences.Key.SERVICE_REST_PORT, TinkarService.DEFAULT_REST_PORT),
                port(preferences, DashboardPreferences.Key.SERVICE_GRPC_PORT, TinkarService.DEFAULT_GRPC_PORT));
        service.setChosenStore(preferences.get(DashboardPreferences.Key.SERVICE_STORE).map(Path::of));
        service.setMemoryOf(store -> HeapSizing.override(heapStores, store).orElseGet(() -> HeapSizing.needed(
                HeapSizing.Rule.read(heapPreferences), store, dataBytes.getOrDefault(store.path(), store.sizeBytes()))));
        service.setOnFolder(folder -> {
            preferences.put(DashboardPreferences.Key.SERVICE_FOLDER, folder.toString());
            preferences.remove(DashboardPreferences.Key.SERVICE_JAR);
            loadServiceBuilds();
        });
        service.setOnRescan(this::loadServiceBuilds);
        service.setOnUseNexus(() -> {
            preferences.remove(DashboardPreferences.Key.SERVICE_FOLDER);
            preferences.remove(DashboardPreferences.Key.SERVICE_JAR);
            loadServiceBuilds();
        });
        service.setOnDownload(offer -> downloadService(offer, Optional.empty()));
        service.setOnDownloadAndStart(request -> downloadService(request.offer(), Optional.of(request)));
        service.setOnJar(jar -> {
            preferences.put(DashboardPreferences.Key.SERVICE_JAR, jar.toString());
            TinkarService.build(jar).ifPresent(this::findServiceJdk);
        });
        service.setOnJdk(home -> TinkarService.jdk(home).ifPresentOrElse(jdk -> {
            preferences.put(DashboardPreferences.Key.SERVICE_JDK, home.toString());
            service.setJdk(Optional.of(jdk));
        }, () -> view.setMessage(Names.of(home) + " is not a JDK: it has no bin/java and release file.")));
        service.setOnStore(store -> preferences.put(DashboardPreferences.Key.SERVICE_STORE, store.toString()));
        service.setOnStart(this::startService);
        service.setOnStop(() -> Optional.ofNullable(serviceRun).ifPresent(running -> {
            running.stop();
            service.refresh();
            view.setMessage("Stopping tinkar-service: it is closing " + Names.of(running.launch().store().name()));
        }));
        service.setOnForceStop(() -> Optional.ofNullable(serviceRun).ifPresent(ServiceRun::forceStop));
        service.setOnOpenFile(path -> run(() -> Finder.open(path), "Could not open " + Names.of(path)));
        service.setOnOpenLink(uri -> getHostServices().showDocument(uri.toString()));
        loadServiceBuilds();
    }

    private static int port(DashboardPreferences preferences, DashboardPreferences.Key key, int otherwise) {
        try {
            return preferences.get(key).map(String::strip).map(Integer::valueOf).orElse(otherwise);
        } catch (NumberFormatException e) {
            return otherwise;
        }
    }

    /**
     * Reads the builds in the IKE Service tab's folder, then finds a JDK for the one chosen. With no folder, or none of
     * its builds made, the builds are those downloaded from Nexus. Nexus is asked for its newest either way.
     */
    private void loadServiceBuilds() {
        Optional<Path> folder = servicePreferences.get(DashboardPreferences.Key.SERVICE_FOLDER).map(Path::of);
        Optional<Path> jar = servicePreferences.get(DashboardPreferences.Key.SERVICE_JAR).map(Path::of);
        files.submit(() -> {
            List<TinkarService.Build> found = folder.map(TinkarService::builds).orElse(List.of());
            boolean fromNexus = found.isEmpty();
            List<TinkarService.Build> builds = fromNexus ? TinkarService.builds(ServiceDownload.folder(settings)) : found;
            Optional<TinkarService.Build> chosen = jar.flatMap(path -> builds.stream().filter(build -> build.jar().equals(path))
                    .findFirst()).or(() -> builds.stream().findFirst());
            TinkarService.Source source = fromNexus ? TinkarService.Source.NONE
                    : folder.map(TinkarService::source).orElse(TinkarService.Source.NONE);
            Platform.runLater(() -> view.service().setBuilds(folder, builds, jar, source, fromNexus));
            findServiceJdk(chosen.orElse(null));
            checkServiceOnNexus();
        });
    }

    /**
     * Asks Nexus whether it has a newer tinkar-service than the one downloaded, for the Notices screen. With none
     * downloaded there is nothing to say; a check that fails leaves the notice as it was.
     */
    private void checkServiceUpdate() {
        Path folder = ServiceDownload.folder(settings);
        if (TinkarService.builds(folder).isEmpty()) {
            Platform.runLater(() -> view.setServiceUpdate(Optional.empty()));
            return;
        }
        try {
            Optional<ServiceDownload.Update> update = ServiceDownload.newest(RepositoryHttpClients.newClient(), KometReleases.PUBLIC_URL)
                    .flatMap(offer -> ServiceDownload.update(folder, offer));
            Platform.runLater(() -> view.setServiceUpdate(update));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            // The notice stays as it was until Nexus answers.
        }
    }

    /** Asks Nexus for its newest tinkar-service build, for the IKE Service tab. */
    private void checkServiceOnNexus() {
        checks.submit(() -> {
            try {
                Optional<ServiceDownload.Offer> offer = ServiceDownload.newest(RepositoryHttpClients.newClient(), KometReleases.PUBLIC_URL);
                boolean placed = offer.map(found -> ServiceDownload.placed(ServiceDownload.folder(settings), found)).orElse(false);
                Platform.runLater(() -> view.service().setNexus(offer, placed, offer.isPresent() ? Optional.empty()
                        : Optional.of("no tinkar-service build is deployed there")));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                Platform.runLater(() -> view.service().setNexus(Optional.empty(), false, Optional.of(String.valueOf(e.getMessage()))));
            }
        });
    }

    /**
     * Downloads a tinkar-service build from Nexus into the folder beside the Komets installed, then, when asked,
     * starts it on a store.
     */
    private void downloadService(ServiceDownload.Offer offer, Optional<ServicePane.DownloadStart> then) {
        if (!serviceDownloading.compareAndSet(false, true)) {
            return;
        }
        ServicePane service = view.service();
        service.setDownloading(true);
        view.setServiceDownloading(true);
        Transfer transfer = new Transfer("tinkar-service " + offer.fileVersion() + " from Nexus");
        view.showTransfer(transfer, Optional.empty());
        Path folder = ServiceDownload.folder(settings);
        submitTransfer(() -> {
            try {
                if (!transfer.started()) {
                    return;
                }
                TinkarService.Build build = ServiceDownload.download(RepositoryHttpClients.newClient(), offer, folder,
                        settings.localRepository(), transfer, transfer::cancelWith, jar -> {
                            ServiceRun running = serviceRun;
                            return running != null && running.exitStatus().isEmpty() && running.launch().build().jar().equals(jar);
                        });
                transfer.finished(Transfer.State.DONE, "Downloaded tinkar-service " + offer.fileVersion() + " to " + Names.of(folder));
                servicePreferences.put(DashboardPreferences.Key.SERVICE_JAR, build.jar().toString());
                Platform.runLater(() -> {
                    view.setMessage("Downloaded tinkar-service " + offer.version() + " to " + folder);
                    then.ifPresent(start -> startService(new ServicePane.StartRequest(build, start.store(), start.restPort(),
                            start.grpcPort())));
                });
            } catch (CancellationException e) {
                transfer.finished(Transfer.State.CANCELLED, "Cancelled. The part already downloaded is kept, so the next try continues from there.");
            } catch (Exception e) {
                transfer.finished(Transfer.State.FAILED, "Could not download tinkar-service: " + e.getMessage());
                Platform.runLater(() -> service.setRefusals(List.of("Could not download tinkar-service: " + e.getMessage())));
            } finally {
                serviceDownloading.set(false);
                Optional<ServiceDownload.Update> update = ServiceDownload.update(folder, offer);
                Platform.runLater(() -> {
                    service.setDownloading(false);
                    view.setServiceDownloading(false);
                    view.setServiceUpdate(update);
                    loadServiceBuilds();
                });
            }
        });
    }

    /** The Komet Web tab: the port kept in the preferences, and its downloads, starts and stops. */
    private void wireKometWeb(DashboardPreferences preferences) {
        KometWebPane kometWeb = view.kometWeb();
        kometWeb.setPort(port(preferences, DashboardPreferences.Key.KOMET_WEB_PORT, KometWebServer.DEFAULT_PORT));
        kometWeb.setOnDownload(offer -> downloadKometWeb(offer, java.util.OptionalInt.empty()));
        kometWeb.setOnStart(this::startKometWeb);
        kometWeb.setOnStop(() -> Optional.ofNullable(kometWebServer).ifPresent(server -> {
            server.stop();
            kometWebServer = null;
            kometWeb.setServing(Optional.empty());
            view.setMessage("Stopped serving Komet Web");
        }));
        kometWeb.setOnShowService(view::showService);
        kometWeb.setOnOpenLink(uri -> getHostServices().showDocument(uri.toString()));
        loadKometWeb();
    }

    /** Reads the Komet Web build downloaded, then asks Nexus for its newest. */
    private void loadKometWeb() {
        files.submit(() -> {
            Optional<KometWebDownload.Installed> installed = KometWebDownload.installed(KometWebDownload.folder(settings));
            Platform.runLater(() -> view.kometWeb().setInstalled(installed));
            checkKometWebOnNexus();
        });
    }

    /** Asks Nexus for its newest Komet Web build, for the Komet Web tab. */
    private void checkKometWebOnNexus() {
        checks.submit(() -> {
            try {
                Optional<KometWebDownload.Offer> offer = KometWebDownload.newest(RepositoryHttpClients.newClient(), KometReleases.PUBLIC_URL);
                boolean placed = offer.map(found -> KometWebDownload.placed(KometWebDownload.folder(settings), found)).orElse(false);
                Platform.runLater(() -> view.kometWeb().setNexus(offer, placed, offer.isPresent() ? Optional.empty()
                        : Optional.of("no Komet Web build is deployed there")));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                Platform.runLater(() -> view.kometWeb().setNexus(Optional.empty(), false, Optional.of(String.valueOf(e.getMessage()))));
            }
        });
    }

    /**
     * Asks Nexus whether it has a newer Komet Web than the one downloaded, for the Notices screen. With none
     * downloaded there is nothing to say; a check that fails leaves the notice as it was.
     */
    private void checkKometWebUpdate() {
        Path folder = KometWebDownload.folder(settings);
        if (KometWebDownload.installed(folder).isEmpty()) {
            Platform.runLater(() -> view.setKometWebUpdate(Optional.empty()));
            return;
        }
        try {
            Optional<KometWebDownload.Update> update = KometWebDownload.newest(RepositoryHttpClients.newClient(), KometReleases.PUBLIC_URL)
                    .flatMap(offer -> KometWebDownload.update(folder, offer));
            Platform.runLater(() -> view.setKometWebUpdate(update));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            // The notice stays as it was until Nexus answers.
        }
    }

    /**
     * Downloads a Komet Web build from Nexus into the folder beside the Komets installed, then, when given a port,
     * serves it there.
     */
    private void downloadKometWeb(KometWebDownload.Offer offer, java.util.OptionalInt thenServeOn) {
        if (!kometWebDownloading.compareAndSet(false, true)) {
            return;
        }
        KometWebPane kometWeb = view.kometWeb();
        kometWeb.setDownloading(true);
        view.setKometWebDownloading(true);
        Transfer transfer = new Transfer("Komet Web " + offer.fileVersion() + " from Nexus");
        view.showTransfer(transfer, Optional.empty());
        Path folder = KometWebDownload.folder(settings);
        submitTransfer(() -> {
            try {
                if (!transfer.started()) {
                    return;
                }
                KometWebDownload.Installed installed = KometWebDownload.download(RepositoryHttpClients.newClient(), offer, folder,
                        settings.localRepository(), transfer, transfer::cancelWith, path -> {
                            KometWebServer server = kometWebServer;
                            return server != null && server.root().equals(path.toAbsolutePath().normalize());
                        });
                transfer.finished(Transfer.State.DONE, "Downloaded Komet Web " + offer.fileVersion() + " to " + Names.of(folder));
                Platform.runLater(() -> {
                    view.setMessage("Downloaded Komet Web " + offer.version() + " to " + folder);
                    kometWeb.setInstalled(Optional.of(installed));
                    thenServeOn.ifPresent(this::startKometWeb);
                });
            } catch (CancellationException e) {
                transfer.finished(Transfer.State.CANCELLED, "Cancelled. The part already downloaded is kept, so the next try continues from there.");
            } catch (Exception e) {
                transfer.finished(Transfer.State.FAILED, "Could not download Komet Web: " + e.getMessage());
                Platform.runLater(() -> kometWeb.setRefusals(List.of("Could not download Komet Web: " + e.getMessage())));
            } finally {
                kometWebDownloading.set(false);
                Optional<KometWebDownload.Update> update = KometWebDownload.update(folder, offer);
                Platform.runLater(() -> {
                    kometWeb.setDownloading(false);
                    view.setKometWebDownloading(false);
                    view.setKometWebUpdate(update);
                    loadKometWeb();
                });
            }
        });
    }

    /**
     * Serves the Komet Web build downloaded on a port and opens it in the browser; with none downloaded, downloads
     * the newest from Nexus first. It calls the service the IKE Service tab started, on whatever port that runs.
     */
    private void startKometWeb(int port) {
        if (kometWebServer != null) {
            view.kometWeb().setRefusals(List.of("Komet Web is already served. Stop it first."));
            return;
        }
        servicePreferences.put(DashboardPreferences.Key.KOMET_WEB_PORT, String.valueOf(port));
        files.submit(() -> {
            Optional<KometWebDownload.Installed> installed = KometWebDownload.installed(KometWebDownload.folder(settings));
            if (installed.isEmpty()) {
                try {
                    Optional<KometWebDownload.Offer> offer = KometWebDownload.newest(RepositoryHttpClients.newClient(), KometReleases.PUBLIC_URL);
                    Platform.runLater(() -> offer.ifPresentOrElse(found -> downloadKometWeb(found, java.util.OptionalInt.of(port)),
                            () -> view.kometWeb().setRefusals(List.of("No Komet Web is downloaded, and Nexus has none to download."))));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (Exception e) {
                    Platform.runLater(() -> view.kometWeb().setRefusals(List.of("Could not ask Nexus for Komet Web: " + e.getMessage())));
                }
                return;
            }
            if (!TinkarService.portFree(port)) {
                Platform.runLater(() -> view.kometWeb().setRefusals(List.of("Port " + port + " is in use. Choose another.")));
                return;
            }
            try {
                KometWebServer server = KometWebServer.start(installed.get().folder(), port, () -> Optional.ofNullable(serviceRun)
                        .filter(run -> run.exitStatus().isEmpty())
                        .map(run -> "http://localhost:" + run.launch().restPort()));
                kometWebServer = server;
                Platform.runLater(() -> {
                    view.kometWeb().setServing(Optional.of(server));
                    view.setMessage("Serving Komet Web " + installed.get().fileVersion() + " at " + server.url());
                    getHostServices().showDocument(server.url().toString());
                });
            } catch (IOException e) {
                Platform.runLater(() -> view.kometWeb().setRefusals(List.of("Could not serve Komet Web: " + e.getMessage())));
            }
        });
    }

    /**
     * The JDK the service runs on: the one the person chose, else one of the release the build was made for,
     * from {@code JAVA_HOME} or, on macOS, {@code java_home}. Read off the window's thread.
     */
    private void findServiceJdk(TinkarService.Build build) {
        Optional<Path> chosen = servicePreferences.get(DashboardPreferences.Key.SERVICE_JDK).map(Path::of);
        Runnable find = () -> {
            int feature = build == null || build.jdk() == 0 ? Runtime.version().feature() : build.jdk();
            Optional<TinkarService.Jdk> jdk = chosen.flatMap(TinkarService::jdk)
                    .or(() -> TinkarService.findJdk(feature, System.getenv("JAVA_HOME")));
            Platform.runLater(() -> view.service().setJdk(jdk));
        };
        if (Platform.isFxApplicationThread()) {
            files.submit(find);
        } else {
            find.run();
        }
    }

    /** Starts tinkar-service on a store, unless something stands in the way, which the tab then says. */
    private void startService(ServicePane.StartRequest request) {
        ServiceRun running = serviceRun;
        if (running != null && running.exitStatus().isEmpty()) {
            view.service().setRefusals(List.of("A tinkar-service is already running. Stop it first."));
            return;
        }
        servicePreferences.put(DashboardPreferences.Key.SERVICE_REST_PORT, String.valueOf(request.restPort()));
        servicePreferences.put(DashboardPreferences.Key.SERVICE_GRPC_PORT, String.valueOf(request.grpcPort()));
        Optional<Path> jdkChoice = servicePreferences.get(DashboardPreferences.Key.SERVICE_JDK).map(Path::of);
        KnowledgeBase store = request.store();
        files.submit(() -> {
            Optional<TinkarService.Jdk> jdk = jdkChoice.flatMap(TinkarService::jdk)
                    .or(() -> TinkarService.findJdk(request.build().jdk() == 0 ? Runtime.version().feature() : request.build().jdk(),
                            System.getenv("JAVA_HOME")));
            if (jdk.isEmpty()) {
                int feature = request.build().jdk() == 0 ? Runtime.version().feature() : request.build().jdk();
                Platform.runLater(() -> view.service().setRefusals(List.of("No Java " + feature + " JDK found. Install one, such as"
                        + " Azul Zulu or Eclipse Temurin " + feature + ", or choose its home folder.")));
                return;
            }
            long data = dataBytes.computeIfAbsent(store.path(), path -> {
                try {
                    return HeapSizing.dataBytes(store);
                } catch (IOException e) {
                    return store.sizeBytes();
                }
            });
            HeapSizing.Need need = HeapSizing.override(heapStores, store)
                    .orElseGet(() -> HeapSizing.needed(HeapSizing.Rule.read(heapPreferences), store, data));
            TinkarService.Launch launch = new TinkarService.Launch(request.build(), jdk.get(), store, need,
                    request.restPort(), request.grpcPort());
            List<String> refusals = TinkarService.refusals(launch, TinkarService::portFree);
            if (!refusals.isEmpty()) {
                Platform.runLater(() -> view.service().setRefusals(refusals));
                return;
            }
            try {
                ServiceRun started = TinkarService.start(launch, settings.logFolder());
                serviceRun = started;
                started.onExit(() -> Platform.runLater(() -> {
                    view.service().refresh();
                    view.kometWeb().setService(Optional.of(started));
                    view.setMessage(started.endedAsExpected() ? "tinkar-service stopped"
                            : "tinkar-service stopped before it was ready. Its log says why.");
                }));
                Platform.runLater(() -> {
                    view.service().setRun(Optional.of(started));
                    view.kometWeb().setService(Optional.of(started));
                    view.setLastLog(started.log());
                    view.setMessage("Starting tinkar-service on " + Names.of(store.name()) + " with " + need.text());
                });
            } catch (IOException e) {
                Platform.runLater(() -> view.service().setRefusals(List.of("Could not start tinkar-service: " + e.getMessage())));
            }
        });
    }

    /**
     * What a store is launched with in a Komet, on this machine as it is now: the rule and any override
     * from the preferences, the store's data measured once per refresh, and the Komets running.
     */
    private HeapSizing.Plan heapPlan(KometInstallation komet, KnowledgeBase knowledgeBase) {
        long data = dataBytes.computeIfAbsent(knowledgeBase.path(), path -> {
            try {
                return HeapSizing.dataBytes(knowledgeBase);
            } catch (IOException e) {
                return knowledgeBase.sizeBytes();
            }
        });
        return HeapSizing.plan(HeapSizing.Rule.read(heapPreferences), knowledgeBase, data,
                HeapSizing.override(heapStores, knowledgeBase), komet,
                HeapSizing.Machine.current(komets));
    }

    /** The Memory window for a store; what the person changes is kept in the preferences. */
    private void editHeap(KnowledgeBase knowledgeBase) {
        HeapSizing.Rule rule = HeapSizing.Rule.read(heapPreferences);
        Preferences stores = heapStores;
        long data = dataBytes.getOrDefault(knowledgeBase.path(), knowledgeBase.sizeBytes());
        HeapView.edit(view.getScene().getWindow(), knowledgeBase, rule, HeapSizing.override(stores, knowledgeBase),
                HeapSizing.needed(rule, knowledgeBase, data))
                .ifPresent(edit -> {
            edit.rule().write(heapPreferences);
            view.browser().setHeapRule(edit.rule());
            HeapSizing.setOverride(stores, knowledgeBase, edit.override());
            view.heapChanged();
            view.setMessage(edit.override().map(need -> Names.of(knowledgeBase.name()) + " opens with " + need.text())
                    .orElse(Names.of(knowledgeBase.name()) + " opens with the memory the dashboard works out for it"));
        });
    }

    /** Shows what creating a knowledge base would do; Nexus is read to pin its knowledge sources, and nothing is written. */
    private void draftKnowledgeBase(KnowledgeBaseProject project) {
        NewKnowledgeBaseForm form = view.newKnowledgeBase();
        runMaven("kb-draft-" + project.name(), (creation, line) -> creation.draft(project, line),
                () -> form.working("Drafting " + project.name() + ": finding each knowledge source's exact version on Nexus …"),
                form::progress, outcome -> form.drafted(project, outcome), form::failed);
    }

    /**
     * Creates the knowledge base the draft showed: its project, its git repository with one commit, and
     * a validation that every knowledge source resolves. The Projects tab then shows it.
     */
    private void createKnowledgeBase(KnowledgeBaseProject project) {
        NewKnowledgeBaseForm form = view.newKnowledgeBase();
        runMaven("kb-new-" + project.name(), (creation, line) -> creation.create(project, line),
                () -> form.working("Creating " + project.name() + " in " + project.folder() + " …"),
                form::progress, outcome -> {
                    form.created(project, outcome);
                    if (outcome.succeeded()) {
                        view.setMessage("Created " + Names.of(project.name()) + " in " + project.folder());
                        showProjectAfterRefresh = project.folder();
                        refresh();                           // its name is now one in use
                    }
                }, form::failed);
    }

    /** Runs a phase of a project's own build, {@code verify} or {@code deploy}, shown on the Projects tab. */
    private void buildProject(KnowledgeBaseProjectFolder project, String phase) {
        ProjectsPane projects = view.projects();
        Path folder = project.folder();
        boolean deploy = "deploy".equals(phase);
        runMaven("kb-" + phase + "-" + project.artifactId(), (creation, line) -> creation.build(folder, phase, line),
                () -> projects.working(folder, (deploy ? "Deploying " : "Building ") + project.artifactId() + " …"),
                projects::progress, outcome -> {
                    projects.built(folder, phase, outcome);
                    view.setMessage((outcome.succeeded() ? (deploy ? "Deployed " : "Built ") : "Could not " + (deploy ? "deploy " : "build "))
                            + Names.of(project.artifactId()));
                    refresh();                               // when it was last built, and what is uncommitted
                }, reason -> projects.failed(folder, reason));
    }

    /**
     * Checks what giving a repository inside a knowledge base its remote would do, or does it, with git
     * alone. The sync state is read again afterwards, so the folder's detail shows the remote.
     */
    private void repositoryRemote(Path folder, String address, boolean add, boolean send) {
        if (git.isEmpty()) {
            view.repositoryRemoteAdded(folder, Optional.of("git is not installed, so the remote cannot be added."));
            return;
        }
        view.repositoryWorking(folder);
        // A person's preferences go on a branch named for the knowledge base, so one remote can keep them all.
        String personal = view.selected().map(KnowledgeBaseFamily::name).orElse(folder.getParent().getFileName().toString());
        files.submit(() -> {
            if (!add) {
                RepositoryRemote.Check check = RepositoryRemote.check(git.get(), folder, address, personal, send);
                Platform.runLater(() -> view.repositoryChecked(check));
                return;
            }
            try {
                RepositoryRemote.add(git.get().as(Authors.current()), folder, address, personal, send);
                Platform.runLater(() -> {
                    view.repositoryRemoteAdded(folder, Optional.empty());
                    view.setMessage("Added the remote of " + Names.of(folder.getParent().getFileName()) + "'s "
                            + (RepositoryRemote.Kind.of(folder) == RepositoryRemote.Kind.PREFERENCES ? "preferences" : "change sets"));
                });
            } catch (IOException e) {
                Platform.runLater(() -> view.repositoryRemoteAdded(folder, Optional.of(e.getMessage())));
            }
            Platform.runLater(this::refresh);               // the folder's repositories are read again
        });
    }

    /** Commits a person's preferences and pushes them to their remote, because the person chose to. */
    private void repositorySend(Path folder) {
        if (git.isEmpty()) {
            view.repositorySent(folder, "", Optional.of("git is not installed, so nothing was sent."));
            return;
        }
        view.repositoryWorking(folder);
        files.submit(() -> {
            try {
                String done = RepositoryRemote.send(git.get().as(Authors.current()), folder);
                Platform.runLater(() -> view.repositorySent(folder, done, Optional.empty()));
            } catch (IOException e) {
                Platform.runLater(() -> view.repositorySent(folder, "", Optional.of(e.getMessage())));
            }
            Platform.runLater(this::refresh);               // what is uncommitted and unpushed is read again
        });
    }

    /** Makes an empty working set in the projects folder; projects are added to it afterwards. */
    private void newWorkingSet(String name, String groupId) {
        ProjectsPane projects = view.projects();
        Path folder = settings.projects().resolve(name);
        runMaven("ws-new-" + name, (creation, line) -> creation.newWorkingSet(settings.projects(), name, groupId, line),
                () -> projects.working(folder, "Making " + name + " …"), projects::progress, outcome -> {
                    projects.finished(folder, "Made " + name + ". Add a project to it from the project's own page.",
                            name + " was not made", outcome);
                    if (outcome.succeeded()) {
                        view.setMessage("Made the working set " + Names.of(name));
                        showProjectAfterRefresh = folder;
                    }
                    refresh();
                }, reason -> projects.failed(folder, reason));
    }

    /**
     * Adds a project to a working set, or removes a member from one. Either way its folder moves: into
     * the working set's folder, or back out into the projects folder.
     */
    private void changeMember(KnowledgeBaseProjectFolder project, KnowledgeBaseProjectFolder workingSet, boolean add) {
        ProjectsPane projects = view.projects();
        Path from = project.folder();
        String name = from.getFileName().toString();
        Path to = add ? workingSet.folder().resolve(name) : settings.projects().resolve(name);
        String set = workingSet.artifactId();
        runMaven("ws-" + (add ? "add-" : "remove-") + name,
                (creation, line) -> add ? creation.addToWorkingSet(workingSet.folder(), from, line)
                        : creation.removeFromWorkingSet(workingSet.folder(), name, settings.projects(), line),
                () -> projects.working(from, (add ? "Adding " + name + " to " : "Removing " + name + " from ") + set + " …"),
                projects::progress, outcome -> {
                    Path now = outcome.succeeded() ? to : from;
                    projects.finished(now, add ? "Added to " + set + "." : "Removed from " + set + ".",
                            add ? name + " was not added to " + set : name + " was not removed from " + set, outcome);
                    showProjectAfterRefresh = now;
                    refresh();                               // where its folder is now, and what the working set lists
                }, reason -> projects.failed(from, reason));
    }

    /**
     * Checks what giving a project its remote would do, or does it: origin, the POM's scm, a commit, and
     * the push. The remote is the project's own, not that of the knowledge base it builds.
     */
    private void remoteProject(KnowledgeBaseProjectFolder project, String url, boolean publish) {
        ProjectsPane projects = view.projects();
        Path folder = project.folder();
        runMaven("kb-remote-" + (publish ? "" : "draft-") + project.artifactId(),
                (creation, line) -> publish ? creation.remotePublish(folder, url, line) : creation.remoteDraft(folder, url, line),
                () -> projects.working(folder, publish ? "Adding the remote and pushing " + project.artifactId() + " …"
                        : "Asking the remote what it has …"),
                projects::progress, outcome -> {
                    if (publish) {
                        projects.remoteAdded(folder, outcome);
                        if (outcome.succeeded()) {
                            view.setMessage("Added the remote of " + Names.of(project.artifactId()));
                        }
                        refresh();                           // its repository now has a remote
                    } else {
                        projects.remoteDrafted(folder, url, outcome);
                    }
                }, reason -> projects.failed(folder, reason));
    }

    /**
     * Runs Maven for a knowledge-base project, off the JavaFX thread: each line is shown as it is
     * written, everything is kept in a log, and whoever asked is told how it ended. One runs at a time.
     */
    private void runMaven(String logName, MavenStep step, Runnable started, java.util.function.Consumer<String> progress,
                          java.util.function.Consumer<KnowledgeBaseCreation.Outcome> ended, java.util.function.Consumer<String> failed) {
        KnowledgeBaseCreation.Prerequisites prerequisites = KnowledgeBaseCreation.prerequisites();
        view.newKnowledgeBase().setPrerequisites(prerequisites.missing());
        if (!prerequisites.missing().isEmpty()) {
            failed.accept(String.join(" ", prerequisites.missing()));
            return;
        }
        java.util.concurrent.Future<?> running = mavenRun;
        if (running != null && !running.isDone()) {
            failed.accept("Maven is already running for another knowledge base. Try again once it has finished.");
            return;
        }
        started.run();
        mavenRun = maven.submit(() -> {
            try {
                KnowledgeBaseCreation.Outcome outcome = step.run(new KnowledgeBaseCreation(prerequisites),
                        line -> Platform.runLater(() -> progress.accept(line)));
                Path log = settings.logFolder().resolve(logName + "-"
                        + java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".log");
                Files.createDirectories(log.getParent());
                Files.write(log, outcome.lines());
                Platform.runLater(() -> {
                    view.setLastLog(log);
                    ended.accept(outcome);
                });
            } catch (InterruptedException e) {
                Platform.runLater(() -> failed.accept("Cancelled."));
            } catch (Exception e) {
                Platform.runLater(() -> failed.accept(e.getMessage() == null ? e.toString() : e.getMessage()));
            }
        });
    }

    /** One run of Maven for a knowledge-base project. */
    @FunctionalInterface
    private interface MavenStep {
        KnowledgeBaseCreation.Outcome run(KnowledgeBaseCreation creation, java.util.function.Consumer<String> line) throws Exception;
    }

    private void run(Action action, String failure) {
        try {
            action.run();
        } catch (Exception e) {
            view.setMessage(failure + ": " + e.getMessage());
        }
    }

    /** Something that may fail. */
    @FunctionalInterface
    private interface Action {
        void run() throws Exception;
    }
}
