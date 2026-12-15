package com.regulon.desktop;

import com.regulon.inventory.domain.InventoryOverview;
import com.regulon.inventory.domain.InventoryOverview.MaterialStock;
import com.regulon.inventory.domain.MaterialCategory;
import com.regulon.inventory.domain.StockCount;
import com.regulon.inventory.domain.Warehouse;
import com.regulon.security.domain.Permission;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.util.*;
import java.util.prefs.Preferences;
import static com.regulon.desktop.DesktopQueries.all;
import static com.regulon.desktop.FloorKit.*;
import static com.regulon.desktop.RegulonDesktop.*;

/** Stock of every material across warehouses with value, minimums and production needs; lots, movements and counts. */
final class InventoryScreens {
    private static final Preferences PREFS = Preferences.userNodeForPackage(InventoryScreens.class).node("inventory"); // own node: screens must not share the "view" key
    private final RegulonDesktop app;
    InventoryScreens(RegulonDesktop app) { this.app = app; }

    private record Data(InventoryOverview overview, List<StockCount> counts) { }

    void show() {
        var content = app.page("Inventory & Warehouses", "Every material across warehouses: value, minimums, production needs, rolls and counts.");
        var levels = button("Minimums", "secondary", () -> app.run(() -> app.backend().stockControl().overview(app.session()),
                overview -> new MinimumsDialog(app).open(overview, this::reload))); levels.setId("stock-minimums");
        var count = button("Start count", "primary", this::startCount); count.setId("stock-count");
        var receive = button("+ Receive material", "secondary", this::receive); receive.setId("stock-receive");
        visible(app.can(Permission.MANAGE_INVENTORY), levels, count, receive);
        app.headerActions(content, receive, levels, count);
        app.run(() -> new Data(app.backend().stockControl().overview(app.session()), app.backend().stockControl().counts(app.session())), data -> render(content, data));
    }

    private void reload() { app.navigate("Inventory & Warehouses"); }

    private void render(VBox content, Data data) {
        var o = data.overview();
        content.getChildren().add(kpis(kpi("Stock value", Display.lira(o.valueMinor()), "company stock at current cost"),
                kpi("Below minimum", Long.toString(o.belowMinimum()), "materials under their minimum level"),
                kpi("Short for production", Long.toString(o.shortForProduction()), "open work orders need more than stock + orders")));
        content.getChildren().addAll(materialsPanel(o.materials()), countsPanel(data.counts()));
    }

    static String state(InventoryOverview.State state) {
        return switch (state) { case OUT -> "Out of stock"; case SHORT -> "Short"; case LOW -> "Below min"; case OK -> "OK"; };
    }

    private static String stateStyle(InventoryOverview.State state) {
        return switch (state) { case OUT -> "badge-late"; case SHORT -> "badge-risk"; case LOW -> "badge-soon"; case OK -> "state-done"; };
    }

    // ------------------------------------------------------------------ materials

