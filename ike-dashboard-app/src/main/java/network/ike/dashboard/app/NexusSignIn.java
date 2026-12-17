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
import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import network.ike.dashboard.download.Credentials;

import java.util.Optional;
import java.util.concurrent.Executor;

/**
 * The window that asks for the Nexus login (IKE-Network/ike-issues#1484). Sign in asks Nexus first and keeps the
 * login only when Nexus accepts it; a refusal, or a login Nexus has paused, is said in the window, which stays
 * open with what was typed. Forget removes a login the dashboard kept, and is offered only when there is one.
 */
final class NexusSignIn {

    /** The id of the user-name field. */
    static final String USERNAME_ID = "nexus-username";

    /** The id of the password field. */
    static final String PASSWORD_ID = "nexus-password";

    /** The id of the line that says what Nexus answered. */
    static final String MESSAGE_ID = "nexus-sign-in-message";

    /** The button that asks Nexus and keeps the login. */
    static final ButtonType SIGN_IN = new ButtonType("Sign in", ButtonBar.ButtonData.OK_DONE);

    /** The button that forgets the login the dashboard kept. */
    static final ButtonType FORGET = new ButtonType("Forget login", ButtonBar.ButtonData.LEFT);

    private NexusSignIn() {
    }

    /** What the window does outside itself, so it can be tried without Nexus or the person's preferences. */
    interface Actions {
        /**
         * Asks Nexus whether a login works. Called on the executor, never on the FX thread.
         *
         * @param login the login
         * @return what Nexus said
         * @throws InterruptedException if interrupted while asking
         */
        NexusLogin.Checked check(Credentials login) throws InterruptedException;

        /**
         * Keeps a login Nexus accepted.
         *
         * @param login the login
         * @throws Exception if it cannot be kept
         */
        void save(Credentials login) throws Exception;

        /**
         * Forgets the login the dashboard kept.
         *
         * @throws Exception if it cannot be forgotten
         */
        void forget() throws Exception;
    }

    /**
     * The window, not yet shown.
     *
     * @param owner    the window it belongs to, if any
     * @param saved    the user name kept, to start the user-name field with
     * @param canForget whether the dashboard keeps a login that Forget would remove
     * @param problem  what is wrong with the login now, said above the fields
     * @param actions  asks Nexus, keeps and forgets the login
     * @param executor where Nexus is asked
     * @param changed  what the dashboard does once a login is kept or forgotten, on the FX thread
     * @return the dialog
     */
    static Dialog<Void> dialog(Optional<Window> owner, Optional<String> saved, boolean canForget,
                               Optional<NexusLogin.Problem> problem, Actions actions, Executor executor, Runnable changed) {
        Dialog<Void> dialog = new Dialog<>();
        owner.ifPresent(dialog::initOwner);
        dialog.setTitle("Sign in to Nexus");
        dialog.setHeaderText("Sign in to IKE's Nexus");
        if (canForget) {
            dialog.getDialogPane().getButtonTypes().setAll(FORGET, ButtonType.CANCEL, SIGN_IN);
        } else {
            dialog.getDialogPane().getButtonTypes().setAll(ButtonType.CANCEL, SIGN_IN);
        }

        TextField username = new TextField(saved.orElse(""));
        username.setId(USERNAME_ID);
        username.setPrefColumnCount(22);
        PasswordField password = new PasswordField();
        password.setId(PASSWORD_ID);
        password.setPrefColumnCount(22);
        GridPane fields = new GridPane();
        fields.setHgap(10);
        fields.setVgap(8);
        fields.addRow(0, new Label("User name"), username);
        fields.addRow(1, new Label("Password"), password);

        Label message = new Label(intro(problem));
        message.setId(MESSAGE_ID);
        message.setWrapText(true);
        message.setMaxWidth(SelectableText.DIALOG_WIDTH);
        Label kept = new Label("The dashboard keeps this login in your preferences on this computer.");
        kept.setWrapText(true);
        kept.setMaxWidth(SelectableText.DIALOG_WIDTH);
        kept.setStyle("-fx-font-size: 0.9em; -fx-opacity: 0.75;");
        VBox content = new VBox(12, message, fields, kept);
        content.setPadding(new Insets(12, 16, 4, 16));
        dialog.getDialogPane().setContent(content);

        Button signIn = (Button) dialog.getDialogPane().lookupButton(SIGN_IN);
        signIn.disableProperty().bind(username.textProperty().isEmpty().or(password.textProperty().isEmpty()));
        signIn.addEventFilter(ActionEvent.ACTION, event -> {
            // The window stays open while Nexus is asked, and after a refusal.
            event.consume();
            Credentials login = new Credentials(username.getText().strip(), password.getText().toCharArray());
            signIn.disableProperty().unbind();
            signIn.setDisable(true);
            username.setDisable(true);
            password.setDisable(true);
            message.setText("Asking Nexus …");
            message.setStyle("");
            executor.execute(() -> {
                String refusal;
                try {
                    NexusLogin.Checked checked = actions.check(login);
                    if (checked.answer() == NexusLogin.Answer.ACCEPTED) {
                        actions.save(login);
                        refusal = null;
                    } else {
                        refusal = checked.detail();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    refusal = "Stopped before Nexus answered.";
                } catch (Exception e) {
                    refusal = "Nexus accepted the login, but the dashboard could not keep it: " + e.getMessage();
                }
                Optional<String> refused = Optional.ofNullable(refusal);
                Platform.runLater(() -> {
                    if (refused.isEmpty()) {
                        dialog.setResult(null);
                        dialog.close();
                        changed.run();
                        return;
                    }
                    message.setText(refused.get());
                    message.setStyle("-fx-text-fill: #c0392b;");
                    username.setDisable(false);
                    password.setDisable(false);
                    signIn.disableProperty().bind(username.textProperty().isEmpty().or(password.textProperty().isEmpty()));
                    password.requestFocus();
                    password.selectAll();
                });
            });
        });
        if (canForget) {
            Button forget = (Button) dialog.getDialogPane().lookupButton(FORGET);
            forget.addEventFilter(ActionEvent.ACTION, event -> {
                event.consume();
                try {
                    actions.forget();
                } catch (Exception e) {
                    message.setText("Could not forget the login: " + e.getMessage());
                    message.setStyle("-fx-text-fill: #c0392b;");
                    return;
                }
                dialog.setResult(null);
                dialog.close();
                changed.run();
            });
        }
        dialog.setResultConverter(button -> null);
        Platform.runLater(() -> (username.getText().isEmpty() ? username : password).requestFocus());
        return dialog;
    }

    /**
     * What the window says above its fields.
     *
     * @param problem what is wrong with the login now, if anything
     * @return the sentence
     */
    static String intro(Optional<NexusLogin.Problem> problem) {
        return problem.map(found -> switch (found) {
            case MISSING -> "Knowledge bases come from IKE's Nexus. Enter the Nexus user name and password you were given.";
            case REFUSED -> "Nexus did not accept the login the dashboard has. Enter your Nexus user name and password again.";
            case LOCKED -> "Nexus has paused your login after too many wrong passwords. Wait a few minutes before you try"
                    + " again.";
        }).orElse("Enter your Nexus user name and password. The dashboard uses them in place of the login it has now.");
    }
}
