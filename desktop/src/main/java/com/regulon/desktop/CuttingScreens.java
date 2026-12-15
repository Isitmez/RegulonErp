package com.regulon.desktop;

import com.regulon.cutting.domain.CuttingLay;
import com.regulon.cutting.domain.CuttingOverview;
import com.regulon.cutting.domain.CuttingStatus;
import com.regulon.cutting.domain.LayGroup;
import com.regulon.cutting.domain.LayStatus;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.security.domain.Permission;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.FileChooser;
import java.util.*;
import java.util.prefs.Preferences;
import static com.regulon.desktop.FloorKit.*;
import static com.regulon.desktop.RegulonDesktop.*;

/** Cutting room: sizes ready to lay, lays with their fabric and rolls, one-step completion and cutting tickets. */
final class CuttingScreens {
    private static final Preferences PREFS = Preferences.userNodeForPackage(CuttingScreens.class).node("cutting"); // own node: screens must not share the "view" key
    private final RegulonDesktop app;
    CuttingScreens(RegulonDesktop app) { this.app = app; }

    void show() {
        var content = app.page("Cutting", "Lay several sizes on one marker, reserve fabric roll by roll and post the whole lay in one step.");
        app.run(() -> app.backend().lays().overview(app.session()), overview -> render(content, overview));
    }

    private void reload() { app.navigate("Cutting"); }

    private void render(VBox content, CuttingOverview overview) {
        long groups = overview.worklist().size();
        content.getChildren().add(kpis(kpi("Waiting to cut", Display.number(overview.piecesWaiting()) + " pcs", groups + " style / colour group(s) ready to lay"),
                kpi("Open lays", Long.toString(overview.openLays()), "planned, fabric reserved"),
                kpi("Cut this week", Display.number(overview.cutLastWeek()) + " pcs", "completed in the last 7 days")));
        content.getChildren().addAll(worklistPanel(overview.worklist()), laysPanel(overview.lays()));
    }

    // ------------------------------------------------------------------ ready to lay

