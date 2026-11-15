package com.regulon.desktop;

import javafx.animation.AnimationTimer;
import javafx.animation.FadeTransition;
import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.ParallelTransition;
import javafx.animation.PauseTransition;
import javafx.animation.Timeline;
import javafx.animation.TranslateTransition;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.control.Label;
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
import javafx.scene.transform.Scale;
import javafx.scene.transform.Translate;
import javafx.util.Duration;

/**
 * Loading screen shown over the sign-in background while the workspace opens after sign-in.
 * CONTRACT (used by RegulonDesktop / LoginPresentation) — keep these signatures:
 *   static LoadingScreen create(String status)   builds the overlay (TRANSPARENT background, centred composition)
 *   Node node()                                  overlay to stack above the sign-in background
 *   void setStatus(String status)                update the status line (may be called any time, also before show)
 *   void show()                                  play the entrance
 *   void finish(Runnable after)                  success: wait until the screen has been visible a minimum time, play the exit,
 *                                                then run {@code after} exactly once
 *   void cancel(Runnable after)                  failure: quick fade out, then run {@code after} exactly once
 * finish/cancel may be called before show() finished; only the first of finish/cancel counts.
 *
 * Composition (centred): the REGULON mark (64 px, gently breathing) inside a faint circular track with a
 * blue -> green gradient arc orbiting it (Material-style indeterminate indicator: the arc's head and tail
 * chase each other so its length breathes 28° <-> 250° while the whole thing turns ~1 rev/s), then the
 * status line (SemiBold 15) and a muted secondary line. Everything is crisp vector shapes, no glows.
 * All public methods are safe to call from any thread (they hop onto the FX thread).
 */
final class LoadingScreen {

    // ------------------------------------------------------------------ brand
    private static final Color BLUE = Color.web("#1E5EFF");
    private static final Color GREEN = Color.web("#12C48B");
    private static final Color TEXT = Color.web("#0F172A");
    private static final Color MUTED = Color.web("#64748B");
    private static final Color TRACK = Color.web("#E2E8F0");

    // ------------------------------------------------------------------ geometry
    private static final double UNITS = 24;
    private static final double MARK_SIZE = 64;
    private static final double BOX = 112;               // spinner box (square)
    private static final double C = BOX / 2;             // spinner centre inside the box
    private static final double ARC_RADIUS = 46;
    private static final double ARC_STROKE = 3;

    // ------------------------------------------------------------------ motion
    private static final double MIN_VISIBLE_MS = 900;
    private static final double ENTER_MS = 380;
    private static final double EXIT_MS = 350;
    private static final double CANCEL_MS = 200;
    private static final double CYCLE_MS = 1400;         // one head-extend + tail-catch-up cycle
    private static final double SPIN_MS = 1800;          // constant base rotation per turn
    private static final double ARC_MIN = 28;            // degrees
    private static final double ARC_MAX = 250;
    private static final double BREATH_MS = 1600;

    private static final Interpolator ENTER = Interpolator.SPLINE(0.22, 1, 0.36, 1);
    private static final Interpolator EXIT = Interpolator.SPLINE(0.4, 0, 0.2, 1);
    private static final Interpolator SWAP = Interpolator.SPLINE(0.25, 0.1, 0.25, 1);
    private static final Interpolator BREATH = Interpolator.SPLINE(0.45, 0, 0.55, 1);

    private static final String SECONDARY = "This will only take a moment";

    // ------------------------------------------------------------------ nodes
    private final StackPane root = new StackPane();
    private final VBox content = new VBox();
    private final Arc arc = new Arc();
    private final Scale breath = new Scale(1, 1, 0, 0);
    private final Label[] labels = {new Label(), new Label()};
    private int front;                                    // index of the label currently shown

