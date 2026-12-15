package com.regulon.desktop;

import com.regulon.masterdata.domain.Color;
import com.regulon.masterdata.domain.SizeSet;
import com.regulon.orders.domain.OrderLine;
import com.regulon.pricing.domain.PriceTier;
import com.regulon.pricing.domain.ProductPricing;
import com.regulon.products.domain.Product;
import com.regulon.products.domain.ProductSpec;
import com.regulon.products.domain.ProductVariant;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.util.*;
import static com.regulon.desktop.DesktopQueries.all;
import static com.regulon.desktop.RegulonDesktop.*;

/**
 * Size × colour order entry: one product at a time, colours as rows and sizes as columns, with live totals,
 * the price break that applies, Excel paste and ratio fill. Saving replaces that product's lines in the draft order.
 */
final class OrderGrid {
    private final RegulonDesktop app;
    OrderGrid(RegulonDesktop app) { this.app = app; }

    private record Data(String orderNumber, List<Product> products, Map<Long, List<ProductVariant>> variants, Map<Long, ProductSpec> specs,
                        List<SizeSet> sizeSets, List<Color> palette, Map<Long, ProductPricing> pricings, List<OrderLine> lines) { }

    /** Opens the grid for a draft order; {@code productId} preselects a product (null lets the user choose). */
    void open(long orderId, Long productId) {
        var b = app.backend(); var s = app.session();
        app.run(() -> {
            var products = all((l, o) -> b.products().list(s, l, o));
            var variants = new LinkedHashMap<Long, List<ProductVariant>>();
            for (var product : products) variants.put(product.id(), all((l, o) -> b.products().listVariants(s, product.id(), l, o)));
            return new Data(b.orders().get(s, orderId).orderNumber(), products.stream().filter(p -> !variants.get(p.id()).isEmpty()).toList(), variants,
                    b.products().specs(s), b.referenceData().sizeSets(s), b.referenceData().colors(s), b.pricing().pricings(s), b.orders().lines(s, orderId));
        }, data -> {
            if (data.products().isEmpty()) { app.showNotice("Create products with variants first (Products → Variants → Generate variants)."); return; }
            show(orderId, data, productId);
        });
    }

