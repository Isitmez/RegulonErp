package com.regulon.desktop;

import static com.regulon.desktop.FloorKit.hint;
import com.regulon.common.domain.RegulonException;
import com.regulon.pricing.domain.CostSettings;
import com.regulon.products.domain.GarmentType;
import com.regulon.products.domain.Product;
import com.regulon.products.domain.ProductSpec;
import com.regulon.routing.domain.*;
import com.regulon.security.domain.Permission;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.Clipboard;
import javafx.scene.layout.*;
import java.util.*;
import static com.regulon.desktop.DesktopQueries.all;
import static com.regulon.desktop.RegulonDesktop.*;

/** Sewing operations: product card tab, routing editor, operation library and labour settings. */
final class RoutingScreens {
    private final RegulonDesktop app;
    RoutingScreens(RegulonDesktop app) { this.app = app; }

    // ------------------------------------------------------------------ product card tab

    private record TabData(ProductRouting routing, CostSettings settings) { }

    Node productTab(Product product, Optional<ProductSpec> spec, Runnable reload) {
        var box = new VBox(12, label("SEWING OPERATIONS AND STANDARD MINUTES", "product-section-caption"), hint("Loading operations..."));
        app.run(() -> new TabData(app.backend().routing().routing(app.session(), product.id()), app.backend().pricing().costSettings(app.session())), data -> {
            box.getChildren().remove(1, box.getChildren().size());
            var routing = data.routing(); var settings = data.settings();
            long sam = routing.totalSamMilli();
            if (routing.steps().isEmpty()) box.getChildren().add(hint("No operations yet. Load the standard routing for the garment type, copy another product's "
                    + "operations or pick them from the library. Labour per piece then follows the standard minutes."));
            else {
                var chips = new FlowPane(6, 6);
                for (String chip : List.of(routing.steps().size() + " operations", Display.quantity(sam) + " min SAM",
                        "Labour " + Display.lira(settings.labourMinor(sam)) + " / pc", "Minute " + Display.lira(settings.minuteCostMinor()) + " at " + Display.margin(settings.efficiencyBp())))
                    chips.getChildren().add(label(chip, "spec-chip"));
                box.getChildren().add(chips);
                box.getChildren().addAll(label("CAPACITY", "eyebrow"), capacity(sam, settings));
                var machines = new VBox(6);
                routing.samByMachine().forEach((machine, minutes) -> {
                    var bar = Charts.bar((double) minutes / sam, "meter-blue"); HBox.setHgrow(bar, Priority.ALWAYS);
                    var name = label(Display.label(machine), "muted"); name.setMinWidth(110);
                    var value = label(Display.quantity(minutes) + " min", "muted"); value.setMinWidth(70); value.setAlignment(Pos.CENTER_RIGHT);
                    var row = new HBox(10, name, bar, value); row.setAlignment(Pos.CENTER_LEFT); machines.getChildren().add(row);
                });
                box.getChildren().addAll(label("MINUTES BY MACHINE", "eyebrow"), machines);
                var numbered = new ArrayList<Map.Entry<Integer, RoutingStep>>();
                for (int i = 0; i < routing.steps().size(); i++) numbered.add(Map.entry(i + 1, routing.steps().get(i)));
                var table = table(numbered, col("#", e -> Integer.toString(e.getKey())), col("Operation", e -> e.getValue().name()),
                        col("Machine", e -> Display.label(e.getValue().machine())), col("SAM (min)", e -> Display.quantity(e.getValue().samMilli())));
                table.getColumns().getFirst().setMaxWidth(50); table.getColumns().getFirst().setMinWidth(40);
                table.setFixedCellSize(34); table.setPrefHeight(40 + 34 * Math.min(10, numbered.size()));
                box.getChildren().addAll(label("OPERATION LIST", "eyebrow"), table);
            }
            var edit = button(routing.steps().isEmpty() ? "Add operations" : "Edit operations", "primary",
                    () -> editor(product, spec.map(ProductSpec::garmentType).orElse(null), routing, settings, reload));
            permitted(edit, Permission.MANAGE_PRODUCTS); edit.setMaxWidth(Double.MAX_VALUE);
            box.getChildren().add(edit);
        });
        var scroll = new ScrollPane(box); scroll.setFitToWidth(true); scroll.getStyleClass().add("card-scroll"); box.setStyle("-fx-padding: 12 4 12 4;");
        return scroll;
    }

