package com.regulon.desktop;

import com.regulon.orders.domain.OrderRegisterRow;
import com.regulon.orders.domain.OrderStatus;
import com.regulon.security.domain.Permission;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.time.LocalDate;
import java.util.*;
import java.util.prefs.Preferences;
import static com.regulon.desktop.FloorKit.*;
import static com.regulon.desktop.RegulonDesktop.*;

/** The order register: every customer order with due date, value and its way from production to shipment. */
final class OrdersScreens {
    private static final Preferences PREFS = Preferences.userNodeForPackage(OrdersScreens.class).node("orders");
    private final RegulonDesktop app;
    OrdersScreens(RegulonDesktop app) { this.app = app; }

    void show() {
        var content = app.page("Orders", "Every customer order with its due date, value and progress from production to shipment.");
        var create = button("+ New order", "primary", app.modules()::createOrder); create.setId("orders-new");
        visible(app.can(Permission.MANAGE_ORDERS), create);
        app.headerActions(content, create);
        app.run(() -> app.backend().orders().register(app.session()), rows -> render(content, rows));
    }

    private void render(VBox content, List<OrderRegisterRow> rows) {
        var today = LocalDate.now();
        var open = rows.stream().filter(r -> r.open() && r.order().status() != OrderStatus.DRAFT).toList();
        var drafts = rows.stream().filter(r -> r.order().status() == OrderStatus.DRAFT).toList();
        long late = rows.stream().filter(r -> r.late(today)).count();
        long book = open.stream().mapToLong(r -> r.valueBaseMinor() == null ? 0 : r.valueBaseMinor()).sum();
        long pipeline = drafts.stream().mapToLong(r -> r.valueBaseMinor() == null ? 0 : r.valueBaseMinor()).sum();
        content.getChildren().add(kpis(
                kpi("Open orders", Integer.toString(open.size()), Display.number(open.stream().mapToLong(OrderRegisterRow::remaining).sum()) + " pcs still to ship"),
                kpi("Order book", Display.lira(book), "value of confirmed, unfinished orders"),
                kpi("Late", Long.toString(late), late == 0 ? "every open order is on time" : "past due and not fully shipped"),
                kpi("Drafts", Integer.toString(drafts.size()), pipeline == 0 ? "not confirmed yet" : Display.lira(pipeline) + " waiting for confirmation")));
        content.getChildren().add(register(rows));
    }

    static String status(OrderStatus status) {
        return switch (status) {
            case DRAFT -> "Draft"; case CONFIRMED -> "Confirmed"; case IN_PRODUCTION -> "In production";
            case PARTIALLY_FULFILLED -> "Partly shipped"; case FULFILLED -> "Shipped"; case CANCELLED -> "Cancelled";
        };
    }

    static String statusStyle(OrderStatus status) {
        return switch (status) { case FULFILLED -> "state-done"; case CANCELLED -> "state-cancelled"; case DRAFT -> "state-draft"; default -> "state-active"; };
    }

    private Node register(List<OrderRegisterRow> all) {
        var today = LocalDate.now();
        var holder = new HBox(4); var group = views(holder, PREFS, List.of("Active", "Late", "Drafts", "Completed", "All"));
        var search = new TextField(); search.setPromptText("Search order or customer…"); search.setPrefWidth(230); search.setId("orders-search");
        var table = new TableView<OrderRegisterRow>(); table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN); table.setFixedCellSize(47);
        table.getColumns().add(fixed(col("Order", r -> r.order().orderNumber()), 150));
        table.getColumns().add(fixed(col("Customer", OrderRegisterRow::customer), 180));
        table.getColumns().add(chip("Status", r -> status(r.order().status()), r -> statusStyle(r.order().status())));
        table.getColumns().add(styled("Due", r -> r.dueDate() == null ? "Not set" : date(r.dueDate()) + (r.late(today) ? "  · late" : ""),
                r -> r.late(today) ? "plan-late" : null));
        table.getColumns().add(col("Pieces", r -> Display.number(r.pieces()) + (r.products() > 1 ? "  · " + r.products() + " styles" : "")));
                table.getColumns().add(meter("Shipped", r -> r.pieces() == 0 ? 0 : (double) r.shipped() / r.pieces(), r -> Display.number(r.shipped()) + " / " + Display.number(r.pieces())));
        table.getColumns().add(col("Value", r -> r.valueBaseMinor() == null ? "no price" : Display.lira(r.valueBaseMinor())));
        table.getColumns().add(col("Created", r -> date(localDate(r.order().createdAt()))));
        table.setPlaceholder(label("No orders in this view.", "form-hint"));

