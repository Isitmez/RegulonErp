package com.regulon.desktop;

import com.regulon.cutting.domain.*;
import com.regulon.inventory.domain.Material;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.inventory.domain.StockLot;
import com.regulon.inventory.domain.Warehouse;
import com.regulon.numbering.DocumentType;
import com.regulon.production.domain.*;
import com.regulon.quality.domain.QualityInspection;
import com.regulon.reporting.domain.ProductionOverview;
import com.regulon.security.domain.Permission;
import com.regulon.sewing.domain.SewingRecord;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import static com.regulon.desktop.DesktopQueries.all;
import static com.regulon.desktop.RegulonDesktop.*;

/**
 * Work order page: one production order from plan to shipment, with a stage stepper, the next step as a single button,
 * and every cutting, sewing and quality action pre-filled with generated numbers and remaining quantities.
 */
final class ProductionCard {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private final RegulonDesktop app;
    ProductionCard(RegulonDesktop app) { this.app = app; }

    private record Data(ProductionOrder production, BoardItem item, ProductionOverview overview, List<ProductionMaterial> snapshot,
                        Map<Long, Material> materials, List<CuttingRecord> cuttings, Map<Long, StockLot> lots, List<SewingRecord> sewing,
                        List<QualityInspection> inspections, List<ProductionHistory> history, List<Warehouse> warehouses, Map<Long, Long> owners) {
        long plannedCut() { return cuttings.stream().filter(c -> c.status() != CuttingStatus.CANCELLED).mapToLong(CuttingRecord::plannedQuantity).sum(); }
        long receivedFrom(long cuttingId) { return sewing.stream().filter(s -> s.cuttingRecordId() == cuttingId).mapToLong(SewingRecord::receivedQuantity).sum(); }
        long inspectedFrom(long sewingId) { return inspections.stream().filter(i -> i.sewingRecordId() == sewingId).mapToLong(QualityInspection::inspectedQuantity).sum(); }
        long material(long lotId) { return lots.get(lotId).materialId(); }
        ProductionBoard.Lane lane() { return ProductionBoard.lane(production, overview); }
    }

    private record Action(String title, Runnable run) { }

    void show(long productionId) {
        currentId = productionId;
        var content = app.page("Work Order", "Everything about one production order: stages, materials, cutting, sewing and quality.");
        content.getChildren().add(new HBox(10, button("← Back to planning", "secondary", () -> app.navigate("Production Planning"))));
        var b = app.backend(); var s = app.session();
        app.run(() -> {
            var production = b.production().get(s, productionId);
            var item = b.production().board(s).stream().filter(i -> i.production().id() == productionId).findFirst().orElse(null);
            var snapshot = b.production().materials(s, productionId);
            var materials = new LinkedHashMap<Long, Material>();
            for (var m : snapshot) materials.put(m.materialId(), b.materials().get(s, m.materialId()));
            var cuttings = all((l, o) -> b.cutting().list(s, productionId, l, o));
            var lots = new HashMap<Long, StockLot>();
            for (var cut : cuttings) for (var a : cut.allocations()) lots.computeIfAbsent(a.lotId(), id -> b.inventory().getLot(s, id));
            return new Data(production, item, b.reports().productionOverview(s, productionId), snapshot, materials, cuttings, lots,
                    all((l, o) -> b.sewing().list(s, productionId, l, o)), all((l, o) -> b.quality().list(s, productionId, l, o)),
                    b.production().history(s, productionId), all((l, o) -> b.warehouses().list(s, l, o)), b.warehouses().owners(s));
        }, data -> render(content, data));
    }

