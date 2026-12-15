package com.regulon.desktop;

import com.regulon.common.domain.RegulonException;
import com.regulon.inventory.domain.Material;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.numbering.DocumentType;
import com.regulon.pricing.domain.Currency;
import com.regulon.pricing.domain.Money;
import com.regulon.purchasing.domain.LastPrice;
import com.regulon.purchasing.domain.PurchaseLineInput;
import com.regulon.suppliers.domain.Supplier;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.input.Clipboard;
import javafx.scene.layout.*;
import java.time.LocalDate;
import java.util.*;
import static com.regulon.desktop.DesktopQueries.all;
import static com.regulon.desktop.RegulonDesktop.*;

/**
 * New purchase order in one dialog: supplier (its last currency and prices are filled in), expected date, lines with
 * live totals in the order currency and TRY, Excel paste, and the option to place the order immediately.
 */
final class PurchaseOrderDialog {
    private final RegulonDesktop app;
    PurchaseOrderDialog(RegulonDesktop app) { this.app = app; }

    private record Setup(List<Supplier> suppliers, List<Currency> currencies, List<Material> materials, Map<String, Long> rates, String number) { }
    private record SupplierTerms(Optional<String> currency, Map<Long, LastPrice> prices) { }

    void open(Runnable done) {
        var b = app.backend(); var s = app.session();
        app.run(() -> new Setup(all((l, o) -> b.suppliers().list(s, l, o)), b.currencies().currencies(s), all((l, o) -> b.materials().list(s, l, o)),
                b.currencies().todaysRates(s), b.numbering().next(s, DocumentType.PURCHASE)), setup -> {
            if (setup.suppliers().isEmpty()) { app.showNotice("Add a supplier first (Master Data → Suppliers)."); return; }
            show(setup, done);
        });
    }

    private final class Row {
        final ComboBox<Material> material = new ComboBox<>(); final TextField quantity = new TextField(); final TextField price = new TextField();
        final Label unit = label("", "form-hint"), total = label("—", "grid-total"); HBox node; boolean priceTouched;
    }