    private void show(long orderId, Data data, Long productId) {
        var dialog = new Dialog<ButtonType>(); dialog.initOwner(app.window()); dialog.setTitle("Size × colour - " + data.orderNumber());
        dialog.getDialogPane().getStylesheets().add(getClass().getResource("regulon.css").toExternalForm());
        var save = new ButtonType("Save to order", ButtonBar.ButtonData.OK_DONE);
        var saveNext = new ButtonType("Save & add another", ButtonBar.ButtonData.OTHER);
        dialog.getDialogPane().getButtonTypes().addAll(save, saveNext, ButtonType.CANCEL);

        var picker = new ComboBox<Product>(); picker.getItems().setAll(data.products()); picker.setMaxWidth(Double.MAX_VALUE);
        picker.setConverter(converter(p -> p.code() + " · " + p.name())); picker.setPromptText("Choose a product…"); picker.setId("grid-product");
        var filter = new TextField(); filter.setPromptText("Search…"); filter.setPrefWidth(160);
        filter.textProperty().addListener((o, a, term) -> {
            var needle = term.strip().toLowerCase(Locale.ROOT); var current = picker.getValue();
            picker.getItems().setAll(data.products().stream().filter(p -> (p.code() + " " + p.name()).toLowerCase(Locale.ROOT).contains(needle)).toList());
            if (current != null && picker.getItems().contains(current)) picker.setValue(current); else if (picker.getItems().size() == 1) picker.setValue(picker.getItems().getFirst());
        });
        HBox.setHgrow(picker, Priority.ALWAYS);
        var chips = new FlowPane(6, 6);
        var gridHolder = new VBox(); var preview = label("", "section-title"); var nextBreak = label("", "form-hint");
        var perColour = new TextField(); perColour.setPromptText("pcs per colour"); perColour.setPrefWidth(120);
        var ratio = new TextField(); ratio.setPromptText("size ratio, e.g. 1-2-2-1"); ratio.setPrefWidth(170);
        var error = label("", "error"); error.setWrapText(true);
        Grid[] current = {null};

        Runnable refresh = () -> {
            var grid = current[0]; if (grid == null) return;
            grid.totals();
            long total = grid.grandTotal();
            var pricing = data.pricings().get(grid.product.id());
            if (pricing == null) { preview.setText(Display.number(total) + " pcs"); nextBreak.setText("No price list for this product yet; add one on the product card (Pricing)."); return; }
            var tier = pricing.tierFor(Math.max(1, total));
            preview.setText(Display.number(total) + " pcs  ·  " + Display.number(tier.minQuantity()) + "+ break  ·  "
                    + Display.money(tier.unitPriceMinor(), pricing.currency()) + " / pc  ·  " + Display.money(tier.unitPriceMinor() * total, pricing.currency()));
            var next = pricing.tiers().stream().filter(t -> t.minQuantity() > total).findFirst();
            nextBreak.setText(next.map(t -> Display.number(t.minQuantity() - total) + " more pcs reach the " + Display.number(t.minQuantity()) + "+ break ("
                    + Display.money(t.unitPriceMinor(), pricing.currency()) + " / pc).").orElse("Best price break reached."));
        };

        picker.valueProperty().addListener((o, a, product) -> {
            gridHolder.getChildren().clear(); chips.getChildren().clear(); current[0] = null; error.setText("");
            if (product == null) return;
            var pricing = data.pricings().get(product.id());
            if (pricing != null) for (PriceTier tier : pricing.tiers())
                chips.getChildren().add(label(Display.number(tier.minQuantity()) + "+  " + Display.money(tier.unitPriceMinor(), pricing.currency()), "spec-chip"));
            var grid = new Grid(product, data); current[0] = grid;
            ratio.setText(String.join("-", Collections.nCopies(grid.sizes.size(), "1")));
            gridHolder.getChildren().setAll(grid.node(refresh));
            refresh.run();
            Platform.runLater(grid::focusFirst);
        });

        var fill = button("Fill", "secondary", () -> {
            var grid = current[0]; if (grid == null) return;
            try {
                Integer per = Display.whole(perColour.getText());
                if (per == null || per <= 0) throw new IllegalArgumentException("Enter the pieces per colour.");
                var weights = Arrays.stream(ratio.getText().strip().split("[-:/ ,]+")).filter(w -> !w.isBlank()).mapToLong(Long::parseLong).toArray();
                if (weights.length != grid.sizes.size() || Arrays.stream(weights).sum() <= 0) throw new IllegalArgumentException("Give one ratio number per size (" + String.join("-", grid.sizes) + ").");
                grid.fill(per, weights); error.setText("");
            } catch (NumberFormatException invalid) { error.setText("The size ratio must contain whole numbers, e.g. 1-2-2-1."); }
            catch (IllegalArgumentException invalid) { error.setText(invalid.getMessage()); }
        });
        var clear = button("Clear all", "secondary", () -> { if (current[0] != null) current[0].clear(); });
        var quick = new HBox(8, label("Quick fill", "field-label"), perColour, label("in ratio", "field-label"), ratio, fill, clear); quick.setAlignment(Pos.CENTER_LEFT);
        var content = new VBox(12, new HBox(8, filter, picker), chips, quick,
                new ScrollPane(gridHolder) {{ setFitToWidth(true); setPrefViewportHeight(300); getStyleClass().add("card-scroll"); }},
                preview, nextBreak,
                label("Tip: Enter and arrow keys move between cells; Ctrl+V pastes a block copied from Excel. Empty or 0 removes the line.", "form-hint"), error);
        content.setStyle("-fx-padding: 20;"); content.setPrefWidth(760);
        dialog.getDialogPane().setContent(content); dialog.setResizable(true);

        var built = new java.util.concurrent.atomic.AtomicReference<Map<Long, Long>>();
        for (var type : List.of(save, saveNext)) dialog.getDialogPane().lookupButton(type).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            var grid = current[0];
            if (grid == null) { error.setText("Choose a product."); event.consume(); return; }
            var quantities = grid.quantities();
            boolean hadLines = data.lines().stream().anyMatch(l -> grid.variantIds.contains(l.variantId()));
            if (quantities.values().stream().allMatch(q -> q == 0) && !hadLines) { error.setText("Enter at least one quantity."); event.consume(); return; }
            built.set(quantities);
        });
        if (productId != null) data.products().stream().filter(p -> p.id() == productId).findFirst().ifPresent(picker::setValue);
        else if (data.products().size() == 1) picker.setValue(data.products().getFirst());
        Platform.runLater(() -> (picker.getValue() == null ? filter : picker).requestFocus());
        var result = dialog.showAndWait().orElse(ButtonType.CANCEL);
        if (result != save && result != saveNext) return;
        long product = current[0].product.id(); var quantities = built.get();
        app.run(() -> app.backend().orders().setProductQuantities(app.session(), orderId, product, quantities), lines -> {
            app.orderDetail(orderId);
            app.showNotice("Order updated: " + lines.size() + " line(s).");
            if (result == saveNext) open(orderId, null);
        });
    }

    /** The editable grid of one product. */
    private static final class Grid {
        final Product product;
        final List<String> sizes = new ArrayList<>();
        final List<String> colours = new ArrayList<>();
        final Set<Long> variantIds = new HashSet<>();
        final Map<String, ProductVariant> byCell = new HashMap<>();
        final Map<String, String> hex = new HashMap<>();
        final Map<Long, Long> existing = new HashMap<>();
        TextField[][] cells;
        Label[] rowTotals; Label[] columnTotals; Label grand;

        Grid(Product product, Data data) {
            this.product = product;
            var variants = data.variants().get(product.id());
            var spec = data.specs().get(product.id());
            var set = spec == null || spec.sizeSetId() == null ? null : data.sizeSets().stream().filter(z -> z.id() == spec.sizeSetId()).findFirst().orElse(null);
            var present = new LinkedHashSet<String>(); variants.forEach(v -> present.add(v.size()));
            if (set != null) for (var size : set.sizes()) if (present.remove(size)) sizes.add(size);
            sizes.addAll(present);
            for (var variant : variants) {
                if (!colours.contains(variant.color())) colours.add(variant.color());
                byCell.put(variant.color() + "\u0000" + variant.size(), variant); variantIds.add(variant.id());
            }
            for (var colour : data.palette()) hex.put(colour.name().toUpperCase(Locale.ROOT), colour.hex());
            for (var line : data.lines()) if (variantIds.contains(line.variantId())) existing.put(line.variantId(), line.quantity());
        }

        GridPane node(Runnable changed) {
            var grid = new GridPane(); grid.setHgap(6); grid.setVgap(6); grid.getStyleClass().add("order-grid");
            cells = new TextField[colours.size()][sizes.size()];
            rowTotals = new Label[colours.size()]; columnTotals = new Label[sizes.size()];
            grid.add(label("Colour \\ size", "chart-head"), 0, 0);
            for (int c = 0; c < sizes.size(); c++) { var head = label(sizes.get(c), "chart-head"); head.setMaxWidth(Double.MAX_VALUE); head.setAlignment(Pos.CENTER); grid.add(head, c + 1, 0); }
            grid.add(label("Total", "chart-head"), sizes.size() + 1, 0);
            for (int r = 0; r < colours.size(); r++) {
                String colour = colours.get(r);
                var dot = new Region(); dot.getStyleClass().add("swatch");
                String code = hex.get(colour); if (code != null) dot.setStyle("-fx-background-color: " + code + ";");
                var name = new HBox(8, dot, label(Display.title(colour), "grid-colour")); name.setAlignment(Pos.CENTER_LEFT); name.setMinWidth(150);
                grid.add(name, 0, r + 1);
                for (int c = 0; c < sizes.size(); c++) {
                    var variant = byCell.get(colour + "\u0000" + sizes.get(c));
                    var field = new TextField(); field.getStyleClass().add("grid-cell"); field.setPrefWidth(72); field.setAlignment(Pos.CENTER_RIGHT);
                    if (variant == null) { field.setDisable(true); field.setPromptText("—"); field.setTooltip(new Tooltip("No variant for this size and colour. Generate it under Products → Variants.")); }
                    else { cells[r][c] = field; field.setUserData(variant.id()); Long q = existing.get(variant.id()); if (q != null) field.setText(Long.toString(q)); field.setPromptText("0"); }
                    grid.add(field, c + 1, r + 1);
                }
                var clearRow = new Button("✕"); clearRow.getStyleClass().add("secondary"); clearRow.setTooltip(new Tooltip("Clear this colour"));
                clearRow.setStyle("-fx-min-width: 30px; -fx-pref-width: 30px; -fx-padding: 4 0 4 0;");
                int row = r; clearRow.setOnAction(e -> { for (var field : cells[row]) if (field != null) field.setText(""); });
                rowTotals[r] = label("0", "grid-total");
                var end = new HBox(8, rowTotals[r], clearRow); end.setAlignment(Pos.CENTER_LEFT); end.setMinWidth(90);
                grid.add(end, sizes.size() + 1, r + 1);
            }
            grid.add(label("Total", "chart-head"), 0, colours.size() + 1);
            for (int c = 0; c < sizes.size(); c++) { columnTotals[c] = label("0", "grid-total"); columnTotals[c].setMaxWidth(Double.MAX_VALUE); columnTotals[c].setAlignment(Pos.CENTER_RIGHT); grid.add(columnTotals[c], c + 1, colours.size() + 1); }
            grand = label("0", "grid-grand"); grid.add(grand, sizes.size() + 1, colours.size() + 1);
            GridKeys.install(cells, GridKeys::digits, changed);
            return grid;
        }

        long value(TextField field) {
            if (field == null) return 0;
            var text = field.getText().strip();
            if (!text.matches("[0-9]{1,9}")) { field.getStyleClass().remove("grid-invalid"); if (!text.isEmpty()) field.getStyleClass().add("grid-invalid"); return 0; }
            field.getStyleClass().remove("grid-invalid");
            return Long.parseLong(text);
        }

        void totals() {
            long all = 0; long[] columns = new long[sizes.size()];
            for (int r = 0; r < cells.length; r++) {
                long row = 0;
                for (int c = 0; c < cells[r].length; c++) { long q = value(cells[r][c]); row += q; columns[c] += q; }
                rowTotals[r].setText(Display.number(row)); all += row;
            }
            for (int c = 0; c < columns.length; c++) columnTotals[c].setText(Display.number(columns[c]));
            grand.setText(Display.number(all) + " pcs");
        }

        long grandTotal() { long total = 0; for (var row : cells) for (var field : row) total += value(field); return total; }

        Map<Long, Long> quantities() {
            var result = new LinkedHashMap<Long, Long>();
            for (var row : cells) for (var field : row) if (field != null) result.put((Long) field.getUserData(), value(field));
            return result;
        }

        /** Spreads {@code perColour} pieces over the sizes of every colour row by ratio (largest remainder). */
        void fill(long perColour, long[] weights) {
            long sum = Arrays.stream(weights).sum();
            long[] base = new long[weights.length]; double[] rest = new double[weights.length]; long used = 0;
            for (int i = 0; i < weights.length; i++) { double exact = (double) perColour * weights[i] / sum; base[i] = (long) Math.floor(exact); rest[i] = exact - base[i]; used += base[i]; }
            var order = new ArrayList<Integer>(); for (int i = 0; i < weights.length; i++) order.add(i);
            order.sort((x, y) -> Double.compare(rest[y], rest[x]));
            for (int k = 0; k < perColour - used; k++) base[order.get(k % order.size())]++;
            for (var row : cells) for (int c = 0; c < row.length; c++) if (row[c] != null) row[c].setText(base[c] == 0 ? "" : Long.toString(base[c]));
        }

        void clear() { for (var row : cells) for (var field : row) if (field != null) field.setText(""); }

        void focusFirst() { for (var row : cells) for (var field : row) if (field != null) { field.requestFocus(); return; } }
    }
}
