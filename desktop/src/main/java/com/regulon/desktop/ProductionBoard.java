package com.regulon.desktop;

import com.regulon.production.domain.*;
import com.regulon.reporting.domain.ProductionOverview;
import com.regulon.security.domain.Permission;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.shape.Line;
import javafx.scene.shape.Rectangle;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.prefs.Preferences;
import static com.regulon.desktop.RegulonDesktop.*;

/** Production Planning: a stage board, a timeline (Gantt) and the classic list, with one-click order planning. */
final class ProductionBoard {
    /** Board lanes derived from the production status and its recorded progress. */
    enum Lane {
        PLANNED("Planned", "lane-planned"), PREPARATION("Material prep", "lane-prep"), CUTTING("Cutting", "lane-cutting"),
        SEWING("Sewing", "lane-sewing"), QUALITY("Quality", "lane-quality"), READY("Ready to ship", "lane-ready");
        final String title, style;
        Lane(String title, String style) { this.title = title; this.style = style; }
    }

    record Row(BoardItem item, ProductionOverview overview, Lane lane) {
        ProductionOrder production() { return item.production(); }
        /** "Late", "Due risk", "Due soon" or null. */
        String flag(LocalDate today) {
            if (lane == Lane.READY) return null;
            if (production().plannedEnd().isBefore(today)) return "Late";
            if (item.dueDate() != null && production().plannedEnd().isAfter(item.dueDate())) return "Due risk";
            if (item.dueDate() != null && !item.dueDate().isAfter(today.plusDays(3))) return "Due soon";
            return null;
        }
    }

    static Lane lane(ProductionOrder production, ProductionOverview o) {
        return switch (production.status()) {
            case PLANNED, CANCELLED -> Lane.PLANNED;
            case MATERIAL_PREPARATION -> Lane.PREPARATION;
            case CUTTING -> Lane.CUTTING;
            case SEWING -> Lane.SEWING;
            case QUALITY_CONTROL -> o.cuttingPending() == 0 && o.awaitingSewing() == 0 && o.sewingPending() == 0 && o.qualityPending() == 0
                    && o.qualityInspected() >= o.sewingCompleted() ? Lane.READY : Lane.QUALITY;
        };
    }

    private static final DateTimeFormatter SHORT = DateTimeFormatter.ofPattern("dd.MM");
    private static final Preferences PREFS = Preferences.userNodeForPackage(ProductionBoard.class).node("production-board"); // own node: screens must not share the "view" key
    private final RegulonDesktop app;
    ProductionBoard(RegulonDesktop app) { this.app = app; }

    private record Data(List<Row> rows, CapacitySettings capacity) { }