    private Node worklistPanel(List<LayGroup> groups) {
        var sizes = col("Open sizes", (LayGroup g) -> String.join("  ", g.sizes().stream().map(s -> s.size() + " " + Display.number(s.open())).toList()));
        sizes.setPrefWidth(250);
        var fabric = styled("Fabric: need / in stock", CuttingScreens::fabricNeed, (LayGroup g) -> g.fabric() == null ? null : need(g) > g.fabricAvailable() ? "plan-late" : "plan-ok");
        fabric.setPrefWidth(250);
        var table = table(groups, wide(col("Order", LayGroup::orderNumber), 150), wide(col("Style · colour", g -> g.productCode() + " · " + Display.title(g.colour())), 190),
                sizes, col("Pieces", g -> Display.number(g.open())), fabric, col("Due", g -> due(g.due())));
        table.setPlaceholder(label("Every open work order is already in a lay or cut. Plan production to add work.", "form-hint"));
        var plan = button("Plan lay  →", "primary", () -> { var g = table.getSelectionModel().getSelectedItem(); if (g != null) new LayDialog(app).open(g, this::reload); });
        plan.setId("lay-plan"); plan.disableProperty().bind(table.getSelectionModel().selectedItemProperty().isNull());
        visible(app.can(Permission.MANAGE_PRODUCTION), plan);
        table.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && !plan.isDisabled()) plan.fire(); });
        if (!groups.isEmpty()) table.getSelectionModel().selectFirst();
        return panel("Ready to lay · " + groups.size(), note("Work orders of the same order, style and colour can share a marker. Need = open pieces × recipe fabric."), table, plan);
    }

    private static long need(LayGroup g) { return g.sizes().stream().mapToLong(s -> s.open() * s.fabricPerPiece()).sum(); }

    private static String fabricNeed(LayGroup g) {
        if (g.fabric() == null) return "—";
        return g.fabric().code() + "  " + qty(need(g), g.fabric().unit()) + " / " + qty(g.fabricAvailable(), g.fabric().unit());
    }

    // ------------------------------------------------------------------ lays

    private Node laysPanel(List<CuttingLay> all) {
        var holder = new HBox(4); var group = views(holder, PREFS, List.of("Active", "Completed", "All"));
        var table = new TableView<CuttingLay>(); table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN); table.setFixedCellSize(47);
        table.getColumns().add(col("Lay", CuttingLay::layNumber));
        table.getColumns().add(wide(col("Order", CuttingLay::orderNumber), 150));
        table.getColumns().add(wide(col("Style · colour", l -> l.productCode() + " · " + Display.title(l.colour())), 170));
        table.getColumns().add(col("Ratio", l -> String.join("  ", l.batches().stream().filter(b -> b.status() != CuttingStatus.CANCELLED).map(b -> b.size() + "×" + b.ratio()).toList())));
        table.getColumns().add(col("Plies", l -> Integer.toString(l.plies())));
        table.getColumns().add(col("Pieces", l -> Display.number(l.pieces())));
        table.getColumns().add(col("Marker", l -> Display.quantity(l.markerLengthMm()) + " m"));
        table.getColumns().add(col("Fabric", l -> l.fabric() == null ? "—" : qty(l.status() == LayStatus.COMPLETED ? l.grossFabric() : l.plannedFabric(), l.fabric().unit())
                + (l.status() == LayStatus.COMPLETED ? " used" : " planned")));
        table.getColumns().add(chip("Status", l -> switch (l.status()) { case PLANNED -> "Planned"; case COMPLETED -> "Cut"; case CANCELLED -> "Cancelled"; },
                l -> switch (l.status()) { case PLANNED -> "state-active"; case COMPLETED -> "state-done"; case CANCELLED -> "state-cancelled"; }));
        table.setPlaceholder(label("No lays in this view.", "form-hint"));
        var detail = new VBox(10);
        Runnable filter = () -> {
            var view = (String) group.getSelectedToggle().getUserData();
            table.getItems().setAll(all.stream().filter(l -> switch (view) {
                case "Active" -> l.status() == LayStatus.PLANNED;
                case "Completed" -> l.status() == LayStatus.COMPLETED;
                default -> true; }).toList());
            table.setPrefHeight(52 + 47 * Math.max(3, Math.min(8, table.getItems().size())));
            if (!table.getItems().isEmpty()) table.getSelectionModel().selectFirst(); else detail.getChildren().clear();
        };
        group.selectedToggleProperty().addListener((o, a, b) -> { if (b != null) filter.run(); });

        var complete = action("Complete lay", (CuttingLay l) -> l.status() == LayStatus.PLANNED, l -> completeLay(l), table); complete.setId("lay-complete"); primary(complete);
        var reserve = action("Reserve missing", (CuttingLay l) -> l.status() == LayStatus.PLANNED, l -> app.run(() -> {
            var result = app.backend().lays().allocate(app.session(), l.id());
            return Map.entry(result.lay().layNumber(), shortageText(result.shortages()));
        }, r -> { app.showNotice(r.getValue().isEmpty() ? r.getKey() + ": everything is reserved." : r.getKey() + " still short: " + r.getValue()); reload(); }), table);
        var ticket = action("Cutting ticket PDF", (CuttingLay l) -> l.status() != LayStatus.CANCELLED, this::ticket, table); ticket.setId("lay-ticket");
        var cancel = action("Cancel lay", (CuttingLay l) -> l.status() == LayStatus.PLANNED, l -> {
            if (confirm(app, "Cancel " + l.layNumber() + "?", "Its batches are cancelled and the reserved fabric goes back to stock. The sizes can be laid again."))
                app.run(() -> app.backend().lays().cancel(app.session(), l.id()), x -> { app.showNotice(x.layNumber() + " cancelled."); reload(); });
        }, table);
        visible(app.can(Permission.MANAGE_PRODUCTION), complete, reserve, cancel);
        table.getSelectionModel().selectedItemProperty().addListener((o, a, lay) -> { detail.getChildren().clear(); if (lay != null) detail.getChildren().add(layDetail(lay)); });
        filter.run();
        var box = new VBox(14, heading("Lays", holder), FloorKit.actions(complete, reserve, ticket, cancel), table, detail);
        box.getStyleClass().add("panel");
        return box;
    }

    private Node layDetail(CuttingLay lay) {
        var facts = new FlowPane(6, 6);
        facts.getChildren().add(label(lay.garments() + " garments / marker", "spec-chip"));
        facts.getChildren().add(label("Marker " + Display.quantity(lay.markerLengthMm()) + " m + " + Display.quantity(lay.endAllowanceMm() * 100L) + " cm end", "spec-chip"));
        if (lay.fabric() != null) {
            facts.getChildren().add(label(lay.fabric().code() + " · " + lay.fabric().name(), "spec-chip"));
            facts.getChildren().add(label("Recipe " + qty(lay.recipeFabric(), lay.fabric().unit()), "spec-chip"));
            facts.getChildren().add(label("Reserved " + qty(lay.allocatedFabric(), lay.fabric().unit()), "spec-chip"));
            if (lay.status() == LayStatus.COMPLETED) facts.getChildren().add(label("Waste " + qty(lay.wasteFabric(), lay.fabric().unit()) + " · " + Display.margin(lay.wasteBp()), "spec-chip"));
        }
        facts.getChildren().add(label("Planned " + Display.time(lay.createdAt()), "spec-chip"));
        if (lay.completedAt() != null) facts.getChildren().add(label("Cut " + Display.time(lay.completedAt()), "spec-chip"));
        var unit = lay.fabric() == null ? MaterialUnit.METER : lay.fabric().unit();
        var batches = table(lay.batches(), col("Size", CuttingLay.Batch::size), col("Batch", CuttingLay.Batch::cuttingNumber), col("Work order", CuttingLay.Batch::productionNumber),
                col("Ratio", b -> Integer.toString(b.ratio())), col("Pieces", b -> Display.number(b.quantity())),
                col("Recipe fabric", b -> lay.fabric() == null ? "—" : qty(b.recipeFabric(), unit)),
                col("Reserved", b -> lay.fabric() == null ? "—" : qty(b.allocatedFabric(), unit)),
                col("Used · waste", b -> b.status() != CuttingStatus.COMPLETED || lay.fabric() == null ? "—" : qty(b.grossFabric(), unit) + " · " + qty(b.wasteFabric(), unit)),
                col("Status", b -> Display.status(b.status())));
        var rolls = table(lay.rolls(), col("Material", r -> r.materialCode() + " · " + r.materialName()), col("Lot / roll", r -> r.lotCode() + (r.rollCode().isEmpty() ? "" : " / " + r.rollCode())), col("Shade", r -> r.shade().isEmpty() ? "—" : r.shade()),
                col("Warehouse", CuttingLay.Roll::warehouse), col("Reserved", r -> qty(r.allocated(), r.unit())));
        rolls.setPlaceholder(label("Nothing is reserved yet; use Reserve missing once the material is in stock.", "form-hint"));
        var tabs = tabs(tab("Sizes", batches), tab("Rolls & materials · " + lay.rolls().size(), rolls));
        return new VBox(8, label(lay.layNumber().toUpperCase(Locale.ROOT) + " · " + lay.productName() + " · " + Display.title(lay.colour()), "eyebrow"), facts, tabs);
    }

    // ------------------------------------------------------------------ completing

    /** Completion: what was reserved per material, roll ends going back, live consumption and waste of the main fabric. */
    private void completeLay(CuttingLay lay) {
        record Row(long material, String code, String name, MaterialUnit unit, long reserved, TextField returned, Label used) { }
        var dialog = dialog(app, "Complete lay - " + lay.layNumber());
        var post = new ButtonType("Post cut", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(post, ButtonType.CANCEL);
        var byMaterial = new LinkedHashMap<Long, Row>();
        for (var roll : lay.rolls()) {
            var row = byMaterial.get(roll.materialId());
            long reserved = (row == null ? 0 : row.reserved()) + roll.allocated();
            byMaterial.put(roll.materialId(), new Row(roll.materialId(), roll.materialCode(), roll.materialName(), roll.unit(), reserved,
                    row == null ? cell("0", 90) : row.returned(), row == null ? label("", "grid-total") : row.used()));
        }
        var grid = new GridPane(); grid.setHgap(14); grid.setVgap(8);
        String[] heads = {"Material", "Reserved", "Back to stock", "Used"};
        for (int i = 0; i < heads.length; i++) grid.add(label(heads[i], "chart-head"), i, 0);
        int r = 1;
        for (var row : byMaterial.values()) {
            row.returned().setDisable(row.unit() == MaterialUnit.PIECE);
            grid.add(label(row.code() + " · " + row.name(), "defect-name"), 0, r); grid.add(label(qty(row.reserved(), row.unit()), "muted"), 1, r);
            grid.add(new HBox(6, row.returned(), label(unit(row.unit()), "muted")) {{ setAlignment(Pos.CENTER_LEFT); }}, 2, r); grid.add(row.used(), 3, r++);
        }
        var waste = label("", "section-title"); var error = label("", "error"); error.setWrapText(true);
        Runnable refresh = () -> {
            error.setText("");
            for (var row : byMaterial.values()) {
                try {
                    Long back = row.returned().getText().isBlank() ? 0L : Display.thousandths(row.returned().getText());
                    invalid(row.returned(), back > row.reserved());
                    row.used().setText(qty(row.reserved() - back, row.unit()));
                    if (lay.fabric() != null && row.material() == lay.fabric().materialId()) {
                        long used = row.reserved() - back, extra = used - lay.recipeFabric();
                        waste.setText(extra < 0 ? "Returning more than the surplus: at least the recipe (" + qty(lay.recipeFabric(), row.unit()) + ") is used."
                                : "Main fabric waste: " + qty(extra, row.unit()) + " · " + Display.margin(used == 0 ? 0 : (int) Math.round(extra * 10_000.0 / used)));
                    }
                } catch (IllegalArgumentException bad) { if (!"0".equals(row.returned().getText().strip())) invalid(row.returned(), true); }
            }
        };
        for (var row : byMaterial.values()) row.returned().textProperty().addListener((o, a, b) -> refresh.run());
        refresh.run();
        var sizes = new FlowPane(6, 6);
        for (var b : lay.batches()) if (b.status() == CuttingStatus.PLANNED) sizes.getChildren().add(label(b.size() + " · " + Display.number(b.quantity()) + " pcs", "spec-chip"));
        var content = new VBox(12, label(Display.number(lay.pieces()) + " pieces · " + lay.plies() + " plies", "section-title"), sizes, grid, waste,
                hint("Everything reserved is consumed; what exceeds the recipe is booked as waste. Enter measured roll ends under Back to stock — they return to their lots."), error);
        content.setStyle("-fx-padding: 20;"); content.setPrefWidth(720);
        dialog.getDialogPane().setContent(content);
        var built = new java.util.concurrent.atomic.AtomicReference<Map<Long, Long>>();
        dialog.getDialogPane().lookupButton(post).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            try {
                var back = new LinkedHashMap<Long, Long>();
                for (var row : byMaterial.values()) {
                    Long value = row.returned().getText().isBlank() || row.returned().getText().strip().equals("0") ? 0L : Display.thousandths(row.returned().getText());
                    if (value > row.reserved()) throw new IllegalArgumentException(row.code() + ": only " + qty(row.reserved(), row.unit()) + " is reserved.");
                    if (value > 0) back.put(row.material(), value);
                }
                built.set(back);
            } catch (IllegalArgumentException invalid) { error.setText(invalid.getMessage()); event.consume(); }
        });
        if (dialog.showAndWait().orElse(null) != post) return;
        var back = built.get();
        app.run(() -> app.backend().lays().complete(app.session(), UUID.randomUUID().toString(), lay.id(), back),
                done -> { app.showNotice(done.layNumber() + " cut: " + Display.number(done.pieces()) + " pieces ready for sewing."); reload(); });
    }

    // ------------------------------------------------------------------ ticket and helpers

    private void ticket(CuttingLay lay) {
        var chooser = new FileChooser(); chooser.setTitle("Save cutting ticket");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PDF document", "*.pdf"));
        chooser.setInitialFileName("cutting-ticket-" + lay.layNumber().toLowerCase(Locale.ROOT) + ".pdf");
        var file = chooser.showSaveDialog(app.window());
        if (file == null) return;
        app.run(() -> { CuttingTicketPdf.write(file.toPath(), lay); return true; }, ok -> app.showNotice("Cutting ticket saved: " + file.getName()));
    }

    /** "12.5 m JERSEY, 40 pcs LBL" — material codes are read on the worker thread. */
    String shortageText(Map<Long, Long> shortages) {
        var parts = new ArrayList<String>();
        for (var entry : shortages.entrySet()) {
            var material = app.backend().materials().get(app.session(), entry.getKey());
            parts.add(qty(entry.getValue(), material.unit()) + " " + material.code());
        }
        return String.join(", ", parts);
    }
}
