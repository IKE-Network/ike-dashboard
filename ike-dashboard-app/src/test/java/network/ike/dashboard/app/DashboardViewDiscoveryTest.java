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

import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.Hyperlink;
import javafx.scene.layout.GridPane;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.prefs.Preferences;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A knowledge base that appears on Nexus is announced once, under whatever group it deploys, and what
 * Notices says about it is managed in the Nexus window: Status, Dismiss, Undo Dismiss and Collections.
 * The window is drawn headless with Monocle; what was seen and what was dismissed are kept in real
 * preferences nodes, as the application keeps them.
 */
class DashboardViewDiscoveryTest {

    private static final Coordinate PIZZA = new Coordinate("network.ike.data", "pizza-kb", "20250627.1-SNAPSHOT");
    private static final Coordinate RXNORM = new Coordinate("network.ike.data", "rxnorm-kb", "1-SNAPSHOT");
    private static final Coordinate HEART = new Coordinate("org.example.kb", "heart-kb", "1-SNAPSHOT");
    private static final Coordinate GUDID = new Coordinate("network.ike.data", "gudid-kb", "20261001.2-SNAPSHOT");
    private static final Instant LONG_AGO = Instant.parse("2026-01-15T10:00:00Z");

    private final Preferences node = Preferences.userRoot().node("network/ike/dashboard-test/discovery-" + UUID.randomUUID());

    @BeforeAll
    static void startHeadless() throws Exception {
        System.setProperty("glass.platform", "Monocle");
        System.setProperty("monocle.platform", "Headless");
        System.setProperty("prism.order", "sw");
        CompletableFuture<Void> started = new CompletableFuture<>();
        try {
            Platform.startup(() -> started.complete(null));
        } catch (IllegalStateException alreadyStarted) {
            started.complete(null);
        }
        started.get(30, TimeUnit.SECONDS);
    }

    @AfterEach
    void removeTestNode() throws Exception {
        node.removeNode();
    }