    // ------------------------------------------------------------------ state
    private final AnimationTimer spinner;
    private final Timeline breathing;
    private ParallelTransition entrance;
    private ParallelTransition swap;
    private PauseTransition hold;
    private ParallelTransition exit;
    private long spinOrigin = -1;
    private long shownAtNanos = -1;
    private boolean shown;
    private boolean done;
    private boolean spinning;                             // AnimationTimer has no public running flag

    private LoadingScreen(String text) {
        Pane spin = buildSpinner();
        StackPane statusBox = buildStatus(text);

        Label secondary = new Label(SECONDARY);
        secondary.setFont(Font.font("Plus Jakarta Sans", 12.5));
        secondary.setTextFill(MUTED);
        VBox.setMargin(statusBox, new Insets(26, 0, 0, 0));
        VBox.setMargin(secondary, new Insets(5, 0, 0, 0));

        content.getChildren().addAll(spin, statusBox, secondary);
        content.setAlignment(Pos.CENTER);
        content.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        content.setOpacity(0);
        content.setScaleX(0.96);
        content.setScaleY(0.96);
        content.setTranslateY(8);
        // nudge the block slightly above the optical centre, like most launch screens
        StackPane.setMargin(content, new Insets(0, 0, 24, 0));

        root.getChildren().add(content);
        root.setAlignment(Pos.CENTER);
        root.setBackground(null);                          // transparent: the sign-in backdrop shows through
        root.setPickOnBounds(true);                        // but swallow clicks while loading
        root.setMaxSize(Double.MAX_VALUE, Double.MAX_VALUE);

        spinner = new AnimationTimer() {
            @Override public void handle(long now) {
                if (spinOrigin < 0) spinOrigin = now;
                updateArc((now - spinOrigin) / 1_000_000.0);
            }
        };
        updateArc(0);

        breathing = new Timeline(
                new KeyFrame(Duration.ZERO,
                        new KeyValue(breath.xProperty(), 1, BREATH), new KeyValue(breath.yProperty(), 1, BREATH)),
                new KeyFrame(Duration.millis(BREATH_MS / 2),
                        new KeyValue(breath.xProperty(), 1.04, BREATH), new KeyValue(breath.yProperty(), 1.04, BREATH)),
                new KeyFrame(Duration.millis(BREATH_MS),
                        new KeyValue(breath.xProperty(), 1, BREATH), new KeyValue(breath.yProperty(), 1, BREATH)));
        breathing.setCycleCount(Timeline.INDEFINITE);
    }

    static LoadingScreen create(String status) { return new LoadingScreen(status); }

    Node node() { return root; }

    // ------------------------------------------------------------------ building

    private Pane buildSpinner() {
        Circle track = new Circle(C, C, ARC_RADIUS);
        track.setFill(null);
        track.setStroke(TRACK);
        track.setStrokeWidth(ARC_STROKE);
        track.setOpacity(0.75);

        arc.setCenterX(C);
        arc.setCenterY(C);
        arc.setRadiusX(ARC_RADIUS);
        arc.setRadiusY(ARC_RADIUS);
        arc.setType(ArcType.OPEN);
        arc.setFill(null);
        arc.setStrokeWidth(ARC_STROKE);
        arc.setStrokeLineCap(StrokeLineCap.ROUND);

        // Mark in its 24-unit space; transforms map (12,12) onto the spinner centre and breathe around it.
        LinearGradient brand = new LinearGradient(0, 0, UNITS, UNITS, false, CycleMethod.NO_CYCLE,
                new Stop(0, BLUE), new Stop(1, GREEN));
        Circle ring = new Circle(12, 12, 9);
        ring.setFill(null);
        ring.setStroke(brand);
        ring.setStrokeWidth(1.8);
        ring.setOpacity(0.45);
        Group mark = new Group(ring);
        double[][] ends = {{12, 3}, {4.2, 16.5}, {19.8, 16.5}};
        for (double[] e : ends) {
            Line spoke = new Line(12, 12, e[0], e[1]);
            spoke.setStroke(brand);
            spoke.setStrokeWidth(1.8);
            spoke.setStrokeLineCap(StrokeLineCap.ROUND);
            mark.getChildren().add(spoke);
        }
        for (double[] e : ends) mark.getChildren().add(new Circle(e[0], e[1], 2.6, brand));
        mark.getChildren().add(new Circle(12, 12, 2.2, brand));
        double s = MARK_SIZE / UNITS;
        mark.getTransforms().addAll(new Translate(C, C), breath, new Scale(s, s, 0, 0), new Translate(-12, -12));

        Pane box = new Pane(track, mark, arc);
        box.setMinSize(BOX, BOX);
        box.setPrefSize(BOX, BOX);
        box.setMaxSize(BOX, BOX);
        return box;
    }

