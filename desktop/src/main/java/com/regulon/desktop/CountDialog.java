package com.regulon.desktop;

import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.inventory.domain.StockCount;
import com.regulon.security.domain.Permission;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.util.*;
import static com.regulon.desktop.FloorKit.*;
import static com.regulon.desktop.RegulonDesktop.*;

/**
 * Stock count entry: every lot and roll of the warehouse with its expected quantity, a counted cell per line (Excel
 * paste, keyboard), live differences and their value. Save keeps the entry; Save &amp; post turns differences into
 * stock adjustments. Posted or cancelled counts open read-only.
 */
final class CountDialog {
    private final RegulonDesktop app;
    CountDialog(RegulonDesktop app) { this.app = app; }

    private record Row(StockCount.Line line, TextField counted, Label difference, List<Node> nodes) { }

    void open(long countId, Runnable done) {
        app.run(() -> app.backend().stockControl().count(app.session(), countId), count -> show(count, done));
    }

    private void show(StockCount count, Runnable done) {
        boolean editable = count.status() == StockCount.Status.DRAFT && app.can(Permission.MANAGE_INVENTORY);
        var dialog = dialog(app, "Stock count " + count.countNumber() + " · " + count.warehouse());
        var save = new ButtonType("Save", ButtonBar.ButtonData.APPLY);
        var post = new ButtonType("Save & post", ButtonBar.ButtonData.OK_DONE);
        if (editable) dialog.getDialogPane().getButtonTypes().addAll(post, save);
        dialog.getDialogPane().getButtonTypes().add(editable ? ButtonType.CANCEL : ButtonType.CLOSE);

        var search = new TextField(); search.setPromptText("Find material, lot or roll…"); search.setPrefWidth(260);
        var grid = new GridPane(); grid.setHgap(12); grid.setVgap(6);
        String[] heads = {"Material", "Lot / roll", "Expected", "Counted", "Difference", ""};
        for (int i = 0; i < heads.length; i++) grid.add(label(heads[i], "chart-head"), i, 0);
        var rows = new ArrayList<Row>();
        for (var line : count.lines()) {
            int r = rows.size() + 1;
            var material = label(line.materialCode() + " · " + line.materialName(), "defect-name");
            var lot = label(line.lotCode() + (line.rollCode().isEmpty() ? "" : " / " + line.rollCode()), "muted");
            var expected = label(qty(line.expected(), line.unit()), "muted");
            var counted = cell(line.counted() == null ? "" : Display.quantity(line.counted()), 100); counted.setDisable(!editable);
            var difference = label("", "grid-total");
            var flag = label(line.moved() && count.status() == StockCount.Status.DRAFT ? "moved during count" : "", "badge-risk");
            if (flag.getText().isEmpty()) flag.setVisible(false);
            grid.add(material, 0, r); grid.add(lot, 1, r); grid.add(expected, 2, r); grid.add(new HBox(6, counted, label(unit(line.unit()), "muted")) {{ setAlignment(Pos.CENTER_LEFT); }}, 3, r);
            grid.add(difference, 4, r); grid.add(flag, 5, r);
            rows.add(new Row(line, counted, difference, List.of(material, lot, expected, grid.getChildren().get(grid.getChildren().size() - 3), difference, flag)));
        }
        var summary = label("", "section-title"); var error = label("", "error"); error.setWrapText(true);
        Runnable refresh = () -> {
            long counted = 0, differences = 0, value = 0; boolean bad = false;
            for (var row : rows) {
                Long q = parse(row);
                invalid(row.counted(), q != null && q < 0);
                if (q == null || q < 0) { row.difference().setText(""); bad |= q != null; continue; }
                counted++;
                long diff = q - row.line().expected();
                row.difference().setText(diff == 0 ? "0" : (diff > 0 ? "+" : "−") + qty(Math.abs(diff), row.line().unit()));
                row.difference().getStyleClass().removeAll("plan-late", "plan-ok");
                if (diff != 0) { differences++; row.difference().getStyleClass().add(diff < 0 ? "plan-late" : "plan-ok");
                    if (row.line().unitCostMinor() != null) value += Math.round(Math.abs(diff) / 1000.0 * row.line().unitCostMinor()) * Long.signum(diff); }
            }
            summary.setText(counted + " / " + rows.size() + " lots counted · " + differences + " difference(s) · value " + (value > 0 ? "+" : "") + Display.lira(value));
            error.setText(bad ? "Counted quantities: up to three decimals; pieces in whole units." : "");
        };
        search.textProperty().addListener((o, a, term) -> {
            var needle = term.strip().toLowerCase(Locale.ROOT);
            for (var row : rows) {
                boolean show = needle.isEmpty() || (row.line().materialCode() + " " + row.line().materialName() + " " + row.line().lotCode() + " " + row.line().rollCode()).toLowerCase(Locale.ROOT).contains(needle);
                for (var node : row.nodes()) { node.setVisible(show && (node != row.nodes().getLast() || !((Label) node).getText().isEmpty())); node.setManaged(show); }
                row.counted().setDisable(!editable || !show);
            }
        });
        var cells = new TextField[rows.size()][1];
        for (int i = 0; i < rows.size(); i++) cells[i][0] = rows.get(i).counted();
        GridKeys.install(cells, value -> value.replaceAll("[^0-9.,]", ""), refresh);
        var same = button("Counted = expected for empty lines", "secondary", () -> rows.stream().filter(r -> !r.counted().isDisabled() && r.counted().getText().isBlank())
                .forEach(r -> r.counted().setText(Display.quantity(r.line().expected()))));
        var clear = button("Clear", "secondary", () -> rows.stream().filter(r -> !r.counted().isDisabled()).forEach(r -> r.counted().setText("")));
        visible(editable, same, clear);
        var facts = new FlowPane(6, 6, label(Display.status(count.status()), "spec-chip"), label("Started " + Display.time(count.createdAt()), "spec-chip"));
        if (count.postedAt() != null) facts.getChildren().add(label("Posted " + Display.time(count.postedAt()), "spec-chip"));
        if (count.note() != null) facts.getChildren().add(label(count.note(), "spec-chip"));
        var tools = new HBox(8, search, same, clear); tools.setAlignment(Pos.CENTER_LEFT);
        var content = new VBox(12, facts, tools, new ScrollPane(grid) {{ setFitToWidth(true); setPrefViewportHeight(Math.min(480, 60 + 42 * rows.size())); getStyleClass().add("card-scroll"); }},
                summary, hint(editable ? "Count the rolls and enter what you find; leave a line empty to skip it. Enter and arrows move down, Ctrl+V pastes a column from Excel. "
                        + "Posting adjusts stock to the counted quantities in one step." : "This count is " + Display.status(count.status()).toLowerCase(Locale.ROOT) + " and can no longer change."), error);
        content.setStyle("-fx-padding: 20;"); content.setPrefWidth(900);
        dialog.getDialogPane().setContent(content);
        refresh.run();
        if (editable) Platform.runLater(() -> rows.stream().filter(r -> r.counted().getText().isBlank()).findFirst().orElse(rows.getFirst()).counted().requestFocus());

        var built = new java.util.concurrent.atomic.AtomicReference<Map<Long, Long>>();
        for (var type : editable ? List.of(save, post) : List.<ButtonType>of())
            dialog.getDialogPane().lookupButton(type).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
                var counted = new LinkedHashMap<Long, Long>();
                for (var row : rows) {
                    Long q = parse(row);
                    if (q != null && q < 0) { error.setText(row.line().materialCode() + " " + row.line().lotCode() + ": check the counted quantity."); event.consume(); return; }
                    if (q != null || row.line().counted() != null) counted.put(row.line().lotId(), q);
                }
                if (type == post && counted.values().stream().noneMatch(Objects::nonNull)) { error.setText("Enter at least one counted quantity before posting."); event.consume(); return; }
                if (type == post && !confirm(app, "Post " + count.countNumber() + "?", summary.getText() + ". Stock is adjusted to the counted quantities; this cannot be undone.")) { event.consume(); return; }
                built.set(counted);
            });
        var result = dialog.showAndWait().orElse(ButtonType.CANCEL);
        if (!editable || (result != save && result != post)) return;
        var counted = built.get();
        app.run(() -> {
            var b = app.backend(); var s = app.session();
            var saved = counted.isEmpty() ? b.stockControl().count(s, count.id()) : b.stockControl().saveCounts(s, count.id(), counted);
            return result == post ? b.stockControl().postCount(s, count.id()) : saved;
        }, c -> {
            app.showNotice(c.status() == StockCount.Status.POSTED ? c.countNumber() + " posted: " + c.differences() + " adjustment(s)." : c.countNumber() + " saved: " + c.countedLines() + " lot(s) counted.");
            done.run();
        });
    }

    /** Counted thousandths, null when empty, -1 when invalid. */
    private static Long parse(Row row) {
        var text = row.counted().getText() == null ? "" : row.counted().getText().strip();
        if (text.isEmpty()) return null;
        if (text.equals("0")) return 0L;
        try {
            long value = Display.thousandths(text);
            return row.line().unit() == MaterialUnit.PIECE && value % 1000 != 0 ? -1L : value;
        } catch (IllegalArgumentException invalid) { return -1L; }
    }
}
