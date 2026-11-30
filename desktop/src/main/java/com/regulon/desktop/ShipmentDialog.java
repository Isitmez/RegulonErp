package com.regulon.desktop;

import com.regulon.common.domain.RegulonException;
import com.regulon.numbering.DocumentType;
import com.regulon.shipment.domain.Packing;
import com.regulon.shipment.domain.ShippableStock;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import static com.regulon.desktop.RegulonDesktop.*;

/**
 * Prepares a shipment in one dialog: approved stock lines pre-filled with what can be shipped, cartons, weights,
 * carrier, delivery address and dispatch date, with the option to dispatch immediately.
 */
final class ShipmentDialog {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private final RegulonDesktop app;
    ShipmentDialog(RegulonDesktop app) { this.app = app; }

    private record Setup(String orderNumber, String customer, LocalDate due, List<ShippableStock> stock, String number, String lastAddress, String lastReceiver, String lastCarrier) { }

    void open(long orderId, Runnable done) {
        var b = app.backend(); var s = app.session();
        app.run(() -> {
            var order = b.orders().get(s, orderId);
            var customer = b.customers().get(s, order.customerId()).name();
            var previous = b.shipments().overview(s).shipments().stream().filter(r -> r.customer().equals(customer) && r.address() != null).findFirst();
            var carrier = b.shipments().overview(s).shipments().stream().filter(r -> r.customer().equals(customer) && r.packing() != null && r.packing().carrier() != null)
                    .map(r -> r.packing().carrier()).findFirst().orElse(null);
            return new Setup(order.orderNumber(), customer, b.fulfillment().schedule(s, orderId).map(x -> x.dueDate()).orElse(null), b.shipments().shippable(s, orderId),
                    b.numbering().next(s, DocumentType.SHIPMENT), previous.map(r -> r.address()).orElse(null), previous.map(r -> r.receiver()).orElse(null), carrier);
        }, setup -> {
            if (setup.stock().stream().allMatch(x -> x.suggested() == 0)) { app.showNotice("Nothing left to ship for " + setup.orderNumber() + ": all approved pieces are already on shipments."); return; }
            show(orderId, setup, done);
        });
    }