    private void show(Setup setup, Runnable done) {
        var dialog = new Dialog<ButtonType>(); dialog.initOwner(app.window()); dialog.setTitle("New purchase order");
        dialog.getDialogPane().getStylesheets().add(getClass().getResource("regulon.css").toExternalForm());
        var save = new ButtonType("Save order", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(save, ButtonType.CANCEL);

        var supplier = new ComboBox<Supplier>(); supplier.getItems().setAll(setup.suppliers()); supplier.setConverter(converter(x -> x.code() + " · " + x.name()));
        supplier.setPromptText("Choose a supplier…"); supplier.setPrefWidth(300); supplier.setId("po-supplier");
        var currency = new ComboBox<Currency>(); currency.getItems().setAll(setup.currencies()); currency.setConverter(converter(c -> c.code() + " · " + c.name()));
        currency.setValue(setup.currencies().getFirst());
        var expected = new DatePicker(LocalDate.now().plusDays(14)); expected.setEditable(false);
        var number = new TextField(setup.number()); number.setPrefWidth(120);
        var place = new CheckBox("Place the order now (locks today's exchange rate)");
        var rows = new ArrayList<Row>(); var rowBox = new VBox(6);
        var totalLabel = label("", "section-title"); var rateLabel = label("", "form-hint");
        var error = label("", "error"); error.setWrapText(true);
        SupplierTerms[] terms = {new SupplierTerms(Optional.empty(), Map.of())};

        Runnable refresh = () -> {
            long total = 0; String code = currency.getValue().code();
            for (var row : rows) {
                var m = row.material.getValue(); Long q = quantity(row.quantity.getText()); Long p = price(row.price.getText());
                row.unit.setText(m == null ? "" : "per " + unitName(m.unit()));
                if (m != null && q != null && p != null) { long line = Money.lineTotal(q, p); total += line; row.total.setText(Display.money(line, code)); } else row.total.setText("—");
            }
            totalLabel.setText(rows.size() + " line(s)  ·  " + Display.money(total, code));
            Long rate = code.equals(Money.BASE) ? Long.valueOf(Money.RATE_SCALE) : setup.rates().get(code);
            rateLabel.setText(code.equals(Money.BASE) ? "" : rate == null ? "No " + code + " rate for today: add one before placing the order." : "≈ " + Display.lira(Money.toBase(total, rate)) + " at today's rate (1 " + code + " = ₺" + Display.rate(rate) + ")");
        };
        Runnable fillPrices = () -> {
            for (var row : rows) {
                if (row.priceTouched || row.material.getValue() == null) continue;
                var last = terms[0].prices().get(row.material.getValue().id());
                row.price.setText(last != null && last.currency().equals(currency.getValue().code()) ? Display.amountText(last.unitPriceMinor()) : "");
                row.priceTouched = false;
            }
            refresh.run();
        };
        java.util.function.Function<Material, Row> addRow = m -> {
            var row = new Row();
            row.material.getItems().setAll(setup.materials()); row.material.setConverter(converter(x -> x.code() + " · " + x.name())); row.material.setPrefWidth(310);
            row.material.setPromptText("Material…");
            row.quantity.setPrefWidth(90); row.quantity.setPromptText("qty"); row.quantity.setAlignment(Pos.CENTER_RIGHT);
            row.price.setPrefWidth(90); row.price.setPromptText("price"); row.price.setAlignment(Pos.CENTER_RIGHT);
            row.unit.setMinWidth(90); row.total.setMinWidth(110); row.total.setAlignment(Pos.CENTER_RIGHT);
            var remove = new Button("✕"); remove.getStyleClass().add("secondary"); remove.setStyle("-fx-min-width: 32px; -fx-pref-width: 32px; -fx-padding: 5 0 5 0;");
            row.node = new HBox(8, row.material, row.quantity, row.unit, row.price, row.total, remove); row.node.setAlignment(Pos.CENTER_LEFT);
            remove.setOnAction(e -> { rows.remove(row); rowBox.getChildren().remove(row.node); refresh.run(); });
            row.material.valueProperty().addListener((o, a, b) -> { row.priceTouched = false; fillPrices.run(); });
            row.quantity.textProperty().addListener((o, a, b) -> refresh.run());
            row.price.textProperty().addListener((o, a, b) -> { if (row.price.isFocused()) row.priceTouched = true; refresh.run(); });
            if (m != null) row.material.setValue(m);
            rows.add(row); rowBox.getChildren().add(row.node);
            return row;
        };
        supplier.valueProperty().addListener((o, a, chosen) -> {
            if (chosen == null) return;
            app.run(() -> new SupplierTerms(app.backend().purchasing().lastCurrency(app.session(), chosen.id()), app.backend().purchasing().lastPrices(app.session(), chosen.id())), t -> {
                terms[0] = t;
                t.currency().flatMap(code -> setup.currencies().stream().filter(c -> c.code().equals(code)).findFirst()).ifPresent(currency::setValue);
                fillPrices.run();
            });
        });
        currency.valueProperty().addListener((o, a, b) -> fillPrices.run());
        var add = button("+ Line", "secondary", () -> { var row = addRow.apply(null); Platform.runLater(row.material::requestFocus); });
        var paste = button("Paste from Excel", "secondary", () -> {
            var clip = Clipboard.getSystemClipboard(); int added = 0;
            if (clip.hasString()) for (var line : clip.getString().replace("\r", "").split("\n")) {
                var parts = line.split("\t"); if (parts.length < 2) continue;
                var m = setup.materials().stream().filter(x -> x.code().equalsIgnoreCase(parts[0].strip())).findFirst();
                if (m.isEmpty()) continue;
                var row = rows.stream().filter(r -> r.material.getValue() == null).findFirst().orElseGet(() -> addRow.apply(null));
                row.material.setValue(m.get()); row.quantity.setText(parts[1].strip());
                if (parts.length >= 3 && !parts[2].isBlank()) { row.price.setText(parts[2].strip()); row.priceTouched = true; }
                added++;
            }
            error.setText(added == 0 ? "Copy rows from Excel first: material code, quantity and (optionally) unit price." : "");
            refresh.run();
        });
        addRow.apply(null);

        var head = new GridPane(); head.setHgap(10); head.setVgap(8);
        head.add(caption("Supplier"), 0, 0); head.add(supplier, 1, 0); head.add(caption("Currency"), 2, 0); head.add(currency, 3, 0);
        head.add(caption("Expected delivery"), 0, 1); head.add(expected, 1, 1); head.add(caption("Order number"), 2, 1); head.add(number, 3, 1);
        var lineHead = new HBox(8, fixed("Material", 310), fixed("Quantity", 90), fixed("", 90), fixed("Unit price", 90), fixed("Line total", 110));
        var content = new VBox(12, head, label("LINES", "eyebrow"), lineHead, new ScrollPane(rowBox) {{ setFitToWidth(true); setPrefViewportHeight(240); getStyleClass().add("card-scroll"); }},
                new HBox(8, add, paste), totalLabel, rateLabel, place,
                label("Quantities in the material unit (up to three decimals); prices per unit in the order currency. The supplier's last prices are filled in when the currency matches.", "form-hint"), error);
        content.setStyle("-fx-padding: 20;"); content.setPrefWidth(860);
        dialog.getDialogPane().setContent(content); dialog.setResizable(true);
        refresh.run();
        Platform.runLater(supplier::requestFocus);

        var built = new java.util.concurrent.atomic.AtomicReference<List<PurchaseLineInput>>();
        dialog.getDialogPane().lookupButton(save).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            try {
                if (supplier.getValue() == null) throw new IllegalArgumentException("Choose a supplier.");
                var lines = new ArrayList<PurchaseLineInput>();
                for (var row : rows) {
                    if (row.material.getValue() == null && row.quantity.getText().isBlank()) continue;
                    if (row.material.getValue() == null) throw new IllegalArgumentException("Choose a material for every line, or remove the row.");
                    Long q = Display.thousandths(row.quantity.getText());
                    if (q == null) throw new IllegalArgumentException("Enter the quantity of " + row.material.getValue().code() + ".");
                    lines.add(new PurchaseLineInput(row.material.getValue().id(), q, Display.minor(row.price.getText())));
                }
                if (lines.isEmpty()) throw new IllegalArgumentException("Add at least one line.");
                built.set(lines);
            } catch (RegulonException | IllegalArgumentException invalid) { error.setText(invalid.getMessage()); event.consume(); }
        });
        if (dialog.showAndWait().orElse(null) != save) return;
        var lines = built.get(); long supplierId = supplier.getValue().id(); String code = currency.getValue().code(), orderNumber = number.getText();
        var date = expected.getValue(); boolean placeNow = place.isSelected();
        app.run(() -> app.backend().purchasing().createOrder(app.session(), orderNumber, supplierId, code, date, lines, placeNow),
                order -> { app.showNotice(order.orderNumber() + (placeNow ? " placed." : " saved as a draft.")); done.run(); });
    }

    static String unitName(MaterialUnit unit) { return switch (unit) { case METER -> "metre"; case KILOGRAM -> "kg"; case PIECE -> "piece"; }; }

    private static Long quantity(String text) { try { return Display.thousandths(text); } catch (IllegalArgumentException invalid) { return null; } }
    private static Long price(String text) { try { return Display.minor(text); } catch (IllegalArgumentException invalid) { return null; } }
    private static Label caption(String text) { var l = label(text, "field-label"); l.setMinWidth(Region.USE_PREF_SIZE); return l; }
    private static Label fixed(String text, double width) { var l = label(text, "chart-head"); l.setMinWidth(width); l.setPrefWidth(width); return l; }
}
