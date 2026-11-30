package com.regulon.desktop;

import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.*;
import java.util.List;
import java.util.function.LongFunction;
import static com.regulon.desktop.RegulonDesktop.label;

/** Simple column and ranking charts for the reports, drawn with styled regions (series-* and meter-* classes). */
final class ReportCharts {
    private static final double HEIGHT = 170;
    private ReportCharts() { }

    /** One series: its name and CSS class (series-blue, series-green …). */
    record Series(String name, String style) { }

    /**
     * Columns per bucket; {@code values[bucket][series]}. Grouped side by side, or stacked when {@code stacked}.
     * Each column has a tooltip with the exact values.
     */
    static Node columns(List<String> labels, List<long[]> values, List<Series> series, boolean stacked, LongFunction<String> format) {
        long max = 1;
        for (var v : values) { long sum = 0; for (long x : v) { sum += x; max = Math.max(max, x); } if (stacked) max = Math.max(max, sum); }
        int n = labels.size(), s = series.size();
        double width = Math.max(6, Math.min(stacked ? 34 : 18, 560.0 / Math.max(1, n) / (stacked ? 1.6 : s + 0.8)));
        var bars = new HBox(n > 16 ? 4 : 10); bars.setAlignment(Pos.BOTTOM_CENTER); bars.setMinWidth(0);
        for (int i = 0; i < n; i++) {
            var v = values.get(i);
            Region group;
            if (stacked) {
                var stack = new VBox(); stack.setAlignment(Pos.BOTTOM_CENTER);
                for (int k = s - 1; k >= 0; k--) stack.getChildren().add(block(v[k], max, width, series.get(k).style(), k == s - 1));
                group = stack;
            } else {
                var row = new HBox(2); row.setAlignment(Pos.BOTTOM_CENTER);
                for (int k = 0; k < s; k++) row.getChildren().add(block(v[k], max, width, series.get(k).style(), true));
                group = row;
            }
            group.setMinHeight(HEIGHT); group.setPrefHeight(HEIGHT);
            var tip = new StringBuilder(labels.get(i));
            for (int k = 0; k < s; k++) tip.append('\n').append(series.get(k).name()).append(": ").append(format.apply(v[k]));
            Tooltip.install(group, new Tooltip(tip.toString()));
            var caption = label(labels.get(i), "chart-head"); caption.setMinWidth(0); caption.setTextOverrun(javafx.scene.control.OverrunStyle.CLIP);
            var column = new VBox(4, group, caption); column.setAlignment(Pos.BOTTOM_CENTER); column.setMinWidth(0);
            HBox.setHgrow(column, Priority.SOMETIMES);
            if (n > 16 && i % 2 == 1) caption.setText("");
            bars.getChildren().add(column);
        }
        var legend = new HBox(14); legend.setAlignment(Pos.CENTER_LEFT);
        for (var item : series) {
            var dot = new Region(); dot.getStyleClass().addAll("legend-dot", item.style());
            var entry = new HBox(6, dot, label(item.name(), "legend-name")); entry.setAlignment(Pos.CENTER_LEFT);
            legend.getChildren().add(entry);
        }
        var scale = label("max " + format.apply(max), "form-hint");
        var space = new Region(); HBox.setHgrow(space, Priority.ALWAYS);
        var chart = new VBox(10, bars, new HBox(8, legend, space, scale)); chart.setMinWidth(0);
        return chart;
    }

    private static Region block(long value, long max, double width, String style, boolean top) {
        var bar = new Region(); bar.getStyleClass().add(style);
        double height = value <= 0 ? 0 : Math.max(2, HEIGHT * value / max);
        bar.setMinSize(width, height); bar.setPrefSize(width, height); bar.setMaxSize(width, height);
        if (top) bar.setStyle("-fx-background-radius: 5 5 0 0;");
        return bar;
    }

    /** A named value of a ranking, with an optional caption (e.g. share or margin). */
    record Item(String name, long value, String caption) { }

    /** Horizontal bars for the top items, longest first as given. */
    static Node ranking(List<Item> items, LongFunction<String> format, String meter) {
        var box = new VBox(10);
        if (items.isEmpty()) { box.getChildren().add(label("Nothing in this period.", "form-hint")); return box; }
        long max = Math.max(1, items.stream().mapToLong(Item::value).max().orElse(1));
        for (var item : items) {
            var name = label(item.name(), "defect-name"); name.setMinWidth(150); name.setPrefWidth(190); name.setMaxWidth(190);
            var bar = Charts.bar(item.value() / (double) max, meter); HBox.setHgrow(bar, Priority.ALWAYS); bar.setMaxWidth(Double.MAX_VALUE);
            var value = label(format.apply(item.value()), "grid-total"); value.setMinWidth(Region.USE_PREF_SIZE);
            var caption = label(item.caption() == null ? "" : item.caption(), "form-hint"); caption.setMinWidth(70);
            var row = new HBox(10, name, bar, value, caption); row.setAlignment(Pos.CENTER_LEFT);
            box.getChildren().add(row);
        }
        return box;
    }
}
