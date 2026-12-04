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

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The computed notices of the landing page (the IKE Dashboard design, decision 14): each finding of the
 * dashboard's checks becomes one card with one action, work at risk first.
 */
class NoticesTest {

    private static final Instant NOW = Instant.parse("2026-10-24T20:00:00Z");
    private static final Coordinate PIZZA = new Coordinate("network.ike.data", "pizza-kb", "20250627.1-SNAPSHOT");
    private static final KometInstallation KOMET_1024 = komet("26.1024.1820");

    @Test
    void workAtRiskComesBeforeWhatCanBeDoneAndNewsComesLast() {
        KnowledgeBaseFamily pizza = family(store("pizza-kb", StoreKind.ROCKS, Map.of()));
        Path store = pizza.latest().orElseThrow().path();
        RepositorySync.Repository changeSets = new RepositorySync.Repository(store.resolve("changeSets"), "change sets");
        RepositorySync.Status unpushed = new RepositorySync.Status(changeSets, "main", 0, 2, RepositorySync.Remote.CURRENT, 0,
                Optional.of(new Notice.Freshness(NOW, true)), "");
        List<Notice> notices = Notices.compute(inputs(List.of(pizza), Map.of("pizza-kb", newer()), List.of(KOMET_1024),
                Optional.of(release("26.1025.900")), Optional.of(catalog(offer("solor-nuva-kb", NOW.minus(Duration.ofDays(1))))),
                Map.of(store, List.of(unpushed))), id -> false);

        assertThat(notices).extracting(Notice::urgency)
                .as("commits not pushed, a newer version, a newer Komet, then a knowledge base seen before and not downloaded")
                .containsExactly(Notice.Urgency.AT_RISK, Notice.Urgency.ACTION, Notice.Urgency.ACTION, Notice.Urgency.NEWS);
        assertThat(notices.getFirst().title()).isEqualTo("2 commits not pushed from Pizza, change sets");
        assertThat(notices.getLast().title()).isEqualTo("1 more knowledge base on Nexus");
    }

    @Test
    void sharedDataIsSyncedByKometAsTheChangeSetsAreAndIsOfferedNoRemoteOfItsOwn() {
        KnowledgeBaseFamily pizza = family(store("pizza-kb", StoreKind.ROCKS, Map.of()));
        Path store = pizza.latest().orElseThrow().path();
        Path folder = store.resolve("sharedChangeSets");
        RepositorySync.Repository shared = new RepositorySync.Repository(folder, RepositorySync.label(store, folder));
        RepositorySync.Status unpushed = new RepositorySync.Status(shared, "shared", 0, 1, RepositorySync.Remote.CURRENT, 0,
                Optional.of(new Notice.Freshness(NOW, true)), "");

        List<Notice> notices = Notices.compute(inputs(List.of(pizza), Map.of(), List.of(KOMET_1024), Optional.empty(),
                Optional.empty(), Map.of(store, List.of(unpushed))), id -> false);

        assertThat(notices).singleElement().satisfies(notice -> {
            assertThat(notice.title()).isEqualTo("1 commit not pushed from Pizza, shared data");
            assertThat(notice.detail()).endsWith("Komet's sync does this.");
        });
        assertThat(RepositoriesSection.describe(unpushed)).isEqualTo("Shared data  ·  branch shared  ·  everything committed"
                + "  ·  1 commit not pushed");
        assertThat(RepositoriesSection.offersRemote(unpushed.withRemote(RepositorySync.Remote.NONE, 0, Optional.empty(), "")))
                .as("Komet gives it the knowledge base's own remote").isFalse();
    }

    @Test
    void aNewerBuildOffersUpgradeWhenAKometCanCheckItAndACopyOtherwise() {
        KnowledgeBaseFamily pizza = family(store("pizza-kb", StoreKind.ROCKS, Map.of()));
        KnowledgeBase latest = pizza.latest().orElseThrow();
        KometInstallation checks = komet("26.1107.1831");

        List<Notice> withChecker = Notices.compute(inputs(List.of(pizza), Map.of("pizza-kb", newer()), List.of(checks, KOMET_1024),
                Optional.empty(), Optional.empty(), Map.of()), id -> false);
        List<Notice> without = Notices.compute(inputs(List.of(pizza), Map.of("pizza-kb", newer()), List.of(KOMET_1024),
                Optional.empty(), Optional.empty(), Map.of()), id -> false);

        assertThat(withChecker).singleElement().satisfies(notice -> {
            assertThat(notice.action()).contains(new NoticeAction.Upgrade(latest, PIZZA, "rkb"));
            assertThat(Names.plain(notice.detail())).contains("Upgrade updates your folder pizza-kb in " + Path.of("/Solor").toAbsolutePath()
                    + " and keeps its change sets, preferences and repositories");
        });
        assertThat(without).singleElement().satisfies(notice -> {
            assertThat(notice.action()).contains(new NoticeAction.InstallCopy(PIZZA, "rkb"));
            assertThat(notice.detail()).contains("you need Komet " + LauncherChoice.LOAD_CHANGE_SETS_SINCE);
        });
    }

