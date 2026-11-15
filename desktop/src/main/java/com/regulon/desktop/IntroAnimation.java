package com.regulon.desktop;

import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.ParallelTransition;
import javafx.animation.Timeline;
import javafx.beans.value.WritableValue;
import javafx.geometry.Pos;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.layout.Background;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.paint.CycleMethod;
import javafx.scene.paint.LinearGradient;
import javafx.scene.paint.Stop;
import javafx.scene.shape.Arc;
import javafx.scene.shape.ArcType;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Line;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.text.Font;
import javafx.scene.text.Text;
import javafx.scene.transform.Scale;
import javafx.util.Duration;

import java.util.ArrayList;
import java.util.List;

/**
 * Opening intro played once per app launch over the sign-in background.
 * CONTRACT (used by LoginPresentation) — keep these signatures:
 *   static IntroAnimation create()       builds the overlay (transparent background)
 *   Node node()                          the overlay node to stack above the sign-in background
 *   void play(Runnable onFinished)       plays the sequence; onFinished runs exactly once, after the overlay has faded out
 *   void skip()                          ends early (click / key); still calls onFinished exactly once
 *
 * Sequence (~2.05 s): ring draws clockwise from the top while the mark settles from -20deg,
 * spokes grow out of the centre, the dots pop in one after another, then the wordmark and
 * subtitle fade up; after a short hold the whole overlay fades out with a slight zoom.
 */
final class IntroAnimation {

    private static final Color BLUE = Color.web("#1E5EFF");
    private static final Color GREEN = Color.web("#12C48B");
    private static final Color MUTED = Color.web("#64748B");

    /** Website hero easing: cubic-bezier(.22,.61,.36,1). */
    private static final Interpolator EASE = Interpolator.SPLINE(0.22, 0.61, 0.36, 1);
    /** Gentle ease-in-out used for the settle phase of the pops and the exit. */
    private static final Interpolator SETTLE = Interpolator.SPLINE(0.45, 0, 0.55, 1);
    private static final Interpolator EXIT = Interpolator.SPLINE(0.4, 0, 0.7, 1);

    private static final String WORDMARK = "REGULON";
    private static final double WORDMARK_TRACKING = 2.5;
    private static final double MARK_SIZE = 112;
    private static final double UNITS = 24;

    // Timing (ms)
    private static final double RING_END = 650;
    private static final double ROTATE_END = 760;
    private static final double CENTRE_DOT_AT = 280;
    private static final double SPOKES_AT = 300;
    private static final double SPOKES_END = 720;
    private static final double DOTS_AT = 600;
    private static final double DOT_STAGGER = 80;
    private static final double POP_MS = 320;
    private static final double WORD_AT = 820;
    private static final double TEXT_MS = 620;
    private static final double SUB_DELAY = 80;
    private static final double FADE_AT = 1750;
    private static final double FADE_END = 2050;
    private static final double SKIP_FADE_MS = 150;

    private final StackPane root = new StackPane();
    private final VBox content = new VBox();
    private final Pane mark = new Pane();
    private final Arc ring = new Arc();
    private final Line[] spokes = new Line[3];
    private final Circle[] outerDots = new Circle[3];
    private final Circle centreDot = new Circle(12, 12, 2.2);
    private final Group wordmark = new Group();
    private final Text subtitle = new Text("Integrated ERP for Textile and Apparel");

    private final Timeline sequence = new Timeline();
    private ParallelTransition skipFade;

    private Runnable onFinished;
    private boolean started;
    private boolean skipRequested;
    private boolean finished;

    private IntroAnimation() {
        buildMark();
        buildText();

        content.setAlignment(Pos.CENTER);
        content.setFillWidth(false);
        content.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        content.getChildren().addAll(mark, spaced(wordmark, 18), spaced(subtitle, 8));
        content.setMouseTransparent(true);

        root.setBackground(Background.EMPTY);
        root.setPickOnBounds(true);
        root.setMaxSize(Double.MAX_VALUE, Double.MAX_VALUE);
        root.setAlignment(Pos.CENTER);
        root.getChildren().add(content);

        buildSequence();
        applyInitialState();
    }

    static IntroAnimation create() {
        return new IntroAnimation();
    }

    Node node() {
        return root;
    }

    void play(Runnable onFinished) {
        if (started || finished) return;
        started = true;
        this.onFinished = onFinished;
        if (skipRequested) {
            fastFade();
            return;
        }
        sequence.setOnFinished(e -> finish());
        sequence.playFromStart();
    }