    private StackPane buildStatus(String text) {
        StackPane box = new StackPane();
        for (Label l : labels) {
            l.setFont(Font.font("Plus Jakarta Sans SemiBold", 15));
            l.setTextFill(TEXT);
            l.setMinWidth(Region.USE_PREF_SIZE);
            box.getChildren().add(l);
        }
        labels[0].setText(text == null ? "" : text);
        labels[1].setOpacity(0);
        box.setMinHeight(22);
        return box;
    }

    // ------------------------------------------------------------------ spinner

    /** Material-style indeterminate arc: head extends, then tail catches up, all while slowly rotating. */
    private void updateArc(double ms) {
        double cycles = ms / CYCLE_MS;
        long n = (long) Math.floor(cycles);
        double phase = cycles - n;
        double span = ARC_MAX - ARC_MIN;
        double head, tail;
        if (phase < 0.5) {
            head = ease(phase * 2) * span;
            tail = 0;
        } else {
            head = span;
            tail = ease((phase - 0.5) * 2) * span;
        }
        double base = n * span + ms / SPIN_MS * 360 + 90;   // start at 12 o'clock-ish
        double tailDeg = base + tail;                        // clockwise distance travelled
        double headDeg = base + head + ARC_MIN;
        // JavaFX arc angles are counter-clockwise on screen, so clockwise travel is negative.
        double start = -(headDeg % 360);
        double length = headDeg - tailDeg;
        arc.setStartAngle(start);
        arc.setLength(length);

        // gradient follows the arc: blue at the tail, green at the head
        double tRad = Math.toRadians(-tailDeg), hRad = Math.toRadians(-headDeg);
        double tx = C + ARC_RADIUS * Math.cos(tRad), ty = C - ARC_RADIUS * Math.sin(tRad);
        double hx = C + ARC_RADIUS * Math.cos(hRad), hy = C - ARC_RADIUS * Math.sin(hRad);
        if (Math.hypot(hx - tx, hy - ty) < 1) { hx = tx + 1; }
        arc.setStroke(new LinearGradient(tx, ty, hx, hy, false, CycleMethod.NO_CYCLE,
                new Stop(0, BLUE), new Stop(1, GREEN)));
    }

    private static double ease(double t) {           // ease-in-out cubic
        return t < 0.5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2;
    }

    // ------------------------------------------------------------------ status