    @Test
    void aNewerBuildOffersItsDownloadAsOfWhenNexusWasAsked() {
        KnowledgeBaseFamily pizza = family(store("pizza-kb", StoreKind.ROCKS, Map.of()));
        Notice.Freshness asked = new Notice.Freshness(NOW.minus(Duration.ofHours(3)), false);
        List<Notice> notices = Notices.compute(new Notices.Inputs(List.of(pizza), List.of(), Map.of("pizza-kb", newer()),
                Optional.of(asked), List.of(KOMET_1024), Optional.empty(), Optional.empty(), Map.of(), Set.of(), Set.of(),
                Optional.empty(), NOW),
                id -> false);

        assertThat(notices).singleElement().satisfies(notice -> {
            assertThat(notice.title()).isEqualTo("A newer version of Pizza is on Nexus");
            assertThat(notice.action()).contains(new NoticeAction.InstallCopy(PIZZA, "rkb"));
            assertThat(notice.freshness()).as("offline, it is shown as of the last check").contains(asked);
            assertThat(notice.id()).isEqualTo("newer:pizza-kb:20250627.1-20261024.001942-7");
        });
    }

    @Test
    void aDismissedNoticeIsLeftOut() {
        KnowledgeBaseFamily pizza = family(store("pizza-kb", StoreKind.ROCKS, Map.of()));
        List<Notice> notices = Notices.compute(inputs(List.of(pizza), Map.of("pizza-kb", newer()),
                List.of(KOMET_1024), Optional.empty(), Optional.empty(), Map.of()),
                "newer:pizza-kb:20250627.1-20261024.001942-7"::equals);

        assertThat(notices).isEmpty();
    }

    @Test
    void aKnowledgeBaseNewToTheDashboardHasItsOwnCardHoweverLongAgoItWasDeployed() {
        KnowledgeBaseFamily pizza = family(store("pizza-kb", StoreKind.ROCKS, Map.of()));
        NexusCatalog.Catalog catalog = catalog(
                offer("pizza-kb", NOW.minus(Duration.ofDays(1))),
                offer("solor-nuva-kb", NOW.minus(Duration.ofDays(2))),
                offer("rxnorm-kb", NOW.minus(Duration.ofDays(40))),
                offer("gudid-kb", NOW.minus(Duration.ofDays(90))));
        List<Notice> notices = Notices.compute(inputs(List.of(pizza), Map.of(), List.of(KOMET_1024),
                Optional.empty(), Optional.of(catalog), Map.of(), Set.of("rxnorm-kb", "pizza-kb")), id -> false);

        assertThat(notices).extracting(Notice::title)
                .as("deployed 40 days ago and new; deployed 2 days ago and seen before, so counted; a copy here is no news")
                .containsExactly("New on Nexus: rxnorm-kb", "2 more knowledge bases on Nexus");
        assertThat(notices.getFirst().action()).contains(new NoticeAction.Download(
                new Coordinate("network.ike.data", "rxnorm-kb", "1-SNAPSHOT"), "rkb"));
        assertThat(notices.getFirst().id()).as("it names the knowledge base and no deploy")
                .isEqualTo("nexus-new:network.ike.data:rxnorm-kb")
                .isEqualTo(Notices.discoveryId(new Coordinate("network.ike.data", "rxnorm-kb", "9-SNAPSHOT")));
        assertThat(notices.getLast().action()).contains(new NoticeAction.Browse());
        assertThat(notices.getLast().detail()).isEqualTo("Knowledge bases on Nexus that are not in your Solor folder.");
    }