    void skip() {
        if (finished || skipRequested) return;
        skipRequested = true;
        if (started) fastFade();
        // not started yet: play() will take the fast path
    }

    // ------------------------------------------------------------------ building

    private void buildMark() {
        LinearGradient brand = new LinearGradient(0, 0, UNITS, UNITS, false, CycleMethod.NO_CYCLE,
                new Stop(0, BLUE), new Stop(1, GREEN));

        ring.setCenterX(12);
        ring.setCenterY(12);
        ring.setRadiusX(9);
        ring.setRadiusY(9);
        ring.setStartAngle(90);       // top
        ring.setLength(0);            // grows to -360 (negative = clockwise on screen)
        ring.setType(ArcType.OPEN);
        ring.setFill(null);
        ring.setStroke(brand);
        ring.setStrokeWidth(1.8);
        ring.setStrokeLineCap(StrokeLineCap.BUTT);
        ring.setOpacity(0.45);

        double[][] ends = {{12, 3}, {19.8, 16.5}, {4.2, 16.5}}; // top, then clockwise
        Group shapes = new Group(ring);
        for (int i = 0; i < 3; i++) {
            Line l = new Line(12, 12, 12, 12);
            l.setStroke(brand);
            l.setStrokeWidth(1.8);
            l.setStrokeLineCap(StrokeLineCap.ROUND);
            spokes[i] = l;
            shapes.getChildren().add(l);
        }
        for (int i = 0; i < 3; i++) {
            Circle c = new Circle(ends[i][0], ends[i][1], 2.6, brand);
            outerDots[i] = c;
            shapes.getChildren().add(c);
        }
        centreDot.setFill(brand);
        shapes.getChildren().add(centreDot);
        shapes.getTransforms().add(new Scale(MARK_SIZE / UNITS, MARK_SIZE / UNITS, 0, 0));

        // Fixed-size box: rotation / pops never change the layout of the composition.
        mark.getChildren().add(shapes);
        mark.setMinSize(MARK_SIZE, MARK_SIZE);
        mark.setPrefSize(MARK_SIZE, MARK_SIZE);
        mark.setMaxSize(MARK_SIZE, MARK_SIZE);
    }

    private void buildText() {
        // Letters laid out individually for a slightly wide tracking; one word-wide gradient
        // (absolute coordinates in the group) keeps the blue -> green sweep continuous.
        Font font = Font.font("Plus Jakarta Sans ExtraBold", 46);
        double x = 0;
        List<Text> letters = new ArrayList<>();
        for (char ch : WORDMARK.toCharArray()) {
            Text t = new Text(String.valueOf(ch));
            t.setFont(font);
            t.setX(x);
            letters.add(t);
            x += t.getLayoutBounds().getWidth() + WORDMARK_TRACKING;
        }
        double width = x - WORDMARK_TRACKING;
        LinearGradient sweep = new LinearGradient(0, 0, width, 0, false, CycleMethod.NO_CYCLE,
                new Stop(0, BLUE), new Stop(1, GREEN));
        for (Text t : letters) t.setFill(sweep);
        wordmark.getChildren().setAll(letters);

        subtitle.setFont(Font.font("Plus Jakarta Sans", 15));
        subtitle.setFill(MUTED);
    }

    private static Node spaced(Node text, double top) {
        StackPane box = new StackPane(text);
        box.setPadding(new javafx.geometry.Insets(top, 0, 0, 0));
        return box;
    }

    private void applyInitialState() {
        // Everything hidden until the sequence runs (avoids a flash of the finished logo).
        mark.setRotate(-20);
        ring.setLength(0);
        for (Line l : spokes) l.setOpacity(0);
        for (Circle c : outerDots) { c.setScaleX(0); c.setScaleY(0); c.setOpacity(0); }
        centreDot.setScaleX(0);
        centreDot.setScaleY(0);
        wordmark.setOpacity(0);
        subtitle.setOpacity(0);
    }

    // ------------------------------------------------------------------ sequence

