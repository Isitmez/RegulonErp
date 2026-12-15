package com.regulon.desktop;

import com.regulon.security.domain.Permission;
import com.regulon.sewing.domain.SewingBoard;
import com.regulon.sewing.domain.SewingLine;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.*;
import static com.regulon.desktop.FloorKit.*;
import static com.regulon.desktop.RegulonDesktop.*;

/** Sewing floor: line results and targets, the week's output, cut pieces waiting, work in progress and bulk daily entry. */
final class SewingScreens {
    private final RegulonDesktop app;
    SewingScreens(RegulonDesktop app) { this.app = app; }

    void show() {
        var content = app.page("Sewing", "Lines, work in progress and daily output: receive cut pieces in one step and enter a whole day's output in one grid.");
        var output = button("Enter daily output", "primary", () -> app.run(() -> app.backend().sewing().board(app.session(), LocalDate.now()),
                board -> new DailyOutputDialog(app).open(board, null, this::reload))); output.setId("sew-output");
        var lines = button("Lines", "secondary", this::editLines); lines.setId("sew-lines");
        visible(app.can(Permission.MANAGE_PRODUCTION), output, lines);
        var tv = button("TV screen", "secondary", this::openTvScreen); tv.setId("sew-tv");
        app.headerActions(content, lines, output, tv);
        app.run(() -> app.backend().sewing().board(app.session(), LocalDate.now()), board -> render(content, board));
    }

    private void reload() { app.navigate("Sewing"); }

    /** Asks for one line or "All lines" (skipped with a single active line) and opens the full-screen line TV screen. */
    private void openTvScreen() {
        app.run(() -> app.backend().sewing().lines(app.session()), all -> {
            var active = all.stream().filter(SewingLine::active).toList();
            if (active.size() == 1) { AndonWindow.open(app, active.getFirst().id()); return; }
            record Choice(SewingLine line) { }
            var choices = new ArrayList<Choice>(List.of(new Choice(null)));
            active.forEach(l -> choices.add(new Choice(l)));
            new EntryForm(app.window(), "TV screen").pick("line", "Show", choices, c -> c.line() == null ? "All lines (change every 15 s)" : c.line().code() + " · " + c.line().name())
                    .show().ifPresent(v -> {
                        try { var choice = v.choice("line", Choice.class); AndonWindow.open(app, choice.line() == null ? null : choice.line().id()); }
                        catch (IllegalArgumentException missing) { app.showNotice(missing.getMessage()); }
                    });
        });
    }

    private void render(VBox content, SewingBoard board) {
        long rejected = board.lines().stream().mapToLong(SewingBoard.LineDay::rejected).sum();
        content.getChildren().add(kpis(kpi("In sewing", Display.number(board.inSewing()) + " pcs", board.work().size() + " open batch(es)"),
                kpi("Output today", Display.number(board.outputToday()) + " pcs", rejected == 0 ? "no rejects" : Display.number(rejected) + " rejected"),
                kpi("Efficiency today", board.efficiencyBp() == null ? "—" : Display.margin(board.efficiencyBp()), "standard minutes earned ÷ minutes available")));
        var linesBox = new VBox(12); linesBox.getStyleClass().add("panel");
        linesBox.getChildren().add(label("Lines today", "section-title"));
        for (var day : board.lines()) linesBox.getChildren().add(lineCard(day));
        if (board.lines().isEmpty()) linesBox.getChildren().add(label("No active lines.", "form-hint"));
        var week = weekChart(board.week());
        HBox.setHgrow(linesBox, Priority.ALWAYS); linesBox.setPrefWidth(620);
        var row = new HBox(16, linesBox, week); row.setAlignment(Pos.TOP_LEFT);
        content.getChildren().addAll(row, waitingPanel(board), workPanel(board));
    }

