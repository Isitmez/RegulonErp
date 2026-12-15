package com.regulon.desktop;

import com.regulon.inventory.domain.MaterialUnit;
import javafx.beans.binding.Bindings;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.prefs.Preferences;
import static com.regulon.desktop.RegulonDesktop.*;

/** Small building blocks shared by the shop-floor screens (cutting, sewing, inventory, costing). */
final class FloorKit {
    static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private FloorKit() { }

    static VBox kpi(String title, String value, String caption) {
        var box = new VBox(8, label(title, "muted"), label(value, "stat-value"), label(caption, "form-hint"));
        box.getStyleClass().add("stat-tile"); box.setMaxWidth(Double.MAX_VALUE); return box;
    }

    /** At most three figures per screen keep the page readable at a glance. */
    static HBox kpis(VBox... tiles) {
        if (tiles.length > 3) throw new IllegalArgumentException("A screen shows at most three KPI tiles");
        var row = new HBox(14, tiles);
        row.getChildren().forEach(n -> HBox.setHgrow(n, Priority.ALWAYS));
        return row;
    }

    /** "m", "kg" or "pcs". */
    static String unit(MaterialUnit unit) { return switch (unit) { case METER -> "m"; case KILOGRAM -> "kg"; case PIECE -> "pcs"; }; }

    /** A quantity in thousandths with its short unit: "12.5 m". */
    static String qty(long thousandths, MaterialUnit unit) { return Display.quantity(thousandths) + " " + unit(unit); }

    /** Basis points with a sign and one decimal: "+3.4%", "-1.0%", "—" for null. */
    static String signed(Integer bp) {
        if (bp == null) return "—";
        return (bp > 0 ? "+" : "") + BigDecimal.valueOf(bp, 2).setScale(1, java.math.RoundingMode.HALF_UP).toPlainString() + "%";
    }

    static String date(LocalDate date) { return date == null ? "—" : DATE.format(date); }

    /** Due date with a late marker. */
    static String due(LocalDate date) { return date == null ? "—" : DATE.format(date) + (date.isBefore(LocalDate.now()) ? "  · late" : ""); }

    /** A button acting on the selected row, enabled only when a row is selected and {@code allowed} accepts it. */
    static <T> Button action(String title, Predicate<T> allowed, Consumer<T> work, TableView<T> table) {
        var b = button(title, "secondary", () -> { var row = table.getSelectionModel().getSelectedItem(); if (row != null) work.accept(row); });
        b.disableProperty().bind(Bindings.createBooleanBinding(() -> table.getSelectionModel().getSelectedItem() == null
                || !allowed.test(table.getSelectionModel().getSelectedItem()), table.getSelectionModel().selectedItemProperty()));
        return b;
    }

    static void primary(Button button) { button.getStyleClass().remove("secondary"); button.getStyleClass().add("primary"); }

    /**
     * One clear next step: the first permitted button stays as the primary button, every other button goes into a
     * "More ▾" menu that follows the buttons' enabled and visible state. Exports are never the primary step. Rows of
     * buttons (e.g. export) are flattened; other controls (filters, pickers) are kept as they are, before the buttons.
     */
    static HBox actions(Node... nodes) {
        var buttons = new java.util.ArrayList<Button>(); var others = new java.util.ArrayList<Node>();
        for (var node : nodes) collect(node, buttons, others);
        var bar = new HBox(8); bar.setAlignment(javafx.geometry.Pos.CENTER_LEFT); bar.getChildren().addAll(others);
        var first = buttons.stream().filter(b -> b.isVisible() && !b.getText().startsWith("Export")).findFirst().orElse(null);
        if (first != null) { primary(first); first.setMinWidth(Region.USE_PREF_SIZE); bar.getChildren().add(first); }
        var more = new MenuButton("More"); more.getStyleClass().addAll("secondary", "more-button"); more.setMinWidth(Region.USE_PREF_SIZE);
        for (var button : buttons) {
            if (button == first) continue;
            var item = new MenuItem(button.getText());
            item.disableProperty().bind(button.disableProperty());
            item.visibleProperty().bind(button.visibleProperty());
            item.setOnAction(e -> button.fire());
            more.getItems().add(item);
        }
        more.visibleProperty().bind(Bindings.createBooleanBinding(() -> more.getItems().stream().anyMatch(MenuItem::isVisible),
                more.getItems().stream().map(MenuItem::visibleProperty).toArray(javafx.beans.Observable[]::new)));
        more.managedProperty().bind(more.visibleProperty());
        if (!more.getItems().isEmpty()) bar.getChildren().add(more);
        return bar;
    }

