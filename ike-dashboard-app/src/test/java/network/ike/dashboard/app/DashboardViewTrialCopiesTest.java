package network.ike.dashboard.app;

import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.image.PixelReader;
import javafx.scene.image.WritableImage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Trial copies in the window (KEC, 2026-12-03, addition 4 of decision 25 of {@code dev-ike-dashboard};
 * IKE-Network/ike-issues#1428): Copy to a new folder… asks what the copy is for, the folders of a knowledge
 * base show which are trial copies, a folder's menu marks one that was made before, and a notice counts the
 * old ones and lists them inside its card. Drawn to {@code target/dashboard-trial-copies.png} and
 * {@code target/dashboard-trial-copies-folders.png}.
 */
class DashboardViewTrialCopiesTest {

    private static final Coordinate PIZZA = new Coordinate("network.ike.data", "pizza-kb", "20250627.1-SNAPSHOT");
    private static final ZoneId HERE = ZoneId.systemDefault();
    private static final KnowledgeBase MAIN = folder("pizza-kb", 52_000_000);
    private static final KnowledgeBase TRIAL = folder("pizza-upgrade-trial", 61_000_000);
    private static final KnowledgeBase MARKED = folder("pizza-teaching", 2_400_000_000L);
    private static final KnowledgeBase RECENT = folder("pizza-quit-trial", 52_000_000);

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
    void theFoldersOfAKnowledgeBaseShowWhichAreTrialCopiesAndWhatEachIsFor() throws Exception {
        List<TrialCopy.Found> copies = copies(Instant.now());
        Map<String, Object> seen = onFx(() -> {
            Map<String, Object> steps = new LinkedHashMap<>();
            DashboardView view = view(copies);
            view.select("pizza-kb");
            Scene scene = view.getScene();
            draw(view);
            @SuppressWarnings("unchecked")
            TableView<KnowledgeBase> table = (TableView<KnowledgeBase>) view.lookup(".table-view");
            steps.put("headings", table.getColumns().stream().map(column -> column.getText()).toList());
            steps.put("what each is for", table.getItems().stream()
                    .map(folder -> folder.name() + ": " + table.getColumns().getLast().getCellData(folder)).toList());
            steps.put("the newest folder's menu", menu(table, MAIN));
            steps.put("a trial copy's menu", menu(table, TRIAL));
            table.getSelectionModel().select(TRIAL);
            draw(view);
            steps.put("the chosen trial copy", Words.of(view));
            steps.put("drawn", scene.snapshot(null));
            return steps;
        });

        write((WritableImage) seen.get("drawn"), Path.of("target", "dashboard-trial-copies-folders.png"));
        assertThat(seen.get("headings")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.list(String.class))
                .endsWith("Trial copy for");
        assertThat(seen.get("what each is for")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.list(String.class))
                .containsExactlyInAnyOrder("pizza-kb: ", "pizza-upgrade-trial: a trial of the upgrade to format 3",
                        "pizza-teaching: the course of spring 2026", "pizza-quit-trial: the Quit trial of #1427");
        assertThat(seen.get("the newest folder's menu")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.list(String.class))
                .as("a folder that is no trial copy can be marked as one").contains("Copy to a new folder…", "Mark as a trial copy…");
        assertThat(seen.get("a trial copy's menu")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.list(String.class))
                .contains("Copy to a new folder…").doesNotContain("Mark as a trial copy…");
        assertThat(seen.get("the chosen trial copy")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.list(String.class))
                .contains(copies.get(1).note().text(HERE));
    }

    @Test
    void aNoticeCountsTheOldTrialCopiesAndListsThemInsideItsCard() throws Exception {
        List<TrialCopy.Found> copies = copies(Instant.now());
        Map<String, Object> seen = onFx(() -> {
            Map<String, Object> steps = new LinkedHashMap<>();
            DashboardView view = view(copies);
            view.showNotices();
            Scene scene = view.getScene();
            draw(view);
            steps.put("the notice", Words.of(view));
            steps.put("closed at first", view.lookup("#" + DashboardView.TRIAL_COPIES_ID) == null);

            button(view, "Show the list").fire();
            draw(view);
            @SuppressWarnings("unchecked")
            TableView<TrialCopy.Found> table = (TableView<TrialCopy.Found>) view.lookup("#" + DashboardView.TRIAL_COPIES_ID);
            steps.put("headings", table.getColumns().stream().map(column -> column.getText()).toList());
            steps.put("rows", table.getItems().stream().map(copy -> table.getColumns().stream()
                    .map(column -> String.valueOf(column.getCellData(copy))).toList()).toList());
            Button trash = (Button) view.lookup("#notice-trial-copies-trash");
            steps.put("Move to Trash before a choice", trash.getText() + " disabled=" + trash.isDisable());
            table.getSelectionModel().select(0);
            steps.put("Move to Trash with one chosen", "disabled=" + trash.isDisable());
            steps.put("its button reads Close", buttons(view, "Show the list").isEmpty() && buttons(view, "Close").size() == 1);
            steps.put("no button moves all at once", view.lookupAll(".button").stream().map(Button.class::cast)
                    .map(Button::getText).filter(text -> text.toLowerCase().matches(".*\\ball\\b.*")).toList());
            steps.put("drawn", scene.snapshot(null));

            // A copy moved to the Trash leaves the list, and the list stays open on the ones that remain.
            view.setTrialCopies(List.of(copies.get(1), copies.get(2)));
            draw(view);
            @SuppressWarnings("unchecked")
            TableView<TrialCopy.Found> after = (TableView<TrialCopy.Found>) view.lookup("#" + DashboardView.TRIAL_COPIES_ID);
            steps.put("after one is gone", after == null ? List.of("closed")
                    : after.getItems().stream().map(copy -> copy.folder().name()).toList());

            button(view, "Close").fire();
            draw(view);
            steps.put("closed again", view.lookup("#" + DashboardView.TRIAL_COPIES_ID) == null);
            return steps;
        });

        write((WritableImage) seen.get("drawn"), Path.of("target", "dashboard-trial-copies.png"));
        assertThat(seen.get("the notice")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.list(String.class))
                .contains("2 trial copies are older than two weeks", "They take " + DashboardCommand.size(2_461_000_000L)
                        + ". The list says what each is for, and each can be moved to the " + Finder.trashName() + " from there.");
        assertThat(seen.get("closed at first")).isEqualTo(true);
        assertThat(seen.get("headings")).isEqualTo(List.of("Folder", "What it is for", "Date", "By", "Copied from", "Size"));
        assertThat(seen.get("rows")).as("the oldest first, and the recent one left out").isEqualTo(List.of(
                List.of("pizza-teaching", "the course of spring 2026", copies.get(0).note().dateText(HERE), "Test Person", "",
                        DashboardCommand.size(2_400_000_000L)),
                List.of("pizza-upgrade-trial", "a trial of the upgrade to format 3", copies.get(1).note().dateText(HERE),
                        "Test Assistant", "pizza-kb", DashboardCommand.size(61_000_000))));
        assertThat(seen.get("Move to Trash before a choice")).isEqualTo("Move to " + Finder.trashName() + "… disabled=true");
        assertThat(seen.get("Move to Trash with one chosen")).isEqualTo("disabled=false");
        assertThat(seen.get("its button reads Close")).isEqualTo(true);
        assertThat(seen.get("no button moves all at once")).isEqualTo(List.of());
        assertThat(seen.get("after one is gone")).isEqualTo(List.of("pizza-upgrade-trial"));
        assertThat(seen.get("closed again")).isEqualTo(true);
    }

    @Test
    void copyToANewFolderAsksWhatTheCopyIsForAndMarkAsATrialCopyNeedsAnAnswer(@TempDir Path solor) throws Exception {
        Path folder = Files.createDirectories(solor.resolve("pizza-kb"));
        KnowledgeBase store = new KnowledgeBase("pizza-kb", folder, StoreKind.ROCKS, 52_000_000, Optional.of(PIZZA), Map.of(),
                Instant.parse("2026-10-23T23:23:18Z"));
        Map<String, Object> seen = onFx(() -> {
            Map<String, Object> steps = new LinkedHashMap<>();
            Dialog<DashboardView.CopyRequest> copy = DashboardView.copyDialog(store);
            DialogPane pane = copy.getDialogPane();
            pane.applyCss();
            pane.layout();
            TextField purpose = (TextField) pane.lookup("#trial-copy-purpose");
            steps.put("copy words", Words.of(pane));
            steps.put("copy with no answer", "disabled=" + ok(pane).isDisable());
            purpose.setText("x".repeat(81));
            steps.put("copy with too many words", "disabled=" + ok(pane).isDisable() + " " + Words.of(pane).getLast());
            purpose.setText("  a trial of   the upgrade ");
            steps.put("copy with an answer", "disabled=" + ok(pane).isDisable());
            steps.put("copy answers", copy.getResultConverter().call(pane.getButtonTypes().stream()
                    .filter(type -> type.getButtonData() == ButtonBar.ButtonData.OK_DONE).findFirst().orElseThrow()));
            purpose.setText("");
            steps.put("copy answers with no words", copy.getResultConverter().call(pane.getButtonTypes().stream()
                    .filter(type -> type.getButtonData() == ButtonBar.ButtonData.OK_DONE).findFirst().orElseThrow()));
            steps.put("copy drawn", pane.getScene().snapshot(null));

            Dialog<String> mark = DashboardView.markDialog(store);
            DialogPane markPane = mark.getDialogPane();
            markPane.applyCss();
            markPane.layout();
            steps.put("mark words", Words.of(markPane));
            steps.put("mark with no answer", "disabled=" + ok(markPane).isDisable());
            ((TextField) markPane.lookup("#trial-copy-purpose")).setText("the course of spring 2026");
            steps.put("mark with an answer", "disabled=" + ok(markPane).isDisable());
            return steps;
        });

        write((WritableImage) seen.get("copy drawn"), Path.of("target", "dashboard-copy-dialog-purpose.png"));
        assertThat(seen.get("copy words")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.list(String.class))
                .contains("New folder name", "What is it for?", DashboardView.copyPurposeText());
        assertThat(seen.get("copy with no answer")).as("the answer may be left empty").isEqualTo("disabled=false");
        assertThat(seen.get("copy with too many words"))
                .isEqualTo("disabled=true What it is for takes a few words, 80 characters at most. These are 81.");
        assertThat(seen.get("copy with an answer")).isEqualTo("disabled=false");
        assertThat(seen.get("copy answers")).isEqualTo(new DashboardView.CopyRequest("pizza-kb Copy", Optional.of("a trial of the upgrade")));
        assertThat(seen.get("copy answers with no words")).isEqualTo(new DashboardView.CopyRequest("pizza-kb Copy", Optional.empty()));
        assertThat(seen.get("mark words")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.list(String.class))
                .contains("What is it for?", DashboardView.markText());
        assertThat(seen.get("mark with no answer")).as("the answer is what makes it a trial copy").isEqualTo("disabled=true");
        assertThat(seen.get("mark with an answer")).isEqualTo("disabled=false");
    }

    @Test
    void aTrialCopyWithTheFolderItWasCopiedFromBesideItCanBeReset(@TempDir Path solor) throws Exception {
        KnowledgeBase main = folder(solor, "pizza-kb", 52_000_000);
        KnowledgeBase demo = folder(solor, "pizza-demo", 61_000_000);
        KnowledgeBase orphan = folder(solor, "pizza-orphan", 52_000_000);
        KnowledgeBase marked = folder(solor, "pizza-teaching", 52_000_000);
        Instant now = Instant.now();
        List<TrialCopy.Found> copies = List.of(
                new TrialCopy.Found(demo, TrialCopy.made("the talk of 2026-12-22", now, "Test Person", "pizza-kb")),
                new TrialCopy.Found(orphan, TrialCopy.made("a trial", now, "Test Person", "pizza-gone")),
                new TrialCopy.Found(marked, TrialCopy.marked("the course of spring 2026", now, "Test Person")));
        String unsaved = "1 change set is in no git repository, so it is only in this folder.";
        Map<String, Object> seen = onFx(() -> {
            Map<String, Object> steps = new LinkedHashMap<>();
            DashboardView view = new DashboardView();
            view.setKomets(List.of(new KometInstallation("Komet Desktop 26.1125.228", "26.1125.228",
                    Path.of("Applications", "Komet.app"), Path.of("Applications", "Komet.app", "Contents", "MacOS", "Komet"))));
            view.setTrialCopies(copies);
            view.setFamilies(List.of(new KnowledgeBaseFamily("pizza-kb", List.of(main, demo, orphan, marked))));
            Scene scene = new Scene(view, 1080, 760);
            draw(view);
            view.select("pizza-kb");
            draw(view);
            @SuppressWarnings("unchecked")
            TableView<KnowledgeBase> table = (TableView<KnowledgeBase>) view.lookup(".table-view");
            steps.put("the trial copy's menu", menu(table, demo));
            steps.put("the menu of the folder it was copied from", menu(table, main));
            steps.put("the menu of a trial copy whose folder is gone", menu(table, orphan));
            steps.put("the menu of a folder marked later", menu(table, marked));
            table.getSelectionModel().select(demo);
            draw(view);
            steps.put("the trial copy's buttons", view.lookupAll(".button").stream().map(Button.class::cast)
                    .filter(Button::isVisible).map(Button::getText).toList());
            steps.put("drawn", scene.snapshot(null));
            table.getSelectionModel().select(main);
            draw(view);
            steps.put("the buttons of the folder it was copied from", buttons(view, DashboardView.RESET).stream()
                    .filter(Button::isVisible).toList());

            javafx.scene.control.Alert asks = DashboardView.resetAlert(demo, "pizza-kb", new UnsavedWork.Report(List.of(), 0, true));
            steps.put("asks", asks.getHeaderText());
            steps.put("says", asks.getContentText());
            steps.put("answers", asks.getButtonTypes().stream().map(javafx.scene.control.ButtonType::getText).toList());
            steps.put("kind", asks.getAlertType());
            javafx.scene.control.Alert warns = DashboardView.resetAlert(demo, "pizza-kb", new UnsavedWork.Report(List.of(unsaved), 0, true));
            steps.put("kind with work saved nowhere else", warns.getAlertType());
            steps.put("says of that work", warns.getContentText());
            return steps;
        });

        write((WritableImage) seen.get("drawn"), Path.of("target", "dashboard-trial-copy-reset.png"));
        assertThat(seen.get("the trial copy's menu")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.list(String.class))
                .as("Reset… stands before Move to Trash…").containsSubsequence(DashboardView.RESET, "Move to " + Finder.trashName() + "…");
        assertThat(seen.get("the menu of the folder it was copied from")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.list(String.class))
                .doesNotContain(DashboardView.RESET);
        assertThat(seen.get("the menu of a trial copy whose folder is gone")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.list(String.class))
                .as("there is nothing to reset it from").doesNotContain(DashboardView.RESET);
        assertThat(seen.get("the menu of a folder marked later")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.list(String.class))
                .as("its file names no folder").doesNotContain(DashboardView.RESET);
        assertThat(seen.get("the trial copy's buttons")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.list(String.class))
                .as("a button that is always there, beside the folder's other actions")
                .containsSubsequence("Copy to a new folder…", DashboardView.RESET, "Move to " + Finder.trashName() + "…");
        assertThat(seen.get("the buttons of the folder it was copied from")).isEqualTo(List.of());
        assertThat(seen.get("asks")).isEqualTo("Reset " + Names.of("pizza-demo") + " from " + Names.of("pizza-kb") + "?");
        assertThat(seen.get("says")).isEqualTo(Names.of("pizza-demo") + " as it is now moves to the " + Finder.trashName()
                + ", and a new copy of " + Names.of("pizza-kb") + " takes its name, with the change sets, preferences and"
                + " repositories of " + Names.of("pizza-kb") + ".\n\nEverything done in " + Names.of("pizza-demo")
                + " since it was copied goes to the " + Finder.trashName() + " with it.\n\nYou can restore the folder from the "
                + Finder.trashName() + " if you need it. The disk space is freed when you empty the " + Finder.trashName() + ".");
        assertThat(seen.get("answers")).isEqualTo(List.of("Cancel", "Reset"));
        assertThat(seen.get("kind")).isEqualTo(javafx.scene.control.Alert.AlertType.CONFIRMATION);
        assertThat(seen.get("kind with work saved nowhere else")).isEqualTo(javafx.scene.control.Alert.AlertType.WARNING);
        assertThat((String) seen.get("says of that work")).contains("That includes work that is saved nowhere else:\n• " + unsaved);
    }

    /** A folder of the Pizza knowledge base that is on disk, as a reset needs the folder a copy came from to be. */
    private static KnowledgeBase folder(Path solor, String name, long bytes) throws java.io.IOException {
        KnowledgeBaseDescriptor descriptor = new KnowledgeBaseDescriptor(1, PIZZA, Optional.empty(), "Pizza", "rocks", 3,
                Instant.parse("2026-10-23T23:23:18Z"), "public", "META-INF/ike/icon.png");
        return new KnowledgeBase(name, Files.createDirectories(solor.resolve(name)), StoreKind.ROCKS, bytes, Optional.of(PIZZA),
                Map.of(KnowledgeBase.ENTITY_FORMAT, "3"), Instant.parse("2026-10-23T23:23:18Z"), DescriptorCheck.met(descriptor));
    }

    /** The trial copies of the tests, the oldest first: one marked 40 days ago, one made 20 days ago, one made yesterday. */
    private static List<TrialCopy.Found> copies(Instant now) {
        return List.of(
                new TrialCopy.Found(MARKED, TrialCopy.marked("the course of spring 2026", now.minus(Duration.ofDays(40)), "Test Person")),
                new TrialCopy.Found(TRIAL, TrialCopy.made("a trial of the upgrade to format 3", now.minus(Duration.ofDays(20)),
                        "Test Assistant", "pizza-kb")),
                new TrialCopy.Found(RECENT, TrialCopy.made("the Quit trial of #1427", now.minus(Duration.ofDays(1)),
                        "Test Assistant", "pizza-kb")));
    }

    private static DashboardView view(List<TrialCopy.Found> copies) {
        DashboardView view = new DashboardView();
        view.setKomets(List.of(new KometInstallation("Komet Desktop 26.1125.228", "26.1125.228",
                Path.of("Applications", "Komet.app"), Path.of("Applications", "Komet.app", "Contents", "MacOS", "Komet"))));
        view.setTrialCopies(copies);
        view.setFamilies(List.of(new KnowledgeBaseFamily("pizza-kb", List.of(MAIN, TRIAL, MARKED, RECENT))));
        new Scene(view, 1080, 760);
        draw(view);
        return view;
    }

    private static List<String> menu(TableView<KnowledgeBase> table, KnowledgeBase folder) {
        return table.lookupAll(".table-row-cell").stream().map(TableRow.class::cast).filter(row -> row.getItem() == folder)
                .findFirst().orElseThrow().getContextMenu().getItems().stream().map(MenuItem::getText).toList();
    }

    private static Button ok(DialogPane pane) {
        return (Button) pane.lookupButton(pane.getButtonTypes().stream()
                .filter(type -> type.getButtonData() == ButtonBar.ButtonData.OK_DONE).findFirst().orElseThrow());
    }

    private static KnowledgeBase folder(String name, long bytes) {
        KnowledgeBaseDescriptor descriptor = new KnowledgeBaseDescriptor(1, PIZZA, Optional.empty(), "Pizza", "rocks", 3,
                Instant.parse("2026-10-23T23:23:18Z"), "public", "META-INF/ike/icon.png");
        return new KnowledgeBase(name, Path.of("/Solor", name), StoreKind.ROCKS, bytes, Optional.of(PIZZA),
                Map.of(KnowledgeBase.ENTITY_FORMAT, "3"), Instant.parse("2026-10-23T23:23:18Z"), DescriptorCheck.met(descriptor));
    }

    private static void draw(DashboardView view) {
        view.applyCss();
        view.layout();
    }

    private static List<Button> buttons(DashboardView view, String text) {
        return view.lookupAll(".button").stream().map(Button.class::cast).filter(button -> button.getText().equals(text)).toList();
    }

    private static Button button(DashboardView view, String text) {
        return buttons(view, text).stream().filter(Button::isVisible).findFirst()
                .orElseThrow(() -> new AssertionError("no button " + text));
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

    private static void write(WritableImage image, Path png) throws Exception {
        int width = (int) image.getWidth();
        int height = (int) image.getHeight();
        BufferedImage buffered = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        PixelReader pixels = image.getPixelReader();
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                buffered.setRGB(x, y, pixels.getArgb(x, y));
            }
        }
        Files.createDirectories(png.getParent());
        ImageIO.write(buffered, "png", png.toFile());
    }
}
