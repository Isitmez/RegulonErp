package com.regulon.desktop;

import com.regulon.common.domain.RegulonException;
import com.regulon.inventory.domain.*;
import com.regulon.masterdata.domain.Color;
import com.regulon.masterdata.domain.SizeSet;
import com.regulon.materials.domain.BomComponentInput;
import com.regulon.materials.domain.BomVersion;
import com.regulon.products.domain.*;
import com.regulon.security.domain.Permission;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.util.*;
import static com.regulon.desktop.DesktopQueries.all;
import static com.regulon.desktop.RegulonDesktop.*;
import static com.regulon.desktop.TextileForms.Option;

/** Tabbed textile product card: overview, variants, measurement chart, per-size recipe, sewing operations and pricing. */
final class ProductCardTabs {
    /** Everything the card shows for one product, loaded in one background call. */
    record CardData(Optional<ProductSpec> spec, List<ProductVariant> variants, List<MeasurementRow> chart,
                    Map<Long, BomVersion> latestBoms, Map<Long, Material> materials, Map<Long, MaterialSpec> materialSpecs,
                    List<Color> colours, List<SizeSet> sizeSets) {
        SizeSet sizeSet() {
            var id = spec.map(ProductSpec::sizeSetId).orElse(null);
            return id == null ? null : sizeSets.stream().filter(z -> z.id() == id).findFirst().orElse(null);
        }
        /** Sizes for charts and recipes: the size set's order, otherwise the variants' sizes in creation order. */
        List<String> sizes() {
            var set = sizeSet();
            if (set != null) return set.sizes();
            return variants.stream().map(ProductVariant::size).distinct().toList();
        }
        /** Variant sizes, ordered by the size set when there is one. */
        List<String> variantSizes() {
            var present = new LinkedHashSet<String>(); variants.forEach(v -> present.add(v.size()));
            var ordered = new ArrayList<String>();
            for (String size : sizes()) if (present.remove(size)) ordered.add(size);
            ordered.addAll(present);
            return ordered;
        }
    }

    private final RegulonDesktop app;
    private final ProductCatalog catalog;
    ProductCardTabs(RegulonDesktop app, ProductCatalog catalog) { this.app = app; this.catalog = catalog; }

    CardData load(long productId) {
        var b = app.backend(); var s = app.session();
        var variants = all((l, o) -> b.products().listVariants(s, productId, l, o));
        var latest = new HashMap<Long, BomVersion>();
        for (var variant : variants) { var versions = b.boms().list(s, variant.id()); if (!versions.isEmpty()) latest.put(variant.id(), versions.getLast()); }
        var materials = new LinkedHashMap<Long, Material>();
        for (var material : all((l, o) -> b.materials().list(s, l, o))) materials.put(material.id(), material);
        return new CardData(b.products().spec(s, productId), variants, b.products().measurements(s, productId), latest, materials,
                b.materials().specs(s), b.referenceData().colors(s), b.referenceData().sizeSets(s));
    }

    /** Builds the tab pane; {@code identity} is the existing photo/name block, {@code reload} re-opens this product. */
    TabPane build(Product product, Node identity, CardData data, Runnable reload) {
        var tabs = new TabPane(tab("Overview", overview(product, identity, data, reload)), tab("Variants", variants(product, data, reload)),
                tab("Size chart", measurements(product, data, reload)), tab("Recipe", recipe(product, data, reload)),
                tab("Sewing", new RoutingScreens(app).productTab(product, data.spec(), reload)),
                tab("Pricing", new CommercialScreens(app).pricingTab(product, data.materials(), reload)));
        tabs.getStyleClass().add("product-card-tabs");
        return tabs;
    }

    // ------------------------------------------------------------------ overview

