package com.regulon.desktop;

import com.regulon.activity.domain.ActivityEvent;
import com.regulon.orders.domain.OrderStatus;
import com.regulon.production.domain.ProductionStatus;
import com.regulon.reporting.domain.ProductionOverview;
import com.regulon.security.domain.Permission;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.layout.*;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.ToLongFunction;

import static com.regulon.desktop.RegulonDesktop.*;

/**
 * Home / operations center: KPI cards, the production pipeline (planned → cut → sewn → approved → shipped),
 * order status donut, recent orders, activity feed and quick actions. Reads only {@link DesktopQueries#workspace}.
 */
final class Dashboard {
    private final RegulonDesktop app;

    Dashboard(RegulonDesktop app) { this.app = app; }

    void show() {
        var content = app.page("Operations center", "Live overview of orders, production flow and quality across your workspace.");
        var newProduct = button("+ New product", "secondary", () -> app.catalog().editor(null)); permitted(newProduct, Permission.MANAGE_PRODUCTS);
        var newOrder = button("+ New order", "primary", () -> app.modules().createOrder()); permitted(newOrder, Permission.MANAGE_ORDERS);
        app.headerActions(content, newProduct, newOrder);
        app.run(() -> app.queries().workspace(app.session()), data -> {
            var live = data.overviews().stream().filter(o -> o.status() != ProductionStatus.CANCELLED).toList();
            content.getChildren().addAll(kpis(data, live), new CommercialScreens(app).dashboardRow(), pipeline(live), middle(data), bottom(data));
        });
    }

    // ------------------------------------------------------------------ KPIs

    private HBox kpis(DesktopQueries.Workspace data, List<ProductionOverview> live) {
        long total = data.orders().size();
        long planned = sum(live, ProductionOverview::plannedQuantity);
        long accepted = sum(live, ProductionOverview::qualityAccepted), rejected = sum(live, ProductionOverview::qualityRejected);
        long ready = sum(live, ProductionOverview::finishedAvailableQuantity), shipped = sum(live, ProductionOverview::shippedQuantity);
        double pass = accepted + rejected == 0 ? 0 : (double) accepted / (accepted + rejected);
        var row = new HBox(16,
                kpi("Orders", "Open orders", data.activeOrders(), "", Display.number(total) + (total == 1 ? " order" : " orders") + " in total", "kpi-blue", null, "Orders"),
                kpi("Production Planning", "Units in production", planned, " units", Display.number(live.size()) + " production orders", "kpi-violet", null, "Production Planning"),
                kpi("Quality Control", "Quality pass rate", Math.round(pass * 100), "%", Display.number(accepted) + " accepted · " + Display.number(rejected) + " rejected", "kpi-green",
                        Charts.ring(pass, 46, "arc-green"), "Quality Control"),
                kpi("Shipments", "Ready to ship", ready, " units", Display.number(shipped) + " units shipped", "kpi-amber", null, "Shipments"));
        row.getChildren().forEach(n -> HBox.setHgrow(n, Priority.ALWAYS));
        return row;
    }

    private VBox kpi(String icon, String title, long value, String unit, String caption, String accent, Node extra, String destination) {
        var glyph = Icons.of(icon); glyph.getStyleClass().add("kpi-icon");
        var space = new Region(); HBox.setHgrow(space, Priority.ALWAYS);
        var top = new HBox(10, glyph, label(title, "kpi-title"), space); top.setAlignment(Pos.CENTER_LEFT);
        if (extra != null) top.getChildren().add(extra); else top.getChildren().add(label("↗", "stat-arrow"));
        var number = label("", "kpi-value"); Motion.countUp(number, value, v -> Display.number(v) + unit);
        var card = new VBox(12, top, number, label(caption, "kpi-caption"));
        card.getStyleClass().addAll("kpi", accent); card.setMaxWidth(Double.MAX_VALUE); card.setMinWidth(0);
        card.setOnMouseClicked(e -> app.navigate(destination)); card.setFocusTraversable(true);
        card.setOnKeyPressed(e -> { if (e.getCode() == javafx.scene.input.KeyCode.ENTER || e.getCode() == javafx.scene.input.KeyCode.SPACE) app.navigate(destination); });
        card.setAccessibleText(title + ": " + Display.number(value) + unit + ". Open " + destination + ".");
        return Motion.hoverLift(Motion.elevate(card));
    }

    // ------------------------------------------------------------------ pipeline

