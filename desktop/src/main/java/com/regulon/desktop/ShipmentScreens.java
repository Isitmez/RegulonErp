package com.regulon.desktop;

import com.regulon.security.domain.Permission;
import com.regulon.shipment.domain.Packing;
import com.regulon.shipment.domain.ShipmentLine;
import com.regulon.shipment.domain.ShippingOverview;
import com.regulon.shipment.domain.ShippingOverview.ShipmentRow;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.FileChooser;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.prefs.Preferences;
import static com.regulon.desktop.RegulonDesktop.*;

/** Shipments: orders ready to ship, shipments by stage with packing and delivery, packing list PDF. */
final class ShipmentScreens {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final Preferences PREFS = Preferences.userNodeForPackage(ShipmentScreens.class).node("shipments"); // own node: screens must not share the "view" key
    private final RegulonDesktop app;
    ShipmentScreens(RegulonDesktop app) { this.app = app; }

    static String stage(String stage) {
        return switch (stage) { case "DRAFT" -> "Draft"; case "IN_TRANSIT" -> "In transit"; case "DELIVERED" -> "Delivered"; default -> "Cancelled"; };
    }

    void show() {
        var content = app.page("Shipments", "Prepare, pack and dispatch quality-approved goods, print packing lists and confirm deliveries.");
        app.run(() -> app.backend().shipments().overview(app.session()), overview -> render(content, overview));
    }

    private void render(VBox content, ShippingOverview overview) {
        var today = LocalDate.now();
        var rows = overview.shipments();
        long readyPieces = overview.ready().stream().mapToLong(ShippingOverview.ReadyOrder::unassigned).sum();
        var drafts = rows.stream().filter(r -> r.stage().equals("DRAFT")).toList();
        var transit = rows.stream().filter(r -> r.stage().equals("IN_TRANSIT")).toList();
        long delivered = rows.stream().filter(r -> r.stage().equals("DELIVERED")).count();
        long overdue = drafts.stream().filter(r -> r.plannedDispatch() != null && r.plannedDispatch().isBefore(today)).count();
        var kpis = new HBox(14, kpi("Ready to ship", Display.number(readyPieces) + " pcs", overview.ready().size() + " order(s) with approved goods"),
                kpi("Drafts", Integer.toString(drafts.size()), Display.number(drafts.stream().mapToLong(ShipmentRow::pieces).sum()) + " pcs packed" + (overdue > 0 ? " · " + overdue + " overdue" : "")),
                kpi("In transit", Integer.toString(transit.size()), Display.number(transit.stream().mapToLong(ShipmentRow::pieces).sum()) + " pcs on the way"),
                kpi("Delivered", Long.toString(delivered), "confirmed deliveries"));
        kpis.getChildren().forEach(n -> HBox.setHgrow(n, Priority.ALWAYS));
        content.getChildren().addAll(kpis, readyPanel(overview), shipmentsPanel(rows));
    }

