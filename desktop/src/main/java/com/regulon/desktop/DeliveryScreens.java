package com.regulon.desktop;

import com.regulon.fulfillment.domain.Fulfillment;
import com.regulon.orders.domain.OrderRegisterRow;
import com.regulon.security.domain.Permission;
import com.regulon.shipment.domain.ShippingOverview;
import com.regulon.shipment.domain.ShippingOverview.ShipmentRow;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.prefs.Preferences;
import static com.regulon.desktop.DesktopQueries.all;
import static com.regulon.desktop.FloorKit.*;
import static com.regulon.desktop.RegulonDesktop.*;

/** Deliveries: shipments on the road, on-time performance against the order due dates, late orders and each order's trail. */
final class DeliveryScreens {
    private static final Preferences PREFS = Preferences.userNodeForPackage(DeliveryScreens.class).node("delivery");
    private final RegulonDesktop app;
    DeliveryScreens(RegulonDesktop app) { this.app = app; }

    private record Data(ShippingOverview shipping, Map<Long, OrderRegisterRow> orders) { }

    void show() {
        var content = app.page("Delivery Tracking", "Shipments on the road, deliveries against the customers' due dates and the orders that are running late.");
        app.run(() -> {
            var orders = new HashMap<Long, OrderRegisterRow>();
            for (var row : app.backend().orders().register(app.session())) orders.put(row.order().id(), row);
            return new Data(app.backend().shipments().overview(app.session()), orders);
        }, data -> render(content, data));
    }

    private void reload() { app.navigate("Delivery Tracking"); }

    private LocalDate due(Data data, ShipmentRow r) { var o = data.orders().get(r.shipment().orderId()); return o == null ? null : o.dueDate(); }

    /** True/false when the delivery met the order's due date; null when either date is missing. */
    private Boolean onTime(Data data, ShipmentRow r) {
        var due = due(data, r); var delivered = localDate(r.deliveredAt());
        return due == null || delivered == null ? null : !delivered.isAfter(due);
    }

    private static long transitDays(ShipmentRow r) {
        var left = localDate(r.shipment().postedAt()); if (left == null) return 0;
        var end = r.deliveredAt() == null ? LocalDate.now() : localDate(r.deliveredAt());
        return Math.max(0, ChronoUnit.DAYS.between(left, end));
    }

    private void render(VBox content, Data data) {
        var rows = data.shipping().shipments().stream().filter(r -> !r.stage().equals("CANCELLED")).toList();
        var road = rows.stream().filter(r -> r.stage().equals("IN_TRANSIT")).toList();
        var delivered = rows.stream().filter(r -> r.stage().equals("DELIVERED")).toList();
        var judged = delivered.stream().map(r -> onTime(data, r)).filter(Objects::nonNull).toList();
        long onTime = judged.stream().filter(b -> b).count();
        double avg = delivered.stream().mapToLong(DeliveryScreens::transitDays).average().orElse(0);
        var late = data.orders().values().stream().filter(o -> o.late(LocalDate.now())).sorted(Comparator.comparing(OrderRegisterRow::dueDate)).toList();
        content.getChildren().add(kpis(
                kpi("On the road", Integer.toString(road.size()), Display.number(road.stream().mapToLong(ShipmentRow::pieces).sum()) + " pcs in transit"),
                kpi("Delivered", Integer.toString(delivered.size()), Display.number(delivered.stream().mapToLong(ShipmentRow::pieces).sum()) + " pcs confirmed"),
                kpi("On time", judged.isEmpty() ? "—" : Math.round(100.0 * onTime / judged.size()) + "%", judged.isEmpty() ? "no delivery with a due date yet" : onTime + " of " + judged.size() + " by the due date"),
                kpi("Average transit", delivered.isEmpty() ? "—" : String.format(Locale.ROOT, "%.1f days", avg), late.isEmpty() ? "no late orders" : late.size() + " order(s) past due")));
        if (!road.isEmpty()) content.getChildren().add(roadPanel(data, road));
        if (!late.isEmpty()) content.getChildren().add(latePanel(late));
        content.getChildren().add(shipmentsPanel(data, rows));
    }