    /** Operators × hours calculator using the line efficiency. */
    private static Node capacity(long sam, CostSettings settings) {
        var operators = new javafx.beans.property.SimpleDoubleProperty(12);
        var hours = new javafx.beans.property.SimpleDoubleProperty(9);
        var perDay = label("", "capacity-value"); var perHour = label("", "capacity-value");
        var detail = label("", "form-hint"); detail.setWrapText(true);
        Runnable update = () -> {
            int people = (int) operators.get();
            long minutes = Math.round(hours.get() * 60);
            perDay.setText(Display.number(ProductRouting.pieces(sam, people, minutes, settings.efficiencyBp())));
            perHour.setText(Display.number(ProductRouting.pieces(sam, people, 60, settings.efficiencyBp())));
            detail.setText("Takt time " + Display.quantity(Math.max(1, sam / Math.max(1, people))) + " min per operator and piece, at "
                    + Display.margin(settings.efficiencyBp()) + " line efficiency.");
        };
        operators.addListener((o, a, b) -> update.run()); hours.addListener((o, a, b) -> update.run());
        update.run();
        var inputs = new HBox(14, field("Operators", stepper(operators, 1, 500, 1, "people")), field("Hours / day", stepper(hours, 1, 24, 0.5, "h")));
        inputs.setAlignment(Pos.BOTTOM_LEFT);
        var results = new HBox(10, result(perDay, "pieces / day"), result(perHour, "pieces / hour"));
        for (var tile : results.getChildren()) HBox.setHgrow(tile, Priority.ALWAYS);
        var card = new VBox(14, inputs, results, detail); card.getStyleClass().add("capacity-card");
        return card;
    }

    private static VBox field(String title, Node input) { return new VBox(6, label(title, "field-label"), input); }

    private static VBox result(Label value, String caption) {
        var tile = new VBox(2, value, label(caption, "capacity-caption")); tile.getStyleClass().add("capacity-result"); tile.setMaxWidth(Double.MAX_VALUE);
        return tile;
    }

    /** A pill-shaped − value + control; typing a value and pressing Enter or leaving the field also works. */
    private static HBox stepper(javafx.beans.property.DoubleProperty value, double min, double max, double step, String unit) {
        boolean whole = step == Math.rint(step);
        var text = new TextField(); text.getStyleClass().add("stepper-value"); text.setPrefColumnCount(3); text.setAlignment(Pos.CENTER_RIGHT);
        java.util.function.DoubleFunction<String> show = v -> whole ? Long.toString(Math.round(v)) : (v == Math.rint(v) ? Long.toString(Math.round(v)) : Double.toString(v));
        var minus = button("−", "stepper-button", () -> value.set(Math.max(min, value.get() - step)));
        var plus = button("+", "stepper-button", () -> value.set(Math.min(max, value.get() + step)));
        Runnable sync = () -> { text.setText(show.apply(value.get())); minus.setDisable(value.get() <= min); plus.setDisable(value.get() >= max); };
        Runnable commit = () -> {
            try {
                double typed = Double.parseDouble(text.getText().strip().replace(',', '.'));
                typed = whole ? Math.rint(typed) : Math.round(typed / step) * step;
                value.set(Math.max(min, Math.min(max, typed)));
            } catch (NumberFormatException invalid) { /* keep the previous value */ }
            sync.run();
        };
        text.setOnAction(e -> commit.run());
        text.focusedProperty().addListener((o, was, focused) -> { if (!focused) commit.run(); });
        text.setOnScroll(e -> value.set(Math.max(min, Math.min(max, value.get() + (e.getDeltaY() > 0 ? step : -step)))));
        value.addListener((o, a, b) -> sync.run());
        sync.run();
        var box = new HBox(2, minus, text, label(unit, "stepper-unit"), plus); box.setAlignment(Pos.CENTER); box.getStyleClass().add("stepper");
        return box;
    }

