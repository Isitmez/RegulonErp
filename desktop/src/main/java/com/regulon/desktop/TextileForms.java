package com.regulon.desktop;

import com.regulon.common.domain.RegulonException;
import com.regulon.inventory.domain.*;
import com.regulon.masterdata.domain.Color;
import com.regulon.masterdata.domain.SizeSet;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.util.*;
import java.util.function.Function;
import static com.regulon.desktop.RegulonDesktop.*;

/** Dialogs for textile master data: material cards with fibre composition, palette colours and size sets. */
final class TextileForms {
    static final List<String> STRUCTURES = List.of("Single jersey", "Interlock", "1x1 Rib", "2x2 Rib", "Piqué", "Lacoste",
            "2-thread fleece", "3-thread fleece", "French terry", "Waffle", "Poplin", "Twill", "Denim", "Oxford", "Canvas", "Satin", "Chiffon");

    /** A combo-box choice that may represent "not set". */
    record Option<E>(E value, String text) {
        @Override public String toString() { return text; }
        static <E extends Enum<E>> List<Option<E>> of(E[] values, boolean allowNone) {
            var result = new ArrayList<Option<E>>();
            if (allowNone) result.add(new Option<>(null, "—"));
            for (var value : values) result.add(new Option<>(value, Display.label(value)));
            return result;
        }
    }

    private final RegulonDesktop app;
    TextileForms(RegulonDesktop app) { this.app = app; }

    // ------------------------------------------------------------------ material card

    private final class FibreRow {
        final ComboBox<Option<Fiber>> fibre = new ComboBox<>();
        final TextField percent = new TextField();
        final HBox node;
        FibreRow(Fiber value, Integer share, VBox owner, Runnable changed) {
            fibre.getItems().setAll(Option.of(Fiber.values(), false)); fibre.setPrefWidth(190);
            if (value != null) fibre.getItems().stream().filter(o -> o.value() == value).findFirst().ifPresent(fibre::setValue);
            percent.setText(share == null ? "" : share.toString()); percent.setPromptText("%");
            percent.setMinWidth(64); percent.setPrefWidth(64); percent.setMaxWidth(64);
            var sign = new Label("%"); sign.setMinWidth(Region.USE_PREF_SIZE);
            var remove = new Button("✕"); remove.getStyleClass().add("secondary");
            remove.setStyle("-fx-min-width: 40px; -fx-pref-width: 40px; -fx-max-width: 40px; -fx-padding: 6 0 6 0;"); remove.setTooltip(new Tooltip("Remove fibre"));
            fibre.setMinWidth(170);
            node = new HBox(8, fibre, percent, sign, remove); node.setAlignment(Pos.CENTER_LEFT);
            remove.setOnAction(e -> { rows.remove(this); owner.getChildren().remove(node); changed.run(); });
            fibre.valueProperty().addListener((o, a, b) -> changed.run());
            percent.textProperty().addListener((o, a, b) -> changed.run());
        }
        private List<FibreRow> rows;
    }

