package com.regulon.desktop;

import com.regulon.common.domain.RegulonException;
import com.regulon.inventory.domain.Warehouse;
import com.regulon.numbering.DocumentType;
import com.regulon.quality.domain.*;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.util.*;
import static com.regulon.desktop.DesktopQueries.all;
import static com.regulon.desktop.RegulonDesktop.*;

/**
 * Quality inspection in one dialog: the AQL sampling plan for the lot, a defect tally from the catalogue with
 * +/- counters, a live PASS/FAIL verdict and a suggested decision. Works for new inspections (from sewn pieces) and
 * for inspections that are waiting for their decision.
 */
final class InspectionDialog {
    private final RegulonDesktop app;
    InspectionDialog(RegulonDesktop app) { this.app = app; }

    private record Setup(List<DefectType> catalogue, List<Warehouse> warehouses, String number, InspectionOutcome existing) { }

    /** New inspection of sewn pieces. */
    void inspect(QualityWork.ToInspect source, Runnable done) {
        var b = app.backend(); var s = app.session();
        app.run(() -> {
            var owners = b.warehouses().owners(s);
            var warehouses = new ArrayList<>(all((l, o) -> b.warehouses().list(s, l, o)).stream().filter(w -> !owners.containsKey(w.id())).toList());
            return new Setup(b.quality().catalogue(s, false), warehouses, b.numbering().next(s, DocumentType.INSPECTION), null);
        }, setup -> show(setup, source.productName() + " · " + Display.title(source.colour()) + " / " + source.size(), source.productionNumber() + " · " + source.sewingNumber(),
                source.pieces(), null, source, done));
    }

    /** Defects, audit or decision for an inspection that is still open. */
    void record(QualityWork.OpenInspection open, Runnable done) {
        var b = app.backend(); var s = app.session();
        app.run(() -> new Setup(b.quality().catalogue(s, false), List.of(), null, b.quality().outcome(s, open.inspection().id())),
                setup -> show(setup, open.productName() + " · " + Display.title(open.colour()) + " / " + open.size(),
                        open.productionNumber() + " · " + open.inspection().inspectionNumber(), open.inspection().inspectedQuantity(), open.inspection(), null, done));
    }

    private final class Tally {
        final DefectType type; final TextField count = new TextField(); HBox node;
        Tally(DefectType type) { this.type = type; }
        long value() { var t = count.getText().strip(); return t.matches("[0-9]{1,9}") ? Long.parseLong(t) : 0; }
    }