    // ------------------------------------------------------------------ routing editor

    private final class StepRow {
        final Long operationId; final TextField name = new TextField(); final ComboBox<Machine> machine = new ComboBox<>(); final TextField sam = new TextField();
        final Label index = label("", "grid-total"); HBox node;
        StepRow(RoutingStep step) {
            operationId = step == null ? null : step.operationId();
            machine.getItems().setAll(Machine.values()); machine.setConverter(converter(Display::label)); machine.setPrefWidth(140);
            name.setPrefWidth(250); sam.setPrefWidth(80); sam.setAlignment(Pos.CENTER_RIGHT); sam.setPromptText("min");
            if (step != null) { name.setText(step.name()); machine.setValue(step.machine()); sam.setText(Display.quantity(step.samMilli())); }
            else machine.setValue(Machine.LOCKSTITCH);
            index.setMinWidth(26);
        }
    }

    private record EditorData(List<SewingOperation> library, List<Product> products, Map<Long, Long> totals) { }

    private void editor(Product product, GarmentType type, ProductRouting routing, CostSettings settings, Runnable reload) {
        app.run(() -> new EditorData(app.backend().routing().library(app.session()), all((l, o) -> app.backend().products().list(app.session(), l, o)),
                app.backend().routing().totalSam(app.session())), data -> showEditor(product, type, routing, settings, data, reload));
    }

