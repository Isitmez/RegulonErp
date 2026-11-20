package com.regulon.desktop;

import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.shape.SVGPath;

/** Small original line drawings; no external font or web dependency. */
final class Icons {
    private Icons() { }
    static StackPane brand() {
        var weave = new SVGPath();
        weave.setContent("M3 8 L13 18 M7 4 L19 16 M11 2 L21 12 M3 14 L15 2 M5 20 L21 4 M11 22 L23 10");
        weave.setFill(null); weave.setStroke(Color.WHITE); weave.setStrokeWidth(2.2);
        weave.setStrokeLineCap(javafx.scene.shape.StrokeLineCap.ROUND);
        var mark = new StackPane(weave); mark.getStyleClass().add("brand-mark");
        mark.setMinSize(38, 38); mark.setPrefSize(38, 38); mark.setMaxSize(38, 38); return mark;
    }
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
            case "Quality Control" -> "M10 2 L17 5 V11 Q17 16 10 19 Q3 16 3 11 V5 Z M6 10 L9 13 L14 7";
            case "Costing", "Invoicing & Ledger" -> "M3 5 C3 1 17 1 17 5 C17 9 3 9 3 5 M3 5 V10 C3 14 17 14 17 10 V5 M3 10 V15 C3 19 17 19 17 15 V10";
            case "Shipments" -> "M2 4 H12 V15 H2 Z M12 8 H16 L19 12 V15 H12 M5 18 A2 2 0 1 0 5 14 M16 18 A2 2 0 1 0 16 14";
            case "Reports" -> "M3 18 V11 M8 18 V6 M13 18 V9 M18 18 V2";
            case "Products", "Master Data" -> "M3 3 H9 V9 H3 Z M12 3 H18 V9 H12 Z M3 12 H9 V18 H3 Z M12 12 H18 V18 H12 Z";
            case "Administration" -> "M10 9 A3 3 0 1 0 10 3 A3 3 0 1 0 10 9 M3 18 V15 Q3 11 10 11 Q17 11 17 15 V18";
            case "Settings" -> "M3 5 H17 M7 3 V7 M3 10 H17 M13 8 V12 M3 15 H17 M9 13 V17";
            default -> "M4 10 H16 M10 4 V16";
        };
        var shape = new SVGPath(); shape.setContent(path); shape.setFill(null); shape.setStroke(Color.web("#b8d9cb")); shape.setStrokeWidth(1.5);
        var node = new StackPane(shape); node.setMinSize(22, 22); node.setPrefSize(22, 22); node.setMaxSize(22, 22); return node;
    }
}
