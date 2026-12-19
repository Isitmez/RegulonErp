package com.regulon.desktop;

import com.regulon.Workspace;
import com.regulon.security.domain.Session;
import com.regulon.sewing.domain.LineAndon;
import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.util.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import static com.regulon.desktop.RegulonDesktop.label;

/**
 * Line TV screen (andon): a full-screen, read-only window for a TV beside a sewing line. It shows one line, or rotates
 * through all active lines every 15 s, and reloads its data every 30 s. Esc or × closes it.
 *
 * <p>The page is laid out once for 1920 × 1080 and scaled to the screen, so it reads the same on any TV. The first load
 * runs through {@link RegulonDesktop#run} (errors appear in the main window); the periodic reloads use this window's
 * own background thread, because the main window's runner locks the workspace and drops results once the user moves
 * to another screen there.</p>
 */
final class AndonWindow {
    private static final double WIDTH = 1920, HEIGHT = 1080, PLOT = 280, BAR_ROOM = PLOT - 48;
    private static final Duration ROTATE = Duration.seconds(15), RELOAD = Duration.seconds(30);
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm"), STAMP = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final Stage stage = new Stage();
    private final Workspace backend;
    private final Session session;
    private final Long lineId;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(work -> {
        var thread = new Thread(work, "andon-reload"); thread.setDaemon(true); return thread;
    });
    private final List<Timeline> timers = new ArrayList<>();
    private final Label clock = label("", "andon-clock"), updated = label("", "andon-updated");
    private final VBox body = new VBox(28);
    private List<LineAndon> lines = List.of();
    private int shown;
    private boolean closed;

    /** Loads today's data for one line ({@code lineId}) or all active lines ({@code null}) and opens the screen. */
    static void open(RegulonDesktop app, Long lineId) {
        var backend = app.backend(); var session = app.session();
        app.run(() -> load(backend, session, lineId), first -> new AndonWindow(app.window(), backend, session, lineId).show(first));
    }

    private static List<LineAndon> load(Workspace backend, Session session, Long lineId) {
        var today = LocalDate.now();
        return lineId == null ? backend.andon().lines(session, today) : List.of(backend.andon().line(session, lineId, today));
    }