    @Test
    void aDismissedKnowledgeBaseIsInNoCardAndNoCountHoweverOftenItIsDeployed() {
        Predicate<String> dismissed = Set.of("nexus-new:network.ike.data:rxnorm-kb", "nexus-new:network.ike.data:gudid-kb")::contains;
        for (Instant deployed : List.of(NOW.minus(Duration.ofDays(40)), NOW.minus(Duration.ofHours(1)))) {
            NexusCatalog.Catalog catalog = catalog(
                    offer("rxnorm-kb", deployed),
                    offer("gudid-kb", deployed),
                    offer("loinc-kb", NOW.minus(Duration.ofDays(90))));
            List<Notice> notices = Notices.compute(inputs(List.of(), Map.of(), List.of(KOMET_1024),
                    Optional.empty(), Optional.of(catalog), Map.of(), Set.of("rxnorm-kb")), dismissed);

            assertThat(notices).extracting(Notice::title).as("deployed %s: the new one and the counted one stay dismissed", deployed)
                    .containsExactly("1 more knowledge base on Nexus");
        }
    }

    @Test
    void aKnowledgeBaseOnNexusAtSeveralVersionsHasOneCardForTheVersionDeployedLast() {
        Coordinate older = new Coordinate("org.example", "rxnorm-kb", "1-SNAPSHOT");
        Coordinate newer = new Coordinate("org.example", "rxnorm-kb", "2-SNAPSHOT");
        NexusCatalog.Catalog catalog = catalog(
                new NexusCatalog.Offer(older, "rkb", 1, NOW.minus(Duration.ofDays(30)), "r"),
                new NexusCatalog.Offer(older, "reasoned-sa", 1, NOW.minus(Duration.ofDays(1)), "r"),
                new NexusCatalog.Offer(newer, "rkb", 2, NOW.minus(Duration.ofDays(3)), "r"),
                new NexusCatalog.Offer(newer, "reasoned-sa", 2, NOW.minus(Duration.ofDays(3)), "r"));
        List<Notice> notices = Notices.compute(new Notices.Inputs(List.of(), List.of(), Map.of(),
                Optional.of(new Notice.Freshness(NOW, true)), List.of(KOMET_1024), Optional.empty(), Optional.of(catalog),
                Map.of(), Set.of(), Set.of("org.example:rxnorm-kb"), Optional.empty(), NOW), id -> false);

        assertThat(notices).singleElement().satisfies(notice -> {
            assertThat(notice.title()).isEqualTo("New on Nexus: rxnorm-kb");
            assertThat(notice.action()).as("each version by the store the dashboard prefers, then the one deployed last")
                    .contains(new NoticeAction.Download(newer, "rkb"));
            assertThat(notice.id()).as("under whatever group it deploys").isEqualTo("nexus-new:org.example:rxnorm-kb");
        });
    }

    @Test
    void aProtobufIsNoNewsOfItsOwn() {
        NexusCatalog.Catalog catalog = catalog(
                new NexusCatalog.Offer(coordinate("snomedct-kb"), "unreasoned-pb", 52_000_000, NOW.minus(Duration.ofDays(1)),
                        "ike-snapshots"),
                offer("solor-kb", NOW.minus(Duration.ofDays(1))),
                new NexusCatalog.Offer(coordinate("solor-kb"), "reasoned-pb", 52_000_000, NOW.minus(Duration.ofDays(1)),
                        "ike-snapshots"));

        List<Notice> notices = Notices.compute(inputs(List.of(), Map.of(), List.of(KOMET_1024),
                Optional.empty(), Optional.of(catalog), Map.of(), Set.of("solor-kb", "snomedct-kb")), id -> false);

        assertThat(notices).extracting(Notice::title).as("the Nexus window lists protobufs under their knowledge base")
                .containsExactly("New on Nexus: solor-kb");
        assertThat(notices.getFirst().action()).contains(new NoticeAction.Download(coordinate("solor-kb"), "rkb"));
    }

