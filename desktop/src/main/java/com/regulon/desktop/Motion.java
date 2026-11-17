package com.regulon.desktop;

import javafx.animation.Animation;
import javafx.animation.FadeTransition;
import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.Timeline;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.image.ImageView;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.StackPane;
import javafx.util.Duration;

import java.util.function.LongFunction;

/**
 * Small, reusable micro-interactions (hover lift, press feedback, number count-up, theme crossfade).
 * Only transform/opacity are animated, so layout never shifts. Disabled together with the other
 * motion when {@code -Dregulon.skipIntro=true} / {@code REGULON_SKIP_INTRO=1}.
 */
final class Motion {
    static final Interpolator EASE_OUT = Interpolator.SPLINE(0.22, 1, 0.36, 1);
    /** Ease-out-back: overshoots ~5% and settles (JavaFX splines cannot leave [0,1], so it is computed). */
    static final Interpolator SPRING = new Interpolator() {
        @Override protected double curve(double t) {
            double c1 = 1.70158, c3 = c1 + 1, u = t - 1;
            return 1 + c3 * u * u * u + c1 * u * u;
        }
    };
    private static final String ANIM = "regulon.motion.anim";

    private Motion() { }

    static boolean reduced() {
        String env = System.getenv().getOrDefault("REGULON_SKIP_INTRO", "").strip();
        return Boolean.getBoolean("regulon.skipIntro") || env.equals("1") || env.equalsIgnoreCase("true");
    }

    /** Card lifts a few pixels and grows slightly while hovered. */
    static <T extends Node> T hoverLift(T node) {
        if (reduced()) return node;
        node.addEventHandler(MouseEvent.MOUSE_ENTERED, e -> to(node, -3, 1.012, 220));
        node.addEventHandler(MouseEvent.MOUSE_EXITED, e -> to(node, 0, 1, 260));
        return node;
    }

    /** Buttons dip to 97% while pressed and spring back on release. */
    static <T extends Node> T pressable(T node) {
        if (reduced()) return node;
        node.addEventHandler(MouseEvent.MOUSE_PRESSED, e -> scale(node, .965, 90, Interpolator.EASE_OUT));
        node.addEventHandler(MouseEvent.MOUSE_RELEASED, e -> scale(node, 1, 320, SPRING));
        node.addEventHandler(MouseEvent.MOUSE_EXITED, e -> { if (node.getScaleX() != 1) scale(node, 1, 220, EASE_OUT); });
        return node;
    }

    /** Animates the label text from 0 to {@code value} (ease-out, ~0.9 s). */
    static void countUp(Label label, long value, LongFunction<String> format) {
        label.setText(format.apply(value));
        if (reduced() || value <= 0) return;
        label.setText(format.apply(0));
        var progress = new SimpleDoubleProperty(0);
        progress.addListener((o, a, b) -> label.setText(format.apply(Math.round(value * b.doubleValue()))));
        var timeline = new Timeline(new KeyFrame(Duration.millis(Math.min(1100, 520 + value * 4)), new KeyValue(progress, 1, EASE_OUT)));
        timeline.setDelay(Duration.millis(180));
        timeline.setOnFinished(e -> label.setText(format.apply(value)));
        timeline.play();
    }

    /**
     * Moves a card's drop shadow onto a cached background layer. A node's effect is recomputed whenever anything
     * inside it changes, so cards with animated content (count-ups, charts) re-blurred their shadow every frame.
     * The layer copies the card's style classes (same fill, border, radius, theme) and is never changed, so its
     * cached bitmap is reused; the card itself drops its effect via the {@code flat} class.
     */
    static <T extends javafx.scene.layout.Pane> T elevate(T card) {
        var layer = new javafx.scene.layout.Region();
        layer.getStyleClass().addAll(card.getStyleClass()); layer.getStyleClass().add("shadow-layer");
        layer.setManaged(false); layer.setMouseTransparent(true); layer.setFocusTraversable(false);
        layer.setCache(true); layer.setCacheHint(javafx.scene.CacheHint.QUALITY);
        card.getStyleClass().add("flat");
        card.getChildren().addFirst(layer);
        card.layoutBoundsProperty().addListener((o, a, b) -> layer.resizeRelocate(0, 0, b.getWidth(), b.getHeight()));
        return card;
    }

    /** Freezes the current look of {@code host} as an image, runs {@code change}, then fades the image away. */
    static void crossfade(StackPane host, Runnable change) {
        if (reduced() || host.getScene() == null || host.getWidth() <= 0) { change.run(); return; }
        var shot = new ImageView(host.snapshot(null, null));
        shot.setManaged(false); shot.setMouseTransparent(true);
        host.getChildren().add(shot);
        change.run();
        var fade = new FadeTransition(Duration.millis(380), shot);
        fade.setToValue(0); fade.setInterpolator(Interpolator.EASE_BOTH);
        fade.setOnFinished(e -> host.getChildren().remove(shot));
        fade.play();
    }

    private static void to(Node node, double y, double scale, double ms) {
        play(node, new Timeline(new KeyFrame(Duration.millis(ms),
                new KeyValue(node.translateYProperty(), y, EASE_OUT),
                new KeyValue(node.scaleXProperty(), scale, EASE_OUT),
                new KeyValue(node.scaleYProperty(), scale, EASE_OUT))));
    }

    private static void scale(Node node, double scale, double ms, Interpolator ease) {
        play(node, new Timeline(new KeyFrame(Duration.millis(ms),
                new KeyValue(node.scaleXProperty(), scale, ease), new KeyValue(node.scaleYProperty(), scale, ease))));
    }

    private static void play(Node node, Animation animation) {
        if (node.getProperties().get(ANIM) instanceof Animation running) running.stop();
        node.getProperties().put(ANIM, animation);
        animation.play();
    }
}