    private Node readyPanel(ShippingOverview overview) {
        var today = LocalDate.now();
        var table = table(overview.ready(), col("Order", ShippingOverview.ReadyOrder::orderNumber), col("Customer", ShippingOverview.ReadyOrder::customer),
                col("Due", r -> r.dueDate() == null ? "—" : DATE.format(r.dueDate()) + (r.dueDate().isBefore(today) ? "  · overdue" : "")),
                col("Ordered", r -> Display.number(r.ordered())), col("Shipped", r -> Display.number(r.shipped())), col("Ready to ship", r -> Display.number(r.unassigned()) + " pcs"));
        table.setPlaceholder(label("No approved goods are waiting to be shipped.", "form-hint"));
        var prepare = button("Prepare shipment  →", "primary", () -> new ShipmentDialog(app).open(table.getSelectionModel().getSelectedItem().orderId(), () -> app.navigate("Shipments")));
        prepare.disableProperty().bind(table.getSelectionModel().selectedItemProperty().isNull()); prepare.setId("prepare-shipment");
        prepare.setVisible(app.can(Permission.MANAGE_SHIPMENTS)); prepare.setManaged(prepare.isVisible());
        table.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && !prepare.isDisabled()) prepare.fire(); });
        if (!overview.ready().isEmpty()) table.getSelectionModel().selectFirst();
        return panel("Ready to ship · " + overview.ready().size(), table, prepare);
    }

    private Node shipmentsPanel(List<ShipmentRow> all) {
        var group = new ToggleGroup(); var views = new HBox(4); views.getStyleClass().add("view-switch");
        for (var option : List.of("Active", "Delivered", "All")) { var t = new ToggleButton(option); t.setToggleGroup(group); t.setUserData(option); t.getStyleClass().add("view-toggle"); views.getChildren().add(t); }
        var table = new TableView<ShipmentRow>(); table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN); table.setFixedCellSize(47);
        table.getColumns().add(col("Shipment", r -> r.shipment().shipmentNumber()));
        table.getColumns().add(col("Order · customer", r -> r.orderNumber() + " · " + r.customer()));
        table.getColumns().add(stageColumn());
        table.getColumns().add(col("Pieces", r -> Display.number(r.pieces())));
        table.getColumns().add(col("Cartons", r -> r.packing() == null ? "—" : Display.number(r.cartons())));
        table.getColumns().add(col("Dispatch", r -> r.plannedDispatch() == null ? "Not planned" : DATE.format(r.plannedDispatch())));
        table.getColumns().add(col("Ship to", r -> r.receiver() == null ? "Not entered" : r.receiver()));
        table.getColumns().add(col("Carrier · tracking", r -> r.packing() == null || r.packing().carrier() == null ? "—" : r.packing().carrier() + (r.packing().tracking() == null ? "" : " · " + r.packing().tracking())));
        table.setPlaceholder(label("No shipments in this view.", "form-hint"));
        var detail = new VBox(8);
        Runnable filter = () -> {
            var view = (String) group.getSelectedToggle().getUserData();
            try { PREFS.put("view", view); } catch (RuntimeException ignored) { /* optional preference */ }
            table.getItems().setAll(all.stream().filter(r -> switch (view) {
                case "Active" -> r.stage().equals("DRAFT") || r.stage().equals("IN_TRANSIT");
                case "Delivered" -> r.stage().equals("DELIVERED");
                default -> true; }).toList());
            table.setPrefHeight(52 + 47 * Math.max(3, Math.min(8, table.getItems().size())));
            if (!table.getItems().isEmpty()) table.getSelectionModel().selectFirst(); else detail.getChildren().clear();
        };
        String remembered = "Active";
        try { remembered = PREFS.get("view", remembered); } catch (RuntimeException ignored) { /* default view */ }
        for (var toggle : group.getToggles()) if (toggle.getUserData().equals(remembered)) group.selectToggle(toggle);
        if (group.getSelectedToggle() == null) group.selectToggle(group.getToggles().getFirst());
        group.selectedToggleProperty().addListener((o, a, b) -> { if (b == null) group.selectToggle(a); else filter.run(); });

        var dispatch = action("Dispatch", r -> r.stage().equals("DRAFT"), r -> {
            if (r.receiver() == null) { app.showNotice("Enter the delivery address first (Packing & delivery)."); return; }
            app.run(() -> app.backend().shipments().post(app.session(), UUID.randomUUID().toString(), r.shipment().id()), s -> { app.showNotice(s.shipmentNumber() + " dispatched."); app.navigate("Shipments"); });
        }, table); dispatch.setId("ship-dispatch");
        var delivered = action("Mark delivered", r -> r.stage().equals("IN_TRANSIT"), r -> {
            if (r.receiver() == null) { packingForm(r, true); return; }
            app.run(() -> app.backend().fulfillment().markDelivered(app.session(), r.shipment().id()), d -> { app.showNotice(r.shipment().shipmentNumber() + " delivered."); app.navigate("Shipments"); });
        }, table); delivered.setId("ship-delivered");
        var edit = action("Packing & delivery", r -> !r.stage().equals("CANCELLED"), r -> packingForm(r, false), table); edit.setId("ship-edit");
        var pdf = action("Packing list PDF", r -> !r.stage().equals("CANCELLED") && r.pieces() > 0, this::packingList, table); pdf.setId("ship-pdf");
        var cancel = action("Cancel draft", r -> r.stage().equals("DRAFT"), r -> app.run(() -> app.backend().shipments().cancel(app.session(), r.shipment().id()),
                s -> { app.showNotice(s.shipmentNumber() + " cancelled."); app.navigate("Shipments"); }), table);
        for (var b : List.of(dispatch, delivered, edit, cancel)) { b.setVisible(app.can(Permission.MANAGE_SHIPMENTS)); b.setManaged(b.isVisible()); }
        dispatch.getStyleClass().remove("secondary"); dispatch.getStyleClass().add("primary");

        table.getSelectionModel().selectedItemProperty().addListener((o, a, row) -> {
            detail.getChildren().clear(); if (row == null) return;
            app.run(() -> app.backend().shipments().lines(app.session(), row.shipment().id()), lines -> detail.getChildren().setAll(lineSummary(row, lines)));
        });
        filter.run();
        var space = new Region(); HBox.setHgrow(space, Priority.ALWAYS);
        var head = new HBox(10, label("Shipments", "section-title"), space, views); head.setAlignment(Pos.CENTER_LEFT);
        var box = new VBox(14, head, FloorKit.actions(dispatch, delivered, edit, pdf, cancel), table, detail);
        box.getStyleClass().add("panel");
        return box;
    }

    /** Lines grouped by style and colour with their size breakdown and cartons. */
    private Node lineSummary(ShipmentRow row, List<ShipmentLine> lines) {
        record Group(String style, String colour) { }
        var groups = new LinkedHashMap<Group, List<ShipmentLine>>();
        for (var line : lines) groups.computeIfAbsent(new Group(line.productCode() + " · " + line.productName(), Display.title(line.colour())), k -> new ArrayList<>()).add(line);
        var table = table(new ArrayList<>(groups.entrySet()), col("Style", e -> e.getKey().style()), col("Colour", e -> e.getKey().colour()),
                col("Sizes", e -> String.join(" · ", e.getValue().stream().map(l -> l.size() + " " + Display.number(l.quantity())).toList())),
                col("Pieces", e -> Display.number(e.getValue().stream().mapToLong(ShipmentLine::quantity).sum())),
                col("Cartons", e -> row.packing() == null ? "—" : Display.number(e.getValue().stream().mapToLong(l -> row.packing().cartons(l.quantity())).sum())));
        var facts = new FlowPane(6, 6);
        if (row.packing() != null) {
            facts.getChildren().add(label(row.packing().piecesPerCarton() + " pcs / carton", "spec-chip"));
            if (row.packing().grossWeightG() != null) facts.getChildren().add(label("Gross " + Display.quantity(row.packing().grossWeightG()) + " kg", "spec-chip"));
            if (row.packing().netWeightG() != null) facts.getChildren().add(label("Net " + Display.quantity(row.packing().netWeightG()) + " kg", "spec-chip"));
        }
        if (row.address() != null) facts.getChildren().add(label(row.address(), "spec-chip"));
        if (row.deliveredAt() != null) facts.getChildren().add(label("Delivered " + Display.time(row.deliveredAt()), "spec-chip"));
        return new VBox(8, label(row.shipment().shipmentNumber().toUpperCase(Locale.ROOT) + " CONTENTS", "eyebrow"), facts, table);
    }

    // ------------------------------------------------------------------ actions

    private void packingForm(ShipmentRow row, boolean thenDeliver) {
        var p = row.packing();
        var form = new EntryForm(app.window(), "Packing & delivery - " + row.shipment().shipmentNumber())
                .text("ppc", "Pieces per carton", p == null ? "50" : Integer.toString(p.piecesPerCarton()))
                .text("gross", "Gross weight (kg)", p == null || p.grossWeightG() == null ? "" : Display.quantity(p.grossWeightG()))
                .text("net", "Net weight (kg)", p == null || p.netWeightG() == null ? "" : Display.quantity(p.netWeightG()))
                .text("carrier", "Carrier", p == null || p.carrier() == null ? "" : p.carrier())
                .text("tracking", "Tracking number", p == null || p.tracking() == null ? "" : p.tracking());
        boolean deliveryEditable = !row.stage().equals("DELIVERED");
        if (deliveryEditable) form.text("receiver", "Receiver", row.receiver() == null ? row.customer() : row.receiver())
                .text("address", "Address", row.address() == null ? "" : row.address())
                .date("dispatch", "Planned dispatch", row.plannedDispatch() == null ? LocalDate.now() : row.plannedDispatch());
        form.show().ifPresent(v -> {
            try {
                Integer ppc = Display.whole(v.text("ppc"));
                if (ppc == null) throw new IllegalArgumentException("Enter the pieces per carton.");
                var packing = new Packing(ppc, Display.thousandths(v.text("gross")), Display.thousandths(v.text("net")), v.text("carrier"), v.text("tracking"));
                String receiver = deliveryEditable ? v.text("receiver") : null, address = deliveryEditable ? v.text("address") : null;
                var date = deliveryEditable ? v.date("dispatch") : null;
                app.run(() -> {
                    var b = app.backend(); var s = app.session();
                    b.shipments().savePacking(s, row.shipment().id(), packing);
                    if (deliveryEditable && !receiver.isBlank() && !address.isBlank()) b.fulfillment().configureDelivery(s, row.shipment().id(), receiver, address, date);
                    if (thenDeliver) b.fulfillment().markDelivered(s, row.shipment().id());
                    return true;
                }, ignored -> { app.showNotice(thenDeliver ? row.shipment().shipmentNumber() + " delivered." : "Packing and delivery saved."); app.navigate("Shipments"); });
            } catch (RuntimeException invalid) { app.showNotice(invalid.getMessage() == null ? "Check the values." : invalid.getMessage()); }
        });
    }

    private void packingList(ShipmentRow row) {
        var chooser = new FileChooser(); chooser.setTitle("Save packing list");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PDF document", "*.pdf"));
        chooser.setInitialFileName("packing-list-" + row.shipment().shipmentNumber().toLowerCase(Locale.ROOT) + ".pdf");
        var file = chooser.showSaveDialog(app.window());
        if (file == null) return;
        app.run(() -> { var doc = document(row); PackingListPdf.write(file.toPath(), doc); return doc; },
                doc -> app.showNotice("Packing list saved: " + file.getName()));
    }

    /** Packing list content for a shipment, in packing order. */
    PackingListPdf.Doc document(ShipmentRow row) {
        var lines = app.backend().shipments().lines(app.session(), row.shipment().id());
        var p = row.packing() == null ? new Packing(50, null, null, null, null) : row.packing();
        return new PackingListPdf.Doc(row.shipment().shipmentNumber(), row.orderNumber(), row.customer(), row.receiver(), row.address(), row.plannedDispatch(),
                p.carrier(), p.tracking(), p.piecesPerCarton(),
                lines.stream().map(l -> new PackingListPdf.Line(l.productName(), l.productCode() + " · " + l.sku(), Display.title(l.colour()), l.size(), l.quantity())).toList(),
                p.grossWeightG(), p.netWeightG());
    }

    // ------------------------------------------------------------------ helpers

    private Button action(String title, java.util.function.Predicate<ShipmentRow> allowed, java.util.function.Consumer<ShipmentRow> work, TableView<ShipmentRow> table) {
        var b = button(title, "secondary", () -> { var row = table.getSelectionModel().getSelectedItem(); if (row != null) work.accept(row); });
        b.disableProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(() -> table.getSelectionModel().getSelectedItem() == null
                || !allowed.test(table.getSelectionModel().getSelectedItem()), table.getSelectionModel().selectedItemProperty()));
        return b;
    }

    private static TableColumn<ShipmentRow, String> stageColumn() {
        var column = new TableColumn<ShipmentRow, String>("Stage"); column.setSortable(false); column.setMinWidth(120);
        column.setCellValueFactory(row -> new javafx.beans.property.ReadOnlyStringWrapper(row.getValue().stage()));
        column.setCellFactory(ignored -> new TableCell<>() {
            @Override protected void updateItem(String value, boolean empty) {
                super.updateItem(value, empty); setText(null);
                if (empty || value == null) { setGraphic(null); return; }
                var chip = label(stage(value), "status-chip");
                chip.getStyleClass().add(switch (value) { case "DELIVERED" -> "state-done"; case "CANCELLED" -> "state-cancelled"; case "DRAFT" -> "state-draft"; default -> "state-active"; });
                setGraphic(chip);
            }
        });
        return column;
    }

    private static VBox kpi(String title, String value, String caption) {
        var box = new VBox(8, label(title, "muted"), label(value, "stat-value"), label(caption, "form-hint")); box.getStyleClass().add("stat-tile"); box.setMaxWidth(Double.MAX_VALUE); return box;
    }
}