    /** Creates (current == null) or edits a material together with its textile card. */
    void materialCard(Material current, MaterialSpec spec, Runnable done) {
        var dialog = new Dialog<ButtonType>(); dialog.initOwner(app.window());
        dialog.setTitle(current == null ? "New material" : "Material card - " + current.code());
        var save = new ButtonType("Save material", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(save, ButtonType.CANCEL);

        var code = input(current == null ? "" : current.code(), "e.g. FAB-JERSEY-160");
        var name = input(current == null ? "" : current.name(), "e.g. Single jersey 100% cotton");
        var unit = new ComboBox<MaterialUnit>(); unit.getItems().setAll(MaterialUnit.values());
        unit.setConverter(converter(u -> u == null ? "" : Display.unit(u))); unit.setValue(current == null ? MaterialUnit.METER : current.unit());
        var category = choice(Option.of(MaterialCategory.values(), false), spec == null ? MaterialCategory.FABRIC : spec.category());
        var construction = choice(Option.of(FabricConstruction.values(), true), spec == null ? FabricConstruction.KNIT : spec.construction());
        var structure = new ComboBox<String>(); structure.getItems().setAll(STRUCTURES); structure.setEditable(true); structure.setMaxWidth(Double.MAX_VALUE);
        structure.setValue(spec == null ? "" : Objects.toString(spec.structure(), ""));
        var gsm = input(spec == null || spec.gsm() == null ? "" : spec.gsm().toString(), "e.g. 160");
        var width = input(spec == null ? "" : Display.tenthsText(spec.widthMm()), "usable width, e.g. 180");
        var shrinkLength = input(spec == null ? "" : Display.tenthsText(spec.shrinkLengthPm()), "e.g. 5");
        var shrinkWidth = input(spec == null ? "" : Display.tenthsText(spec.shrinkWidthPm()), "e.g. 3");
        var colour = input(spec == null ? "" : Objects.toString(spec.colorReference(), ""), "e.g. Navy / dye lot ref.");
        var notes = new TextArea(spec == null ? "" : Objects.toString(spec.notes(), "")); notes.setPrefRowCount(3); notes.setWrapText(true);
        notes.setPromptText("Yarn count, finish, supplier article no. …");

        var fabricOnly = List.<Node>of(construction, gsm, width);
        Runnable categoryChanged = () -> { boolean fabric = category.getValue().value() == MaterialCategory.FABRIC; fabricOnly.forEach(n -> n.setDisable(!fabric)); };
        category.valueProperty().addListener((o, a, b) -> categoryChanged.run()); categoryChanged.run();

        var rows = new ArrayList<FibreRow>();
        var fibreBox = new VBox(8);
        var total = label("", "composition-total");
        Runnable recount = () -> {
            int sum = 0; boolean valid = true;
            for (var row : rows) try { sum += Integer.parseInt(row.percent.getText().strip()); } catch (NumberFormatException e) { valid = false; }
            total.setText(rows.isEmpty() ? "No composition entered" : "Total: " + sum + "%");
            total.getStyleClass().removeAll("composition-ok", "composition-bad");
            if (!rows.isEmpty()) total.getStyleClass().add(valid && sum == 100 ? "composition-ok" : "composition-bad");
        };
        java.util.function.BiConsumer<Fiber, Integer> addRow = (fibre, share) -> {
            var row = new FibreRow(fibre, share, fibreBox, recount); row.rows = rows; rows.add(row); fibreBox.getChildren().add(row.node); recount.run();
        };
        if (spec != null) spec.composition().forEach(addRow);
        var addFibre = button("+ Fibre", "secondary", () -> addRow.accept(null, null));
        recount.run();

        var error = label("", "error"); error.setWrapText(true);
        var left = new GridPane(); left.setHgap(14); left.setVgap(10);
        int r = 0;
        left.add(label("IDENTITY", "eyebrow"), 0, r++, 2, 1);
        r = row(left, r, "Material code", code); r = row(left, r, "Material name", name); r = row(left, r, "Stock unit", unit);
        r = row(left, r, "Category", category);
        left.add(label("FABRIC", "eyebrow"), 0, r++, 2, 1);
        r = row(left, r, "Construction", construction); r = row(left, r, "Structure", structure);
        r = row(left, r, "Weight (g/m²)", gsm); r = row(left, r, "Width (cm)", width);
        r = row(left, r, "Shrinkage length (%)", shrinkLength); r = row(left, r, "Shrinkage width (%)", shrinkWidth);
        r = row(left, r, "Colour reference", colour);
        var right = new VBox(10, label("FIBRE COMPOSITION", "eyebrow"), fibreBox, addFibre, total, new Separator(), label("NOTES", "eyebrow"), notes, error);
        right.setPrefWidth(330);
        var content = new HBox(28, left, right); content.setStyle("-fx-padding: 20;");
        dialog.getDialogPane().setContent(new ScrollPane(content) {{ setFitToWidth(true); setPrefViewportHeight(520); setPrefViewportWidth(820); }});
        dialog.setResizable(true);

        final Object[] built = new Object[1];
        dialog.getDialogPane().lookupButton(save).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            try {
                var fibres = new EnumMap<Fiber, Integer>(Fiber.class);
                for (var row : rows) {
                    if (row.fibre.getValue() == null) throw new IllegalArgumentException("Choose a fibre for every composition row, or remove the row.");
                    Integer share = Display.whole(row.percent.getText());
                    if (share == null) throw new IllegalArgumentException("Enter a percentage for every fibre.");
                    if (fibres.put(row.fibre.getValue().value(), share) != null) throw new IllegalArgumentException("Each fibre can be listed once.");
                }
                boolean fabric = category.getValue().value() == MaterialCategory.FABRIC;
                if (fabric && unit.getValue() == MaterialUnit.PIECE) throw new IllegalArgumentException("A fabric must be stocked in metres or kilograms.");
                var draft = new Material(0, code.getText(), name.getText(), unit.getValue());
                var card = new MaterialSpec(1, category.getValue().value(), fabric ? construction.getValue().value() : null,
                        Objects.toString(structure.getEditor().getText(), ""), fabric ? Display.whole(gsm.getText()) : null,
                        fabric ? Display.tenths(width.getText()) : null, Display.tenths(shrinkLength.getText()), Display.tenths(shrinkWidth.getText()),
                        colour.getText(), notes.getText(), fibres);
                built[0] = new Object[]{draft, card};
            } catch (RegulonException | IllegalArgumentException invalid) {
                error.setText(invalid.getMessage()); event.consume();
            }
        });
        if (dialog.showAndWait().orElse(null) != save) return;
        var draft = (Material) ((Object[]) built[0])[0]; var card = (MaterialSpec) ((Object[]) built[0])[1];
        var b = app.backend(); var s = app.session();
        app.run(() -> {
            var material = current == null ? b.materials().create(s, draft.code(), draft.name(), draft.unit())
                    : b.materials().update(s, current.id(), draft.code(), draft.name(), draft.unit());
            b.materials().saveSpec(s, new MaterialSpec(material.id(), card.category(), card.construction(), card.structure(), card.gsm(),
                    card.widthMm(), card.shrinkLengthPm(), card.shrinkWidthPm(), card.colorReference(), card.notes(), card.composition()));
            return material;
        }, saved -> { app.showNotice("Material card saved."); done.run(); });
    }

    // ------------------------------------------------------------------ colours and size sets

    void colour(Color current, Runnable done) {
        var form = new EntryForm(app.window(), current == null ? "New colour" : "Edit colour")
                .text("code", "Colour code", current == null ? "" : current.code())
                .text("name", "Colour name", current == null ? "" : current.name())
                .text("pantone", "Pantone (optional)", current == null ? "" : Objects.toString(current.pantone(), ""))
                .text("hex", "Swatch hex (optional)", current == null ? "#" : Objects.toString(current.hex(), ""))
                .note("Variants store the colour name. The hex value is only used for the swatch, e.g. #1F2A44.");
        form.show().ifPresent(v -> {
            String code = v.text("code"), name = v.text("name"), pantone = v.text("pantone"), hex = v.text("hex").equals("#") ? "" : v.text("hex");
            var b = app.backend(); var s = app.session();
            app.run(() -> current == null ? b.referenceData().createColor(s, code, name, pantone, hex)
                    : b.referenceData().updateColor(s, current.id(), code, name, pantone, hex), saved -> done.run());
        });
    }

    void sizeSet(SizeSet current, Runnable done) {
        var form = new EntryForm(app.window(), current == null ? "New size set" : "Edit size set")
                .text("code", "Size set code", current == null ? "" : current.code())
                .text("name", "Size set name", current == null ? "" : current.name())
                .text("sizes", "Sizes in order", current == null ? "XS S M L XL XXL" : String.join(" ", current.sizes()))
                .note("Separate sizes with spaces or commas. Labels cannot change once a product card uses this size set.");
        form.show().ifPresent(v -> {
            String code = v.text("code"), name = v.text("name");
            var sizes = Arrays.stream(v.text("sizes").split("[\\s,;/]+")).filter(t -> !t.isBlank()).toList();
            var b = app.backend(); var s = app.session();
            app.run(() -> current == null ? b.referenceData().createSizeSet(s, code, name, sizes)
                    : b.referenceData().updateSizeSet(s, current.id(), code, name, sizes), saved -> done.run());
        });
    }

    /** Table column that paints a validated #RRGGBB swatch. */
    static <T> TableColumn<T, String> swatch(String title, Function<T, String> hex) {
        var column = new TableColumn<T, String>(title);
        column.setCellValueFactory(row -> new ReadOnlyStringWrapper(hex.apply(row.getValue())));
        column.setCellFactory(c -> new TableCell<>() {
            @Override protected void updateItem(String value, boolean empty) {
                super.updateItem(value, empty); setText(null);
                if (empty || value == null || !value.matches("#[0-9A-Fa-f]{6}")) { setGraphic(null); return; }
                var dot = new Region(); dot.getStyleClass().add("swatch"); dot.setStyle("-fx-background-color: " + value + ";");
                setGraphic(dot);
            }
        });
        column.setSortable(false); column.setMinWidth(70); column.setMaxWidth(90);
        return column;
    }

    // ------------------------------------------------------------------ small helpers

    private static TextField input(String value, String prompt) { var field = new TextField(value); field.setPromptText(prompt); return field; }

    private static <E> ComboBox<Option<E>> choice(List<Option<E>> options, E selected) {
        var box = new ComboBox<Option<E>>(); box.getItems().setAll(options); box.setMaxWidth(Double.MAX_VALUE);
        box.setValue(options.stream().filter(o -> Objects.equals(o.value(), selected)).findFirst().orElse(options.getFirst()));
        return box;
    }

    private static int row(GridPane grid, int row, String title, Node input) {
        var caption = label(title, "field-label"); caption.setMinWidth(Region.USE_PREF_SIZE);
        grid.add(caption, 0, row); grid.add(input, 1, row);
        GridPane.setHgrow(input, Priority.ALWAYS); if (input instanceof Region region) region.setPrefWidth(250);
        return row + 1;
    }

    static <T> javafx.util.StringConverter<T> converter(Function<T, String> display) {
        return new javafx.util.StringConverter<>() {
            @Override public String toString(T value) { return display.apply(value); }
            @Override public T fromString(String text) { throw new UnsupportedOperationException(); }
        };
    }
}
