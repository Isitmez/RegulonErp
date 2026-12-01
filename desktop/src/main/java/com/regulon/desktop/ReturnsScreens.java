package com.regulon.desktop;

import com.regulon.inventory.domain.Warehouse;
import com.regulon.returns.domain.ReturnView;
import com.regulon.returns.domain.ReturnView.Stage;
import com.regulon.returns.domain.ReturnableItem;
import com.regulon.security.domain.Permission;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.util.*;
import java.util.prefs.Preferences;
import static com.regulon.desktop.DesktopQueries.all;
import static com.regulon.desktop.FloorKit.*;
import static com.regulon.desktop.RegulonDesktop.*;

/** Customer returns from receipt through rework and quality check to the replacement, with the next step one click away. */
final class ReturnsScreens {
    private static final Preferences PREFS = Preferences.userNodeForPackage(ReturnsScreens.class).node("returns");
    private static final List<String> REASONS = List.of("Wrong size", "Open seam", "Colour shading", "Stain", "Hole in fabric", "Missing or wrong label", "Shrinkage after wash");
    private final RegulonDesktop app;
    ReturnsScreens(RegulonDesktop app) { this.app = app; }

    void show() {
        var content = app.page("Returns & Rework", "Goods sent back by customers: receive, rework, check and replace them, with every step on one screen.");
        var receive = button("+ Receive return", "primary", this::receive); receive.setId("return-new");
        visible(app.can(Permission.MANAGE_SHIPMENTS), receive);
        app.headerActions(content, receive);
        app.run(() -> app.backend().returns().views(app.session()), rows -> render(content, rows));
    }

    private void reload() { app.navigate("Returns & Rework"); }

    static String stage(Stage stage) {
        return switch (stage) {
            case RECEIVED -> "Received"; case REWORK -> "In rework"; case AWAITING_QC -> "Awaiting check"; case READY_TO_REPLACE -> "Ready to replace";
            case REPLACING -> "Replacement sent"; case CLOSED -> "Closed"; case SCRAPPED -> "Scrapped";
        };
    }

    private static String stageStyle(Stage stage) {
        return switch (stage) {
            case RECEIVED -> "badge-soon"; case REWORK, AWAITING_QC, READY_TO_REPLACE, REPLACING -> "state-active"; case CLOSED -> "state-done"; case SCRAPPED -> "state-cancelled";
        };
    }

    private static boolean open(ReturnView v) { return v.stage() != Stage.CLOSED && v.stage() != Stage.SCRAPPED; }

    private void render(VBox content, List<ReturnView> rows) {
        long open = rows.stream().filter(ReturnsScreens::open).mapToLong(v -> v.record().quantity()).sum();
        long rework = rows.stream().filter(v -> v.stage() == Stage.REWORK || v.stage() == Stage.AWAITING_QC).mapToLong(v -> v.record().quantity()).sum();
        long onTheWay = rows.stream().mapToLong(v -> v.replaced() - v.replacedDelivered()).sum();
        long lost = rows.stream().filter(v -> v.stage() == Stage.SCRAPPED).mapToLong(v -> v.record().quantity()).sum() + rows.stream().mapToLong(ReturnView::rejected).sum();
        var reasons = new LinkedHashMap<String, Long>();
        for (var v : rows) reasons.merge(v.record().reason(), v.record().quantity(), Long::sum);
        var top = reasons.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
        content.getChildren().add(kpis(
                kpi("Open returns", Display.number(open) + " pcs", rows.stream().filter(ReturnsScreens::open).count() + " return(s) not closed"),
                kpi("In rework", Display.number(rework) + " pcs", "being repaired or waiting for the quality check"),
                kpi("Replacements on the way", Display.number(onTheWay) + " pcs", "sent back to customers, not yet delivered"),
                kpi("Lost", Display.number(lost) + " pcs", top == null ? "scrapped or rejected after rework" : "most common reason: " + top)));
        content.getChildren().add(table(rows));
    }