    void show() {
        var content = app.page("Production Planning", "Every production order by stage, on a timeline or as a list. Click a card to open its work order.");
        var planOrder = button("Plan an order…", "primary", () -> new PlanOrderDialog(app).open(null));
        var manual = button("+ Single production", "secondary", () -> app.modules().createProductionPublic());
        var capacity = button("Line capacity", "secondary", this::capacityForm);
        for (var b : List.of(planOrder, manual)) { b.setVisible(app.can(Permission.MANAGE_PRODUCTION)); b.setManaged(b.isVisible()); }
        capacity.setVisible(app.can(Permission.MANAGE_PRODUCTION)); capacity.setManaged(capacity.isVisible());
        var search = new TextField(); search.setPromptText("Filter by customer, order, product or number…"); search.setPrefWidth(320);
        var group = new ToggleGroup();
        var boardView = toggle("Board", group); var timelineView = toggle("Timeline", group); var listView = toggle("List", group);
        var views = new HBox(4, boardView, timelineView, listView); views.getStyleClass().add("view-switch");
        var space = new Region(); HBox.setHgrow(space, Priority.ALWAYS);
        var toolbar = new HBox(10, planOrder, manual, capacity, space, search, views); toolbar.setAlignment(Pos.CENTER_LEFT);
        var summary = new HBox(12); var body = new VBox(16);
        content.getChildren().addAll(toolbar, summary, body);
        app.run(() -> {
            var b = app.backend(); var s = app.session();
            var rows = new ArrayList<Row>();
            for (var item : b.production().board(s)) {
                var overview = b.reports().productionOverview(s, item.production().id());
                rows.add(new Row(item, overview, lane(item.production(), overview)));
            }
            return new Data(rows, b.production().capacity(s));
        }, data -> {
            var today = LocalDate.now();
            summary.getChildren().setAll(stat("Open work orders", Display.number(data.rows().size())),
                    stat("Pieces in progress", Display.number(data.rows().stream().filter(r -> r.lane() != Lane.READY && r.lane() != Lane.PLANNED).mapToLong(r -> r.production().quantity()).sum())),
                    stat("Late or at risk", Display.number(data.rows().stream().filter(r -> r.flag(today) != null && !r.flag(today).equals("Due soon")).count())),
                    stat("Sewing line", data.capacity().operators() + " operators · " + Display.quantity(data.capacity().minutesPerDay() * 1000L / 60) + " h · " + data.capacity().workdaysPerWeek() + " days/week"));
            summary.getChildren().forEach(n -> HBox.setHgrow(n, Priority.ALWAYS));
            Runnable render = () -> {
                var term = search.getText().strip().toLowerCase(Locale.ROOT);
                var rows = data.rows().stream().filter(r -> term.isEmpty() || (r.production().productionNumber() + " " + r.item().orderNumber() + " " + r.item().customer()
                        + " " + r.item().productCode() + " " + r.item().productName() + " " + r.item().sku()).toLowerCase(Locale.ROOT).contains(term)).toList();
                var selected = (String) group.getSelectedToggle().getUserData();
                try { PREFS.put("view", selected); } catch (RuntimeException ignored) { /* preference storage is optional */ }
                body.getChildren().setAll(switch (selected) {
                    case "Timeline" -> timeline(rows, data.capacity());
                    case "List" -> list(rows);
                    default -> board(rows);
                });
                if (data.rows().isEmpty()) body.getChildren().add(note("No production orders yet. Use \"Plan an order…\" to plan a confirmed customer order in one step."));
            };
            String remembered = "Board";
            try { remembered = PREFS.get("view", "Board"); } catch (RuntimeException ignored) { /* default view */ }
            for (var toggle : group.getToggles()) if (toggle.getUserData().equals(remembered)) group.selectToggle(toggle);
            if (group.getSelectedToggle() == null) group.selectToggle(boardView);
            group.selectedToggleProperty().addListener((o, a, b) -> { if (b == null) group.selectToggle(a); else render.run(); });
            search.textProperty().addListener((o, a, b) -> render.run());
            render.run();
        });
    }

    // ------------------------------------------------------------------ board

    private Node board(List<Row> rows) {
        var columns = new HBox(14); columns.getStyleClass().add("board");
        var today = LocalDate.now();
        for (var lane : Lane.values()) {
            var inLane = rows.stream().filter(r -> r.lane() == lane).toList();
            long pieces = inLane.stream().mapToLong(r -> r.production().quantity()).sum();
            var dot = new Region(); dot.getStyleClass().addAll("lane-dot", lane.style);
            var head = new HBox(8, dot, label(lane.title, "board-title"), label(Integer.toString(inLane.size()), "board-count"));
            head.setAlignment(Pos.CENTER_LEFT);
            var cards = new VBox(10);
            for (var row : inLane) cards.getChildren().add(card(row, today));
            if (inLane.isEmpty()) cards.getChildren().add(label("Nothing here", "form-hint"));
            var column = new VBox(10, head, label(Display.number(pieces) + " pcs", "form-hint"), cards);
            column.getStyleClass().add("board-column"); column.setMinWidth(185); column.setPrefWidth(185); column.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(column, Priority.ALWAYS);
            columns.getChildren().add(column);
        }
        var scroll = new ScrollPane(columns); scroll.setFitToHeight(true); scroll.setFitToWidth(true); scroll.getStyleClass().add("card-scroll"); scroll.setPrefViewportHeight(620);
        return scroll;
    }

