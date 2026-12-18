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

import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.net.URI;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * The Komet Web tab: serves Komet Web from this machine and opens it in the browser, calling the tinkar-service the
 * IKE Service tab started. The build is the newest on Nexus, downloaded on request or by Start
 * ({@link KometWebDownload});
 * {@link KometWebServer} serves it. It does no IO of its own; {@link DashboardApp} downloads, serves and stops.
 */
public final class KometWebPane extends BorderPane {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());
    private static final String MUTED = "-fx-text-fill: #6b6b6b;";
    private static final String GOOD = "-fx-text-fill: #2e7d32;";
    private static final String ATTENTION = "-fx-text-fill: #b35900;";

    private final VBox box = new VBox(10);
    private final VBox actions = new VBox(6);
    private final VBox runBox = new VBox(6);
    private final VBox refusals = new VBox(4);
    private final Button download = new Button("Download");
    private final Button showService = new Button("Open Service Tab");
    private final Button start = new Button("Start");
    private final TextField port = new TextField(String.valueOf(KometWebServer.DEFAULT_PORT));
    private final SelectableText serviceText = SelectableText.of("");
    private final HBox serviceRow = new HBox(8);
    private final Timeline ticker = new Timeline(new KeyFrame(javafx.util.Duration.seconds(1), event -> showService()));

    private Optional<KometWebDownload.Offer> offer = Optional.empty();
    private Optional<String> offerProblem = Optional.empty();
    private boolean offerPlaced;
    private Optional<KometWebDownload.Installed> installed = Optional.empty();
    private boolean downloading;
    private Optional<ServiceRun> service = Optional.empty();
    private Optional<KometWebServer> serving = Optional.empty();

    private Consumer<KometWebDownload.Offer> onDownload = offer -> { };
    private IntConsumer onStart = chosenPort -> { };
    private Runnable onStop = () -> { };
    private Runnable onShowService = () -> { };
    private Consumer<URI> onOpenLink = uri -> { };

    /**
     * The tab, empty until the app says what there is.
     */
    public KometWebPane() {
        ScrollPane scroll = new ScrollPane(box);
        scroll.setFitToWidth(true);
        scroll.setStyle("-fx-background-color: transparent; -fx-background-insets: 0;");
        box.setPadding(new Insets(16, 24, 12, 24));
        setCenter(scroll);
        actions.setPadding(new Insets(10, 24, 12, 24));
        actions.setStyle("-fx-border-color: #d9d9d9; -fx-border-width: 1 0 0 0;");
        setBottom(actions);

        download.setOnAction(event -> offer.ifPresent(onDownload));
        download.setMinWidth(Region.USE_PREF_SIZE);
        showService.setMinWidth(Region.USE_PREF_SIZE);
        showService.setOnAction(event -> onShowService.run());
        serviceText.setMaxHeight(Region.USE_PREF_SIZE);
        serviceRow.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(serviceText, Priority.ALWAYS);
        port.setPrefColumnCount(6);
        port.textProperty().addListener((observable, was, now) -> updateStart());
        start.setDefaultButton(true);
        start.setStyle("-fx-font-size: 14px; -fx-padding: 6 28 6 28;");
        start.setOnAction(event -> port().ifPresent(chosen -> {
            refusals.getChildren().clear();
            onStart.accept(chosen);
        }));
        ticker.setCycleCount(Animation.INDEFINITE);
        build();
    }

    // ----- what the app sets -----

    /**
     * The newest build on Nexus.
     *
     * @param offer   the build, or empty when there is none or Nexus could not be asked
     * @param placed  whether it is already downloaded
     * @param problem why Nexus could not be asked, or why there is none
     */
    public void setNexus(Optional<KometWebDownload.Offer> offer, boolean placed, Optional<String> problem) {
        this.offer = offer;
        this.offerPlaced = placed;
        this.offerProblem = problem;
        build();
    }

    /**
     * The build downloaded, which Start serves.
     *
     * @param installed the build, or empty when none is downloaded
     */
    public void setInstalled(Optional<KometWebDownload.Installed> installed) {
        this.installed = installed;
        build();
    }

    /**
     * Whether a download is under way.
     *
     * @param downloading {@code true} while one is
     */
    public void setDownloading(boolean downloading) {
        this.downloading = downloading;
        build();
    }

    /**
     * The tinkar-service the IKE Service tab started, which Komet Web calls.
     *
     * @param service the run, or empty when none was started
     */
    public void setService(Optional<ServiceRun> service) {
        this.service = service;
        showService();
    }

    /**
     * What is serving Komet Web now.
     *
     * @param serving the server, or empty when it is not served
     */
    public void setServing(Optional<KometWebServer> serving) {
        this.serving = serving;
        serving.ifPresent(server -> port.setText(String.valueOf(server.port())));
        build();
    }

    /**
     * The port Komet Web is served on, the one chosen last.
     *
     * @param chosen the port
     */
    public void setPort(int chosen) {
        port.setText(String.valueOf(chosen));
    }

    /**
     * Why Komet Web could not be started or downloaded.
     *
     * @param reasons the reasons, each shown on its own line
     */
    public void setRefusals(List<String> reasons) {
        refusals.getChildren().setAll(reasons.stream().map(reason -> (Node) styled(reason, ATTENTION)).toList());
    }

    /**
     * What Download does.
     *
     * @param action the action, given the build on Nexus
     */
    public void setOnDownload(Consumer<KometWebDownload.Offer> action) {
        onDownload = action;
    }

    /**
     * What Start (or Download and Start) does.
     *
     * @param action the action, given the port to serve on
     */
    public void setOnStart(IntConsumer action) {
        onStart = action;
    }

    /**
     * What Stop does.
     *
     * @param action the action
     */
    public void setOnStop(Runnable action) {
        onStop = action;
    }

    /**
     * What Open Service Tab does.
     *
     * @param action the action
     */
    public void setOnShowService(Runnable action) {
        onShowService = action;
    }

    /**
     * What a link to Komet Web does.
     *
     * @param action the action, given the link
     */
    public void setOnOpenLink(Consumer<URI> action) {
        onOpenLink = action;
    }

    // ----- layout -----

    private void build() {
        box.getChildren().clear();
        SelectableText title = SelectableText.of("Komet Web");
        title.setStyle("-fx-font-size: 20px; -fx-font-weight: bold;");
        box.getChildren().add(title);
        box.getChildren().add(muted("Runs Komet Web in your browser, calling the tinkar-service the IKE Service tab"
                + " started. The newest build on Nexus is downloaded and served from this machine."));
        box.getChildren().add(runBox);

        box.getChildren().add(heading("Run"));
        GridPane run = grid();
        run.addRow(0, label("Nexus"), nexusRow());
        run.addRow(1, label("Build"), installed.isPresent()
                ? muted(installed.get().fileVersion() + "  ·  " + installed.get().folder())
                : muted("None downloaded yet. Download and Start downloads the newest first."));
        run.addRow(2, label("Service"), serviceRow);
        box.getChildren().add(run);

        Region gap = new Region();
        gap.setMinWidth(12);
        HBox startRow = new HBox(8, start, gap, label("Port"), port);
        startRow.setAlignment(Pos.CENTER_LEFT);
        actions.getChildren().setAll(startRow, refusals);
        showServing();
        showService();
    }

    /** The newest build on Nexus: whether it is downloaded, with Download when it is not. */
    private Node nexusRow() {
        if (offerProblem.isPresent()) {
            return styled("Could not ask Nexus for Komet Web: " + offerProblem.get(), ATTENTION);
        }
        if (offer.isEmpty()) {
            return muted("Asking Nexus for the newest build …");
        }
        KometWebDownload.Offer newest = offer.get();
        String facts = "Komet Web " + newest.version() + ", deployed " + WHEN.format(newest.deployed())
                + (newest.sizeBytes() > 0 ? "  ·  " + DashboardCommand.size(newest.sizeBytes()) : "");
        if (offerPlaced) {
            return styled(facts + "  ·  downloaded, the newest", GOOD);
        }
        download.setDisable(downloading);
        download.setText(downloading ? "Downloading …" : "Download");
        SelectableText text = styled(facts + (installed.isEmpty() ? "" : "  ·  newer than the one downloaded"),
                installed.isEmpty() ? MUTED : ATTENTION);
        text.setMaxHeight(Region.USE_PREF_SIZE);
        HBox row = new HBox(8, text, download);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    /** The service Komet Web calls: running, starting, or not, with the way to the IKE Service tab when it is not. */
    private void showService() {
        Optional<ServiceRun.State> state = service.map(ServiceRun::state);
        if (state.isPresent() && state.get() == ServiceRun.State.READY) {
            serviceText.setText("tinkar-service at " + serviceUrl().orElse("") + ", on "
                    + service.get().launch().store().displayName());
            serviceText.setStyle(GOOD);
            serviceRow.getChildren().setAll(serviceText);
        } else if (state.isPresent() && state.get() == ServiceRun.State.STARTING) {
            serviceText.setText("tinkar-service is starting on " + service.get().launch().store().displayName()
                    + ". Komet Web can be started now; it answers once the service is ready.");
            serviceText.setStyle(ATTENTION);
            serviceRow.getChildren().setAll(serviceText);
        } else {
            serviceText.setText(state.isPresent() && state.get() == ServiceRun.State.STOPPING
                    ? "tinkar-service is stopping. Start it again on the IKE Service tab."
                    : "tinkar-service is not running. Start it on the IKE Service tab first: Komet Web calls it.");
            serviceText.setStyle(ATTENTION);
            serviceRow.getChildren().setAll(serviceText, showService);
        }
        boolean watching = state.isPresent() && state.get() != ServiceRun.State.ENDED;
        if (watching && ticker.getStatus() != Animation.Status.RUNNING) {
            ticker.play();
        } else if (!watching) {
            ticker.stop();
        }
        updateStart();
    }

    /** Komet Web being served, with the way to open it and to stop serving it. */
    private void showServing() {
        runBox.getChildren().clear();
        if (serving.isEmpty()) {
            return;
        }
        KometWebServer server = serving.get();
        VBox banner = new VBox(6);
        banner.setPadding(new Insets(10, 12, 10, 12));
        banner.setStyle("-fx-background-color: #e8f5e9;");
        banner.getChildren().add(styled("Serving Komet Web since " + TIME.format(server.started()), GOOD));
        Hyperlink link = new Hyperlink(server.url().toString());
        link.setOnAction(event -> onOpenLink.accept(server.url()));
        Button open = new Button("Open in Browser");
        open.setOnAction(event -> onOpenLink.accept(server.url()));
        Button stop = new Button("Stop");
        stop.setOnAction(event -> onStop.run());
        banner.getChildren().add(row(link));
        banner.getChildren().add(row(open, stop));
        runBox.getChildren().add(banner);
    }

    /** Where the service runs, as Komet Web calls it. */
    private Optional<String> serviceUrl() {
        return service.map(run -> "http://localhost:" + run.launch().restPort());
    }

    /** Whether Start downloads the newest build first, none being downloaded. */
    private boolean downloadsFirst() {
        return installed.isEmpty() && offer.isPresent();
    }

    private void updateStart() {
        boolean serviceUp = service.map(ServiceRun::state)
                .filter(state -> state == ServiceRun.State.STARTING || state == ServiceRun.State.READY).isPresent();
        boolean served = serving.isPresent();
        start.setDisable(served || downloading || (installed.isEmpty() && !downloadsFirst()) || !serviceUp || port().isEmpty());
        start.setText(served ? "Running" : downloading ? "Downloading …" : downloadsFirst() ? "Download and Start" : "Start");
    }

    private Optional<Integer> port() {
        try {
            int chosen = Integer.parseInt(port.getText().strip());
            return chosen > 0 && chosen < 65536 ? Optional.of(chosen) : Optional.empty();
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    /** A two-column grid: labels, then values that take the width. */
    private static GridPane grid() {
        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(6);
        ColumnConstraints labels = new ColumnConstraints();
        labels.setMinWidth(Region.USE_PREF_SIZE);
        ColumnConstraints values = new ColumnConstraints();
        values.setHgrow(Priority.ALWAYS);
        grid.getColumnConstraints().setAll(labels, values);
        return grid;
    }

    private static HBox row(Node... nodes) {
        HBox row = new HBox(10, nodes);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    private static Label label(String text) {
        Label label = new Label(text);
        label.setMinWidth(Region.USE_PREF_SIZE);
        return label;
    }

    private static SelectableText heading(String text) {
        SelectableText heading = SelectableText.of(text);
        heading.setStyle("-fx-font-weight: bold; -fx-padding: 8 0 0 0;");
        return heading;
    }

    private static SelectableText muted(String text) {
        return styled(text, MUTED);
    }

    private static SelectableText styled(String text, String style) {
        SelectableText area = SelectableText.of(text);
        area.setStyle(style);
        return area;
    }
}