    // ------------------------------------------------------------------ on the road

    private Node roadPanel(Data data, List<ShipmentRow> road) {
        var cards = new FlowPane(12, 12);
        for (var r : road) {
            long days = transitDays(r); var due = due(data, r);
            var deliveredButton = button("Mark delivered", "primary", () -> markDelivered(r)); deliveredButton.setId("delivery-card-delivered");
            visible(app.can(Permission.MANAGE_SHIPMENTS), deliveredButton);
            var badge = label(days == 0 ? "left today" : days + " day(s) on the road", days >= 5 ? "badge-soon" : "spec-chip");
            var card = new VBox(8, heading(r.shipment().shipmentNumber(), badge), label(r.customer(), "product-name"),
                    label(Display.number(r.pieces()) + " pcs" + (r.packing() == null ? "" : " · " + r.cartons() + " carton(s)") + " · " + r.orderNumber(), "product-caption"),
                    label(r.receiver() == null ? "Delivery address not entered" : r.receiver(), "form-hint"));
            if (r.packing() != null && r.packing().carrier() != null) card.getChildren().add(label(r.packing().carrier() + (r.packing().tracking() == null ? "" : " · " + r.packing().tracking()), "spec-chip"));
            if (due != null) card.getChildren().add(label("due " + date(due) + (due.isBefore(LocalDate.now()) ? " · late" : ""), due.isBefore(LocalDate.now()) ? "badge-late" : "form-hint"));
            card.getChildren().add(deliveredButton);
            card.getStyleClass().add("board-card"); card.setPrefWidth(300); card.setStyle("-fx-cursor: default;");
            cards.getChildren().add(card);
        }
        return panel("On the road · " + road.size(), cards);
    }

    private void markDelivered(ShipmentRow r) {
        if (r.receiver() == null) { app.showNotice("Enter the delivery address first (Shipments → Packing & delivery)."); return; }
        app.run(() -> app.backend().fulfillment().markDelivered(app.session(), r.shipment().id()),
                d -> { app.showNotice(r.shipment().shipmentNumber() + " delivered to " + r.receiver() + "."); reload(); });
    }

    // ------------------------------------------------------------------ late orders

