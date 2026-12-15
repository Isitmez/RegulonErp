package com.regulon.desktop;

import com.regulon.inventory.domain.Warehouse;
import com.regulon.security.domain.Permission;
import com.regulon.transfers.domain.MovableLot;
import com.regulon.transfers.domain.TransferStatus;
import com.regulon.transfers.domain.TransferView;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.util.*;
import java.util.prefs.Preferences;
import static com.regulon.desktop.DesktopQueries.all;
import static com.regulon.desktop.FloorKit.*;
import static com.regulon.desktop.RegulonDesktop.*;

/** Stock moving between warehouses: what is on the road, waiting to leave or received, and sending a lot in one step. */
final class TransferScreens {
    private static final Preferences PREFS = Preferences.userNodeForPackage(TransferScreens.class).node("transfers");
    private final RegulonDesktop app;
    TransferScreens(RegulonDesktop app) { this.app = app; }

    void show() {
        var content = app.page("Warehouse Transfers", "Move rolls and trims between warehouses: send in one step, receive on arrival, see what is on the road.");
        var send = button("+ Send stock", "primary", this::send); send.setId("transfer-new");
        visible(app.can(Permission.MANAGE_INVENTORY), send);
        app.headerActions(content, send);
        app.run(() -> app.backend().transfers().views(app.session()), rows -> render(content, rows));
    }

    private void reload() { app.navigate("Warehouse Transfers"); }

    static String status(TransferStatus status) {
        return switch (status) { case DRAFT -> "Waiting to leave"; case IN_TRANSIT -> "On the road"; case RECEIVED -> "Received"; case CANCELLED -> "Cancelled"; };
    }

    private static String statusStyle(TransferStatus status) {
        return switch (status) { case DRAFT -> "state-draft"; case IN_TRANSIT -> "state-active"; case RECEIVED -> "state-done"; case CANCELLED -> "state-cancelled"; };
    }

    private void render(VBox content, List<TransferView> rows) {
        var road = rows.stream().filter(r -> r.transfer().status() == TransferStatus.IN_TRANSIT).toList();
        var waiting = rows.stream().filter(r -> r.transfer().status() == TransferStatus.DRAFT).toList();
        var received = rows.stream().filter(r -> r.transfer().status() == TransferStatus.RECEIVED).toList();
        long oldest = road.stream().mapToLong(r -> daysSince(r.transfer().dispatchedAt())).max().orElse(0);
        long recent = received.stream().filter(r -> daysSince(r.transfer().receivedAt()) <= 30).count();
        content.getChildren().add(kpis(
                kpi("On the road", Integer.toString(road.size()), road.isEmpty() ? "nothing in transit" : "oldest left " + (oldest == 0 ? "today" : oldest + " day(s) ago")),
                kpi("Waiting to leave", Integer.toString(waiting.size()), "created, stock not yet taken out"),
                kpi("Received", Long.toString(recent), "in the last 30 days")));
        if (!road.isEmpty()) content.getChildren().add(roadPanel(road));
        content.getChildren().add(table(rows));
    }

    /** One card per transfer on the road with a receive button. */
    private Node roadPanel(List<TransferView> road) {
        var cards = new FlowPane(12, 12);
        for (var r : road) {
            long days = daysSince(r.transfer().dispatchedAt());
            var receive = button("Receive", "primary", () -> receive(r)); receive.setId("transfer-receive-card");
            visible(app.can(Permission.MANAGE_INVENTORY), receive);
            var head = heading(r.transfer().transferNumber(), label(days == 0 ? "left today" : days + " day(s) on the road", days >= 3 ? "badge-soon" : "spec-chip"));
            var card = new VBox(8, head, label(r.materialCode() + " · " + r.materialName(), "product-name"),
                    label(qty(r.transfer().quantity(), r.unit()) + "  ·  " + lotText(r), "product-caption"),
                    label(code(r.fromWarehouse()) + "  →  " + code(r.toWarehouse()), "form-hint"), receive);
            card.getStyleClass().add("board-card"); card.setPrefWidth(300); card.setStyle("-fx-cursor: default;");
            cards.getChildren().add(card);
        }
        return panel("On the road · " + road.size(), cards);
    }