    @Test
    void aTrackedCollectionStaysAtHandHoweverLongAgoItWasDeployed() {
        KnowledgeBaseFamily pizza = family(store("pizza-kb", StoreKind.ROCKS, Map.of()));
        NexusCatalog.Catalog catalog = new NexusCatalog.Catalog(List.of(
                offer("pizza-kb", NOW.minus(Duration.ofDays(60))),
                offer("solor-nuva-kb", NOW.minus(Duration.ofDays(2))),
                offer("rxnorm-kb", NOW.minus(Duration.ofDays(40))),
                offer("solor-gudid-kb", NOW.minus(Duration.ofDays(90))),
                offer("dex-kb", NOW.minus(Duration.ofDays(90)))), Map.of(
                coordinate("pizza-kb"), inCollection("pizza-kb", "Pizza", "SOLOR"),
                coordinate("solor-nuva-kb"), inCollection("solor-nuva-kb", "SOLOR + NUVA", "SOLOR"),
                coordinate("rxnorm-kb"), inCollection("rxnorm-kb", "RxNorm", "SOLOR"),
                coordinate("solor-gudid-kb"), inCollection("solor-gudid-kb", "SOLOR + GUDID", "solor"),
                coordinate("dex-kb"), inCollection("dex-kb", "DeX", null)));

        List<Notice> notices = Notices.compute(inputs(List.of(pizza), Map.of(), List.of(KOMET_1024),
                Optional.empty(), Optional.of(catalog), Map.of(), Set.of("solor-nuva-kb")), id -> false);

        assertThat(notices).extracting(Notice::title).as("one new to the dashboard, the collection, and the rest counted")
                .containsExactly("New on Nexus: SOLOR + NUVA", "1 more knowledge base on Nexus",
                        "2 SOLOR knowledge bases not downloaded");
        Notice collection = notices.getLast();
        assertThat(collection.detail()).contains("RxNorm, SOLOR + GUDID").doesNotContain("Pizza");
        assertThat(collection.action()).contains(new NoticeAction.Browse());
        assertThat(collection.id()).isEqualTo("collection:SOLOR:RxNorm,SOLOR + GUDID");

        assertThat(Notices.compute(new Notices.Inputs(List.of(pizza), List.of(), Map.of(), Optional.empty(),
                List.of(KOMET_1024), Optional.empty(), Optional.of(catalog), Map.of(), Set.of(), fresh(Set.of("solor-nuva-kb")),
                Optional.empty(), NOW), id -> false))
                .extracting(Notice::title).as("tracking none, they are counted with the rest")
                .contains("3 more knowledge bases on Nexus");
    }

    @Test
    void anUnmanagedCopyIsNamedWhenNexusHasAManagedBuildOfIt() {
        KnowledgeBase oldCopy = new KnowledgeBase("solor-kb", Path.of("/Solor/solor-kb"), StoreKind.SPINED_32, 2_000_000_000L,
                Optional.empty(), Map.of(), Instant.parse("2026-10-16T13:02:00Z"));
        NexusCatalog.Catalog catalog = catalog(offer("solor-kb", NOW.minus(Duration.ofDays(1))));
        List<Notice> notices = Notices.compute(new Notices.Inputs(List.of(), List.of(oldCopy), Map.of(),
                Optional.of(new Notice.Freshness(NOW, true)), List.of(KOMET_1024), Optional.empty(),
                Optional.of(catalog), Map.of(), Set.of(), Set.of(), Optional.empty(), NOW), id -> false);

        assertThat(notices).as("whether or not the knowledge base is new to the dashboard").singleElement().satisfies(notice -> {
            assertThat(notice.title()).isEqualTo("A version of solor-kb that the dashboard can manage is on Nexus");
            assertThat(notice.detail()).contains("You have solor-kb, which the dashboard cannot manage");
            assertThat(notice.id()).as("dismissed once, for the knowledge base").isEqualTo("nexus-new:network.ike.data:solor-kb");
        });
    }

    @Test
    void aStoreNoInstalledKometOpensOffersTheKometThatDoes() {
        KnowledgeBaseFamily format3 = family(store("pizza-kb", StoreKind.ROCKS, Map.of(KnowledgeBase.ENTITY_FORMAT, "3")));
        KometRelease release = release("26.1025.900");
        List<Notice> notices = Notices.compute(inputs(List.of(format3), Map.of(), List.of(komet("26.1016.346")),
                Optional.of(release), Optional.empty(), Map.of()), id -> false);

        assertThat(notices).filteredOn(notice -> notice.title().startsWith("No installed Komet")).singleElement()
                .satisfies(notice -> assertThat(notice.action()).contains(new NoticeAction.InstallKomet(release)));
    }

