package com.regulon.desktop;

import com.regulon.costing.domain.CostOverview;
import com.regulon.costing.domain.CostRow;
import com.regulon.reporting.domain.*;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;
import java.util.prefs.Preferences;
import static com.regulon.desktop.FloorKit.*;
import static com.regulon.desktop.RegulonDesktop.*;

/**
 * Report centre: sales, shop floor and delivery, stock, costs and lot traceability for a chosen period, each with KPIs,
 * charts and tables that export to PDF and Excel. Tabs load when opened and reload when the period changes.
 */
final class ReportsScreens {
    private static final Preferences PREFS = Preferences.userNodeForPackage(ReportsScreens.class);
    private final RegulonDesktop app;
    private final Map<String, VBox> bodies = new LinkedHashMap<>();
    private final Set<String> loaded = new HashSet<>();
    private ToggleGroup period;
    private TabPane tabs;
    private int version;

    ReportsScreens(RegulonDesktop app) { this.app = app; }

    private enum Period {
        MONTH("This month"), LAST30("Last 30 days"), LAST90("Last 90 days"), YEAR("This year");
        final String title;
        Period(String title) { this.title = title; }
        LocalDate from() {
            var today = LocalDate.now();
            return switch (this) { case MONTH -> today.withDayOfMonth(1); case LAST30 -> today.minusDays(29); case LAST90 -> today.minusDays(89); case YEAR -> today.withDayOfYear(1); };
        }
        static Period of(String title) { for (var p : values()) if (p.title.equals(title)) return p; return LAST30; }
    }

