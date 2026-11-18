package com.regulon.desktop;

import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.GridPane;
import javafx.stage.Window;
import javafx.util.StringConverter;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;

/** Values are copied on the FX thread before a service operation is queued. */
final class EntryForm {
    private final Dialog<Values> dialog = new Dialog<>();
    private final GridPane grid = new GridPane();
    private final Map<String, Supplier<Object>> values = new LinkedHashMap<>();
    private int row;
    EntryForm(Window owner, String title) {
        dialog.initOwner(owner); dialog.setTitle(title); dialog.setHeaderText(title);
        dialog.getDialogPane().getStylesheets().add(getClass().getResource("regulon.css").toExternalForm());
        dialog.getDialogPane().getButtonTypes().addAll(new ButtonType("Save", ButtonBar.ButtonData.OK_DONE), ButtonType.CANCEL);
        grid.setHgap(16); grid.setVgap(14); grid.setPadding(new Insets(16)); grid.setPrefWidth(560);
        var scroll = new ScrollPane(grid); scroll.setFitToWidth(true); scroll.setPrefViewportHeight(370);
        dialog.getDialogPane().setContent(scroll); dialog.setResizable(true);
        dialog.setResultConverter(button -> {
            if (button.getButtonData() != ButtonBar.ButtonData.OK_DONE) return null;
            var copied = new HashMap<String, Object>(); values.forEach((key, source) -> copied.put(key, source.get()));
            return new Values(Collections.unmodifiableMap(copied));
        });
    }
    EntryForm text(String key, String title, String initial) {
        var field = new TextField(initial); field.setId("entry-" + key); add(title, field); values.put(key, field::getText); return this;
    }
    EntryForm date(String key, String title, LocalDate initial) {
        var date = new DatePicker(initial); date.setEditable(false); add(title, date); values.put(key, date::getValue); return this;
    }
    EntryForm secret(String key, String title) {
        var field = new PasswordField(); add(title, field);
        values.put(key, () -> { var secret = field.getText().toCharArray(); field.clear(); return secret; }); return this;
    }
    EntryForm check(String key, String title, boolean initial) {
        var field = new CheckBox(title); field.setSelected(initial); grid.add(field, 0, row++, 2, 1); values.put(key, field::isSelected); return this;
    }
    <T> EntryForm pick(String key, String title, List<T> options, Function<T, String> display) {
        return pick(key, title, options, null, display);
    }
    <T> EntryForm pick(String key, String title, List<T> options, T initial, Function<T, String> display) {
        var picker = new ComboBox<T>(); picker.getItems().setAll(options); picker.setMaxWidth(Double.MAX_VALUE); picker.setId("entry-" + key);
        picker.setConverter(new StringConverter<>() {
            @Override public String toString(T value) { return value == null ? "Select…" : display.apply(value); }
            @Override public T fromString(String value) { throw new UnsupportedOperationException(); }
        });
        picker.setPromptText("Select…");
        if (initial != null) picker.getSelectionModel().select(initial);
        else if (options.size() == 1) picker.getSelectionModel().selectFirst();
        add(title, picker); values.put(key, picker::getValue); return this;
    }
    EntryForm note(String text) { var label = new Label(text); label.setWrapText(true); label.getStyleClass().add("muted"); grid.add(label, 0, row++, 2, 1); return this; }
    private void add(String title, Node input) { grid.add(new Label(title), 0, row); grid.add(input, 1, row++); GridPane.setHgrow(input, javafx.scene.layout.Priority.ALWAYS); }
    Optional<Values> show() { return dialog.showAndWait(); }

    record Values(Map<String, Object> fields) {
        String text(String key) { return Objects.toString(fields.get(key), "").strip(); }
        long whole(String key) { return decimal(key, 0); }
        long fixed(String key) { return decimal(key, 3); }
        long money(String key) { return decimal(key, 2); }
        private long decimal(String key, int scale) {
            String text = text(key);
            if (!text.matches("[0-9]+([.,][0-9]+)?")) throw new IllegalArgumentException("Enter a positive number without thousands separators.");
            try { return new BigDecimal(text.replace(',', '.')).movePointRight(scale).longValueExact(); }
            catch (ArithmeticException invalid) { throw new IllegalArgumentException("Number exceeds the permitted size or decimal precision."); }
        }
        <T> T choice(String key, Class<T> type) {
            var result = fields.get(key); if (result == null) throw new IllegalArgumentException("Complete the selection fields."); return type.cast(result);
        }
        LocalDate date(String key) { return choice(key, LocalDate.class); }
        boolean checked(String key) { return Boolean.TRUE.equals(fields.get(key)); }
        char[] secret(String key) { return choice(key, char[].class); }
    }
}