    private AndonWindow(Stage owner, Workspace backend, Session session, Long lineId) {
        this.backend = backend; this.session = session; this.lineId = lineId;
        var space = new Region(); HBox.setHgrow(space, Priority.ALWAYS);
        var time = new VBox(0, clock, updated); time.setAlignment(Pos.CENTER_RIGHT);
        var top = new HBox(32, label("REGULON · SEWING", "andon-brand"), space, time); top.setAlignment(Pos.CENTER_LEFT);
        top.setPadding(new javafx.geometry.Insets(0, 72, 0, 0)); // room for the close button in the corner
        VBox.setVgrow(body, Priority.ALWAYS);
        var page = new VBox(32, top, body); page.getStyleClass().add("andon-page");
        page.setPrefSize(WIDTH, HEIGHT); page.setMinSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE); page.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        // The close button sits in the real top-right corner of the screen, outside the scaled 1920×1080 page, and its
        // cross is drawn as two lines so it is centred exactly (a "×" glyph sits on the font baseline).
        var cross = new javafx.scene.shape.SVGPath(); cross.setContent("M0 0 L16 16 M16 0 L0 16"); cross.getStyleClass().add("andon-close-cross");
        var close = new Button(); close.setGraphic(cross); close.getStyleClass().setAll("andon-close"); close.setFocusTraversable(false);
        close.setOnAction(e -> stage.close()); close.setTooltip(new javafx.scene.control.Tooltip("Close (Esc)"));
        StackPane.setAlignment(close, Pos.TOP_RIGHT); StackPane.setMargin(close, new javafx.geometry.Insets(20, 20, 0, 0));
        var root = new StackPane(page, close); root.getStyleClass().add("andon-root");
        var scene = new Scene(root, WIDTH / 2, HEIGHT / 2);
        scene.getStylesheets().add(AndonWindow.class.getResource("regulon.css").toExternalForm());
        var scale = Bindings.min(scene.widthProperty().divide(WIDTH), scene.heightProperty().divide(HEIGHT));
        page.scaleXProperty().bind(scale); page.scaleYProperty().bind(scale);
        scene.addEventFilter(KeyEvent.KEY_PRESSED, e -> { if (e.getCode() == KeyCode.ESCAPE) { e.consume(); stage.close(); } });
        stage.initOwner(owner); stage.setTitle("Line TV screen"); stage.getIcons().setAll(owner.getIcons());
        stage.setScene(scene);
        stage.setFullScreenExitHint(""); stage.setFullScreenExitKeyCombination(KeyCombination.NO_MATCH); // Esc is handled above
        stage.setOnHidden(e -> stop());
        placeOnScreenOf(owner);
    }

    private void show(List<LineAndon> first) {
        apply(first); tick();
        timers.add(every(Duration.seconds(1), this::tick));
        timers.add(every(ROTATE, () -> { if (lines.size() > 1) { shown = (shown + 1) % lines.size(); render(); } }));
        timers.add(every(RELOAD, this::reload));
        stage.setFullScreen(true);
        stage.show();
    }

    /** Opens on the monitor that shows the main window (to put it on a TV, move the main window there first). */
    private void placeOnScreenOf(Stage owner) {
        var mine = Screen.getScreensForRectangle(owner.getX() + owner.getWidth() / 2, owner.getY() + owner.getHeight() / 2, 1, 1); // the window's centre
        var target = mine.isEmpty() ? Screen.getPrimary() : mine.getFirst();
        var bounds = target.getVisualBounds();
        stage.setX(bounds.getMinX()); stage.setY(bounds.getMinY()); stage.setWidth(bounds.getWidth()); stage.setHeight(bounds.getHeight());
    }

    private static Timeline every(Duration period, Runnable action) {
        var timeline = new Timeline(new KeyFrame(period, e -> action.run()));
        timeline.setCycleCount(Animation.INDEFINITE); timeline.play();
        return timeline;
    }

    private void stop() {
        closed = true;
        timers.forEach(Timeline::stop); timers.clear();
        worker.shutdownNow();
    }

    private void tick() { clock.setText(LocalTime.now().format(CLOCK)); }

    private void reload() {
        if (closed) return;
        worker.submit(() -> {
            try {
                var fresh = load(backend, session, lineId);
                Platform.runLater(() -> { if (!closed) apply(fresh); });
            } catch (Exception failure) {
                Platform.runLater(() -> { if (!closed) failed(failure); });
            }
        });
    }

    private void apply(List<LineAndon> fresh) {
        lines = List.copyOf(fresh);
        if (shown >= lines.size()) shown = 0;
        updated.setText("updated " + LocalTime.now().format(STAMP));
        updated.getStyleClass().remove("andon-stale");
        render();
    }

    /** Keeps the last data on screen and says the update failed; the next reload tries again. */
    private void failed(Exception failure) {
        updated.setText("not updated · " + Display.error(failure));
        if (!updated.getStyleClass().contains("andon-stale")) updated.getStyleClass().add("andon-stale");
    }

    private void render() {
        if (lines.isEmpty()) {
            var empty = new StackPane(label("No active lines", "andon-empty")); VBox.setVgrow(empty, Priority.ALWAYS);
            body.getChildren().setAll(empty);
            return;
        }
        var andon = lines.get(shown);
        body.getChildren().setAll(heading(andon), tiles(andon), chart(andon));
    }

    // ------------------------------------------------------------------ parts

    /** Line code and name, the rotation position, and the style / order on the line. */
    private Node heading(LineAndon andon) {
        var name = new HBox(24, label(andon.line().code(), "andon-line"), label(andon.line().name(), "andon-line-name")); name.setAlignment(Pos.BASELINE_LEFT);
        var space = new Region(); HBox.setHgrow(space, Priority.ALWAYS);
        var row = new HBox(16, name, space); row.setAlignment(Pos.CENTER_LEFT);
        if (lines.size() > 1) row.getChildren().add(label((shown + 1) + " / " + lines.size(), "andon-rotation"));
        var work = andon.current();
        var text = work == null ? "No work on the line"
                : work.productCode() + " " + work.productName() + "  ·  " + work.size() + " " + work.colour() + "  ·  " + work.orderNumber() + "  ·  " + work.customer();
        var current = label(text, "andon-work"); current.setMaxWidth(WIDTH - 120);
        return new VBox(4, row, current);
    }

    /** Output against target (largest), efficiency coloured by the pace, rejects and WIP. */
    private Node tiles(LineAndon andon) {
        var day = andon.today();
        var output = new HBox(18, label(Display.number(day.output()), "andon-output")); output.setAlignment(Pos.BASELINE_LEFT);
        if (day.targetPieces() != null) output.getChildren().add(label("/ " + Display.number(day.targetPieces()), "andon-target"));
        var efficiency = label(Display.margin(day.efficiencyBp()), "andon-value");
        var pace = andon.pace().name().toLowerCase(Locale.ROOT);
        efficiency.getStyleClass().add("andon-" + pace);
        var row = new HBox(24,
                tile("Output today", output, day.targetPieces() == null ? "no target" : "pieces / target"),
                tile("Efficiency", efficiency, paceText(andon)),
                tile("Rejected", label(Display.number(day.rejected()), "andon-value"), "pieces"),
                tile("WIP", label(Display.number(day.wip()), "andon-value"), "pieces on the line"));
        row.getChildren().get(1).getStyleClass().add("andon-tile-" + pace);
        HBox.setHgrow(row.getChildren().getFirst(), Priority.ALWAYS);
        return row;
    }

    private static String paceText(LineAndon andon) {
        if (andon.paceBp() != null) return Math.round(andon.paceBp() / 100.0) + "% of target pace";
        return andon.today().targetPieces() == null ? "no target" : "no output yet";
    }

    private static Node tile(String title, Node value, String caption) {
        var tile = new VBox(2, label(title.toUpperCase(Locale.ROOT), "andon-caption"), value, label(caption, "andon-note"));
        tile.getStyleClass().add("andon-tile"); tile.setMinWidth(330);
        return tile;
    }

    /**
     * Today's output per hour from the first hour with output through the line's working hours, against the hourly
     * target pace (dashed line). Finished hours are coloured by their share of the pace; the current hour is blue.
     */
    private Node chart(LineAndon andon) {
        Double perHour = andon.hourlyTarget();
        var legend = new HBox(14, label("OUTPUT PER HOUR", "andon-caption")); legend.setAlignment(Pos.CENTER_LEFT);
        if (perHour != null) {
            var swatch = new Region(); swatch.getStyleClass().add("andon-target-line"); swatch.setPrefWidth(48); swatch.setMaxHeight(Region.USE_PREF_SIZE);
            var space = new Region(); HBox.setHgrow(space, Priority.ALWAYS);
            legend.getChildren().addAll(space, swatch, label("target " + Math.round(perHour) + " / hour", "andon-note"));
        }
        var box = new VBox(10, legend); box.getStyleClass().add("andon-tile"); VBox.setVgrow(box, Priority.ALWAYS);
        if (andon.hours().isEmpty()) {
            var empty = new StackPane(label("No output yet today", "andon-note")); empty.setPrefHeight(PLOT);
            box.getChildren().add(empty);
            return box;
        }
        var byHour = new HashMap<Integer, Long>();
        for (var hour : andon.hours()) byHour.put(hour.hour(), hour.completed());
        int first = andon.hours().getFirst().hour();
        int last = Math.min(23, Math.max(first + (int) Math.ceil(andon.workingHours()) - 1, andon.hours().getLast().hour()));
        boolean today = andon.day().equals(LocalDate.now());
        int now = LocalTime.now().getHour();
        double top = Math.max(1, Math.max(perHour == null ? 0 : perHour, Collections.max(byHour.values())) * 1.1);

        var bars = new HBox(14); bars.setAlignment(Pos.BOTTOM_CENTER);
        var hours = new HBox(14);
        for (int h = first; h <= last; h++) {
            long pieces = byHour.getOrDefault(h, 0L);
            boolean future = today && h > now;
            var bar = new Region(); bar.getStyleClass().addAll("andon-bar", future ? "andon-bar-future" : today && h == now ? "andon-bar-now" : barStyle(pieces, perHour));
            bar.setPrefHeight(future ? 4 : Math.max(4, pieces / top * BAR_ROOM)); bar.setMinHeight(Region.USE_PREF_SIZE); bar.setMaxWidth(120);
            var column = new VBox(6, label(future ? "" : Display.number(pieces), "andon-bar-value"), bar); column.setAlignment(Pos.BOTTOM_CENTER);
            var hour = label(String.format("%02d", h), "andon-hour"); hour.setAlignment(Pos.CENTER);
            for (var cell : List.<Region>of(column, hour)) { cell.setPrefWidth(10); cell.setMaxWidth(Double.MAX_VALUE); HBox.setHgrow(cell, Priority.ALWAYS); }
            bars.getChildren().add(column); hours.getChildren().add(hour);
        }
        var plot = new StackPane(bars); plot.setPrefHeight(PLOT); plot.setMinHeight(PLOT); plot.setMaxHeight(PLOT);
        if (perHour != null) {
            var target = new Region(); target.getStyleClass().add("andon-target-line"); target.setMouseTransparent(true);
            target.setMaxHeight(Region.USE_PREF_SIZE); StackPane.setAlignment(target, Pos.BOTTOM_LEFT);
            target.setTranslateY(-perHour / top * BAR_ROOM);
            plot.getChildren().add(target);
        }
        box.getChildren().addAll(plot, hours);
        return box;
    }

    private static String barStyle(long pieces, Double perHour) {
        if (perHour == null || perHour <= 0) return "andon-bar-none";
        return "andon-bar-" + LineAndon.Pace.of((int) Math.round(pieces * 10_000.0 / perHour)).name().toLowerCase(Locale.ROOT);
    }
}
