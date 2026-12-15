package com.regulon.desktop;

import javafx.scene.Group;
import javafx.scene.SnapshotParameters;
import javafx.scene.image.Image;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.paint.CycleMethod;
import javafx.scene.paint.LinearGradient;
import javafx.scene.paint.Stop;
import javafx.scene.shape.*;
import javafx.scene.transform.Scale;

import java.util.List;

/** Small original line drawings; no external font or web dependency. */
final class Icons {
    private Icons() { }
    static StackPane brand() { return brand(38); }
    /** The website logo mark (hub with three nodes), scaled from its 24-unit view box to {@code size} pixels. */
    static StackPane brand(double size) {
        var mark = mark(); double scale = size / 24; mark.setScaleX(scale); mark.setScaleY(scale);
        var node = new StackPane(mark); node.setMinSize(size, size); node.setPrefSize(size, size); node.setMaxSize(size, size); return node;
    }
    /** Window icons rendered from the logo mark; must run on the FX thread. */
    static List<Image> appIcons() {
        var params = new SnapshotParameters(); params.setFill(Color.TRANSPARENT);
        return java.util.stream.IntStream.of(16, 32, 48, 64, 256).mapToObj(s -> {
            params.setTransform(new Scale(s / 24.0, s / 24.0));
            return (Image) mark().snapshot(params, new WritableImage(s, s));
        }).toList();
    }
    private static Group mark() {
        var paint = new LinearGradient(0, 0, 24, 24, false, CycleMethod.NO_CYCLE, new Stop(0, Color.web("#1E5EFF")), new Stop(1, Color.web("#12C48B")));
        var bounds = new Rectangle(24, 24, Color.TRANSPARENT);
        var ring = new Circle(12, 12, 9); ring.setFill(null); ring.setOpacity(.45);
        var group = new Group(bounds, ring, new Line(12, 12, 12, 3), new Line(12, 12, 4.2, 16.5), new Line(12, 12, 19.8, 16.5));
        for (var n : group.getChildren()) if (n != bounds) { var s = (Shape) n; s.setStroke(paint); s.setStrokeWidth(1.8); s.setStrokeLineCap(StrokeLineCap.ROUND); }
        for (double[] c : new double[][] { {12, 3, 2.6}, {4.2, 16.5, 2.6}, {19.8, 16.5, 2.6}, {12, 12, 2.2} }) group.getChildren().add(new Circle(c[0], c[1], c[2], paint));
        return group;
    }
    static StackPane search() { return of("Search"); }
    static StackPane of(String name) {
        String path = switch (name) {
            case "Home" -> "M2 8 L10 2 L18 8 M4 7 L4 18 L8 18 L8 12 L12 12 L12 18 L16 18 L16 7";
            case "Orders" -> "M5 4 H17 V18 H3 V4 H5 M7 2 H13 V6 H7 Z M6 10 H14 M6 14 H12";
            case "Material Requirements" -> "M2 6 L10 2 L18 6 L10 10 Z M2 10 L10 14 L18 10 M2 14 L10 18 L18 14";
            case "Purchasing" -> "M2 3 H4 L7 13 H16 L18 6 H5 M8 17 A1 1 0 1 0 8 16 M15 17 A1 1 0 1 0 15 16";
            case "Inventory & Warehouses" -> "M2 7 L10 2 L18 7 V18 H2 Z M6 18 V10 H14 V18 M8 13 H12";
            case "Production Planning", "Production" -> "M3 5 H17 V18 H3 Z M6 2 V7 M14 2 V7 M3 9 H17 M6 12 H9 M11 12 H14 M6 15 H9";
            case "Cutting" -> "M6 8 A3 3 0 1 0 5.9 8 M6 12 A3 3 0 1 0 5.9 12 M8 8 L18 2 M8 12 L18 18 M10 10 L14 10";
            case "Sewing" -> "M3 15 V8 H10 V4 H15 L17 7 V13 H12 V9 H7 V15 M1 18 H19 M14 13 V16";
            case "Shop Floor" -> "M2 2 H8 V8 H2 Z M12 2 H18 V8 H12 Z M2 12 H8 V18 H2 Z M4.5 4.5 H5.5 V5.5 H4.5 Z M14.5 4.5 H15.5 V5.5 H14.5 Z M4.5 14.5 H5.5 V15.5 H4.5 Z M12 12 H14 V14 M16 12 H18 M12 16 V18 H14 M16 15 V18 H18 V15";
            case "Quality Control" -> "M10 2 L17 5 V11 Q17 16 10 19 Q3 16 3 11 V5 Z M6 10 L9 13 L14 7";
            case "Costing" -> "M3 5 C3 1 17 1 17 5 C17 9 3 9 3 5 M3 5 V10 C3 14 17 14 17 10 V5 M3 10 V15 C3 19 17 19 17 15 V10";
            case "Shipments" -> "M2 4 H12 V15 H2 Z M12 8 H16 L19 12 V15 H12 M5 18 A2 2 0 1 0 5 14 M16 18 A2 2 0 1 0 16 14";
            case "Reports" -> "M3 18 V11 M8 18 V6 M13 18 V9 M18 18 V2";
            case "Products", "Master Data" -> "M3 3 H9 V9 H3 Z M12 3 H18 V9 H12 Z M3 12 H9 V18 H3 Z M12 12 H18 V18 H12 Z";
            case "Administration" -> "M10 9 A3 3 0 1 0 10 3 A3 3 0 1 0 10 9 M3 18 V15 Q3 11 10 11 Q17 11 17 15 V18";
            case "Model & Collections" -> "M2 10 L10 2 H18 V10 L10 18 Z M14.5 5.5 A1 1 0 1 0 14.4 5.5";
            case "Warehouse Transfers" -> "M3 6 H17 M13 2 L17 6 L13 10 M17 14 H3 M7 10 L3 14 L7 18";
            case "Returns & Rework" -> "M3 3 V8 H8 M3.6 8 A7 7 0 1 1 5 14.5";
            case "Subcontracting" -> "M7 9 A3 3 0 1 0 7 3 A3 3 0 1 0 7 9 M1 18 V16 Q1 12 7 12 Q13 12 13 16 V18 M13.5 3.2 A3 3 0 0 1 13.5 8.8 M16 12.4 Q19 13.4 19 16 V18";
            case "Delivery Tracking" -> "M10 19 C10 19 3 12.5 3 8 A7 7 0 0 1 17 8 C17 12.5 10 19 10 19 Z M10 10.5 A2.5 2.5 0 1 0 10 5.5 A2.5 2.5 0 1 0 10 10.5";
            case "Invoices & Accounts" -> "M4 2 H13 L16 5 V18 H4 Z M13 2 V5 H16 M7 8 H13 M7 11 H13 M7 14 H10";
            case "Activity History" -> "M10 19 A9 9 0 1 0 10 1 A9 9 0 1 0 10 19 M10 5 V10 L13.5 12";
            case "Search" -> "M8.5 15 A6.5 6.5 0 1 0 8.5 2 A6.5 6.5 0 1 0 8.5 15 M13.2 13.2 L18 18";
            case "Sun" -> "M10 14 A4 4 0 1 0 10 6 A4 4 0 1 0 10 14 M10 1 V3 M10 17 V19 M1 10 H3 M17 10 H19 M3.6 3.6 L5 5 M15 15 L16.4 16.4 M3.6 16.4 L5 15 M15 5 L16.4 3.6";
            case "Moon" -> "M17 12.5 A7.5 7.5 0 1 1 7.5 3 A6 6 0 0 0 17 12.5 Z";
            case "Refresh" -> "M17 4 V8.5 H12.5 M16.6 8.3 A7 7 0 1 0 17 12";
            case "Sign out" -> "M8 3 H3 V17 H8 M13 6 L17 10 L13 14 M17 10 H7";
            default -> "M4 10 H16 M10 4 V16";
        };
        var shape = new SVGPath(); shape.setContent(path); shape.setFill(null); shape.setStroke(Color.web("#94A3B8")); shape.setStrokeWidth(1.5);
        shape.setStrokeLineCap(StrokeLineCap.ROUND); shape.setStrokeLineJoin(StrokeLineJoin.ROUND);
        var node = new StackPane(shape); node.setMinSize(22, 22); node.setPrefSize(22, 22); node.setMaxSize(22, 22); return node;
    }
}