    private Node materialsPanel(List<MaterialStock> all) {
        var holder = new HBox(4); var group = views(holder, PREFS, List.of("Needs attention", "Fabrics", "Trims", "All"));
        var search = new TextField(); search.setPromptText("Search code or name…"); search.setPrefWidth(220); search.setId("stock-search");
        var table = new TableView<MaterialStock>(); table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN); table.setFixedCellSize(47);
        var material = col("Material", (MaterialStock m) -> m.code() + " · " + m.name()); material.setPrefWidth(240);
        table.getColumns().add(material);
        table.getColumns().add(col("On hand", m -> qty(m.onHand(), m.unit())));
        table.getColumns().add(col("Available", m -> qty(m.available(), m.unit())));
        table.getColumns().add(col("Minimum", m -> m.minimum() == null ? "—" : qty(m.minimum(), m.unit())));
        table.getColumns().add(col("On order", m -> m.onOrder() == 0 ? "—" : qty(m.onOrder(), m.unit())));
        table.getColumns().add(col("Production needs", m -> m.needed() == 0 ? "—" : qty(m.needed(), m.unit())));
        table.getColumns().add(col("Value", m -> m.valueMinor() == null ? "no cost" : Display.lira(m.valueMinor())));
        table.getColumns().add(chip("State", m -> state(m.state()), m -> stateStyle(m.state())));
        table.setPlaceholder(label("No materials in this view.", "form-hint"));
        var detail = new VBox(10);
        Runnable filter = () -> {
            var view = (String) group.getSelectedToggle().getUserData(); var needle = search.getText().strip().toLowerCase(Locale.ROOT);
            table.getItems().setAll(all.stream().filter(m -> switch (view) {
                case "Needs attention" -> m.state() != InventoryOverview.State.OK;
                case "Fabrics" -> m.category() == MaterialCategory.FABRIC || (m.category() == null && m.unit() != com.regulon.inventory.domain.MaterialUnit.PIECE);
                case "Trims" -> m.category() != null && m.category() != MaterialCategory.FABRIC || (m.category() == null && m.unit() == com.regulon.inventory.domain.MaterialUnit.PIECE);
                default -> true; }).filter(m -> needle.isEmpty() || (m.code() + " " + m.name()).toLowerCase(Locale.ROOT).contains(needle)).toList());
            table.setPrefHeight(52 + 47 * Math.max(3, Math.min(10, table.getItems().size())));
            if (!table.getItems().isEmpty()) table.getSelectionModel().selectFirst(); else detail.getChildren().clear();
        };
        group.selectedToggleProperty().addListener((o, a, b) -> { if (b != null) filter.run(); });
        search.textProperty().addListener((o, a, b) -> filter.run());
        table.getSelectionModel().selectedItemProperty().addListener((o, a, m) -> { detail.getChildren().clear(); if (m != null) showMaterial(m, detail); });
        filter.run();
        var box = new VBox(14, heading("Materials · " + all.size(), search, holder), table, detail);
        box.getStyleClass().add("panel");
        return box;
    }

    private void showMaterial(MaterialStock m, VBox target) {
        app.run(() -> Map.entry(app.backend().stockControl().lots(app.session(), m.materialId()), app.backend().stockControl().movements(app.session(), m.materialId(), 60)), data -> {
            var lots = table(data.getKey(), col("Lot / roll", l -> l.lotCode() + (l.rollCode().isEmpty() ? "" : " / " + l.rollCode())), col("Shade", l -> l.shade().isEmpty() ? "—" : l.shade()), wide(col("Warehouse", l -> l.warehouse()), 220),
                    col("Owner", l -> l.owner() == null ? "Company" : l.owner()), col("On hand", l -> qty(l.onHand(), m.unit())),
                    col("Reserved", l -> l.reserved() == 0 ? "—" : qty(l.reserved(), m.unit())), col("Available", l -> qty(l.available(), m.unit())),
                    col("Age", l -> l.ageDays() == null ? "—" : l.ageDays() + " days"));
            lots.setPlaceholder(label("No stock of this material.", "form-hint"));
            var moves = table(data.getValue(), col("Time", r -> Display.time(r.occurredAt())), col("Source", r -> r.source()),
                    col("Lot / roll", r -> r.lotCode() + (r.rollCode().isEmpty() ? "" : " / " + r.rollCode())), col("Warehouse", r -> r.warehouse()),
                    col("Stock change", r -> r.physicalDelta() == 0 ? "—" : (r.physicalDelta() > 0 ? "+" : "−") + qty(Math.abs(r.physicalDelta()), m.unit())),
                    col("Reserved change", r -> r.reservedDelta() == 0 ? "—" : (r.reservedDelta() > 0 ? "+" : "−") + qty(Math.abs(r.reservedDelta()), m.unit())),
                    col("By", r -> r.actor()));
            moves.setPlaceholder(label("No movements yet.", "form-hint"));
            var facts = new FlowPane(6, 6, label(Display.unit(m.unit()), "spec-chip"));
            if (m.reserved() > 0) facts.getChildren().add(label(qty(m.reserved(), m.unit()) + " reserved", "spec-chip"));
            if (m.category() != null) facts.getChildren().add(label(Display.label(m.category()), "spec-chip"));
            if (m.unitCostMinor() != null) facts.getChildren().add(label(Display.lira(m.unitCostMinor()) + " / " + unit(m.unit()), "spec-chip"));
            if (m.customerOwned() > 0) facts.getChildren().add(label(qty(m.customerOwned(), m.unit()) + " in customer warehouses", "spec-chip"));
            if (m.needed() > 0) facts.getChildren().add(label("needed by work orders " + qty(m.needed(), m.unit()), m.state() == InventoryOverview.State.SHORT || m.state() == InventoryOverview.State.OUT ? "badge-risk" : "spec-chip"));
            target.getChildren().setAll(label(m.code().toUpperCase(Locale.ROOT) + " · " + m.name(), "eyebrow"), facts,
                    tabs(tab("Lots & rolls · " + data.getKey().size(), lots), tab("Movements", moves)));
        });
    }

    // ------------------------------------------------------------------ counts

    private Node countsPanel(List<StockCount> counts) {
        var table = table(counts, col("Count", StockCount::countNumber), col("Warehouse", StockCount::warehouse),
                chip("Status", c -> switch (c.status()) { case DRAFT -> "Open"; case POSTED -> "Posted"; case CANCELLED -> "Cancelled"; },
                        c -> switch (c.status()) { case DRAFT -> "state-active"; case POSTED -> "state-done"; case CANCELLED -> "state-cancelled"; }),
                col("Counted", c -> c.countedLines() + " / " + c.lines().size() + " lots"), col("Differences", c -> Long.toString(c.differences())),
                col("Value of differences", c -> c.differences() == 0 ? "—" : (c.differenceValueMinor() > 0 ? "+" : "") + Display.lira(c.differenceValueMinor())),
                col("Started", c -> Display.time(c.createdAt())), col("Posted", c -> c.postedAt() == null ? "—" : Display.time(c.postedAt())), col("Note", c -> c.note() == null ? "" : c.note()));
        table.setPlaceholder(label("No stock counts yet. Start one to count a warehouse roll by roll.", "form-hint"));
        var open = action("Open count", (StockCount c) -> true, c -> new CountDialog(app).open(c.id(), this::reload), table); primary(open); open.setId("count-open");
        var cancel = action("Cancel count", (StockCount c) -> c.status() == StockCount.Status.DRAFT, c -> {
            if (confirm(app, "Cancel " + c.countNumber() + "?", "Entered quantities are discarded; stock does not change."))
                app.run(() -> app.backend().stockControl().cancelCount(app.session(), c.id()), x -> { app.showNotice(x.countNumber() + " cancelled."); reload(); });
        }, table);
        visible(app.can(Permission.MANAGE_INVENTORY), cancel);
        table.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && !open.isDisabled()) open.fire(); });
        if (!counts.isEmpty()) table.getSelectionModel().selectFirst();
        return panel("Stock counts · " + counts.size(), FloorKit.actions(open, cancel), table);
    }

    /** Manual receipt of material into a warehouse lot (purchases normally arrive through Purchasing). */
    private void receive() {
        app.run(() -> Map.entry(all((l, o) -> app.backend().warehouses().list(app.session(), l, o)), all((l, o) -> app.backend().materials().list(app.session(), l, o))), data -> {
            if (data.getKey().isEmpty() || data.getValue().isEmpty()) { app.showNotice("Create a warehouse and a material first (Master Data)."); return; }
            var materials = new ArrayList<>(data.getValue()); materials.sort(Comparator.comparing(com.regulon.inventory.domain.Material::code));
            new EntryForm(app.window(), "Receive material").pick("warehouse", "Warehouse", data.getKey(), w -> w.code() + " · " + w.name())
                    .pick("material", "Material", materials, m -> m.code() + " · " + m.name() + " (" + unit(m.unit()) + ")")
                    .text("lot", "Lot code", "").text("roll", "Roll code (optional)", "").text("shade", "Shade (optional)", "").text("quantity", "Quantity", "")
                    .note("For goods without a purchase order, e.g. opening stock or customer-supplied fabric. Purchases are received under Purchasing. "
                            + "A shade stays with the lot for good; one customer order is cut from one fabric shade.")
                    .show().ifPresent(v -> {
                        try {
                            long warehouse = v.choice("warehouse", Warehouse.class).id(), material = v.choice("material", com.regulon.inventory.domain.Material.class).id(), quantity = v.fixed("quantity");
                            String lot = v.text("lot"), roll = v.text("roll"), shade = v.text("shade");
                            app.run(() -> app.backend().inventory().receipt(app.session(), UUID.randomUUID().toString(), material, warehouse, lot, roll, quantity, shade),
                                    received -> { app.showNotice("Received into lot " + received.lotCode() + (received.rollCode().isEmpty() ? "" : " / " + received.rollCode()) + "."); reload(); });
                        } catch (RuntimeException invalid) { app.showNotice("Enter a lot code and a quantity with at most three decimals."); }
                    });
        });
    }

    private void startCount() {
        app.run(() -> all((l, o) -> app.backend().warehouses().list(app.session(), l, o)), warehouses -> {
            if (warehouses.isEmpty()) { app.showNotice("Create a warehouse first (Master Data)."); return; }
            new EntryForm(app.window(), "Start stock count").pick("warehouse", "Warehouse", warehouses, w -> w.code() + " · " + w.name())
                    .text("note", "Note (optional)", "").note("Every lot and roll with stock in the warehouse is listed with its current quantity. Count, enter the quantities and post the differences.")
                    .show().ifPresent(v -> {
                        long warehouse = v.choice("warehouse", Warehouse.class).id(); String note = v.text("note");
                        app.run(() -> app.backend().stockControl().startCount(app.session(), warehouse, note.isBlank() ? null : note),
                                count -> { app.showNotice(count.countNumber() + " started: " + count.lines().size() + " lot(s) to count."); new CountDialog(app).open(count.id(), this::reload); });
                    });
        });
    }
}
