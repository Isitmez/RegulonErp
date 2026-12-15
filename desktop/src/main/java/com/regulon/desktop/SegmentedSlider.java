package com.regulon.desktop;

import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.Timeline;
import javafx.beans.Observable;
import javafx.beans.property.DoubleProperty;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.scene.Node;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.Text;
import javafx.util.Duration;

/**
 * Segmented control with a sliding selection indicator (sign-in mode tabs).
 * CONTRACT (used by RegulonDesktop.login) — keep this signature:
 *   static Node create(HBox toggles, ToggleGroup group)
 *     toggles: HBox holding the ToggleButtons of {@code group}; returns the node to place in the form.
 *
 * Structure: a StackPane track (style class {@code login-modes}) holding an unmanaged white pill
 * ({@code segment-indicator}) behind the toggle row. The pill is positioned by hand in the track's
 * layout pass from the selected toggle's layout bounds, so every re-layout snaps it; a selection
 * change animates a 0..1 progress that interpolates from where the pill was to the live target
 * bounds (so a layout change mid-slide is followed, and a click mid-slide restarts from the
 * current position). Toggle text colour is driven from code (not CSS) so it can crossfade.
 */
final class SegmentedSlider {
    private static final Duration SLIDE = Duration.millis(320);
    private static final Interpolator EASE = Interpolator.SPLINE(0.22, 1, 0.36, 1);
    private static final Duration FADE = Duration.millis(200);
    private static final Duration HOVER_FADE = Duration.millis(120);
    private static final Color IDLE = Color.web("#64748B"), HOVER = Color.web("#0F172A"), ACTIVE = Color.web("#1E5EFF");

    private SegmentedSlider() { }

    static Node create(HBox toggles, ToggleGroup group) {
        return new Track(toggles, group);
    }

    private static final class Track extends StackPane {
        private final HBox toggles;
        private final Region pill = new Region();
        private final DoubleProperty progress = new SimpleDoubleProperty(1);
        private final Timeline slide = new Timeline();
        private Region target;
        private double fromX, fromY, fromW, fromH;

        Track(HBox toggles, ToggleGroup group) {
            this.toggles = toggles;
            getStyleClass().add("login-modes");
            pill.getStyleClass().add("segment-indicator");
            pill.setManaged(false);
            pill.setMouseTransparent(true);
            getChildren().addAll(pill, toggles);
            if (group.getSelectedToggle() instanceof Region selected) target = selected;

            for (Node child : toggles.getChildren()) {
                if (!(child instanceof ToggleButton toggle)) continue;
                textColour(toggle);
                keepSelected(toggle);
                toggle.fontProperty().addListener(this::equalize);
                toggle.textProperty().addListener(this::equalize);
                toggle.paddingProperty().addListener(this::equalize);
            }
            equalize(null);

            progress.addListener(o -> place());
            group.selectedToggleProperty().addListener((obs, old, selected) -> {
                if (!(selected instanceof Region next) || next == target) return; // null: keep the pill where it is
                fromX = pill.getLayoutX(); fromY = pill.getLayoutY(); fromW = pill.getWidth(); fromH = pill.getHeight();
                target = next;
                slide.stop();
                boolean live = getScene() != null && getScene().getWindow() != null && getScene().getWindow().isShowing()
                        && pill.getWidth() > 0 && isVisible();
                if (!live) { progress.set(1); requestLayout(); return; }
                progress.set(0);
                slide.getKeyFrames().setAll(new KeyFrame(SLIDE, new KeyValue(progress, 1, EASE)));
                slide.playFromStart();
            });
        }

        @Override protected void layoutChildren() {
            super.layoutChildren();
            toggles.layout(); // position the toggles now so the pill reads final bounds in this pass
            place();
        }