    private VBox pipeline(List<ProductionOverview> live) {
        long planned = sum(live, ProductionOverview::plannedQuantity);
        String[][] stages = {{"Production Planning", "Planned"}, {"Cutting", "Cut"}, {"Sewing", "Sewn"}, {"Quality Control", "Approved"}, {"Shipments", "Shipped"}};
        long[] values = {planned, sum(live, ProductionOverview::cutCompleted), sum(live, ProductionOverview::sewingCompleted),
                sum(live, ProductionOverview::qualityAccepted), sum(live, ProductionOverview::shippedQuantity)};
        String[] styles = {"meter-blue", "meter-indigo", "meter-violet", "meter-green", "meter-teal"};
        var flow = new HBox(10); flow.setAlignment(Pos.CENTER_LEFT);
        for (int i = 0; i < stages.length; i++) {
            if (i > 0) { var chevron = label("›", "pipeline-chevron"); flow.getChildren().add(chevron); }
            double ratio = planned == 0 ? 0 : (double) values[i] / planned;
            var icon = Icons.of(stages[i][0]); icon.getStyleClass().addAll("pipeline-icon", styles[i]);
            var head = new HBox(9, icon, label(stages[i][1], "pipeline-name")); head.setAlignment(Pos.CENTER_LEFT);
            var count = label("", "pipeline-value"); Motion.countUp(count, values[i], Display::number);
            var pct = label(planned == 0 ? "—" : Math.round(ratio * 100) + "% of plan", "pipeline-pct");
            var stage = new VBox(10, head, count, Charts.bar(ratio, styles[i]), pct); stage.getStyleClass().add("pipeline-stage");
            HBox.setHgrow(stage, Priority.ALWAYS); stage.setMaxWidth(Double.MAX_VALUE); stage.setMinWidth(0);
            String destination = stages[i][0];
            stage.setOnMouseClicked(e -> app.navigate(destination));
            flow.getChildren().add(stage);
        }
        var space = new Region(); HBox.setHgrow(space, Priority.ALWAYS);
        var header = new HBox(10, new VBox(3, label("Production pipeline", "section-title"),
                label(live.isEmpty() ? "No active production orders yet." : "Units moving through " + live.size() + " active production orders", "muted")), space,
                button("Open planning  →", "secondary", () -> app.navigate("Production Planning")));
        header.setAlignment(Pos.CENTER_LEFT);
        var card = new VBox(18, header, flow); card.getStyleClass().addAll("panel", "pipeline");
        return Motion.elevate(card);
    }

    // ------------------------------------------------------------------ orders + status

