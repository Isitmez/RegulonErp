package com.regulon.desktop;

import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.Timeline;
import javafx.beans.property.DoubleProperty;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.geometry.Pos;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Arc;
import javafx.scene.shape.ArcType;
import javafx.scene.shape.Circle;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.transform.Scale;
import javafx.util.Duration;

import java.util.List;

import static com.regulon.desktop.RegulonDesktop.label;

/** Lightweight vector charts (donut, ring, progress bar) with a one-time draw-in animation. No chart library. */
final class Charts {
    private Charts() { }

    /** One donut segment; {@code style} names a CSS class that sets the arc's -fx-stroke. */
    record Segment(String name, long value, String style) { }

    /** Donut with a centred value, and a legend to its right. */
    static Node donut(List<Segment> segments, String centre, String caption, double size) {
        double total = segments.stream().mapToLong(Segment::value).sum();
        double radius = size / 2 - 9, stroke = 13;
        var track = new Circle(size / 2, size / 2, radius); track.getStyleClass().add("chart-track"); track.setFill(null); track.setStrokeWidth(stroke);
        var arcs = new Group(track);
        var progress = new SimpleDoubleProperty(0);
        double start = 90, gap = segments.stream().filter(s -> s.value() > 0).count() > 1 ? 3 : 0;
        for (var s : segments) {
            if (s.value() <= 0 || total <= 0) continue;
            double sweep = 360 * s.value() / total;
            var arc = new Arc(size / 2, size / 2, radius, radius, start - gap / 2, 0);
            arc.setType(ArcType.OPEN); arc.setFill(null); arc.setStrokeWidth(stroke); arc.setStrokeLineCap(StrokeLineCap.BUTT);
            arc.getStyleClass().addAll("chart-arc", s.style());
            double length = -(Math.max(0.5, sweep - gap));
            double offset = 90 - start; // how far around the circle this segment begins
            progress.addListener((o, a, p) -> {
                double reached = p.doubleValue() * 360 - offset;   // degrees drawn so far, relative to this segment
                arc.setLength(-Math.max(0, Math.min(-length, reached))); // negative length = clockwise
            });
            arcs.getChildren().add(arc);
            start -= sweep;
        }
        if (total <= 0) track.getStyleClass().add("chart-track-empty");
        var value = label(centre, "chart-value"); var cap = label(caption, "chart-caption");
        var middle = new VBox(0, value, cap); middle.setAlignment(Pos.CENTER);
        var holder = new StackPane(arcs, middle); holder.setMinSize(size, size); holder.setPrefSize(size, size); holder.setMaxSize(size, size);
        var legend = new VBox(9);
        for (var s : segments) {
            var dot = new Region(); dot.getStyleClass().addAll("legend-dot", s.style());
            var name = label(s.name(), "legend-name"); var space = new Region(); HBox.setHgrow(space, Priority.ALWAYS);
            String pct = total <= 0 ? "0%" : Math.round(100.0 * s.value() / total) + "%";
            var row = new HBox(8, dot, name, space, label(Display.number(s.value()), "legend-value"), label(pct, "legend-pct"));
            row.setAlignment(Pos.CENTER_LEFT); legend.getChildren().add(row);
        }
        HBox.setHgrow(legend, Priority.ALWAYS); legend.setAlignment(Pos.CENTER_LEFT);
        var box = new HBox(22, holder, legend); box.setAlignment(Pos.CENTER_LEFT);
        draw(progress, 1100, 250);
        return box;
    }

    /** Thin circular gauge for a 0..1 ratio, with the percentage in the middle. */
    static StackPane ring(double ratio, double size, String style) {
        double radius = size / 2 - 4;
        var track = new Circle(size / 2, size / 2, radius); track.getStyleClass().add("chart-track"); track.setFill(null); track.setStrokeWidth(5);
        var arc = new Arc(size / 2, size / 2, radius, radius, 90, 0);
        arc.setType(ArcType.OPEN); arc.setFill(null); arc.setStrokeWidth(5); arc.setStrokeLineCap(StrokeLineCap.ROUND);
        arc.getStyleClass().addAll("chart-arc", style);
        var progress = new SimpleDoubleProperty(0);
        double target = Math.max(0, Math.min(1, ratio));
        progress.addListener((o, a, p) -> arc.setLength(-360 * target * p.doubleValue()));
        var pct = label(Math.round(target * 100) + "%", "ring-value");
        var node = new StackPane(new Group(track, arc), pct);
        node.setMinSize(size, size); node.setPrefSize(size, size); node.setMaxSize(size, size);
        draw(progress, 1000, 300);
        return node;
    }

    /** Rounded progress bar whose fill grows from the left to {@code ratio}. */
    static StackPane bar(double ratio, String style) {
        var track = new Region(); track.getStyleClass().add("meter-track");
        var fill = new Region(); fill.getStyleClass().addAll("meter-fill", style); fill.setManaged(false);
        var bar = new StackPane(track, fill); bar.setMinHeight(8); bar.setPrefHeight(8); bar.setMaxHeight(8);
        var scale = new Scale(0, 1, 0, 0); fill.getTransforms().add(scale);
        double target = Math.max(0, Math.min(1, ratio));
        bar.layoutBoundsProperty().addListener((o, a, b) -> fill.resizeRelocate(0, 0, Math.max(b.getHeight(), b.getWidth() * target), b.getHeight()));
        if (target <= 0) fill.setVisible(false);
        var progress = new SimpleDoubleProperty(0);
        progress.addListener((o, a, p) -> scale.setX(p.doubleValue()));
        draw(progress, 900, 350);
        return bar;
    }

    private static void draw(DoubleProperty progress, double ms, double delay) {
        if (Motion.reduced()) { progress.set(1); return; }
        var t = new Timeline(new KeyFrame(Duration.millis(ms), new KeyValue(progress, 1, Motion.EASE_OUT)));
        t.setDelay(Duration.millis(delay));
        t.play();
    }

}