    private void render(VBox content, Data d) {
        var p = d.production(); var o = d.overview(); var item = d.item();
        var identity = new HBox(16); identity.setAlignment(Pos.CENTER_LEFT); identity.getStyleClass().add("identity-bar");
        if (item != null) identity.getChildren().add(app.images().thumbnail(item.productId(), item.productCode(), 64));
        var title = label(p.productionNumber() + (item == null ? "" : " · " + item.productName()), "section-title");
        var subtitle = item == null ? "Cancelled production order" : Display.title(item.colour()) + " / " + item.size() + " · " + Display.number(p.quantity()) + " pcs · "
                + item.customer() + " · " + item.orderNumber();
        var dates = "Planned " + DATE.format(p.plannedStart()) + " → " + DATE.format(p.plannedEnd()) + (item == null || item.dueDate() == null ? "" : "   ·   due " + DATE.format(item.dueDate()));
        var chip = label(item == null ? "Cancelled" : d.lane().title, "status-chip");
        var space = new Region(); HBox.setHgrow(space, Priority.ALWAYS);
        var openOrder = button("Open order", "secondary", () -> app.orderDetail(item.orderId())); openOrder.setVisible(item != null); openOrder.setManaged(item != null);
        identity.getChildren().addAll(new VBox(5, title, label(subtitle, "muted"), label(dates, "form-hint")), chip, space, openOrder);
        content.getChildren().add(identity);
        if (item == null) { content.getChildren().add(note("This production order was cancelled.")); return; }

        content.getChildren().add(stepper(d));
        var actions = actions(d);
        if (!actions.isEmpty()) {
            var first = actions.getFirst();
            var main = button(first.title(), "primary", first.run()); main.setId("next-step"); main.getStyleClass().add("next-step");
            var row = new FlowPane(10, 10, main);
            for (var other : actions.subList(1, actions.size())) row.getChildren().add(button(other.title(), "secondary", other.run()));
            var banner = new VBox(8, label("NEXT STEP", "eyebrow"), row); banner.getStyleClass().add("next-banner");
            content.getChildren().add(banner);
        } else if (d.lane() == ProductionBoard.Lane.READY) {
            var banner = new VBox(8, label("READY", "eyebrow"), new HBox(10, label(Display.number(o.finishedAvailableQuantity()) + " approved pieces are waiting for shipment.", "section-title"),
                    button("Prepare shipment", "primary", () -> new ShipmentDialog(app).open(item.orderId(), () -> app.navigate("Shipments")))));
            banner.getStyleClass().add("next-banner"); content.getChildren().add(banner);
        }

        var metrics = new HBox(14, tile("Cut", o.cutCompleted(), p.quantity()), tile("Sewn", o.sewingCompleted(), p.quantity()),
                tile("Approved", o.qualityAccepted(), p.quantity()), tile("Shipped", o.shippedQuantity(), p.quantity()));
        metrics.getChildren().forEach(n -> HBox.setHgrow(n, Priority.ALWAYS));
        content.getChildren().add(metrics);

        // Materials: what the recipe needs for this order and what is allocated to cutting.
        var allocated = new HashMap<Long, Long>();
        for (var cut : d.cuttings()) if (cut.status() != CuttingStatus.CANCELLED) for (var a : cut.allocations()) allocated.merge(d.material(a.lotId()), a.quantity(), Long::sum);
        var materials = table(d.snapshot(), col("Material", m -> d.materials().get(m.materialId()).code() + " · " + d.materials().get(m.materialId()).name()),
                col("Per piece", m -> Display.quantity(m.quantityPerUnit()) + " " + unit(d.materials().get(m.materialId()).unit())),
                col("Needed", m -> Display.quantity(m.quantityPerUnit() * p.quantity()) + " " + unit(d.materials().get(m.materialId()).unit())),
                col("Allocated", m -> Display.quantity(allocated.getOrDefault(m.materialId(), 0L))));
        var cuts = table(d.cuttings(), col("Batch", CuttingRecord::cuttingNumber), col("Planned", c -> Display.number(c.plannedQuantity())),
                col("Cut", c -> Display.number(c.completedQuantity())), col("Status", c -> Display.status(c.status())),
                col("Material lots", c -> c.allocations().isEmpty() ? "None yet" : c.allocations().size() + " lot(s)"));
        var sews = table(d.sewing(), col("Sewing", SewingRecord::sewingNumber), col("Received", r -> Display.number(r.receivedQuantity())),
                col("Completed", r -> Display.number(r.completedQuantity())), col("Rejected", r -> Display.number(r.rejectedQuantity())), col("Pending", r -> Display.number(r.pendingQuantity())));
        var checks = table(d.inspections(), col("Inspection", QualityInspection::inspectionNumber), col("Inspected", r -> Display.number(r.inspectedQuantity())),
                col("Accepted", r -> Display.number(r.acceptedQuantity())), col("Rejected", r -> Display.number(r.rejectedQuantity())), col("Pending", r -> Display.number(r.pendingQuantity())));
        var history = table(d.history(), col("Time (UTC+3)", h -> Display.time(h.occurredAt())),
                col("From", h -> h.fromStatus() == null ? "—" : Display.status(h.fromStatus())), col("To", h -> Display.status(h.toStatus())));
        var tabs = new TabPane(tab("Materials", panel("Recipe needs for " + Display.number(p.quantity()) + " pcs", materials)),
                tab("Cutting", panel("Cutting batches", cuts)), tab("Sewing", panel("Sewing records", sews)),
                tab("Quality", panel("Quality inspections", checks)), tab("History", panel("Stage history", history)));
        content.getChildren().add(tabs);
    }

