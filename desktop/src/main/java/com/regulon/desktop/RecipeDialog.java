package com.regulon.desktop;

import com.regulon.inventory.domain.Material;
import com.regulon.materials.domain.BomComponentInput;
import com.regulon.materials.domain.BomVersion;
import com.regulon.pricing.domain.MaterialCost;
import com.regulon.products.domain.Product;
import com.regulon.products.domain.ProductVariant;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.input.Clipboard;
import javafx.scene.layout.*;
import java.util.*;
import static com.regulon.desktop.DesktopQueries.all;
import static com.regulon.desktop.FloorKit.*;
import static com.regulon.desktop.RegulonDesktop.*;

/**
 * A new recipe (BOM version) for one variant in a grid: material and quantity per garment per row, prefilled from the
 * variant's latest recipe or copied from another variant, rows pasted from Excel ("code ⇥ quantity"), live material cost
 * per garment. Recipes are versioned; saving never changes an existing version.
 */
final class RecipeDialog {
    private final RegulonDesktop app;
    RecipeDialog(RegulonDesktop app) { this.app = app; }

    private record Choice(Product product, ProductVariant variant) {
        String title() { return product.code() + " · " + variant.size() + " · " + Display.title(variant.color()) + "  (" + variant.sku() + ")"; }
    }
    private record Data(List<Choice> variants, List<Material> materials, Map<Long, MaterialCost> costs) { }
    private record Row(ComboBox<Material> material, TextField quantity, Label unit, Label cost) { }

    /** {@code variantId} preselects a variant (null lets the user choose). */
    void open(Long variantId, Runnable done) {
        var b = app.backend(); var s = app.session();
        app.run(() -> {
            var choices = new ArrayList<Choice>();
            for (var product : all((l, o) -> b.products().list(s, l, o)))
                for (var variant : all((l, o) -> b.products().listVariants(s, product.id(), l, o))) choices.add(new Choice(product, variant));
            var materials = new ArrayList<>(all((l, o) -> b.materials().list(s, l, o))); materials.sort(Comparator.comparing(Material::code));
            return new Data(choices, materials, b.pricing().materialCosts(s));
        }, data -> {
            if (data.variants().isEmpty()) { app.showNotice("Create products with variants first."); return; }
            if (data.materials().isEmpty()) { app.showNotice("Create materials first (Master Data)."); return; }
            show(data, variantId, done);
        });
    }

