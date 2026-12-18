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

import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * The computed notices of the landing page (the IKE Dashboard design, decision 14): facts about this
 * machine against the world, which no one writes. Each comes from a check the dashboard already makes;
 * this only turns their findings into cards, each with one action, ordered by urgency. It does no IO.
 */
public final class Notices {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());

    private Notices() {
    }

    /**
     * What the notices are computed from: the findings of the dashboard's checks so far.
     *
     * @param families     the managed knowledge bases in {@code ~/Solor}
     * @param unmanaged    the entries in {@code ~/Solor} the dashboard does not manage
     * @param statuses     the newer-build check's finding for each, by name
     * @param nexusChecked when Nexus was last asked, and whether that worked
     * @param komets       the Komets installed, newest first
     * @param kometRelease the newest Komet build found, if one was
     * @param catalog      what Nexus offers, once asked
     * @param sync         the sync state of the repositories inside each store, by its folder
     * @param collections  the collections whose knowledge bases are kept at hand, downloaded or not
     * @param newOnNexus   the knowledge bases on Nexus that are new to this dashboard, each by its
     *                     {@link KnownKnowledgeBases#key key}: first seen after its first look, with no copy here since
     * @param dashboard    where the dashboard runs and the newest build of it, when it runs as an application
     * @param trialCopies  the trial copies in the knowledge-base folder, whatever their age ({@link TrialCopy#find})
     * @param now          the time the notices are for
     * @param login        what is wrong with the Nexus login, when something is (IKE-Network/ike-issues#1484)
     * @param service      a newer tinkar-service on Nexus than the one downloaded, when there is one
     * @param kometWeb     a newer Komet Web on Nexus than the one downloaded, when there is one
     */
    public record Inputs(List<KnowledgeBaseFamily> families, List<KnowledgeBase> unmanaged, Map<String, BuildStatus> statuses,
                         Optional<Notice.Freshness> nexusChecked, List<KometInstallation> komets, Optional<KometRelease> kometRelease,
                         Optional<NexusCatalog.Catalog> catalog, Map<Path, List<RepositorySync.Status>> sync,
                         Set<String> collections, Set<String> newOnNexus, Optional<SelfUpdate.State> dashboard,
                         List<TrialCopy.Found> trialCopies, Instant now, Optional<NexusLogin.Problem> login,
                         Optional<ServiceDownload.Update> service, Optional<KometWebDownload.Update> kometWeb) {

        /**
         * Copies the collections.
         *
         * @param families     the managed knowledge bases
         * @param unmanaged    the entries not managed
         * @param statuses     the newer-build findings
         * @param nexusChecked when Nexus was last asked
         * @param komets       the Komets installed
         * @param kometRelease the newest Komet build found
         * @param catalog      what Nexus offers
         * @param sync         the repositories' sync states
         * @param collections  the collections tracked
         * @param newOnNexus   the knowledge bases new to this dashboard
         * @param dashboard    where the dashboard runs and its newest build
         * @param trialCopies  the trial copies
         * @param now          the time
         * @param login        what is wrong with the Nexus login
         * @param service      a newer tinkar-service than the one downloaded
         * @param kometWeb     a newer Komet Web than the one downloaded
         */
        public Inputs {
            trialCopies = List.copyOf(trialCopies);
            families = List.copyOf(families);
            unmanaged = List.copyOf(unmanaged);
            statuses = Map.copyOf(statuses);
            komets = List.copyOf(komets);
            sync = Map.copyOf(sync);
            collections = Set.copyOf(collections);
            newOnNexus = Set.copyOf(newOnNexus);
            java.util.Objects.requireNonNull(login, "login");
            java.util.Objects.requireNonNull(service, "service");
            java.util.Objects.requireNonNull(kometWeb, "kometWeb");
        }

        /**
         * The findings with no newer Komet Web among them.
         *
         * @param families     the managed knowledge bases
         * @param unmanaged    the entries not managed
         * @param statuses     the newer-build findings
         * @param nexusChecked when Nexus was last asked
         * @param komets       the Komets installed
         * @param kometRelease the newest Komet build found
         * @param catalog      what Nexus offers
         * @param sync         the repositories' sync states
         * @param collections  the collections tracked
         * @param newOnNexus   the knowledge bases new to this dashboard
         * @param dashboard    where the dashboard runs and its newest build
         * @param trialCopies  the trial copies
         * @param now          the time
         * @param login        what is wrong with the Nexus login
         * @param service      a newer tinkar-service than the one downloaded
         */
        public Inputs(List<KnowledgeBaseFamily> families, List<KnowledgeBase> unmanaged, Map<String, BuildStatus> statuses,
                      Optional<Notice.Freshness> nexusChecked, List<KometInstallation> komets, Optional<KometRelease> kometRelease,
                      Optional<NexusCatalog.Catalog> catalog, Map<Path, List<RepositorySync.Status>> sync,
                      Set<String> collections, Set<String> newOnNexus, Optional<SelfUpdate.State> dashboard,
                      List<TrialCopy.Found> trialCopies, Instant now, Optional<NexusLogin.Problem> login,
                      Optional<ServiceDownload.Update> service) {
            this(families, unmanaged, statuses, nexusChecked, komets, kometRelease, catalog, sync, collections, newOnNexus,
                    dashboard, trialCopies, now, login, service, Optional.empty());
        }

        /**
         * The findings with no newer tinkar-service among them.
         *
         * @param families     the managed knowledge bases
         * @param unmanaged    the entries not managed
         * @param statuses     the newer-build findings
         * @param nexusChecked when Nexus was last asked
         * @param komets       the Komets installed
         * @param kometRelease the newest Komet build found
         * @param catalog      what Nexus offers
         * @param sync         the repositories' sync states
         * @param collections  the collections tracked
         * @param newOnNexus   the knowledge bases new to this dashboard
         * @param dashboard    where the dashboard runs and its newest build
         * @param trialCopies  the trial copies
         * @param now          the time
         * @param login        what is wrong with the Nexus login
         */
        public Inputs(List<KnowledgeBaseFamily> families, List<KnowledgeBase> unmanaged, Map<String, BuildStatus> statuses,
                      Optional<Notice.Freshness> nexusChecked, List<KometInstallation> komets, Optional<KometRelease> kometRelease,
                      Optional<NexusCatalog.Catalog> catalog, Map<Path, List<RepositorySync.Status>> sync,
                      Set<String> collections, Set<String> newOnNexus, Optional<SelfUpdate.State> dashboard,
                      List<TrialCopy.Found> trialCopies, Instant now, Optional<NexusLogin.Problem> login) {
            this(families, unmanaged, statuses, nexusChecked, komets, kometRelease, catalog, sync, collections, newOnNexus,
                    dashboard, trialCopies, now, login, Optional.empty());
        }

        /**
         * The findings with nothing wrong with the Nexus login.
         *
         * @param families     the managed knowledge bases
         * @param unmanaged    the entries not managed
         * @param statuses     the newer-build findings
         * @param nexusChecked when Nexus was last asked
         * @param komets       the Komets installed
         * @param kometRelease the newest Komet build found
         * @param catalog      what Nexus offers
         * @param sync         the repositories' sync states
         * @param collections  the collections tracked
         * @param newOnNexus   the knowledge bases new to this dashboard
         * @param dashboard    where the dashboard runs and its newest build
         * @param trialCopies  the trial copies
         * @param now          the time
         */
        public Inputs(List<KnowledgeBaseFamily> families, List<KnowledgeBase> unmanaged, Map<String, BuildStatus> statuses,
                      Optional<Notice.Freshness> nexusChecked, List<KometInstallation> komets, Optional<KometRelease> kometRelease,
                      Optional<NexusCatalog.Catalog> catalog, Map<Path, List<RepositorySync.Status>> sync,
                      Set<String> collections, Set<String> newOnNexus, Optional<SelfUpdate.State> dashboard,
                      List<TrialCopy.Found> trialCopies, Instant now) {
            this(families, unmanaged, statuses, nexusChecked, komets, kometRelease, catalog, sync, collections, newOnNexus,
                    dashboard, trialCopies, now, Optional.empty());
        }

        /**
         * The findings with no trial copy among them.
         *
         * @param families     the managed knowledge bases
         * @param unmanaged    the entries not managed
         * @param statuses     the newer-build findings
         * @param nexusChecked when Nexus was last asked
         * @param komets       the Komets installed
         * @param kometRelease the newest Komet build found
         * @param catalog      what Nexus offers
         * @param sync         the repositories' sync states
         * @param collections  the collections tracked
         * @param newOnNexus   the knowledge bases new to this dashboard
         * @param dashboard    where the dashboard runs and its newest build
         * @param now          the time
         */
        public Inputs(List<KnowledgeBaseFamily> families, List<KnowledgeBase> unmanaged, Map<String, BuildStatus> statuses,
                      Optional<Notice.Freshness> nexusChecked, List<KometInstallation> komets, Optional<KometRelease> kometRelease,
                      Optional<NexusCatalog.Catalog> catalog, Map<Path, List<RepositorySync.Status>> sync,
                      Set<String> collections, Set<String> newOnNexus, Optional<SelfUpdate.State> dashboard, Instant now) {
            this(families, unmanaged, statuses, nexusChecked, komets, kometRelease, catalog, sync, collections, newOnNexus,
                    dashboard, List.of(), now, Optional.empty());
        }
    }

    /**
     * The notices, most urgent first, without those the person dismissed.
     *
     * @param inputs    the findings
     * @param dismissed whether a notice's id was dismissed
     * @return the notices
     */
    public static List<Notice> compute(Inputs inputs, Predicate<String> dismissed) {
        List<Notice> notices = new ArrayList<>();
        inputs.login().ifPresent(problem -> notices.add(signIn(problem)));
        for (KnowledgeBaseFamily family : inputs.families()) {
            family.latest().ifPresent(copy -> {
                inputs.sync().getOrDefault(copy.path(), List.of())
                        .forEach(status -> sync(notices, family, status));
                noKomet(notices, family, copy, inputs);
            });
            newerBuild(notices, family, inputs);
        }
        newerKomet(notices, inputs);
        newerService(notices, inputs);
        newerKometWeb(notices, inputs);
        dashboard(notices, inputs);
        newOnNexus(notices, inputs, dismissed);
        trialCopies(notices, inputs);
        return notices.stream()
                .filter(notice -> !dismissed.test(notice.id()))
                .sorted(Comparator.comparing(Notice::urgency).thenComparing(notice -> notice.title().toLowerCase(Locale.ROOT)))
                .toList();
    }

    private static void sync(List<Notice> notices, KnowledgeBaseFamily family, RepositorySync.Status status) {
        String where = family.displayName() + ", " + status.repository().label();
        Path folder = status.repository().folder();
        Optional<NoticeAction> show = Optional.of(new NoticeAction.Show(family.name()));
        if (status.uncommitted() > 0) {
            notices.add(new Notice("sync-uncommitted:" + folder + ":" + status.uncommitted(), Notice.Urgency.AT_RISK,
                    plural(status.uncommitted(), "file", "files") + " not committed in " + where,
                    "Commit them, so they are kept in the repository and can be pushed. " + howToSync(status),
                    Optional.of(family.name()), show, Optional.empty()));
        }
        if (status.ahead() > 0) {
            notices.add(new Notice("sync-ahead:" + folder + ":" + status.ahead(), Notice.Urgency.AT_RISK,
                    plural(status.ahead(), "commit", "commits") + " not pushed from " + where,
                    "Until they are pushed they are only on this machine. " + howToSync(status),
                    Optional.of(family.name()), show, Optional.empty()));
        }
        switch (status.remote()) {
            case BEHIND -> notices.add(new Notice("sync-behind:" + folder + ":" + status.behind(), Notice.Urgency.ACTION,
                    (status.behind() < 0 ? "Commits" : plural(status.behind(), "commit", "commits")) + " to pull into " + where,
                    "The remote has changes this folder does not have. Pull them before you change the same things. " + howToSync(status),
                    Optional.of(family.name()), show, status.freshness()));
            case UNKNOWN -> notices.add(new Notice("sync-unknown:" + folder, Notice.Urgency.NEWS,
                    "Could not check " + where + " against its remote",
                    (status.problem().isBlank() ? "" : status.problem() + ". ")
                            + status.freshness().map(last -> "Last checked " + WHEN.format(last.checkedAt()) + ".")
                            .orElse("It has not been checked successfully yet, so it may be behind."),
                    Optional.of(family.name()), show, status.freshness()));
            case NONE, UNCHECKED, CURRENT -> {
            }
        }
    }

    /**
     * Komet's sync keeps the change sets and the shared data; a person's preferences are sent when they choose
     * Commit and push in the knowledge base's detail; any other repository in a store is synced with git itself.
     */
    private static String howToSync(RepositorySync.Status status) {
        String folder = status.repository().folder().getFileName() == null ? ""
                : status.repository().folder().getFileName().toString();
        return switch (folder) {
            case RepositorySync.CHANGE_SETS, RepositorySync.SHARED_CHANGE_SETS -> "Komet's sync does this.";
            case RepositorySync.PREFERENCES -> "Commit and push, in this knowledge base's Repositories, does this when you choose it.";
            default -> "Use git in " + status.repository().folder() + ".";
        };
    }

    private static void noKomet(List<Notice> notices, KnowledgeBaseFamily family, KnowledgeBase copy, Inputs inputs) {
        if (!copy.kind().opensInKomet() || LauncherChoice.choose(inputs.komets(), copy).isPresent()) {
            return;
        }
        Optional<KometRelease> fix = inputs.kometRelease().filter(release -> LauncherChoice.reads(release.version(), copy));
        String needs = LauncherChoice.requirement(copy).map(requirement -> "It needs " + requirement + ". ").orElse("");
        notices.add(new Notice("no-komet:" + copy.path() + ":" + fix.map(KometRelease::version).orElse(""),
                Notice.Urgency.ACTION, "No installed Komet opens " + family.displayName(),
                needs + fix.map(release -> "Komet " + release.version() + " does.").orElse("No Komet that can open it has been found yet."),
                Optional.of(family.name()),
                Optional.of(fix.<NoticeAction>map(NoticeAction.InstallKomet::new).orElse(new NoticeAction.Show(family.name()))),
                Optional.empty()));
    }

    private static void newerBuild(List<Notice> notices, KnowledgeBaseFamily family, Inputs inputs) {
        BuildStatus status = inputs.statuses().getOrDefault(family.name(), BuildStatus.UNCHECKED);
        if (status.state() != BuildStatus.State.NEWER) {
            return;
        }
        family.latestIdentified().ifPresent(identified -> identified.coordinate().ifPresent(coordinate -> {
            // Upgrade keeps the person's work in place (decision 20); it needs a Komet that validates the
            // new build with no window. Without one, the newer build can still be installed beside.
            boolean upgradable = LauncherChoice.chooseForLoad(inputs.komets(), identified).isPresent();
            String deployed = status.newest().map(deploy -> "Published " + WHEN.format(deploy.updated()) + ". ").orElse("");
            notices.add(new Notice("newer:" + family.name() + ":" + status.newest().map(SnapshotMetadata.Deploy::value)
                    .orElse(""), Notice.Urgency.ACTION, "A newer version of " + family.displayName() + " is on Nexus",
                    deployed + (upgradable
                            ? "Upgrade updates your folder " + identified.whereShown() + " and keeps its change sets,"
                                    + " preferences and repositories. The old version goes to the "
                                    + Finder.trashName() + "."
                            : "Install a new copy puts it in a new folder and leaves yours as it is. To upgrade your folder"
                                    + " you need Komet " + LauncherChoice.LOAD_CHANGE_SETS_SINCE + " or later."),
                    Optional.of(family.name()),
                    Optional.of(upgradable ? new NoticeAction.Upgrade(identified, coordinate, identified.kind().classifier())
                            : new NoticeAction.InstallCopy(coordinate, identified.kind().classifier())),
                    inputs.nexusChecked()));
        }));
    }

    /** The id of the notice that asks the person to sign in to Nexus, whatever is wrong with the login. */
    public static final String SIGN_IN = "nexus-sign-in";

    /**
     * The notice that asks the person to sign in to Nexus (IKE-Network/ike-issues#1484): with no login, the
     * first thing a new person does; with one Nexus refuses, what to do about it. Its one id serves every
     * problem, so a person who dismissed it is not asked again until it is restored.
     */
    static Notice signIn(NexusLogin.Problem problem) {
        return switch (problem) {
            case MISSING -> new Notice(SIGN_IN, Notice.Urgency.ACTION, "Sign in to Nexus",
                    "Knowledge bases come from IKE's Nexus, which answers only people who are signed in. Sign in with the"
                            + " Nexus user name and password you were given.",
                    Optional.empty(), Optional.of(new NoticeAction.SignIn()), Optional.empty());
            case REFUSED -> new Notice(SIGN_IN, Notice.Urgency.ACTION, "Nexus did not accept your login",
                    "Until you sign in again, the dashboard cannot list or download knowledge bases, or check them for"
                            + " newer builds.",
                    Optional.empty(), Optional.of(new NoticeAction.SignIn()), Optional.empty());
            case LOCKED -> new Notice(SIGN_IN, Notice.Urgency.ACTION, "Nexus has paused your login",
                    "After several wrong passwords, Nexus refuses a login for a few minutes. Wait, then sign in again.",
                    Optional.empty(), Optional.of(new NoticeAction.SignIn()), Optional.empty());
        };
    }

    private static void newerKomet(List<Notice> notices, Inputs inputs) {
        inputs.kometRelease()
                .filter(release -> inputs.komets().isEmpty() || release.newerThan(inputs.komets().getFirst().version()))
                .ifPresent(release -> notices.add(new Notice("komet:" + release.version(), Notice.Urgency.ACTION,
                        inputs.komets().isEmpty() ? "No Komet is installed" : "Komet " + release.version() + " is available",
                        (inputs.komets().isEmpty() ? "" : "You have Komet " + inputs.komets().getFirst().version() + ". ")
                                + "The new one installs next to the Komets you have, from " + release.source().label() + ".",
                        Optional.empty(), Optional.of(new NoticeAction.InstallKomet(release)), inputs.nexusChecked())));
    }

    /**
     * A newer tinkar-service on Nexus than the one downloaded for the IKE Service tab. Each deploy has a notice of its
     * own, so one dismissed comes back when the next is deployed.
     */
    private static void newerService(List<Notice> notices, Inputs inputs) {
        inputs.service().ifPresent(update -> {
            ServiceDownload.Offer offer = update.offer();
            notices.add(new Notice("tinkar-service:" + offer.fileVersion(), Notice.Urgency.ACTION,
                    "A newer tinkar-service is available",
                    "Build " + build(offer.fileVersion()) + " of " + offer.version() + ", deployed " + WHEN.format(offer.deployed())
                            + (offer.sizeBytes() > 0 ? ", " + DashboardCommand.size(offer.sizeBytes()) : "") + ". You have build "
                            + build(update.yours()) + ". A service running keeps running; the next Start on the"
                            + " IKE Service tab runs the new one.",
                    Optional.empty(), Optional.of(new NoticeAction.DownloadService(offer)), inputs.nexusChecked()));
        });
    }

    /**
     * A newer Komet Web on Nexus than the one downloaded for the Komet Web tab. Each deploy has a notice of its own,
     * so one dismissed comes back when the next is deployed.
     */
    private static void newerKometWeb(List<Notice> notices, Inputs inputs) {
        inputs.kometWeb().ifPresent(update -> {
            KometWebDownload.Offer offer = update.offer();
            notices.add(new Notice("komet-web:" + offer.fileVersion(), Notice.Urgency.ACTION,
                    "A newer Komet Web is available",
                    "Build " + build(offer.fileVersion()) + " of " + offer.version() + ", deployed " + WHEN.format(offer.deployed())
                            + (offer.sizeBytes() > 0 ? ", " + DashboardCommand.size(offer.sizeBytes()) : "") + ". You have build "
                            + build(update.yours()) + ". Komet Web being served keeps running; the next Start on the Komet Web"
                            + " tab serves the new one.",
                    Optional.empty(), Optional.of(new NoticeAction.DownloadKometWeb(offer)), inputs.nexusChecked()));
        });
    }

    /** A deploy's build number, the last part of its timestamped version: {@code 30} of {@code 1.0.5-20261217.151136-30}. */
    static String build(String fileVersion) {
        return fileVersion.substring(fileVersion.lastIndexOf('-') + 1);
    }

    private static void dashboard(List<Notice> notices, Inputs inputs) {
        inputs.dashboard().ifPresent(state -> {
            SelfUpdate.Placement placement = state.placement();
            if (placement.location() == SelfUpdate.Location.TRANSLOCATED) {
                notices.add(new Notice("dashboard-translocated", Notice.Urgency.ACTION,
                        "Move the IKE Dashboard into your Applications folder",
                        "macOS is running it from a temporary read-only copy, because it was opened straight from where"
                                + " it was downloaded. From there it cannot update itself. Moving it puts it in "
                                + Names.of(placement.target().getParent()) + " and restarts it. You can then delete the download.",
                        Optional.empty(), Optional.of(new NoticeAction.MoveDashboard()), Optional.empty()));
                return;
            }
            state.offered().ifPresent(release -> notices.add(new Notice("dashboard:" + release.version(),
                    Notice.Urgency.ACTION, "IKE Dashboard " + release.version() + " is available",
                    "You have " + placement.running().version() + ". "
                            + (placement.location() == SelfUpdate.Location.IN_PLACE
                            ? "The new version replaces this one and the dashboard restarts. This one is kept until the new"
                                    + " one has started."
                            : "This one is in " + Names.of(placement.running().bundle().getParent()) + ", where you cannot make"
                                    + " changes, so the new one goes in " + Names.of(placement.target().getParent())
                                    + " and starts from there.")
                            + " Komets that are running keep running.",
                    Optional.empty(), Optional.of(new NoticeAction.UpdateDashboard(release)), inputs.nexusChecked())));
        });
    }

    /**
     * The trial copies that are older than {@link TrialCopy#OLD}, counted in one notice with what they take
     * (KEC, 2026-12-03, addition 4 of decision 25). Its list opens inside it, and each copy is moved to the
     * Trash from there. Nothing moves them all at once. The notice's id names the copies, so a dismissal
     * holds until another copy grows old.
     */
    private static void trialCopies(List<Notice> notices, Inputs inputs) {
        List<TrialCopy.Found> old = TrialCopy.old(inputs.trialCopies(), inputs.now());
        if (old.isEmpty()) {
            return;
        }
        long bytes = old.stream().mapToLong(copy -> copy.folder().sizeBytes()).sum();
        boolean one = old.size() == 1;
        notices.add(new Notice("trial-copies:" + old.stream().map(copy -> copy.folder().name()).sorted()
                .collect(Collectors.joining(",")), Notice.Urgency.NEWS,
                plural(old.size(), "trial copy is", "trial copies are") + " older than " + TrialCopy.OLD_WORDS,
                (one ? "It takes " : "They take ") + DashboardCommand.size(bytes) + ". The list says what "
                        + (one ? "it is" : "each is") + " for, and " + (one ? "it" : "each") + " can be moved to the "
                        + Finder.trashName() + " from there.",
                Optional.empty(), Optional.of(new NoticeAction.TrialCopies(old)), Optional.empty()));
    }

    /**
     * The id of the notice that a knowledge base is new on Nexus. It names the knowledge base and no
     * version or deploy, so a dismissal holds however often the knowledge base is deployed again.
     *
     * @param knowledgeBase the knowledge base, at any version
     * @return the id
     */
    public static String discoveryId(Coordinate knowledgeBase) {
        return "nexus-new:" + KnownKnowledgeBases.key(knowledgeBase);
    }

    /**
     * What Nexus offers that is not here. A knowledge base new to this dashboard has a card of its own
     * until it is downloaded or dismissed, however long ago it was deployed. So has one the person has a
     * copy of that the dashboard cannot manage, new or not: the version on Nexus is one it can. The
     * others are counted: a tracked collection's in that collection's card, the rest in one card. A
     * dismissed knowledge base is in no card and no count.
     */
    private static void newOnNexus(List<Notice> notices, Inputs inputs, Predicate<String> dismissed) {
        if (inputs.catalog().isEmpty()) {
            return;
        }
        NexusCatalog.Catalog catalog = inputs.catalog().get();
        Set<String> here = inputs.families().stream()
                .flatMap(family -> family.members().stream())
                .flatMap(member -> member.coordinate().stream())
                .map(coordinate -> coordinate.artifactId().toLowerCase(Locale.ROOT))
                .collect(Collectors.toCollection(HashSet::new));
        inputs.families().forEach(family -> here.add(family.name().toLowerCase(Locale.ROOT)));
        // The catalog lists each coordinate's offers in the order the dashboard prefers their classifiers.
        Map<Coordinate, NexusCatalog.Offer> preferred = new LinkedHashMap<>();
        // Stores only: a protobuf is loaded into a store, and the Nexus window lists it under its knowledge base.
        catalog.offers().stream()
                .filter(NexusCatalog.Offer::store)
                .filter(offer -> !here.contains(offer.coordinate().artifactId().toLowerCase(Locale.ROOT)))
                .forEach(offer -> preferred.putIfAbsent(offer.coordinate(), offer));
        // One card or one count for a knowledge base, whatever its versions: the version deployed last.
        Map<String, NexusCatalog.Offer> newest = new LinkedHashMap<>();
        preferred.values().forEach(offer -> newest.merge(KnownKnowledgeBases.key(offer.coordinate()), offer,
                (kept, next) -> next.updated().isAfter(kept.updated()) ? next : kept));
        int more = 0;
        // A tracked collection's knowledge bases are never folded into the count: they stay at hand.
        Map<String, List<String>> kept = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (Map.Entry<String, NexusCatalog.Offer> entry : newest.entrySet()) {
            NexusCatalog.Offer offer = entry.getValue();
            if (dismissed.test(discoveryId(offer.coordinate()))) {
                continue;
            }
            Optional<KnowledgeBaseDescriptor> descriptor = Optional.ofNullable(catalog.described().get(offer.coordinate()))
                    .map(NexusCatalog.Described::descriptor);
            String name = descriptor.map(KnowledgeBaseDescriptor::displayName).orElse(offer.coordinate().artifactId());
            List<String> copies = unmanagedCopies(inputs.unmanaged(), offer.coordinate());
            if (!inputs.newOnNexus().contains(entry.getKey()) && copies.isEmpty()) {
                Optional<String> collection = descriptor.filter(found -> found.inCollection(inputs.collections()))
                        .flatMap(KnowledgeBaseDescriptor::collection);
                if (collection.isPresent()) {
                    kept.computeIfAbsent(collection.get(), key -> new ArrayList<>()).add(name);
                } else {
                    more++;
                }
                continue;
            }
            String deployed = "Published " + WHEN.format(offer.updated()) + ", " + DashboardCommand.size(offer.sizeBytes()) + ". ";
            notices.add(new Notice(discoveryId(offer.coordinate()), Notice.Urgency.ACTION,
                    copies.isEmpty() ? "New on Nexus: " + name : "A version of " + name + " that the dashboard can manage is on Nexus",
                    deployed + (copies.isEmpty() ? "Not in your Solor folder."
                            : "You have " + String.join(", ", copies) + ", which the dashboard cannot manage. This version"
                                    + " includes the description the dashboard needs."),
                    Optional.empty(), Optional.of(new NoticeAction.Download(offer.coordinate(), offer.classifier())),
                    inputs.nexusChecked()));
        }
        kept.forEach((collection, names) -> {
            List<String> sorted = names.stream().sorted(String.CASE_INSENSITIVE_ORDER).toList();
            notices.add(new Notice("collection:" + collection + ":" + String.join(",", sorted), Notice.Urgency.NEWS,
                    plural(sorted.size(), collection + " knowledge base", collection + " knowledge bases") + " not downloaded",
                    "The dashboard keeps the " + collection + " collection at hand: " + String.join(", ", sorted)
                            + ". Browse Nexus lists them first.",
                    Optional.empty(), Optional.of(new NoticeAction.Browse()), inputs.nexusChecked()));
        });
        if (more > 0) {
            notices.add(new Notice("nexus-more:" + more, Notice.Urgency.NEWS,
                    plural(more, "more knowledge base", "more knowledge bases") + " on Nexus",
                    "Knowledge bases on Nexus that are not in your Solor folder.",
                    Optional.empty(), Optional.of(new NoticeAction.Browse()), inputs.nexusChecked()));
        }
    }

    /** The unmanaged entries that are copies of an artifact: by the coordinate they name, else by their folder name. */
    private static List<String> unmanagedCopies(List<KnowledgeBase> unmanaged, Coordinate coordinate) {
        String artifact = coordinate.artifactId().toLowerCase(Locale.ROOT);
        return unmanaged.stream()
                .filter(entry -> entry.kind().opensInKomet())
                .filter(entry -> entry.coordinate().map(named -> named.artifactId().toLowerCase(Locale.ROOT).equals(artifact))
                        .orElse(KnowledgeBaseFamily.familyName(entry).toLowerCase(Locale.ROOT).equals(artifact)))
                .map(KnowledgeBase::name)
                .toList();
    }

    static String plural(int count, String one, String many) {
        return count + " " + (count == 1 ? one : many);
    }
}