    private Node card(Row row, LocalDate today) {
        var item = row.item(); var p = row.production(); var o = row.overview();
        var thumb = app.images().thumbnail(item.productId(), item.productCode(), 38);
        var number = label(p.productionNumber(), "board-number");
        var top = new HBox(8, thumb, new VBox(2, number, label(item.productName(), "board-product")));
        top.setAlignment(Pos.CENTER_LEFT);
        String flag = row.flag(today);
        if (flag != null) { var badge = label(flag, flag.equals("Late") ? "badge-late" : flag.equals("Due risk") ? "badge-risk" : "badge-soon");
            var space = new Region(); HBox.setHgrow(space, Priority.ALWAYS); top.getChildren().addAll(space, badge); }
        var detail = label(Display.title(item.colour()) + " / " + item.size() + "  ·  " + Display.number(p.quantity()) + " pcs", "board-detail");
        var customer = label(item.customer() + " · " + item.orderNumber(), "form-hint");
        var progress = new VBox(5);
        if (row.lane() != Lane.PLANNED) {
            progress.getChildren().addAll(meter("Cut", o.cutCompleted(), p.quantity(), "meter-violet"), meter("Sewn", o.sewingCompleted(), p.quantity(), "meter-blue"),
                    meter("Approved", o.qualityAccepted(), p.quantity(), "meter-green"));
        }
        var dates = label(SHORT.format(p.plannedStart()) + " → " + SHORT.format(p.plannedEnd()) + (item.dueDate() == null ? "" : "   ·   due " + SHORT.format(item.dueDate())), "form-hint");
        var card = new VBox(8, top, detail, customer, progress, dates);
        card.getStyleClass().add("board-card"); card.setOnMouseClicked(e -> app.productionDetail(p.id()));
        card.setAccessibleText(p.productionNumber() + ", " + item.productName() + ", " + row.lane().title);
        Tooltip.install(card, new Tooltip("Open work order " + p.productionNumber()));
        return Motion.hoverLift(card);
    }