        var detail = new VBox(8);
        Runnable filter = () -> {
            var view = (String) group.getSelectedToggle().getUserData(); var needle = search.getText().strip().toLowerCase(Locale.ROOT);
            table.getItems().setAll(all.stream().filter(r -> switch (view) {
                case "Active" -> r.open() && r.order().status() != OrderStatus.DRAFT;
                case "Late" -> r.late(today);
                case "Drafts" -> r.order().status() == OrderStatus.DRAFT;
                case "Completed" -> !r.open();
                default -> true;
            }).filter(r -> needle.isEmpty() || (r.order().orderNumber() + " " + r.customer()).toLowerCase(Locale.ROOT).contains(needle)).toList());
            table.setPrefHeight(52 + 47 * Math.max(3, Math.min(12, table.getItems().size())));
            if (!table.getItems().isEmpty()) table.getSelectionModel().selectFirst(); else detail.getChildren().clear();
        };
        group.selectedToggleProperty().addListener((o, a, b) -> { if (b != null) filter.run(); });
        search.textProperty().addListener((o, a, b) -> filter.run());

        var openOrder = action("Open order  →", (OrderRegisterRow r) -> true, r -> app.orderDetail(r.order().id()), table); primary(openOrder); openOrder.setId("orders-open");
        var plan = action("Plan production", (OrderRegisterRow r) -> r.order().status() == OrderStatus.CONFIRMED || r.order().status() == OrderStatus.IN_PRODUCTION,
                r -> new PlanOrderDialog(app).open(r.order().id()), table); plan.setId("orders-plan");
        var due = action("Set due date", OrderRegisterRow::open, this::setDue, table); due.setId("orders-due");
        visible(app.can(Permission.MANAGE_PRODUCTION), plan);
        visible(app.can(Permission.MANAGE_ORDERS), due);
        table.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && !openOrder.isDisabled()) openOrder.fire(); });
        table.getSelectionModel().selectedItemProperty().addListener((o, a, r) -> { detail.getChildren().clear(); if (r != null) detail.getChildren().add(summary(r)); });
        filter.run();
        var export = ExportActions.buttons(app, "Order register", () -> {
            var rows = new ArrayList<List<String>>();
            rows.add(List.of("Order", "Customer", "Status", "Due", "Pieces", "Approved", "Shipped", "Value TRY", "Created"));
            for (var r : table.getItems()) rows.add(List.of(r.order().orderNumber(), r.customer(), status(r.order().status()), r.dueDate() == null ? "" : date(r.dueDate()),
                    Long.toString(r.pieces()), Long.toString(r.approved()), Long.toString(r.shipped()), r.valueBaseMinor() == null ? "" : java.math.BigDecimal.valueOf(r.valueBaseMinor(), 2).toPlainString(),
                    Display.time(r.order().createdAt())));
            return rows;
        });
        var box = new VBox(14, heading("Order register · " + all.size(), search, holder), new FlowPane(8, 8, openOrder, plan, due, export), table, detail);
        box.getStyleClass().add("panel");
        return box;
    }

    /** Facts of the selected order under the table. */
    private Node summary(OrderRegisterRow r) {
        var today = LocalDate.now();
        var facts = new FlowPane(6, 6, label(r.lines() + (r.lines() == 1 ? " line" : " lines") + " · " + r.products() + (r.products() == 1 ? " style" : " styles"), "spec-chip"));
        if (r.valueBaseMinor() != null && r.pieces() > 0) facts.getChildren().add(label("avg " + Display.lira(r.valueBaseMinor() / r.pieces()) + " / pc", "spec-chip"));
        if (r.open() && r.remaining() > 0) facts.getChildren().add(label(Display.number(r.remaining()) + " pcs to ship", "spec-chip"));
        if (r.approved() > r.shipped()) facts.getChildren().add(label(Display.number(r.approved() - r.shipped()) + " approved, ready to ship", "spec-chip"));
        if (r.dueDate() != null && r.open()) {
            long days = java.time.temporal.ChronoUnit.DAYS.between(today, r.dueDate());
            facts.getChildren().add(label(days < 0 ? -days + " days late" : days == 0 ? "due today" : days + " days to due date", days < 0 ? "badge-late" : days <= 3 ? "badge-soon" : "spec-chip"));
        }
        return new VBox(8, label(r.order().orderNumber().toUpperCase(Locale.ROOT) + " · " + r.customer().toUpperCase(Locale.ROOT), "eyebrow"), facts);
    }

    private void setDue(OrderRegisterRow r) {
        new EntryForm(app.window(), "Due date - " + r.order().orderNumber()).date("due", "Due date", r.dueDate() == null ? LocalDate.now().plusDays(21) : r.dueDate())
                .note("The date the customer expects the goods. Late orders are flagged in red on this screen, the board and the reports.")
                .show().ifPresent(v -> {
                    var date = v.date("due");
                    app.run(() -> app.backend().fulfillment().scheduleOrder(app.session(), r.order().id(), date),
                            s -> { app.showNotice(r.order().orderNumber() + " is due " + date(s.dueDate()) + "."); app.navigate("Orders"); });
                });
    }
}
