package com.regulon.desktop;

import javafx.animation.FadeTransition;
import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.beans.value.ChangeListener;
import javafx.event.Event;
import javafx.event.EventHandler;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.ScrollPane;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.paint.CycleMethod;
import javafx.scene.paint.RadialGradient;
import javafx.scene.paint.Stop;
import javafx.util.Duration;

import static com.regulon.desktop.RegulonDesktop.label;

/** Presentation only; account and authentication behavior remains in the adapter. */
final class LoginPresentation {
    private LoginPresentation() { }

    static Node create(Node form) { return create(form, false); }

    /** With {@code intro}, the opening animation plays over the background before the card is revealed. */
    static Node create(Node form, boolean intro) {
        var identity = new HBox(10, Icons.brand(36), label("REGULON", "signin-brand"));
        identity.setAlignment(Pos.CENTER);
        identity.setPadding(new Insets(26, 0, 0, 0));
        var card = new VBox(identity, form);
        card.setAlignment(Pos.CENTER);
        card.setMaxWidth(540); card.setMaxHeight(Region.USE_PREF_SIZE);
        card.getStyleClass().add("signin-card");
        var holder = new StackPane(card); holder.setPadding(new Insets(26));
        var scroll = new ScrollPane(holder);
        scroll.setFitToWidth(true); scroll.setFitToHeight(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.getStyleClass().add("signin-scroll");
        var pattern = new Canvas(); pattern.setMouseTransparent(true); pattern.setManaged(false);
        var background = new StackPane(pattern, scroll);
        background.getStyleClass().add("signin-background");
        pattern.widthProperty().bind(background.widthProperty());
        pattern.heightProperty().bind(background.heightProperty());
        Runnable draw = () -> drawPattern(pattern);
        pattern.widthProperty().addListener((o,a,b) -> draw.run());
        pattern.heightProperty().addListener((o,a,b) -> draw.run());
        background.getProperties().put(CARD, card);
        if (intro) playIntro(background, pattern, scroll, card);
        return background;
    }

    private static final String CARD = "regulon.signin.card";
    private static final String CARD_MOTION = "regulon.signin.card-motion";
    private static final String KEY_BLOCK = "regulon.signin.key-block";

    /**
     * Hides the card (kept in the layout, inert) and stacks {@code loading} over the sign-in background.
     * {@code view} may be the sign-in root or any node inside it.
     */
    static void showLoading(Node view, LoadingScreen loading) {
        var background = background(view);
        if (background == null) { loading.show(); return; }
        var card = (Region) background.getProperties().get(CARD);
        // Keyboard is blocked with a filter rather than by disabling, so nothing dims while the card fades.
        if (!background.getProperties().containsKey(KEY_BLOCK)) {
            EventHandler<KeyEvent> block = Event::consume;
            background.addEventFilter(KeyEvent.ANY, block);
            background.getProperties().put(KEY_BLOCK, block);
        }
        card.setMouseTransparent(true);
        var overlay = loading.node();
        if (!background.getChildren().contains(overlay)) background.getChildren().add(overlay);
        moveCard(background, card, 0, .97, -8, 220, Interpolator.SPLINE(0.4, 0, 1, 1), null);
        loading.show();
    }

    /** Removes {@code loading}, brings the card back, restores interaction and focuses the password field; then runs {@code after}. */
    @SuppressWarnings("unchecked")
    static void hideLoading(Node view, LoadingScreen loading, Runnable after) {
        var background = background(view);
        if (background == null) { if (after != null) after.run(); return; }
        background.getChildren().remove(loading.node());
        var card = (Region) background.getProperties().get(CARD);
        moveCard(background, card, 1, 1, 0, 300, Interpolator.SPLINE(0.22, 1, 0.36, 1), () -> {
            var block = (EventHandler<KeyEvent>) background.getProperties().remove(KEY_BLOCK);
            if (block != null) background.removeEventFilter(KeyEvent.ANY, block);
            card.setMouseTransparent(false);
            var target = card.lookup("#password");
            if (target != null && !target.isDisabled()) target.requestFocus();
            if (after != null) after.run();
        });
    }

    private static void moveCard(StackPane background, Region card, double opacity, double scale, double y,
                                 double millis, Interpolator ease, Runnable done) {
        if (background.getProperties().get(CARD_MOTION) instanceof Timeline running) running.stop();
        var timeline = new Timeline(new KeyFrame(Duration.millis(millis),
                new KeyValue(card.opacityProperty(), opacity, ease), new KeyValue(card.translateYProperty(), y, ease),
                new KeyValue(card.scaleXProperty(), scale, ease), new KeyValue(card.scaleYProperty(), scale, ease)));
        timeline.setOnFinished(e -> {
            background.getProperties().remove(CARD_MOTION, timeline);
            if (done != null) done.run();
        });
        background.getProperties().put(CARD_MOTION, timeline);
        timeline.play();
    }

    private static StackPane background(Node view) {
        for (Node node = view; node != null; node = node.getParent())
            if (node instanceof StackPane pane && pane.getStyleClass().contains("signin-background")) return pane;
        return null;
    }

    /** Card stays in the layout but hidden and inert; click or key skips; the overlay is removed before the reveal. */
    private static void playIntro(StackPane background, Canvas pattern, ScrollPane scroll, VBox card) {
        pattern.setOpacity(0);
        card.setOpacity(0); card.setTranslateY(20); card.setScaleX(.98); card.setScaleY(.98);
        scroll.setMouseTransparent(true); scroll.setDisable(true);
        var animation = IntroAnimation.create();
        var overlay = animation.node();
        background.getChildren().add(overlay);
        EventHandler<MouseEvent> clicks = e -> { e.consume(); animation.skip(); };
        EventHandler<KeyEvent> keys = e -> { e.consume(); if (e.getEventType() == KeyEvent.KEY_PRESSED) animation.skip(); };
        ChangeListener<Scene> sceneFilter = (o, old, now) -> {
            if (old != null) old.removeEventFilter(KeyEvent.ANY, keys);
            if (now != null) now.addEventFilter(KeyEvent.ANY, keys);
        };
        Runnable finished = () -> {
            background.removeEventFilter(MouseEvent.MOUSE_PRESSED, clicks);
            background.sceneProperty().removeListener(sceneFilter);
            if (background.getScene() != null) background.getScene().removeEventFilter(KeyEvent.ANY, keys);
            background.getChildren().remove(overlay);
            reveal(scroll, card);
        };
        // Deferred so the timelines start once the stage is showing, not during window creation;
        // skip filters are attached here so skip() can never precede play().
        Platform.runLater(() -> {
            background.addEventFilter(MouseEvent.MOUSE_PRESSED, clicks);
            background.sceneProperty().addListener(sceneFilter);
            if (background.getScene() != null) background.getScene().addEventFilter(KeyEvent.ANY, keys);
            var fade = new FadeTransition(Duration.millis(700), pattern);
            fade.setToValue(1); fade.setInterpolator(Interpolator.EASE_OUT); fade.play();
            animation.play(finished);
        });
    }

    private static void reveal(ScrollPane scroll, VBox card) {
        var ease = Interpolator.SPLINE(0.22, 0.61, 0.36, 1);
        scroll.setDisable(false);
        var timeline = new Timeline(new KeyFrame(Duration.millis(450),
                new KeyValue(card.opacityProperty(), 1, ease), new KeyValue(card.translateYProperty(), 0, ease),
                new KeyValue(card.scaleXProperty(), 1, ease), new KeyValue(card.scaleYProperty(), 1, ease)));
        timeline.setOnFinished(e -> {
            scroll.setMouseTransparent(false);
            var target = card.lookup("#username");
            if (target == null || target.isDisabled()) target = card.lookup("#password");
            if (target != null) target.requestFocus();
        });
        timeline.play();
    }

    /** Soft brand-coloured blobs (blue top-left, green bottom-right, blended accent) over a faint dot grid. */
    private static void drawPattern(Canvas canvas) {
        var g = canvas.getGraphicsContext2D();
        double w = canvas.getWidth(), h = canvas.getHeight(), r = Math.max(260, Math.min(w, h) * .45);
        g.clearRect(0, 0, w, h);
        g.setFill(Color.web("#0F172A", 0.04));
        for (double x = 14; x < w; x += 28)
            for (double y = 14; y < h; y += 28) g.fillOval(x - 1, y - 1, 2, 2);
        blob(g, w * .12, h * .14, r * 1.15, Color.web("#1E5EFF", 0.20), Color.web("#1E5EFF", 0));
        blob(g, w * .88, h * .86, r * 1.15, Color.web("#12C48B", 0.22), Color.web("#12C48B", 0));
        blob(g, w * .58, h * .34, r * .7, Color.web("#1E5EFF", 0.12), Color.web("#12C48B", 0));
    }

    private static void blob(javafx.scene.canvas.GraphicsContext g, double x, double y, double radius, Color from, Color to) {
        var mid = from.interpolate(to, .5);
        g.setFill(new RadialGradient(0, 0, x, y, radius, false, CycleMethod.NO_CYCLE,
                new Stop(0, from), new Stop(.45, Color.color(mid.getRed(), mid.getGreen(), mid.getBlue(), from.getOpacity() * .55)), new Stop(1, to)));
        g.fillOval(x - radius, y - radius, radius * 2, radius * 2);
    }
}
