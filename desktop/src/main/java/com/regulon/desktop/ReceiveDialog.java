package com.regulon.desktop;

import com.regulon.common.domain.RegulonException;
import com.regulon.inventory.domain.Material;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.inventory.domain.Warehouse;
import com.regulon.purchasing.domain.PurchaseOrder;
import com.regulon.purchasing.domain.PurchaseOrderLine;
import com.regulon.purchasing.domain.ReceiptLineInput;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.math.BigDecimal;
import java.util.*;
import static com.regulon.desktop.DesktopQueries.all;
import static com.regulon.desktop.RegulonDesktop.*;

/**
 * Goods receipt in one dialog: the open quantity of every line pre-filled, a lot code suggested, and fabric split into
 * rolls by count ("3") or by measured lengths ("52.3; 48.1; 49.6"), all posted in one transaction.
 */
final class ReceiveDialog {
    private final RegulonDesktop app;
    ReceiveDialog(RegulonDesktop app) { this.app = app; }

    private record Setup(PurchaseOrder order, Map<Long, Material> materials, List<Warehouse> warehouses) { }

    void open(long orderId, Runnable done) {
        var b = app.backend(); var s = app.session();
        app.run(() -> {
            var order = b.purchasing().get(s, orderId);
            var materials = new HashMap<Long, Material>();
            for (var line : order.lines()) materials.computeIfAbsent(line.materialId(), id -> b.materials().get(s, id));
            var owners = b.warehouses().owners(s);
            return new Setup(order, materials, all((l, o) -> b.warehouses().list(s, l, o)).stream().filter(w -> !owners.containsKey(w.id())).toList());
        }, setup -> show(setup, done));
    }

    private final class Row {
        final PurchaseOrderLine line; final Material material; final TextField quantity = new TextField(), lot = new TextField(), shade = new TextField(), rolls = new TextField();
        Row(PurchaseOrderLine line, Material material) { this.line = line; this.material = material; }
        long open() { return line.quantity() - line.receivedQuantity(); }
    }

