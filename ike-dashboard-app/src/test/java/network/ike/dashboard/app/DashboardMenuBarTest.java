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
import javafx.scene.control.Label;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.layout.BorderPane;
import javafx.stage.Stage;
import network.ike.desktop.DesktopApp;
import network.ike.desktop.StandardMenus;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The dashboard's menu bar: the one every IKE desktop application has, over what the window shows. The
 * menus themselves are ike-desktop's, which tests them; these tests are of what the dashboard makes of
 * them. Drawn headless with Monocle, which has no app menu, as Windows and Linux have none, so About and
 * Quit are in Help and File.
 */
class DashboardMenuBarTest {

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
    void theWindowHasTheStandardMenusOverWhatItShows() throws Exception {
        Label content = onFx(() -> new Label("the dashboard"));
        BorderPane window = onFx(() -> DashboardApp.underMenuBar(new Stage(), DashboardApp.desktopApp(page -> { }), content));

        assertThat(window.getCenter()).isSameAs(content);
        MenuBar menuBar = (MenuBar) window.getTop();
        assertThat(onFx(() -> menuBar.getMenus().stream().map(Menu::getText).toList()))
                .containsExactly("File", "Edit", "Window", "Help");
        // The dashboard has no Settings… of its own.
        assertThat(commands(menuBar, "File")).containsExactly("Close Window", "Quit");
        // No Getting started: the dashboard has no page of its own to start from. Its help book comes first.
        assertThat(commands(menuBar, "Help")).containsExactly("Using the IKE Dashboard", "Report a Problem…",
                "Reported Problems", "About the IKE Network", "About IKE Dashboard");
    }

    @Test
    void theHelpBooksPageIsInTheDashboardsOwnClasses() throws Exception {
        assertThat(DashboardApp.HELP_BOOK.present()).isTrue();
        try (InputStream page = DashboardApp.class.getClassLoader().getResourceAsStream(DashboardApp.HELP_BOOK.resource())) {
            assertThat(page).isNotNull();
            assertThat(new String(page.readAllBytes(), StandardCharsets.UTF_8))
                    .contains("<title>Using the IKE Dashboard</title>");
        }
    }

    @Test
    void aboutTheIkeNetworkOpensTheNetworksSiteTheWayTheDashboardOpensALink() throws Exception {
        List<URI> opened = new ArrayList<>();
        DesktopApp dashboard = onFx(() -> DashboardApp.desktopApp(opened::add));
        MenuBar menuBar = onFx(() -> (MenuBar) DashboardApp.underMenuBar(new Stage(), dashboard, new Label()).getTop());

        onFx(() -> {
            item(menuBar, "Help", "About the IKE Network").fire();
            return null;
        });

        assertThat(opened).containsExactly(StandardMenus.IKE_NETWORK);
    }

    @Test
    void theAboutBoxWillShowTheDashboardsNameAndIcon() throws Exception {
        DesktopApp dashboard = onFx(() -> DashboardApp.desktopApp(page -> { }));

        assertThat(dashboard.name()).isEqualTo("IKE Dashboard");
        assertThat(dashboard.icons()).hasSameSizeAs(DashboardApp.icons());
        // The dashboard's own About box is the library's, and it has no Settings….
        assertThat(dashboard.about()).isEmpty();
        assertThat(dashboard.settings()).isEmpty();
    }

    /** A menu's commands by name, separators left out. */
    private static List<String> commands(MenuBar menuBar, String menuName) throws Exception {
        return onFx(() -> menu(menuBar, menuName).getItems().stream()
                .filter(item -> !(item instanceof SeparatorMenuItem))
                .map(MenuItem::getText)
                .toList());
    }

    private static Menu menu(MenuBar menuBar, String menuName) {
        return menuBar.getMenus().stream()
                .filter(menu -> menuName.equals(menu.getText()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no " + menuName + " menu"));
    }

    private static MenuItem item(MenuBar menuBar, String menuName, String name) {
        return menu(menuBar, menuName).getItems().stream()
                .filter(item -> name.equals(item.getText()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no " + name + " in " + menuName));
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
