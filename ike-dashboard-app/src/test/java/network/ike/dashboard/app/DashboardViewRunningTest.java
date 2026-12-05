package network.ike.dashboard.app;

import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TitledPane;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The Running list in the window (KEC, 2026-12-03, addition 3 of decision 25 of {@code dev-ike-dashboard};
 * IKE-Network/ike-issues#1425): the Komet tab lists the Komets that are running above the Komets installed,
 * each with its folder, its version, when it started, its memory, its process, its driver port when it has
 * one, and what it was started for. Drawn to {@code target/dashboard-running.png}.
 */
class DashboardViewRunningTest {

    private static final long GIB = HeapSizing.GIB;
    private static final Coordinate PIZZA = new Coordinate("network.ike.data", "pizza-kb", "20250627.1-SNAPSHOT");
    private static final KometInstallation BUILT_HERE = komet("26.1203.1802", true);
    private static final KometInstallation LATEST = komet("26.1125.228", false);
    private static final Path ELSEWHERE = Path.of(System.getProperty("user.home"), "scratch", "pizza-elsewhere");

    /** A Komet from a release, on a folder the window lists, started with no word of what it is for. */
    private static final RunningKomets.Row PLAIN = row(40585, LATEST.bundle().resolve("bin").resolve("java"),
            Instant.parse("2026-12-03T22:02:00Z"), "-Xmx42g", "--kb=" + Path.of("/Solor", "pizza-kb"));

    /** A Komet built on this computer, on a copy, with a driver port and what it was started for. */
    private static final RunningKomets.Row TRIAL = row(47123, BUILT_HERE.bundle().resolve("bin").resolve("java"),
            Instant.parse("2026-12-04T15:15:00Z"), "-Xmx8g", "-Drocks.blockCache.bytes=" + GIB, "-Ddriver.port=47790",
            RunningKomets.option("trial of the Running list"), "--kb=" + Path.of("/Solor", "pizza-trial"));

    /** A Komet that is not installed, started from a build, on a folder the window does not list. */
    private static final RunningKomets.Row FROM_A_BUILD = row(50001, Path.of("/build", "kometRuntimeImage", "bin", "java"),
            Instant.parse("2026-12-04T15:40:00Z"), "-Xmx16g", "--kb=" + ELSEWHERE);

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
    void theKometTabListsTheKometsThatAreRunningAboveTheKometsInstalled() throws Exception {
        CompletableFuture<List<String>> headings = new CompletableFuture<>();
        CompletableFuture<List<List<String>>> rows = new CompletableFuture<>();
        CompletableFuture<String> title = new CompletableFuture<>();
        CompletableFuture<List<String>> words = new CompletableFuture<>();
        CompletableFuture<List<String>> menu = new CompletableFuture<>();
        CompletableFuture<List<String>> marks = new CompletableFuture<>();
        CompletableFuture<javafx.scene.image.WritableImage> drawn = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                DashboardView view = new DashboardView();
                view.setKomets(List.of(BUILT_HERE, LATEST));
                view.setFamilies(List.of(new KnowledgeBaseFamily("pizza-kb", List.of(store("pizza-kb"))),
                        new KnowledgeBaseFamily("pizza-trial", List.of(store("pizza-trial")))));
                view.setRunning(List.of(PLAIN, TRIAL, FROM_A_BUILD));
                Scene scene = new Scene(view, 1080, 640);
                view.showKomets();
                view.applyCss();
                view.layout();
                TableView<RunningKomets.Row> table = table(view);
                headings.complete(table.getColumns().stream().map(column -> column.getText()).toList());
                rows.complete(table.getItems().stream().map(row -> table.getColumns().stream()
                        .map(column -> String.valueOf(column.getCellData(row))).toList()).toList());
                title.complete(pane(view).getText());
                words.complete(Words.of(pane(view)));
                menu.complete(table.lookupAll(".table-row-cell").stream().map(TableRow.class::cast)
                        .filter(row -> row.getItem() == TRIAL).findFirst().orElseThrow()
                        .getContextMenu().getItems().stream().map(MenuItem::getText).toList());
                marks.complete(Words.of(view.lookup("#komet-list")));
                drawn.complete(scene.snapshot(null));
            } catch (RuntimeException | AssertionError e) {
                for (CompletableFuture<?> future : List.of(headings, rows, title, words, menu, marks, drawn)) {
                    future.completeExceptionally(e);
                }
            }
        });

        write(drawn.get(30, TimeUnit.SECONDS), Path.of("target", "dashboard-running.png"));
        assertThat(title.get(30, TimeUnit.SECONDS)).isEqualTo("Running (3)");
        assertThat(headings.get(30, TimeUnit.SECONDS)).containsExactly("Folder", "Komet", "Started", "Memory", "Process",
                "Driver port", "Started for");
        ZoneId here = ZoneId.systemDefault();
        assertThat(rows.get(30, TimeUnit.SECONDS)).containsExactly(
                List.of("pizza-kb", "26.1125.228", PLAIN.startedText(here), "42 GB heap", "40585", "", ""),
                List.of("pizza-trial", "26.1203.1802, built on this computer", TRIAL.startedText(here), "8 GB heap, 1 GB cache",
                        "47123", "47790", "trial of the Running list"),
                List.of("~/scratch/pizza-elsewhere", "not installed", FROM_A_BUILD.startedText(here), "16 GB heap", "50001", "", ""));
        assertThat(words.get(30, TimeUnit.SECONDS))
                .contains("Every Komet that is running on this computer is listed, whoever started it.");
        assertThat(menu.get(30, TimeUnit.SECONDS)).containsExactly("Show the folder in " + Finder.name(), "Copy", "Quit…");
        assertThat(marks.get(30, TimeUnit.SECONDS)).as("the Komets installed are still listed below")
                .contains("Komet 26.1203.1802", "Komet 26.1125.228");
    }

    @Test
    void theListSaysSoWhenNoKometIsRunning() throws Exception {
        CompletableFuture<List<String>> atFirst = new CompletableFuture<>();
        CompletableFuture<String> withOne = new CompletableFuture<>();
        CompletableFuture<List<String>> afterItQuit = new CompletableFuture<>();
        CompletableFuture<Boolean> tableGone = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                DashboardView view = new DashboardView();
                view.setKomets(List.of(LATEST));
                new Scene(view, 1080, 640);
                view.showKomets();
                view.applyCss();
                view.layout();
                atFirst.complete(titled(view));
                view.setRunning(List.of(PLAIN));
                view.applyCss();
                view.layout();
                withOne.complete(pane(view).getText() + ": " + table(view).getItems().size());
                view.setRunning(List.of());
                view.applyCss();
                view.layout();
                afterItQuit.complete(titled(view));
                tableGone.complete(view.lookup("#" + DashboardView.RUNNING_ID) == null);
            } catch (RuntimeException | AssertionError e) {
                for (CompletableFuture<?> future : List.of(atFirst, withOne, afterItQuit, tableGone)) {
                    future.completeExceptionally(e);
                }
            }
        });

        assertThat(atFirst.get(30, TimeUnit.SECONDS)).containsExactly("Running (0)", "No Komet is running.");
        assertThat(withOne.get(30, TimeUnit.SECONDS)).isEqualTo("Running (1): 1");
        assertThat(afterItQuit.get(30, TimeUnit.SECONDS)).containsExactly("Running (0)", "No Komet is running.");
        assertThat(tableGone.get(30, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void aDriverPortThatNothingAnswersOnSaysSoAndQuitAsksFirstWithWhatAQuitKeeps() throws Exception {
        CompletableFuture<List<String>> ports = new CompletableFuture<>();
        CompletableFuture<List<String>> asked = new CompletableFuture<>();
        CompletableFuture<List<String>> askedOfAPlainKomet = new CompletableFuture<>();
        CompletableFuture<javafx.scene.image.WritableImage> drawn = new CompletableFuture<>();
        ZoneId here = ZoneId.systemDefault();
        Platform.runLater(() -> {
            try {
                DashboardView view = new DashboardView();
                view.setKomets(List.of(BUILT_HERE, LATEST));
                new Scene(view, 1080, 640);
                view.showKomets();
                // A Komet that has no UI driver ignores the port it was given: nothing answers on 47790.
                view.setRunning(List.of(PLAIN, TRIAL), java.util.Set.of(47790));
                view.applyCss();
                view.layout();
                TableView<RunningKomets.Row> table = table(view);
                ports.complete(table.getItems().stream().map(row -> String.valueOf(table.getColumns().get(5).getCellData(row))).toList());
                javafx.scene.control.Alert quit = DashboardView.quitDialog(TRIAL, "pizza-trial", here);
                javafx.scene.control.Button cancel = (javafx.scene.control.Button) quit.getDialogPane()
                        .lookupButton(javafx.scene.control.ButtonType.CANCEL);
                quit.getDialogPane().applyCss();
                quit.getDialogPane().layout();
                List<String> words = new java.util.ArrayList<>(List.of(quit.getTitle()));
                words.addAll(Words.of(quit.getDialogPane()));
                words.add(quit.getButtonTypes().stream().map(javafx.scene.control.ButtonType::getText).toList().toString());
                words.add("Return cancels: " + cancel.isDefaultButton());
                asked.complete(words);
                List<String> plain = new java.util.ArrayList<>(Words.of(DashboardView.quitDialog(PLAIN, "pizza-kb", here).getDialogPane()));
                plain.add(DashboardView.quitText(PLAIN, here));
                askedOfAPlainKomet.complete(plain);
                drawn.complete(quit.getDialogPane().getScene().snapshot(null));
            } catch (RuntimeException | AssertionError e) {
                for (CompletableFuture<?> future : List.of(ports, asked, askedOfAPlainKomet, drawn)) {
                    future.completeExceptionally(e);
                }
            }
        });

        write(drawn.get(30, TimeUnit.SECONDS), Path.of("target", "dashboard-quit-question.png"));
        assertThat(ports.get(30, TimeUnit.SECONDS)).containsExactly("", "47790, no answer");
        assertThat(asked.get(30, TimeUnit.SECONDS)).contains("Quit Komet",
                "Quit Komet 26.1203.1802 on pizza-trial, process 47123?",
                "It started " + TRIAL.startedText(here) + ". It was started for: trial of the Running list.\n\n"
                        + KometQuit.whatAQuitDoes(),
                "[Cancel, Quit]", "Return cancels: true");
        assertThat(askedOfAPlainKomet.get(30, TimeUnit.SECONDS)).contains(
                "Quit Komet 26.1125.228 on pizza-kb, process 40585?",
                "It started " + PLAIN.startedText(here) + ". It was started with no words for what it is for, so it may be a"
                        + " person's own.\n\n" + KometQuit.whatAQuitDoes());
    }

    @Test
    void theWindowAsksBeforeTheTerminateSignalAndOffersAStackTraceOfKometsThreads() throws Exception {
        KometQuit.Outcome stillRunning = new KometQuit.Outcome(KometQuit.State.STILL_RUNNING, "Asked Komet 26.1203.1802 on"
                + " pizza-trial, process 47123 to quit. It is still running after 30 seconds. It may be showing a question in a"
                + " window of its own, and it quits when that is answered.");
        CompletableFuture<java.util.Map<String, Object>> seen = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                java.util.Map<String, Object> steps = new java.util.LinkedHashMap<>();
                javafx.scene.control.Dialog<KometThreads.Where> dialog = DashboardView.signalDialog(TRIAL, "pizza-trial", stillRunning);
                javafx.scene.control.DialogPane pane = dialog.getDialogPane();
                pane.applyCss();
                pane.layout();
                steps.put("words", Words.of(pane));
                @SuppressWarnings("unchecked")
                javafx.scene.control.ChoiceBox<KometThreads.Where> threads =
                        (javafx.scene.control.ChoiceBox<KometThreads.Where>) pane.lookup("#" + DashboardView.SIGNAL_THREADS_ID);
                steps.put("places", threads.getItems().stream().map(KometThreads.Where::shown).toList());
                steps.put("chosen at first", threads.getValue());
                List<String> buttons = new java.util.ArrayList<>();
                javafx.scene.control.ButtonType send = null;
                javafx.scene.control.ButtonType leave = null;
                for (javafx.scene.control.ButtonType type : pane.getButtonTypes()) {
                    buttons.add(type.getText() + (((javafx.scene.control.Button) pane.lookupButton(type)).isDefaultButton()
                            ? ", which Return presses" : ""));
                    if (type.getButtonData() == javafx.scene.control.ButtonBar.ButtonData.OK_DONE) {
                        send = type;
                    } else {
                        leave = type;
                    }
                }
                steps.put("buttons", buttons);
                threads.getSelectionModel().select(KometThreads.Where.BOTH);
                steps.put("answer when sent", dialog.getResultConverter().call(send));
                steps.put("answer when left running", String.valueOf(dialog.getResultConverter().call(leave)));
                steps.put("drawn", pane.getScene().snapshot(null));
                seen.complete(steps);
            } catch (RuntimeException | AssertionError e) {
                seen.completeExceptionally(e);
            }
        });

        java.util.Map<String, Object> steps = seen.get(30, TimeUnit.SECONDS);
        write((javafx.scene.image.WritableImage) steps.remove("drawn"), Path.of("target", "dashboard-quit-signal-question.png"));
        assertThat(steps.get("words")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.list(String.class))
                .contains("Send the terminate signal to Komet 26.1203.1802 on pizza-trial, process 47123?", stillRunning.text(),
                        KometQuit.whatTheSignalDoes(), "A stack trace of Komet's threads, taken first",
                        KometQuit.whatAStackTraceDoes());
        assertThat(steps.get("places")).isEqualTo(List.of("None", "Beside Komet's logs", "Beside the dashboard's logs", "Beside both"));
        assertThat(steps.get("chosen at first")).isEqualTo(KometThreads.Where.NONE);
        assertThat(steps.get("buttons")).as("Return leaves the Komet running")
                .isEqualTo(List.of("Leave it running, which Return presses", "Send the terminate signal"));
        assertThat(steps.get("answer when sent")).isEqualTo(KometThreads.Where.BOTH);
        assertThat(steps.get("answer when left running")).isEqualTo("null");
    }

    @Test
    void developerOptionsOfferTheUiDriverInTheOpenRow() throws Exception {
        CompletableFuture<java.util.Map<String, Object>> seen = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                java.util.Map<String, Object> steps = new java.util.LinkedHashMap<>();
                List<Boolean> set = new java.util.ArrayList<>();
                DashboardView view = new DashboardView();
                view.setOnDeveloperOptions(set::add);
                view.setKomets(List.of(LATEST));
                view.setFamilies(List.of(new KnowledgeBaseFamily("pizza-kb", List.of(store("pizza-kb")))));
                Scene scene = new Scene(view, 1080, 640);
                view.select("pizza-kb");
                view.applyCss();
                view.layout();
                steps.put("offered before", view.lookup("#" + DashboardView.WITH_DRIVER_ID) != null);
                steps.put("with the driver before", view.withDriver());

                view.showKomets();
                view.applyCss();
                view.layout();
                javafx.scene.control.CheckBox developer = (javafx.scene.control.CheckBox) view.lookup("#developer-options");
                steps.put("the setting", developer.getText() + " selected=" + developer.isSelected());
                developer.fire();
                steps.put("the setting is passed on", List.copyOf(set));

                view.setDeveloperOptions(true);
                view.select("pizza-kb");
                view.applyCss();
                view.layout();
                javafx.scene.control.CheckBox driver = (javafx.scene.control.CheckBox) view.lookup("#" + DashboardView.WITH_DRIVER_ID);
                steps.put("offered with developer options", driver == null ? "not offered" : driver.getText() + " selected=" + driver.isSelected());
                steps.put("with the driver before it is ticked", view.withDriver());
                driver.fire();
                steps.put("with the driver once ticked", view.withDriver());
                steps.put("drawn", scene.snapshot(null));

                view.setDeveloperOptions(false);
                view.applyCss();
                view.layout();
                steps.put("offered after", view.lookup("#" + DashboardView.WITH_DRIVER_ID) != null);
                steps.put("with the driver after", view.withDriver());
                seen.complete(steps);
            } catch (RuntimeException | AssertionError e) {
                seen.completeExceptionally(e);
            }
        });

        java.util.Map<String, Object> steps = seen.get(30, TimeUnit.SECONDS);
        write((javafx.scene.image.WritableImage) steps.remove("drawn"), Path.of("target", "dashboard-open-with-driver.png"));
        assertThat(steps).containsExactly(
                Map.entry("offered before", false), Map.entry("with the driver before", false),
                Map.entry("the setting", "Developer options selected=false"), Map.entry("the setting is passed on", List.of(true)),
                Map.entry("offered with developer options", "with the UI driver selected=false"),
                Map.entry("with the driver before it is ticked", false), Map.entry("with the driver once ticked", true),
                Map.entry("offered after", false), Map.entry("with the driver after", false));
    }

    /** The Running section's title, then the words in it. */
    private static List<String> titled(DashboardView view) {
        TitledPane pane = pane(view);
        List<String> words = new java.util.ArrayList<>(List.of(pane.getText()));
        words.addAll(Words.of(pane.getContent()));
        return words;
    }

    private static TitledPane pane(DashboardView view) {
        return view.lookupAll(".titled-pane").stream().map(TitledPane.class::cast)
                .filter(pane -> pane.getText().startsWith("Running")).findFirst().orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private static TableView<RunningKomets.Row> table(DashboardView view) {
        return (TableView<RunningKomets.Row>) view.lookup("#" + DashboardView.RUNNING_ID);
    }

    private static RunningKomets.Row row(long pid, Path java, Instant started, String... options) {
        List<String> arguments = new java.util.ArrayList<>(List.of(options));
        arguments.addAll(arguments.size() - 1, List.of("-m", "dev.ikm.komet.desktop/dev.ikm.komet.desktop.KometLauncher"));
        return RunningKomets.row(HeapSizing.running(pid, arguments, 64 * GIB), Optional.of(java.toString()), arguments,
                Optional.of(started), List.of(BUILT_HERE, LATEST));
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