    // ------------------------------------------------------------------ stepper and next steps

    private Node stepper(Data d) {
        var p = d.production(); var o = d.overview(); var lane = d.lane();
        boolean cutDone = o.cutCompleted() >= p.quantity(), sewDone = cutDone && o.sewingCompleted() + o.sewingRejected() >= p.quantity() && o.sewingPending() == 0,
                qualityDone = lane == ProductionBoard.Lane.READY, shipped = o.approvedQuantity() > 0 && o.shippedQuantity() >= o.approvedQuantity();
        String[] titles = {"Plan", "Cutting", "Sewing", "Quality", "Shipment"};
        String[] captions = {DATE.format(p.plannedStart()), Display.number(o.cutCompleted()) + " / " + Display.number(p.quantity()) + " cut",
                Display.number(o.sewingCompleted()) + " sewn", Display.number(o.qualityAccepted()) + " approved", Display.number(o.shippedQuantity()) + " shipped"};
        boolean[] done = {p.status() != ProductionStatus.PLANNED, cutDone, sewDone, qualityDone, shipped};
        int current = 0; while (current < done.length && done[current]) current++;
        var row = new HBox(0); row.setAlignment(Pos.CENTER_LEFT); row.getStyleClass().add("stepper");
        for (int i = 0; i < titles.length; i++) {
            var circle = label(done[i] ? "✓" : Integer.toString(i + 1), done[i] ? "step-done" : i == current ? "step-current" : "step-todo");
            var step = new VBox(6, circle, label(titles[i], i == current ? "step-title-current" : "step-title"), label(captions[i], "form-hint"));
            step.setAlignment(Pos.CENTER); step.setMinWidth(130);
            row.getChildren().add(step);
            if (i < titles.length - 1) { var line = new Region(); line.getStyleClass().add(done[i] ? "step-line-done" : "step-line"); HBox.setHgrow(line, Priority.ALWAYS); line.setMinWidth(20); row.getChildren().add(line); }
        }
        var box = new VBox(row); box.getStyleClass().add("panel");
        return box;
    }

    private List<Action> actions(Data d) {
        var p = d.production(); var o = d.overview(); var list = new ArrayList<Action>();
        boolean production = app.can(Permission.MANAGE_PRODUCTION), quality = app.can(Permission.MANAGE_QUALITY);
        if (production && p.status() == ProductionStatus.PLANNED) {
            list.add(new Action("Start production", () -> run(() -> app.backend().production().start(app.session(), p.id()), "Production started.")));
            list.add(new Action("Cancel plan", () -> run(() -> app.backend().production().cancel(app.session(), p.id()), "Production plan cancelled.")));
            return list;
        }
        boolean cuttingOpen = p.status() == ProductionStatus.MATERIAL_PREPARATION || p.status() == ProductionStatus.CUTTING;
        var open = d.cuttings().stream().filter(c -> c.status() == CuttingStatus.PLANNED).findFirst();
        if (production && open.isPresent()) {
            var batch = open.get();
            if (covered(d, batch)) list.add(new Action("Complete cutting " + batch.cuttingNumber(), () -> completeCutting(d, batch)));
            else list.add(new Action("Allocate materials for " + batch.cuttingNumber(), () -> autoAllocate(batch)));
            list.add(new Action("Allocate a lot manually", () -> manualAllocate(d, batch)));
        } else if (production && cuttingOpen && d.plannedCut() < p.quantity()) {
            list.add(new Action("Create cutting batch (" + Display.number(p.quantity() - d.plannedCut()) + " pcs)", () -> createBatch(d)));
        }
        if (production && o.awaitingSewing() > 0) list.add(new Action("Receive " + Display.number(o.awaitingSewing()) + " pcs for sewing", () -> receiveSewing(d)));
        if (production && o.sewingPending() > 0) list.add(new Action("Record sewing progress (" + Display.number(o.sewingPending()) + " pcs)", () -> sewingProgress(d)));
        long uninspected = o.sewingCompleted() - o.qualityInspected();
        if (quality && uninspected > 0) list.add(new Action("Inspect " + Display.number(uninspected) + " pcs", () -> inspect(d)));
        if (quality && o.qualityPending() > 0) list.add(new Action("Record quality decision (" + Display.number(o.qualityPending()) + " pcs)", () -> decide(d)));
        return list;
    }

