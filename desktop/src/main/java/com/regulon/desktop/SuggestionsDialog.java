package com.regulon.desktop;

import com.regulon.purchasing.domain.PurchaseSuggestion;
import com.regulon.suppliers.domain.Supplier;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.time.LocalDate;
import java.util.*;
import static com.regulon.desktop.DesktopQueries.all;
import static com.regulon.desktop.RegulonDesktop.*;

/** Reviews purchase suggestions and turns the ticked ones into draft purchase orders, one per supplier. */
final class SuggestionsDialog {
    private final RegulonDesktop app;
    SuggestionsDialog(RegulonDesktop app) { this.app = app; }

    private record Setup(List<PurchaseSuggestion> suggestions, List<Supplier> suppliers) { }

    void open(Runnable done) {
        var b = app.backend(); var s = app.session();
        app.run(() -> new Setup(b.purchasing().suggestions(s), all((l, o) -> b.suppliers().list(s, l, o))), setup -> {
            if (setup.suggestions().isEmpty()) { app.showNotice("Stock and open purchase orders cover all planned production."); return; }
            show(setup, done);
        });
    }

    private final class Row {
        final PurchaseSuggestion suggestion; final CheckBox use = new CheckBox(); final TextField quantity = new TextField(); final ComboBox<Supplier> supplier = new ComboBox<>();
        Row(PurchaseSuggestion suggestion) { this.suggestion = suggestion; }
    }

    private void show(Setup setup, Runnable done) {
        var dialog = new Dialog<ButtonType>(); dialog.initOwner(app.window()); dialog.setTitle("Purchase suggestions");
        dialog.getDialogPane().getStylesheets().add(getClass().getResource("regulon.css").toExternalForm());
        var create = new ButtonType("Create orders", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(create, ButtonType.CANCEL);
        var grid = new GridPane(); grid.setHgap(12); grid.setVgap(8);
        String[] heads = {"", "Material", "Needed", "In stock", "On order", "Short", "Buy", "Supplier", "Last price"};
        for (int i = 0; i < heads.length; i++) { var head = label(heads[i], "chart-head"); head.setMinWidth(Region.USE_PREF_SIZE); grid.add(head, i, 0); }
        var rows = new ArrayList<Row>(); int r = 1;
        for (var s : setup.suggestions()) {
            var row = new Row(s); row.use.setSelected(true);
            row.quantity.setText(Display.quantity(s.suggested())); row.quantity.setPrefWidth(90); row.quantity.setAlignment(Pos.CENTER_RIGHT);
            row.supplier.getItems().setAll(setup.suppliers()); row.supplier.setConverter(converter(x -> x.code() + " · " + x.name())); row.supplier.setPrefWidth(230);
            row.supplier.setPromptText("Choose…");
            if (s.supplierId() != null) setup.suppliers().stream().filter(x -> x.id() == s.supplierId()).findFirst().ifPresent(row.supplier::setValue);
            String unit = PurchaseOrderDialog.unitName(s.unit());
            grid.add(row.use, 0, r); grid.add(label(s.code() + " · " + s.name(), "defect-name"), 1, r);
            grid.add(label(Display.quantity(s.needed()), "muted"), 2, r); grid.add(label(Display.quantity(s.available()), "muted"), 3, r);
            grid.add(label(Display.quantity(s.onOrder()), "muted"), 4, r); grid.add(label(Display.quantity(s.shortage()), "grid-total"), 5, r);
            grid.add(new HBox(6, row.quantity, label(unit, "form-hint")), 6, r); grid.add(row.supplier, 7, r);
            grid.add(label(s.lastPriceMinor() == null ? "—" : Display.money(s.lastPriceMinor(), s.currency()) + " / " + unit, "form-hint"), 8, r++);
            rows.add(row);
        }
        var expected = new DatePicker(LocalDate.now().plusDays(14)); expected.setEditable(false);
        var error = label("", "error"); error.setWrapText(true);
        var content = new VBox(12, label("Open production needs more than company stock and open purchase orders (drafts included) cover.", "muted"),
                new ScrollPane(grid) {{ setFitToWidth(true); setPrefViewportHeight(Math.min(380, 50 + 44 * rows.size())); getStyleClass().add("card-scroll"); }},
                new HBox(10, label("Expected delivery", "field-label"), expected),
                label("One draft purchase order is created per supplier, in its last currency with the last price where it matches. Review and place them from the list.", "form-hint"), error);
        content.setStyle("-fx-padding: 20;"); content.setPrefWidth(1040);
        dialog.getDialogPane().setContent(content); dialog.setResizable(true);
        var builtQuantities = new java.util.concurrent.atomic.AtomicReference<Map<Long, Long>>();
        var builtSuppliers = new java.util.concurrent.atomic.AtomicReference<Map<Long, Long>>();
        dialog.getDialogPane().lookupButton(create).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            try {
                var quantities = new LinkedHashMap<Long, Long>(); var suppliers = new LinkedHashMap<Long, Long>();
                for (var row : rows) {
                    if (!row.use.isSelected()) continue;
                    Long q = Display.thousandths(row.quantity.getText());
                    if (q == null) throw new IllegalArgumentException("Enter the quantity to buy for " + row.suggestion.code() + ".");
                    if (row.supplier.getValue() == null) throw new IllegalArgumentException("Choose a supplier for " + row.suggestion.code() + ".");
                    quantities.put(row.suggestion.materialId(), q); suppliers.put(row.suggestion.materialId(), row.supplier.getValue().id());
                }
                if (quantities.isEmpty()) throw new IllegalArgumentException("Tick at least one material.");
                builtQuantities.set(quantities); builtSuppliers.set(suppliers);
            } catch (RuntimeException invalid) { error.setText(invalid.getMessage()); event.consume(); }
        });
        if (dialog.showAndWait().orElse(null) != create) return;
        var date = expected.getValue();
        app.run(() -> app.backend().purchasing().createFromSuggestions(app.session(), builtQuantities.get(), builtSuppliers.get(), date), orders -> {
            app.showNotice(orders.size() + " draft purchase order(s): " + String.join(", ", orders.stream().map(o -> o.orderNumber()).toList()) + ".");
            done.run();
        });
    }
}