    private Node table(List<ReturnView> all) {
        var holder = new HBox(4); var group = views(holder, PREFS, List.of("Open", "Closed", "All"));
        var search = new TextField(); search.setPromptText("Search return, order, customer or reason…"); search.setPrefWidth(260);
        var table = new TableView<ReturnView>(); table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.getColumns().add(fixed(col("Return", v -> v.record().returnNumber()), 100));
        table.getColumns().add(wide(col("Customer", ReturnView::customer), 170));
        table.getColumns().add(col("Pieces", v -> Display.number(v.record().quantity())));
        table.getColumns().add(wide(col("Reason", v -> v.record().reason()), 230));
        table.getColumns().add(fixed(chip("Stage", v -> stage(v.stage()), v -> stageStyle(v.stage())), 160));
        table.getColumns().add(col("Received", v -> v.receivedAt() == null ? "—" : date(localDate(v.receivedAt()))));
        app.addProductColumn(table, ReturnView::productId, ReturnView::productCode, ReturnView::productName, v -> v.productCode() + " · " + v.size() + " · " + Display.title(v.colour()));
        table.getColumns().getFirst().setMinWidth(200); table.getColumns().getFirst().setPrefWidth(210);
        table.setPlaceholder(label("No returns in this view. Use + Receive return when a customer sends goods back.", "form-hint"));
        var detail = new VBox(10);
        Runnable filter = () -> {
            var view = (String) group.getSelectedToggle().getUserData(); var needle = search.getText().strip().toLowerCase(Locale.ROOT);
            table.getItems().setAll(all.stream().filter(v -> switch (view) { case "Open" -> open(v); case "Closed" -> !open(v); default -> true; })
                    .filter(v -> needle.isEmpty() || (v.record().returnNumber() + " " + v.orderNumber() + " " + v.customer() + " " + v.record().reason() + " " + v.productName())
                            .toLowerCase(Locale.ROOT).contains(needle)).toList());
            table.setPrefHeight(52 + 62 * Math.max(3, Math.min(8, table.getItems().size())));
            if (!table.getItems().isEmpty()) table.getSelectionModel().selectFirst(); else detail.getChildren().clear();
        };
        group.selectedToggleProperty().addListener((o, a, b) -> { if (b != null) filter.run(); });
        search.textProperty().addListener((o, a, b) -> filter.run());

        boolean quality = app.can(Permission.MANAGE_QUALITY), shipping = app.can(Permission.MANAGE_SHIPMENTS);
        var next = action("Next step", (ReturnView v) -> nextStep(v, quality, shipping) != null, v -> nextStep(v, quality, shipping).run(), table);
        next.setId("return-next"); primary(next);
        var scrap = action("Scrap", (ReturnView v) -> v.stage() == Stage.RECEIVED || v.stage() == Stage.REWORK, this::scrap, table); scrap.setId("return-scrap");
        visible(quality, scrap);
        visible(quality || shipping, next);
        table.getSelectionModel().selectedItemProperty().addListener((o, a, v) -> {
            detail.getChildren().clear();
            next.setText(v == null ? "Next step" : switch (v.stage()) {
                case RECEIVED -> "Start rework"; case REWORK -> "Rework done"; case AWAITING_QC -> "Quality check…"; case READY_TO_REPLACE -> "Send replacement…";
                case REPLACING -> "Replacement delivered"; case CLOSED, SCRAPPED -> "Next step";
            });
            if (v != null) detail.getChildren().add(detail(v));
        });
        table.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && !next.isDisabled()) next.fire(); });
        filter.run();
        var export = ExportActions.buttons(app, "Customer returns", () -> {
            var rows = new ArrayList<List<String>>();
            rows.add(List.of("Return", "Customer", "Order", "Shipment", "Product", "Size", "Colour", "Pieces", "Reason", "Stage", "Accepted", "Rejected", "Replaced", "Received"));
            for (var v : table.getItems()) rows.add(List.of(v.record().returnNumber(), v.customer(), v.orderNumber(), v.shipmentNumber(), v.productCode() + " " + v.productName(),
                    v.size(), Display.title(v.colour()), Long.toString(v.record().quantity()), v.record().reason(), stage(v.stage()), Long.toString(v.accepted()),
                    Long.toString(v.rejected()), Long.toString(v.replaced()), v.receivedAt() == null ? "" : Display.time(v.receivedAt())));
            return rows;
        });
        var box = new VBox(14, heading("Returns · " + all.size(), search, holder), new FlowPane(8, 8, next, scrap, export), table, detail);
        box.getStyleClass().add("panel");
        return box;
    }

    /** What the next-step button does for this return and user, or null when nothing is due. */
    private Runnable nextStep(ReturnView v, boolean quality, boolean shipping) {
        return switch (v.stage()) {
            case RECEIVED -> quality ? () -> transition(v, "Start rework - " + v.record().returnNumber(), "What will be repaired?", "Repair on line", false) : null;
            case REWORK -> quality ? () -> transition(v, "Rework done - " + v.record().returnNumber(), "What was done?", "Rework complete", true) : null;
            case AWAITING_QC -> quality ? () -> release(v) : null;
            case READY_TO_REPLACE -> shipping ? () -> replace(v) : null;
            case REPLACING -> shipping ? () -> app.run(() -> app.backend().returns().markReplacementDelivered(app.session(), v.openDispatchId()),
                    d -> { app.showNotice(d.number() + " delivered to the customer."); reload(); }) : null;
            case CLOSED, SCRAPPED -> null;
        };
    }

    /** Steps, quantities and notes of the selected return. */
    private Node detail(ReturnView v) {
        var r = v.record(); boolean scrapped = v.stage() == Stage.SCRAPPED;
        String[] titles = {"Received", "Rework", "Quality check", "Replacement", "Closed"};
        String[] captions = {v.receivedAt() == null ? "" : Display.time(v.receivedAt()), scrapped ? "scrapped" : v.stage() == Stage.REWORK ? "in progress" : r.status().ordinal() >= 2 ? "done" : "—",
                v.releaseId() == null ? "—" : v.accepted() + " ok · " + v.rejected() + " rejected", v.replaced() == 0 ? "—" : v.replaced() + " sent · " + v.replacedDelivered() + " delivered",
                scrapped ? "scrapped" : v.stage() == Stage.CLOSED ? "done" : "—"};
        boolean[] done = {true, !scrapped && r.status().ordinal() >= 2, v.releaseId() != null, v.releaseId() != null && v.accepted() > 0 && v.replacedDelivered() >= v.accepted(),
                v.stage() == Stage.CLOSED};
        if (v.releaseId() != null && v.accepted() == 0) done[3] = true;
        var facts = new FlowPane(6, 6, label(v.orderNumber() + " · " + v.shipmentNumber(), "spec-chip"), label(v.productCode() + " · " + v.size() + " · " + Display.title(v.colour()), "spec-chip"));
        if (v.replaceable() > 0 && v.releaseId() != null) facts.getChildren().add(label(v.replaceable() + " approved pcs to send back", "badge-soon"));
        if (v.openDispatchNumber() != null) facts.getChildren().add(label(v.openDispatchNumber() + " on the way", "spec-chip"));
        if (v.receiver() != null) facts.getChildren().add(label("ship to " + v.receiver(), "spec-chip"));
        if (v.updatedAt() != null) facts.getChildren().add(label("last step " + (daysSince(v.updatedAt()) == 0 ? "today" : daysSince(v.updatedAt()) + " day(s) ago"), "spec-chip"));
        var box = new VBox(10, label(r.returnNumber().toUpperCase(Locale.ROOT) + " · " + v.customer().toUpperCase(Locale.ROOT), "eyebrow"), stepper(titles, captions, done, scrapped), facts);
        if (r.resolutionNotes() != null && !r.resolutionNotes().isBlank()) box.getChildren().add(hint("Notes: " + r.resolutionNotes()));
        return box;
    }

    // ------------------------------------------------------------------ steps

    private void transition(ReturnView v, String title, String question, String initial, boolean resolve) {
        new EntryForm(app.window(), title).text("notes", question, initial)
                .note(resolve ? "The pieces stay in quarantine until the quality check classifies them." : "The return moves to rework; record what was done when it is finished.")
                .show().ifPresent(values -> {
                    String notes = values.text("notes").isBlank() ? initial : values.text("notes");
                    app.run(() -> resolve ? app.backend().returns().resolve(app.session(), v.record().id(), false, notes) : app.backend().returns().startRework(app.session(), v.record().id(), notes),
                            r -> { app.showNotice(r.returnNumber() + (resolve ? ": rework done, waiting for the quality check." : " is in rework.")); reload(); });
                });
    }

    private void scrap(ReturnView v) {
        new EntryForm(app.window(), "Scrap - " + v.record().returnNumber()).text("notes", "Why can it not be repaired?", "Not repairable")
                .note(v.record().quantity() + " piece(s) are written off; no replacement is sent from this return.")
                .show().ifPresent(values -> {
                    String notes = values.text("notes").isBlank() ? "Not repairable" : values.text("notes");
                    app.run(() -> app.backend().returns().resolve(app.session(), v.record().id(), true, notes), r -> { app.showNotice(r.returnNumber() + " scrapped."); reload(); });
                });
    }

    private void release(ReturnView v) {
        app.run(() -> all((l, o) -> app.backend().warehouses().list(app.session(), l, o)), warehouses -> {
            long pieces = v.record().quantity();
            var dialog = dialog(app, "Quality check - " + v.record().returnNumber());
            var save = new ButtonType("Save check", ButtonBar.ButtonData.OK_DONE);
            dialog.getDialogPane().getButtonTypes().addAll(save, ButtonType.CANCEL);
            var accepted = cell(Long.toString(pieces), 110); accepted.setId("release-accepted");
            var rejected = cell("0", 110); rejected.setId("release-rejected");
            var warehouse = picker(warehouses, (Warehouse w) -> w.code() + " · " + w.name()); warehouse.getSelectionModel().selectFirst();
            var notes = new TextField("Checked after rework"); var total = label("", "grid-total"); var error = label("", "error");
            Runnable update = () -> {
                long a = whole(accepted), r = whole(rejected); invalid(accepted, a < 0); invalid(rejected, r < 0);
                total.setText(a < 0 || r < 0 ? "" : (a + r) + " of " + pieces + " classified");
            };
            accepted.textProperty().addListener((o, x, y) -> { long a = whole(accepted); if (a >= 0 && a <= pieces) rejected.setText(Long.toString(pieces - a)); update.run(); });
            rejected.textProperty().addListener((o, x, y) -> update.run()); update.run();
            var form = form();
            row(form, "Approved", accepted); row(form, "Rejected", rejected); row(form, "", total); row(form, "Approved stock to", warehouse); row(form, "Notes", notes);
            var content = new VBox(14, label(v.productName() + " · " + v.size() + " · " + Display.title(v.colour()) + " · " + pieces + " pcs", "section-title"), form,
                    hint("Approved pieces become returned stock that can be sent to the customer as a replacement; rejected pieces are written off."), error);
            content.setStyle("-fx-padding: 20;"); content.setPrefWidth(560);
            dialog.getDialogPane().setContent(content);
            dialog.getDialogPane().lookupButton(save).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
                long a = whole(accepted), r = whole(rejected);
                String problem = a < 0 || r < 0 ? "Enter whole pieces." : a + r != pieces ? "Classify all " + pieces + " pieces." : warehouse.getValue() == null ? "Choose the warehouse." : null;
                if (problem != null) { error.setText(problem); event.consume(); }
            });
            if (dialog.showAndWait().orElse(null) != save) return;
            long a = whole(accepted), r = whole(rejected), target = warehouse.getValue().id(); String text = notes.getText().isBlank() ? "Checked after rework" : notes.getText();
            app.run(() -> app.backend().returns().release(app.session(), v.record().id(), target, a, r, text),
                    q -> { app.showNotice(v.record().returnNumber() + ": " + a + " approved" + (r > 0 ? ", " + r + " rejected" : "") + "."); reload(); });
        });
    }

    private void replace(ReturnView v) {
        new EntryForm(app.window(), "Send replacement - " + v.record().returnNumber())
                .text("pieces", "Pieces", Long.toString(v.replaceable()))
                .text("receiver", "Receiver", v.receiver() == null ? v.customer() : v.receiver())
                .text("address", "Address", v.address() == null ? "" : v.address())
                .note(v.replaceable() + " approved piece(s) of " + v.productName() + " " + v.size() + " are available. Replacements do not count as new order shipments.")
                .show().ifPresent(values -> {
                    Integer pieces = Display.whole(values.text("pieces"));
                    if (pieces == null || pieces <= 0 || pieces > v.replaceable()) { app.showNotice("Send between 1 and " + v.replaceable() + " pieces."); return; }
                    String receiver = values.text("receiver"), address = values.text("address");
                    if (receiver.isBlank() || address.isBlank()) { app.showNotice("Enter the receiver and the address."); return; }
                    app.run(() -> app.backend().returns().dispatchReplacement(app.session(), v.releaseId(), null, pieces, receiver, address),
                            d -> { app.showNotice(d.number() + ": " + pieces + " pcs on the way to " + receiver + "."); reload(); });
                });
    }

    // ------------------------------------------------------------------ receive

    private void receive() {
        app.run(() -> app.backend().returns().returnable(app.session()), items -> {
            if (items.isEmpty()) { app.showNotice("Nothing can be returned: there is no posted shipment with pieces left."); return; }
            var dialog = dialog(app, "Receive a customer return");
            var save = new ButtonType("Receive", ButtonBar.ButtonData.OK_DONE);
            dialog.getDialogPane().getButtonTypes().addAll(save, ButtonType.CANCEL);
            var item = picker(items, (ReturnableItem i) -> i.shipmentNumber() + " · " + i.customer() + " · " + i.productName() + " " + i.size() + " " + Display.title(i.colour())
                    + "  ·  " + i.available() + " pcs can return"); item.setId("return-item");
            var pieces = cell("", 110); pieces.setId("return-pieces");
            var reason = new ComboBox<String>(); reason.getItems().setAll(REASONS); reason.setEditable(true); reason.setMaxWidth(Double.MAX_VALUE); reason.setId("return-reason");
            reason.setPromptText("Choose or type a reason");
            var rework = new CheckBox("Start rework right away"); rework.setSelected(app.can(Permission.MANAGE_QUALITY)); rework.setDisable(!app.can(Permission.MANAGE_QUALITY));
            var info = hint(""); var error = label("", "error");
            item.valueProperty().addListener((o, a, i) -> { if (i != null) { info.setText(i.orderNumber() + " · shipped " + i.shipped() + " pcs" + (i.returned() > 0 ? ", " + i.returned() + " already returned" : "") + (i.postedAt() == null ? "" : " · dispatched " + Display.time(i.postedAt()))); if (whole(pieces) <= 0) pieces.setText("1"); } });
            item.getSelectionModel().selectFirst();
            var form = form();
            row(form, "Shipment line", item); row(form, "Pieces", pieces); row(form, "Reason", reason); row(form, "", rework);
            var content = new VBox(14, form, info, error);
            content.setStyle("-fx-padding: 20;"); content.setPrefWidth(680);
            dialog.getDialogPane().setContent(content);
            dialog.getDialogPane().lookupButton(save).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
                var i = item.getValue(); long n = whole(pieces); String why = reason.getEditor().getText();
                String problem = i == null ? "Choose the shipment line." : n <= 0 ? "Enter the returned pieces." : n > i.available() ? "Only " + i.available() + " pieces of this line can come back."
                        : why == null || why.isBlank() ? "Choose or type the reason." : null;
                if (problem != null) { error.setText(problem); event.consume(); }
            });
            if (dialog.showAndWait().orElse(null) != save) return;
            long line = item.getValue().shipmentItemId(), n = whole(pieces); String why = reason.getEditor().getText().strip(); boolean start = rework.isSelected();
            app.run(() -> {
                var r = app.backend().returns().receive(app.session(), null, line, n, why);
                return start ? app.backend().returns().startRework(app.session(), r.id(), "Repair on line") : r;
            }, r -> { app.showNotice(r.returnNumber() + " received: " + n + " pcs" + (start ? ", in rework." : ".")); reload(); });
        });
    }
}