    /** A line: operators and minutes, output against target, efficiency bar and WIP. */
    private Node lineCard(SewingBoard.LineDay day) {
        var line = day.line();
        var title = new HBox(8, label(line.code(), "grid-total"), label(line.name(), "muted")); title.setAlignment(Pos.CENTER_LEFT);
        if (!line.active()) title.getChildren().add(label("inactive", "badge-soon"));
        var space = new Region(); HBox.setHgrow(space, Priority.ALWAYS);
        var figures = label(Display.number(day.output()) + (day.targetPieces() == null ? " pcs" : " / " + Display.number(day.targetPieces()) + " pcs target"), "section-title");
        var head = new HBox(8, title, space, figures); head.setAlignment(Pos.CENTER_LEFT);
        double ratio = day.efficiencyBp() == null ? 0 : day.efficiencyBp() / 10_000.0;
        var bar = Charts.bar(ratio, ratio >= 0.8 ? "meter-green" : ratio >= 0.5 ? "meter-blue" : "meter-violet");
        var facts = label(line.operators() + " operators × " + line.minutesPerDay() + " min  ·  efficiency " + (day.efficiencyBp() == null ? "—" : Display.margin(day.efficiencyBp()))
                + "  ·  " + Display.number(day.wip()) + " pcs on the line" + (day.rejected() > 0 ? "  ·  " + day.rejected() + " rejected" : ""), "form-hint");
        var box = new VBox(8, head, bar, facts); box.setStyle("-fx-padding: 4 0 8 0;");
        return box;
    }