    @Test
    void eachRepositoryInsideAStoreReportsItsOwnSyncState() {
        KnowledgeBaseFamily pizza = family(store("pizza-kb", StoreKind.ROCKS, Map.of()));
        Path store = pizza.latest().orElseThrow().path();
        Notice.Freshness checked = new Notice.Freshness(NOW, true);
        RepositorySync.Repository changeSets = new RepositorySync.Repository(store.resolve("changeSets"), "change sets");
        RepositorySync.Repository preferences = new RepositorySync.Repository(store.resolve("preferences"), "preferences");
        List<RepositorySync.Status> states = List.of(
                new RepositorySync.Status(changeSets, "main", 3, 1, RepositorySync.Remote.BEHIND, 2, Optional.of(checked), ""),
                new RepositorySync.Status(preferences, "main", 0, 0, RepositorySync.Remote.UNKNOWN, 0, Optional.empty(),
                        "Could not resolve host: github.com"));
        List<Notice> notices = Notices.compute(inputs(List.of(pizza), Map.of(), List.of(KOMET_1024),
                Optional.empty(), Optional.empty(), Map.of(store, states)), id -> false);

        assertThat(notices).extracting(Notice::urgency, Notice::title).containsExactly(
                org.assertj.core.groups.Tuple.tuple(Notice.Urgency.AT_RISK, "1 commit not pushed from Pizza, change sets"),
                org.assertj.core.groups.Tuple.tuple(Notice.Urgency.AT_RISK, "3 files not committed in Pizza, change sets"),
                org.assertj.core.groups.Tuple.tuple(Notice.Urgency.ACTION, "2 commits to pull into Pizza, change sets"),
                org.assertj.core.groups.Tuple.tuple(Notice.Urgency.NEWS, "Could not check Pizza, preferences against its remote"));
        assertThat(notices.get(2).freshness()).contains(checked);
        assertThat(notices.getLast().detail()).as("never shown as current when it could not be checked")
                .contains("so it may be behind");
    }

    @Test
    void aNewerKometIsOfferedAgainstTheNewestInstalled() {
        KometRelease release = release("26.1025.900");
        List<Notice> notices = Notices.compute(inputs(List.of(), Map.of(), List.of(KOMET_1024),
                Optional.of(release), Optional.empty(), Map.of()), id -> false);

        assertThat(notices).singleElement().satisfies(notice -> {
            assertThat(notice.title()).isEqualTo("Komet 26.1025.900 is available");
            assertThat(notice.action()).contains(new NoticeAction.InstallKomet(release));
        });
        assertThat(Notices.compute(inputs(List.of(), Map.of(), List.of(komet("26.1025.900")),
                Optional.of(release), Optional.empty(), Map.of()), id -> false)).as("not when it is installed").isEmpty();
    }

    @Test
    void aNewerDashboardIsOfferedWithOneActionAndOnlyWhenNewer() {
        KometRelease newer = dashboard("26.1026.15");
        SelfUpdate.Placement placement = new SelfUpdate.Placement(new SelfUpdate.Running(Path.of("/A/IKE Dashboard.app"),
                "26.1025.2202"), SelfUpdate.Location.IN_PLACE, Path.of("/A/IKE Dashboard.app"));

        assertThat(Notices.compute(withDashboard(new SelfUpdate.State(placement, Optional.of(newer))), id -> false))
                .singleElement().satisfies(notice -> {
                    assertThat(notice.title()).isEqualTo("IKE Dashboard 26.1026.15 is available");
                    assertThat(notice.detail()).startsWith("You have 26.1025.2202. The new version replaces this one");
                    assertThat(notice.action()).contains(new NoticeAction.UpdateDashboard(newer));
                    assertThat(notice.freshness()).as("as of when Nexus was asked").isPresent();
                });
        assertThat(Notices.compute(withDashboard(new SelfUpdate.State(placement, Optional.of(dashboard("26.1025.2202")))),
                id -> false)).as("not the version running").isEmpty();
    }

    @Test
    void aDashboardThatCannotChangeWhereItIsSaysWhereTheUpdateGoes() {
        SelfUpdate.Placement placement = new SelfUpdate.Placement(new SelfUpdate.Running(
                Path.of("/Applications/IKE Dashboard.app"), "26.1025.2202"), SelfUpdate.Location.APPLICATIONS,
                Path.of("/Users/someone/Applications/IKE Dashboard.app"));

        assertThat(Notices.compute(withDashboard(new SelfUpdate.State(placement, Optional.of(dashboard("26.1026.15")))),
                id -> false)).singleElement().extracting(notice -> Names.plain(notice.detail())).asString()
                .contains("This one is in " + Path.of("/Applications") + ", where you cannot make changes, so the new one goes in "
                        + Path.of("/Users/someone/Applications"));
    }

