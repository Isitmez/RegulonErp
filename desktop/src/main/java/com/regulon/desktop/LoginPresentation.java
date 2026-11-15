package com.regulon.desktop;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;

import static com.regulon.desktop.RegulonDesktop.label;

/** Presentation only; account and authentication behavior remains in the adapter. */
final class LoginPresentation {
    private LoginPresentation() { }

    static Node create(Node form) {
        var identity = new HBox(10, Icons.brand(), label("REGULON", "signin-brand"));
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
        return background;
    }

    private static void drawPattern(Canvas canvas) {
        var g = canvas.getGraphicsContext2D();
        double w = canvas.getWidth(), h = canvas.getHeight();
        g.clearRect(0, 0, w, h);
        g.setLineWidth(1);
        g.setStroke(Color.web("#70b3c6", 0.09));
        for (double x = -h; x < w + h; x += 96) {
            g.strokeLine(x, 0, x + h, h);
            g.strokeLine(x, 0, x - h, h);
        }
        g.setFill(Color.web("#9bd9de", 0.23));
        for (double x = 48; x < w; x += 96)
            for (double y = 48; y < h; y += 96) g.fillOval(x - 1.3, y - 1.3, 2.6, 2.6);
        g.setStroke(Color.web("#8ed5da", 0.12));
        for (int i = 0; i < 4; i++) {
            double size = 300 + i * 90;
            g.strokeOval(-size * .42, h - size * .64, size, size);
            g.strokeOval(w - size * .58, -size * .45, size, size);
        }
    }
}