    private Node overview(Product product, Node identity, CardData data, Runnable reload) {
        var box = new VBox(12, identity);
        var spec = data.spec().orElse(null);
        if (spec == null) {
            box.getChildren().add(hint("No technical card yet. Add garment type, fit, main fabric and size set."));
        } else {
            var chips = new FlowPane(6, 6);
            for (var value : new Enum<?>[]{spec.garmentType(), spec.targetGroup(), spec.fit(), spec.neckline(), spec.sleeve()})
                if (value != null) chips.getChildren().add(label(Display.label(value), "spec-chip"));
            box.getChildren().add(chips);
            box.getChildren().add(line("Main fabric", fabricLine(spec.mainFabricId(), data)));
            var set = data.sizeSet();
            box.getChildren().add(line("Size set", set == null ? "—" : set.code() + "  (" + String.join(" ", set.sizes()) + ")"));
            if (spec.season() != null) box.getChildren().add(line("Season", spec.season()));
            if (spec.description() != null) box.getChildren().add(line("Description", spec.description()));
            if (spec.care() != null) box.getChildren().add(line("Care", spec.care()));
        }
        var editProduct = button("Edit product / photo", "secondary", () -> catalog.editor(product));
        var editCard = button(spec == null ? "+ Technical card" : "Edit technical card", "primary", () -> technicalCard(product, data, reload));
        permitted(editProduct, Permission.MANAGE_PRODUCTS); permitted(editCard, Permission.MANAGE_PRODUCTS);
        editProduct.setMaxWidth(Double.MAX_VALUE); editCard.setMaxWidth(Double.MAX_VALUE);
        box.getChildren().addAll(new Separator(), editCard, editProduct);
        return scroll(box);
    }

    private String fabricLine(Long fabricId, CardData data) {
        if (fabricId == null) return "—";
        var material = data.materials().get(fabricId); var card = data.materialSpecs().get(fabricId);
        if (material == null) return "—";
        var parts = new ArrayList<String>(); parts.add(material.name());
        if (card != null) {
            if (card.gsm() != null) parts.add(card.gsm() + " g/m²");
            if (card.widthMm() != null) parts.add(Display.cm(card.widthMm()));
            if (!card.composition().isEmpty()) parts.add(Display.composition(card.composition()));
        }
        return String.join(" · ", parts);
    }