    private void buildSequence() {
        List<KeyFrame> f = new ArrayList<>();

        // 1. ring draws clockwise from the top, mark settles from -20deg
        at(f, 0, mark.rotateProperty(), -20, Interpolator.LINEAR);
        at(f, ROTATE_END, mark.rotateProperty(), 0, EASE);
        at(f, 0, ring.lengthProperty(), 0, Interpolator.LINEAR);
        at(f, RING_END, ring.lengthProperty(), -360, EASE);

        // 2. centre dot pops, spokes grow out of the centre
        pop(f, centreDot, CENTRE_DOT_AT, 1.12, false);
        double[][] ends = {{12, 3}, {19.8, 16.5}, {4.2, 16.5}};
        for (int i = 0; i < 3; i++) {
            Line l = spokes[i];
            double s = SPOKES_AT + i * 25;
            at(f, 0, l.opacityProperty(), 0, Interpolator.LINEAR);
            at(f, s, l.opacityProperty(), 0, Interpolator.LINEAR);
            at(f, s + 60, l.opacityProperty(), 1, Interpolator.LINEAR);
            at(f, 0, l.endXProperty(), 12, Interpolator.LINEAR);
            at(f, 0, l.endYProperty(), 12, Interpolator.LINEAR);
            at(f, s, l.endXProperty(), 12, Interpolator.LINEAR);
            at(f, s, l.endYProperty(), 12, Interpolator.LINEAR);
            at(f, SPOKES_END + i * 25, l.endXProperty(), ends[i][0], EASE);
            at(f, SPOKES_END + i * 25, l.endYProperty(), ends[i][1], EASE);
        }

        // 3. outer dots pop in: top first, then clockwise
        for (int i = 0; i < 3; i++) pop(f, outerDots[i], DOTS_AT + i * DOT_STAGGER, 1.15, true);

        // 4. wordmark + subtitle fade up
        fadeUp(f, wordmark, WORD_AT);
        fadeUp(f, subtitle, WORD_AT + SUB_DELAY);

        // 5. hold, then fade the whole overlay out with a slight zoom
        at(f, 0, root.opacityProperty(), 1, Interpolator.LINEAR);
        at(f, FADE_AT, root.opacityProperty(), 1, Interpolator.LINEAR);
        at(f, FADE_END, root.opacityProperty(), 0, EXIT);
        for (WritableValue<Number> sc : List.of(content.scaleXProperty(), content.scaleYProperty())) {
            at(f, 0, sc, 1, Interpolator.LINEAR);
            at(f, FADE_AT, sc, 1, Interpolator.LINEAR);
            at(f, FADE_END, sc, 1.04, EXIT);
        }

        sequence.getKeyFrames().setAll(f);
    }

    private static void at(List<KeyFrame> f, double ms, WritableValue<Number> target, double value, Interpolator in) {
        f.add(new KeyFrame(Duration.millis(ms), new KeyValue(target, value, in)));
    }

    private static void pop(List<KeyFrame> f, Node n, double start, double overshoot, boolean fade) {
        for (WritableValue<Number> sc : List.of(n.scaleXProperty(), n.scaleYProperty())) {
            at(f, 0, sc, 0, Interpolator.LINEAR);
            at(f, start, sc, 0, Interpolator.LINEAR);
            at(f, start + POP_MS * 0.6, sc, overshoot, EASE);
            at(f, start + POP_MS, sc, 1, SETTLE);
        }
        if (fade) {
            at(f, 0, n.opacityProperty(), 0, Interpolator.LINEAR);
            at(f, start, n.opacityProperty(), 0, Interpolator.LINEAR);
            at(f, start + POP_MS * 0.45, n.opacityProperty(), 1, EASE);
        }
    }

    private static void fadeUp(List<KeyFrame> f, Node n, double start) {
        at(f, 0, n.opacityProperty(), 0, Interpolator.LINEAR);
        at(f, start, n.opacityProperty(), 0, Interpolator.LINEAR);
        at(f, start + TEXT_MS, n.opacityProperty(), 1, EASE);
        at(f, 0, n.translateYProperty(), 18, Interpolator.LINEAR);
        at(f, start, n.translateYProperty(), 18, Interpolator.LINEAR);
        at(f, start + TEXT_MS, n.translateYProperty(), 0, EASE);
    }

    // ------------------------------------------------------------------ ending

    private void fastFade() {
        if (finished || skipFade != null) return;
        sequence.setOnFinished(null);
        sequence.stop();
        Timeline fade = new Timeline(new KeyFrame(Duration.millis(SKIP_FADE_MS),
                new KeyValue(root.opacityProperty(), 0, EXIT),
                new KeyValue(content.scaleXProperty(), content.getScaleX() + 0.02, EXIT),
                new KeyValue(content.scaleYProperty(), content.getScaleY() + 0.02, EXIT)));
        skipFade = new ParallelTransition(fade);
        skipFade.setOnFinished(e -> finish());
        skipFade.play();
    }

    private void finish() {
        if (finished) return;
        finished = true;
        sequence.stop();
        root.setOpacity(0);
        root.setMouseTransparent(true);
        root.setVisible(false);
        Runnable done = onFinished;
        onFinished = null;
        if (done != null) done.run();
    }
}
