/*
 * Copyright © 2026 Knowledge Graphlet / IKE Network
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package network.ike.dashboard.app;

import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeTableRow;
import javafx.scene.control.TreeTableView;
import javafx.stage.Stage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A knowledge base opened in the Nexus browser shows its rows wherever the browser is: inside its notice, through
 * the notices being drawn again, and in its window (Joaquin Blaya, 2026-12-17: opened, with nothing under it).
 */
class NexusBrowserRowsTest {

    private static final Coordinate PIZZA = new Coordinate("network.ike.data", "pizza-kb", "20250627.1-SNAPSHOT");
    private static final Coordinate SOLOR = new Coordinate("network.ike.data", "solor-kb", "1-SNAPSHOT");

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
    void anOpenedKnowledgeBaseShowsItsRowsInTheNoticeThroughRedrawsAndInTheWindow() throws Exception {
        Map<String, Object> seen = new LinkedHashMap<>();
        DashboardView view = onFx(() -> {
            DashboardView made = new DashboardView();
            made.setCatalog(catalog());
            Stage stage = new Stage();
            stage.setScene(new Scene(made, 1080, 900));
            stage.show();
            return made;
        });
        pulse();
        onFx(() -> {
            button(view, "Browse Nexus").fire();
            return null;
        });
        pulse();
        // What the Dashboard does while a person reads the list: Nexus and ~/Solor checked again.
        onFx(() -> {
            view.setCatalog(catalog());
            view.setFamilies(List.of());
            return null;
        });
        pulse();
        seen.put("rows show the list's own entries", rowsCurrent(view));
        clickArrows(view);
        pulse();
        seen.put("in the notice", drawnUnder(view));
        onFx(() -> {
            view.showKnowledgeBases();
            view.applyCss();
            view.layout();
            view.lookupAll(".button").stream().map(Button.class::cast)
                    .filter(button -> button.getText().equals("Get from Nexus…")).findFirst().orElseThrow().fire();
            topLevel(view).forEach(item -> item.setExpanded(false));
            return null;
        });
        pulse();
        onFx(() -> {
            view.setCatalog(catalog());
            return null;
        });
        pulse();
        clickArrows(view);
        pulse();
        seen.put("in the window", drawnUnder(view));

        assertThat(seen.get("rows show the list's own entries")).isEqualTo(true);
        assertThat(seen.get("in the notice")).isEqualTo(OPENED);
        assertThat(seen.get("in the window")).isEqualTo(OPENED);
    }

    private static final Map<String, List<String>> OPENED =
            Map.of("Pizza", List.of("Databases", "Rocks"), "SOLOR", List.of("Databases", "Rocks"));

    /** Whether every drawn row shows the entry the list holds at its place, not one the list has let go of. */
    private static boolean rowsCurrent(DashboardView view) throws Exception {
        return onFx(() -> rows(table(view)).stream()
                .allMatch(row -> row.getTreeItem() == table(view).getTreeItem(row.getIndex())));
    }

    /** Clicks the arrow of each knowledge base drawn, as the row's arrow does: it opens the row's own entry. */
    private static void clickArrows(DashboardView view) throws Exception {
        onFx(() -> {
            rows(table(view)).stream().filter(row -> row.getTreeItem().getValue() instanceof KnowledgeBaseTree.Node node
                            && node.kind() == KnowledgeBaseTree.Kind.KNOWLEDGE_BASE)
                    .forEach(row -> row.getTreeItem().setExpanded(true));
            return null;
        });
    }

    private static List<TreeTableRow<?>> rows(TreeTableView<KnowledgeBaseTree.Node> table) {
        return table.lookupAll(".tree-table-row-cell").stream()
                .filter(TreeTableRow.class::isInstance).<TreeTableRow<?>>map(TreeTableRow.class::cast)
                .filter(row -> row.isVisible() && row.getTreeItem() != null && !row.isEmpty())
                .sorted(java.util.Comparator.comparingInt(TreeTableRow::getIndex)).toList();
    }

    /** Each top-level knowledge base, with the labels of the rows drawn beneath it, in order. */
    private static Map<String, List<String>> drawnUnder(DashboardView view) throws Exception {
        return onFx(() -> {
            TreeTableView<KnowledgeBaseTree.Node> table = table(view);
            Map<String, List<String>> under = new LinkedHashMap<>();
            String current = null;
            for (TreeTableRow<?> row : rows(table)) {
                KnowledgeBaseTree.Node node = (KnowledgeBaseTree.Node) row.getItem();
                if (node.kind() == KnowledgeBaseTree.Kind.KNOWLEDGE_BASE) {
                    current = node.label();
                    under.put(current, new java.util.ArrayList<>());
                } else if (current != null) {
                    under.get(current).add(node.label());
                }
            }
            return under;
        });
    }

    private static List<TreeItem<KnowledgeBaseTree.Node>> topLevel(DashboardView view) {
        return table(view).getRoot().getChildren();
    }

    @SuppressWarnings("unchecked")
    private static TreeTableView<KnowledgeBaseTree.Node> table(DashboardView view) {
        Node found = view.browser().lookup(".tree-table-view");
        return (TreeTableView<KnowledgeBaseTree.Node>) found;
    }

    private static NexusCatalog.Catalog catalog() throws IOException {
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB), "png", png);
        Map<Coordinate, NexusCatalog.Described> described = new LinkedHashMap<>();
        for (Map.Entry<Coordinate, String> named : Map.of(PIZZA, "Pizza", SOLOR, "SOLOR").entrySet()) {
            described.put(named.getKey(), new NexusCatalog.Described(new KnowledgeBaseDescriptor(1, named.getKey(),
                    Optional.empty(), named.getValue(), "rocks", 3, Instant.parse("2026-10-24T00:19:00Z"), "restricted",
                    "META-INF/ike/icon.png", KnowledgeBaseDescriptor.Memory.NONE, Optional.empty()), png.toByteArray()));
        }
        Instant deployed = Instant.parse("2026-12-16T16:21:16Z");
        return NexusCatalog.Catalog.of(List.of(new NexusCatalog.Offer(PIZZA, "rkb", 2_530_000, deployed, "hosted"),
                new NexusCatalog.Offer(SOLOR, "rkb", 1_370_000_000, deployed, "hosted")), described);
    }

    /** Lets a few pulses draw what changed, as a person's screen would. */
    private static void pulse() throws Exception {
        Thread.sleep(300);
        onFx(() -> null);
    }

    private static Button button(DashboardView view, String text) {
        return view.lookupAll(".button").stream().map(Button.class::cast)
                .filter(button -> button.getText().equals(text) && button.isVisible()).findFirst()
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
}