    @Test
    void aKnowledgeBaseThatAppearsIsAnnouncedOnceAndItsDismissalIsManagedInTheNexusWindow() throws Exception {
        NoticeDismissals dismissals = new NoticeDismissals(node.node("dismissed-notices"));
        KnownKnowledgeBases known = new KnownKnowledgeBases(node.node("known-knowledge-bases"));
        Map<String, Object> seen = onFx(() -> {
            Map<String, Object> steps = new LinkedHashMap<>();
            DashboardView view = view();
            view.setCollections(Set.of("SOLOR"));
            view.setDismissed(dismissals::dismissed);
            view.setOnDismiss(dismissals::dismiss);
            view.setOnRestore(dismissals::restore);
            view.setKnownKnowledgeBases((onNexus, here) -> known.record(onNexus, here, Instant.now()));

            view.setCatalog(catalog(Map.of(PIZZA, "SOLOR", RXNORM, "SOLOR"), offer(PIZZA, LONG_AGO), offer(RXNORM, Instant.now())));
            steps.put("first look", titles(view));

            view.setCatalog(catalog(Map.of(PIZZA, "SOLOR", RXNORM, "SOLOR", HEART, "", GUDID, "SOLOR"),
                    offer(PIZZA, LONG_AGO), offer(RXNORM, Instant.now()), offer(HEART, LONG_AGO),
                    new NexusCatalog.Offer(GUDID, "unreasoned-pb", 9_000_000, Instant.now(), "hosted")));
            steps.put("heart appears", titles(view));
            view.browser().select(GUDID);
            steps.put("button on one with no store", view.browser().dismissOffered());
            steps.put("its id", view.notices().stream().filter(notice -> notice.title().startsWith("New on Nexus"))
                    .map(Notice::id).toList());

            dismissLink(view, "New on Nexus: Heart").fire();
            steps.put("dismissed on its card", titles(view));
            steps.put("status after the card", status(view, HEART));
            steps.put("recorded as dismissed", dismissals.dismissed("nexus-new:org.example.kb:heart-kb"));

            Coordinate redeployed = new Coordinate(HEART.groupId(), HEART.artifactId(), "2-SNAPSHOT");
            view.setCatalog(catalog(Map.of(PIZZA, "SOLOR", RXNORM, "SOLOR", HEART, "", redeployed, ""),
                    offer(PIZZA, LONG_AGO), offer(RXNORM, Instant.now()), offer(HEART, Instant.now()), offer(redeployed, Instant.now())));
            steps.put("deployed again", titles(view));

            view.browser().select(HEART);
            steps.put("button on a dismissed one", view.browser().dismissOffered());
            view.browser().dismissSelected();
            steps.put("after Undo Dismiss", titles(view));
            steps.put("status after Undo Dismiss", status(view, HEART));
            steps.put("button after Undo Dismiss", view.browser().dismissOffered());

            view.browser().select(RXNORM);
            view.browser().dismissSelected();
            steps.put("a counted one dismissed in the Nexus window", titles(view));
            steps.put("its status", status(view, RXNORM));

            view.browser().select(PIZZA);
            steps.put("button on one that is here", view.browser().dismissOffered());
            steps.put("status of one that is here", status(view, PIZZA));
            return steps;
        });

        assertThat(seen.get("first look")).as("what was there before the dashboard looked is counted, however lately deployed")
                .isEqualTo(List.of("1 SOLOR knowledge base not downloaded"));
        assertThat(seen.get("heart appears")).as("deployed in January, and new: it is in another group and was not seen before")
                .isEqualTo(List.of("New on Nexus: Heart", "1 SOLOR knowledge base not downloaded"));
        assertThat(seen.get("its id")).isEqualTo(List.of("nexus-new:org.example.kb:heart-kb"));
        assertThat(seen.get("button on one with no store")).as("a protobuf alone is never in Notices, so there is nothing to dismiss")
                .isEqualTo(Optional.empty());
        assertThat(seen.get("dismissed on its card")).isEqualTo(List.of("1 SOLOR knowledge base not downloaded"));
        assertThat(seen.get("status after the card")).isEqualTo(NexusBrowser.DISMISSED);
        assertThat(seen.get("recorded as dismissed")).isEqualTo(true);
        assertThat(seen.get("deployed again")).as("a new deploy and a new version do not bring it back")
                .isEqualTo(List.of("1 SOLOR knowledge base not downloaded"));
        assertThat(seen.get("button on a dismissed one")).isEqualTo(Optional.of("Undo Dismiss"));
        assertThat(seen.get("after Undo Dismiss")).isEqualTo(List.of("New on Nexus: Heart", "1 SOLOR knowledge base not downloaded"));
        assertThat(seen.get("status after Undo Dismiss")).isEqualTo("");
        assertThat(seen.get("button after Undo Dismiss")).isEqualTo(Optional.of("Dismiss"));
        assertThat(dismissals.dismissed("nexus-new:org.example.kb:heart-kb")).as("taken back, and kept so").isFalse();
        assertThat(dismissals.dismissed("nexus-new:network.ike.data:rxnorm-kb")).isTrue();
        assertThat(seen.get("a counted one dismissed in the Nexus window")).as("it leaves its collection's count")
                .isEqualTo(List.of("New on Nexus: Heart"));
        assertThat(seen.get("its status")).isEqualTo(NexusBrowser.DISMISSED);
        assertThat(seen.get("button on one that is here")).as("nothing to dismiss").isEqualTo(Optional.empty());
        assertThat(seen.get("status of one that is here")).isEqualTo(NexusBrowser.IN_SOLOR);
    }

    @Test
    void collectionsOffersEveryCollectionOnNexusAndChoosingOneTracksIt() throws Exception {
        List<Set<String>> chosen = new ArrayList<>();
        Map<String, Object> seen = onFx(() -> {
            Map<String, Object> steps = new LinkedHashMap<>();
            DashboardView view = view();
            view.setCollections(Set.of("SOLOR", "Retired"));
            view.browser().setOnCollections(names -> {
                chosen.add(names);
                view.setCollections(names);
            });
            view.setCatalog(catalog(Map.of(PIZZA, "solor", RXNORM, "SOLOR", HEART, "Heart Models"),
                    offer(PIZZA, LONG_AGO), offer(RXNORM, LONG_AGO), offer(HEART, LONG_AGO)));
            steps.put("offered", view.browser().collectionsOffered());
            steps.put("before", titles(view));

            view.browser().chooseCollection("Heart Models", true);
            steps.put("heart models checked", titles(view));
            steps.put("listed first", view.browser().knowledgeBasesShown().stream().map(KnowledgeBaseTree.Node::label).toList());

            view.browser().chooseCollection("solor", false);
            steps.put("solor unchecked", titles(view));
            return steps;
        });

        assertThat(seen.get("offered")).as("each once, without regard to case, with one tracked that Nexus no longer names")
                .isEqualTo(List.of("Heart Models", "Retired", "SOLOR"));
        assertThat(seen.get("before")).isEqualTo(List.of("1 more knowledge base on Nexus", "1 SOLOR knowledge base not downloaded"));
        assertThat(chosen.getFirst()).containsExactlyInAnyOrder("Heart Models", "Retired", "SOLOR");
        assertThat(seen.get("heart models checked"))
                .isEqualTo(List.of("1 Heart Models knowledge base not downloaded", "1 SOLOR knowledge base not downloaded"));
        assertThat(seen.get("listed first")).as("the tracked collections' knowledge bases, then the rest")
                .isEqualTo(List.of("Heart", "Pizza", "RxNorm"));
        assertThat(chosen.getLast()).containsExactlyInAnyOrder("Heart Models", "Retired");
        assertThat(seen.get("solor unchecked"))
                .isEqualTo(List.of("1 Heart Models knowledge base not downloaded", "1 more knowledge base on Nexus"));
    }