    private void showEditor(Product product, GarmentType type, ProductRouting routing, CostSettings settings, EditorData data, Runnable reload) {
        var dialog = new Dialog<ButtonType>(); dialog.initOwner(app.window()); dialog.setTitle("Operations - " + product.name());
        dialog.getDialogPane().getStylesheets().add(getClass().getResource("regulon.css").toExternalForm());
        var save = new ButtonType("Save operations", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(save, ButtonType.CANCEL);

        var rows = new ArrayList<StepRow>(); var rowBox = new VBox(6);
        var summary = label("", "section-title"); var error = label("", "error"); error.setWrapText(true);
        Runnable renumber = () -> {
            long total = 0;
            for (int i = 0; i < rows.size(); i++) {
                var row = rows.get(i); row.index.setText(Integer.toString(i + 1));
                try { Long value = Display.thousandths(row.sam.getText()); if (value != null) total += value; } catch (IllegalArgumentException ignored) { }
            }
            summary.setText(rows.size() + " operations  ·  " + Display.quantity(total) + " min  ·  labour " + Display.lira(settings.labourMinor(total)) + " / pc");
        };
        java.util.function.Consumer<RoutingStep> add = step -> {
            var row = new StepRow(step);
            var up = small("↑"); var down = small("↓"); var remove = small("✕");
            row.node = new HBox(6, row.index, row.name, row.machine, row.sam, up, down, remove); row.node.setAlignment(Pos.CENTER_LEFT);
            up.setOnAction(e -> shift(rows, rowBox, row, -1, renumber)); down.setOnAction(e -> shift(rows, rowBox, row, 1, renumber));
            remove.setOnAction(e -> { rows.remove(row); rowBox.getChildren().remove(row.node); renumber.run(); });
            row.sam.textProperty().addListener((o, a, b) -> renumber.run());
            rows.add(row); rowBox.getChildren().add(row.node);
        };
        routing.steps().forEach(add); renumber.run();

        // Library picker: search, tick several, add them all at once (double-click adds one).
        var search = new TextField(); search.setPromptText("Search library…");
        var ticked = new LinkedHashSet<SewingOperation>();
        var library = new ListView<SewingOperation>(); library.setPrefHeight(330); library.setPrefWidth(300);
        library.getItems().setAll(data.library());
        library.setCellFactory(list -> new ListCell<>() {
            private final CheckBox check = new CheckBox();
            @Override protected void updateItem(SewingOperation op, boolean empty) {
                super.updateItem(op, empty);
                if (empty || op == null) { setGraphic(null); setText(null); return; }
                check.setText(op.name() + "  ·  " + Display.quantity(op.samMilli()) + " min");
                check.setSelected(ticked.contains(op));
                check.setOnAction(e -> { if (check.isSelected()) ticked.add(op); else ticked.remove(op); });
                setGraphic(check); setText(null);
            }
        });
        library.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && library.getSelectionModel().getSelectedItem() != null) { add.accept(RoutingStep.of(library.getSelectionModel().getSelectedItem())); renumber.run(); } });
        search.textProperty().addListener((o, a, term) -> {
            var needle = term.strip().toLowerCase(Locale.ROOT);
            library.getItems().setAll(data.library().stream().filter(op -> (op.code() + " " + op.name() + " " + Display.label(op.machine())).toLowerCase(Locale.ROOT).contains(needle)).toList());
        });
        var addTicked = button("Add ticked →", "primary", () -> { ticked.forEach(op -> add.accept(RoutingStep.of(op))); ticked.clear(); library.refresh(); renumber.run(); });
        addTicked.setMaxWidth(Double.MAX_VALUE);
        var left = new VBox(8, label("OPERATION LIBRARY", "eyebrow"), search, library, addTicked, hint("Tick several operations and add them in one go, or double-click one."));
        left.setPrefWidth(310);

        // Shortcuts: standard routing, copy from another product, paste from Excel.
        String typeName = type == null ? "basic" : Display.label(type);
        var standard = button("Load standard " + typeName.toLowerCase(Locale.ROOT) + " routing", "secondary", () -> {
            if (!rows.isEmpty() && !confirm("Replace the current operations with the standard " + typeName.toLowerCase(Locale.ROOT) + " routing?")) return;
            app.run(() -> app.backend().routing().standardRouting(app.session(), type), steps -> {
                rows.clear(); rowBox.getChildren().clear(); steps.forEach(add); renumber.run(); });
        });
        var sources = data.products().stream().filter(p -> p.id() != product.id() && data.totals().containsKey(p.id())).toList();
        var copyFrom = new ComboBox<Product>(); copyFrom.getItems().setAll(sources); copyFrom.setPromptText(sources.isEmpty() ? "No other routings" : "Copy from product…");
        copyFrom.setConverter(converter(p -> p.code() + " · " + Display.quantity(data.totals().get(p.id())) + " min")); copyFrom.setDisable(sources.isEmpty());
        copyFrom.valueProperty().addListener((o, a, source) -> {
            if (source == null) return;
            app.run(() -> app.backend().routing().routing(app.session(), source.id()), copied -> {
                rows.clear(); rowBox.getChildren().clear(); copied.steps().forEach(add); renumber.run();
                Platform.runLater(() -> copyFrom.setValue(null));
            });
        });
        var paste = button("Paste from Excel", "secondary", () -> {
            int added = pasteRows(add);
            error.setText(added == 0 ? "Copy rows from Excel first: operation name and minutes (optionally machine in between)." : "");
            renumber.run();
        });
        var blank = button("+ Operation", "secondary", () -> { add.accept(null); renumber.run(); Platform.runLater(() -> rows.getLast().name.requestFocus()); });
        var clear = button("Clear", "secondary", () -> { rows.clear(); rowBox.getChildren().clear(); renumber.run(); });
        var shortcuts = FloorKit.actions(standard, copyFrom, paste, blank, clear);

        var header = new HBox(6, label("#", "chart-head"), label("Operation", "chart-head"), label("Machine", "chart-head"), label("SAM", "chart-head"));
        ((Label) header.getChildren().get(1)).setMinWidth(250); ((Label) header.getChildren().get(2)).setMinWidth(140);
        var right = new VBox(8, label("OPERATIONS IN SEWING ORDER", "eyebrow"), shortcuts, header,
                new ScrollPane(rowBox) {{ setFitToWidth(true); setPrefViewportHeight(300); getStyleClass().add("card-scroll"); }}, summary,
                hint("SAM is entered in minutes with up to three decimals (0.45). Labour per piece = SAM × minute cost ÷ efficiency; set them under Master Data → Operations."), error);
        HBox.setHgrow(right, Priority.ALWAYS);
        var content = new HBox(18, left, right); content.setStyle("-fx-padding: 20;"); content.setPrefWidth(1080);
        dialog.getDialogPane().setContent(content); dialog.setResizable(true);

        var built = new java.util.concurrent.atomic.AtomicReference<List<RoutingStep>>();
        dialog.getDialogPane().lookupButton(save).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            try {
                var steps = new ArrayList<RoutingStep>();
                for (var row : rows) {
                    Long sam = Display.thousandths(row.sam.getText());
                    if (sam == null) throw new IllegalArgumentException("Enter the minutes of \"" + row.name.getText().strip() + "\" (operation " + row.index.getText() + ").");
                    steps.add(new RoutingStep(row.operationId, row.name.getText(), row.machine.getValue(), sam));
                }
                built.set(steps);
            } catch (RegulonException | IllegalArgumentException invalid) { error.setText(invalid.getMessage()); event.consume(); }
        });
        if (dialog.showAndWait().orElse(null) != save) return;
        var steps = built.get();
        app.run(() -> app.backend().routing().saveRouting(app.session(), product.id(), steps), saved -> {
            app.showNotice(saved.steps().isEmpty() ? "Operations removed; labour uses the price list value." : "Operations saved: " + Display.quantity(saved.totalSamMilli()) + " min per piece.");
            reload.run();
        });
    }

    /** Adds rows from clipboard lines: "name ⇥ minutes" or "name ⇥ machine ⇥ minutes". */
    private static int pasteRows(java.util.function.Consumer<RoutingStep> add) {
        var clipboard = Clipboard.getSystemClipboard();
        if (!clipboard.hasString()) return 0;
        int added = 0;
        for (var line : clipboard.getString().replace("\r", "").split("\n")) {
            var parts = line.split("\t");
            if (parts.length < 2 || parts[0].isBlank()) continue;
            try {
                Long sam = Display.thousandths(parts[parts.length - 1].strip());
                if (sam == null) continue;
                Machine machine = parts.length >= 3 ? machine(parts[1]) : Machine.OTHER;
                add.accept(new RoutingStep(null, parts[0].strip(), machine, sam)); added++;
            } catch (RuntimeException skipped) { /* header rows and invalid lines are skipped */ }
        }
        return added;
    }

    private static Machine machine(String text) {
        String value = text.strip().toUpperCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
        for (var machine : Machine.values()) if (machine.name().equals(value) || Display.label(machine).equalsIgnoreCase(text.strip())) return machine;
        return Machine.OTHER;
    }

    private static void shift(List<StepRow> rows, VBox box, StepRow row, int delta, Runnable renumber) {
        int index = rows.indexOf(row), target = index + delta;
        if (target < 0 || target >= rows.size()) return;
        Collections.swap(rows, index, target);
        box.getChildren().setAll(rows.stream().map(r -> (Node) r.node).toList());
        renumber.run();
    }

    // ------------------------------------------------------------------ master data: library and labour settings

    private record LibraryData(List<SewingOperation> library, CostSettings settings) { }

    Node libraryTab(Runnable refresh) {
        var box = new VBox(14, label("Loading operations...", "muted"));
        app.run(() -> new LibraryData(app.backend().routing().library(app.session()), app.backend().pricing().costSettings(app.session())), data -> {
            var table = table(data.library(), col("Code", SewingOperation::code), col("Operation", SewingOperation::name),
                    col("Machine", op -> Display.label(op.machine())), col("SAM (min)", op -> Display.quantity(op.samMilli())));
            var create = button("+ Operation", "primary", () -> operationForm(null, refresh));
            var edit = button("Edit operation", "secondary", () -> operationForm(table.getSelectionModel().getSelectedItem(), refresh));
            edit.disableProperty().bind(table.getSelectionModel().selectedItemProperty().isNull());
            permitted(create, Permission.MANAGE_PRODUCTS); permitted(edit, Permission.MANAGE_PRODUCTS);
            var settings = data.settings();
            var minute = new TextField(Display.amountText(settings.minuteCostMinor())); minute.setPrefWidth(110);
            var efficiency = new TextField(Display.percentText(settings.efficiencyBp())); efficiency.setPrefWidth(90);
            var example = label("", "form-hint"); example.setWrapText(true);
            Runnable preview = () -> {
                try {
                    Long cost = Display.minor(minute.getText()); Integer eff = Display.basisPoints(efficiency.getText(), false);
                    var s = new CostSettings(cost == null ? 0 : cost, eff == null ? 10_000 : eff);
                    example.setText("Example: a 6.3-minute T-shirt costs " + Display.lira(s.labourMinor(6_300)) + " labour per piece; one standard minute costs " + Display.lira(s.labourMinor(1_000)) + ".");
                } catch (RuntimeException invalid) { example.setText("Minute cost in TRY with two decimals; efficiency 10–150 %."); }
            };
            minute.textProperty().addListener((o, a, b) -> preview.run()); efficiency.textProperty().addListener((o, a, b) -> preview.run()); preview.run();
            var saveSettings = button("Save labour settings", "primary", () -> {
                try {
                    Long cost = Display.minor(minute.getText()); Integer eff = Display.basisPoints(efficiency.getText(), false);
                    if (cost == null || eff == null) throw new IllegalArgumentException("Enter both values.");
                    var value = new CostSettings(cost, eff);
                    app.run(() -> app.backend().pricing().saveCostSettings(app.session(), value), ignored -> { app.showNotice("Labour settings saved."); refresh.run(); });
                } catch (RegulonException | IllegalArgumentException invalid) { app.showNotice(invalid.getMessage() == null ? "Check the values." : invalid.getMessage()); }
            });
            permitted(saveSettings, Permission.MANAGE_COSTING);
            minute.setDisable(!app.can(Permission.MANAGE_COSTING)); efficiency.setDisable(!app.can(Permission.MANAGE_COSTING));
            var settingsRow = new HBox(10, label("Minute cost (TRY)", "field-label"), minute, label("Line efficiency (%)", "field-label"), efficiency, saveSettings);
            settingsRow.setAlignment(Pos.CENTER_LEFT);
            box.getChildren().setAll(panel("Labour from standard minutes", settingsRow, example,
                    note("Products with an operation list take their labour from it; products without one keep the labour entered on their price list.")),
                    new HBox(10, create, edit), table);
        });
        return box;
    }

    private void operationForm(SewingOperation current, Runnable refresh) {
        var form = new EntryForm(app.window(), current == null ? "New operation" : "Operation - " + current.code());
        if (current == null) form.text("code", "Code", "");
        form.text("name", "Operation", current == null ? "" : current.name())
                .pick("machine", "Machine", List.of(Machine.values()), Display::label)
                .text("sam", "Standard minutes (e.g. 0.45)", current == null ? "" : Display.quantity(current.samMilli()))
                .note(current == null ? "The code cannot change later." : "Changing minutes here does not change routings that already use this operation.");
        form.show().ifPresent(v -> {
            try {
                Long sam = Display.thousandths(v.text("sam"));
                if (sam == null) throw new IllegalArgumentException("Enter the minutes.");
                var machine = v.choice("machine", Machine.class); String name = v.text("name");
                if (current == null) { String code = v.text("code");
                    app.run(() -> app.backend().routing().createOperation(app.session(), code, name, machine, sam), ignored -> refresh.run()); }
                else app.run(() -> app.backend().routing().updateOperation(app.session(), current.id(), name, machine, sam), ignored -> refresh.run());
            } catch (IllegalArgumentException invalid) { app.showNotice(invalid.getMessage()); }
        });
    }

    // ------------------------------------------------------------------ helpers

    private boolean confirm(String question) {
        var alert = new Alert(Alert.AlertType.CONFIRMATION, question, ButtonType.OK, ButtonType.CANCEL); alert.initOwner(app.window()); alert.setHeaderText(null);
        return alert.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK;
    }

    private static Button small(String text) {
        var b = new Button(text); b.getStyleClass().add("secondary"); b.setStyle("-fx-min-width: 32px; -fx-pref-width: 32px; -fx-padding: 5 0 5 0;"); return b;
    }

    private void permitted(Node node, Permission permission) { node.setVisible(app.can(permission)); node.setManaged(node.isVisible()); }

}