        /** Pill = lerp(start, live target bounds, progress); progress is 1 at rest, so this snaps. */
        private void place() {
            if (target == null || target.getParent() != toggles) { pill.setVisible(false); return; }
            double x = toggles.getLayoutX() + target.getLayoutX(), y = toggles.getLayoutY() + target.getLayoutY();
            double w = target.getWidth(), h = target.getHeight();
            double p = progress.get();
            if (p < 1) {
                x = fromX + (x - fromX) * p; y = fromY + (y - fromY) * p;
                w = fromW + (w - fromW) * p; h = fromH + (h - fromH) * p;
            }
            pill.setVisible(w > 0 && h > 0);
            pill.resizeRelocate(x, y, Math.max(0, w), Math.max(0, h));
        }

        /**
         * Same preferred width for every segment (widest label in bold), so segments and the pill keep one size.
         * Each segment's minimum stays its own bold label width, so a narrow track shrinks the short labels
         * first instead of truncating "Demo workspace".
         */
        private void equalize(Observable ignored) {
            double widest = 0;
            for (Node child : toggles.getChildren()) {
                if (!(child instanceof ToggleButton toggle) || toggle.getFont() == null) continue;
                Font font = Font.font(toggle.getFont().getFamily(), FontWeight.BOLD, toggle.getFont().getSize());
                Text probe = new Text(toggle.getText() == null ? "" : toggle.getText());
                probe.setFont(font);
                double text = Math.ceil(probe.getLayoutBounds().getWidth());
                double extra = toggle.getPadding().getLeft() + toggle.getPadding().getRight()
                        + toggle.getLabelPadding().getLeft() + toggle.getLabelPadding().getRight();
                double natural = text + extra + 2;
                toggle.setMinWidth(natural);
                widest = Math.max(widest, natural);
            }
            if (widest <= 0) return;
            for (Node child : toggles.getChildren())
                if (child instanceof ToggleButton toggle) toggle.setPrefWidth(widest);
        }

        /** Text colour crossfade: idle/hover grey blended towards blue by selection (CSS must not set -fx-text-fill here). */
        private static void textColour(ToggleButton toggle) {
            DoubleProperty selected = new SimpleDoubleProperty(toggle.isSelected() ? 1 : 0);
            DoubleProperty hover = new SimpleDoubleProperty(toggle.isHover() ? 1 : 0);
            Runnable paint = () -> toggle.setTextFill(IDLE.interpolate(HOVER, hover.get()).interpolate(ACTIVE, selected.get()));
            selected.addListener(o -> paint.run());
            hover.addListener(o -> paint.run());
            Timeline selectFade = new Timeline(), hoverFade = new Timeline();
            toggle.selectedProperty().addListener((o, was, is) -> fade(selectFade, selected, is ? 1 : 0, FADE, toggle));
            toggle.hoverProperty().addListener((o, was, is) -> fade(hoverFade, hover, is ? 1 : 0, HOVER_FADE, toggle));
            paint.run();
        }

        private static void fade(Timeline timeline, DoubleProperty value, double to, Duration duration, Node node) {
            timeline.stop();
            if (node.getScene() == null) { value.set(to); return; }
            timeline.getKeyFrames().setAll(new KeyFrame(duration, new KeyValue(value, to, Interpolator.EASE_OUT)));
            timeline.playFromStart();
        }

        /** A segmented control never deselects: clicking (or Space on) the active segment does nothing. */
        private static void keepSelected(ToggleButton toggle) {
            toggle.addEventFilter(MouseEvent.MOUSE_PRESSED, e -> { if (toggle.isSelected()) e.consume(); });
            toggle.addEventFilter(MouseEvent.MOUSE_RELEASED, e -> { if (toggle.isSelected() && !toggle.isArmed()) e.consume(); });
            toggle.addEventFilter(KeyEvent.KEY_PRESSED, e -> { if (toggle.isSelected() && e.getCode() == KeyCode.SPACE) e.consume(); });
            toggle.addEventFilter(KeyEvent.KEY_RELEASED, e -> { if (toggle.isSelected() && e.getCode() == KeyCode.SPACE && !toggle.isArmed()) e.consume(); });
        }
    }
}