    private void show(Data data, Long variantId, Runnable done) {
        var dialog = dialog(app, "New recipe");
        var save = new ButtonType("Save recipe", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(save, ButtonType.CANCEL);
        var variant = new ComboBox<Choice>(); variant.getItems().setAll(data.variants()); variant.setConverter(converter(Choice::title)); variant.setPrefWidth(380);
        var version = new TextField(); version.setPrefWidth(90);
        var copyFrom = new ComboBox<Choice>(); copyFrom.getItems().setAll(data.variants()); copyFrom.setConverter(converter(Choice::title)); copyFrom.setPromptText("Copy from another variant…"); copyFrom.setPrefWidth(320);
        var grid = new GridPane(); grid.setHgap(12); grid.setVgap(6);
        String[] heads = {"Material", "Per garment", "", "Cost / garment"};
        for (int i = 0; i < heads.length; i++) grid.add(label(heads[i], "chart-head"), i, 0);
        var rows = new ArrayList<Row>();
        var total = label("", "section-title"); var error = label("", "error"); error.setWrapText(true); var info = hint("");
        Runnable[] refresh = {null};
        Runnable addRow = () -> {
            var material = new ComboBox<Material>(); material.getItems().setAll(data.materials()); material.setConverter(converter(m -> m.code() + " · " + m.name())); material.setPrefWidth(340);
            var quantity = cell("", 100); var unit = label("", "muted"); var cost = label("", "muted");
            var row = new Row(material, quantity, unit, cost);
            material.valueProperty().addListener((o, a, m) -> { unit.setText(m == null ? "" : unit(m.unit())); refresh[0].run(); });
            quantity.textProperty().addListener((o, a, t) -> refresh[0].run());
            int r = rows.size() + 1;
            grid.add(material, 0, r); grid.add(quantity, 1, r); grid.add(unit, 2, r); grid.add(cost, 3, r);
            rows.add(row);
        };
        refresh[0] = () -> {
            long sum = 0; int count = 0; boolean unknownCost = false;
            for (var row : rows) {
                var m = row.material().getValue(); Long q;
                try { q = row.quantity().getText().isBlank() ? null : Display.thousandths(row.quantity().getText()); invalid(row.quantity(), false); }
                catch (IllegalArgumentException bad) { invalid(row.quantity(), true); row.cost().setText(""); continue; }
                if (m == null || q == null) { row.cost().setText(""); continue; }
                count++;
                var cost = data.costs().get(m.id());
                if (cost == null) { row.cost().setText("no cost"); unknownCost = true; continue; }
                long line = com.regulon.costing.domain.MinorMoney.materialCost(q, cost.unitCostMinor()); sum += line;
                row.cost().setText(Display.lira(line));
            }
            total.setText(count + " material(s) · material cost " + Display.lira(sum) + " per garment" + (unknownCost ? " (some materials have no cost)" : ""));
        };
        for (int i = 0; i < 8; i++) addRow.run();

        // Fill the grid from a recipe; rows grow as needed.
        java.util.function.Consumer<BomVersion> fill = bom -> {
            rows.forEach(r -> { r.material().setValue(null); r.quantity().setText(""); });
            while (rows.size() < bom.components().size() + 2) addRow.run();
            for (int i = 0; i < bom.components().size(); i++) {
                var component = bom.components().get(i);
                data.materials().stream().filter(m -> m.id() == component.materialId()).findFirst().ifPresent(rows.get(i).material()::setValue);
                rows.get(i).quantity().setText(Display.quantity(component.quantityPerUnit()));
            }
        };
        variant.valueProperty().addListener((o, a, choice) -> {
            if (choice == null) return;
            app.run(() -> app.backend().boms().list(app.session(), choice.variant().id()), versions -> {
                version.setText("V" + (versions.size() + 1));
                var latest = versions.stream().filter(v -> !v.components().isEmpty()).reduce((x, y) -> y);
                latest.ifPresent(fill);
                info.setText(latest.isPresent() ? "Prefilled from " + latest.get().version() + "; saving creates " + version.getText() + "."
                        : "This variant has no recipe yet: choose materials, or copy another variant's recipe.");
            });
        });
        var copy = button("Copy", "secondary", () -> {
            var source = copyFrom.getValue(); if (source == null) return;
            app.run(() -> app.backend().boms().list(app.session(), source.variant().id()), versions -> versions.stream().filter(v -> !v.components().isEmpty()).reduce((x, y) -> y)
                    .ifPresentOrElse(fill, () -> app.showNotice(source.variant().sku() + " has no recipe to copy.")));
        });
        var paste = button("Paste from Excel", "secondary", () -> {
            var clipboard = Clipboard.getSystemClipboard();
            if (!clipboard.hasString()) { info.setText("Copy two columns from Excel first: material code and quantity per garment."); return; }
            var unknown = new ArrayList<String>(); var lines = clipboard.getString().replace("\r", "").split("\n");
            rows.forEach(r -> { r.material().setValue(null); r.quantity().setText(""); });
            int i = 0;
            for (var line : lines) {
                if (line.isBlank()) continue;
                var parts = line.split("\t");
                var code = parts[0].strip();
                var match = data.materials().stream().filter(m -> m.code().equalsIgnoreCase(code)).findFirst();
                if (match.isEmpty()) { unknown.add(code); continue; }
                while (rows.size() <= i + 1) addRow.run();
                rows.get(i).material().setValue(match.get());
                if (parts.length > 1) rows.get(i).quantity().setText(parts[1].strip().replaceAll("[^0-9.,]", ""));
                i++;
            }
            info.setText(unknown.isEmpty() ? (i + " row(s) pasted.") : i + " row(s) pasted; unknown material codes skipped: " + String.join(", ", unknown));
        });
        var more = button("+ 4 rows", "secondary", () -> { for (int k = 0; k < 4; k++) addRow.run(); });
        var top = new HBox(10, field("Variant", variant), field("Version", version)); top.setAlignment(Pos.BOTTOM_LEFT);
        var tools = new HBox(8, copyFrom, copy, paste, more); tools.setAlignment(Pos.CENTER_LEFT);
        var content = new VBox(12, top, tools, new ScrollPane(grid) {{ setFitToWidth(true); setPrefViewportHeight(380); getStyleClass().add("card-scroll"); }}, total, info,
                hint("Quantity per garment in the material's unit (metres, kilograms or pieces). Empty rows are ignored. For every size of a product at once, use Products → Recipe → Generate per-size recipe."), error);
        content.setStyle("-fx-padding: 20;"); content.setPrefWidth(760);
        dialog.getDialogPane().setContent(content);
        if (variantId != null) data.variants().stream().filter(c -> c.variant().id() == variantId).findFirst().ifPresent(variant::setValue);
        Platform.runLater(() -> (variant.getValue() == null ? variant : rows.getFirst().material()).requestFocus());
        refresh[0].run();

        record Built(long variant, String version, List<BomComponentInput> components) { }
        Built[] built = {null};
        dialog.getDialogPane().lookupButton(save).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            try {
                if (variant.getValue() == null) throw new IllegalArgumentException("Choose the variant.");
                if (version.getText().isBlank()) throw new IllegalArgumentException("Enter a version, e.g. V2.");
                var components = new ArrayList<BomComponentInput>(); var seen = new HashSet<Long>();
                for (var row : rows) {
                    var m = row.material().getValue();
                    Long q = row.quantity().getText().isBlank() ? null : Display.thousandths(row.quantity().getText());
                    if (m == null && q == null) continue;
                    if (m == null) throw new IllegalArgumentException("Choose the material for every quantity.");
                    if (q == null) throw new IllegalArgumentException(m.code() + ": enter the quantity per garment.");
                    if (!seen.add(m.id())) throw new IllegalArgumentException(m.code() + " appears twice.");
                    components.add(new BomComponentInput(m.id(), q));
                }
                if (components.isEmpty()) throw new IllegalArgumentException("Add at least one material.");
                built[0] = new Built(variant.getValue().variant().id(), version.getText(), components);
            } catch (RuntimeException invalid) { error.setText(invalid.getMessage()); event.consume(); }
        });
        if (dialog.showAndWait().orElse(null) != save) return;
        var input = built[0];
        app.run(() -> app.backend().boms().createVersion(app.session(), input.variant(), input.version(), input.components()),
                bom -> { app.showNotice("Recipe " + bom.version() + " saved with " + bom.components().size() + " material(s)."); done.run(); });
    }
}
