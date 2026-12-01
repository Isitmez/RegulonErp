package com.regulon.desktop;

import com.regulon.security.domain.Permission;
import com.regulon.subcontract.domain.SubcontractCandidate;
import com.regulon.subcontract.domain.SubcontractStatus;
import com.regulon.subcontract.domain.SubcontractView;
import com.regulon.suppliers.domain.Supplier;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.time.LocalDate;
import java.util.*;
import java.util.prefs.Preferences;
import static com.regulon.desktop.DesktopQueries.all;
import static com.regulon.desktop.FloorKit.*;
import static com.regulon.desktop.RegulonDesktop.*;

/** Sewing given to outside workshops: pieces out, back and due, receipts and the agreed charge. */
final class SubcontractScreens {
    private static final Preferences PREFS = Preferences.userNodeForPackage(SubcontractScreens.class).node("subcontract");
    private final RegulonDesktop app;
    SubcontractScreens(RegulonDesktop app) { this.app = app; }

    private record Data(List<SubcontractView> jobs, List<SubcontractCandidate> candidates) { }

    void show() {
        var content = app.page("Subcontracting", "Sewing given to outside workshops: send pieces in one step, record what comes back and post the agreed charge.");
        var give = button("+ Give to workshop", "primary", this::give); give.setId("subcontract-new");
        visible(app.can(Permission.MANAGE_PRODUCTION), give);
        app.headerActions(content, give);
        app.run(() -> new Data(app.backend().subcontract().views(app.session()), app.backend().subcontract().candidates(app.session())), data -> render(content, data));
    }

    private void reload() { app.navigate("Subcontracting"); }

    static String status(SubcontractView v) {
        return switch (v.job().status()) {
            case DRAFT -> "Being arranged";
            case SENT -> v.job().acceptedQuantity() + v.job().rejectedQuantity() > 0 ? "Partly back" : "At workshop";
            case RECEIVED -> v.costPosted() ? "Closed" : "Back · cost open";
        };
    }

    private static String statusStyle(SubcontractView v) {
        return switch (v.job().status()) { case DRAFT -> "state-draft"; case SENT -> "state-active"; case RECEIVED -> v.costPosted() ? "state-done" : "badge-soon"; };
    }

    private static boolean late(SubcontractView v) { return v.job().status() != SubcontractStatus.RECEIVED && v.job().dueDate().isBefore(LocalDate.now()); }

    private void render(VBox content, Data data) {
        var jobs = data.jobs();
        var open = jobs.stream().filter(j -> j.job().status() != SubcontractStatus.RECEIVED).toList();
        long out = jobs.stream().filter(j -> j.job().status() == SubcontractStatus.SENT).mapToLong(j -> j.job().remainingQuantity()).sum();
        long late = jobs.stream().filter(SubcontractScreens::late).count();
        long back = jobs.stream().mapToLong(j -> j.job().acceptedQuantity()).sum(), rejected = jobs.stream().mapToLong(j -> j.job().rejectedQuantity()).sum();
        long uncosted = jobs.stream().filter(j -> j.job().status() == SubcontractStatus.RECEIVED && !j.costPosted()).mapToLong(j -> j.job().agreedCostMinor()).sum();
        long free = data.candidates().stream().mapToLong(SubcontractCandidate::available).sum();
        content.getChildren().add(kpis(
                kpi("Pieces at workshops", Display.number(out), open.size() + " open job(s)" + (late > 0 ? " · " + late + " late" : "")),
                kpi("Back from workshops", Display.number(back), back + rejected == 0 ? "nothing returned yet" : Math.round(100.0 * back / (back + rejected)) + "% accepted"),
                kpi("Charge to post", Display.lira(uncosted), "agreed cost of completed jobs"),
                kpi("Free to give out", Display.number(free) + " pcs", data.candidates().size() + " sewing batch(es) in progress")));
        content.getChildren().add(jobsPanel(jobs));
    }