    private static Node meter(String title, long value, long total, String style) {
        var bar = Charts.bar(total == 0 ? 0 : (double) value / total, style); HBox.setHgrow(bar, Priority.ALWAYS);
        var name = label(title, "board-meter"); name.setMinWidth(62);
        var count = label(Display.number(value), "board-meter"); count.setMinWidth(36); count.setAlignment(Pos.CENTER_RIGHT);
        var row = new HBox(6, name, bar, count); row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    // ------------------------------------------------------------------ timeline

    private Node timeline(List<Row> rows, CapacitySettings capacity) {
        if (rows.isEmpty()) return new VBox();
        var today = LocalDate.now();
        var from = rows.stream().map(r -> r.production().plannedStart()).min(Comparator.naturalOrder()).orElse(today);
        if (today.isBefore(from)) from = today;
        from = from.minusDays(1);
        var to = rows.stream().map(r -> r.item().dueDate() != null && r.item().dueDate().isAfter(r.production().plannedEnd()) ? r.item().dueDate() : r.production().plannedEnd())
                .max(Comparator.naturalOrder()).orElse(today).plusDays(2);
        if (today.isAfter(to)) to = today.plusDays(2);
        int days = (int) Math.min(180, ChronoUnit.DAYS.between(from, to) + 1);
        double dayW = 30, rowH = 40, headH = 46;
        var sorted = rows.stream().sorted(Comparator.comparing((Row r) -> r.production().plannedStart()).thenComparing(r -> r.production().id())).toList();
        var chart = new Pane(); chart.getStyleClass().add("gantt");
        double width = days * dayW, height = headH + sorted.size() * rowH;
        chart.setPrefSize(width, height); chart.setMinSize(width, height);
        for (int i = 0; i < days; i++) {
            var day = from.plusDays(i); double x = i * dayW;
            if (!ProductionCalendar.workday(day, capacity.workdaysPerWeek())) { var off = new Rectangle(x, headH, dayW, height - headH); off.getStyleClass().add("gantt-off"); chart.getChildren().add(off); }
            var number = label(Integer.toString(day.getDayOfMonth()), "gantt-day"); number.setLayoutX(x + 7); number.setLayoutY(24); chart.getChildren().add(number);
            if (i == 0 || day.getDayOfMonth() == 1) { var month = label(day.getMonth().getDisplayName(java.time.format.TextStyle.SHORT, Locale.ENGLISH) + " " + day.getYear(), "gantt-month");
                month.setLayoutX(x + 4); month.setLayoutY(4); chart.getChildren().add(month); }
            var grid = new Line(x, headH, x, height); grid.getStyleClass().add("gantt-grid"); chart.getChildren().add(grid);
        }
        var labels = new VBox(); labels.setMinWidth(230); labels.setPrefWidth(230);
        var spacer = new Region(); spacer.setMinHeight(headH); spacer.setPrefHeight(headH); labels.getChildren().add(spacer);
        for (int r = 0; r < sorted.size(); r++) {
            var row = sorted.get(r); var p = row.production(); double y = headH + r * rowH;
            var name = new VBox(1, label(p.productionNumber() + " · " + row.item().productCode(), "gantt-label"), label(Display.title(row.item().colour()) + " / " + row.item().size() + " · " + Display.number(p.quantity()) + " pcs", "form-hint"));
            name.setMinHeight(rowH); name.setPrefHeight(rowH); name.setAlignment(Pos.CENTER_LEFT); labels.getChildren().add(name);
            double x1 = ChronoUnit.DAYS.between(from, p.plannedStart()) * dayW, x2 = (ChronoUnit.DAYS.between(from, p.plannedEnd()) + 1) * dayW;
            var bar = new Rectangle(x1 + 2, y + 9, Math.max(8, x2 - x1 - 4), rowH - 18); bar.setArcWidth(10); bar.setArcHeight(10);
            bar.getStyleClass().addAll("gantt-bar", row.lane().style);
            double done = p.quantity() == 0 ? 0 : Math.min(1, (double) Math.max(row.overview().qualityAccepted(), row.overview().sewingCompleted()) / p.quantity());
            var fill = new Rectangle(x1 + 2, y + rowH - 13, Math.max(0, (x2 - x1 - 4) * done), 4); fill.getStyleClass().add("gantt-progress");
            String flag = row.flag(today);
            Tooltip.install(bar, new Tooltip(p.productionNumber() + " · " + row.item().productName() + "\n" + row.lane().title + " · " + Display.number(p.quantity()) + " pcs\n"
                    + SHORT.format(p.plannedStart()) + " → " + SHORT.format(p.plannedEnd()) + (row.item().dueDate() == null ? "" : "  ·  due " + SHORT.format(row.item().dueDate()))
                    + (flag == null ? "" : "\n" + flag)));
            bar.setOnMouseClicked(e -> app.productionDetail(p.id())); bar.setCursor(javafx.scene.Cursor.HAND);
            chart.getChildren().addAll(bar, fill);
            if (flag != null && !flag.equals("Due soon")) { var mark = label("!", "gantt-flag"); mark.setLayoutX(x2 + 4); mark.setLayoutY(y + 10); chart.getChildren().add(mark); }
            if (row.item().dueDate() != null && !row.item().dueDate().isBefore(from) && !row.item().dueDate().isAfter(to)) {
                double dx = (ChronoUnit.DAYS.between(from, row.item().dueDate()) + 1) * dayW;
                var due = new Line(dx, y + 5, dx, y + rowH - 5); due.getStyleClass().add("gantt-due"); chart.getChildren().add(due);
                Tooltip.install(due, new Tooltip("Due " + SHORT.format(row.item().dueDate())));
            }
        }
        double tx = (ChronoUnit.DAYS.between(from, today) + 0.5) * dayW;
        var now = new Line(tx, headH - 6, tx, height); now.getStyleClass().add("gantt-today");
        var nowLabel = label("Today", "gantt-today-label"); nowLabel.setLayoutX(tx + 4); nowLabel.setLayoutY(headH - 4);
        chart.getChildren().addAll(now, nowLabel);
        var hscroll = new ScrollPane(chart); hscroll.setFitToHeight(true); hscroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.NEVER); hscroll.getStyleClass().add("card-scroll");
        hscroll.setPrefViewportHeight(height + 4); HBox.setHgrow(hscroll, Priority.ALWAYS);
        var legend = new FlowPane(14, 8);
        for (var lane : Lane.values()) { var dot = new Region(); dot.getStyleClass().addAll("lane-dot", lane.style); var item = new HBox(6, dot, label(lane.title, "form-hint")); item.setAlignment(Pos.CENTER_LEFT); legend.getChildren().add(item); }
        legend.getChildren().addAll(legendLine("gantt-due", "Due date"), legendLine("gantt-today", "Today"), label("Shaded columns are non-working days.", "form-hint"));
        var panel = panel("Timeline", legend, new HBox(0, labels, hscroll));
        return panel;
    }

