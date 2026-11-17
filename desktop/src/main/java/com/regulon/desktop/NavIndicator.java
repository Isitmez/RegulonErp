package com.regulon.desktop;

import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.Timeline;
import javafx.beans.property.DoubleProperty;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.geometry.Bounds;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

/**
 * Sidebar navigation list with a glowing active pill ({@code nav-indicator}) that glides between entries.
 * The pill sits behind the transparent nav buttons; it follows the live bounds of the target while it
 * slides, so a re-layout mid-animation is tracked.
 */
final class NavIndicator extends StackPane {
    private static final Duration SLIDE = Duration.millis(420);
    private final VBox items;
    private final Region pill = new Region();
    private final DoubleProperty progress = new SimpleDoubleProperty(1);
    private final Timeline slide = new Timeline();
    private Button target;
    private double fromY, fromH;

    NavIndicator(VBox items) {
        this.items = items;
        setAlignment(Pos.TOP_LEFT);
        pill.getStyleClass().add("nav-indicator");
        pill.setManaged(false); pill.setMouseTransparent(true); pill.setOpacity(0);
        getChildren().addAll(pill, items);
        progress.addListener(o -> place());
    }

    VBox items() { return items; }
    Region pill() { return pill; }

    void select(Button next) {
        if (next == target) return;
        boolean live = target != null && next != null && pill.getHeight() > 0 && getScene() != null && !Motion.reduced();
        fromY = pill.getLayoutY(); fromH = pill.getHeight();
        target = next;
        slide.stop();
        pill.setOpacity(next == null ? 0 : 1);
        if (!live) { progress.set(1); requestLayout(); return; }
        progress.set(0);
        slide.getKeyFrames().setAll(new KeyFrame(SLIDE, new KeyValue(progress, 1, Motion.EASE_OUT)));
        slide.playFromStart();
    }

    @Override protected void layoutChildren() {
        super.layoutChildren();
        items.layout(); // nested groups must be positioned before the pill can follow its target
        place();
    }

    private void place() {
        if (target == null || target.getScene() == null) return;
        Bounds b = sceneToLocal(target.localToScene(target.getLayoutBounds()));
        if (b == null) return;
        // Hide the pill while the target sits inside a collapsed (clipped) group.
        boolean shown = !(target.getParent() instanceof javafx.scene.layout.Region body) || target.getBoundsInParent().getMaxY() <= body.getHeight() + .5;
        pill.setVisible(shown);
        double toY = b.getMinY(), toH = b.getHeight();
        double p = progress.get();
        // Slight stretch in the middle of the slide gives the pill a fluid, elastic feel.
        double stretch = Math.sin(Math.PI * p) * Math.min(14, Math.abs(toY - fromY) * .25);
        double y = fromY + (toY - fromY) * p, h = fromH + (toH - fromH) * p + stretch;
        pill.resizeRelocate(b.getMinX(), y - (toY > fromY ? 0 : stretch), b.getWidth(), Math.max(0, h));
    }
}
