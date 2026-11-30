package com.regulon.desktop;

import com.regulon.Backend;
import com.regulon.customers.domain.Customer;
import com.regulon.suppliers.domain.Supplier;
import com.regulon.products.domain.*;
import com.regulon.inventory.domain.*;
import com.regulon.materials.domain.*;
import com.regulon.orders.domain.*;
import com.regulon.production.domain.*;
import com.regulon.cutting.domain.*;
import com.regulon.sewing.domain.*;
import com.regulon.quality.domain.*;
import com.regulon.purchasing.domain.*;
import com.regulon.shipment.domain.Shipment;
import com.regulon.shipment.domain.ShipmentStatus;
import com.regulon.security.domain.*;
import com.regulon.numbering.DocumentType;
import javafx.collections.FXCollections;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.FileChooser;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.function.*;
import static com.regulon.desktop.RegulonDesktop.*;
import static com.regulon.desktop.DesktopQueries.all;

/** Functional module screens built entirely on the backend's public application services. */
final class ModuleScreens {
    private final RegulonDesktop app;
    private final Backend b;
    private final Session s;
    private final Map<String, Long> productionSelections = new HashMap<>();
    ModuleScreens(RegulonDesktop app) { this.app = app; b = app.backend(); s = app.session(); }
    static String key(String name) {
        return switch (name) {
            case "Products" -> "products"; case "Material Requirements" -> "requirements"; case "Purchasing" -> "purchasing"; case "Cutting" -> "cutting";
            case "Sewing" -> "sewing"; case "Quality Control" -> "quality"; case "Costing" -> "costing";
            case "Shipments" -> "shipments"; case "Reports" -> "reports"; case "Master Data" -> "definitions"; case "Administration" -> "management";
            default -> throw new IllegalArgumentException("Unknown module");
        };
    }
    void show(String name) {
        switch (name) {
            case "Material Requirements" -> requirements(); case "Purchasing" -> new PurchaseScreens(app).show(); case "Cutting" -> cutting();
            case "Sewing" -> sewing(); case "Quality Control" -> new QualityScreens(app).show(); case "Costing" -> costing();
            case "Shipments" -> new ShipmentScreens(app).show(); case "Reports" -> reports(); case "Master Data" -> definitions(); case "Administration" -> management();
            default -> throw new IllegalArgumentException("Unknown module");
        }
    }
    private void load(Callable<?> work, Runnable refresh) { app.run(work, ignored -> refresh.run()); }
    private static String operation() { return UUID.randomUUID().toString(); }
    private EntryForm form(String title) { return new EntryForm(app.window(), title); }
    private void edit(EntryForm form, Consumer<EntryForm.Values> save) {
        form.show().ifPresent(values -> {
            try { save.accept(values); }
            catch (RuntimeException invalid) { app.showNotice("Check the fields and selections. Do not use thousands separators; quantities support up to 3 decimal places and amounts up to 2."); }
        });
    }
    private Button action(String title, Permission permission, Runnable work) {
        var result = button(title, "primary", work);
        result.setVisible(app.can(permission)); result.setManaged(app.can(permission)); return result;
    }
    private <T> Button selected(String title, Permission permission, TableView<T> table, Consumer<T> work) {
        return selected(title, permission, table, ignored -> true, work);
    }
    private <T> Button selected(String title, Permission permission, TableView<T> table, Predicate<T> allowed, Consumer<T> work) {
        var result = action(title, permission, () -> work.accept(table.getSelectionModel().getSelectedItem()));
        result.getStyleClass().remove("primary"); result.getStyleClass().add("secondary");
        result.disableProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(() -> table.getSelectionModel().getSelectedItem() == null || !allowed.test(table.getSelectionModel().getSelectedItem()), table.getSelectionModel().selectedItemProperty())); return result;
    }
    private static FlowPane tools(Node... nodes) { return new FlowPane(8, 8, nodes); }
    /** Opens a form once the next document number is known. */
    private void numbered(DocumentType type, Consumer<String> open) { app.run(() -> b.numbering().next(s, type), open); }
    private List<CustomerOrder> orders() { return all((limit, offset) -> b.orders().search(s, null, null, null, limit, offset)); }
    private List<ProductionOrder> productions() { return all((limit, offset) -> b.production().list(s, limit, offset)); }
    private List<Material> materials() { return all((limit, offset) -> b.materials().list(s, limit, offset)); }
    private List<Warehouse> warehouses() { return all((limit, offset) -> b.warehouses().list(s, limit, offset)); }
    private record VariantChoice(Product product, ProductVariant variant) {
        String title() { return product.name() + " · " + variant.color() + " / " + variant.size() + " · " + variant.sku(); }
    }
    private List<VariantChoice> variants() {
        var result = new ArrayList<VariantChoice>();
        for (var product : all((limit, offset) -> b.products().list(s, limit, offset)))
            for (var variant : all((limit, offset) -> b.products().listVariants(s, product.id(), limit, offset))) result.add(new VariantChoice(product, variant));
        return List.copyOf(result);
    }
    private static String productionTitle(ProductionOrder order) { return order.productionNumber() + " · " + order.quantity() + " units - " + Display.status(order.status()); }
    private <T> ComboBox<T> picker(List<T> values, Function<T, String> display) {
        var combo = new ComboBox<T>(FXCollections.observableArrayList(values)); combo.setConverter(converter(display)); combo.setPromptText("Select…"); combo.setMaxWidth(Double.MAX_VALUE); return combo;
    }
    private void productionScope(String title, String description, BiConsumer<VBox, ProductionOrder> draw) {
        var content = app.page(title, description); var body = new VBox(16);
        app.run(this::productions, rows -> {
            var select = picker(rows, ModuleScreens::productionTitle); select.setId("module-production");
            content.getChildren().addAll(select, body);
            select.valueProperty().addListener((obs, old, value) -> { body.getChildren().clear(); if (value != null) { productionSelections.put(title, value.id()); draw.accept(body, value); } });
            if (!rows.isEmpty()) select.getSelectionModel().select(rows.stream().filter(p -> p.id() == productionSelections.getOrDefault(title, -1L)).findFirst().orElse(rows.getFirst()));
            else body.getChildren().add(note("No production orders yet. Create one in Production Planning."));
        });
    }

    void createOrder() {
        app.run(() -> Map.entry(all((limit, offset) -> b.customers().list(s, limit, offset)), b.numbering().next(s, DocumentType.ORDER)), loaded -> {
            var customers = loaded.getKey();
            var f = form("New customer order").text("number", "Order number", loaded.getValue()).pick("customer", "Customer", customers, Customer::name);
            edit(f, data -> { String number = data.text("number"); long customer = data.choice("customer", Customer.class).id();
                app.run(() -> b.orders().create(s, number, customer), order -> { app.orderDetail(order.id()); new OrderGrid(app).open(order.id(), null); }); });
        });
    }
    void addOrderLine(long order) {
        app.run(this::variants, choices -> edit(form("Add product to order").pick("variant", "Product / variant", choices, VariantChoice::title).text("quantity", "Quantity (units)", "1"), data -> {
            long variant = data.choice("variant", VariantChoice.class).variant().id(), quantity = data.whole("quantity");
            load(() -> b.orders().addLine(s, order, variant, quantity), () -> app.orderDetail(order));
        }));
    }
    Node orderActions(CustomerOrder order, TableView<DesktopQueries.LineRow> lines) {
        boolean draft = order.status() == OrderStatus.DRAFT;
        var grid = action("+ Size × colour grid", Permission.MANAGE_ORDERS, () -> {
            var row = lines.getSelectionModel().getSelectedItem();
            new OrderGrid(app).open(order.id(), row == null ? null : row.productId());
        }); grid.setDisable(!draft); grid.setId("order-grid");
        var add = action("+ Single variant", Permission.MANAGE_ORDERS, () -> addOrderLine(order.id())); add.setDisable(!draft);
        add.getStyleClass().remove("primary"); add.getStyleClass().add("secondary");
        var update = selected("Edit quantity", Permission.MANAGE_ORDERS, lines, row -> {
            if (!draft) return;
            edit(form("Order quantity").text("quantity", "Quantity (units)", "" + row.line().orderedQuantity()), data -> {
                long quantity = data.whole("quantity"); load(() -> b.orders().updateLine(s, row.line().orderLineId(), quantity), () -> app.orderDetail(order.id()));
            });
        });
        var confirm = action("Confirm order", Permission.MANAGE_ORDERS, () -> load(() -> b.orders().confirm(s, order.id()), () -> app.orderDetail(order.id())));
        confirm.setDisable(!draft || lines.getItems().isEmpty());
        var plan = action("Plan production", Permission.MANAGE_PRODUCTION, () -> new PlanOrderDialog(app).open(order.id()));
        var ship = action("Prepare shipment", Permission.MANAGE_SHIPMENTS, () -> new ShipmentDialog(app).open(order.id(), () -> app.orderDetail(order.id())));
        boolean shippable = order.status() == OrderStatus.IN_PRODUCTION || order.status() == OrderStatus.PARTIALLY_FULFILLED;
        ship.setVisible(shippable && app.can(Permission.MANAGE_SHIPMENTS)); ship.setManaged(ship.isVisible()); ship.setId("order-ship");
        ship.getStyleClass().remove("primary"); ship.getStyleClass().add("secondary");
        boolean plannable = order.status() == OrderStatus.CONFIRMED || order.status() == OrderStatus.IN_PRODUCTION || order.status() == OrderStatus.PARTIALLY_FULFILLED;
        plan.setVisible(plannable && app.can(Permission.MANAGE_PRODUCTION)); plan.setManaged(plan.isVisible()); plan.setId("plan-production");
        var cancel = action("Cancel order", Permission.MANAGE_ORDERS, () -> load(() -> b.orders().cancel(s, order.id()), () -> app.orderDetail(order.id())));
        cancel.setDisable(!(draft || order.status() == OrderStatus.CONFIRMED));
        for (var control : List.of(grid, add, update, confirm)) { control.setVisible(draft && app.can(Permission.MANAGE_ORDERS)); control.setManaged(control.isVisible()); }
        cancel.setVisible((draft || order.status() == OrderStatus.CONFIRMED) && app.can(Permission.MANAGE_ORDERS)); cancel.setManaged(cancel.isVisible());
        return tools(grid, add, update, confirm, plan, ship, cancel);
    }

    private record RequirementData(List<CustomerOrder> orders, List<Warehouse> warehouses, List<Material> materials) { }
    private record RequirementLine(OrderLine line, String title, List<BomVersion> versions) { }
    private void requirements() {
        var content = app.page("Material Requirements", "Select a BOM version for each order line to compare requirements with available stock.");
        app.run(() -> new RequirementData(orders(), warehouses(), materials()), data -> {
            var order = picker(data.orders(), CustomerOrder::orderNumber); var warehouse = picker(data.warehouses(), Warehouse::name);
            var selections = new VBox(10); var result = new VBox(12);
            content.getChildren().addAll(new HBox(12, label("Order", "field-label"), order, label("Warehouse", "field-label"), warehouse), selections, result);
            var bomChoices = new LinkedHashMap<Long, ComboBox<BomVersion>>();
            order.valueProperty().addListener((obs, old, selected) -> {
                selections.getChildren().clear(); result.getChildren().clear(); bomChoices.clear(); if (selected == null) return;
                app.run(() -> {
                    var values = new ArrayList<RequirementLine>();
                    for (var line : b.orders().lines(s, selected.id())) {
                        var variant = b.products().getVariant(s, line.variantId());
                        values.add(new RequirementLine(line, b.products().get(s, variant.productId()).name() + " · " + variant.color() + " / " + variant.size(), all((limit, offset) -> b.boms().list(s, line.variantId(), limit, offset))));
                    }
                    return values;
                }, choices -> {
                    choices.forEach(choice -> {
                        var line = choice.line(); var versions = choice.versions();
                        var combo = picker(versions, BomVersion::version); bomChoices.put(line.id(), combo);
                        selections.getChildren().add(new HBox(12, label(choice.title() + " · " + line.quantity() + " units", "muted"), combo));
                        if (!versions.isEmpty()) combo.getSelectionModel().selectLast();
                    });
                    var calculate = button("Calculate requirements", "primary", () -> {
                        if (warehouse.getValue() == null || bomChoices.isEmpty() || bomChoices.values().stream().anyMatch(c -> c.getValue() == null)) { app.showNotice("Select a warehouse and a BOM for each line."); return; }
                        var selectedBoms = new HashMap<Long, Long>(); bomChoices.forEach((line, combo) -> selectedBoms.put(line, combo.getValue().id()));
                        long selectedWarehouse = warehouse.getValue().id();
                        app.run(() -> b.requirements().calculate(s, selected.id(), selectedBoms, selectedWarehouse), rows -> {
                            var names = new HashMap<Long, Material>(); data.materials().forEach(m -> names.put(m.id(), m));
                            result.getChildren().setAll(panel("Material comparison", table(rows,
                                    col("Material", r -> names.get(r.materialId()).name()), col("Unit", r -> Display.unit(names.get(r.materialId()).unit())),
                                    col("Required", r -> Display.quantity(r.requiredQty())), col("Available", r -> Display.quantity(r.availableQty())), col("Shortage", r -> Display.quantity(r.shortageQty())))));
                        });
                    });
                    selections.getChildren().add(calculate);
                    if (choices.isEmpty()) selections.getChildren().add(note("No product lines have been added to this order."));
                });
            });
            content.getChildren().add(action("+ New BOM version", Permission.MANAGE_BOM, this::createBom));
            if (!data.warehouses().isEmpty()) warehouse.getSelectionModel().selectFirst();
            if (!data.orders().isEmpty()) order.getSelectionModel().selectFirst();
        });
    }
    private record BomData(List<VariantChoice> variants, List<Material> materials) { }
    private void createBom() {
        app.run(() -> new BomData(variants(), materials()), choices -> {
            var f = form("New BOM version").pick("variant", "Product / variant", choices.variants(), VariantChoice::title)
                    .text("version", "Version", "").note("Enter the quantity required per product unit. Leave unused materials at 0.");
            choices.materials().forEach(m -> f.text("m-" + m.id(), m.name() + " (" + Display.unit(m.unit()) + ")", "0"));
            edit(f, data -> {
                long variant = data.choice("variant", VariantChoice.class).variant().id(); String version = data.text("version"); var input = new ArrayList<BomComponentInput>();
                for (var material : choices.materials()) { long quantity = data.fixed("m-" + material.id()); if (quantity > 0) input.add(new BomComponentInput(material.id(), quantity)); }
                load(() -> b.boms().createVersion(s, variant, version, input), () -> app.navigate("Material Requirements"));
            });
        });
    }

    void receiveStock(Warehouse warehouse) {
        app.run(this::materials, options -> edit(form("Warehouse material receipt - " + warehouse.name()).pick("material", "Material", options, m -> m.name() + " · " + Display.unit(m.unit()))
                .text("lot", "Lot code", "").text("roll", "Roll code", "").text("quantity", "Quantity (material unit)", "1"), data -> {
            long material = data.choice("material", Material.class).id(), quantity = data.fixed("quantity"); String lot = data.text("lot"), roll = data.text("roll"), key = operation();
            load(() -> b.inventory().receipt(s, key, material, warehouse.id(), lot, roll, quantity), () -> app.navigate("Inventory & Warehouses"));
        }));
    }
    void showLots(Warehouse warehouse) {
        var content = app.page("Lots & Rolls", warehouse.name() + " - Recorded material stock");
        content.getChildren().add(button("← Back to warehouse balances", "secondary", () -> app.navigate("Inventory & Warehouses")));
        app.run(() -> all((limit, offset) -> b.inventory().lots(s, warehouse.id(), limit, offset)), lots -> {
            var list = table(lots, col("Lot", StockLot::lotCode), col("Roll", StockLot::rollCode), col("On hand", l -> Display.quantity(l.physicalQuantity())), col("Reserved", l -> Display.quantity(l.reservedQuantity())), col("Available", l -> Display.quantity(l.availableQuantity())));
            var history = new VBox(12);
            list.getSelectionModel().selectedItemProperty().addListener((obs, old, selected) -> {
                if (selected != null) app.run(() -> all((limit, offset) -> b.inventory().history(s, selected.id(), limit, offset)), rows -> history.getChildren().setAll(panel("Lot movements", table(rows,
                        col("Movement", r -> Display.stockKind(r.kind())), col("Quantity", r -> Display.quantity(r.quantity())), col("Time (UTC)", StockMovement::occurredAt)))));
            });
            content.getChildren().addAll(panel("Recorded lots", list), history);
        });
    }

    Node productionActions(TableView<DesktopQueries.ProductionRow> list) {
        return tools(action("+ Plan production", Permission.MANAGE_PRODUCTION, this::createProduction),
                selected("Start production", Permission.MANAGE_PRODUCTION, list, row -> row.order().status() == ProductionStatus.PLANNED, row -> load(() -> b.production().start(s, row.order().id()), () -> app.navigate("Production Planning"))),
                selected("Cancel plan", Permission.MANAGE_PRODUCTION, list, row -> row.order().status() == ProductionStatus.PLANNED, row -> load(() -> b.production().cancel(s, row.order().id()), () -> app.navigate("Production Planning"))));
    }
    private record PlanChoice(CustomerOrder order, OrderLine line, BomVersion bom, String sku) { String title() { return order.orderNumber() + " · " + sku + " - BOM " + bom.version(); } }
    void createProductionPublic() { createProduction(); }
    private void createProduction() {
        app.run(() -> {
            var options = new ArrayList<PlanChoice>();
            for (var order : orders()) if (order.status() == OrderStatus.CONFIRMED || order.status() == OrderStatus.IN_PRODUCTION || order.status() == OrderStatus.PARTIALLY_FULFILLED)
                for (var line : b.orders().lines(s, order.id())) for (var bom : all((limit, offset) -> b.boms().list(s, line.variantId(), limit, offset))) options.add(new PlanChoice(order, line, bom, b.products().getVariant(s, line.variantId()).sku()));
            return Map.entry(options, b.numbering().next(s, DocumentType.PRODUCTION));
        }, loaded -> edit(form("Plan production").text("number", "Production order no.", loaded.getValue()).pick("source", "Order / product / BOM", loaded.getKey(), PlanChoice::title)
                .text("quantity", "Planned (units)", "1").date("start", "Start", LocalDate.now()).date("end", "End", LocalDate.now().plusDays(7)), data -> {
            var source = data.choice("source", PlanChoice.class); String number = data.text("number"); long quantity = data.whole("quantity"); var start = data.date("start"); var end = data.date("end");
            load(() -> b.production().create(s, number, source.line().id(), source.bom().id(), quantity, start, end), () -> app.navigate("Production Planning"));
        }));
    }

    private void cutting() {
        productionScope("Cutting", "Cutting batches, fabric allocation, consumption and waste records.", (body, production) -> app.run(() -> all((limit, offset) -> b.cutting().list(s, production.id(), limit, offset)), rows -> {
            var list = table(rows, col("Cutting no.", CuttingRecord::cuttingNumber), col("Planned", r -> Display.number(r.plannedQuantity())), col("Completed", r -> Display.number(r.completedQuantity())), col("Status", r -> Display.status(r.status())));
            var allocations = new VBox(10);
            list.getSelectionModel().selectedItemProperty().addListener((obs, old, selected) -> { allocations.getChildren().clear(); if (selected != null) allocations.getChildren().add(panel("Material allocations", table(selected.allocations(), col("Allocation", a -> "" + a.id()), col("Lot", a -> "" + a.lotId()), col("Allocated", a -> Display.quantity(a.quantity()))))); });
            body.getChildren().setAll(tools(action("+ Cutting batch", Permission.MANAGE_PRODUCTION, () -> numbered(DocumentType.CUTTING, next -> edit(form("Create cutting batch").text("number", "Cutting no.", next).text("quantity", "Planned (units)", "1"), data -> {
                String number = data.text("number"); long quantity = data.whole("quantity"); load(() -> b.cutting().create(s, number, production.id(), quantity), () -> app.navigate("Cutting"));
            }))), selected("Allocate fabric", Permission.MANAGE_PRODUCTION, list, this::allocate), selected("Complete cutting", Permission.MANAGE_PRODUCTION, list, this::completeCutting),
                    selected("Cancel batch", Permission.MANAGE_PRODUCTION, list, row -> load(() -> b.cutting().cancel(s, row.id()), () -> app.navigate("Cutting")))), panel("Cutting batches", list), allocations);
        }));
    }
    private record LotChoice(StockLot lot, String material) { String title() { return material + " · " + lot.lotCode() + " / " + lot.rollCode() + " · " + Display.quantity(lot.availableQuantity()) + " available"; } }
    private void allocate(CuttingRecord cutting) {
        app.run(() -> {
            var choices = new ArrayList<LotChoice>();
            for (var warehouse : warehouses()) for (var lot : all((limit, offset) -> b.inventory().lots(s, warehouse.id(), limit, offset)))
                if (lot.availableQuantity() > 0) { var material = b.materials().get(s, lot.materialId()); choices.add(new LotChoice(lot, material.name() + " (" + Display.unit(material.unit()) + ") · " + warehouse.name())); }
            return choices;
        }, choices -> edit(form("Allocate material to cutting").pick("lot", "Material / lot / roll", choices, LotChoice::title).text("quantity", "Quantity to allocate (material unit)", "1"), data -> {
            long lot = data.choice("lot", LotChoice.class).lot().id(), quantity = data.fixed("quantity"); load(() -> b.cutting().allocate(s, cutting.id(), lot, quantity), () -> app.navigate("Cutting"));
        }));
    }
    private void completeCutting(CuttingRecord cutting) {
        var f = form("Complete cutting - " + cutting.cuttingNumber()).note("Full batch: " + cutting.plannedQuantity() + " units. Enter gross consumption and waste for each allocation; unused allocations may be 0.");
        for (var allocation : cutting.allocations()) f.text("g-" + allocation.id(), "Allocation " + allocation.id() + " - Gross consumption", Display.quantity(allocation.quantity())).text("w-" + allocation.id(), "Waste (material unit)", "0");
        edit(f, data -> {
            var inputs = new ArrayList<CuttingConsumptionInput>(); for (var a : cutting.allocations()) inputs.add(new CuttingConsumptionInput(a.id(), data.fixed("g-" + a.id()), data.fixed("w-" + a.id())));
            String key = operation(); load(() -> b.cutting().complete(s, key, cutting.id(), cutting.plannedQuantity(), inputs), () -> app.navigate("Cutting"));
        });
    }

    private void sewing() {
        productionScope("Sewing", "Batches received from cutting and completed or rejected production quantities.", (body, production) -> app.run(() -> all((limit, offset) -> b.sewing().list(s, production.id(), limit, offset)), rows -> {
            var list = table(rows, col("Sewing no.", SewingRecord::sewingNumber), col("Received", r -> Display.number(r.receivedQuantity())), col("Completed", r -> Display.number(r.completedQuantity())), col("Rejected", r -> Display.number(r.rejectedQuantity())), col("Pending", r -> Display.number(r.pendingQuantity())));
            body.getChildren().setAll(tools(action("+ Receive from cutting", Permission.MANAGE_PRODUCTION, () -> app.run(() -> Map.entry(all((limit, offset) -> b.cutting().list(s, production.id(), limit, offset)), b.numbering().next(s, DocumentType.SEWING)), loaded -> {
                var cuts = loaded.getKey();
                edit(form("Receive for sewing").text("number", "Sewing no.", loaded.getValue()).pick("cut", "Cutting batch", cuts.stream().filter(c -> c.completedQuantity() > 0).toList(), CuttingRecord::cuttingNumber).text("quantity", "Received (units)", "1"), data -> {
                    String number = data.text("number"); long cut = data.choice("cut", CuttingRecord.class).id(), quantity = data.whole("quantity"); load(() -> b.sewing().receive(s, number, cut, quantity), () -> app.navigate("Sewing"));
                });
            })), selected("Record progress", Permission.MANAGE_PRODUCTION, list, row -> row.pendingQuantity() > 0, row -> edit(form("Sewing progress").note(row.pendingQuantity() + " units awaiting processing.")
                    .text("completed", "Completed (units)", "0").text("rejected", "Rejected (units)", "0").text("reason", "Rejection reason", ""), data -> {
                long completed = data.whole("completed"), rejected = data.whole("rejected"); String reason = data.text("reason"), key = operation();
                load(() -> b.sewing().recordProgress(s, key, row.id(), completed, rejected, reason), () -> app.navigate("Sewing"));
            }))), panel("Sewing records", list));
        }));
    }

    private void costing() {
        productionScope("Costing", "Recorded material and operation costs; amounts are in Turkish lira.", (body, production) -> app.run(() -> b.costing().productionSummary(s, production.id()), summary -> {
            var estimate = label(summary.estimateRecorded() ? Display.money(summary.estimatedTotalMinor()) : "Not recorded", "metric-value");
            var actual = label(summary.materialCostsRecorded() || summary.operationEntryCount() > 0 ? Display.money(summary.actualTotalMinor()) : "Not recorded", "metric-value");
            var estimateButton = action("Create estimate", Permission.MANAGE_COSTING, () -> costRates(production, false)); estimateButton.setDisable(summary.estimateRecorded());
            var materialButton = action("Record material costs", Permission.MANAGE_COSTING, () -> costRates(production, true)); materialButton.setDisable(summary.materialCostsRecorded());
            body.getChildren().setAll(new HBox(16, panel("Estimated", estimate), panel("Recorded actual costs", actual)), tools(estimateButton, materialButton,
                    action("+ Operation cost", Permission.MANAGE_COSTING, () -> edit(form("Operation cost").text("description", "Description", "").text("amount", "Amount (TRY)", "0"), data -> {
                        long amount = data.money("amount"); String description = data.text("description"), key = operation();
                        load(() -> b.costing().recordOperationCost(s, key, production.id(), description, amount), () -> app.navigate("Costing"));
                    }))), note("Material cost " + (summary.materialCostsRecorded() ? "recorded." : "has not been recorded; the displayed amount may not represent the full cost.")));
            app.run(() -> b.costing().operationHistory(s, production.id()), history -> body.getChildren().add(panel("Operation costs", table(history, col("Description", r -> r.description()), col("Amount", r -> Display.money(r.amountMinor())), col("Time (UTC)", r -> r.occurredAt())))));
        }));
    }
    private void costRates(ProductionOrder production, boolean actual) {
        app.run(() -> {
            var names = new LinkedHashMap<Long, Material>(); for (var line : b.production().materials(s, production.id())) names.put(line.materialId(), b.materials().get(s, line.materialId()));
            return new CostOptions(names, b.pricing().suggestedUnitCosts(s, production.id()));
        }, options -> {
            var materials = options.materials();
            var f = form(actual ? "Actual material cost" : "Cost estimate").note("Prices are per whole material unit (TRY), pre-filled from the material cost cards; customer-supplied fabric is 0. Estimates and actual cost records cannot be changed later.");
            materials.forEach((id, material) -> f.text("m-" + id, material.name() + " · ₺ / " + Display.unit(material.unit()), options.suggested().containsKey(id) ? Display.amountText(options.suggested().get(id)) : "0")); if (!actual) f.text("operation", "Estimated operation total (TRY)", "0");
            edit(f, data -> {
                var rates = new HashMap<Long, Long>(); materials.forEach((id, material) -> rates.put(id, data.money("m-" + id))); String key = operation();
                if (actual) load(() -> b.costing().recordMaterialCosts(s, key, production.id(), rates), () -> app.navigate("Costing"));
                else { long operation = data.money("operation"); load(() -> b.costing().estimate(s, key, production.id(), rates, operation), () -> app.navigate("Costing")); }
            });
        });
    }

    private record CostOptions(Map<Long, Material> materials, Map<Long, Long> suggested) { }

    private void reports() {
        productionScope("Reports", "Production stages, material traceability and lot/roll consumption.", (body, production) -> app.run(() -> b.reports().productionOverview(s, production.id()), overview -> {
            var metrics = new HBox(12, metric("Planned", overview.plannedQuantity()), metric("Quality approved", overview.qualityAccepted()), metric("Shipped", overview.shippedQuantity()));
            metrics.getChildren().forEach(n -> HBox.setHgrow(n, Priority.ALWAYS)); body.getChildren().setAll(metrics,
                    panel("Pending work", label("Awaiting cutting: " + overview.cuttingPending() + " - Awaiting sewing: " + overview.sewingPending() + " - Awaiting quality: " + overview.qualityPending(), "muted")));
            app.run(() -> all((limit, offset) -> b.reports().fabricTrace(s, production.id(), limit, offset)), rows -> body.getChildren().add(panel("Lot / roll traceability", table(rows,
                    col("Material", r -> r.materialCode()), col("Lot", r -> r.lotCode()), col("Roll", r -> r.rollCode()), col("Gross consumption", r -> Display.quantity(r.grossQuantity())), col("Waste", r -> Display.quantity(r.wasteQuantity())), col("Net usage", r -> Display.quantity(r.usefulQuantity()))))));
        }));
    }

    private record Definitions(List<Customer> customers, List<Material> materials, List<Warehouse> warehouses, List<Supplier> suppliers,
                               Map<Long, MaterialSpec> specs, List<com.regulon.masterdata.domain.Color> colours,
                               List<com.regulon.masterdata.domain.SizeSet> sizeSets, Map<Long, Long> materialColours,
                               Map<Long, com.regulon.pricing.domain.MaterialCost> costs, Map<Long, Long> owners) { }
    private void definitions() {
        var content = app.page("Master Data", "Customers, material cards, colours, size sets, warehouses and suppliers. Manage product cards in Products.");
        app.run(() -> new Definitions(all((l, o) -> b.customers().list(s, l, o)), materials(), warehouses(), all((l, o) -> b.suppliers().list(s, l, o)),
                b.materials().specs(s), b.referenceData().colors(s), b.referenceData().sizeSets(s), b.materials().colors(s),
                b.pricing().materialCosts(s), b.warehouses().owners(s)), data -> {
            var forms = new TextileForms(app); var commercial = new CommercialScreens(app);
            var palette = new HashMap<Long, com.regulon.masterdata.domain.Color>(); data.colours().forEach(c -> palette.put(c.id(), c));
            Function<Material, com.regulon.masterdata.domain.Color> colourOf = m -> data.materialColours().containsKey(m.id()) ? palette.get(data.materialColours().get(m.id())) : null;
            Runnable refresh = () -> app.navigate("Master Data");
            var customers = table(data.customers(), col("Code", Customer::code), col("Customer", Customer::name), col("Email", c -> Objects.toString(c.email(), "—")), col("Phone", c -> Objects.toString(c.phone(), "—")));
            Function<Material, MaterialSpec> spec = m -> data.specs().get(m.id());
            var materialList = table(data.materials(), col("Code", Material::code), col("Material", Material::name),
                    col("Category", m -> spec.apply(m) == null ? "Not set" : Display.label(spec.apply(m).category())),
                    col("Construction", m -> spec.apply(m) == null ? "—" : construction(spec.apply(m))),
                    col("g/m²", m -> spec.apply(m) == null || spec.apply(m).gsm() == null ? "—" : spec.apply(m).gsm().toString()),
                    col("Width", m -> spec.apply(m) == null ? "—" : Display.cm(spec.apply(m).widthMm())),
                    col("Composition", m -> spec.apply(m) == null ? "—" : Display.composition(spec.apply(m).composition())),
                    col("Unit", m -> Display.unit(m.unit())));
            materialList.getColumns().add(TextileForms.swatch("Colour", m -> colourOf.apply(m) == null ? null : colourOf.apply(m).hex()));
            materialList.getColumns().add(col("Cost / unit", m -> CommercialScreens.costText(data.costs().get(m.id()))));
            var editMaterial = selected("Edit material card", Permission.MANAGE_MATERIALS, materialList, m -> forms.materialCard(m, spec.apply(m), refresh));
            var materialColour = selected("Colour", Permission.MANAGE_MATERIALS, materialList, m -> commercial.materialColour(m, data.colours(), data.materialColours().get(m.id()), refresh));
            var colourways = selected("Colourways", Permission.MANAGE_MATERIALS, materialList, m -> commercial.colourways(m, data.colours(), refresh));
            var materialCost = selected("Set cost", Permission.MANAGE_COSTING, materialList, m -> commercial.materialCost(m, data.costs().get(m.id()), refresh));
            var colourList = table(data.colours(), col("Code", com.regulon.masterdata.domain.Color::code));
            colourList.getColumns().add(TextileForms.swatch("Swatch", com.regulon.masterdata.domain.Color::hex));
            colourList.getColumns().addAll(List.of(col("Colour", com.regulon.masterdata.domain.Color::name),
                    col("Pantone", c -> Objects.toString(c.pantone(), "—")), col("Hex", c -> Objects.toString(c.hex(), "—"))));
            var editColour = selected("Edit colour", Permission.MANAGE_PRODUCTS, colourList, c -> forms.colour(c, refresh));
            var sizeList = table(data.sizeSets(), col("Code", com.regulon.masterdata.domain.SizeSet::code), col("Size set", com.regulon.masterdata.domain.SizeSet::name),
                    col("Sizes", z -> String.join("  ·  ", z.sizes())));
            var editSizes = selected("Edit size set", Permission.MANAGE_PRODUCTS, sizeList, z -> forms.sizeSet(z, refresh));
            content.getChildren().add(new TabPane(
                    tab("Materials", new VBox(14, tools(action("+ Material card", Permission.MANAGE_MATERIALS, () -> forms.materialCard(null, null, refresh)), editMaterial,
                            materialColour, colourways, materialCost), materialList)),
                    tab("Currencies", commercial.currenciesTab(refresh)),
                    tab("Operations", new RoutingScreens(app).libraryTab(refresh)),
                    tab("Defects", new QualityScreens(app).catalogueTab(refresh)),
                    tab("Colours", new VBox(14, new HBox(10, action("+ Colour", Permission.MANAGE_PRODUCTS, () -> forms.colour(null, refresh)), editColour), colourList)),
                    tab("Size sets", new VBox(14, new HBox(10, action("+ Size set", Permission.MANAGE_PRODUCTS, () -> forms.sizeSet(null, refresh)), editSizes), sizeList)),
                    tab("Customers", new VBox(14, action("+ Customer", Permission.MANAGE_CUSTOMERS, this::createCustomer), customers)),
                    tab("Warehouses", warehousesTab(data, commercial, refresh)),
                    tab("Suppliers", new VBox(14, action("+ Supplier", Permission.MANAGE_SUPPLIERS, this::createSupplier), table(data.suppliers(), col("Code", Supplier::code), col("Supplier", Supplier::name))))));
        });
    }
    private Node warehousesTab(Definitions data, CommercialScreens commercial, Runnable refresh) {
        var names = new HashMap<Long, String>(); data.customers().forEach(c -> names.put(c.id(), c.name()));
        var list = table(data.warehouses(), col("Code", Warehouse::code), col("Warehouse", Warehouse::name),
                col("Owner", w -> data.owners().containsKey(w.id()) ? "Customer · " + names.getOrDefault(data.owners().get(w.id()), "#" + data.owners().get(w.id())) : "Company stock"));
        var owner = selected("Set owner", Permission.MANAGE_WAREHOUSES, list, w -> commercial.warehouseOwner(w, data.customers(), refresh));
        return new VBox(14, new HBox(10, action("+ Warehouse", Permission.MANAGE_WAREHOUSES, this::createWarehouse), owner), list,
                note("Customer-owned warehouses hold fabric supplied by that customer (fason). Record their deliveries under Inventory & Warehouses → Receive material."));
    }
    private static String construction(MaterialSpec spec) {
        String structure = Objects.toString(spec.structure(), "");
        if (spec.construction() == null) return structure.isEmpty() ? "—" : structure;
        return Display.label(spec.construction()) + (structure.isEmpty() ? "" : " · " + structure);
    }
    private void createCustomer() { edit(form("New customer").text("code", "Code", "").text("name", "Customer name", "").text("email", "Email (optional)", "").text("phone", "Phone (optional)", ""), d -> { String code = d.text("code"), name = d.text("name"), email = d.text("email"), phone = d.text("phone"); load(() -> b.customers().create(s, code, name, email, phone), () -> app.navigate("Master Data")); }); }
    private void createSupplier() { edit(form("New supplier").text("code", "Code", "").text("name", "Supplier name", "").text("email", "Email (optional)", "").text("phone", "Phone (optional)", ""), d -> { String code = d.text("code"), name = d.text("name"), email = d.text("email"), phone = d.text("phone"); load(() -> b.suppliers().create(s, code, name, email, phone), () -> app.navigate("Master Data")); }); }
    private void createWarehouse() { edit(form("New warehouse").text("code", "Warehouse code", "").text("name", "Warehouse name", ""), d -> { String code = d.text("code"), name = d.text("name"); load(() -> b.warehouses().create(s, code, name), () -> app.navigate("Master Data")); }); }

    private void management() {
        var content = app.page("Administration", "Users, role assignments, security history and database backups.");
        app.run(() -> b.auth().listUsers(s), users -> {
            var list = table(users, col("User", UserView::username), col("Status", u -> u.active() ? "Active" : "Inactive"), col("Roles", u -> u.roles().stream().map(Display::role).sorted().collect(java.util.stream.Collectors.joining(", "))));
            content.getChildren().addAll(tools(action("+ User", Permission.MANAGE_USERS, this::createUser), selected("Edit roles", Permission.MANAGE_USERS, list, this::editRoles),
                    selected("Toggle active status", Permission.MANAGE_USERS, list, user -> load(() -> { b.auth().setActive(s, user.id(), !user.active()); return true; }, () -> app.navigate("Administration"))), action("Create backup", Permission.MANAGE_BACKUPS, this::backup)), panel("Users", list));
            app.run(() -> all((l, o) -> b.reports().securityAudit(s, l, o)), events -> content.getChildren().add(panel("Security history", table(events, col("Event", e -> Display.audit(e.eventType())), col("Time (TRT)", e -> Display.time(java.time.Instant.ofEpochMilli(e.occurredAtMillis()).toString()))))));
        });
    }
    private EntryForm roleFields(EntryForm f, Set<Role> current) { for (var role : Role.values()) f.check(role.name(), Display.role(role), current.contains(role)); return f; }
    private Set<Role> roles(EntryForm.Values data) { var roles = EnumSet.noneOf(Role.class); for (var role : Role.values()) if (data.checked(role.name())) roles.add(role); return Set.copyOf(roles); }
    private void createUser() {
        edit(roleFields(form("Create user").text("username", "Username", "").secret("password", "Password (12–128 characters)"), Set.of(Role.VIEWER)), data -> {
            String username = data.text("username"); char[] secret = data.secret("password"); var roles = roles(data);
            load(() -> { try { return b.auth().createUser(s, username, secret, roles); } finally { Arrays.fill(secret, '\0'); } }, () -> app.navigate("Administration"));
        });
    }
    private void editRoles(UserView user) { edit(roleFields(form("Roles - " + user.username()), user.roles()), data -> { var roles = roles(data); load(() -> { b.auth().setRoles(s, user.id(), roles); return true; }, () -> app.navigate("Administration")); }); }
    private void backup() {
        var chooser = new FileChooser(); chooser.setTitle("New REGULON backup"); chooser.setInitialFileName("regulon-" + LocalDate.now() + "-" + System.currentTimeMillis() + ".db"); var selected = chooser.showSaveDialog(app.window());
        if (selected != null) app.run(() -> b.backups().create(s, selected.toPath()), path -> app.showNotice("Backup created: " + path.getFileName()));
    }
}