    private void show(Setup setup, Runnable done) {
        var order = setup.order();
        var dialog = new Dialog<ButtonType>(); dialog.initOwner(app.window()); dialog.setTitle("Receive goods - " + order.orderNumber());
        dialog.getDialogPane().getStylesheets().add(getClass().getResource("regulon.css").toExternalForm());
        var save = new ButtonType("Receive", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(save, ButtonType.CANCEL);
        var warehouse = new ComboBox<Warehouse>(); warehouse.getItems().setAll(setup.warehouses()); warehouse.setConverter(converter(w -> w.code() + " · " + w.name()));
        if (!setup.warehouses().isEmpty()) warehouse.setValue(setup.warehouses().getFirst());
        var grid = new GridPane(); grid.setHgap(10); grid.setVgap(8);
        String[] heads = {"Material", "Ordered", "Received", "Open", "Receive now", "Lot", "Shade", "Rolls (count or lengths)"};
        for (int i = 0; i < heads.length; i++) { var head = label(heads[i], "chart-head"); head.setMinWidth(Region.USE_PREF_SIZE); grid.add(head, i, 0); }
        var rows = new ArrayList<Row>(); int r = 1;
        for (var line : order.lines()) {
            if (line.receivedQuantity() >= line.quantity()) continue;
            var row = new Row(line, setup.materials().get(line.materialId()));
            row.quantity.setText(Display.quantity(row.open())); row.quantity.setPrefWidth(90); row.quantity.setAlignment(Pos.CENTER_RIGHT);
            row.lot.setText(order.orderNumber() + "-L" + (rows.size() + 1)); row.lot.setPrefWidth(130);
            row.shade.setPromptText("optional"); row.shade.setPrefWidth(90);
            boolean pieces = row.material.unit() == MaterialUnit.PIECE;
            row.rolls.setText(pieces ? "" : "1"); row.rolls.setPromptText(pieces ? "—" : "e.g. 3"); row.rolls.setPrefWidth(190); row.rolls.setDisable(pieces);
            grid.add(label(row.material.code() + " · " + row.material.name(), "defect-name"), 0, r);
            grid.add(label(Display.quantity(line.quantity()), "muted"), 1, r); grid.add(label(Display.quantity(line.receivedQuantity()), "muted"), 2, r);
            grid.add(label(Display.quantity(row.open()) + " " + unit(row.material.unit()), "grid-total"), 3, r);
            grid.add(row.quantity, 4, r); grid.add(row.lot, 5, r); grid.add(row.shade, 6, r); grid.add(row.rolls, 7, r++);
            rows.add(row);
        }
        var summary = label("", "section-title"); var error = label("", "error"); error.setWrapText(true);
        Runnable refresh = () -> {
            int lines = 0, rollCount = 0;
            for (var row : rows) {
                try { var split = split(row); if (!split.isEmpty()) { lines++; rollCount += split.size(); } } catch (IllegalArgumentException ignored) { /* shown on save */ }
            }
            summary.setText(lines + " line(s) · " + rollCount + " roll(s) / lot(s)");
        };
        for (var row : rows) { row.quantity.textProperty().addListener((o, a, b) -> refresh.run()); row.rolls.textProperty().addListener((o, a, b) -> {
            refresh.run(); if (row.rolls.getText().contains(";")) try { row.quantity.setText(Display.quantity(split(row).stream().mapToLong(Long::longValue).sum())); } catch (IllegalArgumentException ignored) { /* incomplete */ } }); }
        var all = button("Receive everything open", "secondary", () -> rows.forEach(row -> row.quantity.setText(Display.quantity(row.open()))));
        var none = button("Clear", "secondary", () -> rows.forEach(row -> row.quantity.setText("")));
        var content = new VBox(12, new HBox(10, label("Warehouse", "field-label"), warehouse), grid, new HBox(8, all, none), summary,
                label("Rolls: a count splits the quantity evenly (R01, R02 …); measured lengths separated by ; are used as they are and set the quantity. "
                        + "Each roll becomes its own stock lot, so cutting can trace it. The shade (e.g. the supplier's dye-lot shade) stays with the lot; "
                        + "one customer order is cut from one shade unless a mixed shade is approved.", "form-hint"), error);
        ((Label) content.getChildren().get(4)).setWrapText(true);
        content.setStyle("-fx-padding: 20;"); content.setPrefWidth(1000);
        dialog.getDialogPane().setContent(new ScrollPane(content) {{ setFitToWidth(true); setPrefViewportHeight(Math.min(560, 220 + 44 * rows.size())); }});
        dialog.setResizable(true);
        refresh.run();

        var built = new java.util.concurrent.atomic.AtomicReference<List<ReceiptLineInput>>();
        dialog.getDialogPane().lookupButton(save).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            try {
                if (warehouse.getValue() == null) throw new IllegalArgumentException("Choose the receiving warehouse.");
                var inputs = new ArrayList<ReceiptLineInput>();
                for (var row : rows) {
                    var split = split(row);
                    long total = split.stream().mapToLong(Long::longValue).sum();
                    if (total > row.open()) throw new IllegalArgumentException(row.material.code() + ": only " + Display.quantity(row.open()) + " is still open.");
                    for (int i = 0; i < split.size(); i++)
                        inputs.add(new ReceiptLineInput(row.line.id(), row.lot.getText(), split.size() == 1 && row.material.unit() == MaterialUnit.PIECE ? "" : String.format(Locale.ROOT, "R%02d", i + 1), split.get(i), row.shade.getText()));
                }
                if (inputs.isEmpty()) throw new IllegalArgumentException("Enter what was received.");
                built.set(inputs);
            } catch (RegulonException | IllegalArgumentException invalid) { error.setText(invalid.getMessage()); event.consume(); }
        });
        if (dialog.showAndWait().orElse(null) != save) return;
        var inputs = built.get(); long target = warehouse.getValue().id();
        app.run(() -> app.backend().purchasing().receiveMany(app.session(), order.id(), UUID.randomUUID().toString(), target, inputs),
                receipts -> { app.showNotice(inputs.size() + " roll(s) / lot(s) received into stock for " + order.orderNumber() + "."); done.run(); });
    }

    /** Quantities (thousandths) per roll: empty when nothing is received, evenly split for a count, as given for lengths. */
    private static List<Long> split(Row row) {
        Long total = row.quantity.getText().isBlank() ? null : Display.thousandths(row.quantity.getText());
        String rolls = row.rolls.getText().strip();
        if (rolls.contains(";")) {
            var lengths = new ArrayList<Long>();
            for (var part : rolls.split(";")) if (!part.isBlank()) lengths.add(Display.thousandths(part));
            return lengths;
        }
        if (total == null) return List.of();
        int count = rolls.isEmpty() ? 1 : Integer.parseInt(rolls.matches("[0-9]{1,3}") ? rolls : "1");
        if (row.material.unit() == MaterialUnit.PIECE || count <= 1) return List.of(total);
        var result = new ArrayList<Long>();
        long each = BigDecimal.valueOf(total).divide(BigDecimal.valueOf(count), 0, java.math.RoundingMode.DOWN).longValueExact();
        for (int i = 0; i < count; i++) result.add(i == count - 1 ? total - each * (count - 1) : each);
        return result;
    }

    private static String unit(MaterialUnit unit) { return switch (unit) { case METER -> "m"; case KILOGRAM -> "kg"; case PIECE -> "pcs"; }; }
}
