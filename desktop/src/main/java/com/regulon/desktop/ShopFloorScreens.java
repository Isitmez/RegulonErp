package com.regulon.desktop;

import com.regulon.security.domain.Permission;
import com.regulon.sewing.domain.*;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.*;
import javafx.stage.FileChooser;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import static com.regulon.desktop.FloorKit.*;
import static com.regulon.desktop.RegulonDesktop.*;

/**
 * Shop floor: the scanning station (badge → bundle → operation), bundles of cut batches with their QR labels,
 * operators and piece-rate pay. A bundle's last operation posts its pieces to sewing; every scan is paid by its
 * standard minutes at the rate of the day it was scanned.
 */
final class ShopFloorScreens {
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm");
    private static String lastTab = "Scan";
    private final RegulonDesktop app;

    /** Everything the four tabs show, read in one background call. */
    private record Data(List<Operator> operators, List<SewingLine> lines, List<BundleBatch> batches, PieceRate rate, List<BundleScan> today, Payroll month) { }

    ShopFloorScreens(RegulonDesktop app) { this.app = app; }

    void show() {
        var content = app.page("Shop Floor", "Bundles of cut pieces carry a QR label and operators scan every operation they do. "
                + "The last operation of a bundle posts its pieces to sewing; each scan is paid by its standard minutes.");
        app.run(() -> {
            var b = app.backend().bundles(); var s = app.session(); var today = LocalDate.now();
            return new Data(b.operators(s), app.backend().sewing().lines(s), b.batches(s), b.pieceRate(s), b.scans(s, today), b.payroll(s, today.withDayOfMonth(1), today));
        }, data -> render(content, data));
    }

    private void reload() { app.navigate("Shop Floor"); }