    /** Whether the batch's allocations cover the recipe for its planned pieces. */
    private static boolean covered(Data d, CuttingRecord batch) {
        var allocated = new HashMap<Long, Long>();
        for (var a : batch.allocations()) allocated.merge(d.material(a.lotId()), a.quantity(), Long::sum);
        return d.snapshot().stream().allMatch(m -> allocated.getOrDefault(m.materialId(), 0L) >= m.quantityPerUnit() * batch.plannedQuantity());
    }

    // ------------------------------------------------------------------ actions with defaults

    private void createBatch(Data d) {
        long remaining = d.production().quantity() - d.plannedCut();
        app.run(() -> app.backend().numbering().next(app.session(), DocumentType.CUTTING), number -> new EntryForm(app.window(), "New cutting batch")
                .text("number", "Batch number", number).text("quantity", "Pieces to cut", Long.toString(remaining))
                .note("After saving, allocate the materials automatically from the work order.").show().ifPresent(v -> {
                    try { String n = v.text("number"); long q = v.whole("quantity");
                        run(() -> app.backend().cutting().create(app.session(), n, d.production().id(), q), "Cutting batch " + n + " created."); }
                    catch (RuntimeException invalid) { app.showNotice("Enter a batch number and whole pieces."); }
                }));
    }

    private void autoAllocate(CuttingRecord batch) {
        new EntryForm(app.window(), "Allocate materials - " + batch.cuttingNumber()).text("waste", "Waste allowance for fabric (%)", "3")
                .note("Reserves every recipe material for " + Display.number(batch.plannedQuantity()) + " pcs: the customer's own fabric first, then the oldest lots. "
                        + "Metre and kilogram materials get the allowance on top for cutting waste. Fabric lots in another shade than this order already uses are skipped.").show().ifPresent(v -> {
                    try {
                        Integer bp = Display.basisPoints(v.text("waste"), false); int allowance = bp == null ? 0 : bp;
                        app.run(() -> {
                            var result = app.backend().cutting().autoAllocate(app.session(), batch.id(), allowance);
                            var names = new HashMap<Long, String>();
                            for (var id : result.shortages().keySet()) names.put(id, app.backend().materials().get(app.session(), id).code());
                            return Map.entry(result, names);
                        }, entry -> {
                            var result = entry.getKey();
                            String shortage = result.shortages().isEmpty() ? "" : " Short: " + String.join(", ", result.shortages().entrySet().stream()
                                    .map(e -> entry.getValue().get(e.getKey()) + " " + Display.quantity(e.getValue())).toList()) + ". Receive stock, then allocate again.";
                            app.showNotice(result.created().size() + " lot(s) allocated." + shortage);
                            refresh(batch.productionOrderId());
                        });
                    } catch (RuntimeException invalid) { app.showNotice("Enter the allowance as a percentage, e.g. 3."); }
                });
    }

    private record LotChoice(StockLot lot, Material material, String warehouse) {
        String title() { return material.code() + " · " + lot.lotCode() + (lot.rollCode().isBlank() ? "" : " / " + lot.rollCode()) + (lot.shade().isEmpty() ? "" : " · shade " + lot.shade()) + " · " + warehouse + " · " + Display.quantity(lot.availableQuantity()) + " available"; }
    }

