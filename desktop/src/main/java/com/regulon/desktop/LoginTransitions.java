package com.regulon.desktop;

import javafx.animation.Animation;
import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.Timeline;
import javafx.beans.property.DoubleProperty;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.geometry.Insets;
import javafx.scene.control.Labeled;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Rectangle;
import javafx.util.Duration;

import java.util.Objects;

/**
 * Sign-in form micro-interactions. Presentation only: every state change that logic depends on
 * (text, visibility, managed) is applied so the form is usable immediately; animations only
 * smooth what the user sees and always settle at opacity 1 / translate 0.
 */
final class LoginTransitions {
    private static final Interpolator EASE_OUT = Interpolator.SPLINE(0.22, 1, 0.36, 1);
    private static final Interpolator EASE_IN = Interpolator.SPLINE(0.4, 0, 1, 1);
    private static final Interpolator EASE_IN_OUT = Interpolator.SPLINE(0.4, 0, 0.2, 1);
    private static final Duration TEXT_OUT = Duration.millis(90), TEXT_IN = Duration.millis(180);
    private static final Duration EXPAND = Duration.millis(240), COLLAPSE = Duration.millis(180);
    private static final double TEXT_SHIFT = 4, REVEAL_SHIFT = 6;
    private static final String SWAP_ANIMATION = "regulon.swap.animation", SWAP_TARGET = "regulon.swap.target";
    private static final String COLLAPSIBLE = "regulon.collapsible";

    private LoginTransitions() { }

    /** Same opt-out as the intro (-Dregulon.skipIntro=true or REGULON_SKIP_INTRO=1|true): changes become instant. */
    private static boolean instant() {
        String env = System.getenv().getOrDefault("REGULON_SKIP_INTRO", "").strip();
        return Boolean.getBoolean("regulon.skipIntro") || env.equals("1") || env.equalsIgnoreCase("true");
    }

    /** Quick out-in text change: fade/slide up out, set text, fade/slide up in. Safe to call rapidly. */
    static void swapText(Labeled node, String text) {
        var props = node.getProperties();
        String target = props.containsKey(SWAP_TARGET) ? (String) props.get(SWAP_TARGET) : node.getText();
        if (Objects.equals(target, text)) return;
        if (props.get(SWAP_ANIMATION) instanceof Animation running) running.stop();
        if (instant()) { settle(node, text); return; }
        props.put(SWAP_TARGET, text);
        if (Objects.equals(node.getText(), text)) { swapIn(node, text); return; } // interrupted before the text changed
        var out = new Timeline(new KeyFrame(TEXT_OUT,
                new KeyValue(node.opacityProperty(), 0, EASE_IN),
                new KeyValue(node.translateYProperty(), -TEXT_SHIFT, EASE_IN)));
        out.setOnFinished(e -> {
            node.setText(text);
            node.setTranslateY(TEXT_SHIFT);
            swapIn(node, text);
        });
        props.put(SWAP_ANIMATION, out);
        out.play();
    }

    private static void swapIn(Labeled node, String text) {
        var in = new Timeline(new KeyFrame(TEXT_IN,
                new KeyValue(node.opacityProperty(), 1, EASE_OUT),
                new KeyValue(node.translateYProperty(), 0, EASE_OUT)));
        in.setOnFinished(e -> settle(node, text));
        node.getProperties().put(SWAP_ANIMATION, in);
        in.play();
    }

    private static void settle(Labeled node, String text) {
        node.getProperties().remove(SWAP_ANIMATION);
        node.getProperties().remove(SWAP_TARGET);
        node.setText(text);
        node.setOpacity(1);
        node.setTranslateY(0);
    }

    /**
     * Wraps {@code content} so {@link #reveal} can expand/collapse it, including the VBox gap in front of it,
     * without the layout jumping. Put the returned node into the form in place of {@code content}; it starts
     * in the content's current state (shown when the content is visible and managed, else collapsed).
     */
    static Region collapsible(Region content) {
        var slot = new Collapsible(content);
        content.getProperties().put(COLLAPSIBLE, slot);
        return slot;
    }

    /**
     * Expands ({@code show}) or collapses the node. Visible/managed state switches on immediately when shown,
     * so the field can be focused and typed into at once; when hidden it ends not visible and not managed.
     * Interruptible: a new call animates from the current state. Without {@link #collapsible} it is instant.
     */
    static void reveal(Region node, boolean show) {
        if (!(node.getProperties().get(COLLAPSIBLE) instanceof Collapsible slot)) {
            node.setVisible(show); node.setManaged(show); return;
        }
        slot.animateTo(show, !instant());
    }

    /**
     * Height = progress * (gap + content height). A constant negative top margin cancels the VBox gap,
     * so the slot at progress 0 adds nothing and at progress 1 adds exactly gap + content, as a plain child would.
     */
    private static final class Collapsible extends Region {
        private final Region content;
        private final DoubleProperty progress = new SimpleDoubleProperty(this, "progress");
        private final Rectangle clip = new Rectangle();
        private Timeline timeline;
        private boolean shown;

        Collapsible(Region content) {
            this.content = content;
            getChildren().add(content);
            shown = content.isVisible() && content.isManaged();
            progress.set(shown ? 1 : 0);
            setVisible(shown); setManaged(shown);
            setClip(shown ? null : clip);
            apply();
            progress.addListener(o -> { apply(); requestLayout(); });
            parentProperty().addListener((o, old, now) -> VBox.setMargin(this, new Insets(-gap(), 0, 0, 0)));
        }

        void animateTo(boolean show, boolean animate) {
            if (timeline != null) { timeline.stop(); timeline = null; }
            shown = show;
            if (show) {
                content.setVisible(true); content.setManaged(true);
                setVisible(true); setManaged(true);
            }
            double target = show ? 1 : 0, distance = Math.abs(target - progress.get());
            if (!animate || distance == 0) { progress.set(target); finish(); return; }
            setClip(clip);
            Duration full = show ? EXPAND : COLLAPSE;
            timeline = new Timeline(new KeyFrame(full.multiply(distance),
                    new KeyValue(progress, target, show ? EASE_OUT : EASE_IN_OUT)));
            timeline.setOnFinished(e -> { timeline = null; finish(); });
            timeline.play();
        }

        private void finish() {
            if (shown) setClip(null); // let the focus glow paint outside the bounds
            else {
                setClip(clip);
                content.setVisible(false); content.setManaged(false);
                setVisible(false); setManaged(false);
            }
            apply();
        }

        private void apply() {
            double p = progress.get();
            content.setOpacity(shown && p >= 1 ? 1 : p);
            content.setTranslateY(p >= 1 ? 0 : -REVEAL_SHIFT * (1 - p));
        }

        private double gap() { return getParent() instanceof VBox box ? box.getSpacing() : 0; }

        private double height(double width) {
            return snapSizeY((gap() + content.prefHeight(width)) * progress.get());
        }

        @Override protected double computeMinWidth(double height) { return content.minWidth(-1); }
        @Override protected double computePrefWidth(double height) { return content.prefWidth(-1); }
        @Override protected double computeMinHeight(double width) { return height(width); }
        @Override protected double computePrefHeight(double width) { return height(width); }
        @Override protected double computeMaxHeight(double width) { return height(width); }

        @Override protected void layoutChildren() {
            double w = getWidth();
            content.resizeRelocate(0, gap(), w, content.prefHeight(w));
            clip.setWidth(w);
            clip.setHeight(getHeight());
        }
    }
}
