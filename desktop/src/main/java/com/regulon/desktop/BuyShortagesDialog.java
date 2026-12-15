package com.regulon.desktop;

import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.suppliers.domain.Supplier;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.time.LocalDate;
import java.util.*;
import static com.regulon.desktop.DesktopQueries.all;
import static com.regulon.desktop.FloorKit.*;
import static com.regulon.desktop.RegulonDesktop.*;

/**
 * Turns material shortages into draft purchase orders in one step: quantity rounded up to whole units, the last
 * supplier preselected, an expected date; one draft per supplier in its last currency and prices.
 */
final class BuyShortagesDialog {
    private final RegulonDesktop app;
    BuyShortagesDialog(RegulonDesktop app) { this.app = app; }

    /** A short material; quantities in thousandths, supplier = last supplier (nullable). */
    record Shortage(long materialId, String code, String name, MaterialUnit unit, long shortage, Long supplierId, String supplier) { }

    private record Row(Shortage shortage, CheckBox include, TextField quantity, ComboBox<Supplier> supplier) { }

    void open(List<Shortage> shortages, Runnable done) {
        if (shortages.isEmpty()) { app.showNotice("Nothing is short: open orders are covered by stock and open purchases."); return; }
        app.run(() -> all((l, o) -> app.backend().suppliers().list(app.session(), l, o)), suppliers -> {
            if (suppliers.isEmpty()) { app.showNotice("Create a supplier first (Master Data)."); return; }
            show(shortages, suppliers, done);
        });
    }

    private void show(List<Shortage> shortages, List<Supplier> suppliers, Runnable done) {
        var dialog = dialog(app, "Buy shortages");
        var create = new ButtonType("Create draft orders", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(create, ButtonType.CANCEL);
        var grid = new GridPane(); grid.setHgap(12); grid.setVgap(8);
        String[] heads = {"", "Material", "Short", "Buy", "Supplier"};
        for (int i = 0; i < heads.length; i++) grid.add(label(heads[i], "chart-head"), i, 0);
        var rows = new ArrayList<Row>();
        for (var s : shortages) {
            var include = new CheckBox(); include.setSelected(true);
            var quantity = cell(Display.quantity(Math.ceilDiv(s.shortage(), 1_000L) * 1_000L), 100);
            var supplier = new ComboBox<Supplier>(); supplier.getItems().setAll(suppliers); supplier.setConverter(converter(x -> x.code() + " · " + x.name())); supplier.setPrefWidth(240);
            suppliers.stream().filter(x -> Objects.equals(x.id(), s.supplierId())).findFirst().ifPresent(supplier::setValue);
            int r = rows.size() + 1;
            grid.add(include, 0, r); grid.add(label(s.code() + " · " + s.name(), "defect-name"), 1, r);
            grid.add(label(qty(s.shortage(), s.unit()), "plan-late"), 2, r);
            grid.add(new HBox(6, quantity, label(unit(s.unit()), "muted")) {{ setAlignment(Pos.CENTER_LEFT); }}, 3, r); grid.add(supplier, 4, r);
            rows.add(new Row(s, include, quantity, supplier));
        }
        var expected = new DatePicker(LocalDate.now().plusDays(7));
        var bulk = new ComboBox<Supplier>(); bulk.getItems().setAll(suppliers); bulk.setConverter(converter(x -> x.code() + " · " + x.name())); bulk.setPromptText("Set supplier for all without one");
        bulk.valueProperty().addListener((o, a, b) -> { if (b != null) rows.stream().filter(r -> r.supplier().getValue() == null).forEach(r -> r.supplier().setValue(b)); });
        var summary = label("", "section-title"); var error = label("", "error"); error.setWrapText(true);
        Runnable refresh = () -> {
            var chosen = rows.stream().filter(r -> r.include().isSelected()).toList();
            long suppliersCount = chosen.stream().map(r -> r.supplier().getValue()).filter(Objects::nonNull).map(Supplier::id).distinct().count();
            summary.setText(chosen.size() + " material(s) · " + suppliersCount + " draft purchase order(s)");
        };
        for (var row : rows) {
            row.include().selectedProperty().addListener((o, a, b) -> { row.quantity().setDisable(!b); row.supplier().setDisable(!b); refresh.run(); });
            row.supplier().valueProperty().addListener((o, a, b) -> refresh.run());
        }
        var cells = new TextField[rows.size()][1];
        for (int i = 0; i < rows.size(); i++) cells[i][0] = rows.get(i).quantity();
        GridKeys.install(cells, value -> value.replaceAll("[^0-9.,]", ""), () -> error.setText(""));
        refresh.run();
        var top = new HBox(10, label("Expected delivery", "field-label"), expected, bulk); top.setAlignment(Pos.CENTER_LEFT);
        var content = new VBox(12, top, new ScrollPane(grid) {{ setFitToWidth(true); setPrefViewportHeight(Math.min(420, 60 + 44 * rows.size())); getStyleClass().add("card-scroll"); }},
                summary, hint("One draft purchase order is created per supplier, in the supplier's last currency with the last prices where known. "
                        + "Review and place them under Purchasing."), error);
        content.setStyle("-fx-padding: 20;"); content.setPrefWidth(860);
        dialog.getDialogPane().setContent(content);

        record Built(Map<Long, Long> quantities, Map<Long, Long> suppliers, LocalDate expected) { }
        Built[] built = {null};
        dialog.getDialogPane().lookupButton(create).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            try {
                var quantities = new LinkedHashMap<Long, Long>(); var bySupplier = new LinkedHashMap<Long, Long>();
                for (var row : rows) {
                    if (!row.include().isSelected()) continue;
                    Long q = Display.thousandths(row.quantity().getText());
                    if (q == null) throw new IllegalArgumentException(row.shortage().code() + ": enter the quantity to buy.");
                    if (row.shortage().unit() == MaterialUnit.PIECE && q % 1_000 != 0) throw new IllegalArgumentException(row.shortage().code() + ": pieces are whole units.");
                    if (row.supplier().getValue() == null) throw new IllegalArgumentException(row.shortage().code() + ": choose a supplier.");
                    quantities.put(row.shortage().materialId(), q); bySupplier.put(row.shortage().materialId(), row.supplier().getValue().id());
                }
                if (quantities.isEmpty()) throw new IllegalArgumentException("Tick at least one material.");
                built[0] = new Built(quantities, bySupplier, expected.getValue());
            } catch (IllegalArgumentException invalid) { error.setText(invalid.getMessage()); event.consume(); }
        });
        if (dialog.showAndWait().orElse(null) != create) return;
        var input = built[0];
        app.run(() -> app.backend().purchasing().createFromSuggestions(app.session(), input.quantities(), input.suppliers(), input.expected()), orders -> {
            app.showNotice(orders.size() + " draft purchase order(s) created: " + String.join(", ", orders.stream().map(o -> o.orderNumber()).toList()) + ". Place them under Purchasing.");
            done.run();
        });
    }
}