    private void manualAllocate(Data d, CuttingRecord batch) {
        app.run(() -> {
            var choices = new ArrayList<LotChoice>();
            for (var w : d.warehouses()) {
                Long owner = d.owners().get(w.id());
                if (owner != null && owner != d.item().customerId()) continue; // other customers' fabric is never offered
                for (var lot : all((l, o) -> app.backend().inventory().lots(app.session(), w.id(), l, o))) {
                    if (lot.availableQuantity() <= 0 || !d.materials().containsKey(lot.materialId())) continue;
                    choices.add(new LotChoice(lot, d.materials().get(lot.materialId()), w.name()));
                }
            }
            return choices;
        }, choices -> {
            if (choices.isEmpty()) { app.showNotice("No stock of the recipe materials is available."); return; }
            new EntryForm(app.window(), "Allocate a lot - " + batch.cuttingNumber()).pick("lot", "Material / lot", choices, LotChoice::title)
                    .text("quantity", "Quantity (material unit)", "").show().ifPresent(v -> {
                        try { var lot = v.choice("lot", LotChoice.class).lot(); long q = v.fixed("quantity");
                            app.run(() -> app.backend().cutting().shadeConflict(app.session(), batch.id(), lot.id()), conflict -> {
                                if (conflict.isEmpty()) run(() -> app.backend().cutting().allocate(app.session(), batch.id(), lot.id(), q), "Lot allocated.");
                                else approveMixedShade(batch, lot, q, conflict.get());
                            }); }
                        catch (RuntimeException invalid) { app.showNotice("Choose a lot and enter a quantity with up to three decimals."); }
                    });
        });
    }

    /** A lot of another shade than the order already cuts needs a recorded reason; the approval cannot be changed later. */
    private void approveMixedShade(CuttingRecord batch, StockLot lot, long quantity, com.regulon.cutting.domain.ShadeConflict conflict) {
        new EntryForm(app.window(), "Approve mixed shade - " + batch.cuttingNumber())
                .note(conflict.materialCode() + " for this order is already cut in shade " + String.join(", ", conflict.usedShades()) + ". Lot " + lot.lotCode()
                        + " is shade " + conflict.requestedShade() + ". Garments of one order can show a colour difference, so record why mixing is acceptable. "
                        + "The approval is kept with your name and appears in lot traceability.")
                .text("reason", "Reason", "")
                .show().ifPresent(v -> {
                    String reason = v.text("reason");
                    run(() -> app.backend().cutting().allocateMixedShade(app.session(), batch.id(), lot.id(), quantity, reason), "Mixed shade approved and lot allocated.");
                });
    }

    private void completeCutting(Data d, CuttingRecord batch) {
        app.run(() -> app.backend().cutting().suggestConsumption(app.session(), batch.id()), suggestion -> {
            if (!suggestion.shortages().isEmpty()) {
                app.showNotice("Some recipe materials are not fully allocated yet. Allocate materials first."); return;
            }
            var form = new EntryForm(app.window(), "Complete cutting - " + batch.cuttingNumber())
                    .note(Display.number(batch.plannedQuantity()) + " pcs. Gross is what was taken from the lot; waste is the part that is not in the garments. "
                            + "Gross − waste must equal the recipe, so lower both to return unused stock.");
            var allocations = new HashMap<Long, CuttingAllocation>(); batch.allocations().forEach(a -> allocations.put(a.id(), a));
            for (var input : suggestion.inputs()) {
                var a = allocations.get(input.allocationId()); var lot = d.lots().get(a.lotId());
                var material = d.materials().get(lot.materialId());
                form.text("g-" + a.id(), material.code() + " · " + lot.lotCode() + " - gross", Display.quantity(input.grossQty()))
                        .text("w-" + a.id(), material.code() + " · " + lot.lotCode() + " - waste", Display.quantity(input.wasteQty()));
            }
            form.show().ifPresent(v -> {
                try {
                    var inputs = new ArrayList<CuttingConsumptionInput>();
                    for (var input : suggestion.inputs()) inputs.add(new CuttingConsumptionInput(input.allocationId(), quantity(v.text("g-" + input.allocationId())), quantity(v.text("w-" + input.allocationId()))));
                    String key = UUID.randomUUID().toString();
                    run(() -> app.backend().cutting().complete(app.session(), key, batch.id(), batch.plannedQuantity(), inputs), "Cutting " + batch.cuttingNumber() + " completed.");
                } catch (RuntimeException invalid) { app.showNotice("Quantities need up to three decimals and no thousands separators."); }
            });
        });
    }