    private void show(long orderId, Setup setup, Runnable done) {
        var dialog = new Dialog<ButtonType>(); dialog.initOwner(app.window()); dialog.setTitle("Prepare shipment - " + setup.orderNumber());
        dialog.getDialogPane().getStylesheets().add(getClass().getResource("regulon.css").toExternalForm());
        var save = new ButtonType("Prepare shipment", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(save, ButtonType.CANCEL);

        var lines = new GridPane(); lines.setHgap(12); lines.setVgap(6);
        String[] heads = {"Style", "Colour / size", "Free", "Still needed", "Ship"};
        for (int i = 0; i < heads.length; i++) lines.add(label(heads[i], "chart-head"), i, 0);
        var fields = new LinkedHashMap<ShippableStock, TextField>();
        int row = 1;
        for (var stock : setup.stock()) {
            var field = new TextField(stock.suggested() == 0 ? "" : Long.toString(stock.suggested())); field.setPrefWidth(80); field.setAlignment(Pos.CENTER_RIGHT);
            field.getStyleClass().add("grid-cell"); field.setPromptText("0"); field.setDisable(stock.suggested() == 0);
            lines.add(label(stock.productCode() + " · " + stock.productName(), "defect-name"), 0, row);
            lines.add(label(Display.title(stock.colour()) + " / " + stock.size(), "muted"), 1, row);
            lines.add(label(Display.number(stock.available() - stock.inDrafts()), "grid-total"), 2, row);
            lines.add(label(Display.number(Math.max(0, stock.lineRemaining() - stock.inDrafts())), "grid-total"), 3, row);
            lines.add(field, 4, row++);
            fields.put(stock, field);
        }
        var cells = new TextField[fields.size()][1]; int r = 0; for (var f : fields.values()) cells[r++][0] = f;

        var perCarton = new TextField("50"); perCarton.setPrefWidth(80);
        var gross = new TextField(); gross.setPromptText("kg"); gross.setPrefWidth(90);
        var net = new TextField(); net.setPromptText("kg"); net.setPrefWidth(90);
        var carrier = new TextField(setup.lastCarrier() == null ? "" : setup.lastCarrier()); carrier.setPromptText("e.g. Yurtici Kargo");
        var tracking = new TextField(); tracking.setPromptText("optional");
        var receiver = new TextField(setup.lastReceiver() == null ? setup.customer() : setup.lastReceiver());
        var address = new TextArea(setup.lastAddress() == null ? "" : setup.lastAddress()); address.setPrefRowCount(2); address.setWrapText(true); address.setPromptText("Delivery address");
        var dispatch = new DatePicker(LocalDate.now()); dispatch.setEditable(false);
        var number = new TextField(setup.number()); number.setPrefWidth(120);
        var dispatchNow = new CheckBox("Dispatch now (posts the shipment and takes the pieces out of stock)");
        var summary = label("", "section-title"); var error = label("", "error"); error.setWrapText(true);

        Runnable refresh = () -> {
            long pieces = 0, cartons = 0; int ppc = parseInt(perCarton.getText());
            for (var f : fields.values()) { long q = parse(f.getText()); pieces += q; if (ppc > 0 && q > 0) cartons += (q + ppc - 1) / ppc; }
            summary.setText(Display.number(pieces) + " pieces" + (ppc > 0 ? "  ·  " + Display.number(cartons) + " carton(s)" : ""));
        };
        GridKeys.install(cells, GridKeys::digits, refresh);
        perCarton.textProperty().addListener((o, a, b) -> refresh.run());
        var all = button("Ship all free", "secondary", () -> fields.forEach((stock, f) -> f.setText(stock.suggested() == 0 ? "" : Long.toString(stock.suggested()))));
        var clear = button("Clear", "secondary", () -> fields.values().forEach(f -> f.setText("")));

        var packing = new GridPane(); packing.setHgap(10); packing.setVgap(8);
        packing.add(caption("Pieces per carton"), 0, 0); packing.add(perCarton, 1, 0);
        packing.add(caption("Gross / net (kg)"), 0, 1); packing.add(new HBox(8, gross, net), 1, 1);
        packing.add(caption("Carrier"), 0, 2); packing.add(carrier, 1, 2);
        packing.add(caption("Tracking number"), 0, 3); packing.add(tracking, 1, 3);
        var delivery = new GridPane(); delivery.setHgap(10); delivery.setVgap(8);
        delivery.add(caption("Receiver"), 0, 0); delivery.add(receiver, 1, 0);
        delivery.add(caption("Address"), 0, 1); delivery.add(address, 1, 1);
        delivery.add(caption("Planned dispatch"), 0, 2); delivery.add(dispatch, 1, 2);
        delivery.add(caption("Shipment number"), 0, 3); delivery.add(number, 1, 3);
        GridPane.setHgrow(receiver, Priority.ALWAYS); GridPane.setHgrow(address, Priority.ALWAYS);
        var packBox = new VBox(8, label("PACKING", "eyebrow"), packing); var deliveryBox = new VBox(8, label("DELIVERY", "eyebrow"), delivery);
        HBox.setHgrow(deliveryBox, Priority.ALWAYS);
        var header = new VBox(4, label(setup.orderNumber() + " · " + setup.customer(), "section-title"),
                label(setup.due() == null ? "No due date" : "Due " + DATE.format(setup.due()) + (setup.due().isBefore(LocalDate.now()) ? " (overdue)" : ""), "muted"));
        var content = new VBox(14, header, label("APPROVED GOODS", "eyebrow"), new ScrollPane(lines) {{ setFitToWidth(true); setPrefViewportHeight(Math.min(240, 36 + 40 * fields.size())); getStyleClass().add("card-scroll"); }},
                new HBox(8, all, clear), new HBox(24, packBox, deliveryBox), dispatchNow, summary,
                label("Free = approved pieces not on another draft shipment. Enter and arrow keys move between quantities; Ctrl+V pastes a column from Excel.", "form-hint"), error);
        content.setStyle("-fx-padding: 20;"); content.setPrefWidth(900);
        dialog.getDialogPane().setContent(content); dialog.setResizable(true);
        refresh.run();
        dispatchNow.selectedProperty().addListener((o, a, now) -> ((Button) dialog.getDialogPane().lookupButton(save)).setText(now ? "Ship now" : "Prepare shipment"));
        Platform.runLater(() -> { if (cells.length > 0) cells[0][0].requestFocus(); });

        Object[] built = new Object[3];
        dialog.getDialogPane().lookupButton(save).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            try {
                var items = new LinkedHashMap<Long, Long>();
                for (var entry : fields.entrySet()) { long q = parse(entry.getValue().getText()); if (q > 0) items.put(entry.getKey().finishedStockId(), q);
                    if (q > entry.getKey().suggested()) throw new IllegalArgumentException(entry.getKey().sku() + ": at most " + entry.getKey().suggested() + " pieces can be shipped."); }
                if (items.isEmpty()) throw new IllegalArgumentException("Enter the pieces to ship.");
                int ppc = parseInt(perCarton.getText()); if (ppc <= 0) throw new IllegalArgumentException("Enter the pieces per carton.");
                built[0] = items;
                built[1] = new Packing(ppc, Display.thousandths(gross.getText()), Display.thousandths(net.getText()), carrier.getText(), tracking.getText());
                boolean hasAddress = !receiver.getText().isBlank() && !address.getText().isBlank();
                if (dispatchNow.isSelected() && !hasAddress) throw new IllegalArgumentException("Enter the receiver and address before dispatching.");
                built[2] = hasAddress;
            } catch (RegulonException | IllegalArgumentException invalid) { error.setText(invalid.getMessage()); event.consume(); }
        });
        if (dialog.showAndWait().orElse(null) != save) return;
        @SuppressWarnings("unchecked") var items = (Map<Long, Long>) built[0];
        var pack = (Packing) built[1]; boolean hasAddress = (Boolean) built[2];
        String shipmentNumber = number.getText(), to = receiver.getText(), where = address.getText(); var date = dispatch.getValue(); boolean post = dispatchNow.isSelected();
        app.run(() -> {
            var b = app.backend(); var s = app.session();
            var shipment = b.shipments().prepare(s, shipmentNumber, orderId, items, pack);
            if (hasAddress) b.fulfillment().configureDelivery(s, shipment.id(), to, where, date);
            if (post) shipment = b.shipments().post(s, UUID.randomUUID().toString(), shipment.id());
            return shipment;
        }, shipment -> { app.showNotice(shipment.shipmentNumber() + (post ? " dispatched." : " prepared as a draft.")); done.run(); });
    }

    private static Label caption(String text) { var l = label(text, "field-label"); l.setMinWidth(Region.USE_PREF_SIZE); return l; }

    private static long parse(String text) { var t = text == null ? "" : text.strip(); return t.matches("[0-9]{1,9}") ? Long.parseLong(t) : 0; }
    private static int parseInt(String text) { long v = parse(text); return v > 10_000 ? 0 : (int) v; }
}
