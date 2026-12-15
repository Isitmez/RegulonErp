package com.regulon.desktop;

import com.regulon.sewing.domain.SewingBoard;
import com.regulon.sewing.domain.SewingOutputInput;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.time.LocalDate;
import java.util.*;
import static com.regulon.desktop.FloorKit.*;
import static com.regulon.desktop.RegulonDesktop.*;

/**
 * A day's sewing output for all open work in one grid: finished and rejected pieces per batch, a reason for rejects,
 * filter by line, Excel paste and live totals with earned standard minutes. Posted in one transaction.
 */
final class DailyOutputDialog {
    private final RegulonDesktop app;
    DailyOutputDialog(RegulonDesktop app) { this.app = app; }

    private record Row(SewingBoard.Work work, TextField finished, TextField rejected, TextField reason, List<Node> nodes) { }

    void open(SewingBoard board, String lineCode, Runnable done) {
        var open = board.work().stream().filter(w -> w.available() > 0).toList();
        if (open.isEmpty()) { app.showNotice("There is no open sewing work to record."); return; }
        var dialog = dialog(app, "Daily output");
        var save = new ButtonType("Record output", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(save, ButtonType.CANCEL);
        var day = new DatePicker(LocalDate.now()); day.setId("output-day");
        var lines = new ComboBox<String>(); lines.getItems().add("All lines");
        open.stream().map(w -> w.lineCode() == null ? "Unassigned" : w.lineCode()).distinct().sorted().forEach(lines.getItems()::add);
        lines.setValue(lineCode != null && lines.getItems().contains(lineCode) ? lineCode : "All lines");

        var grid = new GridPane(); grid.setHgap(10); grid.setVgap(6);
        String[] heads = {"Line", "Sewing", "Style · size · colour", "To sew", "Finished", "Rejected", "Reject reason"};
        for (int i = 0; i < heads.length; i++) grid.add(label(heads[i], "chart-head"), i, 0);
        var rows = new ArrayList<Row>();
        for (var w : open) {
            int r = rows.size() + 1;
            var line = label(w.lineCode() == null ? "—" : w.lineCode(), "muted");
            var number = label(w.sewingNumber(), "grid-total");
            var style = label(w.productCode() + " · " + w.size() + " · " + Display.title(w.colour()), "defect-name");
            var toSew = label(Display.number(w.available()), "muted"); toSew.setMinWidth(60);
            var finished = cell("", 80); var rejected = cell("", 80); var reason = new TextField(); reason.setPrefWidth(200); reason.setPromptText("only for rejects");
            grid.add(line, 0, r); grid.add(number, 1, r); grid.add(style, 2, r); grid.add(toSew, 3, r); grid.add(finished, 4, r); grid.add(rejected, 5, r); grid.add(reason, 6, r);
            rows.add(new Row(w, finished, rejected, reason, List.of(line, number, style, toSew, finished, rejected, reason)));
        }
        var summary = label("", "section-title"); var error = label("", "error"); error.setWrapText(true);
        Runnable refresh = () -> {
            long filled = 0, finished = 0, rejected = 0, earned = 0; boolean bad = false;
            for (var row : rows) {
                long f = whole(row.finished()), x = whole(row.rejected());
                boolean wrong = f < 0 || x < 0 || f + x > row.work().available();
                invalid(row.finished(), wrong); invalid(row.rejected(), wrong);
                boolean needsReason = x > 0 && row.reason().getText().isBlank();
                invalid(row.reason(), needsReason);
                bad |= wrong || needsReason;
                if (!wrong && f + x > 0) { filled++; finished += f; rejected += x; if (row.work().samMilli() != null) earned += f * row.work().samMilli(); }
            }
            summary.setText(filled + " batch(es) · " + Display.number(finished) + " finished · " + Display.number(rejected) + " rejected · "
                    + Display.number(Math.round(earned / 1000.0)) + " standard minutes earned");
            error.setText(bad ? "Red cells: finished + rejected cannot exceed what is left to sew, and rejects need a reason." : "");
        };
        Runnable filter = () -> {
            var code = lines.getValue();
            for (var row : rows) {
                boolean show = code == null || code.equals("All lines") || code.equals(row.work().lineCode() == null ? "Unassigned" : row.work().lineCode());
                for (var node : row.nodes()) { node.setVisible(show); node.setManaged(show); }
                row.finished().setDisable(!show); row.rejected().setDisable(!show); row.reason().setDisable(!show);
            }
        };
        lines.valueProperty().addListener((o, a, b) -> filter.run());
        var cells = new TextField[rows.size()][2];
        for (int i = 0; i < rows.size(); i++) { cells[i][0] = rows.get(i).finished(); cells[i][1] = rows.get(i).rejected(); }
        GridKeys.install(cells, GridKeys::digits, refresh);
        for (var row : rows) row.reason().textProperty().addListener((o, a, b) -> refresh.run());
        var fill = button("Fill what is left", "secondary", () -> rows.stream().filter(r -> !r.finished().isDisabled())
                .forEach(r -> r.finished().setText(Long.toString(Math.max(0, r.work().available() - Math.max(0, whole(r.rejected())))))));
        var clear = button("Clear", "secondary", () -> rows.forEach(r -> { r.finished().setText(""); r.rejected().setText(""); r.reason().setText(""); }));
        var top = new HBox(10, label("Day", "field-label"), day, label("Line", "field-label"), lines, fill, clear); top.setAlignment(Pos.CENTER_LEFT);
        var content = new VBox(12, top, new ScrollPane(grid) {{ setFitToWidth(true); setPrefViewportHeight(Math.min(460, 60 + 44 * rows.size())); getStyleClass().add("card-scroll"); }},
                summary, hint("Enter and arrow keys move between cells; Ctrl+V pastes finished / rejected columns from Excel. Empty rows are skipped; the whole entry is saved together."), error);
        content.setStyle("-fx-padding: 20;"); content.setPrefWidth(980);
        dialog.getDialogPane().setContent(content);
        filter.run(); refresh.run();
        Platform.runLater(() -> rows.stream().filter(r -> !r.finished().isDisabled()).findFirst().ifPresent(r -> r.finished().requestFocus()));

        var built = new java.util.concurrent.atomic.AtomicReference<List<SewingOutputInput>>();
        dialog.getDialogPane().lookupButton(save).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            try {
                if (day.getValue() == null) throw new IllegalArgumentException("Choose the day.");
                var outputs = new ArrayList<SewingOutputInput>();
                for (var row : rows) {
                    long f = whole(row.finished()), x = whole(row.rejected());
                    if (f < 0 || x < 0) throw new IllegalArgumentException(row.work().sewingNumber() + ": enter whole pieces.");
                    if (f + x == 0) continue;
                    if (f + x > row.work().available()) throw new IllegalArgumentException(row.work().sewingNumber() + ": only " + row.work().available() + " pieces are left to sew.");
                    outputs.add(new SewingOutputInput(row.work().recordId(), f, x, row.reason().getText()));
                }
                if (outputs.isEmpty()) throw new IllegalArgumentException("Enter the output of at least one batch.");
                built.set(outputs);
            } catch (RuntimeException invalid) { error.setText(invalid.getMessage() == null ? "Check the values." : invalid.getMessage()); event.consume(); }
        });
        if (dialog.showAndWait().orElse(null) != save) return;
        var outputs = built.get(); var date = day.getValue();
        app.run(() -> app.backend().sewing().recordOutputs(app.session(), UUID.randomUUID().toString(), date, outputs), saved -> {
            long pieces = outputs.stream().mapToLong(SewingOutputInput::completed).sum();
            app.showNotice("Output recorded: " + Display.number(pieces) + " pieces on " + saved.size() + " batch(es).");
            done.run();
        });
    }
}