    private HBox middle(DesktopQueries.Workspace data) {
        var table = app.orderTable(); table.setId("dashboard-orders");
        var search = new TextField(); search.setId("dashboard-search"); search.setPromptText("Search orders or customers…"); HBox.setHgrow(search, Priority.ALWAYS);
        var activeOnly = new ToggleButton("Open only"); activeOnly.setId("dashboard-active");
        var open = button("Open  →", "secondary", () -> app.orderDetail(table.getSelectionModel().getSelectedItem().order().id()));
        open.disableProperty().bind(table.getSelectionModel().selectedItemProperty().isNull());
        Runnable filter = () -> {
            var locale = Locale.forLanguageTag("en-US"); String term = search.getText().strip().toLowerCase(locale);
            table.getItems().setAll(data.orders().stream()
                    .filter(r -> !activeOnly.isSelected() || (r.order().status() != OrderStatus.CANCELLED && r.order().status() != OrderStatus.FULFILLED))
                    .filter(r -> (r.order().orderNumber() + " " + r.customer()).toLowerCase(locale).contains(term))
                    .sorted(Comparator.comparingLong((DesktopQueries.OrderRow r) -> r.order().id()).reversed()).limit(8).toList());
            if (!table.getItems().isEmpty()) table.getSelectionModel().selectFirst();
        };
        search.textProperty().addListener((o, a, b) -> filter.run()); activeOnly.selectedProperty().addListener((o, a, b) -> filter.run());
        table.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && !table.getSelectionModel().isEmpty()) open.fire(); });
        filter.run();
        var space = new Region(); HBox.setHgrow(space, Priority.ALWAYS);
        var head = new HBox(10, label("Recent orders", "section-title"), space, button("View all", "link-button", () -> app.navigate("Orders")));
        head.setAlignment(Pos.CENTER_LEFT);
        var tools = new HBox(8, search, activeOnly, open); tools.setAlignment(Pos.CENTER_LEFT);
        var orders = new VBox(14, head, tools, table); orders.getStyleClass().add("panel"); Motion.elevate(orders);
        HBox.setHgrow(orders, Priority.ALWAYS); orders.setMinWidth(0);

        var segments = List.of(
                new Charts.Segment("Draft", count(data, OrderStatus.DRAFT), "series-slate"),
                new Charts.Segment("Confirmed", count(data, OrderStatus.CONFIRMED), "series-blue"),
                new Charts.Segment("In production", count(data, OrderStatus.IN_PRODUCTION), "series-violet"),
                new Charts.Segment("Partially fulfilled", count(data, OrderStatus.PARTIALLY_FULFILLED), "series-amber"),
                new Charts.Segment("Fulfilled", count(data, OrderStatus.FULFILLED), "series-green"));
        var status = new VBox(18, new VBox(3, label("Order status", "section-title"), label("Share of all orders by stage", "muted")),
                Charts.donut(segments, Display.number(data.orders().size()), "orders", 150));
        status.getStyleClass().add("panel"); Motion.elevate(status); status.setPrefWidth(400); status.setMinWidth(360);
        var row = new HBox(16, orders, status);
        return row;
    }

    // ------------------------------------------------------------------ activity + actions

    private HBox bottom(DesktopQueries.Workspace data) {
        var feed = new VBox(0);
        if (data.activity().isEmpty()) feed.getChildren().add(empty("Activity History", "No recorded activity yet", "Operations you record will appear here."));
        for (int i = 0; i < data.activity().size(); i++) feed.getChildren().add(activity(data.activity().get(i), i == data.activity().size() - 1));
        var space = new Region(); HBox.setHgrow(space, Priority.ALWAYS);
        var head = new HBox(10, label("Recent activity", "section-title"), space, button("History", "link-button", () -> app.navigate("Activity History")));
        head.setAlignment(Pos.CENTER_LEFT);
        var activity = new VBox(14, head, feed); activity.getStyleClass().add("panel"); Motion.elevate(activity);
        HBox.setHgrow(activity, Priority.ALWAYS); activity.setMinWidth(0);

        var grid = new GridPane(); grid.setHgap(10); grid.setVgap(10);
        String[][] actions = {{"Material Requirements", "Requirements", "Check stock vs. BOM"}, {"Purchasing", "Purchasing", "Order materials"},
                {"Quality Control", "Quality", "Record inspections"}, {"Shipments", "Shipments", "Dispatch orders"}};
        for (int i = 0; i < actions.length; i++) {
            var a = actions[i];
            var icon = Icons.of(a[0]); icon.getStyleClass().add("action-icon");
            var tile = new VBox(8, icon, label(a[1], "action-title"), label(a[2], "action-copy"));
            var b = new Button(); b.setGraphic(tile); b.getStyleClass().add("action-tile"); b.setMaxWidth(Double.MAX_VALUE); b.setOnAction(e -> app.navigate(a[0]));
            Motion.pressable(Motion.hoverLift(b));
            GridPane.setHgrow(b, Priority.ALWAYS); grid.add(b, i % 2, i / 2);
        }
        var cols = new ColumnConstraints(); cols.setPercentWidth(50); grid.getColumnConstraints().addAll(cols, cols);
        var quick = new VBox(14, label("Quick actions", "section-title"), grid); quick.getStyleClass().add("panel"); Motion.elevate(quick);
        var side = new VBox(16, quick, new FulfillmentScreens(app).dashboard()); side.setPrefWidth(400); side.setMinWidth(360);
        return new HBox(16, activity, side);
    }

    private HBox activity(ActivityEvent event, boolean last) {
        var dot = new Region(); dot.getStyleClass().add("feed-dot");
        var line = new Region(); line.getStyleClass().add("feed-line"); VBox.setVgrow(line, Priority.ALWAYS); line.setVisible(!last);
        var rail = new VBox(4, dot, line); rail.setAlignment(Pos.TOP_CENTER); rail.setMinWidth(14);
        var title = label(humanize(event.action()) + (event.record() == null || event.record().isBlank() ? "" : " · " + event.record()), "feed-title"); title.setWrapText(true);
        var meta = label(event.module() + " · " + event.actorName() + " · " + Display.time(event.time()), "feed-meta");
        var text = new VBox(3, title, meta); text.setPadding(new javafx.geometry.Insets(0, 0, 16, 0)); HBox.setHgrow(text, Priority.ALWAYS);
        return new HBox(12, rail, text);
    }

    static VBox empty(String icon, String title, String hint) {
        var glyph = Icons.of(icon); glyph.getStyleClass().add("empty-icon");
        var box = new VBox(8, glyph, label(title, "empty-title"), label(hint, "empty-hint"));
        box.setAlignment(Pos.CENTER); box.getStyleClass().add("empty-state");
        return box;
    }

    // ------------------------------------------------------------------ helpers

    /** "ITEM_ADDED" -> "Item added"; already readable text is kept. */
    private static String humanize(String action) {
        if (action == null || action.isBlank() || !action.equals(action.toUpperCase(Locale.ROOT))) return action == null ? "" : action;
        String words = action.replace('_', ' ').toLowerCase(Locale.ROOT);
        return Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }
    private static long sum(List<ProductionOverview> rows, ToLongFunction<ProductionOverview> f) { return rows.stream().mapToLong(f).sum(); }
    private static long count(DesktopQueries.Workspace data, OrderStatus status) { return data.orders().stream().filter(r -> r.order().status() == status).count(); }
    private void permitted(Node node, Permission permission) { node.setVisible(app.can(permission)); node.setManaged(node.isVisible()); }
}