    /** "DEMO-MAIN" from "DEMO-MAIN · Demo main warehouse". */
    private static String code(String warehouse) { int dot = warehouse.indexOf(" · "); return dot < 0 ? warehouse : warehouse.substring(0, dot); }

    private static String lotText(TransferView r) { return "lot " + r.lotCode() + (r.rollCode().isEmpty() ? "" : " / " + r.rollCode()); }

    private Node table(List<TransferView> all) {
        var holder = new HBox(4); var group = views(holder, PREFS, List.of("Open", "Received", "Cancelled", "All"));
        var search = new TextField(); search.setPromptText("Search material, lot or warehouse…"); search.setPrefWidth(250);
        var table = new TableView<TransferView>(); table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN); table.setFixedCellSize(47);
        table.getColumns().add(fixed(col("Transfer", r -> r.transfer().transferNumber()), 110));
        table.getColumns().add(wide(col("Material", r -> r.materialCode() + " · " + r.materialName()), 230));
        table.getColumns().add(col("Lot / roll", r -> r.lotCode() + (r.rollCode().isEmpty() ? "" : " / " + r.rollCode())));
        table.getColumns().add(col("Quantity", r -> qty(r.transfer().quantity(), r.unit())));
        table.getColumns().add(wide(col("From → to", r -> code(r.fromWarehouse()) + "  →  " + code(r.toWarehouse())), 220));
        table.getColumns().add(fixed(chip("Status", r -> status(r.transfer().status()), r -> statusStyle(r.transfer().status())), 150));
        table.getColumns().add(col("Left", r -> r.transfer().dispatchedAt() == null ? "—" : date(localDate(r.transfer().dispatchedAt()))));
        table.getColumns().add(col("Arrived", r -> r.transfer().receivedAt() == null ? "—" : date(localDate(r.transfer().receivedAt()))));
        table.setPlaceholder(label("No transfers in this view. Use + Send stock to move a lot to another warehouse.", "form-hint"));
        Runnable filter = () -> {
            var view = (String) group.getSelectedToggle().getUserData(); var needle = search.getText().strip().toLowerCase(Locale.ROOT);
            table.getItems().setAll(all.stream().filter(r -> switch (view) {
                case "Open" -> r.transfer().status() == TransferStatus.DRAFT || r.transfer().status() == TransferStatus.IN_TRANSIT;
                case "Cancelled" -> r.transfer().status() == TransferStatus.CANCELLED;
                case "Received" -> r.transfer().status() == TransferStatus.RECEIVED;
                default -> true;
            }).filter(r -> needle.isEmpty() || (r.transfer().transferNumber() + " " + r.materialCode() + " " + r.materialName() + " " + r.lotCode() + " " + r.rollCode()
                    + " " + r.fromWarehouse() + " " + r.toWarehouse()).toLowerCase(Locale.ROOT).contains(needle)).toList());
            table.setPrefHeight(52 + 47 * Math.max(3, Math.min(10, table.getItems().size())));
            if (!table.getItems().isEmpty()) table.getSelectionModel().selectFirst();
        };
        group.selectedToggleProperty().addListener((o, a, b) -> { if (b != null) filter.run(); });
        search.textProperty().addListener((o, a, b) -> filter.run());
        var dispatch = action("Dispatch", (TransferView r) -> r.transfer().status() == TransferStatus.DRAFT, r ->
                app.run(() -> app.backend().transfers().dispatch(app.session(), r.transfer().id()), t -> { app.showNotice(t.transferNumber() + " is on the road."); reload(); }), table);
        dispatch.setId("transfer-dispatch"); primary(dispatch);
        var receive = action("Receive", (TransferView r) -> r.transfer().status() == TransferStatus.IN_TRANSIT, this::receive, table); receive.setId("transfer-receive");
        var cancel = action("Cancel transfer…", (TransferView r) -> r.transfer().status() == TransferStatus.DRAFT || r.transfer().status() == TransferStatus.IN_TRANSIT,
                this::cancel, table); cancel.setId("transfer-cancel");
        visible(app.can(Permission.MANAGE_INVENTORY), dispatch, receive, cancel);
        filter.run();
        var export = ExportActions.buttons(app, "Warehouse transfers", () -> {
            var rows = new ArrayList<List<String>>();
            rows.add(List.of("Transfer", "Material", "Lot / roll", "Quantity", "From", "To", "Status", "Left", "Arrived"));
            for (var r : table.getItems()) rows.add(List.of(r.transfer().transferNumber(), r.materialCode() + " " + r.materialName(), r.lotCode() + " " + r.rollCode(),
                    qty(r.transfer().quantity(), r.unit()), r.fromWarehouse(), r.toWarehouse(), status(r.transfer().status()),
                    r.transfer().dispatchedAt() == null ? "" : Display.time(r.transfer().dispatchedAt()), r.transfer().receivedAt() == null ? "" : Display.time(r.transfer().receivedAt())));
            return rows;
        });
        var box = new VBox(14, heading("Transfers · " + all.size(), search, holder), FloorKit.actions(dispatch, receive, cancel, export), table);
        box.getStyleClass().add("panel");
        return box;
    }

    private void receive(TransferView r) {
        app.run(() -> app.backend().transfers().receive(app.session(), r.transfer().id()),
                t -> { app.showNotice(t.transferNumber() + " received into " + r.toWarehouse() + "."); reload(); });
    }

    /** Cancellation is final; stock on the road goes back to its source lot. The reason is kept in the activity log. */
    private void cancel(TransferView r) {
        boolean onRoad = r.transfer().status() == TransferStatus.IN_TRANSIT;
        new EntryForm(app.window(), "Cancel transfer - " + r.transfer().transferNumber())
                .text("reason", "Reason", "")
                .note(onRoad ? qty(r.transfer().quantity(), r.unit()) + " goes back to " + lotText(r) + " in " + code(r.fromWarehouse()) + ". This cannot be undone."
                        : "No stock has left yet, so nothing moves. This cannot be undone.")
                .show().ifPresent(v -> {
                    String reason = v.text("reason");
                    app.run(() -> app.backend().transfers().cancel(app.session(), r.transfer().id(), reason),
                            t -> { app.showNotice(t.transferNumber() + " cancelled."); reload(); });
                });
    }

    // ------------------------------------------------------------------ send stock

    private record SendData(List<MovableLot> lots, List<Warehouse> warehouses, Map<Long, Long> owners) { }

    private void send() {
        app.run(() -> {
            var lots = app.backend().transfers().movableLots(app.session());
            var warehouses = all((l, o) -> app.backend().warehouses().list(app.session(), l, o));
            return new SendData(lots, warehouses, app.backend().warehouses().owners(app.session()));
        }, this::sendDialog);
    }

    private void sendDialog(SendData data) {
        if (data.lots().isEmpty()) { app.showNotice("No stock to move: every lot is empty or reserved."); return; }
        var dialog = dialog(app, "Send stock to another warehouse");
        var save = new ButtonType("Send now", ButtonBar.ButtonData.OK_DONE);
        var draft = new ButtonType("Save as waiting", ButtonBar.ButtonData.OTHER);
        dialog.getDialogPane().getButtonTypes().addAll(save, draft, ButtonType.CANCEL);
        var materials = new ArrayList<String>(); for (var l : data.lots()) { var m = l.materialCode() + " · " + l.materialName(); if (!materials.contains(m)) materials.add(m); }
        var material = picker(materials, m -> m); material.setId("transfer-material");
        var lot = picker(List.<MovableLot>of(), l -> l.warehouse() + "  ·  lot " + l.lotCode() + (l.rollCode().isEmpty() ? "" : " / " + l.rollCode()) + "  ·  " + qty(l.available(), l.unit()) + " free");
        lot.setId("transfer-lot");
        var destination = picker(List.<Warehouse>of(), w -> w.code() + " · " + w.name()); destination.setId("transfer-destination");
        var quantity = new TextField(); quantity.setPromptText("e.g. 25"); quantity.setId("transfer-quantity");
        var all = button("All", "secondary", () -> { var l = lot.getValue(); if (l != null) quantity.setText(Display.quantity(l.available())); });
        var unit = label("", "form-hint");
        var info = hint(""); var error = label("", "error"); error.setWrapText(true);
        material.valueProperty().addListener((o, a, m) -> {
            lot.getItems().setAll(data.lots().stream().filter(l -> (l.materialCode() + " · " + l.materialName()).equals(m)).toList());
            if (!lot.getItems().isEmpty()) lot.getSelectionModel().selectFirst();
        });
        lot.valueProperty().addListener((o, a, l) -> {
            destination.getItems().clear(); unit.setText(""); info.setText("");
            if (l == null) return;
            unit.setText(unit(l.unit()));
            destination.getItems().setAll(data.warehouses().stream().filter(w -> w.id() != l.warehouseId() && Objects.equals(data.owners().get(w.id()), l.ownerId())).toList());
            if (!destination.getItems().isEmpty()) destination.getSelectionModel().selectFirst();
            info.setText(l.owner() == null ? "Company stock. " + qty(l.available(), l.unit()) + " free in this lot."
                    : "Customer stock of " + l.owner() + ": it can only move between that customer's warehouses.");
            if (destination.getItems().isEmpty()) info.setText(info.getText() + " No other warehouse can take it.");
        });
        material.getSelectionModel().selectFirst();
        var amount = new HBox(8, quantity, unit, all); amount.setAlignment(javafx.geometry.Pos.CENTER_LEFT); HBox.setHgrow(quantity, Priority.ALWAYS);
        var form = form();
        row(form, "Material", material); row(form, "From lot", lot); row(form, "To warehouse", destination); row(form, "Quantity", amount);
        var content = new VBox(14, form, info, hint("Send now takes the stock out of the source at once and puts the transfer on the road; it becomes available in the "
                + "destination when you receive it. Save as waiting keeps the stock where it is until you dispatch."), error);
        content.setStyle("-fx-padding: 20;"); content.setPrefWidth(620);
        dialog.getDialogPane().setContent(content);
        long[] parsed = {0};
        for (var type : List.of(save, draft)) dialog.getDialogPane().lookupButton(type).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            var l = lot.getValue(); Long value;
            try { value = Display.thousandths(quantity.getText()); } catch (IllegalArgumentException invalid) { value = null; }
            String problem = l == null ? "Choose the lot to send." : destination.getValue() == null ? "Choose the warehouse that receives the stock."
                    : value == null || value <= 0 ? "Enter the quantity to send." : value > l.available() ? "Only " + qty(l.available(), l.unit()) + " is free in this lot."
                    : l.unit() == com.regulon.inventory.domain.MaterialUnit.PIECE && value % 1_000 != 0 ? "Pieces are sent whole." : null;
            if (problem != null) { error.setText(problem); event.consume(); return; }
            parsed[0] = value;
        });
        var answer = dialog.showAndWait().orElse(ButtonType.CANCEL);
        if (answer != save && answer != draft) return;
        long lotId = lot.getValue().lotId(), to = destination.getValue().id(), amountValue = parsed[0]; boolean now = answer == save;
        app.run(() -> app.backend().transfers().create(app.session(), null, lotId, to, amountValue, now),
                t -> { app.showNotice(t.transferNumber() + (now ? " is on the road." : " saved; dispatch it when the stock leaves.")); reload(); });
    }
}