    private Node jobsPanel(List<SubcontractView> all) {
        var holder = new HBox(4); var group = views(holder, PREFS, List.of("Open", "Completed", "All"));
        var table = new TableView<SubcontractView>(); table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN); table.setFixedCellSize(62);
        table.getColumns().add(fixed(col("Job", v -> v.job().jobNumber()), 100));
        table.getColumns().add(wide(col("Workshop", SubcontractView::supplier), 180));
        table.getColumns().add(wide(col("Order", SubcontractView::orderNumber), 150));
        table.getColumns().add(meter("Back", v -> (double) (v.job().acceptedQuantity() + v.job().rejectedQuantity()) / v.job().quantity(),
                v -> (v.job().acceptedQuantity() + v.job().rejectedQuantity()) + " / " + v.job().quantity() + (v.job().rejectedQuantity() > 0 ? " · " + v.job().rejectedQuantity() + " rej." : "")));
        table.getColumns().add(styled("Due", v -> date(v.job().dueDate()) + (late(v) ? "  · late" : ""), v -> late(v) ? "plan-late" : null));
                table.getColumns().add(fixed(chip("Status", SubcontractScreens::status, SubcontractScreens::statusStyle), 140));
        app.addProductColumn(table, SubcontractView::productId, SubcontractView::productCode, SubcontractView::productName,
                v -> v.productCode() + " · " + v.size() + " · " + Display.title(v.colour()));
        table.getColumns().getFirst().setMinWidth(200); table.getColumns().getFirst().setPrefWidth(210);
        table.setPlaceholder(label("No workshop jobs in this view. Use + Give to workshop to send pending sewing to a subcontractor.", "form-hint"));
        var detail = new VBox(10);
        Runnable filter = () -> {
            var view = (String) group.getSelectedToggle().getUserData();
            table.getItems().setAll(all.stream().filter(v -> switch (view) {
                case "Open" -> v.job().status() != SubcontractStatus.RECEIVED || !v.costPosted();
                case "Completed" -> v.job().status() == SubcontractStatus.RECEIVED;
                default -> true;
            }).toList());
            table.setPrefHeight(52 + 62 * Math.max(3, Math.min(8, table.getItems().size())));
            if (!table.getItems().isEmpty()) table.getSelectionModel().selectFirst(); else detail.getChildren().clear();
        };
        group.selectedToggleProperty().addListener((o, a, b) -> { if (b != null) filter.run(); });
        var send = action("Send to workshop", (SubcontractView v) -> v.job().status() == SubcontractStatus.DRAFT, v ->
                app.run(() -> app.backend().subcontract().send(app.session(), v.job().id()), j -> { app.showNotice(j.jobNumber() + " sent: " + j.quantity() + " pcs to " + v.supplier() + "."); reload(); }), table);
        send.setId("subcontract-send");
        var receive = action("Record receipt", (SubcontractView v) -> v.job().status() == SubcontractStatus.SENT, this::receipt, table); receive.setId("subcontract-receive"); primary(receive);
        var cost = action("Post charge", (SubcontractView v) -> v.job().status() == SubcontractStatus.RECEIVED && !v.costPosted(), v -> {
            if (confirm(app, "Post " + Display.lira(v.job().agreedCostMinor()) + " for " + v.job().jobNumber() + "?",
                    "The agreed workshop charge is added once to the actual cost of " + v.productionNumber() + "."))
                app.run(() -> app.backend().subcontract().postCost(app.session(), v.job().id()), c -> { app.showNotice("Workshop charge posted to " + v.productionNumber() + "."); reload(); });
        }, table); cost.setId("subcontract-cost");
        visible(app.can(Permission.MANAGE_PRODUCTION), send, receive);
        visible(app.can(Permission.MANAGE_COSTING), cost);
        table.getSelectionModel().selectedItemProperty().addListener((o, a, v) -> { detail.getChildren().clear(); if (v != null) detail.getChildren().add(detail(v)); });
        table.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && !receive.isDisabled()) receive.fire(); });
        filter.run();
        var box = new VBox(14, heading("Workshop jobs · " + all.size(), holder), new FlowPane(8, 8, receive, send, cost), table, detail);
        box.getStyleClass().add("panel");
        return box;
    }

    /** Job steps and facts under the table. */
    private Node detail(SubcontractView v) {
        var j = v.job(); long back = j.acceptedQuantity() + j.rejectedQuantity();
        String[] titles = {"Arranged", "Sent", "Back", "Charge posted"};
        String[] captions = {date(j.dueDate()) + " due", j.sentAt() == null ? "not yet" : Display.time(j.sentAt()), back + " / " + j.quantity() + " pcs",
                v.costPosted() ? Display.lira(j.agreedCostMinor()) : "open"};
        boolean[] done = {true, j.status() != SubcontractStatus.DRAFT, j.status() == SubcontractStatus.RECEIVED, v.costPosted()};
        var facts = new FlowPane(6, 6, label(v.customer() + " · " + v.productionNumber(), "spec-chip"), label(Display.lira(j.agreedCostMinor()) + " agreed", "spec-chip"), label(v.sewingNumber() == null ? "no sewing batch linked" : "sewing " + v.sewingNumber(), "spec-chip"),
                label(Display.lira(j.quantity() == 0 ? 0 : j.agreedCostMinor() / j.quantity()) + " / pc", "spec-chip"));
        if (v.receipts() > 0) facts.getChildren().add(label(v.receipts() + " receipt(s)", "spec-chip"));
        if (j.rejectedQuantity() > 0) facts.getChildren().add(label(j.rejectedQuantity() + " rejected by our check", "badge-risk"));
        if (late(v)) facts.getChildren().add(label(java.time.temporal.ChronoUnit.DAYS.between(j.dueDate(), LocalDate.now()) + " day(s) late", "badge-late"));
        return new VBox(10, label(j.jobNumber().toUpperCase(Locale.ROOT) + " · " + v.supplier().toUpperCase(Locale.ROOT), "eyebrow"), stepper(titles, captions, done, false), facts);
    }

    // ------------------------------------------------------------------ receipt

    private void receipt(SubcontractView v) {
        var j = v.job();
        var dialog = dialog(app, "Workshop receipt - " + j.jobNumber());
        var save = new ButtonType("Record receipt", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(save, ButtonType.CANCEL);
        var accepted = cell(Long.toString(j.remainingQuantity()), 110); accepted.setId("receipt-accepted");
        var rejected = cell("0", 110); rejected.setId("receipt-rejected");
        var total = label("", "grid-total"); var error = label("", "error");
        Runnable update = () -> {
            long a = whole(accepted), r = whole(rejected);
            invalid(accepted, a < 0); invalid(rejected, r < 0);
            total.setText(a < 0 || r < 0 ? "" : (a + r) + " of " + j.remainingQuantity() + " outstanding" + (a + r == j.remainingQuantity() ? " · job complete" : ""));
        };
        accepted.textProperty().addListener((o, a, b) -> update.run()); rejected.textProperty().addListener((o, a, b) -> update.run()); update.run();
        var form = form();
        row(form, "Accepted", accepted); row(form, "Rejected", rejected); row(form, "", total);
        var content = new VBox(14, label(v.supplier() + " · " + v.productName() + " " + v.size() + " · " + Display.title(v.colour()), "section-title"), form,
                hint("Accepted pieces count as sewn on " + (v.sewingNumber() == null ? "the linked sewing batch" : v.sewingNumber()) + "; rejected pieces as sewing rejects. "
                        + "Quality approval stays a separate step in Quality Control."), error);
        content.setStyle("-fx-padding: 20;"); content.setPrefWidth(520);
        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().lookupButton(save).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            long a = whole(accepted), r = whole(rejected);
            String problem = a < 0 || r < 0 ? "Enter whole pieces." : a + r == 0 ? "Enter the pieces that came back." : a + r > j.remainingQuantity() ? "Only " + j.remainingQuantity() + " pieces are outstanding." : null;
            if (problem != null) { error.setText(problem); event.consume(); }
        });
        if (dialog.showAndWait().orElse(null) != save) return;
        long a = whole(accepted), r = whole(rejected);
        app.run(() -> app.backend().subcontract().receive(app.session(), UUID.randomUUID().toString(), j.id(), a, r),
                job -> { app.showNotice(job.jobNumber() + ": " + a + " accepted" + (r > 0 ? ", " + r + " rejected" : "") + (job.status() == SubcontractStatus.RECEIVED ? " · job complete." : ".")); reload(); });
    }

    // ------------------------------------------------------------------ give to workshop

    private record GiveData(List<SubcontractCandidate> candidates, List<Supplier> suppliers) { }

    private void give() {
        app.run(() -> new GiveData(app.backend().subcontract().candidates(app.session()), all((l, o) -> app.backend().suppliers().list(app.session(), l, o))), data -> {
            if (data.candidates().isEmpty()) { app.showNotice("No sewing batch has pieces to give out. Receive cut pieces on a line under Sewing first."); return; }
            if (data.suppliers().isEmpty()) { app.showNotice("Add the workshop as a supplier first (Master Data)."); return; }
            giveDialog(data);
        });
    }

    private void giveDialog(GiveData data) {
        var dialog = dialog(app, "Give sewing to a workshop");
        var send = new ButtonType("Send now", ButtonBar.ButtonData.OK_DONE);
        var arrange = new ButtonType("Save, send later", ButtonBar.ButtonData.OTHER);
        dialog.getDialogPane().getButtonTypes().addAll(send, arrange, ButtonType.CANCEL);
        var batch = picker(data.candidates(), c -> c.sewingNumber() + " · " + c.orderNumber() + " · " + c.productName() + " " + c.size() + " " + Display.title(c.colour()) + "  ·  " + c.available() + " pcs free");
        batch.setId("subcontract-batch");
        var suppliers = new ArrayList<>(data.suppliers()); suppliers.sort(Comparator.comparing(Supplier::name));
        var workshop = picker(suppliers, s -> s.name() + " (" + s.code() + ")"); workshop.setId("subcontract-workshop");
        var pieces = cell("", 110); pieces.setId("subcontract-pieces");
        var price = new TextField(); price.setPromptText("e.g. 14.50"); price.setPrefWidth(110); price.setId("subcontract-price");
        var due = new DatePicker(LocalDate.now().plusDays(5)); due.setId("subcontract-due");
        var total = label("", "grid-total"); var info = hint(""); var error = label("", "error"); error.setWrapText(true);
        Runnable update = () -> {
            long n = whole(pieces); Long unit; try { unit = Display.minor(price.getText()); } catch (RuntimeException invalid) { unit = null; }
            invalid(pieces, n < 0 || (batch.getValue() != null && n > batch.getValue().available()));
            total.setText(n > 0 && unit != null ? "Agreed charge " + Display.lira(n * unit) : "");
        };
        batch.valueProperty().addListener((o, a, c) -> {
            if (c == null) return;
            pieces.setText(Long.toString(c.available()));
            info.setText(c.customer() + " · production " + c.productionNumber() + " planned " + date(c.plannedStart()) + " – " + date(c.plannedEnd())
                    + ". " + c.pending() + " pieces still to sew, " + c.available() + " free for a workshop.");
            if (due.getValue() != null && due.getValue().isBefore(c.plannedStart())) due.setValue(c.plannedStart());
        });
        pieces.textProperty().addListener((o, a, b) -> update.run()); price.textProperty().addListener((o, a, b) -> update.run());
        batch.getSelectionModel().selectFirst();
        if (suppliers.size() == 1) workshop.getSelectionModel().selectFirst();
        var form = form();
        row(form, "Sewing batch", batch); row(form, "Workshop", workshop); row(form, "Pieces", pieces);
        row(form, "Price per piece (₺)", price); row(form, "Due back", due); row(form, "", total);
        var content = new VBox(14, form, info, hint("The pieces are reserved on the sewing batch so the floor does not sew them too. Send now marks them as handed over; "
                + "record what comes back with Record receipt."), error);
        content.setStyle("-fx-padding: 20;"); content.setPrefWidth(660);
        dialog.getDialogPane().setContent(content);
        long[] unitPrice = {0};
        for (var type : List.of(send, arrange)) dialog.getDialogPane().lookupButton(type).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            long n = whole(pieces); Long unit; try { unit = Display.minor(price.getText()); } catch (RuntimeException invalid) { unit = null; }
            var c = batch.getValue();
            String problem = c == null ? "Choose the sewing batch." : workshop.getValue() == null ? "Choose the workshop."
                    : n <= 0 ? "Enter the pieces to give out." : n > c.available() ? "Only " + c.available() + " pieces are free on this batch."
                    : unit == null ? "Enter the agreed price per piece." : due.getValue() == null ? "Choose the date the pieces are due back."
                    : due.getValue().isBefore(c.plannedStart()) ? "The due date cannot be before the production starts (" + date(c.plannedStart()) + ")." : null;
            if (problem != null) { error.setText(problem); event.consume(); return; }
            unitPrice[0] = unit;
        });
        var answer = dialog.showAndWait().orElse(ButtonType.CANCEL);
        if (answer != send && answer != arrange) return;
        long record = batch.getValue().sewingRecordId(), supplier = workshop.getValue().id(), n = whole(pieces); var date = due.getValue(); boolean now = answer == send;
        String name = workshop.getValue().name();
        app.run(() -> app.backend().subcontract().start(app.session(), null, record, supplier, n, date, Math.multiplyExact(n, unitPrice[0]), now),
                j -> { app.showNotice(j.jobNumber() + (now ? ": " + n + " pcs sent to " + name + "." : " saved; send it when the pieces leave.")); reload(); });
    }
}