    private static void collect(Node node, java.util.List<Button> buttons, java.util.List<Node> others) {
        if (node instanceof Button button && !button.getStyleClass().contains("icon-button")) buttons.add(button);
        else if (node instanceof Pane pane && !pane.getChildren().isEmpty() && pane.getChildren().stream().allMatch(n -> n instanceof Button || n instanceof Pane))
            for (var child : List.copyOf(pane.getChildren())) collect(child, buttons, others);
        else others.add(node);
    }

    static void visible(boolean allowed, Region... nodes) { for (var n : nodes) { n.setVisible(allowed); n.setManaged(allowed); } }

    /** A column showing a coloured chip; {@code style} picks the chip class from the row (e.g. state-done). */
    static <T> TableColumn<T, String> chip(String title, Function<T, String> text, Function<T, String> style) {
        var column = new TableColumn<T, String>(title); column.setSortable(false); column.setMinWidth(120);
        column.setCellValueFactory(row -> new ReadOnlyStringWrapper(text.apply(row.getValue())));
        column.setCellFactory(ignored -> new TableCell<>() {
            @Override protected void updateItem(String value, boolean empty) {
                super.updateItem(value, empty); setText(null);
                if (empty || value == null || getTableRow() == null || getTableRow().getItem() == null) { setGraphic(null); return; }
                var chip = label(value, "status-chip"); var css = style.apply(getTableRow().getItem());
                if (css != null) chip.getStyleClass().add(css);
                setGraphic(chip);
            }
        });
        return column;
    }

    /** A column whose text gets a style class (e.g. plan-late) chosen from the row. */
    static <T> TableColumn<T, String> styled(String title, Function<T, String> text, Function<T, String> style) {
        var column = new TableColumn<T, String>(title); column.setSortable(false); column.setMinWidth(110);
        column.setCellValueFactory(row -> new ReadOnlyStringWrapper(text.apply(row.getValue())));
        column.setCellFactory(ignored -> new TableCell<>() {
            @Override protected void updateItem(String value, boolean empty) {
                super.updateItem(value, empty);
                getStyleClass().removeAll("plan-late", "plan-ok");
                setText(empty ? null : value);
                if (!empty && getTableRow() != null && getTableRow().getItem() != null) {
                    var css = style.apply(getTableRow().getItem());
                    if (css != null) getStyleClass().add(css);
                }
            }
        });
        return column;
    }

    /** Toggle buttons for table views, remembering the last choice per screen. */
    static ToggleGroup views(HBox holder, Preferences prefs, List<String> options) {
        var group = new ToggleGroup(); holder.getStyleClass().add("view-switch");
        for (var option : options) { var t = new ToggleButton(option); t.setToggleGroup(group); t.setUserData(option); t.getStyleClass().add("view-toggle"); holder.getChildren().add(t); }
        String remembered = options.getFirst();
        try { remembered = prefs.get("view", remembered); } catch (RuntimeException ignored) { /* default view */ }
        for (var toggle : group.getToggles()) if (toggle.getUserData().equals(remembered)) group.selectToggle(toggle);
        if (group.getSelectedToggle() == null) group.selectToggle(group.getToggles().getFirst());
        group.selectedToggleProperty().addListener((o, a, b) -> {
            if (b == null) { group.selectToggle(a); return; }
            try { prefs.put("view", (String) b.getUserData()); } catch (RuntimeException ignored) { /* optional preference */ }
        });
        return group;
    }

