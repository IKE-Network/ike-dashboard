package network.ike.dashboard.app;

import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.ListView;
import javafx.util.StringConverter;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A Komet built on this computer in the window (KEC, 2026-12-03, decision 25 of {@code dev-ike-dashboard};
 * IKE-Network/ike-issues#1422): it is listed as built on this computer, it is never the latest Komet, a
 * knowledge base opens in it only when it is set to it, and <em>Install from a folder…</em> installs one.
 * Drawn to {@code target/dashboard-built-here.png}.
 */
class DashboardViewBuiltHereTest {

    private static final Coordinate PIZZA = new Coordinate("network.ike.data", "pizza-kb", "20250627.1-SNAPSHOT");
    private static final KometInstallation BUILT_HERE = komet("26.1203.1802", true);
    private static final KometInstallation LATEST = komet("26.1125.228", false);
    private static final KometInstallation OLDER = komet("26.1122.2259", false);

    /** A node of its own, removed after the tests, so a test never touches the person's pins. */
    private static final java.util.prefs.Preferences TEST_PINS = java.util.prefs.Preferences.userRoot()
            .node("network/ike/dashboard-test/built-here-pins-" + java.util.UUID.randomUUID());

    @AfterAll
    static void removeTestPins() throws Exception {
        TEST_PINS.removeNode();
    }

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

    @Test
    void theKometTabMarksItAndStillOffersANewerRelease() throws Exception {
        CompletableFuture<List<String>> listWords = new CompletableFuture<>();
        CompletableFuture<List<String>> builtHereWords = new CompletableFuture<>();
        CompletableFuture<List<String>> latestWords = new CompletableFuture<>();
        CompletableFuture<List<String>> links = new CompletableFuture<>();
        CompletableFuture<javafx.scene.image.WritableImage> drawn = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                DashboardView view = new DashboardView();
                view.setKomets(List.of(BUILT_HERE, LATEST, OLDER));
                view.setFamilies(List.of(new KnowledgeBaseFamily("pizza-kb", List.of(store("pizza-kb")))));
                // Newer than the latest from a release, and older than the one built here.
                view.setKometRelease(Optional.of(new KometRelease("26.1201.1200", KometRelease.Source.NEXUS,
                        URI.create("https://nexus.example/komet.zip"), 1, Optional.empty(), Optional.empty(),
                        Optional.empty(), "osx-aarch64")));
                Scene scene = new Scene(view, 1080, 640);
                view.showKomets();
                view.applyCss();
                view.layout();
                @SuppressWarnings("unchecked")
                ListView<KometInstallation> list = (ListView<KometInstallation>) view.lookup("#komet-list");
                listWords.complete(Words.of(list));
                links.complete(view.lookupAll(".hyperlink").stream().map(Hyperlink.class::cast).map(Hyperlink::getText).toList());
                list.getSelectionModel().clearAndSelect(0);
                view.applyCss();
                view.layout();
                builtHereWords.complete(Words.of(view));
                drawn.complete(scene.snapshot(null));
                list.getSelectionModel().clearAndSelect(1);
                view.applyCss();
                view.layout();
                latestWords.complete(Words.of(view));
            } catch (RuntimeException | AssertionError e) {
                for (CompletableFuture<?> future : List.of(listWords, builtHereWords, latestWords, links, drawn)) {
                    future.completeExceptionally(e);
                }
            }
        });

        write(drawn.get(30, TimeUnit.SECONDS), Path.of("target", "dashboard-built-here.png"));
        assertThat(listWords.get(30, TimeUnit.SECONDS)).containsSubsequence("Komet 26.1203.1802", "built on this computer",
                "Komet 26.1125.228", "newest", "Komet 26.1122.2259");
        assertThat(links.get(30, TimeUnit.SECONDS)).as("the one built here does not hide a newer release").contains("Install");
        assertThat(builtHereWords.get(30, TimeUnit.SECONDS))
                .contains("Built on this computer. A knowledge base opens in it only when it is set to it.")
                .doesNotContain("The newest. Knowledge bases open in it unless they are set to another.");
        assertThat(latestWords.get(30, TimeUnit.SECONDS))
                .contains("The newest. Knowledge bases open in it unless they are set to another.");
    }

    @Test
    void aKnowledgeBaseOpensInTheLatestFromAReleaseUntilItIsSetToTheOneBuiltHere() throws Exception {
        CompletableFuture<List<String>> choices = new CompletableFuture<>();
        CompletableFuture<String> first = new CompletableFuture<>();
        CompletableFuture<String> afterChoice = new CompletableFuture<>();
        CompletableFuture<List<String>> opened = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                KometPins pins = new KometPins(TEST_PINS);
                List<String> launches = new ArrayList<>();
                DashboardView view = new DashboardView();
                view.setKomets(List.of(BUILT_HERE, LATEST, OLDER));
                view.setFamilies(List.of(new KnowledgeBaseFamily("pizza-kb", List.of(store("pizza-kb")))));
                view.setKometPins(pins);
                view.setOnOpen((komet, copy) -> launches.add(komet.version()));
                new Scene(view, 1080, 420);
                view.select("pizza-kb");
                view.applyCss();
                view.layout();
                ChoiceBox<Object> in = in(view);
                choices.complete(in.getItems().stream().map(in.getConverter()::toString).toList());
                first.complete(in.getConverter().toString(in.getValue()));
                open(view).fire();
                in.getSelectionModel().select(1);
                view.applyCss();
                view.layout();
                ChoiceBox<Object> again = in(view);
                afterChoice.complete(again.getConverter().toString(again.getValue()));
                open(view).fire();
                opened.complete(launches);
            } catch (RuntimeException | AssertionError e) {
                for (CompletableFuture<?> future : List.of(choices, first, afterChoice, opened)) {
                    future.completeExceptionally(e);
                }
            }
        });

        assertThat(choices.get(30, TimeUnit.SECONDS)).containsExactly("Latest Komet (26.1125.228)",
                "Komet 26.1203.1802, built on this computer", "Komet 26.1125.228", "Komet 26.1122.2259");
        assertThat(first.get(30, TimeUnit.SECONDS)).isEqualTo("Latest Komet (26.1125.228)");
        assertThat(afterChoice.get(30, TimeUnit.SECONDS)).isEqualTo("Komet 26.1203.1802, built on this computer");
        assertThat(opened.get(30, TimeUnit.SECONDS)).as("the latest from a release, then the one it was set to")
                .containsExactly("26.1125.228", "26.1203.1802");
    }

    @Test
    void installFromAFolderHandsTheChosenFolderOnAndACancelledChooserDoesNothing() throws Exception {
        CompletableFuture<List<Path>> installed = new CompletableFuture<>();
        Path folder = Path.of("ike-komet-wsr").toAbsolutePath();
        Platform.runLater(() -> {
            try {
                List<Path> asked = new ArrayList<>();
                DashboardView view = new DashboardView();
                view.setKomets(List.of(LATEST));
                view.setOnInstallKometFolder(asked::add);
                new Scene(view, 1080, 640);
                view.showKomets();
                view.applyCss();
                view.layout();
                Button button = (Button) view.lookup("#komet-install-folder");
                assertThat(button.getText()).isEqualTo("Install from a folder…");
                view.setKometFolderChooser(Optional::empty);
                button.fire();
                view.setKometFolderChooser(() -> Optional.of(folder));
                button.fire();
                installed.complete(asked);
            } catch (RuntimeException | AssertionError e) {
                installed.completeExceptionally(e);
            }
        });

        assertThat(installed.get(30, TimeUnit.SECONDS)).containsExactly(folder);
    }

    private static void write(javafx.scene.image.WritableImage image, Path png) throws Exception {
        int width = (int) image.getWidth();
        int height = (int) image.getHeight();
        java.awt.image.BufferedImage buffered = new java.awt.image.BufferedImage(width, height,
                java.awt.image.BufferedImage.TYPE_INT_ARGB);
        javafx.scene.image.PixelReader pixels = image.getPixelReader();
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                buffered.setRGB(x, y, pixels.getArgb(x, y));
            }
        }
        java.nio.file.Files.createDirectories(png.getParent());
        javax.imageio.ImageIO.write(buffered, "png", png.toFile());
    }

    @SuppressWarnings("unchecked")
    private static ChoiceBox<Object> in(DashboardView view) {
        return (ChoiceBox<Object>) view.lookupAll(".choice-box").stream()
                .filter(box -> !DashboardView.OPEN_AS_ID.equals(box.getId())).findFirst().orElseThrow();
    }

    private static Button open(DashboardView view) {
        return view.lookupAll(".button").stream().map(Button.class::cast).filter(button -> button.getText().equals("Open"))
                .findFirst().orElseThrow();
    }

    private static KometInstallation komet(String version, boolean builtHere) {
        Path bundle = Path.of("/Applications/IKE/Komet-test-does-not-exist/komet-" + version);
        return new KometInstallation("Komet " + version, version, bundle, bundle.resolve("bin/launchKomet"), builtHere);
    }

    private static KnowledgeBase store(String name) {
        KnowledgeBaseDescriptor descriptor = new KnowledgeBaseDescriptor(1, PIZZA, Optional.empty(), "Pizza", "rocks", 3,
                Instant.parse("2026-10-23T23:23:18Z"), "public", "META-INF/ike/icon.png");
        return new KnowledgeBase(name, Path.of("/Solor", name), StoreKind.ROCKS, 1_000_000, Optional.of(PIZZA),
                Map.of(KnowledgeBase.ENTITY_FORMAT, "3"), Instant.parse("2026-10-23T23:23:18Z"),
                DescriptorCheck.met(descriptor));
    }
}