    /** Output of the last seven days as simple bars. */
    private Node weekChart(List<SewingBoard.DayOutput> week) {
        long max = Math.max(1, week.stream().mapToLong(d -> d.completed() + d.rejected()).max().orElse(1));
        var bars = new HBox(14); bars.setAlignment(Pos.BOTTOM_CENTER); bars.setPrefHeight(190);
        for (var day : week) {
            double height = 150.0 * (day.completed() + day.rejected()) / max;
            var good = new Region(); good.getStyleClass().add("series-blue"); good.setPrefSize(30, 150.0 * day.completed() / max); good.setMinHeight(Region.USE_PREF_SIZE);
            var bad = new Region(); bad.getStyleClass().add("series-amber"); bad.setPrefSize(30, 150.0 * day.rejected() / max); bad.setMinHeight(Region.USE_PREF_SIZE);
            good.setStyle("-fx-background-radius: 6 6 0 0;");
            var stack = new VBox(0, bad, good); stack.setAlignment(Pos.BOTTOM_CENTER); stack.setPrefHeight(150); stack.setMinHeight(150);
            if (height == 0) { var empty = new Region(); empty.getStyleClass().add("meter-track"); empty.setPrefSize(30, 4); empty.setMinHeight(4); stack.getChildren().setAll(empty); }
            var column = new VBox(6, label(day.completed() == 0 ? "" : Display.number(day.completed()), "form-hint"), stack,
                    label(day.day().getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.ENGLISH), day.day().equals(LocalDate.now()) ? "grid-total" : "muted"));
            column.setAlignment(Pos.BOTTOM_CENTER);
            bars.getChildren().add(column);
        }
        var legend = new HBox(14, legend("series-blue", "Finished"), legend("series-amber", "Rejected")); legend.setAlignment(Pos.CENTER_LEFT);
        var box = new VBox(12, label("Output · last 7 days", "section-title"), bars, legend); box.getStyleClass().add("panel"); box.setMinWidth(380);
        return box;
    }

    private static Node legend(String style, String text) {
        var dot = new Region(); dot.getStyleClass().addAll("legend-dot", style);
        var row = new HBox(6, dot, label(text, "legend-name")); row.setAlignment(Pos.CENTER_LEFT); return row;
    }

    private Node waitingPanel(SewingBoard board) {
        var table = table(board.waiting(), col("Cut batch", SewingBoard.Waiting::cuttingNumber), col("Work order", SewingBoard.Waiting::productionNumber),
                col("Style", SewingBoard.Waiting::productCode), col("Size · colour", w -> w.size() + " · " + Display.title(w.colour())), col("Pieces", w -> Display.number(w.quantity())));
        table.setPlaceholder(label("Nothing is waiting: every cut piece is in sewing.", "form-hint"));
        var lines = new ComboBox<SewingLine>(); lines.setConverter(converter(l -> l.code() + " · " + l.name())); lines.setId("sew-line");
        lines.getItems().setAll(board.lines().stream().map(SewingBoard.LineDay::line).filter(SewingLine::active).toList());
        if (!lines.getItems().isEmpty()) lines.getSelectionModel().selectFirst();
        var receive = button("Receive all on line", "primary", () -> {
            var line = lines.getValue(); if (line == null) return;
            app.run(() -> app.backend().sewing().receiveAll(app.session(), line.id(), List.of()),
                    created -> { app.showNotice(created.size() + " batch(es), " + Display.number(created.stream().mapToLong(r -> r.receivedQuantity()).sum()) + " pcs received on " + line.code() + "."); reload(); });
        }); receive.setId("sew-receive-all");
        var selected = button("Receive selected", "secondary", () -> {
            var line = lines.getValue(); var row = table.getSelectionModel().getSelectedItem(); if (line == null || row == null) return;
            app.run(() -> app.backend().sewing().receiveAll(app.session(), line.id(), List.of(row.cuttingId())), created -> { app.showNotice(row.cuttingNumber() + " received on " + line.code() + "."); reload(); });
        });
        selected.disableProperty().bind(table.getSelectionModel().selectedItemProperty().isNull());
        receive.setDisable(board.waiting().isEmpty());
        var tools = new HBox(8, label("Line", "field-label"), lines, receive, selected); tools.setAlignment(Pos.CENTER_LEFT);
        visible(app.can(Permission.MANAGE_PRODUCTION), tools);
        return panel("Waiting from cutting · " + board.waiting().size(), table, tools);
    }

    private Node workPanel(SewingBoard board) {
        var lineFilter = new ComboBox<String>(); lineFilter.getItems().add("All lines");
        board.lines().forEach(d -> lineFilter.getItems().add(d.line().code())); lineFilter.getSelectionModel().selectFirst();
        var table = new TableView<SewingBoard.Work>(); table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN); table.setFixedCellSize(47);
        table.getColumns().add(col("Sewing", SewingBoard.Work::sewingNumber));
        table.getColumns().add(col("Work order", SewingBoard.Work::productionNumber));
        var style = col("Style · size · colour", (SewingBoard.Work w) -> w.productCode() + " · " + w.size() + " · " + Display.title(w.colour())); style.setPrefWidth(230);
        table.getColumns().add(style);
        table.getColumns().add(chip("Line", w -> w.lineCode() == null ? "Unassigned" : w.lineCode(), w -> w.lineCode() == null ? "state-draft" : "state-active"));
        table.getColumns().add(col("Done · rejected", w -> Display.number(w.completed()) + " · " + Display.number(w.rejected()) + " / " + Display.number(w.received())));
        table.getColumns().add(col("To sew", w -> Display.number(w.available()) + (w.reserved() > 0 ? " (+" + w.reserved() + " subcontract)" : "")));
        table.getColumns().add(col("SAM", w -> w.samMilli() == null ? "—" : Display.quantity(w.samMilli()) + " min"));
        table.getColumns().add(col("Due", w -> due(w.due())));
        table.setPlaceholder(label("No open sewing work.", "form-hint"));
        Runnable filter = () -> {
            var code = lineFilter.getValue();
            table.getItems().setAll(board.work().stream().filter(w -> code == null || code.equals("All lines") || code.equals(w.lineCode())).toList());
            table.setPrefHeight(52 + 47 * Math.max(3, Math.min(10, table.getItems().size())));
        };
        lineFilter.valueProperty().addListener((o, a, b) -> filter.run());
        filter.run();
        var output = action("Record output", (SewingBoard.Work w) -> w.available() > 0, w -> new DailyOutputDialog(app).open(board, w.lineCode(), this::reload), table);
        primary(output);
        var move = action("Move to line", (SewingBoard.Work w) -> true, w -> moveToLine(board, w), table);
        visible(app.can(Permission.MANAGE_PRODUCTION), output, move);
        table.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && !output.isDisabled() && output.isVisible()) output.fire(); });
        var box = new VBox(14, heading("Work in progress · " + board.work().size(), label("Show", "field-label"), lineFilter), FloorKit.actions(output, move), table);
        box.getStyleClass().add("panel");
        return box;
    }

    private void moveToLine(SewingBoard board, SewingBoard.Work work) {
        var lines = board.lines().stream().map(SewingBoard.LineDay::line).filter(SewingLine::active).toList();
        new EntryForm(app.window(), "Move " + work.sewingNumber() + " to another line").pick("line", "Line", lines, l -> l.code() + " · " + l.name()).show().ifPresent(v -> {
            var line = v.choice("line", SewingLine.class);
            app.run(() -> app.backend().sewing().assign(app.session(), work.recordId(), line.id()), r -> { app.showNotice(work.sewingNumber() + " moved to " + line.code() + "."); reload(); });
        });
    }

    // ------------------------------------------------------------------ lines

    /** All lines in one grid: code, name, operators, minutes per day, active; empty rows add new lines. */
    private void editLines() {
        app.run(() -> app.backend().sewing().lines(app.session()), lines -> {
            record Row(long id, TextField code, TextField name, TextField operators, TextField minutes, CheckBox active) { }
            var dialog = dialog(app, "Sewing lines");
            var save = new ButtonType("Save lines", ButtonBar.ButtonData.OK_DONE);
            dialog.getDialogPane().getButtonTypes().addAll(save, ButtonType.CANCEL);
            var grid = new GridPane(); grid.setHgap(10); grid.setVgap(8);
            String[] heads = {"Code", "Name", "Operators", "Minutes / day", "Active"};
            for (int i = 0; i < heads.length; i++) grid.add(label(heads[i], "chart-head"), i, 0);
            var rows = new ArrayList<Row>();
            java.util.function.Consumer<SewingLine> addRow = line -> {
                var row = new Row(line == null ? 0 : line.id(), new TextField(line == null ? "" : line.code()), new TextField(line == null ? "" : line.name()),
                        cell(line == null ? "" : Integer.toString(line.operators()), 90), cell(line == null ? "540" : Integer.toString(line.minutesPerDay()), 100),
                        new CheckBox()); row.active().setSelected(line == null || line.active());
                row.code().setPrefWidth(110); row.name().setPrefWidth(240);
                int r = rows.size() + 1;
                grid.add(row.code(), 0, r); grid.add(row.name(), 1, r); grid.add(row.operators(), 2, r); grid.add(row.minutes(), 3, r); grid.add(row.active(), 4, r);
                rows.add(row);
            };
            lines.forEach(addRow);
            var plus = button("+ Add line", "secondary", () -> addRow.accept(null));
            var error = label("", "error"); error.setWrapText(true);
            var content = new VBox(12, grid, plus, hint("Efficiency and targets use operators × working minutes per day. Lines with work cannot be deleted; make them inactive instead."), error);
            content.setStyle("-fx-padding: 20;"); content.setPrefWidth(700);
            dialog.getDialogPane().setContent(content);
            var built = new java.util.concurrent.atomic.AtomicReference<List<SewingLine>>();
            dialog.getDialogPane().lookupButton(save).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
                try {
                    var result = new ArrayList<SewingLine>();
                    for (var row : rows) {
                        if (row.id() == 0 && row.code().getText().isBlank()) continue;
                        long ops = whole(row.operators()), minutes = whole(row.minutes());
                        if (ops <= 0) throw new IllegalArgumentException(row.code().getText() + ": enter the number of operators.");
                        result.add(new SewingLine(row.id(), row.code().getText(), row.name().getText().isBlank() ? row.code().getText() : row.name().getText(), (int) ops, (int) minutes, row.active().isSelected()));
                    }
                    if (result.isEmpty()) throw new IllegalArgumentException("Enter at least one line.");
                    built.set(result);
                } catch (RuntimeException invalid) { error.setText(invalid.getMessage()); event.consume(); }
            });
            if (dialog.showAndWait().orElse(null) != save) return;
            var input = built.get();
            app.run(() -> app.backend().sewing().saveLines(app.session(), input), saved -> { app.showNotice(saved.size() + " line(s) saved."); reload(); });
        });
    }
}