    private Node latePanel(List<OrderRegisterRow> late) {
        var table = table(late, wide(col("Order", (OrderRegisterRow o) -> o.order().orderNumber()), 150), wide(col("Customer", OrderRegisterRow::customer), 200),
                styled("Due", o -> date(o.dueDate()) + "  · " + ChronoUnit.DAYS.between(o.dueDate(), LocalDate.now()) + " day(s) late", o -> "plan-late"),
                col("Status", o -> OrdersScreens.status(o.order().status())),
                meter("Shipped", o -> o.pieces() == 0 ? 0 : (double) o.shipped() / o.pieces(), o -> Display.number(o.shipped()) + " / " + Display.number(o.pieces())),
                col("Ready to ship", o -> o.approved() > o.shipped() ? Display.number(o.approved() - o.shipped()) + " pcs" : "—"));
        table.setPrefHeight(52 + 47 * Math.max(2, Math.min(6, late.size())));
        var open = action("Open order  →", (OrderRegisterRow o) -> true, o -> app.orderDetail(o.order().id()), table); primary(open);
        table.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && !open.isDisabled()) open.fire(); });
        return panel("Late orders · " + late.size(), table, new FlowPane(8, 8, open));
    }

    // ------------------------------------------------------------------ all shipments

    private Node shipmentsPanel(Data data, List<ShipmentRow> all) {
        var holder = new HBox(4); var group = views(holder, PREFS, List.of("On the road", "Delivered", "Not dispatched", "All"));
        var table = new TableView<ShipmentRow>(); table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN); table.setFixedCellSize(47);
        table.getColumns().add(fixed(col("Shipment", r -> r.shipment().shipmentNumber()), 120));
        table.getColumns().add(wide(col("Customer", ShipmentRow::customer), 170));
        table.getColumns().add(fixed(col("Order", ShipmentRow::orderNumber), 150));
        table.getColumns().add(chip("Stage", r -> ShipmentScreens.stage(r.stage()), r -> switch (r.stage()) { case "DELIVERED" -> "state-done"; case "DRAFT" -> "state-draft"; default -> "state-active"; }));
        table.getColumns().add(col("Pieces", r -> Display.number(r.pieces())));
        table.getColumns().add(col("Left", r -> r.shipment().postedAt() == null ? (r.plannedDispatch() == null ? "—" : "plan " + date(r.plannedDispatch())) : date(localDate(r.shipment().postedAt()))));
        table.getColumns().add(col("Delivered", r -> r.deliveredAt() == null ? "—" : date(localDate(r.deliveredAt()))));
        table.getColumns().add(col("Transit", r -> r.shipment().postedAt() == null ? "—" : transitDays(r) + " day(s)"));
        table.getColumns().add(styled("Due date", r -> { var d = due(data, r); var t = onTime(data, r); return d == null ? "—" : date(d) + (t == null ? "" : t ? "  · on time" : "  · late"); },
                r -> { var t = onTime(data, r); return t == null ? null : t ? "plan-ok" : "plan-late"; }));
        table.setPlaceholder(label("No shipments in this view.", "form-hint"));
        var trail = new VBox(8);
        Runnable filter = () -> {
            var view = (String) group.getSelectedToggle().getUserData();
            table.getItems().setAll(all.stream().filter(r -> switch (view) {
                case "On the road" -> r.stage().equals("IN_TRANSIT");
                case "Delivered" -> r.stage().equals("DELIVERED");
                case "Not dispatched" -> r.stage().equals("DRAFT");
                default -> true;
            }).toList());
            table.setPrefHeight(52 + 47 * Math.max(3, Math.min(10, table.getItems().size())));
            if (!table.getItems().isEmpty()) table.getSelectionModel().selectFirst(); else trail.getChildren().clear();
        };
        group.selectedToggleProperty().addListener((o, a, b) -> { if (b != null) filter.run(); });
        var delivered = action("Mark delivered", (ShipmentRow r) -> r.stage().equals("IN_TRANSIT"), this::markDelivered, table); delivered.setId("delivery-delivered"); primary(delivered);
        var address = action("Delivery address", (ShipmentRow r) -> !r.stage().equals("DELIVERED"), this::address, table); address.setId("delivery-address");
        visible(app.can(Permission.MANAGE_SHIPMENTS), delivered, address);
        var order = action("Open order", (ShipmentRow r) -> true, r -> app.orderDetail(r.shipment().orderId()), table);
        table.getSelectionModel().selectedItemProperty().addListener((o, a, r) -> { trail.getChildren().clear(); if (r != null) loadTrail(r, trail); });
        filter.run();
        var export = ExportActions.buttons(app, "Deliveries", () -> {
            var rows = new ArrayList<List<String>>();
            rows.add(List.of("Shipment", "Customer", "Order", "Stage", "Pieces", "Left", "Delivered", "Transit days", "Due date", "On time", "Receiver", "Address"));
            for (var r : table.getItems()) { var d = due(data, r); var t = onTime(data, r);
                rows.add(List.of(r.shipment().shipmentNumber(), r.customer(), r.orderNumber(), ShipmentScreens.stage(r.stage()), Long.toString(r.pieces()),
                        r.shipment().postedAt() == null ? "" : Display.time(r.shipment().postedAt()), r.deliveredAt() == null ? "" : Display.time(r.deliveredAt()),
                        r.shipment().postedAt() == null ? "" : Long.toString(transitDays(r)), d == null ? "" : date(d), t == null ? "" : t ? "yes" : "no",
                        r.receiver() == null ? "" : r.receiver(), r.address() == null ? "" : r.address())); }
            return rows;
        });
        var box = new VBox(14, heading("Shipments · " + all.size(), holder), new FlowPane(8, 8, delivered, address, order, export), table, trail);
        box.getStyleClass().add("panel");
        return box;
    }

    /** The order's trail: due date changes, shipment and delivery events. */
    private void loadTrail(ShipmentRow r, VBox target) {
        app.run(() -> all((l, o) -> app.backend().fulfillment().timeline(app.session(), r.shipment().orderId(), l, o)), events -> {
            var feed = new VBox(0);
            var sorted = new ArrayList<>(events.stream().filter(e -> TRAIL.contains(e.source())).toList());
            sorted.sort(Comparator.comparing(Fulfillment.Event::occurredAt).reversed());
            for (var e : sorted.subList(0, Math.min(8, sorted.size()))) {
                var dot = new Region(); dot.getStyleClass().add("feed-dot"); dot.setMinSize(10, 10); dot.setMaxSize(10, 10);
                var text = new VBox(2, label(trail(e), "feed-title"),
                        label(Display.time(e.occurredAt()) + " · " + Display.title(e.source()), "feed-meta"));
                var line = new HBox(12, dot, text); line.setAlignment(javafx.geometry.Pos.TOP_LEFT); line.setStyle("-fx-padding: 6 0;");
                feed.getChildren().add(line);
            }
            if (sorted.isEmpty()) feed.getChildren().add(hint("No events recorded for this order yet."));
            var facts = new FlowPane(6, 6);
            if (r.receiver() != null) facts.getChildren().add(label(r.receiver(), "spec-chip"));
            if (r.address() != null) facts.getChildren().add(label(r.address(), "spec-chip"));
            if (r.packing() != null && r.packing().carrier() != null) facts.getChildren().add(label(r.packing().carrier() + (r.packing().tracking() == null ? "" : " · " + r.packing().tracking()), "spec-chip"));
            target.getChildren().setAll(label(r.orderNumber().toUpperCase(Locale.ROOT) + " · ORDER TRAIL", "eyebrow"), facts, feed);
        });
    }

    private static final Set<String> TRAIL = Set.of("ORDER", "PRODUCTION", "QUALITY", "SHIPMENT", "FULFILLMENT", "RETURNS");

    /** A readable line for an order trail event. */
    private static String trail(Fulfillment.Event e) {
        String event = e.event() == null ? "" : e.event(), detail = e.detail() == null ? "" : e.detail();
        return switch (e.source()) {
            case "ORDER" -> "Order " + Display.title(event.replace('_', ' ')).toLowerCase(Locale.ROOT);
            case "PRODUCTION" -> "Production " + detail.replaceAll(":.*", "") + " → " + Display.title(event.replace('_', ' ')).toLowerCase(Locale.ROOT);
            case "QUALITY" -> "Quality decision · " + detail;
            case "SHIPMENT" -> "Shipment " + detail + " dispatched";
            case "RETURNS" -> "Return " + detail;
            case "FULFILLMENT" -> switch (event) {
                case "DUE_DATE_CHANGED" -> "Due date set to " + detail;
                case "DELIVERY_DETAILS_CHANGED" -> "Delivery address entered";
                case "DELIVERED" -> "Delivery confirmed";
                default -> Display.title(event.replace('_', ' '));
            };
            default -> Display.title(event.replace('_', ' ')) + (detail.isBlank() ? "" : " · " + detail);
        };
    }

    private void address(ShipmentRow r) {
        new EntryForm(app.window(), "Delivery address - " + r.shipment().shipmentNumber())
                .text("receiver", "Receiver", r.receiver() == null ? r.customer() : r.receiver())
                .text("address", "Address", r.address() == null ? "" : r.address())
                .date("dispatch", "Planned dispatch", r.plannedDispatch() == null ? LocalDate.now() : r.plannedDispatch())
                .show().ifPresent(v -> {
                    String receiver = v.text("receiver"), where = v.text("address"); var date = v.date("dispatch");
                    if (receiver.isBlank() || where.isBlank()) { app.showNotice("Enter the receiver and the address."); return; }
                    app.run(() -> app.backend().fulfillment().configureDelivery(app.session(), r.shipment().id(), receiver, where, date),
                            d -> { app.showNotice("Delivery address of " + r.shipment().shipmentNumber() + " saved."); reload(); });
                });
    }
}