    /** A panel heading with a title on the left and nodes on the right. */
    static HBox heading(String title, javafx.scene.Node... right) {
        var space = new Region(); HBox.setHgrow(space, Priority.ALWAYS);
        var head = new HBox(10, label(title, "section-title"), space); head.getChildren().addAll(right); head.setAlignment(Pos.CENTER_LEFT);
        return head;
    }

    static boolean confirm(RegulonDesktop app, String header, String question) {
        var alert = new Alert(Alert.AlertType.CONFIRMATION, question, ButtonType.OK, ButtonType.CANCEL);
        alert.initOwner(app.window()); alert.setHeaderText(header);
        Optional<ButtonType> answer = alert.showAndWait();
        return answer.orElse(ButtonType.CANCEL) == ButtonType.OK;
    }

    /** A grid number field: right aligned, fixed width. */
    static TextField cell(String text, double width) {
        var field = new TextField(text); field.setPrefWidth(width); field.setMaxWidth(width); field.setAlignment(Pos.CENTER_RIGHT); field.getStyleClass().add("grid-cell");
        return field;
    }

    static void invalid(TextField field, boolean invalid) {
        if (invalid) { if (!field.getStyleClass().contains("grid-invalid")) field.getStyleClass().add("grid-invalid"); }
        else field.getStyleClass().remove("grid-invalid");
    }

    /** Parses a whole number from a cell; blank = 0; anything else → -1. */
    static long whole(TextField field) {
        var text = field.getText() == null ? "" : field.getText().strip();
        if (text.isEmpty()) return 0;
        return text.matches("[0-9]{1,9}") ? Long.parseLong(text) : -1;
    }

    /** A wrapping hint line that keeps its full height inside dialogs. */
    /** A short note: only the first sentence is shown; the full text, when longer, is on hover (marked ⓘ). */
    static Label hint(String text) {
        var label = brief(text, "form-hint"); label.setWrapText(true); label.setMaxWidth(Double.MAX_VALUE); label.setMinHeight(Region.USE_PREF_SIZE);
        return label;
    }

    static Label brief(String text, String style) {
        String first = firstSentence(text);
        var label = label(first.equals(text) ? text : first + "  ⓘ", style);
        if (!first.equals(text)) { var tip = new Tooltip(text); tip.setWrapText(true); tip.setMaxWidth(420); tip.setShowDelay(javafx.util.Duration.millis(200)); label.setTooltip(tip); }
        return label;
    }

    /** Text up to the first ". " that is followed by a capital letter (so "e.g. 3" or "1.5 m" do not split). */
    static String firstSentence(String text) {
        if (text == null) return "";
        for (int i = 0; i + 2 < text.length(); i++)
            if (text.charAt(i) == '.' && text.charAt(i + 1) == ' ' && Character.isUpperCase(text.charAt(i + 2))
                    && !text.startsWith("e.g", Math.max(0, i - 3)) && !text.startsWith("i.e", Math.max(0, i - 3))) return text.substring(0, i + 1);
        return text;
    }