    @Test
    void aTranslocatedDashboardAsksToBeMovedRatherThanUpdated() {
        SelfUpdate.Placement placement = SelfUpdate.place(new SelfUpdate.Running(Path.of(
                "/private/var/folders/x1/abc/T/AppTranslocation/3F1C2A/d/IKE Dashboard.app"), "26.1025.2011"),
                Path.of("/Users/someone"), OperatingSystem.MAC, java.util.Map.of());

        assertThat(Notices.compute(withDashboard(new SelfUpdate.State(placement, Optional.of(dashboard("26.1026.15")))),
                id -> false)).singleElement().satisfies(notice -> {
                    assertThat(notice.title()).isEqualTo("Move the IKE Dashboard into your Applications folder");
                    assertThat(notice.action()).contains(new NoticeAction.MoveDashboard());
                });
    }

    @Test
    void oldTrialCopiesAreCountedInOneNoticeWithTheirSizeAndItsListOpensInsideIt() {
        TrialCopy.Found recent = trial("pizza-recent", 5_000_000, TrialCopy.made("recent", NOW.minus(Duration.ofDays(3)), "Test Person", "pizza-kb"));
        TrialCopy.Found old = trial("pizza-old", 2_000_000_000L, TrialCopy.made("old", NOW.minus(Duration.ofDays(15)), "Test Person", "pizza-kb"));
        TrialCopy.Found older = trial("pizza-older", 500_000_000L, TrialCopy.marked("older", NOW.minus(Duration.ofDays(60)), "Test Person"));

        List<Notice> three = Notices.compute(withTrialCopies(List.of(older, old, recent)), id -> false);
        List<Notice> one = Notices.compute(withTrialCopies(List.of(old, recent)), id -> false);

        assertThat(three).singleElement().satisfies(notice -> {
            assertThat(notice.id()).as("the id names the copies, so a dismissal holds until another grows old")
                    .isEqualTo("trial-copies:pizza-old,pizza-older");
            assertThat(notice.urgency()).isEqualTo(Notice.Urgency.NEWS);
            assertThat(notice.title()).isEqualTo("2 trial copies are older than two weeks");
            assertThat(notice.detail()).isEqualTo("They take " + DashboardCommand.size(2_500_000_000L) + ". The list says what each is"
                    + " for, and each can be moved to the " + Finder.trashName() + " from there.");
            assertThat(notice.action()).contains(new NoticeAction.TrialCopies(List.of(older, old)));
            assertThat(notice.action().orElseThrow().label()).isEqualTo("Show the list");
        });
        assertThat(one).singleElement().satisfies(notice -> {
            assertThat(notice.title()).isEqualTo("1 trial copy is older than two weeks");
            assertThat(notice.detail()).isEqualTo("It takes " + DashboardCommand.size(2_000_000_000L) + ". The list says what it is"
                    + " for, and it can be moved to the " + Finder.trashName() + " from there.");
        });
        assertThat(Notices.compute(withTrialCopies(List.of(recent)), id -> false)).as("a recent trial copy is no notice").isEmpty();
        assertThat(Notices.compute(withTrialCopies(List.of(older, old)), "trial-copies:pizza-old,pizza-older"::equals)).isEmpty();
    }

    private static TrialCopy.Found trial(String name, long bytes, TrialCopy.Note note) {
        return new TrialCopy.Found(new KnowledgeBase(name, Path.of("/Solor", name), StoreKind.ROCKS, bytes, Optional.empty(), Map.of(),
                NOW), note);
    }

    private static Notices.Inputs withTrialCopies(List<TrialCopy.Found> copies) {
        return new Notices.Inputs(List.of(), List.of(), Map.of(), Optional.empty(), List.of(KOMET_1024), Optional.empty(),
                Optional.empty(), Map.of(), Set.of(), Set.of(), Optional.empty(), copies, NOW);
    }

    private static Notices.Inputs withDashboard(SelfUpdate.State state) {
        return new Notices.Inputs(List.of(), List.of(), Map.of(), Optional.of(new Notice.Freshness(NOW, true)),
                List.of(KOMET_1024), Optional.empty(), Optional.empty(), Map.of(), Set.of(), Set.of(), Optional.of(state), NOW);
    }