    private void receiveSewing(Data d) {
        var batches = d.cuttings().stream().filter(c -> c.status() == CuttingStatus.COMPLETED && c.completedQuantity() > d.receivedFrom(c.id())).toList();
        if (batches.isEmpty()) return;
        app.run(() -> app.backend().numbering().next(app.session(), DocumentType.SEWING), number -> {
            var first = batches.getFirst();
            new EntryForm(app.window(), "Receive for sewing").text("number", "Sewing number", number)
                    .pick("cut", "From cutting batch", batches, c -> c.cuttingNumber() + " · " + Display.number(c.completedQuantity() - d.receivedFrom(c.id())) + " pcs waiting")
                    .text("quantity", "Pieces received", Long.toString(first.completedQuantity() - d.receivedFrom(first.id()))).show().ifPresent(v -> {
                        try { String n = v.text("number"); long cut = v.choice("cut", CuttingRecord.class).id(); long q = v.whole("quantity");
                            run(() -> app.backend().sewing().receive(app.session(), n, cut, q), "Received for sewing."); }
                        catch (RuntimeException invalid) { app.showNotice("Choose the cutting batch and enter whole pieces."); }
                    });
        });
    }

    private void sewingProgress(Data d) {
        var open = d.sewing().stream().filter(r -> r.pendingQuantity() > 0).toList();
        if (open.isEmpty()) return;
        new EntryForm(app.window(), "Sewing progress").pick("record", "Sewing record", open, r -> r.sewingNumber() + " · " + Display.number(r.pendingQuantity()) + " pcs pending")
                .text("completed", "Completed pieces", Long.toString(open.getFirst().pendingQuantity())).text("rejected", "Rejected pieces", "0")
                .text("reason", "Rejection reason (if any)", "").show().ifPresent(v -> {
                    try { long record = v.choice("record", SewingRecord.class).id(); long done = v.whole("completed"), rejected = v.whole("rejected"); String reason = v.text("reason"); String key = UUID.randomUUID().toString();
                        run(() -> app.backend().sewing().recordProgress(app.session(), key, record, done, rejected, reason.isBlank() ? null : reason), "Sewing progress recorded."); }
                    catch (RuntimeException invalid) { app.showNotice("Enter whole pieces."); }
                });
    }

    private void inspect(Data d) {
        var ready = d.sewing().stream().filter(r -> r.completedQuantity() > d.inspectedFrom(r.id())).toList();
        if (ready.isEmpty()) return;
        var item = d.item(); var record = ready.getFirst();
        new InspectionDialog(app).inspect(new com.regulon.quality.domain.QualityWork.ToInspect(record.id(), record.sewingNumber(), d.production().id(),
                d.production().productionNumber(), item.productId(), item.productCode(), item.productName(), item.sku(), item.size(), item.colour(),
                record.completedQuantity() - d.inspectedFrom(record.id())), () -> refresh(d.production().id()));
    }

    private void decide(Data d) {
        var open = d.inspections().stream().filter(i -> i.pendingQuantity() > 0).toList();
        if (open.isEmpty()) return;
        var item = d.item();
        new InspectionDialog(app).record(new com.regulon.quality.domain.QualityWork.OpenInspection(open.getFirst(), d.production().productionNumber(), item.productId(),
                item.productCode(), item.productName(), item.sku(), item.size(), item.colour()), () -> refresh(d.production().id()));
    }

    // ------------------------------------------------------------------ helpers

    private void run(java.util.concurrent.Callable<?> work, String done) {
        long id = currentId;
        app.run(work, ignored -> { app.showNotice(done); refresh(id); });
    }

    private long currentId;
    private void refresh(long productionId) { app.productionDetail(productionId); }

    private static long quantity(String text) {
        Long value = text == null || text.isBlank() ? null : text.strip().equals("0") ? Long.valueOf(0) : Display.thousandths(text);
        return value == null ? 0 : value;
    }

    private static String unit(MaterialUnit unit) { return switch (unit) { case METER -> "m"; case KILOGRAM -> "kg"; case PIECE -> "pcs"; }; }

    private static VBox tile(String title, long value, long total) {
        var bar = Charts.bar(total == 0 ? 0 : (double) value / total, "meter-blue");
        var box = new VBox(10, label(title, "muted"), label(Display.number(value) + " / " + Display.number(total), "metric-value"), bar);
        box.getStyleClass().add("metric"); box.setMaxWidth(Double.MAX_VALUE); return box;
    }
}