    private void technicalCard(Product product, CardData data, Runnable reload) {
        var spec = data.spec().orElse(null);
        var dialog = new Dialog<ButtonType>(); dialog.initOwner(app.window()); dialog.setTitle("Technical card - " + product.name());
        var save = new ButtonType("Save technical card", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(save, ButtonType.CANCEL);
        var type = choice(Option.of(GarmentType.values(), false), spec == null ? GarmentType.T_SHIRT : spec.garmentType());
        var group = choice(Option.of(TargetGroup.values(), false), spec == null ? TargetGroup.UNISEX : spec.targetGroup());
        var fit = choice(Option.of(Fit.values(), true), spec == null ? Fit.REGULAR : spec.fit());
        var neck = choice(Option.of(Neckline.values(), true), spec == null ? Neckline.CREW : spec.neckline());
        var sleeve = choice(Option.of(Sleeve.values(), true), spec == null ? Sleeve.SHORT : spec.sleeve());
        var fabrics = new ArrayList<Option<Long>>(); fabrics.add(new Option<>(null, "—"));
        data.materialSpecs().values().stream().filter(m -> m.category() == MaterialCategory.FABRIC && data.materials().containsKey(m.materialId()))
                .forEach(m -> fabrics.add(new Option<>(m.materialId(), data.materials().get(m.materialId()).code() + " - " + data.materials().get(m.materialId()).name())));
        var fabric = choice(fabrics, spec == null ? null : spec.mainFabricId());
        var sets = new ArrayList<Option<Long>>(); sets.add(new Option<>(null, "—"));
        data.sizeSets().forEach(z -> sets.add(new Option<>(z.id(), z.code() + "  (" + String.join(" ", z.sizes()) + ")")));
        var sizeSet = choice(sets, spec == null ? null : spec.sizeSetId());
        var season = new TextField(spec == null ? "" : Objects.toString(spec.season(), "")); season.setPromptText("e.g. SS27");
        var description = area(spec == null ? null : spec.description(), "Style description");
        var care = area(spec == null ? null : spec.care(), "e.g. Machine wash 30°C · Do not tumble dry");
        var error = label("", "error"); error.setWrapText(true);
        var grid = new GridPane(); grid.setHgap(14); grid.setVgap(10);
        int r = 0;
        for (var entry : List.<Map.Entry<String, Node>>of(Map.entry("Garment type", type), Map.entry("Target group", group), Map.entry("Fit", fit),
                Map.entry("Neckline", neck), Map.entry("Sleeve", sleeve), Map.entry("Main fabric", fabric), Map.entry("Size set", sizeSet),
                Map.entry("Season", season), Map.entry("Description", description), Map.entry("Care instructions", care))) {
            var caption = label(entry.getKey(), "field-label"); caption.setMinWidth(Region.USE_PREF_SIZE);
            grid.add(caption, 0, r); grid.add(entry.getValue(), 1, r++);
            if (entry.getValue() instanceof Region region) { region.setPrefWidth(380); GridPane.setHgrow(region, Priority.ALWAYS); }
        }
        if (fabrics.size() == 1) grid.add(hint("Tip: give a material the Fabric category in Master Data to select it here."), 0, r++, 2, 1);
        grid.add(error, 0, r, 2, 1);
        grid.setStyle("-fx-padding: 20;");
        dialog.getDialogPane().setContent(grid);
        ProductSpec[] built = {null};
        dialog.getDialogPane().lookupButton(save).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            try {
                built[0] = new ProductSpec(product.id(), type.getValue().value(), group.getValue().value(), fit.getValue().value(), neck.getValue().value(),
                        sleeve.getValue().value(), fabric.getValue().value(), sizeSet.getValue().value(), season.getText(), description.getText(), care.getText());
            } catch (RegulonException invalid) { error.setText(invalid.getMessage()); event.consume(); }
        });
        if (dialog.showAndWait().orElse(null) != save) return;
        var value = built[0];
        app.run(() -> app.backend().products().saveSpec(app.session(), value), saved -> { app.showNotice("Technical card saved."); reload.run(); });
    }

    // ------------------------------------------------------------------ variants

    private Node variants(Product product, CardData data, Runnable reload) {
        var rows = data.variants();
        var box = new VBox(12, label("SIZE / COLOUR VARIANTS - " + rows.size(), "product-section-caption"));
        if (rows.isEmpty()) box.getChildren().add(hint("No variants yet. Generate the size × colour matrix or add one variant."));
        else {
            var order = data.sizes();
            var sorted = new ArrayList<>(rows);
            sorted.sort(Comparator.comparing(ProductVariant::color).thenComparingInt(v -> order.indexOf(v.size()) < 0 ? 999 : order.indexOf(v.size())));
            var table = table(sorted, col("Colour", ProductVariant::color), col("Size", ProductVariant::size), col("SKU", ProductVariant::sku));
            table.setFixedCellSize(36); table.setPrefHeight(40 + 36 * Math.min(8, sorted.size()));
            box.getChildren().add(table);
        }
        var generate = button("Generate variants", "primary", () -> generateVariants(product, data, reload));
        var add = button("+ Add single variant", "secondary", () -> catalog.variant(product));
        permitted(generate, Permission.MANAGE_PRODUCTS); permitted(add, Permission.MANAGE_PRODUCTS);
        generate.setMaxWidth(Double.MAX_VALUE); add.setMaxWidth(Double.MAX_VALUE);
        box.getChildren().addAll(generate, add);
        return scroll(box);
    }

    private void generateVariants(Product product, CardData data, Runnable reload) {
        if (data.colours().isEmpty()) { app.showNotice("Add colours in Master Data → Colours first."); return; }
        var set = data.sizeSet();
        var sizes = set != null ? set.sizes() : List.of("XS", "S", "M", "L", "XL", "XXL");
        var existing = new HashSet<String>(); data.variants().forEach(v -> existing.add(v.size() + "|" + v.color()));
        var dialog = new Dialog<ButtonType>(); dialog.initOwner(app.window()); dialog.setTitle("Generate variants - " + product.name());
        var create = new ButtonType("Create variants", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(create, ButtonType.CANCEL);
        var sizeBoxes = new ArrayList<CheckBox>(); var colourBoxes = new LinkedHashMap<CheckBox, Color>();
        var sizePane = new FlowPane(10, 8); for (String size : sizes) { var c = new CheckBox(size); sizeBoxes.add(c); sizePane.getChildren().add(c); }
        var colourPane = new FlowPane(14, 8);
        for (var colour : data.colours()) {
            var c = new CheckBox(colour.name());
            if (colour.hex() != null) { var dot = new Region(); dot.getStyleClass().add("swatch"); dot.setStyle("-fx-background-color: " + colour.hex() + ";"); c.setGraphic(dot); }
            colourBoxes.put(c, colour); colourPane.getChildren().add(c);
        }
        var count = label("", "composition-total");
        Runnable recount = () -> {
            int fresh = 0, skipped = 0;
            for (var size : sizeBoxes) if (size.isSelected()) for (var colour : colourBoxes.entrySet()) if (colour.getKey().isSelected()) {
                if (existing.contains(size.getText() + "|" + colour.getValue().name().toUpperCase(Locale.ROOT))) skipped++; else fresh++;
            }
            count.setText(fresh + " new variants" + (skipped > 0 ? "  ·  " + skipped + " already exist" : ""));
            dialog.getDialogPane().lookupButton(create).setDisable(fresh == 0);
        };
        sizeBoxes.forEach(c -> c.selectedProperty().addListener((o, a, b) -> recount.run()));
        colourBoxes.keySet().forEach(c -> c.selectedProperty().addListener((o, a, b) -> recount.run()));
        var content = new VBox(12, label("SIZES" + (set == null ? " (no size set on the technical card - default adult sizes)" : " - " + set.code()), "eyebrow"), sizePane,
                label("COLOURS", "eyebrow"), colourPane, new Separator(), count,
                hint("SKUs are generated as " + product.code() + "-SIZE-COLOURCODE. Existing size / colour pairs are skipped."));
        content.setStyle("-fx-padding: 20;"); content.setPrefWidth(560);
        dialog.getDialogPane().setContent(content);
        recount.run();
        if (dialog.showAndWait().orElse(null) != create) return;
        var chosenSizes = sizeBoxes.stream().filter(CheckBox::isSelected).map(CheckBox::getText).toList();
        var chosenColours = colourBoxes.entrySet().stream().filter(e -> e.getKey().isSelected()).map(e -> e.getValue().id()).toList();
        app.run(() -> app.backend().products().generateVariants(app.session(), product.id(), chosenSizes, chosenColours),
                created -> { app.showNotice(created.size() + " variants created."); reload.run(); });
    }

    // ------------------------------------------------------------------ measurement chart

    private Node measurements(Product product, CardData data, Runnable reload) {
        var box = new VBox(12, label("MEASUREMENT CHART (cm)", "product-section-caption"));
        if (data.chart().isEmpty()) box.getChildren().add(hint("No measurements yet. Points of measure such as chest width and body length are entered per size."));
        else box.getChildren().add(chartGrid(data.chart(), data.sizes()));
        var edit = button(data.chart().isEmpty() ? "+ Measurement chart" : "Edit measurement chart", "primary", () -> chartEditor(product, data, reload));
        permitted(edit, Permission.MANAGE_PRODUCTS); edit.setMaxWidth(Double.MAX_VALUE);
        box.getChildren().add(edit);
        return scroll(box);
    }

    private static Node chartGrid(List<MeasurementRow> chart, List<String> sizeOrder) {
        var points = new LinkedHashMap<String, Map<String, MeasurementRow>>();
        var sizes = new LinkedHashSet<String>(sizeOrder);
        for (var row : chart) { points.computeIfAbsent(row.point(), k -> new HashMap<>()).put(row.size(), row); sizes.add(row.size()); }
        var used = sizes.stream().filter(z -> chart.stream().anyMatch(r -> r.size().equals(z))).toList();
        var grid = new GridPane(); grid.getStyleClass().add("chart-grid");
        grid.add(label("Point", "chart-head"), 0, 0);
        for (int c = 0; c < used.size(); c++) grid.add(label(used.get(c), "chart-head"), c + 1, 0);
        grid.add(label("± Tol.", "chart-head"), used.size() + 1, 0);
        int r = 1;
        for (var point : points.entrySet()) {
            grid.add(label(point.getKey(), "chart-cell"), 0, r);
            int tolerance = 0;
            for (int c = 0; c < used.size(); c++) {
                var cell = point.getValue().get(used.get(c));
                grid.add(label(cell == null ? "—" : Display.tenthsText(cell.valueMm()), "chart-cell"), c + 1, r);
                if (cell != null) tolerance = cell.toleranceMm();
            }
            grid.add(label(Display.tenthsText(tolerance), "chart-cell"), used.size() + 1, r++);
        }
        var scroll = new ScrollPane(grid); scroll.setFitToHeight(true); scroll.getStyleClass().add("chart-scroll");
        return scroll;
    }

    private final class PointRow {
        final TextField point = new TextField(); final TextField tolerance = new TextField(); final Map<String, TextField> cells = new LinkedHashMap<>();
    }

    private void chartEditor(Product product, CardData data, Runnable reload) {
        var sizes = data.sizes();
        if (sizes.isEmpty()) { app.showNotice("Choose a size set on the technical card or add variants first."); return; }
        var dialog = new Dialog<ButtonType>(); dialog.initOwner(app.window()); dialog.setTitle("Measurement chart - " + product.name());
        var save = new ButtonType("Save chart", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(save, ButtonType.CANCEL);
        var rows = new ArrayList<PointRow>();
        var grid = new GridPane(); grid.setHgap(8); grid.setVgap(8);
        Runnable[] layout = {null};
        java.util.function.Consumer<List<MeasurementRow>> addPoint = existing -> {
            var row = new PointRow(); row.point.setPromptText("e.g. Chest width (½)"); row.point.setPrefWidth(190);
            row.tolerance.setPrefWidth(64); row.tolerance.setPromptText("1");
            for (String size : sizes) { var cell = new TextField(); cell.setPrefWidth(64); row.cells.put(size, cell); }
            if (existing != null && !existing.isEmpty()) {
                row.point.setText(existing.getFirst().point()); row.tolerance.setText(Display.tenthsText(existing.getFirst().toleranceMm()));
                for (var cell : existing) { var field = row.cells.get(cell.size()); if (field != null) field.setText(Display.tenthsText(cell.valueMm())); }
            }
            rows.add(row); layout[0].run();
        };
        layout[0] = () -> {
            grid.getChildren().clear();
            grid.add(label("Point of measure", "chart-head"), 0, 0);
            for (int c = 0; c < sizes.size(); c++) grid.add(label(sizes.get(c), "chart-head"), c + 1, 0);
            grid.add(label("± Tol.", "chart-head"), sizes.size() + 1, 0);
            for (int r = 0; r < rows.size(); r++) {
                var row = rows.get(r);
                grid.add(row.point, 0, r + 1);
                int c = 1; for (var cell : row.cells.values()) grid.add(cell, c++, r + 1);
                grid.add(row.tolerance, c++, r + 1);
                var remove = new Button("✕"); remove.getStyleClass().add("secondary");
                remove.setStyle("-fx-min-width: 36px; -fx-pref-width: 36px; -fx-max-width: 36px; -fx-padding: 6 0 6 0;");
                remove.setOnAction(e -> { rows.remove(row); layout[0].run(); });
                grid.add(remove, c, r + 1);
            }
        };
        var byPoint = new LinkedHashMap<String, List<MeasurementRow>>();
        for (var row : data.chart()) byPoint.computeIfAbsent(row.point(), k -> new ArrayList<>()).add(row);
        if (byPoint.isEmpty()) for (String point : List.of("Chest width (½)", "Body length (HPS)", "Sleeve length")) {
            addPoint.accept(null); rows.getLast().point.setText(point); rows.getLast().tolerance.setText("1");
        }
        else byPoint.values().forEach(addPoint);
        var addRow = button("+ Point", "secondary", () -> addPoint.accept(null));
        var error = label("", "error"); error.setWrapText(true);
        var content = new VBox(12, hint("Values in centimetres with one decimal (e.g. 52 or 52,5). Leave a cell empty to skip it."),
                new ScrollPane(grid) {{ setFitToHeight(true); setPrefViewportHeight(320); setPrefViewportWidth(Math.min(900, 330 + 72 * sizes.size())); }}, addRow, error);
        content.setStyle("-fx-padding: 20;");
        dialog.getDialogPane().setContent(content); dialog.setResizable(true);
        List<MeasurementRow>[] built = new List[]{null};
        dialog.getDialogPane().lookupButton(save).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            try {
                var result = new ArrayList<MeasurementRow>();
                for (var row : rows) {
                    if (row.point.getText().isBlank() && row.cells.values().stream().allMatch(f -> f.getText().isBlank())) continue;
                    Integer tolerance = Display.tenths(row.tolerance.getText());
                    for (var cell : row.cells.entrySet()) {
                        Integer value = Display.tenths(cell.getValue().getText());
                        if (value != null) result.add(new MeasurementRow(row.point.getText(), cell.getKey(), value, tolerance == null ? 0 : tolerance));
                    }
                }
                built[0] = result;
            } catch (RegulonException | IllegalArgumentException invalid) { error.setText(invalid.getMessage()); event.consume(); }
        });
        if (dialog.showAndWait().orElse(null) != save) return;
        var value = built[0];
        app.run(() -> app.backend().products().saveMeasurements(app.session(), product.id(), value), saved -> { app.showNotice("Measurement chart saved."); reload.run(); });
    }

    // ------------------------------------------------------------------ recipe

    private Node recipe(Product product, CardData data, Runnable reload) {
        var box = new VBox(12, label("RECIPE PER VARIANT (LATEST VERSION)", "product-section-caption"));
        var fabricId = data.spec().map(ProductSpec::mainFabricId).orElse(null);
        if (data.variants().isEmpty()) box.getChildren().add(hint("Create variants first; a recipe is kept per size / colour variant."));
        else {
            var order = data.sizes();
            var sorted = new ArrayList<>(data.variants());
            sorted.sort(Comparator.comparing(ProductVariant::color).thenComparingInt(v -> order.indexOf(v.size()) < 0 ? 999 : order.indexOf(v.size())));
            var table = table(sorted, col("Variant", v -> v.size() + " / " + v.color()),
                    col("Version", v -> data.latestBoms().containsKey(v.id()) ? data.latestBoms().get(v.id()).version() : "—"),
                    col("Main fabric", v -> fabricQuantity(data.latestBoms().get(v.id()), fabricId, data)),
                    col("Parts", v -> data.latestBoms().containsKey(v.id()) ? Integer.toString(data.latestBoms().get(v.id()).components().size()) : "—"));
            table.setFixedCellSize(36); table.setPrefHeight(40 + 36 * Math.min(8, sorted.size()));
            box.getChildren().add(table);
        }
        var generate = button("Generate per-size recipe", "primary", () -> recipeEditor(product, data, reload));
        permitted(generate, Permission.MANAGE_BOM); generate.setMaxWidth(Double.MAX_VALUE);
        box.getChildren().add(generate);
        return scroll(box);
    }

    private static String fabricQuantity(BomVersion bom, Long fabricId, CardData data) {
        if (bom == null || fabricId == null) return "—";
        var material = data.materials().get(fabricId);
        return bom.components().stream().filter(c -> c.materialId() == fabricId).findFirst()
                .map(c -> Display.quantity(c.quantityPerUnit()) + " " + (material == null ? "" : unitShort(material.unit()))).orElse("—");
    }

    private static String unitShort(MaterialUnit unit) { return switch (unit) { case METER -> "m"; case KILOGRAM -> "kg"; case PIECE -> "pcs"; }; }

    private final class PartRow { final ComboBox<Option<Long>> material = new ComboBox<>(); final TextField quantity = new TextField(); HBox node; }

    private void recipeEditor(Product product, CardData data, Runnable reload) {
        var fabricId = data.spec().map(ProductSpec::mainFabricId).orElse(null);
        if (fabricId == null) { app.showNotice("Choose the main fabric on the technical card first."); return; }
        if (data.variants().isEmpty()) { app.showNotice("Generate variants before creating recipes."); return; }
        var fabric = data.materials().get(fabricId);
        var dialog = new Dialog<ButtonType>(); dialog.initOwner(app.window()); dialog.setTitle("Per-size recipe - " + product.name());
        var create = new ButtonType("Create recipes", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(create, ButtonType.CANCEL);
        var versions = data.latestBoms().values().stream().map(BomVersion::version).filter(v -> v.matches("V[0-9]+")).mapToInt(v -> Integer.parseInt(v.substring(1))).max().orElse(0);
        var version = new TextField("V" + (versions + 1)); version.setPrefWidth(120);
        var perSize = new LinkedHashMap<String, TextField>();
        var sizeGrid = new GridPane(); sizeGrid.setHgap(10); sizeGrid.setVgap(8);
        int c = 0;
        for (String size : data.variantSizes()) {
            var field = new TextField(); field.setPrefWidth(76); field.setPromptText(unitShort(fabric.unit()));
            var existing = data.variants().stream().filter(v -> v.size().equals(size)).map(v -> data.latestBoms().get(v.id())).filter(Objects::nonNull).findFirst();
            existing.flatMap(bom -> bom.components().stream().filter(p -> p.materialId() == fabricId).findFirst()).ifPresent(p -> field.setText(Display.quantity(p.quantityPerUnit())));
            perSize.put(size, field);
            sizeGrid.add(label(size, "chart-head"), c, 0); sizeGrid.add(field, c++, 1);
        }
        var options = new ArrayList<Option<Long>>();
        data.materials().values().stream().filter(m -> m.id() != fabricId)
                .forEach(m -> options.add(new Option<>(m.id(), m.code() + " - " + m.name() + " (" + unitShort(m.unit()) + ")")));
        var parts = new ArrayList<PartRow>(); var partBox = new VBox(8);
        java.util.function.BiConsumer<Long, Long> addPart = (materialId, quantity) -> {
            var row = new PartRow(); row.material.getItems().setAll(options); row.material.setPrefWidth(330);
            if (materialId != null) options.stream().filter(o -> o.value().equals(materialId)).findFirst().ifPresent(row.material::setValue);
            row.quantity.setPrefWidth(76); row.quantity.setPromptText("qty"); if (quantity != null) row.quantity.setText(Display.quantity(quantity));
            var remove = new Button("✕"); remove.getStyleClass().add("secondary");
            remove.setStyle("-fx-min-width: 36px; -fx-pref-width: 36px; -fx-max-width: 36px; -fx-padding: 6 0 6 0;");
            row.node = new HBox(8, row.material, row.quantity, remove); row.node.setAlignment(Pos.CENTER_LEFT);
            remove.setOnAction(e -> { parts.remove(row); partBox.getChildren().remove(row.node); });
            parts.add(row); partBox.getChildren().add(row.node);
        };
        data.latestBoms().values().stream().findFirst().ifPresent(bom -> bom.components().stream().filter(p -> p.materialId() != fabricId)
                .forEach(p -> addPart.accept(p.materialId(), p.quantityPerUnit())));
        var error = label("", "error"); error.setWrapText(true);
        var content = new VBox(12, new HBox(10, label("Version label", "field-label"), version),
                label("MAIN FABRIC PER PIECE - " + fabric.code() + " (" + unitShort(fabric.unit()) + ")", "eyebrow"), sizeGrid,
                label("SHARED TRIMS AND PARTS PER PIECE", "eyebrow"), partBox, button("+ Part", "secondary", () -> addPart.accept(null, null)),
                hint("One recipe version is created for every variant. Piece quantities must be whole numbers."), error);
        content.setStyle("-fx-padding: 20;"); content.setPrefWidth(620);
        dialog.getDialogPane().setContent(new ScrollPane(content) {{ setFitToWidth(true); setPrefViewportHeight(480); }});
        dialog.setResizable(true);
        Object[] built = {null, null};
        dialog.getDialogPane().lookupButton(create).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            try {
                var fabricPerSize = new LinkedHashMap<String, Long>();
                for (var entry : perSize.entrySet()) {
                    Long quantity = Display.thousandths(entry.getValue().getText());
                    if (quantity == null) throw new IllegalArgumentException("Enter the fabric consumption for size " + entry.getKey() + ".");
                    fabricPerSize.put(entry.getKey(), quantity);
                }
                var shared = new ArrayList<BomComponentInput>();
                for (var row : parts) {
                    if (row.material.getValue() == null) throw new IllegalArgumentException("Choose a material for every part, or remove the row.");
                    Long quantity = Display.thousandths(row.quantity.getText());
                    if (quantity == null) throw new IllegalArgumentException("Enter a quantity for every part.");
                    shared.add(new BomComponentInput(row.material.getValue().value(), quantity));
                }
                built[0] = fabricPerSize; built[1] = shared;
            } catch (RegulonException | IllegalArgumentException invalid) { error.setText(invalid.getMessage()); event.consume(); }
        });
        if (dialog.showAndWait().orElse(null) != create) return;
        @SuppressWarnings("unchecked") var fabricPerSize = (Map<String, Long>) built[0];
        @SuppressWarnings("unchecked") var shared = (List<BomComponentInput>) built[1];
        String label = version.getText();
        app.run(() -> app.backend().boms().generateForProduct(app.session(), product.id(), label, fabricPerSize, shared),
                created -> { app.showNotice(created.size() + " recipe versions created."); reload.run(); });
    }

    // ------------------------------------------------------------------ helpers

    private void permitted(Node node, Permission permission) { node.setVisible(app.can(permission)); node.setManaged(node.isVisible()); }

    private static Label hint(String text) { var hint = label(text, "form-hint"); hint.setWrapText(true); return hint; }

    private static Node line(String title, String value) {
        var caption = label(title.toUpperCase(Locale.ROOT), "product-section-caption");
        var text = label(value, "spec-line"); text.setWrapText(true);
        return new VBox(2, caption, text);
    }

    private static TextArea area(String value, String prompt) {
        var area = new TextArea(value == null ? "" : value); area.setPromptText(prompt); area.setPrefRowCount(2); area.setWrapText(true); return area;
    }

    private static <E> ComboBox<Option<E>> choice(List<Option<E>> options, E selected) {
        var box = new ComboBox<Option<E>>(); box.getItems().setAll(options); box.setMaxWidth(Double.MAX_VALUE);
        box.setValue(options.stream().filter(o -> Objects.equals(o.value(), selected)).findFirst().orElse(options.getFirst()));
        return box;
    }

    private static ScrollPane scroll(Node content) {
        var scroll = new ScrollPane(content); scroll.setFitToWidth(true); scroll.getStyleClass().add("card-scroll");
        if (content instanceof Region region) region.setStyle("-fx-padding: 12 4 12 4;");
        return scroll;
    }
}