    private static Node legendLine(String style, String text) {
        var line = new Line(0, 0, 0, 14); line.getStyleClass().add(style);
        var item = new HBox(6, line, label(text, "form-hint")); item.setAlignment(Pos.CENTER_LEFT); return item;
    }

    // ------------------------------------------------------------------ list

    private Node list(List<Row> rows) {
        var table = table(rows, col("Production order", r -> r.production().productionNumber()), col("Product", r -> r.item().productCode() + " · " + Display.title(r.item().colour()) + " / " + r.item().size()),
                col("Customer / order", r -> r.item().customer() + " · " + r.item().orderNumber()), col("Stage", r -> r.lane().title),
                col("Planned", r -> Display.number(r.production().quantity())), col("Cut", r -> Display.number(r.overview().cutCompleted())),
                col("Sewn", r -> Display.number(r.overview().sewingCompleted())), col("Approved", r -> Display.number(r.overview().qualityAccepted())),
                col("Dates", r -> SHORT.format(r.production().plannedStart()) + " → " + SHORT.format(r.production().plannedEnd())),
                col("Due", r -> r.item().dueDate() == null ? "—" : SHORT.format(r.item().dueDate())));
        table.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && table.getSelectionModel().getSelectedItem() != null) app.productionDetail(table.getSelectionModel().getSelectedItem().production().id()); });
        var open = button("Open work order  →", "primary", () -> app.productionDetail(table.getSelectionModel().getSelectedItem().production().id()));
        open.disableProperty().bind(table.getSelectionModel().selectedItemProperty().isNull());
        return new VBox(12, panel("Production orders", table), open);
    }

    // ------------------------------------------------------------------ helpers

    private void capacityForm() {
        app.run(() -> app.backend().production().capacity(app.session()), current -> new EntryForm(app.window(), "Sewing line capacity")
                .note("Used to turn standard minutes into planned working days: days = pieces × SAM ÷ efficiency ÷ (operators × minutes per day).")
                .text("operators", "Operators on the line", Integer.toString(current.operators()))
                .text("hours", "Working hours per day", Display.quantity(current.minutesPerDay() * 1000L / 60))
                .pick("days", "Working days per week", List.of(5, 6, 7), d -> d == 5 ? "5 (Mon–Fri)" : d == 6 ? "6 (Mon–Sat)" : "7 (every day)")
                .show().ifPresent(v -> {
                    try {
                        Integer operators = Display.whole(v.text("operators")); Long hours = Display.thousandths(v.text("hours"));
                        if (operators == null || hours == null) throw new IllegalArgumentException("Enter operators and hours.");
                        var settings = new CapacitySettings(operators, (int) Math.round(hours * 60 / 1000.0), v.choice("days", Integer.class));
                        app.run(() -> app.backend().production().saveCapacity(app.session(), settings), saved -> { app.showNotice("Line capacity saved."); show(); });
                    } catch (RuntimeException invalid) { app.showNotice(invalid.getMessage() == null ? "Check the values." : invalid.getMessage()); }
                }));
    }

    private static ToggleButton toggle(String text, ToggleGroup group) {
        var t = new ToggleButton(text); t.setToggleGroup(group); t.setUserData(text); t.getStyleClass().add("view-toggle"); return t;
    }

    private static VBox stat(String title, String value) {
        var box = new VBox(6, label(title, "muted"), label(value, "stat-value")); box.getStyleClass().add("stat-tile"); box.setMaxWidth(Double.MAX_VALUE); return box;
    }
}