    /** Tabs sized to the selected tab's table instead of the tab pane's default height. */
    static TabPane tabs(Tab... tabs) {
        var pane = new TabPane(tabs);
        Runnable fit = () -> {
            var selected = pane.getSelectionModel().getSelectedItem();
            if (selected != null && selected.getContent() instanceof Region region && region.getPrefHeight() > 0) pane.setPrefHeight(region.getPrefHeight() + 56);
        };
        pane.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> fit.run());
        fit.run();
        pane.setMinHeight(Region.USE_PREF_SIZE); pane.setMaxHeight(Region.USE_PREF_SIZE);
        return pane;
    }

    /** A column that keeps exactly this width as its minimum and preferred width. */
    static <T> TableColumn<T, String> fixed(TableColumn<T, String> column, double width) { column.setMinWidth(width); column.setPrefWidth(width); return column; }

    /** A column with a preferred width (long codes such as demo order numbers). */
    static <T> TableColumn<T, String> wide(TableColumn<T, String> column, double width) { column.setPrefWidth(width); return column; }

    static Dialog<ButtonType> dialog(RegulonDesktop app, String title) {
        var dialog = new Dialog<ButtonType>(); dialog.initOwner(app.window()); dialog.setTitle(title);
        dialog.getDialogPane().getStylesheets().add(FloorKit.class.getResource("regulon.css").toExternalForm());
        dialog.setResizable(true);
        return dialog;
    }

    /** A column with a small progress bar and a caption, e.g. pieces shipped of ordered. */
    static <T> TableColumn<T, String> meter(String title, java.util.function.ToDoubleFunction<T> ratio, Function<T, String> text) {
        var column = new TableColumn<T, String>(title); column.setSortable(false); column.setMinWidth(170); column.setPrefWidth(190);
        column.setCellValueFactory(row -> new ReadOnlyStringWrapper(text.apply(row.getValue())));
        column.setCellFactory(ignored -> new TableCell<>() {
            @Override protected void updateItem(String value, boolean empty) {
                super.updateItem(value, empty); setText(null);
                if (empty || value == null || getTableRow() == null || getTableRow().getItem() == null) { setGraphic(null); return; }
                double r = ratio.applyAsDouble(getTableRow().getItem());
                var bar = Charts.bar(r, r >= 0.999 ? "meter-green" : r >= 0.5 ? "meter-blue" : "meter-violet"); bar.setPrefWidth(64); bar.setMaxWidth(64); bar.setMinWidth(64);
                var box = new HBox(8, bar, label(value, "grid-total")); box.setAlignment(Pos.CENTER_LEFT);
                setGraphic(box);
            }
        });
        return column;
    }

    /** A combo box listing {@code items} through {@code text}. */
    static <T> ComboBox<T> picker(List<T> items, Function<T, String> text) {
        var box = new ComboBox<T>(); box.getItems().setAll(items); box.setMaxWidth(Double.MAX_VALUE); box.setPrefWidth(360);
        box.setConverter(converter(text)); box.setPromptText("Select…");
        return box;
    }

    /** A label/field grid for dialogs. */
    static GridPane form() {
        var grid = new GridPane(); grid.setHgap(12); grid.setVgap(10);
        var labels = new ColumnConstraints(); labels.setMinWidth(130);
        var fields = new ColumnConstraints(); fields.setHgrow(Priority.ALWAYS); fields.setFillWidth(true);
        grid.getColumnConstraints().addAll(labels, fields);
        return grid;
    }

    static void row(GridPane form, String title, javafx.scene.Node input) { form.addRow(form.getRowCount(), label(title, "field-label"), input); }

    /** Numbered steps with check marks for the finished ones and a line between steps. */
    static HBox stepper(String[] titles, String[] captions, boolean[] done, boolean stopped) {
        int current = 0; while (current < done.length && done[current]) current++;
        var row = new HBox(0); row.setAlignment(Pos.CENTER_LEFT); row.getStyleClass().add("stepper");
        for (int i = 0; i < titles.length; i++) {
            boolean now = i == current && !stopped;
            var circle = label(done[i] ? "✓" : Integer.toString(i + 1), done[i] ? "step-done" : now ? "step-current" : "step-todo");
            var step = new VBox(6, circle, label(titles[i], now ? "step-title-current" : "step-title"), label(captions[i], "form-hint"));
            step.setAlignment(Pos.CENTER); step.setMinWidth(112);
            row.getChildren().add(step);
            if (i < titles.length - 1) { var line = new Region(); line.getStyleClass().add(done[i] && done[i + 1] ? "step-line-done" : "step-line"); HBox.setHgrow(line, Priority.ALWAYS); line.setMinWidth(16); row.getChildren().add(line); }
        }
        return row;
    }

    /** Whole days from an ISO instant (UTC) to now; 0 for null. */
    static long daysSince(String utc) {
        if (utc == null) return 0;
        try { return Math.max(0, java.time.Duration.between(java.time.Instant.parse(utc), java.time.Instant.now()).toDays()); }
        catch (RuntimeException unparsable) { return 0; }
    }

    /** The local date of an ISO instant (UTC), or null. */
    static LocalDate localDate(String utc) {
        if (utc == null) return null;
        try { return java.time.Instant.parse(utc).atZone(java.time.ZoneId.systemDefault()).toLocalDate(); }
        catch (RuntimeException unparsable) { return null; }
    }
}