    void setStatus(String text) {
        if (!Platform.isFxApplicationThread()) { Platform.runLater(() -> setStatus(text)); return; }
        String value = text == null ? "" : text;
        Label current = labels[front];
        if (swap != null) {                                  // settle a running crossfade first
            swap.stop();
            swap = null;
            Label other = labels[1 - front];
            current.setOpacity(1); current.setTranslateY(0);
            other.setOpacity(0); other.setTranslateY(0);
        }
        if (value.equals(current.getText())) return;
        if (!shown || exit != null || !root.isVisible()) {   // not on screen (or leaving): no animation
            current.setText(value);
            return;
        }
        Label next = labels[1 - front];
        next.setText(value);
        next.setOpacity(0);
        next.setTranslateY(6);

        FadeTransition outFade = new FadeTransition(Duration.millis(160), current);
        outFade.setToValue(0);
        outFade.setInterpolator(SWAP);
        TranslateTransition outMove = new TranslateTransition(Duration.millis(160), current);
        outMove.setToY(-6);
        outMove.setInterpolator(SWAP);
        FadeTransition inFade = new FadeTransition(Duration.millis(260), next);
        inFade.setToValue(1);
        inFade.setDelay(Duration.millis(70));
        inFade.setInterpolator(SWAP);
        TranslateTransition inMove = new TranslateTransition(Duration.millis(260), next);
        inMove.setToY(0);
        inMove.setDelay(Duration.millis(70));
        inMove.setInterpolator(ENTER);

        front = 1 - front;
        ParallelTransition p = new ParallelTransition(outFade, outMove, inFade, inMove);
        p.setOnFinished(e -> { if (swap == p) swap = null; current.setTranslateY(0); });
        swap = p;
        p.play();
    }

    // ------------------------------------------------------------------ lifecycle

    void show() {
        if (!Platform.isFxApplicationThread()) { Platform.runLater(this::show); return; }
        if (shown || done) return;
        shown = true;
        shownAtNanos = System.nanoTime();
        root.setVisible(true);
        root.setMouseTransparent(false);
        spinner.start();
        spinning = true;
        breathing.play();

        entrance = new ParallelTransition(
                tween(content.opacityProperty(), 1, ENTER_MS, ENTER),
                tween(content.scaleXProperty(), 1, ENTER_MS, ENTER),
                tween(content.scaleYProperty(), 1, ENTER_MS, ENTER),
                tween(content.translateYProperty(), 0, ENTER_MS, ENTER));
        entrance.play();
    }

    void finish(Runnable after) {
        if (!Platform.isFxApplicationThread()) { Platform.runLater(() -> finish(after)); return; }
        if (done) return;
        done = true;
        if (!shown) { end(after); return; }                  // never on screen: nothing to animate
        double elapsed = (System.nanoTime() - shownAtNanos) / 1_000_000.0;
        double wait = Math.max(0, MIN_VISIBLE_MS - elapsed);
        hold = new PauseTransition(Duration.millis(Math.max(1, wait)));
        hold.setOnFinished(e -> {
            hold = null;
            if (entrance != null) entrance.stop();
            exit = new ParallelTransition(
                    tween(content.opacityProperty(), 0, EXIT_MS, EXIT),
                    tween(content.scaleXProperty(), 1.06, EXIT_MS, EXIT),
                    tween(content.scaleYProperty(), 1.06, EXIT_MS, EXIT));
            exit.setOnFinished(ev -> end(after));
            exit.play();
        });
        hold.play();
    }

    void cancel(Runnable after) {
        if (!Platform.isFxApplicationThread()) { Platform.runLater(() -> cancel(after)); return; }
        if (done) return;
        done = true;
        if (!shown) { end(after); return; }
        if (entrance != null) entrance.stop();
        exit = new ParallelTransition(
                tween(content.opacityProperty(), 0, CANCEL_MS, EXIT),
                tween(content.translateYProperty(), 4, CANCEL_MS, EXIT));
        exit.setOnFinished(ev -> end(after));
        exit.play();
    }

    private void end(Runnable after) {
        spinner.stop();
        spinning = false;
        breathing.stop();
        if (entrance != null) entrance.stop();
        if (swap != null) { swap.stop(); swap = null; }
        if (hold != null) { hold.stop(); hold = null; }
        entrance = null;
        exit = null;
        content.setOpacity(0);
        root.setVisible(false);
        root.setMouseTransparent(true);
        if (after != null) after.run();
    }

    private static Timeline tween(javafx.beans.value.WritableValue<Number> target, double to, double ms, Interpolator in) {
        return new Timeline(new KeyFrame(Duration.millis(ms), new KeyValue(target, to, in)));
    }
}