    private static KometRelease dashboard(String version) {
        return new KometRelease(version, KometRelease.Source.NEXUS, URI.create("https://nexus.example/" + version), 1,
                Optional.empty(), Optional.empty(), Optional.of(new Coordinate(SelfUpdate.GROUP, SelfUpdate.ARTIFACT, version)),
                "osx-aarch64");
    }

    private static Notices.Inputs inputs(List<KnowledgeBaseFamily> families, Map<String, BuildStatus> statuses,
                                         List<KometInstallation> komets,
                                         Optional<KometRelease> release, Optional<NexusCatalog.Catalog> catalog,
                                         Map<Path, List<RepositorySync.Status>> sync) {
        return inputs(families, statuses, komets, release, catalog, sync, Set.of());
    }

    /** The same, with the knowledge bases that are new to the dashboard, each by its artifactId. */
    private static Notices.Inputs inputs(List<KnowledgeBaseFamily> families, Map<String, BuildStatus> statuses,
                                         List<KometInstallation> komets,
                                         Optional<KometRelease> release, Optional<NexusCatalog.Catalog> catalog,
                                         Map<Path, List<RepositorySync.Status>> sync, Set<String> newOnNexus) {
        return new Notices.Inputs(families, List.of(), statuses, Optional.of(new Notice.Freshness(NOW, true)), komets,
                release, catalog, sync, Set.of(DashboardSettings.DEFAULT_COLLECTIONS), fresh(newOnNexus), Optional.empty(), NOW);
    }

    /** The keys of knowledge bases of the group the tests deploy under. */
    private static Set<String> fresh(Set<String> artifactIds) {
        return artifactIds.stream().map(artifactId -> KnownKnowledgeBases.key(coordinate(artifactId)))
                .collect(java.util.stream.Collectors.toSet());
    }

    private static BuildStatus newer() {
        return new BuildStatus(BuildStatus.State.NEWER, "newer build", Optional.of(
                new SnapshotMetadata.Deploy("20250627.1-20261024.001942-7", Instant.parse("2026-10-24T00:20:14Z"))));
    }

    private static KnowledgeBase store(String name, StoreKind kind, Map<String, String> attributes) {
        Path path = Path.of("/Solor", name);
        KnowledgeBaseDescriptor descriptor = new KnowledgeBaseDescriptor(1, PIZZA, Optional.empty(), "Pizza",
                "rocks", 3, Instant.parse("2026-10-23T23:23:18Z"), "public", "META-INF/ike/icon.png");
        return new KnowledgeBase(name, path, kind, 1_000_000, Optional.of(PIZZA), attributes,
                Instant.parse("2026-10-23T23:23:18Z"), DescriptorCheck.met(descriptor));
    }

    private static KnowledgeBaseFamily family(KnowledgeBase store) {
        return new KnowledgeBaseFamily(store.name(), List.of(store));
    }

    private static KometInstallation komet(String version) {
        return new KometInstallation("Komet Desktop " + version, version, Path.of("/Applications/Komet " + version + ".app"),
                Path.of("/Applications/Komet " + version + ".app/Contents/MacOS/Komet"));
    }

    private static KometRelease release(String version) {
        return new KometRelease(version, KometRelease.Source.NEXUS, URI.create("https://nexus.example/komet.zip"),
                234_000_000, Optional.empty(), Optional.empty(), Optional.empty(), "osx-aarch64");
    }

    private static NexusCatalog.Offer offer(String artifactId, Instant updated) {
        return new NexusCatalog.Offer(new Coordinate("network.ike.data", artifactId, "1-SNAPSHOT"), "rkb", 52_000_000,
                updated, "ike-snapshots");
    }

    private static Coordinate coordinate(String artifactId) {
        return new Coordinate("network.ike.data", artifactId, "1-SNAPSHOT");
    }

    private static NexusCatalog.Described inCollection(String artifactId, String displayName, String collection) {
        return new NexusCatalog.Described(new KnowledgeBaseDescriptor(1, coordinate(artifactId), Optional.empty(), displayName,
                "rocks", 3, Instant.parse("2026-08-01T00:00:00Z"), "restricted", "META-INF/ike/icon.png",
                KnowledgeBaseDescriptor.Memory.NONE, Optional.ofNullable(collection)), new byte[] {1});
    }

    private static NexusCatalog.Catalog catalog(NexusCatalog.Offer... offers) {
        return new NexusCatalog.Catalog(List.of(offers), Map.of());
    }
}