    void show() {
        var content = app.page("Reports", "Sales, shop floor and delivery, stock and costs for a period; every table exports to PDF and Excel.");
        var holder = new HBox(4);
        period = views(holder, PREFS.node("period"), Arrays.stream(Period.values()).map(p -> p.title).toList());
        holder.setMinWidth(Region.USE_PREF_SIZE); holder.setMaxHeight(Region.USE_PREF_SIZE);
        app.headerActions(content, holder);
        tabs = new TabPane(); tabs.getStyleClass().add("report-tabs");
        for (var name : List.of("Sales", "Production & delivery", "Inventory", "Costs", "Traceability")) {
            var body = new VBox(20); body.setStyle("-fx-padding: 18 0 0 0;");
            bodies.put(name, body); tabs.getTabs().add(tab(name, body));
        }
        tabs.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> { if (b != null) load(b.getText()); });
        period.selectedToggleProperty().addListener((o, a, b) -> { if (b != null) { loaded.clear(); version++; load(tabs.getSelectionModel().getSelectedItem().getText()); } });
        content.getChildren().add(tabs);
        int remembered = 0;
        try { remembered = PREFS.getInt("tab", 0); } catch (RuntimeException ignored) { /* default tab */ }
        tabs.getSelectionModel().select(Math.max(0, Math.min(tabs.getTabs().size() - 1, remembered)));
        tabs.getSelectionModel().selectedIndexProperty().addListener((o, a, b) -> { try { PREFS.putInt("tab", b.intValue()); } catch (RuntimeException ignored) { /* optional */ } });
        load(tabs.getSelectionModel().getSelectedItem().getText());
    }

    private Period current() { return Period.of((String) period.getSelectedToggle().getUserData()); }

    private void load(String name) {
        if (!loaded.add(name)) return;
        var body = bodies.get(name); var p = current(); var from = p.from(); var to = LocalDate.now(); int expected = version;
        body.getChildren().setAll(label("Loading " + name.toLowerCase(Locale.ROOT) + " for " + p.title.toLowerCase(Locale.ROOT) + "…", "form-hint"));
        var b = app.backend(); var s = app.session();
        switch (name) {
            case "Sales" -> app.run(() -> b.pricing().salesReport(s, from, to), r -> { if (expected == version) body.getChildren().setAll(sales(r)); });
            case "Production & delivery" -> app.run(() -> b.reports().operationsReport(s, from, to), r -> { if (expected == version) body.getChildren().setAll(operations(r)); });
            case "Inventory" -> app.run(() -> b.reports().inventoryReport(s, from, to, 60), r -> { if (expected == version) body.getChildren().setAll(inventory(r)); });
            case "Costs" -> app.run(() -> b.costing().overview(s), r -> { if (expected == version) body.getChildren().setAll(costs(r)); });
            default -> body.getChildren().setAll(traceability());
        }
    }

    // ------------------------------------------------------------------ sales

    private List<Node> sales(SalesReport r) {
        String unit = bucketKind(r.from(), r.to());
        var kpis = kpis(kpi("Revenue", Display.lira(r.revenueMinor()), r.orders() + " order(s) · average " + Display.lira(r.averageOrderMinor())),
                kpi("Pieces sold", Display.number(r.pieces()), r.customers().size() + " customer(s)"),
                kpi("Margin", Display.margin(r.marginBp()), "on revenue with a recipe cost"),
                kpi("Top customer", r.customers().isEmpty() ? "—" : r.customers().getFirst().name(), r.customers().isEmpty() ? "no orders" : share(r.customers().getFirst().revenueMinor(), r.revenueMinor()) + " of revenue"),
                kpi("Pipeline", Display.lira(r.pipelineMinor()), r.drafts() + " draft order(s)"));
        var trend = ReportCharts.columns(r.trend().stream().map(SalesReport.Point::label).toList(), r.trend().stream().map(p -> new long[]{p.revenueMinor()}).toList(),
                List.of(new ReportCharts.Series("Revenue", "series-blue")), false, v -> Display.lira(v));
        var top = ReportCharts.ranking(r.customers().stream().limit(6).map(c -> new ReportCharts.Item(c.name(), c.revenueMinor(), share(c.revenueMinor(), r.revenueMinor()))).toList(),
                v -> Display.lira(v), "meter-blue");
        var customers = table("Sales by customer", r.customers(), "No confirmed orders in this period.",
                column("Customer", SalesReport.Customer::name, 220), column("Orders", c -> Integer.toString(c.orders()), 0), column("Pieces", c -> Display.number(c.pieces()), 0),
                column("Revenue", c -> Display.lira(c.revenueMinor()), 0), column("Share", c -> share(c.revenueMinor(), r.revenueMinor()), 0), column("Margin", c -> Display.margin(c.marginBp()), 0));
        var products = table("Sales by product", r.products(), "No confirmed orders in this period.",
                column("Product", p -> p.code() + " · " + p.name(), 260), column("Pieces", p -> Display.number(p.pieces()), 0), column("Revenue", p -> Display.lira(p.revenueMinor()), 0),
                column("Share", p -> share(p.revenueMinor(), r.revenueMinor()), 0), column("Margin", p -> Display.margin(p.marginBp()), 0));
        return List.of(kpis, row(panel("Revenue per " + unit, trend), panel("Top customers", top)), customers, products,
                note("Revenue is counted on orders created in the period (cancelled orders excluded) at their line prices, converted to TRY at the locked or current rate."));
    }

    // ------------------------------------------------------------------ production and delivery

    private List<Node> operations(OperationsReport r) {
        long dispatched = r.shipmentsOnTime() + r.shipmentsLate();
        var kpis = kpis(kpi("Cut", Display.number(r.cut()) + " pcs", "cutting completed in the period"),
                kpi("Sewn", Display.number(r.sewn()) + " pcs", Display.number(r.sewingRejected()) + " rejected in sewing"),
                kpi("Approved", Display.number(r.approved()) + " pcs", "first pass yield " + Display.margin(r.firstPassYieldBp())),
                kpi("Fabric waste", Display.margin(r.wasteBp()), "of metre / kg cut in the period"),
                kpi("On-time dispatch", r.onTimeBp() == null ? "—" : Display.margin(r.onTimeBp()), dispatched == 0 ? "no dispatches with a due date" : r.shipmentsLate() + " late of " + dispatched));
        var chart = ReportCharts.columns(r.trend().stream().map(OperationsReport.Point::label).toList(),
                r.trend().stream().map(p -> new long[]{p.cut(), p.sewn(), p.approved(), p.shipped()}).toList(),
                List.of(new ReportCharts.Series("Cut", "series-slate"), new ReportCharts.Series("Sewn", "series-blue"), new ReportCharts.Series("Approved", "series-green"),
                        new ReportCharts.Series("Shipped", "series-violet")), false, v -> Display.number(v) + " pcs");
        var products = table("Production by product", r.products(), "No production in this period.",
                column("Product", p -> p.code() + " · " + p.name(), 260), column("Cut", p -> Display.number(p.cut()), 0), column("Sewn", p -> Display.number(p.sewn()), 0),
                column("Approved", p -> Display.number(p.approved()), 0), column("Rejected", p -> Display.number(p.rejected()), 0), column("Shipped", p -> Display.number(p.shipped()), 0));
        var late = table("Late dispatches", r.late(), "Every dispatch with a due date left on time.",
                column("Shipment", OperationsReport.LateShipment::shipmentNumber, 0), column("Order", OperationsReport.LateShipment::orderNumber, 150),
                column("Customer", OperationsReport.LateShipment::customer, 170), column("Due", l -> date(l.due()), 0), column("Dispatched", l -> date(l.dispatched()), 0),
                column("Days late", l -> Long.toString(l.daysLate()), 0), column("Pieces", l -> Display.number(l.pieces()), 0));
        return List.of(kpis, panel("Shop floor and shipping per " + bucketKind(r.from(), r.to()), chart), products, late);
    }

    // ------------------------------------------------------------------ inventory

    private List<Node> inventory(InventoryReport r) {
        var kpis = kpis(kpi("Stock value", Display.lira(r.stockValueMinor()), "company stock at current cost"),
                kpi("Received", Display.lira(r.receivedValueMinor()), "material receipts in the period"),
                kpi("Consumed", Display.lira(r.consumedValueMinor()), "used by production in the period"),
                kpi("Count adjustments", (r.countAdjustmentMinor() > 0 ? "+" : "") + Display.lira(r.countAdjustmentMinor()), "net value of stock counts"),
                kpi("Idle lots", Integer.toString(r.slow().size()), "no movement for " + r.slowDays() + " days"));
        String[] styles = {"series-blue", "series-green", "series-violet", "series-amber", "series-slate"};
        var segments = new ArrayList<Charts.Segment>();
        for (int i = 0; i < r.categories().size(); i++) { var c = r.categories().get(i); segments.add(new Charts.Segment(c.name(), c.valueMinor() / 100, styles[Math.min(i, styles.length - 1)])); }
        var donut = segments.isEmpty() ? label("No stock with a cost.", "form-hint") : Charts.donut(segments, Display.lira(r.stockValueMinor()), "stock value", 170);
        var consumed = ReportCharts.ranking(r.flows().stream().filter(f -> f.consumedValueMinor() != null && f.consumedValueMinor() > 0).limit(6)
                .map(f -> new ReportCharts.Item(f.code(), f.consumedValueMinor(), qty(f.consumed(), f.unit()))).toList(), v -> Display.lira(v), "meter-violet");
        var flows = table("Material movements", r.flows(), "No material movements in this period.",
                column("Material", f -> f.code() + " · " + f.name(), 240), column("Received", f -> f.received() == 0 ? "—" : qty(f.received(), f.unit()), 0),
                column("Consumed", f -> f.consumed() == 0 ? "—" : qty(f.consumed(), f.unit()), 0),
                column("Count adj.", f -> f.adjusted() == 0 ? "—" : (f.adjusted() > 0 ? "+" : "−") + qty(Math.abs(f.adjusted()), f.unit()), 0),
                column("Received value", f -> Display.lira(f.receivedValueMinor()), 0), column("Consumed value", f -> Display.lira(f.consumedValueMinor()), 0));
        var slow = table("Idle lots", r.slow(), "Every lot moved within " + r.slowDays() + " days.",
                column("Material", l -> l.materialCode() + " · " + l.materialName(), 240), column("Lot / roll", l -> l.lotCode() + (l.rollCode().isEmpty() ? "" : " / " + l.rollCode()), 0),
                column("Warehouse", InventoryReport.SlowLot::warehouse, 0), column("Quantity", l -> qty(l.quantity(), l.unit()), 0), column("Value", l -> Display.lira(l.valueMinor()), 0),
                column("Idle", l -> l.idleDays() + " days", 0));
        return List.of(kpis, row(panel("Stock value by category", donut), panel("Most consumed in the period", consumed)), flows, slow,
                note("Customer-owned fabric and warehouse transfers are left out of values and movements; stock is valued at the current material cost."));
    }

    // ------------------------------------------------------------------ costs

    private List<Node> costs(CostOverview o) {
        long revenue = o.orders().stream().filter(x -> x.revenueMinor() != null && x.projectedMinor() != null).mapToLong(CostOverview.OrderCost::revenueMinor).sum();
        long projected = o.orders().stream().filter(x -> x.revenueMinor() != null && x.projectedMinor() != null).mapToLong(CostOverview.OrderCost::projectedMinor).sum();
        Integer margin = revenue == 0 ? null : (int) Math.round((revenue - projected) * 10_000.0 / revenue);
        var kpis = kpis(kpi("Planned cost", Display.lira(o.plannedMinor()), o.rows().size() + " work order(s)"),
                kpi("Actual so far", Display.lira(o.actualMinor()), "plan for this work " + Display.lira(o.plannedForProgressMinor())),
                kpi("Variance", signed(o.varianceBp()), "against the plan for the work done"),
                kpi("Order revenue", Display.lira(revenue), "orders with prices and a plan"),
                kpi("Projected margin", Display.margin(margin), "revenue − projected cost"));
        var withPlan = o.orders().stream().filter(x -> x.plannedMinor() != null).toList();
        var chart = ReportCharts.columns(withPlan.stream().map(CostOverview.OrderCost::orderNumber).toList(),
                withPlan.stream().map(x -> new long[]{x.plannedMinor(), x.projectedMinor() == null ? 0 : x.projectedMinor(), x.revenueMinor() == null ? 0 : x.revenueMinor()}).toList(),
                List.of(new ReportCharts.Series("Planned cost", "series-slate"), new ReportCharts.Series("Projected cost", "series-blue"), new ReportCharts.Series("Revenue", "series-green")),
                false, v -> Display.lira(v));
        var orders = table("Costs by order", o.orders(), "No orders in production.",
                column("Order", CostOverview.OrderCost::orderNumber, 150), column("Customer", CostOverview.OrderCost::customer, 170),
                column("Work orders", x -> Integer.toString(x.productions()), 0), column("Planned", x -> Display.lira(x.plannedMinor()), 0),
                column("Actual", x -> Display.lira(x.actualMinor()), 0), column("Variance", x -> signed(x.varianceBp()), 0),
                column("Projected", x -> Display.lira(x.projectedMinor()), 0), column("Revenue", x -> Display.lira(x.revenueMinor()), 0),
                column("Margin", x -> Display.margin(x.projectedMarginBp()), 0));
        var rows = table("Costs by work order", o.rows(), "No work orders.",
                column("Work order", CostRow::productionNumber, 0), column("Style", r -> r.productCode() + " · " + r.size() + " · " + Display.title(r.colour()), 200),
                column("Planned", r -> Display.lira(r.plannedMinor()), 0), column("For work done", r -> Display.lira(r.plannedForProgressMinor()), 0),
                column("Actual", r -> Display.lira(r.actualMinor()), 0), column("Variance", r -> signed(r.varianceBp()), 0),
                column("Projected / pc", r -> Display.lira(r.projectedPerPieceMinor()), 0));
        return List.of(kpis, panel("Planned and projected cost against revenue per order", chart), orders, rows,
                note("Costs show the current state of every work order (not limited to the period). See Costing for the breakdown and to post costs."));
    }

    // ------------------------------------------------------------------ traceability

    private List<Node> traceability() {
        var search = new TextField(); search.setPromptText("Lot, roll, material, work order or order…"); search.setPrefWidth(320); search.setId("trace-search");
        var results = new VBox(12);
        Runnable find = () -> {
            var term = search.getText();
            app.run(() -> app.backend().reports().lotUsage(app.session(), term), usage -> results.getChildren().setAll(table("Lot traceability", usage,
                    term.isBlank() ? "No fabric has been cut yet." : "Nothing matches \"" + term.strip() + "\".",
                    column("Lot / roll", u -> u.lotCode() + (u.rollCode().isEmpty() ? "" : " / " + u.rollCode()), 0), column("Material", u -> u.materialCode(), 0),
                    column("Warehouse", LotUsage::warehouse, 0), column("Cut batch", LotUsage::cuttingNumber, 0), column("Work order", LotUsage::productionNumber, 0),
                    column("Order · customer", u -> u.orderNumber() + " · " + u.customer(), 220), column("Garment", u -> u.productCode() + " · " + u.size() + " · " + Display.title(u.colour()), 180),
                    column("Used · waste", u -> qty(u.gross(), u.unit()) + " · " + qty(u.waste(), u.unit()), 0), column("Cut", u -> u.cutAt() == null ? "—" : Display.time(u.cutAt()), 0))));
        };
        search.setOnAction(e -> find.run());
        var go = button("Trace", "primary", find); go.setId("trace-go");
        var bar = new HBox(8, search, go); bar.setAlignment(Pos.CENTER_LEFT);
        find.run();
        return List.of(panel("Trace a lot or roll", note("Find every cutting batch that consumed a lot or roll, and the work order, customer order and garment it went into. "
                + "Search by lot or roll code, material code, work order or order number."), bar), results);
    }

    // ------------------------------------------------------------------ helpers

    private record Column<T>(String title, Function<T, String> value, double width) { }

    private static <T> Column<T> column(String title, Function<T, String> value, double width) { return new Column<>(title, value, width); }

    /** A table panel with PDF / Excel export of exactly what the table shows. */
    @SafeVarargs
    private <T> Node table(String title, List<T> rows, String empty, Column<T>... columns) {
        var table = new TableView<T>(); table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN); table.setFixedCellSize(44);
        for (var c : columns) {
            var column = col(c.title(), c.value());
            if (c.width() > 0) { column.setMinWidth(c.width()); column.setPrefWidth(c.width()); }
            table.getColumns().add(column);
        }
        table.getItems().setAll(rows);
        table.setPlaceholder(label(empty, "form-hint"));
        table.setPrefHeight(50 + 44 * Math.max(3, Math.min(10, rows.size()))); table.setMinHeight(Region.USE_PREF_SIZE);
        var export = ExportActions.buttons(app, title + " " + current().title, () -> {
            var data = new ArrayList<List<String>>();
            data.add(Arrays.stream(columns).map(Column::title).toList());
            for (var row : rows) data.add(Arrays.stream(columns).map(c -> Objects.toString(c.value().apply(row), "")).toList());
            return data;
        });
        var box = new VBox(12, heading(title + " · " + rows.size(), export), table); box.getStyleClass().add("panel");
        return box;
    }

    private static HBox row(VBox left, VBox right) {
        HBox.setHgrow(left, Priority.ALWAYS); HBox.setHgrow(right, Priority.ALWAYS);
        left.setPrefWidth(620); left.setMinWidth(0); right.setPrefWidth(460); right.setMinWidth(380);
        var box = new HBox(16, left, right); box.setAlignment(Pos.TOP_LEFT); return box;
    }

    private static String share(long part, long whole) { return whole == 0 ? "—" : Math.round(part * 1000.0 / whole) / 10.0 + "%"; }

    private static String bucketKind(LocalDate from, LocalDate to) {
        long days = to.toEpochDay() - from.toEpochDay() + 1;
        return days <= 14 ? "day" : days <= 98 ? "week" : "month";
    }
}