    private void render(VBox content, Data data) {
        long pieces = data.today().stream().mapToLong(BundleScan::quantity).sum();
        long earned = data.today().stream().mapToLong(BundleScan::earnedMilli).sum(), pay = data.today().stream().mapToLong(BundleScan::payMinor).sum();
        long open = data.batches().stream().filter(b -> b.bundles() > b.completedBundles()).count();
        content.getChildren().add(kpis(kpi("Scans today", Display.number(data.today().size()), Display.number(pieces) + " pieces worked"),
                kpi("Earned today", minutes(earned) + " min", Display.lira(pay) + " piece-rate pay"),
                kpi("Bundled batches in work", Display.number(open), data.operators().stream().filter(Operator::active).count() + " active operator(s)")));
        var tabs = new TabPane(tab("Scan", scanTab(data)), tab("Bundles", bundlesTab(data)), tab("Operators", operatorsTab(data)), tab("Piece-rate pay", payTab(data)),
                tab("Line balance", balanceTab(data)));
        tabs.getTabs().stream().filter(t -> t.getText().equals(lastTab)).findFirst().ifPresent(t -> tabs.getSelectionModel().select(t));
        tabs.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> { if (b != null) lastTab = b.getText(); });
        tabs.setId("shop-tabs");
        content.getChildren().add(tabs);
    }

    // ------------------------------------------------------------------ scan

    /** Keyboard-wedge station: badge → Enter → bundle → Enter → Enter (or a click) records the first remaining operation. */
    private Node scanTab(Data data) {
        boolean manage = app.can(Permission.MANAGE_PRODUCTION);
        var badge = new TextField(); badge.setPromptText("Scan or type the badge"); badge.setId("scan-badge"); badge.getStyleClass().add("scan-field");
        var bundle = new TextField(); bundle.setPromptText("Scan or type the bundle code"); bundle.setId("scan-bundle"); bundle.getStyleClass().add("scan-field");
        var rejected = cell("0", 90); rejected.setId("scan-rejected");
        var reason = new TextField(); reason.setPromptText("Reason when pieces are rejected"); reason.setPrefWidth(280);
        var status = label("", "scan-status"); status.setWrapText(true);
        var who = new VBox(6, label("No operator yet", "muted")); who.getStyleClass().add("scan-tally");
        var card = new VBox(12, hint("Scan a bundle label to see its operations.")); card.getStyleClass().add("bundle-card");
        var operator = new Operator[]{null};
        var current = new BundleCard[]{null};

        var today = table(data.today(), col("Time", (BundleScan s) -> clock(s.scannedAt())), col("Operator", s -> s.operatorCode() + " · " + s.operatorName()),
                col("Bundle", BundleScan::bundleCode), col("Operation", s -> s.position() + ". " + s.operationName()),
                col("Pieces", s -> Display.number(s.quantity()) + (s.rejected() > 0 ? " (" + s.rejected() + " rejected)" : "")),
                col("Std min", s -> minutes(s.earnedMilli())), col("Pay", s -> Display.lira(s.payMinor())));
        today.setPlaceholder(label("No scans today.", "form-hint"));
        today.setPrefHeight(52 + 47 * Math.max(3, Math.min(8, data.today().size())));

        Runnable[] showCard = new Runnable[1];
        java.util.function.Consumer<Integer> recordOp = position -> {
            var who0 = operator[0]; var bundle0 = current[0];
            if (who0 == null) { status(status, false, "Scan the operator badge first."); badge.requestFocus(); return; }
            if (bundle0 == null) return;
            long bad = whole(rejected);
            if (bad < 0) { status(status, false, "Rejected pieces must be a whole number."); rejected.requestFocus(); return; }
            String why = reason.getText();
            app.run(() -> app.backend().bundles().scan(app.session(), UUID.randomUUID().toString(), who0.code(), bundle0.bundle().bundleCode(), position, bad, why),
                    result -> {
                        current[0] = result.card(); showCard[0].run(); tally(who, result.tally());
                        var scan = result.scan();
                        status(status, true, scan.position() + ". " + scan.operationName() + " recorded for " + scan.operatorCode() + " · " + Display.lira(scan.payMinor())
                                + (result.card().completed() ? ".  Bundle finished: " + result.card().bundle().good() + " pieces posted to sewing." : "."));
                        today.getItems().add(0, scan);
                        rejected.setText("0"); reason.clear();
                        bundle.requestFocus(); bundle.selectAll();
                    }, failure -> status(status, false, unknown(failure, "The badge or bundle")));
        };
        showCard[0] = () -> {
            var c = current[0]; card.getChildren().clear();
            if (c == null) { card.getChildren().add(hint("Scan a bundle label to see its operations.")); return; }
            var b = c.bundle();
            var title = new HBox(12, label(b.bundleCode(), "bundle-code"), label("Bundle " + b.sequence() + " / " + b.bundles() + " · " + Display.number(b.quantity()) + " pcs", "section-title"));
            title.setAlignment(Pos.BASELINE_LEFT);
            if (b.completed()) title.getChildren().add(label("finished", "state-done"));
            var facts = label(b.productCode() + " · " + b.productName() + "   ·   size " + b.size() + "   ·   " + Display.title(b.colour())
                    + "   ·   shade " + (b.shade() == null ? "—" : b.shade()) + "   ·   " + b.orderNumber() + " / " + b.cuttingNumber(), "muted");
            facts.setWrapText(true);
            long done = c.steps().stream().filter(BundleCard.Step::done).count();
            var progress = label(done + " of " + c.steps().size() + " operations done" + (b.rejected() > 0 ? " · " + b.rejected() + " piece(s) rejected" : ""), "form-hint");
            var ops = new FlowPane(10, 10);
            Button first = null;
            for (var step : c.steps()) {
                if (step.done()) {
                    var chip = label("✓ " + step.position() + ". " + step.name() + " · " + step.scan().operatorCode(), "scan-op-done");
                    ops.getChildren().add(chip);
                    continue;
                }
                var op = button(step.position() + ". " + step.name() + "\n" + Display.label(step.machine()) + " · " + minutes(step.samMilli()) + " min", "scan-op",
                        () -> recordOp.accept(step.position()));
                op.setOnKeyPressed(e -> { if (e.getCode() == KeyCode.ENTER) { op.fire(); e.consume(); } });
                op.setDisable(!manage || b.completed());
                if (first == null) { first = op; op.getStyleClass().add("scan-op-next"); }
                ops.getChildren().add(op);
            }
            card.getChildren().addAll(title, facts, progress, ops);
        };

        badge.setOnAction(e -> {
            if (badge.getText().isBlank()) return;
            app.run(() -> app.backend().bundles().operatorDay(app.session(), badge.getText(), LocalDate.now()), day -> {
                if (!day.operator().active()) { status(status, false, day.operator().code() + " is not active."); badge.selectAll(); return; }
                operator[0] = day.operator(); tally(who, day); status(status, true, "Hello " + day.operator().name() + ". Scan a bundle.");
                bundle.requestFocus(); bundle.selectAll();
            }, failure -> { operator[0] = null; status(status, false, unknown(failure, "Badge " + badge.getText().strip())); badge.selectAll(); });
        });
        bundle.setOnAction(e -> {
            if (bundle.getText().isBlank()) return;
            var c = current[0];
            if (c != null && c.bundle().bundleCode().equalsIgnoreCase(bundle.getText().strip()) && !c.completed() && !c.remaining().isEmpty()) {
                recordOp.accept(c.remaining().getFirst().position()); return; // second Enter on the same bundle records the next operation
            }
            app.run(() -> app.backend().bundles().card(app.session(), bundle.getText()), loaded -> {
                current[0] = loaded; showCard[0].run(); bundle.selectAll();
                status(status, true, loaded.completed() ? loaded.bundle().bundleCode() + " is finished." : loaded.remaining().size() + " operation(s) to do on " + loaded.bundle().bundleCode() + ".");
            }, failure -> { current[0] = null; showCard[0].run(); status(status, false, unknown(failure, "Bundle " + bundle.getText().strip())); bundle.selectAll(); });
        });

        var fields = new HBox(14, field("Operator badge", badge), field("Bundle", bundle), field("Rejected pieces", rejected), field("Reject reason", reason));
        fields.setAlignment(Pos.BOTTOM_LEFT);
        HBox.setHgrow(card, Priority.ALWAYS); who.setMinWidth(260); who.setPrefWidth(280);
        var middle = new HBox(16, card, who);
        var undo = action("Undo scan", (BundleScan s) -> s.workDate().equals(LocalDate.now()), s -> {
            if (!confirm(app, "Undo scan", "Remove " + s.position() + ". " + s.operationName() + " on " + s.bundleCode() + " by " + s.operatorCode() + "?")) return;
            app.run(() -> app.backend().bundles().undo(app.session(), s.id()), c -> { app.showNotice("Scan removed from " + s.bundleCode() + "."); reload(); });
        }, today);
        visible(manage, undo);
        var station = new VBox(16, fields, status, middle,
                hint(manage ? "Works with a USB scanner (it types the code and Enter) or by typing. Enter again on the same bundle records its highlighted operation."
                        : "You can look up bundles; recording scans needs production rights."),
                heading("Today's scans · " + data.today().size(), FloorKit.actions(undo)), today);
        station.getStyleClass().add("scan-station");
        Platform.runLater(badge::requestFocus);
        return station;
    }

    private static void status(Label status, boolean ok, String text) {
        status.setText(text);
        status.getStyleClass().removeAll("scan-ok", "scan-error"); status.getStyleClass().add(ok ? "scan-ok" : "scan-error");
    }

    /** A station message: "… is not known" for a wrong code, the rule's own words for refused input, else the usual error text. */
    private static String unknown(Exception failure, String what) {
        if (failure instanceof com.regulon.common.domain.RegulonException known) {
            if (known.code() == com.regulon.common.domain.ErrorCode.NOT_FOUND) return what + " is not known.";
            if (known.code() == com.regulon.common.domain.ErrorCode.INVALID_INPUT && known.getMessage() != null) return known.getMessage();
        }
        return Display.error(failure);
    }

    private static void tally(VBox box, OperatorDay day) {
        box.getChildren().setAll(label(day.operator().code(), "muted"), label(day.operator().name(), "section-title"),
                label(Display.number(day.pieces()) + " pcs", "tally-figure"), label(minutes(day.earnedMilli()) + " standard minutes", "form-hint"),
                label(Display.lira(day.payMinor()) + " today", "grid-total"), label(day.scans().size() + " scan(s)" + (day.rejected() > 0 ? " · " + day.rejected() + " rejected" : ""), "form-hint"));
    }

    // ------------------------------------------------------------------ bundles

    private Node bundlesTab(Data data) {
        boolean manage = app.can(Permission.MANAGE_PRODUCTION);
        var batches = table(data.batches(), col("Cut batch", BundleBatch::cuttingNumber), col("Work order", BundleBatch::productionNumber),
                wide(col("Order", BundleBatch::orderNumber), 150), col("Style · size · colour", b -> b.productCode() + " · " + b.size() + " · " + Display.title(b.colour())),
                col("Pieces", b -> Display.number(b.quantity())),
                chip("Bundles", b -> b.bundles() == 0 ? "not bundled" : b.completedBundles() + " / " + b.bundles() + " finished",
                        b -> b.bundles() == 0 ? "state-draft" : b.completedBundles() == b.bundles() ? "state-done" : "state-active"),
                col("In sewing", b -> b.received() == 0 ? "not received" : Display.number(b.received()) + " pcs"),
                col("Routing", b -> b.routing() ? "yes" : "missing"));
        batches.setPlaceholder(label("No completed cutting batches of active work orders.", "form-hint"));
        batches.setPrefHeight(52 + 47 * Math.max(3, Math.min(8, data.batches().size())));
        var bundles = table(List.<CuttingBundle>of(), col("Bundle", CuttingBundle::bundleCode), col("No.", b -> b.sequence() + " / " + b.bundles()),
                col("Pieces", b -> Display.number(b.quantity())), col("Shade", b -> b.shade() == null ? "—" : b.shade()),
                meter("Operations", b -> b.operations() == 0 ? 0 : Math.min(1, b.done() / (double) b.operations()), b -> b.done() + " / " + b.operations()),
                col("Rejected", b -> Display.number(b.rejected())),
                chip("State", b -> b.completed() ? "finished" : b.done() == 0 ? "not started" : "in work", b -> b.completed() ? "state-done" : b.done() == 0 ? "state-draft" : "state-active"));
        bundles.setPlaceholder(label("Select a bundled batch to see its bundles.", "form-hint"));
        bundles.setPrefHeight(52 + 47 * 6);
        batches.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
            if (b == null || b.bundles() == 0) { bundles.getItems().clear(); return; }
            app.run(() -> app.backend().bundles().bundles(app.session(), b.cuttingId()), list -> bundles.getItems().setAll(list));
        });
        var create = action("Create bundles", (BundleBatch b) -> b.bundles() == 0, this::createBundles, batches); create.setId("shop-create-bundles");
        var print = action("Print labels", (BundleBatch b) -> b.bundles() > 0, this::printLabels, batches); print.setId("shop-print-labels");
        visible(manage, create);
        var bundlePanel = new VBox(14, label("Bundles of the selected batch", "section-title"), bundles); bundlePanel.getStyleClass().add("panel");
        var batchPanel = new VBox(14, heading("Cut batches · " + data.batches().size(), FloorKit.actions(create, print)),
                hint("A batch is bundled once, after cutting and before its first sewing output. Its output then comes only from bundle scans."), batches);
        batchPanel.getStyleClass().add("panel");
        return new VBox(16, batchPanel, bundlePanel);
    }

    private void createBundles(BundleBatch batch) {
        new EntryForm(app.window(), "Bundle " + batch.cuttingNumber()).text("size", "Pieces per bundle (2–100)", "20")
                .note(Display.number(batch.quantity()) + " pieces of " + batch.productCode() + " · " + batch.size() + "; the last bundle may be smaller.")
                .show().ifPresent(v -> {
                    int size;
                    try { size = (int) Math.min(Integer.MAX_VALUE, v.whole("size")); } catch (IllegalArgumentException invalid) { app.showNotice(invalid.getMessage()); return; }
                    app.run(() -> app.backend().bundles().createBundles(app.session(), batch.cuttingId(), size), made -> {
                        app.showNotice(made.size() + " bundle(s) created for " + batch.cuttingNumber() + ". Print their labels next.");
                        lastTab = "Bundles"; reload();
                    });
                });
    }

    private void printLabels(BundleBatch batch) {
        app.run(() -> app.backend().bundles().bundles(app.session(), batch.cuttingId()), list -> {
            var chooser = new FileChooser(); chooser.setTitle("Save bundle labels");
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PDF document", "*.pdf"));
            chooser.setInitialFileName("bundle-labels-" + batch.cuttingNumber().toLowerCase(Locale.ROOT) + ".pdf");
            var file = chooser.showSaveDialog(app.window());
            if (file == null) return;
            app.run(() -> { BundleLabelsPdf.write(file.toPath(), list); return true; }, ok -> app.showNotice(list.size() + " label(s) saved: " + file.getName()));
        });
    }

    // ------------------------------------------------------------------ operators

    private record LineChoice(SewingLine line) { }

    private Node operatorsTab(Data data) {
        var codes = new HashMap<Long, String>();
        data.lines().forEach(l -> codes.put(l.id(), l.code()));
        var table = table(data.operators(), col("Badge", Operator::code), wide(col("Name", Operator::name), 220),
                col("Line", o -> o.lineId() == null ? "—" : codes.getOrDefault(o.lineId(), "—")),
                chip("State", o -> o.active() ? "active" : "inactive", o -> o.active() ? "state-active" : "state-draft"));
        table.setPlaceholder(label("No operators yet. Add the people who sew, with the code on their badge.", "form-hint"));
        table.setPrefHeight(52 + 47 * Math.max(3, Math.min(10, data.operators().size())));
        var add = button("Add operator", "secondary", () -> editOperator(null, data.lines())); add.setId("shop-add-operator");
        var edit = action("Edit", (Operator o) -> true, o -> editOperator(o, data.lines()), table);
        visible(app.can(Permission.MANAGE_PRODUCTION), add, edit);
        table.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && edit.isVisible() && !edit.isDisabled()) edit.fire(); });
        var box = new VBox(14, heading("Operators · " + data.operators().size(), FloorKit.actions(add, edit)),
                hint("The badge code is what the scanner reads; an inactive operator cannot scan. Line balancing uses the operators of each line."), table);
        box.getStyleClass().add("panel");
        return box;
    }

    private void editOperator(Operator operator, List<SewingLine> lines) {
        var choices = new ArrayList<LineChoice>(List.of(new LineChoice(null)));
        lines.stream().filter(l -> l.active() || operator != null && Objects.equals(operator.lineId(), l.id())).forEach(l -> choices.add(new LineChoice(l)));
        var form = new EntryForm(app.window(), operator == null ? "Add operator" : "Edit " + operator.code())
                .text("code", "Badge code", operator == null ? "" : operator.code()).text("name", "Name", operator == null ? "" : operator.name())
                .pick("line", "Line", choices, c -> c.line() == null ? "No line" : c.line().code() + " · " + c.line().name())
                .check("active", "Active (may scan)", operator == null || operator.active());
        form.show().ifPresent(v -> {
            Operator input;
            try {
                var line = v.fields().get("line") instanceof LineChoice c ? c.line() : (operator == null || operator.lineId() == null ? null
                        : lines.stream().filter(l -> l.id() == operator.lineId()).findFirst().orElse(null));
                input = new Operator(operator == null ? 0 : operator.id(), v.text("code"), v.text("name"), line == null ? null : line.id(), v.checked("active"));
            } catch (RuntimeException invalid) { app.showNotice(invalid.getMessage()); return; }
            app.run(() -> app.backend().bundles().saveOperators(app.session(), List.of(input)), saved -> {
                app.showNotice(input.code() + " saved."); lastTab = "Operators"; reload();
            });
        });
    }

    // ------------------------------------------------------------------ line balance

    /** Stations for a style on a line from its operators, routing and scan history; recomputed whenever a picker changes. */
    private Node balanceTab(Data data) {
        var line = new ComboBox<SewingLine>(); line.getItems().setAll(data.lines().stream().filter(SewingLine::active).toList());
        line.setConverter(converter(l -> l.code() + " · " + l.name()));
        var style = new ComboBox<LineBalance.Style>(); style.setConverter(converter(s -> s.code() + " · " + s.name()));
        style.setPrefWidth(260);
        var result = new VBox(12);
        boolean[] filling = {false};
        Runnable load = () -> {
            if (line.getValue() == null || filling[0]) return;
            var chosen = style.getValue() == null ? null : style.getValue().productId();
            long lineId = line.getValue().id();
            app.run(() -> app.backend().balance().balance(app.session(), lineId, chosen), plan -> {
                filling[0] = true;
                style.getItems().setAll(plan.styles());
                style.getItems().stream().filter(s -> s.productId() == plan.style().productId()).findFirst().ifPresent(style::setValue);
                filling[0] = false;
                result.getChildren().setAll(balanceResult(plan));
            }, failure -> result.getChildren().setAll(hint(failure.getMessage())));
        };
        line.valueProperty().addListener((o, a, b) -> { style.setValue(null); load.run(); });
        style.valueProperty().addListener((o, a, b) -> load.run());
        if (!line.getItems().isEmpty()) line.setValue(line.getItems().getFirst());
        else result.getChildren().add(hint("No active sewing line."));
        var pickers = new HBox(10, label("Line", "field-label"), line, label("Style", "field-label"), style); pickers.setAlignment(Pos.CENTER_LEFT);
        var box = new VBox(14, heading("Line balance", pickers),
                hint("Operations are grouped into one station per operator so that the slowest station is as fast as possible; "
                        + "operators go where they have the most experience on the machine type (last 30 days of scans)."), result);
        box.getStyleClass().add("panel");
        return box;
    }

    private Node balanceResult(LineBalance plan) {
        var r = plan.result();
        var facts = new FlowPane(8, 8, label("Bottleneck " + minutes(r.bottleneckMilli()) + " min / piece", "spec-chip"),
                label("≈ " + Display.number(r.piecesPerHour()) + " pcs / hour", "spec-chip"), label("≈ " + Display.number(plan.piecesPerDay()) + " pcs / day", "spec-chip"),
                label("Balance " + Display.margin(r.balanceBp()), "spec-chip"), label("at " + Display.margin(plan.efficiencyBp()) + " line efficiency", "spec-chip"));
        var table = table(r.stations(), col("#", s -> Integer.toString(s.number())),
                wide(col("Operations", s -> String.join(" · ", s.operations().stream().map(LineBalancer.Operation::name).toList())), 300),
                col("Machines", s -> String.join(", ", s.machines().stream().map(m -> Display.label(com.regulon.routing.domain.Machine.valueOf(m))).toList())),
                col("SAM (min)", s -> minutes(s.samMilli())),
                wide(col("Operators", s -> String.join(", ", s.operators().stream().map(o -> o.name() + (o.efficiencyBp() == null ? "" : " (" + Display.margin(o.efficiencyBp()) + ")")).toList())), 240),
                chip("Cycle (min)", s -> minutes(s.cycleMilli()), s -> r.bottleneck(s) ? "badge-late" : "state-done"));
        table.setPrefHeight(52 + 40 * Math.max(3, Math.min(12, r.stations().size()))); table.setFixedCellSize(40);
        var export = ExportActions.buttons(app, "Line balance " + plan.line().code() + " " + plan.style().code(), () -> {
            var rows = new ArrayList<List<String>>();
            rows.add(List.of("Station", "Operations", "Machines", "SAM (min)", "Operators", "Cycle (min)", "Bottleneck"));
            for (var s : r.stations()) rows.add(List.of(Integer.toString(s.number()), String.join(" · ", s.operations().stream().map(LineBalancer.Operation::name).toList()),
                    String.join(", ", s.machines()), minutes(s.samMilli()), String.join(", ", s.operators().stream().map(LineBalancer.Operator::name).toList()),
                    minutes(s.cycleMilli()), r.bottleneck(s) ? "yes" : ""));
            return rows;
        });
        return new VBox(10, FloorKit.actions(export), facts, table);
    }

    // ------------------------------------------------------------------ pay

    private Node payTab(Data data) {
        var from = new DatePicker(data.month().from()); from.setPrefWidth(150);
        var to = new DatePicker(data.month().to()); to.setPrefWidth(150);
        var rate = label("", "form-hint");
        var totals = label("", "grid-total");
        var people = table(List.<Payroll.OperatorPay>of(), col("Badge", Payroll.OperatorPay::code), wide(col("Name", Payroll.OperatorPay::name), 200),
                col("Line", p -> p.lineCode() == null ? "—" : p.lineCode()), col("Scans", p -> Display.number(p.scans())),
                col("Pieces", p -> Display.number(p.pieces())), col("Rejected", p -> Display.number(p.rejected())),
                col("Std minutes", p -> minutes(p.earnedMilli())), col("Pay", p -> Display.lira(p.payMinor())));
        people.setPlaceholder(label("No scans in this period.", "form-hint"));
        people.setPrefHeight(52 + 47 * 6);
        var details = table(List.<Payroll.OperationPay>of(), col("Operator", p -> p.operatorCode() + " · " + p.operatorName()), wide(col("Operation", Payroll.OperationPay::operationName), 220),
                col("Machine", p -> Display.label(p.machine())), col("SAM", p -> minutes(p.samMilli())), col("Scans", p -> Display.number(p.scans())),
                col("Pieces", p -> Display.number(p.pieces())), col("Std minutes", p -> minutes(p.earnedMilli())), col("Pay", p -> Display.lira(p.payMinor())));
        details.setPlaceholder(label("No scans in this period.", "form-hint"));
        details.setPrefHeight(52 + 47 * 6);
        Payroll[] shown = {null};
        java.util.function.Consumer<Payroll> fill = payroll -> {
            shown[0] = payroll;
            people.getItems().setAll(payroll.operators()); details.getItems().setAll(payroll.details());
            totals.setText(Display.number(payroll.pieces()) + " pieces  ·  " + minutes(payroll.earnedMilli()) + " standard minutes  ·  " + Display.lira(payroll.payMinor()));
            rate.setText("Rate today: " + Display.lira(payroll.minuteRateMinor()) + " per standard minute; each scan keeps the rate it was paid at.");
        };
        fill.accept(data.month());
        var show = button("Show", "secondary", () -> {
            var a = from.getValue(); var b = to.getValue(); if (a == null || b == null) return;
            app.run(() -> app.backend().bundles().payroll(app.session(), a, b), fill);
        }); show.setId("shop-pay-show");
        var minute = button("Minute rate", "secondary", () -> editRate(shown[0] == null ? data.rate().minuteRateMinor() : shown[0].minuteRateMinor()));
        visible(app.can(Permission.MANAGE_PRODUCTION), minute);
        var export = ExportActions.buttons(app, "Piece-rate pay", () -> payRows(shown[0]));
        var period = new HBox(8, label("From", "field-label"), from, label("to", "field-label"), to); period.setAlignment(Pos.CENTER_LEFT);
        var box = new VBox(14, heading("Piece-rate pay", FloorKit.actions(period, show, minute, export)), rate, totals, people,
                label("Per operation", "section-title"), details);
        box.getStyleClass().add("panel");
        return box;
    }

    private void editRate(long current) {
        new EntryForm(app.window(), "Piece rate").text("rate", "Pay per standard minute (₺)", java.math.BigDecimal.valueOf(current, 2).toPlainString())
                .note("New scans are paid pieces × standard minutes × this rate; scans already recorded keep their pay.")
                .show().ifPresent(v -> {
                    long minor;
                    try { minor = v.money("rate"); } catch (IllegalArgumentException invalid) { app.showNotice(invalid.getMessage()); return; }
                    app.run(() -> app.backend().bundles().savePieceRate(app.session(), minor), r -> {
                        app.showNotice("Piece rate set to " + Display.lira(r.minuteRateMinor()) + " per standard minute."); lastTab = "Piece-rate pay"; reload();
                    });
                });
    }

    private static List<List<String>> payRows(Payroll payroll) {
        var rows = new ArrayList<List<String>>();
        rows.add(List.of("Operator", "Name", "Operation", "Machine", "SAM", "Scans", "Pieces", "Std minutes", "Pay (TRY)"));
        if (payroll == null) return rows;
        for (var p : payroll.operators()) {
            rows.add(List.of(p.code(), p.name(), "All operations", "", "", Long.toString(p.scans()), Long.toString(p.pieces()), minutes(p.earnedMilli()), amount(p.payMinor())));
            for (var d : payroll.details()) if (d.operatorId() == p.operatorId())
                rows.add(List.of(d.operatorCode(), d.operatorName(), d.operationName(), Display.label(d.machine()), minutes(d.samMilli()), Long.toString(d.scans()),
                        Long.toString(d.pieces()), minutes(d.earnedMilli()), amount(d.payMinor())));
        }
        rows.add(List.of("Total", payroll.from() + " – " + payroll.to(), "", "", "", "", Long.toString(payroll.pieces()), minutes(payroll.earnedMilli()), amount(payroll.payMinor())));
        return rows;
    }

    // ------------------------------------------------------------------ helpers

    /** Thousandths of a minute with up to two decimals: 25000 → "25", 6660 → "6.66". */
    private static String minutes(long milli) {
        return java.math.BigDecimal.valueOf(milli, 3).setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    private static String amount(long minor) { return java.math.BigDecimal.valueOf(minor, 2).toPlainString(); }

    private static String clock(String utc) {
        try { return CLOCK.format(Instant.parse(utc).atZone(ZoneId.systemDefault())); } catch (RuntimeException invalid) { return "—"; }
    }
}
