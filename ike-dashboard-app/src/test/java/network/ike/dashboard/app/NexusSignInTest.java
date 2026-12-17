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
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.PasswordField;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.TextField;
import javafx.stage.Stage;
import network.ike.dashboard.download.Credentials;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The window that asks for the Nexus login (IKE-Network/ike-issues#1484), headless: it keeps a login only when
 * Nexus accepts it, says a refusal and stays open, and forgets the kept login. File has Sign in to Nexus….
 */
class NexusSignInTest {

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

    /** Nexus and the preferences, kept in memory: each check answers the next status given. */
    private static final class Kept implements NexusSignIn.Actions {
        private final List<Integer> statuses = new ArrayList<>();
        private final List<Credentials> asked = new ArrayList<>();
        private final List<Credentials> saved = new ArrayList<>();
        private int forgotten;

        @Override
        public NexusLogin.Checked check(Credentials login) {
            asked.add(login);
            return NexusLogin.answer(statuses.removeFirst());
        }

        @Override
        public void save(Credentials login) {
            saved.add(login);
        }

        @Override
        public void forget() {
            forgotten++;
        }
    }

    @Test
    void aRefusalIsSaidAndNothingIsKeptThenAnAcceptedLoginIsKept() throws Exception {
        Kept kept = new Kept();
        AtomicInteger changed = new AtomicInteger();
        Dialog<Void> dialog = onFx(() -> NexusSignIn.dialog(Optional.empty(), Optional.empty(), false,
                Optional.of(NexusLogin.Problem.MISSING), kept, Runnable::run, changed::incrementAndGet));
        assertThat(onFx(() -> dialog.getDialogPane().getButtonTypes()))
                .as("no login kept: nothing to forget").containsExactly(ButtonType.CANCEL, NexusSignIn.SIGN_IN);
        Button signIn = onFx(() -> (Button) dialog.getDialogPane().lookupButton(NexusSignIn.SIGN_IN));
        TextField username = onFx(() -> (TextField) dialog.getDialogPane().lookup("#" + NexusSignIn.USERNAME_ID));
        PasswordField password = onFx(() -> (PasswordField) dialog.getDialogPane().lookup("#" + NexusSignIn.PASSWORD_ID));
        Label message = onFx(() -> (Label) dialog.getDialogPane().lookup("#" + NexusSignIn.MESSAGE_ID));
        assertThat(onFx(message::getText)).startsWith("Knowledge bases come from IKE's Nexus.");
        assertThat(onFx(signIn::isDisabled)).as("nothing typed").isTrue();

        onFx(() -> {
            username.setText(" jblaya ");
            password.setText("wrong");
            return null;
        });
        assertThat(onFx(signIn::isDisabled)).isFalse();
        kept.statuses.add(401);
        onFx(() -> {
            signIn.fire();
            return null;
        });
        assertThat(onFx(message::getText)).isEqualTo("Nexus did not accept that user name and password.");
        assertThat(kept.asked).singleElement().satisfies(login -> assertThat(login.username()).isEqualTo("jblaya"));
        assertThat(kept.saved).isEmpty();
        assertThat(changed).hasValue(0);
        String typed = onFx(() -> username.getText());
        assertThat(typed).as("what was typed stays").isEqualTo(" jblaya ");
        assertThat(onFx(signIn::isDisabled)).isFalse();

        kept.statuses.add(429);
        onFx(() -> {
            signIn.fire();
            return null;
        });
        assertThat(onFx(message::getText)).contains("paused this login");
        assertThat(kept.saved).isEmpty();

        onFx(() -> {
            password.setText("right");
            return null;
        });
        kept.statuses.add(200);
        onFx(() -> {
            signIn.fire();
            return null;
        });
        onFx(() -> null);
        assertThat(kept.saved).singleElement().satisfies(login -> {
            assertThat(login.username()).isEqualTo("jblaya");
            assertThat(new String(login.password())).isEqualTo("right");
        });
        assertThat(changed).hasValue(1);
    }

    @Test
    void forgetRemovesTheKeptLogin() throws Exception {
        Kept kept = new Kept();
        AtomicInteger changed = new AtomicInteger();
        Dialog<Void> dialog = onFx(() -> NexusSignIn.dialog(Optional.empty(), Optional.of("jblaya"), true,
                Optional.empty(), kept, Runnable::run, changed::incrementAndGet));
        assertThat(onFx(() -> dialog.getDialogPane().getButtonTypes()))
                .containsExactly(NexusSignIn.FORGET, ButtonType.CANCEL, NexusSignIn.SIGN_IN);
        TextField username = onFx(() -> (TextField) dialog.getDialogPane().lookup("#" + NexusSignIn.USERNAME_ID));
        String shown = onFx(() -> username.getText());
        assertThat(shown).as("the kept user name").isEqualTo("jblaya");
        onFx(() -> {
            ((Button) dialog.getDialogPane().lookupButton(NexusSignIn.FORGET)).fire();
            return null;
        });
        assertThat(kept.forgotten).isEqualTo(1);
        assertThat(kept.asked).isEmpty();
        assertThat(changed).hasValue(1);
    }

    @Test
    void theWindowSaysWhatIsWrong() {
        assertThat(NexusSignIn.intro(Optional.of(NexusLogin.Problem.REFUSED))).contains("did not accept");
        assertThat(NexusSignIn.intro(Optional.of(NexusLogin.Problem.LOCKED))).contains("Wait a few minutes");
        assertThat(NexusSignIn.intro(Optional.empty())).contains("in place of the login it has now");
    }

    @Test
    void fileHasSignInToNexus() throws Exception {
        MenuItem signIn = onFx(() -> new MenuItem(DashboardApp.SIGN_IN_COMMAND));
        MenuBar menuBar = onFx(() -> (MenuBar) DashboardApp.underMenuBar(new Stage(), DashboardApp.desktopApp(page -> { }),
                new Label(), List.of(signIn)).getTop());
        List<String> file = onFx(() -> menuBar.getMenus().stream().filter(menu -> menu.getText().equals("File"))
                .findFirst().map(Menu::getItems).orElseThrow().stream()
                .filter(item -> !(item instanceof SeparatorMenuItem)).map(MenuItem::getText).toList());
        assertThat(file).containsExactly("Close Window", "Sign in to Nexus…", "Quit");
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