    private void show(Setup setup, String title, String subtitle, long defaultLot, QualityInspection existing, QualityWork.ToInspect source, Runnable done) {
        var dialog = new Dialog<ButtonType>(); dialog.initOwner(app.window());
        dialog.setTitle(existing == null ? "Quality inspection" : "Inspection " + existing.inspectionNumber());
        dialog.getDialogPane().getStylesheets().add(getClass().getResource("regulon.css").toExternalForm());
        var save = new ButtonType(existing == null ? "Save inspection" : "Save", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(save, ButtonType.CANCEL);

        // Lot and AQL plan
        var number = new TextField(setup.number() == null ? "" : setup.number()); number.setPrefWidth(130);
        var warehouse = new ComboBox<Warehouse>(); warehouse.getItems().setAll(setup.warehouses()); warehouse.setConverter(converter(Warehouse::name));
        if (!setup.warehouses().isEmpty()) warehouse.setValue(setup.warehouses().getFirst());
        var lot = new TextField(Long.toString(defaultLot)); lot.setPrefWidth(90); lot.setDisable(existing != null);
        var auditOn = new CheckBox("AQL audit"); auditOn.setSelected(existing == null || setup.existing().audit() == null);
        var major = new ComboBox<AqlLevel>(); var minor = new ComboBox<AqlLevel>();
        for (var box : List.of(major, minor)) { box.getItems().setAll(AqlLevel.values()); box.setConverter(converter(AqlLevel::label)); box.setPrefWidth(90); }
        major.setValue(AqlLevel.AQL_2_5); minor.setValue(AqlLevel.AQL_4_0);
        var plan = label("", "section-title"); var planDetail = label("", "form-hint"); planDetail.setWrapText(true);

        // Defect tally
        var tallies = new ArrayList<Tally>(); var list = new VBox(4);
        var search = new TextField(); search.setPromptText("Search defects…");
        DefectCategory category = null;
        for (var type : setup.catalogue()) {
            if (type.category() != category) { category = type.category(); var head = label(Display.label(category).toUpperCase(Locale.ROOT), "eyebrow"); head.setUserData(category); list.getChildren().add(head); }
            var tally = new Tally(type);
            tally.count.setPrefWidth(52); tally.count.setAlignment(Pos.CENTER); tally.count.setPromptText("0"); tally.count.getStyleClass().add("grid-cell");
            var minus = small("−"); var plus = small("+");
            minus.setOnAction(e -> tally.count.setText(tally.value() <= 1 ? "" : Long.toString(tally.value() - 1)));
            plus.setOnAction(e -> tally.count.setText(Long.toString(tally.value() + 1)));
            var severity = label(Display.label(type.severity()), "sev-" + type.severity().name().toLowerCase(Locale.ROOT));
            severity.setMinWidth(62); severity.setAlignment(Pos.CENTER);
            var name = label(type.name(), "defect-name"); var space = new Region(); HBox.setHgrow(space, Priority.ALWAYS);
            tally.node = new HBox(8, severity, name, space, minus, tally.count, plus); tally.node.setAlignment(Pos.CENTER_LEFT); tally.node.getStyleClass().add("defect-row");
            tallies.add(tally); list.getChildren().add(tally.node);
        }
        search.textProperty().addListener((o, a, term) -> {
            var needle = term.strip().toLowerCase(Locale.ROOT);
            for (var t : tallies) { boolean show = needle.isEmpty() || (t.type.name() + " " + t.type.code()).toLowerCase(Locale.ROOT).contains(needle); t.node.setVisible(show); t.node.setManaged(show); }
            for (var node : list.getChildren()) if (node.getUserData() instanceof DefectCategory c) { boolean any = tallies.stream().anyMatch(t -> t.type.category() == c && t.node.isVisible()); node.setVisible(any); node.setManaged(any); }
        });
        var tallyScroll = new ScrollPane(list); tallyScroll.setFitToWidth(true); tallyScroll.setPrefViewportHeight(380); tallyScroll.getStyleClass().add("card-scroll");
        var left = new VBox(8, label("DEFECTS FOUND IN THE SAMPLE", "eyebrow"), search, tallyScroll); left.setPrefWidth(470);

        // Verdict and decision
        var verdict = label("", "verdict-none"); verdict.setMaxWidth(Double.MAX_VALUE); verdict.setAlignment(Pos.CENTER);
        var counts = label("", "form-hint"); counts.setWrapText(true);
        long pending = existing == null ? defaultLot : existing.pendingQuantity();
        var accepted = new TextField(); var rejected = new TextField(); accepted.setPrefWidth(90); rejected.setPrefWidth(90);
        boolean[] touched = {false}; boolean[] filling = {false};
        accepted.textProperty().addListener((o, a, b) -> { if (!filling[0]) touched[0] = true; });
        rejected.textProperty().addListener((o, a, b) -> { if (!filling[0]) touched[0] = true; });
        var decisionHint = label("", "form-hint"); decisionHint.setWrapText(true);
        var error = label("", "error"); error.setWrapText(true);
        var logged = label(setup.existing() == null || setup.existing().defects().isEmpty() ? "" : "Already logged: " + String.join(", ",
                setup.existing().defects().stream().map(d -> d.type().name() + " ×" + d.quantity()).toList()), "form-hint");
        logged.setWrapText(true);
        if (setup.existing() != null && setup.existing().audit() != null) {
            var a = setup.existing().audit();
            logged.setText((logged.getText().isEmpty() ? "" : logged.getText() + "\n") + "AQL audit recorded: " + a.verdict() + " (sample " + a.sampleSize() + ", major " + a.majorFound() + ", minor " + a.minorFound() + ")");
        }

        Runnable refresh = () -> {
            long lotSize = parse(lot.getText());
            long critical = 0, majors = 0, minors = 0;
            for (var t : tallies) switch (t.type.severity()) { case CRITICAL -> critical += t.value(); case MAJOR -> majors += t.value(); case MINOR -> minors += t.value(); }
            boolean audit = auditOn.isSelected() && lotSize > 0;
            major.setDisable(!auditOn.isSelected()); minor.setDisable(!auditOn.isSelected());
            Verdict result = null;
            if (audit) {
                var p = Aql.audit(lotSize, major.getValue(), minor.getValue());
                plan.setText(p.fullInspection() ? "Inspect all " + Display.number(lotSize) + " pieces" : "Inspect " + p.sampleSize() + " of " + Display.number(lotSize) + " pieces");
                planDetail.setText("Code letter " + p.codeLetter() + " · Major AQL " + p.major().level().label() + ": accept ≤ " + p.major().accept() + ", reject ≥ " + p.major().reject()
                        + " · Minor AQL " + p.minor().level().label() + ": accept ≤ " + p.minor().accept() + ", reject ≥ " + p.minor().reject() + " · Critical: none accepted");
                result = p.verdict(critical, majors, minors);
            } else { plan.setText("No AQL audit"); planDetail.setText("Record the defects you found and the decision."); }
            verdict.getStyleClass().removeAll("verdict-pass", "verdict-fail", "verdict-none");
            verdict.getStyleClass().add(result == null ? "verdict-none" : result == Verdict.PASS ? "verdict-pass" : "verdict-fail");
            verdict.setText(result == null ? "NO AUDIT" : result == Verdict.PASS ? "PASS" : "FAIL");
            counts.setText("Critical " + critical + "  ·  Major " + majors + "  ·  Minor " + minors);
            if (!touched[0]) {
                filling[0] = true;
                long lotPending = existing == null ? lotSize : pending;
                if (result == Verdict.FAIL) { accepted.setText("0"); rejected.setText("0");
                    decisionHint.setText("The lot failed. Sort it 100 % and record the decision afterwards (leave 0 / 0), or enter the sorted figures now."); }
                else { long bad = Math.min(lotPending, critical + majors); accepted.setText(Long.toString(Math.max(0, lotPending - bad))); rejected.setText(Long.toString(bad));
                    decisionHint.setText("Suggested: pieces with critical or major defects are rejected, the rest of the " + Display.number(lotPending) + " pieces accepted."); }
                filling[0] = false;
            }
        };
        for (var t : tallies) t.count.textProperty().addListener((o, a, b) -> refresh.run());
        lot.textProperty().addListener((o, a, b) -> refresh.run()); auditOn.selectedProperty().addListener((o, a, b) -> refresh.run());
        major.valueProperty().addListener((o, a, b) -> refresh.run()); minor.valueProperty().addListener((o, a, b) -> refresh.run());

        var header = new VBox(4, label(title, "section-title"), label(subtitle, "muted"));
        var lotRow = new FlowPane(10, 8);
        if (existing == null) lotRow.getChildren().addAll(label("Inspection", "field-label"), number, label("Warehouse", "field-label"), warehouse);
        lotRow.getChildren().addAll(label(existing == null ? "Pieces in the lot" : "Lot", "field-label"), lot);
        lotRow.setAlignment(Pos.CENTER_LEFT);
        var aqlRow = new HBox(10, auditOn, label("Major AQL", "field-label"), major, label("Minor AQL", "field-label"), minor);
        aqlRow.setAlignment(Pos.CENTER_LEFT);
        var decision = new GridPane(); decision.setHgap(10); decision.setVgap(8);
        decision.add(label("Accepted", "field-label"), 0, 0); decision.add(accepted, 1, 0);
        decision.add(label("Rejected", "field-label"), 0, 1); decision.add(rejected, 1, 1);
        var suggest = button("Use suggestion", "secondary", () -> { touched[0] = false; refresh.run(); });
        var right = new VBox(10, label("RESULT", "eyebrow"), verdict, counts, new Separator(), label("DECISION (" + Display.number(pending) + " PCS OPEN)", "eyebrow"),
                decision, suggest, decisionHint, logged, error);
        right.setPrefWidth(330); right.getStyleClass().add("verdict-panel");
        var content = new VBox(14, header, lotRow, aqlRow, new VBox(2, plan, planDetail), new HBox(18, left, right));
        content.setStyle("-fx-padding: 20;"); content.setPrefWidth(880);
        dialog.getDialogPane().setContent(content); dialog.setResizable(true);
        refresh.run();
        Platform.runLater(search::requestFocus);

        Object[] built = new Object[5];
        dialog.getDialogPane().lookupButton(save).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            try {
                var found = new LinkedHashMap<Long, Long>();
                for (var t : tallies) if (t.value() > 0) found.put(t.type.id(), t.value());
                long ok = parse(accepted.getText()), bad = parse(rejected.getText()), lotSize = parse(lot.getText());
                if (lotSize <= 0) throw new IllegalArgumentException("Enter the pieces in the lot.");
                if (existing == null && warehouse.getValue() == null) throw new IllegalArgumentException("Choose the finished goods warehouse.");
                if (ok + bad > (existing == null ? lotSize : pending)) throw new IllegalArgumentException("Accepted and rejected pieces exceed the open quantity.");
                if (bad > 0 && found.isEmpty()) throw new IllegalArgumentException("Tick at least one defect for the rejected pieces.");
                if (ok + bad == 0 && found.isEmpty() && !auditOn.isSelected()) throw new IllegalArgumentException("Record defects, an AQL audit or a decision.");
                built[0] = found; built[1] = ok; built[2] = bad; built[3] = lotSize; built[4] = auditOn.isSelected();
            } catch (RegulonException | IllegalArgumentException invalid) { error.setText(invalid.getMessage()); event.consume(); }
        });
        if (dialog.showAndWait().orElse(null) != save) return;
        @SuppressWarnings("unchecked") var found = (Map<Long, Long>) built[0];
        long ok = (Long) built[1], bad = (Long) built[2], lotSize = (Long) built[3]; boolean audit = (Boolean) built[4];
        AqlLevel majorLevel = audit ? major.getValue() : null, minorLevel = audit ? minor.getValue() : null;
        String inspectionNumber = number.getText(); var target = warehouse.getValue();
        app.run(() -> {
            var b = app.backend(); var s = app.session();
            long id = existing != null ? existing.id() : b.quality().createInspection(s, inspectionNumber, source.sewingRecordId(), target.id(), lotSize).id();
            return b.quality().recordInspection(s, UUID.randomUUID().toString(), id, ok, bad, found, majorLevel, minorLevel);
        }, outcome -> {
            String verdictText = outcome.audit() == null ? "" : outcome.audit().verdict() + " · ";
            app.showNotice(outcome.inspection().inspectionNumber() + ": " + verdictText + (ok + bad == 0 ? "defects logged, decision open" : Display.number(ok) + " accepted, " + Display.number(bad) + " rejected"));
            done.run();
        });
    }

    private static long parse(String text) { var t = text == null ? "" : text.strip(); return t.matches("[0-9]{1,9}") ? Long.parseLong(t) : 0; }

    private static Button small(String text) {
        var b = new Button(text); b.getStyleClass().add("secondary"); b.setStyle("-fx-min-width: 30px; -fx-pref-width: 30px; -fx-padding: 4 0 4 0;"); b.setFocusTraversable(false); return b;
    }
}
