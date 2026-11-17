package com.regulon.desktop;

import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.PauseTransition;
import javafx.animation.Timeline;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

/** Stacked, auto-dismissing notifications in the bottom-right corner of the window. */
final class Toast {
    private static final String HOST = "regulon.toast.host";

    private Toast() { }

    static void show(StackPane root, String text) {
        boolean warning = text.startsWith("Check") || text.startsWith("Select") || text.contains("could not");
        var host = host(root);
        var icon = new Label(warning ? "!" : "✓"); icon.getStyleClass().addAll("toast-icon", warning ? "toast-warning" : "toast-success");
        icon.setMinSize(26, 26); icon.setAlignment(Pos.CENTER);
        var copy = new Label(text); copy.getStyleClass().add("toast-text"); copy.setWrapText(true); HBox.setHgrow(copy, Priority.ALWAYS);
        var close = new Label("✕"); close.getStyleClass().add("toast-close");
        var card = new HBox(12, icon, copy, close); card.getStyleClass().add("toast");
        card.setAlignment(Pos.CENTER_LEFT); card.setMaxWidth(380); card.setMinWidth(280); card.setMaxHeight(Region.USE_PREF_SIZE);
        var bar = new Region(); bar.getStyleClass().add("toast-progress"); bar.setMaxHeight(3); bar.setMinHeight(3);
        var wrapper = new VBox(card, bar); wrapper.setMaxWidth(380); wrapper.setMaxHeight(Region.USE_PREF_SIZE); wrapper.getStyleClass().add("toast-wrapper");
        bar.prefWidthProperty().bind(card.widthProperty());

        host.getChildren().add(wrapper);
        wrapper.setOpacity(0); wrapper.setTranslateX(40); wrapper.setScaleX(.96); wrapper.setScaleY(.96);
        var in = new Timeline(new KeyFrame(Duration.millis(380),
                new KeyValue(wrapper.opacityProperty(), 1, Motion.EASE_OUT), new KeyValue(wrapper.translateXProperty(), 0, Motion.EASE_OUT),
                new KeyValue(wrapper.scaleXProperty(), 1, Motion.EASE_OUT), new KeyValue(wrapper.scaleYProperty(), 1, Motion.EASE_OUT)));
        in.play();
        double life = warning ? 6000 : 4000;
        var shrink = new javafx.scene.transform.Scale(1, 1, 0, 0); bar.getTransforms().add(shrink); // shrinks toward the left edge
        var countdown = new Timeline(new KeyFrame(Duration.millis(life), new KeyValue(shrink.xProperty(), 0, Interpolator.LINEAR)));
        countdown.play();
        var wait = new PauseTransition(Duration.millis(life));
        Runnable dismiss = () -> {
            wait.stop(); countdown.stop();
            var out = new Timeline(new KeyFrame(Duration.millis(240),
                    new KeyValue(wrapper.opacityProperty(), 0, Interpolator.EASE_IN), new KeyValue(wrapper.translateXProperty(), 30, Interpolator.EASE_IN)));
            out.setOnFinished(e -> host.getChildren().remove(wrapper));
            out.play();
        };
        wait.setOnFinished(e -> dismiss.run());
        wait.play();
        close.setOnMouseClicked(e -> dismiss.run());
        wrapper.setOnMouseEntered(e -> { wait.pause(); countdown.pause(); });
        wrapper.setOnMouseExited(e -> { wait.play(); countdown.play(); });
    }

    private static VBox host(StackPane root) {
        if (root.getProperties().get(HOST) instanceof VBox existing && root.getChildren().contains(existing)) {
            existing.toFront(); return existing;
        }
        var host = new VBox(10); host.setAlignment(Pos.BOTTOM_RIGHT); host.setPickOnBounds(false);
        host.setPadding(new Insets(24)); host.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        StackPane.setAlignment(host, Pos.BOTTOM_RIGHT);
        root.getChildren().add(host);
        root.getProperties().put(HOST, host);
        return host;
    }
}