    private static List<String> titles(DashboardView view) {
        return view.notices().stream().map(Notice::title).toList();
    }

    private static String status(DashboardView view, Coordinate knowledgeBase) {
        return view.browser().knowledgeBasesShown().stream()
                .filter(shown -> shown.knowledgeBase().filter(knowledgeBase::equals).isPresent())
                .map(view.browser()::status).findFirst().orElseThrow(() -> new AssertionError("not shown: " + knowledgeBase));
    }

    /** The Dismiss of the card with a title: the cards are rows of one grid, in the notices' order. */
    private static Hyperlink dismissLink(DashboardView view, String title) {
        List<String> titles = titles(view);
        assertThat(titles).contains(title);
        view.applyCss();
        view.layout();
        return view.lookupAll(".hyperlink").stream().map(Hyperlink.class::cast)
                .filter(link -> link.getText().equals("Dismiss"))
                .filter(link -> Integer.valueOf(titles.indexOf(title)).equals(GridPane.getRowIndex(link)))
                .findFirst().orElseThrow(() -> new AssertionError("no Dismiss for " + title));
    }

    /** A window with the Pizza knowledge base in the Solor folder and nothing else to report. */
    private static DashboardView view() {
        KnowledgeBaseDescriptor descriptor = new KnowledgeBaseDescriptor(1, PIZZA, Optional.empty(), "Pizza", "rocks", 3,
                Instant.parse("2026-10-23T23:23:18Z"), "public", "META-INF/ike/icon.png");
        KnowledgeBase pizza = new KnowledgeBase("pizza-kb", Path.of("Solor", "pizza-kb"), StoreKind.ROCKS, 1_000_000,
                Optional.of(PIZZA), Map.of(), Instant.parse("2026-10-23T23:23:18Z"), DescriptorCheck.met(descriptor));
        DashboardView view = new DashboardView();
        view.setKomets(List.of(new KometInstallation("Komet Desktop 26.1024.1820", "26.1024.1820",
                Path.of("Applications", "Komet.app"), Path.of("Applications", "Komet.app", "Contents", "MacOS", "Komet"))));
        view.setFamilies(List.of(new KnowledgeBaseFamily("pizza-kb", List.of(pizza))));
        new Scene(view, 1080, 480);
        view.applyCss();
        view.layout();
        return view;
    }

    private static NexusCatalog.Offer offer(Coordinate knowledgeBase, Instant deployed) {
        return new NexusCatalog.Offer(knowledgeBase, "rkb", 52_000_000, deployed, "hosted");
    }

    /** A catalog of described knowledge bases, each in the collection named for it, or in none when blank. */
    private static NexusCatalog.Catalog catalog(Map<Coordinate, String> collections, NexusCatalog.Offer... offers) throws IOException {
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB), "png", png);
        Map<Coordinate, NexusCatalog.Described> described = new LinkedHashMap<>();
        for (Map.Entry<Coordinate, String> entry : collections.entrySet()) {
            Coordinate knowledgeBase = entry.getKey();
            String name = switch (knowledgeBase.artifactId()) {
                case "pizza-kb" -> "Pizza";
                case "rxnorm-kb" -> "RxNorm";
                case "gudid-kb" -> "GUDID";
                default -> "Heart";
            };
            described.put(knowledgeBase, new NexusCatalog.Described(new KnowledgeBaseDescriptor(1, knowledgeBase, Optional.empty(),
                    name, "rocks", 3, Instant.parse("2026-10-24T00:19:00Z"), "restricted", "META-INF/ike/icon.png",
                    KnowledgeBaseDescriptor.Memory.NONE, Optional.of(entry.getValue()).filter(collection -> !collection.isBlank())),
                    png.toByteArray()));
        }
        return NexusCatalog.Catalog.of(List.of(offers), described);
    }

    private static <T> T onFx(Callable<T> work) throws Exception {
        CompletableFuture<T> result = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                result.complete(work.call());
            } catch (Throwable e) {
                result.completeExceptionally(e);
            }
        });
        return result.get(30, TimeUnit.SECONDS);
    }
}
