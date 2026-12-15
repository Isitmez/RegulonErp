package com.regulon.desktop;

import com.regulon.cutting.domain.LayGroup;
import com.regulon.cutting.domain.LayInput;
import com.regulon.cutting.domain.LayMath;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.math.BigDecimal;
import java.util.*;
import static com.regulon.desktop.FloorKit.*;
import static com.regulon.desktop.RegulonDesktop.*;

/**
 * Plans a cutting lay: size ratio per ply in a grid, plies, marker length and end allowance, with live pieces per
 * size, fabric needed against the recipe and stock. "Suggest" fills the ratio and plies that cut the most open pieces;
 * the marker length follows the ratio from the recipe until the user types their own (e.g. from the CAD marker).
 */
final class LayDialog {
    private final RegulonDesktop app;
    LayDialog(RegulonDesktop app) { this.app = app; }

    void open(LayGroup group, Runnable done) {
        var sizes = group.sizes(); int n = sizes.size();
        var fabric = group.fabric();
        var dialog = dialog(app, "Plan lay - " + group.orderNumber() + " · " + group.productCode() + " · " + Display.title(group.colour()));
        var create = new ButtonType("Create lay & reserve", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(create, ButtonType.CANCEL);

        var ratio = new TextField[n]; var pieces = new Label[n]; var left = new Label[n];
        var grid = new GridPane(); grid.setHgap(10); grid.setVgap(8);
        grid.add(label("Size", "chart-head"), 0, 0); grid.add(label("Open", "chart-head"), 0, 1); grid.add(label("Ratio / ply", "chart-head"), 0, 2);
        grid.add(label("Pieces", "chart-head"), 0, 3); grid.add(label("Left after", "chart-head"), 0, 4);
        for (int i = 0; i < n; i++) {
            var size = sizes.get(i);
            var head = label(size.size(), "grid-total"); head.setMinWidth(70); head.setAlignment(Pos.CENTER); head.setMaxWidth(Double.MAX_VALUE);
            grid.add(head, i + 1, 0);
            grid.add(centered(label(Display.number(size.open()), "muted")), i + 1, 1);
            ratio[i] = cell("0", 70); ratio[i].setAlignment(Pos.CENTER); ratio[i].setId("lay-ratio-" + size.size());
            grid.add(ratio[i], i + 1, 2);
            pieces[i] = label("0", "grid-total"); grid.add(centered(pieces[i]), i + 1, 3);
            left[i] = label("", "muted"); grid.add(centered(left[i]), i + 1, 4);
        }
        grid.add(label("Total", "chart-head"), n + 1, 0);
        var totalGarments = label("0", "grid-grand"); var totalPieces = label("0", "grid-grand");
        grid.add(centered(totalGarments), n + 1, 2); grid.add(centered(totalPieces), n + 1, 3);

        var plies = cell("", 80); plies.setId("lay-plies");
        var marker = cell("", 90); marker.setId("lay-marker");
        var end = cell("2", 70); var allowance = cell("3", 70); var maxPlies = cell("100", 70);
        var inputs = new FlowPane(16, 10,
                field("Plies", plies), field("Marker length (m)", marker), field("End allowance per ply (cm)", end),
                field("Allowance, other fabrics (%)", allowance), field("Max plies (for Suggest)", maxPlies));

        var fabricLine = label("", "section-title"); var recipeLine = label("", "muted"); var stockLine = label("", "muted"); var perPiece = label("", "muted");
        var error = label("", "error"); error.setWrapText(true);
        String[] autoMarker = {""};

        Runnable refresh = () -> {
            error.setText("");
            long ply = whole(plies); invalid(plies, ply < 0);
            long garments = 0, total = 0, recipe = 0; boolean over = false;
            var ratios = new LinkedHashMap<Long, Integer>(); var perPieceMap = new LinkedHashMap<Long, Long>();
            for (int i = 0; i < n; i++) {
                long r = whole(ratio[i]); invalid(ratio[i], r < 0 || r > 50);
                long count = Math.max(0, r) * Math.max(0, ply);
                boolean tooMany = count > sizes.get(i).open(); over |= tooMany;
                pieces[i].setText(Display.number(count)); pieces[i].getStyleClass().removeAll("plan-late"); if (tooMany) pieces[i].getStyleClass().add("plan-late");
                left[i].setText(tooMany ? "over by " + Display.number(count - sizes.get(i).open()) : Display.number(sizes.get(i).open() - count));
                garments += Math.max(0, r); total += count; recipe += count * sizes.get(i).fabricPerPiece();
                if (r > 0) ratios.put(sizes.get(i).productionId(), (int) r);
                perPieceMap.put(sizes.get(i).productionId(), fabric == null ? 0 : fabric.toMetres(sizes.get(i).fabricPerPiece()));
            }
            totalGarments.setText(Long.toString(garments)); totalPieces.setText(Display.number(total));
            // The marker follows the ratio until the user types their own length.
            long estimate = LayMath.estimateMarkerMm(ratios, perPieceMap);
            if (fabric != null && marker.getText().equals(autoMarker[0]) && estimate > 0) {
                autoMarker[0] = Display.quantity(estimate); marker.setText(autoMarker[0]);
            }
            if (fabric == null) { fabricLine.setText(Display.number(total) + " pieces · the recipe has no metre or kilogram fabric"); recipeLine.setText(""); stockLine.setText(""); perPiece.setText(""); return; }
            Long markerMm; int endMm;
            try { markerMm = marker.getText().isBlank() ? null : Display.thousandths(marker.getText()); endMm = centimetres(end.getText()); invalid(marker, false); invalid(end, false); }
            catch (IllegalArgumentException bad) { invalid(marker, true); fabricLine.setText("Enter the marker length in metres, e.g. 2.84"); return; }
            if (!fabric.convertible()) {
                fabricLine.setText(Display.number(total) + " pieces · " + fabric.code() + " is weighed in kilograms");
                recipeLine.setText("Add width and g/m² to the fabric card to turn the marker into kilograms; until then the recipe quantity plus the allowance is reserved.");
                stockLine.setText("In stock " + qty(group.fabricAvailable(), fabric.unit())); perPiece.setText(""); return;
            }
            if (markerMm == null || ply <= 0) { fabricLine.setText(Display.number(total) + " pieces"); recipeLine.setText("Enter plies and the marker length to see the fabric."); stockLine.setText(""); perPiece.setText(""); return; }
            long metres = LayMath.fabricMetres(markerMm.intValue(), endMm, (int) ply);
            long needed = fabric.fromMetres(metres);
            fabricLine.setText(Display.number(total) + " pieces · fabric " + qty(needed, fabric.unit())
                    + (fabric.unit() == com.regulon.inventory.domain.MaterialUnit.KILOGRAM ? "  (" + Display.quantity(metres) + " m)" : ""));
            long diff = needed - recipe;
            recipeLine.setText(recipe == 0 ? "" : diff >= 0
                    ? "Recipe " + qty(recipe, fabric.unit()) + " · marker uses " + qty(diff, fabric.unit()) + " more (" + Display.margin((int) Math.round(diff * 10_000.0 / recipe)) + ")"
                    : "Marker uses " + qty(-diff, fabric.unit()) + " less than the recipe (" + qty(recipe, fabric.unit()) + "); the recipe quantity is reserved and booked.");
            long reserve = Math.max(needed, recipe);
            stockLine.setText("In stock " + qty(group.fabricAvailable(), fabric.unit()) + (reserve > group.fabricAvailable()
                    ? "  ·  short by " + qty(reserve - group.fabricAvailable(), fabric.unit()) + " — the lay is created and the rest reserved later" : "  ·  enough"));
            stockLine.getStyleClass().removeAll("plan-late", "plan-ok"); stockLine.getStyleClass().add(reserve > group.fabricAvailable() ? "plan-late" : "plan-ok");
            perPiece.setText(garments == 0 ? "" : "Marker per garment " + Display.quantity(Math.round(markerMm / (double) garments)) + " m");
            if (over) error.setText("A size gets more pieces than are open; lower its ratio or the plies.");
        };

        Runnable suggest = () -> {
            var open = new LinkedHashMap<Long, Long>();
            for (var size : sizes) open.put(size.productionId(), size.open());
            long max = whole(maxPlies);
            var best = LayMath.suggest(open, (int) Math.max(1, Math.min(500, max <= 0 ? 100 : max)), LayMath.DEFAULT_MAX_GARMENTS);
            if (best.pieces() == 0) { error.setText("Nothing to suggest: no open pieces."); return; }
            for (int i = 0; i < n; i++) ratio[i].setText(Integer.toString(best.ratios().getOrDefault(sizes.get(i).productionId(), 0)));
            plies.setText(Integer.toString(best.plies()));
            marker.setText(autoMarker[0]); // keep following the ratio
            refresh.run();
        };
        var suggestButton = button("Suggest ratio", "secondary", suggest); suggestButton.setId("lay-suggest");
        var estimateButton = button("Marker from recipe", "secondary", () -> { autoMarker[0] = marker.getText(); refresh.run(); });
        estimateButton.setDisable(fabric == null);

        var cells = new TextField[1][n]; cells[0] = ratio;
        GridKeys.install(cells, GridKeys::digits, refresh);
        for (var f : List.of(plies, marker, end, allowance)) f.textProperty().addListener((o, a, b) -> refresh.run());

        var facts = new FlowPane(6, 6, label(group.customer(), "spec-chip"), label("Due " + date(group.due()), "spec-chip"));
        if (fabric != null) {
            facts.getChildren().add(label(fabric.code() + " · " + fabric.name(), "spec-chip"));
            if (fabric.widthMm() != null) facts.getChildren().add(label("Width " + Display.quantity(fabric.widthMm() * 100L) + " cm", "spec-chip"));
            if (fabric.gsm() != null) facts.getChildren().add(label(fabric.gsm() + " g/m²", "spec-chip"));
        }
        var content = new VBox(12, facts, new HBox(8, suggestButton, estimateButton), new ScrollPane(grid) {{ setFitToWidth(true); setPrefViewportHeight(196); getStyleClass().add("card-scroll"); }},
                inputs, fabricLine, recipeLine, stockLine, perPiece,
                hint("Ratio = garments of each size in one marker; pieces = ratio × plies. Enter and arrow keys move between sizes; Ctrl+V pastes a ratio row from Excel. "
                        + "Creating the lay starts planned work orders, makes one cutting batch per size and reserves the fabric for the marker."), error);
        content.setStyle("-fx-padding: 20;"); content.setPrefWidth(Math.max(760, 220 + 90 * n));
        dialog.getDialogPane().setContent(content);
        suggest.run();
        Platform.runLater(() -> ratio[0].requestFocus());

        LayInput[] built = {null};
        dialog.getDialogPane().lookupButton(create).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            try {
                long ply = whole(plies);
                if (ply <= 0) throw new IllegalArgumentException("Enter the number of plies.");
                var ratios = new LinkedHashMap<Long, Integer>();
                for (int i = 0; i < n; i++) {
                    long r = whole(ratio[i]);
                    if (r < 0 || r > 50) throw new IllegalArgumentException("Size " + sizes.get(i).size() + ": the ratio must be 0 to 50.");
                    if (r * ply > sizes.get(i).open()) throw new IllegalArgumentException("Size " + sizes.get(i).size() + ": " + Display.number(r * ply) + " pieces but only " + Display.number(sizes.get(i).open()) + " are open.");
                    if (r > 0) ratios.put(sizes.get(i).productionId(), (int) r);
                }
                if (ratios.isEmpty()) throw new IllegalArgumentException("Give at least one size a ratio.");
                Long markerMm = Display.thousandths(marker.getText());
                if (markerMm == null) throw new IllegalArgumentException("Enter the marker length in metres.");
                Integer bp = Display.basisPoints(allowance.getText(), false);
                built[0] = new LayInput(null, markerMm.intValue(), (int) ply, centimetres(end.getText()), bp == null ? 0 : bp, ratios);
            } catch (RuntimeException invalid) { error.setText(invalid.getMessage() == null ? "Check the values." : invalid.getMessage()); event.consume(); }
        });
        if (dialog.showAndWait().orElse(null) != create) return;
        var input = built[0];
        var screens = new CuttingScreens(app);
        app.run(() -> { var result = app.backend().lays().create(app.session(), input); return Map.entry(result.lay().layNumber(), screens.shortageText(result.shortages())); },
                r -> { app.showNotice(r.getValue().isEmpty() ? r.getKey() + " created; all material is reserved." : r.getKey() + " created. Short: " + r.getValue() + " — receive it, then use Reserve missing."); done.run(); });
    }

    /** Centimetres with up to one decimal as millimetres; blank = 0. */
    private static int centimetres(String text) {
        String value = text == null ? "" : text.strip();
        if (value.isEmpty()) return 0;
        if (!value.matches("[0-9]{1,3}([.,][0-9])?")) throw new IllegalArgumentException("Enter the end allowance in centimetres, e.g. 2 or 2.5.");
        return new BigDecimal(value.replace(',', '.')).movePointRight(1).intValueExact();
    }

    private static StackPane centered(Label label) { var pane = new StackPane(label); pane.setMinWidth(70); return pane; }
}
